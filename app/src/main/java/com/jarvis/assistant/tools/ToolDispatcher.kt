package com.jarvis.assistant.tools

import android.content.Context
import com.google.gson.JsonObject
import com.jarvis.assistant.data.JarvisConstants
import com.jarvis.assistant.data.JarvisPreferences
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dispatches all tools with safety guards, a 25-step budget, a 3-repeat stuck
 * check, per-tool timeouts, real cancellation, duplicate suppression, and a
 * 50-entry in-memory audit log (tool name + ok only; never typed text, message
 * bodies, contact numbers, or developer numbers).
 *
 * Duplicate policy (honest status, never false-ok): send_chat_message,
 * send_sms and call_contact are recorded as in-flight before they run. If one
 * times out, its outcome is UNKNOWN — it may already have sent/called — so an
 * identical repeat inside the window is NOT re-executed; it returns
 * ok=false, status="duplicate_suppressed", which the model must relay instead
 * of claiming success. The same applies to an identical repeat right after a
 * verified success: it is suppressed, not reported as sent again. A genuinely
 * repeated command works again after the window, or at once with different
 * text/recipient. open_app is the exception: if the app is verifiably in
 * front, ok=true is simply true.
 *
 * A model-supplied user_confirmed flag is never trusted on its own. Risky
 * actions (risky tap, call, SMS, no-label field) require the app-side
 * confirmation dialog in PermissionProxyActivity; the flag is ignored.
 *
 * Developer contact numbers are likewise gated app-side, not by prompt
 * alone: they are released only while a short-lived, single-use consent
 * is armed via [armDeveloperContact], which the live session sets only
 * after its own input-transcription tracking has seen the user ask about
 * the creator and then, after the model's offer turn, say yes. A model
 * call without that armed consent gets no numbers - it is told to ask
 * the offer question and wait for a real yes.
 */
class ToolDispatcher(
    context: Context,
    private val prefs: JarvisPreferences,
    private val onVoiceSwitched: (String) -> Unit,
    private val onJarvisOff: () -> Unit = {},
    private val onPersonaSwitched: (com.jarvis.assistant.data.Persona) -> Unit = {}
) {

    data class AuditEntry(val timestampMs: Long, val tool: String, val ok: Boolean)

    private enum class ActionState { IN_FLIGHT, SUCCEEDED, UNKNOWN }

    private data class ActionRecord(
        val state: ActionState,
        val atMs: Long,
        val result: JsonObject?
    )

    private val appContext = context.applicationContext
    private val screenInspector = ScreenInspector(appContext)
    private val directTools = DirectTools(appContext)
    private val chatSender = ChatSender(appContext)
    private val executor = Executors.newSingleThreadExecutor()

    private val cancelled = AtomicBoolean(false)
    @Volatile private var currentFuture: Future<JsonObject>? = null
    private var stepsUsed = 0
    private var lastActionSignature = ""
    private var repeatCount = 0
    // Survives task_done resets for a short window so a model repeat (or a
    // retry after a timeout) can never re-send / re-call / re-SMS.
    private val actionRecords = HashMap<String, ActionRecord>()
    private val recordsLock = Any()

    private val auditLog = ArrayDeque<AuditEntry>(MAX_AUDIT_ENTRIES)

    /** Expiry (elapsedRealtime) of the single-use developer-contact
     *  consent; 0 = not armed. Armed only by the live session's
     *  transcript tracking, never by a model-supplied argument. */
    @Volatile private var developerContactArmedUntilMs = 0L

    fun armDeveloperContact() {
        developerContactArmedUntilMs =
            android.os.SystemClock.elapsedRealtime() + DEVELOPER_CONTACT_CONSENT_MS
    }

    /** New user command heard: fresh step budget without touching dedup
     *  records or the developer-contact consent. Replaces the old
     *  task_done model turn. */
    fun resetStepBudget() {
        stepsUsed = 0
        lastActionSignature = ""
        repeatCount = 0
    }

    fun resetTaskState() {
        cancelled.set(false)
        stepsUsed = 0
        lastActionSignature = ""
        repeatCount = 0
        developerContactArmedUntilMs = 0L
    }

    /** Stop queued and running work where possible: cancel the queued/running
     *  future (interrupting sleeps/waits), and resolve any pending permission
     *  or confirmation prompt false so nothing stays blocked on it. A tool
     *  already inside an uninterruptible system call may still finish that
     *  one call; its result is discarded as cancelled. */
    fun cancel() {
        cancelled.set(true)
        runCatching { currentFuture?.cancel(true) }
        PermissionProxyActivity.cancelAllPending()
    }

    fun isPhoneTaskTool(name: String): Boolean {
        return name in setOf(
            "inspect_screen", "tap", "type_text", "scroll", "press_key", "wait",
            "open_app", "open_url", "call_contact", "answer_call", "send_sms", "open_camera",
            "send_chat_message", "play_youtube_song"
        )
    }

    fun dispatch(name: String, args: JsonObject): JsonObject {
        if (cancelled.get()) {
            return recordAndReturn(name, fail("cancelled", "Stopped by user."))
        }
        if (name != "task_done" && stepsUsed >= MAX_STEPS) {
            return recordAndReturn(
                name,
                fail("step_limit", "Reached the 25-step task budget. Tell the user where you stopped.")
            )
        }

        val actionSig = buildRepeatSignature(name, args)
        val dedupWindowMs = dedupWindowMs(name)
        if (dedupWindowMs > 0L) {
            synchronized(recordsLock) {
                pruneRecordsLocked()
                val existing = actionRecords[actionSig]
                if (existing != null &&
                    System.currentTimeMillis() - existing.atMs < dedupWindowMs
                ) {
                    if (name == "open_app" && existing.state == ActionState.SUCCEEDED) {
                        val cachedResult = existing.result
                        val pkg = cachedResult?.get("package")?.asString
                        val liveRoot = runCatching {
                            com.jarvis.assistant.service.JarvisAccessibilityService.instance
                                ?.rootInActiveWindow?.packageName?.toString()
                        }.getOrNull()
                        if (pkg != null && cachedResult != null && liveRoot == pkg) {
                            val cached = cachedResult.deepCopy()
                            cached.addProperty(
                                "hint",
                                "Already open and verified in front. Do NOT call open_app again for this command, do NOT bring Jarvis to front. Continue in the current app or report once."
                            )
                            return recordAndReturn(name, cached)
                        }
                        // Not in front any more: a fresh launch is legitimate.
                        actionRecords.remove(actionSig)
                    } else {
                        return recordAndReturn(name, duplicateSuppressed(name, existing.state))
                    }
                }
                // Mark in-flight BEFORE running, so a timeout or a concurrent
                // repeat can never start a second copy.
                actionRecords[actionSig] =
                    ActionRecord(ActionState.IN_FLIGHT, System.currentTimeMillis(), null)
            }
        }

        if (actionSig == lastActionSignature && name != "wait" && name != "inspect_screen" &&
            name != "get_developer_contact"
        ) {
            repeatCount++
            if (repeatCount >= 3) {
                clearInFlight(actionSig)
                return recordAndReturn(
                    name,
                    fail("stuck", "Repeated the same action 3 times. Try something else or ask the user.")
                )
            }
        } else {
            lastActionSignature = actionSig
            repeatCount = 1
        }

        if (name != "task_done") stepsUsed++

        val future = executor.submit(Callable { executeTool(name, args) })
        currentFuture = future
        var timedOut = false
        val result = try {
            future.get(timeoutSeconds(name), TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            timedOut = true
            // Interrupt the worker; whether it was queued (never runs) or
            // running (sleeps/waits abort), the outcome is unknown and the
            // record below blocks any identical re-execution.
            future.cancel(true)
            fail(
                "timeout",
                "Tool '$name' timed out and its outcome is unknown; it may already have happened. " +
                    "Do NOT repeat it. Tell the user once in Hindi that it could not be confirmed."
            ).apply { addProperty("status", "outcome_unknown") }
        } catch (_: CancellationException) {
            fail("cancelled", "Stopped by user.")
        } catch (e: ExecutionException) {
            if (cancelled.get() || e.cause is InterruptedException) {
                fail("cancelled", "Stopped by user.")
            } else {
                fail("tool_error", e.cause?.message ?: "Tool execution failed.")
            }
        } catch (t: Throwable) {
            fail("tool_error", t.message ?: "Tool execution failed.")
        } finally {
            if (currentFuture === future) currentFuture = null
        }

        if (dedupWindowMs > 0L) {
            synchronized(recordsLock) {
                val ok = result.get("ok")?.asBoolean == true
                when {
                    ok -> actionRecords[actionSig] = ActionRecord(
                        ActionState.SUCCEEDED, System.currentTimeMillis(), result.deepCopy()
                    )
                    // Timeout/cancel during a send/call/SMS: it may already
                    // have happened. Keep the record as UNKNOWN so a repeat
                    // is suppressed instead of double-sending.
                    timedOut || result.get("error")?.asString in UNKNOWN_OUTCOME_ERRORS ->
                        actionRecords[actionSig] = ActionRecord(
                            ActionState.UNKNOWN, System.currentTimeMillis(), null
                        )
                    // A clean, verified failure (ambiguous, wrong app, draft,
                    // blocked...) sent nothing: a corrected retry is allowed.
                    else -> actionRecords.remove(actionSig)
                }
            }
        }
        return recordAndReturn(name, result)
    }

    private fun duplicateSuppressed(name: String, state: ActionState): JsonObject {
        val what = when (name) {
            "send_chat_message" -> "message"
            "send_sms" -> "SMS"
            "call_contact" -> "call"
            else -> "action"
        }
        val hint = when (state) {
            ActionState.IN_FLIGHT ->
                "The same $what is already being done. It was NOT done a second time. Wait/report once in Hindi; do not repeat it."
            ActionState.SUCCEEDED ->
                "The same $what was already done moments ago and verified. It was NOT done again. " +
                    "Tell the user in Hindi once that it was already done; only do it again if the user asks again after a short wait or changes the text/recipient."
            ActionState.UNKNOWN ->
                "The same $what was already attempted and its outcome could not be confirmed; it may already have happened. " +
                    "It was NOT repeated, to avoid doing it twice. Tell the user in Hindi once and ask them to check."
        }
        return JsonObject().apply {
            addProperty("ok", false)
            addProperty("error", "duplicate_suppressed")
            addProperty("status", "duplicate_suppressed")
            addProperty("already_attempted", true)
            addProperty("hint", hint)
        }
    }

    private fun dedupWindowMs(name: String): Long = when (name) {
        "send_chat_message" -> 60_000L
        "send_sms" -> 60_000L
        "call_contact" -> 45_000L
        "open_app" -> 20_000L
        else -> 0L
    }

    private fun timeoutSeconds(name: String): Long = when (name) {
        // Confirmation dialog waits up to 30s; send verification is slow on
        // slow apps. Timeouts must cover the honest verify path, and the
        // in-flight record above makes a timeout safe against repeats.
        "send_chat_message" -> 60L
        "tap", "type_text", "call_contact", "send_sms" -> 50L
        // Permission dialog (30 s cap) + answer verification.
        "answer_call" -> 45L
        "open_app", "open_url", "open_camera", "live_search", "see_screen", "find_file" -> 40L
        "play_youtube_song" -> 35L
        "scroll", "press_key", "inspect_screen", "wait" -> 15L
        else -> TOOL_TIMEOUT_SECONDS
    }

    private fun clearInFlight(sig: String) {
        synchronized(recordsLock) {
            if (actionRecords[sig]?.state == ActionState.IN_FLIGHT) {
                actionRecords.remove(sig)
            }
        }
    }

    private fun pruneRecordsLocked() {
        val now = System.currentTimeMillis()
        val it = actionRecords.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value.atMs > MAX_RECORD_AGE_MS) it.remove()
        }
    }

    fun getAuditSnapshot(): List<AuditEntry> = synchronized(auditLog) { auditLog.toList() }

    private fun executeTool(name: String, args: JsonObject): JsonObject {
        return when (name) {
            "inspect_screen" -> screenInspector.inspect()
            // user_confirmed from the model is deliberately NOT passed on as
            // trust: risky taps require the app-side confirmation dialog.
            "tap" -> screenInspector.tap(
                number = args.int("number"),
                label = args.str("label"),
                mode = args.str("mode", "tap"),
                userConfirmed = false
            )
            "type_text" -> screenInspector.typeText(
                number = args.int("number"),
                label = args.str("label"),
                text = args.str("text"),
                submit = args.bool("submit", false),
                clearFirst = args.bool("clear_first", false)
            )
            "scroll" -> screenInspector.scroll(
                direction = args.str("direction", "down"),
                amount = args.str("amount", "step")
            )
            "press_key" -> screenInspector.pressKey(args.str("key"))
            "wait" -> screenInspector.waitAndInspect(args.long("ms", 800L))

            "open_app" -> directTools.openApp(args.str("app_name"))
            "open_url" -> directTools.openUrl(args.str("url"))
            "media_control" -> directTools.mediaControl(args.str("action"))
            "play_youtube_song" -> directTools.playYoutubeSong(args.str("song_name"))
            "play_embedded_song" -> embeddedSong(true)
            "stop_embedded_song" -> embeddedSong(false)
            "jarvis_off" -> jarvisOff()
            "set_volume" -> directTools.setVolume(
                percent = if (args.has("percent") && !args.get("percent").isJsonNull) args.int("percent") else null,
                direction = if (args.has("direction") && !args.get("direction").isJsonNull) args.str("direction") else null,
                streamName = if (args.has("stream") && !args.get("stream").isJsonNull) args.str("stream") else null
            )
            "set_flashlight" -> directTools.setFlashlight(args.bool("on", false))
            "set_alarm" -> directTools.setAlarm(
                hour = args.int("hour", -1),
                minute = args.int("minute", -1),
                label = args.str("label").ifBlank { null }
            )
            "set_timer" -> directTools.setTimer(
                seconds = args.int("seconds", -1),
                label = args.str("label").ifBlank { null }
            )
            // Model flag ignored: call/SMS confirm in the app-side dialog
            // (call confirmation is then valid only briefly, per number).
            "call_contact" -> directTools.callContact(
                name = args.str("name"),
                userConfirmed = false
            )
            "answer_call" -> directTools.answerCall()
            "send_sms" -> directTools.sendSms(args.str("to"), args.str("message"), userConfirmed = false)
            "send_chat_message" -> {
                // Dictated recipient + message IS the confirmation: send at
                // once, never ask again. Only ambiguity/wrong-app/draft stops
                // it (in ChatSender). The launched package is passed through
                // so ChatSender can verify the exact foreground app.
                val appName = args.str("app_name").ifBlank { "imo" }
                val opened = directTools.openApp(appName)
                if (opened.get("ok")?.asBoolean != true) opened
                else chatSender.sendChatMessage(
                    recipientRaw = args.str("recipient"),
                    message = args.str("message"),
                    expectedPackage = opened.get("package")?.asString,
                    appName = appName
                )
            }
            "set_brightness" -> directTools.setBrightness(
                percent = if (args.has("percent") && !args.get("percent").isJsonNull) args.int("percent") else null,
                direction = if (args.has("direction") && !args.get("direction").isJsonNull) args.str("direction") else null
            )
            "get_phone_status" -> directTools.phoneStatus(args.str("what", "all"))
            "open_camera" -> directTools.openCamera()
            "read_notifications" -> directTools.readNotifications()
            "teach_fact" -> {
                val ok = com.jarvis.assistant.features.JarvisMemory
                    .teach(appContext, args.str("fact"))
                JsonObject().apply {
                    addProperty("ok", ok)
                    addProperty("hint", if (ok) "Learned and saved. Confirm in Hindi: Seekh liya Ashik Bhaiya, yaad rahega." else "Could not save. Say honestly in Hindi.")
                }
            }
            "recall_memory" -> {
                val lines = com.jarvis.assistant.features.JarvisMemory
                    .recall(appContext, args.str("query"))
                JsonObject().apply {
                    addProperty("ok", lines.isNotEmpty())
                    addProperty("memory", lines.joinToString("\n"))
                    addProperty("hint", "Answer from these saved words only, in Hindi. If empty, say honestly you do not remember that part; never invent.")
                }
            }
            "live_search" -> {
                val result = com.jarvis.assistant.features.PhoneExtras
                    .liveSearch(args.str("query"))
                JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("result", result)
                    addProperty("hint", "Speak this search result yourself in Hindi now, short and clear.")
                }
            }
            "translate_text" -> {
                val target = args.str("target").ifBlank { "Hindi" }
                val translated = com.jarvis.assistant.features.GeminiRest.ask(
                    prefs.getApiKey().orEmpty(),
                    "Translate this line to " + target + ". Reply with only the translation, natural spoken form:\n" + args.str("text")
                )
                JsonObject().apply {
                    addProperty("ok", !translated.isNullOrBlank())
                    addProperty("translation", translated.orEmpty())
                    addProperty("hint", "Speak the translation now.")
                }
            }
            "find_file" -> {
                val found = com.jarvis.assistant.features.PhoneExtras
                    .findFiles(appContext, args.str("query"))
                val first = found.firstOrNull()
                val opened = first?.let {
                    com.jarvis.assistant.features.PhoneExtras.openFile(appContext, it)
                } ?: false
                JsonObject().apply {
                    addProperty("ok", first != null)
                    addProperty("found", found.joinToString(", ") { it.name })
                    addProperty("opened", opened)
                    addProperty("hint", if (first != null) "Say in Hindi which file was found" + if (opened) " and opened." else " but could not open." else "Say in Hindi no such file/photo was found on the phone.")
                }
            }
            "reply_notification" -> {
                val ok = com.jarvis.assistant.service.JarvisNotificationListener
                    .replyToLatest(appContext, args.str("sender"), args.str("message"))
                JsonObject().apply {
                    addProperty("ok", ok)
                    addProperty("hint", if (ok) "Reply sent from notification. Say once in Hindi reply bhej diya." else "No replyable message notification found. Say honestly in Hindi, offer send_chat_message instead.")
                }
            }
            "see_screen" -> seeScreen()
            "get_developer_contact" -> developerContact()
            "set_voice" -> handleSetVoice(args.str("name"))
            "switch_assistant" -> handleSwitchAssistant(args.str("name"))
            "task_done" -> {
                val summary = args.str("summary")
                resetTaskState()
                JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("summary", summary)
                }
            }
            else -> fail("unknown_tool", "Unknown tool: $name")
        }
    }

    /**
     * Developer contact numbers, released ONLY against the app-armed,
     * single-use consent (see class doc): the first call without it
     * returns no numbers and tells the model to ask the offer question;
     * after the user actually says yes (heard app-side via transcription)
     * a second call succeeds, once. The numbers are never written to the
     * audit log, signatures, or any file.
     */
    /** Visual screen seeing via accessibility screenshot + Gemini. */
    private fun seeScreen(): JsonObject {
        val pkg = com.jarvis.assistant.service.JarvisAccessibilityService
            .lastForegroundPackage
        if (BlockedApps.isBlockedAppOrPackage(pkg)) {
            return JsonObject().apply {
                addProperty("ok", false)
                addProperty("hint", "Banking/password screen blocked. Tell him in Hindi you cannot look at this screen, he should do that part himself.")
            }
        }
        val jpeg = com.jarvis.assistant.service.JarvisAccessibilityService
            .instance?.screenshotJpeg()
            ?: return JsonObject().apply {
                addProperty("ok", false)
                addProperty("hint", "Screenshot not available (phone control permission may need re-allow). Say honestly in Hindi and use inspect_screen labels instead.")
            }
        val described = com.jarvis.assistant.features.GeminiRest.describeImage(
            prefs.getApiKey().orEmpty(), jpeg, "image/jpeg",
            "Describe this phone screen visually in Hindi (Roman Hindi), " +
                "2-3 short sentences: what app, what picture/video/text is " +
                "shown, anything important. Never read passwords, codes, " +
                "card or account numbers aloud."
        )
        return JsonObject().apply {
            addProperty("ok", !described.isNullOrBlank())
            addProperty("description", described.orEmpty())
            addProperty("hint", "Speak this description in Hindi now.")
        }
    }

    private fun embeddedSong(play: Boolean): JsonObject {
        val ok = if (play) {
            com.jarvis.assistant.audio.EmbeddedSongPlayer.play(appContext)
        } else {
            com.jarvis.assistant.audio.EmbeddedSongPlayer.stop(); true
        }
        return JsonObject().apply {
            addProperty("ok", ok)
            addProperty("hint", if (ok && play) "Saved song is playing from inside Jarvis, offline-capable. Say once in Hindi: Gaana chala raha hoon Ashik Bhaiya." else if (ok) "Song stopped. Say once in Hindi it stopped." else "Song could not play. Say honestly in Hindi once.")
        }
    }

    private fun jarvisOff(): JsonObject {
        com.jarvis.assistant.audio.EmbeddedSongPlayer.stop()
        Thread({ Thread.sleep(400); runCatching { onJarvisOff() } }, "JarvisOff").start()
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("hint", "Jarvis is turning off now. Do not say anything more.")
        }
    }

    private fun developerContact(): JsonObject {
        val now = android.os.SystemClock.elapsedRealtime()
        val armed = developerContactArmedUntilMs > now
        // Single-use either way: an expired/used consent never lingers.
        developerContactArmedUntilMs = 0L
        if (!armed) {
            return JsonObject().apply {
                addProperty("ok", false)
                addProperty("error", "needs_user_yes")
                addProperty("status", "needs_user_yes")
                addProperty(
                    "hint",
                    "No contact numbers yet: the app has not heard the user say yes. " +
                        "Ask in Hindi whether they want an app made by Ashik Bhaiya, " +
                        "wait for a clear yes, then call get_developer_contact again. " +
                        "Never invent or guess any number."
                )
            }
        }
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("developer", "Ashik Bhaiya")
            addProperty("phone_1", "+8801619809307")
            addProperty("phone_2", "+8801410809307")
            addProperty(
                "hint",
                "Say the numbers only as the user asked, in Hindi. Do not repeat them unasked."
            )
        }
    }

    private fun handleSetVoice(rawName: String): JsonObject {
        val matched = JarvisConstants.ALL_VOICES.firstOrNull {
            it.equals(rawName.trim(), ignoreCase = true)
        } ?: return fail(
            "invalid_voice",
            "Voice must be one of: ${JarvisConstants.ALL_VOICES.joinToString(", ")}"
        )
        // Each voice belongs to one assistant: switching voice means
        // switching persona, so interface/personality/voice stay in step.
        val persona = com.jarvis.assistant.data.Persona.fromVoice(matched)
        if (persona != null) {
            prefs.setPersona(persona)
            onPersonaSwitched(persona)
        } else {
            prefs.setVoice(matched)
            onVoiceSwitched(matched)
        }
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("voice", matched)
            addProperty("message", "Voice switched to $matched.")
        }
    }

    /** Switch persona: persisted here; the session restarts in the new
     *  persona's voice/personality and greets from the beginning. */
    private fun handleSwitchAssistant(rawName: String): JsonObject {
        val persona = com.jarvis.assistant.data.Persona.fromName(rawName)
            ?: return fail(
                "invalid_assistant",
                "Assistant must be one of: Jarvis, Angel, Anisha, Maya, Kuttus"
            )
        prefs.setPersona(persona)
        onPersonaSwitched(persona)
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("assistant", persona.displayName)
            addProperty(
                "message",
                "Switching to ${persona.displayName}. Say nothing more; " +
                    "${persona.displayName} greets by itself."
            )
        }
    }

    private fun recordAndReturn(tool: String, result: JsonObject): JsonObject {
        val ok = result.get("ok")?.asBoolean ?: false
        synchronized(auditLog) {
            if (auditLog.size >= MAX_AUDIT_ENTRIES) auditLog.removeFirst()
            auditLog.addLast(AuditEntry(System.currentTimeMillis(), tool, ok))
        }
        return result
    }

    private fun buildRepeatSignature(name: String, args: JsonObject): String {
        // Never include typed/message text or numbers in any signature: hash
        // the sensitive parts so identical repeats still dedupe.
        return when (name) {
            "type_text" -> "$name:${args.int("number")}:${args.str("label")}:${sha256(args.str("text"))}"
            "send_chat_message" ->
                "$name:${args.str("app_name").lowercase().trim()}:" +
                    "${sha256(args.str("recipient").lowercase().trim())}:${sha256(args.str("message"))}"
            "send_sms" ->
                "$name:${sha256(args.str("to").lowercase().trim())}:${sha256(args.str("message"))}"
            "call_contact" -> "$name:${sha256(args.str("name").lowercase().trim())}"
            "open_app" -> "$name:${args.str("app_name").lowercase().trim()}"
            "get_developer_contact" -> name
            else -> "$name:$args"
        }
    }

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun fail(error: String, hint: String): JsonObject {
        return JsonObject().apply {
            addProperty("ok", false)
            addProperty("error", error)
            addProperty("hint", hint)
        }
    }

    private fun JsonObject.str(key: String, default: String = ""): String {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else el.asString
    }

    private fun JsonObject.int(key: String, default: Int = 0): Int {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asInt }.getOrDefault(default)
    }

    private fun JsonObject.long(key: String, default: Long = 0L): Long {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asLong }.getOrDefault(default)
    }

    private fun JsonObject.bool(key: String, default: Boolean = false): Boolean {
        val el = get(key) ?: return default
        return if (el.isJsonNull) default else runCatching { el.asBoolean }.getOrDefault(default)
    }

    companion object {
        private const val MAX_STEPS = 25
        private const val TOOL_TIMEOUT_SECONDS = 12L
        private const val MAX_AUDIT_ENTRIES = 50
        private const val MAX_RECORD_AGE_MS = 5 * 60_000L
        // Consent to release developer numbers stays valid briefly: long
        // enough for the model to call the tool after the yes, short
        // enough that a stale yes cannot release them much later.
        private const val DEVELOPER_CONTACT_CONSENT_MS = 120_000L
        // Failures where the action may already have happened: keep the
        // record so an identical repeat is suppressed, never double-sent.
        private val UNKNOWN_OUTCOME_ERRORS = setOf(
            "cancelled", "send_not_verified", "sms_not_verified",
            "call_not_verified", "timeout"
        )
    }
}
