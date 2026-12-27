package com.jarvis.assistant.live

import android.content.Context
import android.os.SystemClock
import com.google.gson.JsonObject
import com.jarvis.assistant.audio.AudioSessionRouter
import com.jarvis.assistant.audio.MicRecorder
import com.jarvis.assistant.audio.PcmPlayer
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.data.Persona
import com.jarvis.assistant.data.PersonaSwitch
import com.jarvis.assistant.tools.ToolDispatcher
import com.jarvis.assistant.ui.orb.OrbState
import com.jarvis.assistant.wake.ReWakeDetector
import com.jarvis.assistant.wake.WakeHandoff
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.ArrayDeque
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * One live Gemini voice conversation.
 *
 * Audio path: mic thread only gates + enqueues (never blocks on the
 * WebSocket); a sender coroutine owns Base64/socket sends, the pre-setup
 * buffer (recent ~2.5 s only) and greeting/command ordering. Mic audio is
 * echo-gated while Fenrir speaks and while the connect chime sounds, with
 * a loud-speech barge-in escape. Reconnects are identity-guarded so a
 * stale socket can never kill or hijack the current session.
 *
 * Wake greeting is the cached Fenrir clip played locally at once
 * (no server wait; the server greeting is suppressed when the clip
 * played, and is the fallback only before the cache first exists).
 * While Fenrir speaks, other sound ducks (AudioSessionRouter) and
 * the mic PCM is tapped into ReWakeDetector: "hey jarvis" again
 * interrupts speech/tools and restarts from the greeting.
 *
 * Tool batches are serialized through a mutex (the model can emit a new
 * batch while an earlier one still runs; phone actions must never race),
 * and stopping the session cancels queued/running batches plus the
 * dispatcher itself. Input transcriptions are tracked app-side for the
 * developer-contact gate: numbers are armed only after the user asks
 * about the creator and then says yes to the app-making offer.
 */
class LiveVoiceSession(
    private val context: Context,
    private val prefs: JarvisPreferences,
    private val toolDispatcher: ToolDispatcher,
    private val onStateChanged: (OrbState) -> Unit,
    private val onAudioLevel: (Float) -> Unit,
    private val onPhoneTaskRunning: (Boolean) -> Unit,
    private val onError: (String) -> Unit,
    private val onSessionFinished: () -> Unit,
    /** Live subtitle of exactly what the assistant is saying. */
    private val onSubtitle: (String?) -> Unit = {}
) {

    private data class TimedChunk(val atMs: Long, val pcm: ByteArray)

    /** What the sender must do when setup completes, decided in onSetupComplete. */
    private data class SetupAction(
        val flushBufferedAudio: Boolean,
        val userText: String?,
        /** Discard buffered audio before this time (local greeting echo). */
        val flushAfterMs: Long = 0L
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val micRecorder = MicRecorder()
    private val pcmPlayer: PcmPlayer = PcmPlayer(
        onLevel = { level ->
            if (currentState == OrbState.SPEAKING) onAudioLevel(level)
        },
        onPlaybackStateChanged = { playing ->
            // Duck other sound (video/call) exactly while Fenrir
            // speaks; restore on drain. Fires before the first chunk
            // is written, so the duck is already down when heard.
            audioRouter.setSpeaking(playing)
            if (playing) {
                markActivity()
                updateState(OrbState.SPEAKING)
            } else {
                lastPlaybackEndMs = SystemClock.elapsedRealtime()
                if (currentState == OrbState.SPEAKING && !toolRunning.get()) {
                    markActivity()
                    updateState(OrbState.LISTENING)
                }
            }
        }
    )
    private val audioRouter: AudioSessionRouter = AudioSessionRouter(
        context,
        onFocusChanged = {
            // Focus loss (incoming call, another app) NEVER pauses
            // Jarvis and never gates the mic: the router ducks the
            // call/video sound under Fenrir instead, and a wake
            // during a call must still be heard and answered.
            markActivity()
        },
        onGainChanged = { gain: Float -> pcmPlayer.setOutputGain(gain) }
    )

    /** "Hey <name>" again while the assistant speaks: restart from
     *  the greeting, switching persona if another name was called. */
    private val reWakeDetector = ReWakeDetector(context) { persona ->
        restartFromReWake(persona)
    }

    private val active = AtomicBoolean(false)
    private val toolRunning = AtomicBoolean(false)
    private val pendingVoiceReconnect = AtomicBoolean(false)
    private val reconnecting = AtomicBoolean(false)

    @Volatile private var currentState: OrbState = OrbState.LISTENING
    @Volatile private var lastActivityMs: Long = SystemClock.elapsedRealtime()
    @Volatile private var reconnectCount = 0
    @Volatile private var setupCompleted = false
    @Volatile private var client: GeminiLiveClient? = null
    @Volatile private var lastPlaybackEndMs = 0L
    @Volatile private var lastMicLevel = 0f
    @Volatile private var localGreetingEndMs = 0L
    private val localGreetingPlayed = AtomicBoolean(false)
    private val lastRestartMs = AtomicLong(0L)
    @Volatile private var pendingSetupAction: SetupAction? = null
    @Volatile private var goAwayStrikes = 0
    @Volatile private var lastGoAwayMs = 0L

    private var greetOnWake = false
    private val guardAudio = java.io.ByteArrayOutputStream()
    private val guardDone = AtomicBoolean(false)
    private val greetingSent = AtomicBoolean(false)
    private var loudStreak = 0 // mic thread only
    private var reWakeArmed = false // mic thread only

    private var silenceWatchJob: Job? = null
    private var setupTimeoutJob: Job? = null
    private var senderJob: Job? = null
    private var partialPromptJob: Job? = null

    /** Serializes tool batches; see handleToolCalls. */
    private val toolMutex = Mutex()
    private val toolJobsLock = Any()
    private val toolJobs = HashSet<Job>()
    private val pendingToolBatches = AtomicInteger(0)
    /** Bumped on start/stop so stale tool/prompt work can tell it is dead. */
    private val sessionGen = AtomicInteger(0)

    // Wake+command / developer-contact transcript tracking.
    @Volatile private var setupCompleteAtMs = 0L
    @Volatile private var lastSpeechLevelAtMs = 0L
    @Volatile private var heardInputSinceSetup = false
    private val transcriptLock = Any()
    private val subtitleLock = Any()
    private val subtitleText = StringBuilder()
    private val rollingTranscript = StringBuilder()
    private val userSubtitleText = StringBuilder()
    @Volatile private var userSubtitleAtMs = 0L
    @Volatile private var creatorAsked = false
    @Volatile private var creatorAskedAtMs = 0L
    @Volatile private var creatorOfferTurnDone = false

    /** Mic -> sender hand-off. Bounded; oldest (stale) audio is dropped. */
    private val outbound = ArrayBlockingQueue<TimedChunk>(OUTBOUND_CAPACITY)
    /** Sender-thread only: speech captured before socket setup completes. */
    private val preSetupAudio = ArrayDeque<TimedChunk>()

    fun start(greetOnWake: Boolean = false) {
        this.greetOnWake = greetOnWake
        if (!active.compareAndSet(false, true)) return
        val apiKey = prefs.getApiKey()
        if (apiKey.isNullOrBlank()) {
            onError("add your api key in settings")
            stopInternal(notify = true)
            return
        }

        sessionGen.incrementAndGet()
        reconnectCount = 0
        goAwayStrikes = 0
        lastGoAwayMs = 0L
        greetingSent.set(false)
        guardDone.set(false)
        synchronized(guardAudio) { guardAudio.reset() }
        localGreetingPlayed.set(false)
        localGreetingEndMs = 0L
        lastRestartMs.set(0L)
        setupCompleted = false
        pendingSetupAction = null
        pendingToolBatches.set(0)
        toolRunning.set(false)
        heardInputSinceSetup = false
        setupCompleteAtMs = 0L
        lastSpeechLevelAtMs = 0L
        synchronized(transcriptLock) { rollingTranscript.setLength(0) }
        creatorAsked = false
        creatorAskedAtMs = 0L
        creatorOfferTurnDone = false
        outbound.clear()
        synchronized(preSetupAudio) { preSetupAudio.clear() }

        toolDispatcher.resetTaskState()
        audioRouter.acquire()
        // Cache generation/preload in the background; never blocks wake.
        FenrirClipCache.ensureAsync(context, prefs)
        reWakeDetector.start()
        // The wake utterance's own tail must not read as a re-wake.
        reWakeDetector.suppressFor(1_000L)
        // No connect chime/beep and no mic gate: as soon as the mic is
        // on, Jarvis answers with the greeting (or the command spoken
        // in the same breath) - no blow/beep noise after the wake word.
        pcmPlayer.start()
        updateState(OrbState.LISTENING)
        markActivity()
        if (greetOnWake) {
            // ডাক দিলেই ওইটার sound কমে যাবে: duck from the wake
            // itself (video/call down) through the greeting, then
            // speaking-driven ducking takes over.
            audioRouter.duckLease(GREETING_DUCK_LEASE_MS)
            // Plain wake only: a trailing/partial command must not be
            // greeted over (existing listen-first rule). The cached
            // Fenrir greeting plays INSTANTLY from the phone while
            // the live session connects behind it; no server wait.
            val handoff = WakeHandoff.peek()
            val plainWake = handoff == null ||
                (handoff.trailingCommand.isNullOrBlank() &&
                    !handoff.hasTrailingSpeech && !handoff.viaPartial)
            if (plainWake) playLocalGreetingIfCached()
        }

        // Sender + socket FIRST, mic second: the WebSocket handshake/
        // setup overlaps mic opening instead of waiting behind it, so
        // the greeting is not held back by mic start. If the mic then
        // fails, stopInternal closes the socket/sender again.
        startSender()
        connectSocket(apiKey)
        startSilenceWatchdog()

        val micStarted = micRecorder.start(
            onChunk = { pcm -> onMicChunk(pcm) },
            onLevel = { level ->
                lastMicLevel = level
                if (level > SPEECH_ACTIVITY_THRESHOLD) {
                    markActivity()
                    lastSpeechLevelAtMs = SystemClock.elapsedRealtime()
                }
                if (currentState == OrbState.LISTENING) onAudioLevel(level)
            },
            onError = { err ->
                onError(err)
                stopInternal(notify = true)
            }
        )
        if (!micStarted) {
            stopInternal(notify = true)
            return
        }
    }

    fun stop() {
        toolDispatcher.cancel()
        stopInternal(notify = true)
    }

    fun requestVoiceReconnect() {
        pendingVoiceReconnect.set(true)
    }

    /** Mic thread: gate, enqueue, return. Never touches the socket. */
    private fun onMicChunk(pcm: ByteArray) {
        if (!active.get()) return
        val now = SystemClock.elapsedRealtime()
        // Re-wake tap: while Fenrir speaks (or a tool runs), a fresh
        // "hey jarvis" restarts from the greeting. Listening-state
        // speech is not tapped, so normal commands are never
        // double-heard as a re-wake.
        if (pcmPlayer.isPlaying() || toolRunning.get()) {
            reWakeArmed = true
            reWakeDetector.feed(pcm, lastMicLevel, now)
        } else if (reWakeArmed) {
            reWakeArmed = false
            reWakeDetector.resetSegment()
        }
        val echoWindow = pcmPlayer.isPlaying() ||
            now - lastPlaybackEndMs < ECHO_TAIL_MS
        if (echoWindow) {
            // Fenrir's own voice must not be sent back. Deliberate loud
            // speech close to the mic still barges in.
            if (lastMicLevel > BARGE_IN_LEVEL) {
                if (++loudStreak >= BARGE_IN_CHUNKS) {
                    loudStreak = 0
                    pcmPlayer.interrupt()
                    lastPlaybackEndMs = 0L
                    // Barged-in speech is a command, not greeting echo:
                    // let it through the pre-setup flush.
                    if (localGreetingEndMs > now) localGreetingEndMs = now
                } else return
            } else {
                loudStreak = 0
                return
            }
        } else {
            loudStreak = 0
        }
        // Gola chena: first voiced seconds checked against saved
        // voice prints. Unknown voice -> refusal, session stops.
        if (!guardDone.get() && !pcmPlayer.isPlaying() &&
            com.jarvis.assistant.features.SpeakerGuard.hasPrints(context)
        ) {
            synchronized(guardAudio) { guardAudio.write(pcm) }
            val collected = synchronized(guardAudio) { guardAudio.size() }
            if (collected >= 16000 * 2 * 2) {
                guardDone.set(true)
                val audio = synchronized(guardAudio) { guardAudio.toByteArray() }
                scope.launch {
                    val verdict = com.jarvis.assistant.features.SpeakerGuard
                        .verify(context, audio, 16000)
                    if (verdict == "") {
                        val persona = prefs.getPersona()
                        onSubtitle(
                            com.jarvis.assistant.features.SpeakerGuard.REFUSAL_HINDI
                        )
                        stopInternal(notify = true)
                        com.jarvis.assistant.features.GeminiRest.speak(
                            prefs.getApiKey().orEmpty(), persona,
                            com.jarvis.assistant.features.SpeakerGuard.REFUSAL_HINDI
                        )
                    }
                }
            }
        }
        val chunk = TimedChunk(now, pcm)
        if (!outbound.offer(chunk)) {
            outbound.poll() // drop stale, keep freshest speech
            outbound.offer(chunk)
        }
    }

    private fun startSender() {
        senderJob?.cancel()
        senderJob = scope.launch {
            while (isActive && active.get()) {
                // 5 ms poll: a pending greeting/setup action is applied
                // almost the instant setup completes, not up to 40 ms
                // (plus a mic-chunk wait) later.
                val chunk = outbound.poll(5, TimeUnit.MILLISECONDS)
                pendingSetupAction?.let { action ->
                    pendingSetupAction = null
                    applySetupAction(action)
                }
                if (chunk == null) continue
                if (setupCompleted) {
                    // Send failure / backpressure drops this chunk inside
                    // the client; stale audio is never retried.
                    client?.sendAudioChunk(chunk.pcm)
                } else {
                    synchronized(preSetupAudio) {
                        preSetupAudio.addLast(chunk)
                        while (preSetupAudio.size > PRE_SETUP_MAX_CHUNKS) {
                            preSetupAudio.pollFirst()
                        }
                    }
                }
            }
        }
    }

    /** Sender thread: flush or discard pre-setup audio, then any user text. */
    private fun applySetupAction(action: SetupAction) {
        val buffered: List<TimedChunk>
        synchronized(preSetupAudio) {
            buffered = ArrayList(preSetupAudio)
            preSetupAudio.clear()
        }
        if (action.flushBufferedAudio) {
            val cutoff = maxOf(
                SystemClock.elapsedRealtime() - PRE_SETUP_MAX_AGE_MS,
                action.flushAfterMs
            )
            for (chunk in buffered) {
                if (chunk.atMs >= cutoff) client?.sendAudioChunk(chunk.pcm)
            }
        }
        // When greeting, buffered audio is discarded: sending wake-word echo
        // plus a greeting instruction made them collide.
        action.userText?.let { client?.sendClientUserText(it) }
    }

    private fun connectSocket(apiKey: String) {
        if (!active.get()) return
        setupCompleted = false
        pendingSetupAction = null
        val newClient = GeminiLiveClient()
        client = newClient

        val persona = prefs.getPersona()
        val prompt = PromptBuilder.build(
            userName = prefs.getUserName(),
            language = prefs.getLanguage(),
            fenrirStyle = prefs.getFenrirStyle(),
            persona = persona,
            memoryContext = com.jarvis.assistant.features.JarvisMemory.promptContext(context),
            energyContext = com.jarvis.assistant.features.EnergyAware.promptLine(context)
        )

        startSetupTimeout(newClient)
        newClient.connect(
            apiKey = apiKey,
            // Persona voice only: Jarvis=Fenrir, Angel=Aoede,
            // Anisha=Leda, Maya=Kore, Kuttus=Puck.
            voiceName = persona.voiceName,
            systemInstruction = prompt,
            includeTools = true,
            listener = object : GeminiLiveClient.Listener {
                private fun isCurrent() = active.get() && client === newClient

                override fun onSetupComplete() {
                    if (!isCurrent()) return
                    setupTimeoutJob?.cancel()
                    setupCompleted = true
                    setupCompleteAtMs = SystemClock.elapsedRealtime()
                    reconnectCount = 0
                    markActivity()
                    pendingSetupAction = decideSetupAction()
                    if (!pcmPlayer.isPlaying() && !toolRunning.get()) {
                        updateState(OrbState.LISTENING)
                    }
                }

                override fun onAudioChunk(pcmBytes: ByteArray) {
                    if (!isCurrent()) return
                    markActivity()
                    pcmPlayer.enqueue(pcmBytes)
                }

                override fun onInterrupted() {
                    if (!isCurrent()) return
                    markActivity()
                    clearSubtitle()
                    pcmPlayer.interrupt()
                    lastPlaybackEndMs = SystemClock.elapsedRealtime()
                    if (pendingVoiceReconnect.getAndSet(false)) {
                        reconnectQuietly(newClient)
                        return
                    }
                    if (!toolRunning.get()) updateState(OrbState.LISTENING)
                }

                override fun onTurnComplete() {
                    if (!isCurrent()) return
                    markActivity()
                    synchronized(subtitleLock) { userSubtitleText.setLength(0) }
                    synchronized(subtitleLock) {
                        val said = subtitleText.toString().trim()
                        if (said.isNotBlank()) {
                            com.jarvis.assistant.features.JarvisMemory.save(
                                context, prefs.getPersona().displayName, said
                            )
                        }
                    }
                    // A model turn finished after the creator question:
                    // that turn carried the creator answer + app offer,
                    // so a following user "yes" can arm the contact gate.
                    if (creatorAsked) creatorOfferTurnDone = true
                    if (!pcmPlayer.isPlaying() && !toolRunning.get()) {
                        updateState(OrbState.LISTENING)
                    }
                    if (pendingVoiceReconnect.getAndSet(false)) {
                        scope.launch {
                            pcmPlayer.awaitDrain(6_000L)
                            if (isCurrent()) reconnectQuietly(newClient)
                        }
                    }
                }

                override fun onInputTranscription(text: String) {
                    if (!isCurrent()) return
                    markActivity()
                    // v42 live subtitle: user words on any screen, in
                    // the language/script as recognized, partial+final.
                    if (text.isNotBlank()) {
                        val nowMs = SystemClock.elapsedRealtime()
                        synchronized(subtitleLock) {
                            if (nowMs - userSubtitleAtMs > 4_000L ||
                                pcmPlayer.isPlaying()
                            ) userSubtitleText.setLength(0)
                            val frag = text.trim()
                            val cur = userSubtitleText.toString()
                            if (!cur.endsWith(frag)) {
                                if (cur.isNotEmpty() && !cur.endsWith(" ")) {
                                    userSubtitleText.append(" ")
                                }
                                userSubtitleText.append(frag)
                                if (userSubtitleText.length > 240) {
                                    userSubtitleText.delete(
                                        0, userSubtitleText.length - 240
                                    )
                                }
                            }
                            userSubtitleAtMs = nowMs
                            com.jarvis.assistant.features.LiveSubtitleOverlay
                                .showUser(context, userSubtitleText.toString())
                        }
                    }
                    // User is speaking again: previous subtitle done.
                    if (text.isNotBlank() && !pcmPlayer.isPlaying()) clearSubtitle()
                    if (text.isNotBlank()) {
                        heardInputSinceSetup = true
                        // A new spoken command gets a fresh step budget;
                        // no task_done turn is needed any more.
                        if (!toolRunning.get()) toolDispatcher.resetStepBudget()
                    }
                    maybeReWakeFromTranscript(text)
                    if (text.isNotBlank()) {
                        com.jarvis.assistant.features.JarvisMemory
                            .save(context, "Ashik Bhaiya", text)
                    }
                    onUserTranscript(text)
                }

                override fun onOutputTranscription(text: String) {
                    if (!isCurrent()) return
                    // Fragments arrive as the words are spoken; append
                    // them so the subtitle rises word by word.
                    synchronized(subtitleLock) {
                        val cur = subtitleText.toString()
                        val frag = text.trim()
                        if (frag.isNotEmpty() && !cur.endsWith(frag)) {
                            if (cur.isNotEmpty() && !cur.endsWith(" ") &&
                                !frag.startsWith(" ")
                            ) subtitleText.append(" ")
                            subtitleText.append(frag)
                            if (subtitleText.length > 240) {
                                subtitleText.delete(0, subtitleText.length - 240)
                            }
                            onSubtitle(subtitleText.toString().trim())
                        }
                    }
                }

                override fun onToolCalls(calls: List<GeminiLiveClient.FunctionCallItem>) {
                    if (isCurrent()) handleToolCalls(calls, newClient)
                }

                override fun onGoAway() {
                    if (!isCurrent()) return
                    val now = SystemClock.elapsedRealtime()
                    // A goAway after a long healthy session is normal; rapid
                    // repeat goAways back off and eventually stop instead of
                    // reconnect-looping forever.
                    goAwayStrikes = if (now - lastGoAwayMs < GO_AWAY_RAPID_MS) {
                        goAwayStrikes + 1
                    } else 0
                    lastGoAwayMs = now
                    if (goAwayStrikes > MAX_GO_AWAY_STRIKES) {
                        onError("connection ended")
                        stopInternal(notify = true)
                        return
                    }
                    val backoff = (200L shl goAwayStrikes).coerceAtMost(2_000L)
                    scope.launch {
                        delay(backoff)
                        if (isCurrent()) reconnectQuietly(newClient)
                    }
                }

                override fun onClosed(code: Int, reason: String) {
                    if (!isCurrent()) return
                    if (code != 1000 && code != 1001) {
                        val note = if (reason.isNotBlank()) {
                            "ws $code ${reason.take(20)}"
                        } else "ws $code"
                        onError(note.lowercase())
                    }
                    stopInternal(notify = true)
                }

                override fun onFailure(errorSummary: String, isTransient: Boolean) {
                    if (!isCurrent()) return
                    if (isTransient && reconnectCount < MAX_RECONNECTS) {
                        reconnectCount++
                        val backoff = 200L * reconnectCount
                        scope.launch {
                            delay(backoff)
                            if (isCurrent()) reconnectQuietly(newClient)
                        }
                    } else {
                        onError(errorSummary)
                        stopInternal(notify = true)
                    }
                }
            }
        )
    }

    private fun clearSubtitle() {
        synchronized(subtitleLock) { subtitleText.setLength(0) }
        onSubtitle(null)
    }

    /**
     * Play the cached Fenrir greeting from the phone, instantly.
     * True when it played (server greeting must then be suppressed);
     * false only before the cache first exists, when the server
     * Fenrir greeting remains the fallback for that wake.
     */
    private fun playLocalGreetingIfCached(): Boolean {
        val pcm = FenrirClipCache.getGreetingPcm(
            context, prefs.getFenrirStyle(), prefs.getPersona()
        ) ?: return false
        localGreetingPlayed.set(true)
        synchronized(subtitleLock) {
            subtitleText.setLength(0)
            subtitleText.append(prefs.getPersona().greeting)
        }
        onSubtitle(prefs.getPersona().greeting)
        // 24 kHz mono 16-bit = 48 bytes/ms. Speech buffered before
        // this point is greeting echo / wake tail, discarded on flush.
        localGreetingEndMs = SystemClock.elapsedRealtime() + pcm.size / 48L + 200L
        pcmPlayer.enqueue(pcm)
        markActivity()
        return true
    }

    /**
     * Re-wake while Fenrir was speaking / a tool was running:
     * interrupt current speech and tools, restart from the beginning
     * with the greeting (cached clip instantly, server greeting only
     * if no cache yet), then listen on a fresh socket so no stale
     * model turn or tool response can leak into the new start.
     */
    /** Switch assistant mid-session (tap, tool, or spoken name):
     *  persist, interrupt, greet from the beginning in the new
     *  persona's voice/personality on a fresh socket. */
    fun restartWithPersona(persona: Persona) {
        prefs.setPersona(persona)
        FenrirClipCache.ensureAsync(context, prefs)
        if (!active.get()) return
        lastRestartMs.set(0L) // a deliberate switch is never cooled down
        restartFromReWake(persona)
    }

    private fun restartFromReWake(persona: Persona? = null) {
        if (!active.get()) return
        if (persona != null) prefs.setPersona(persona)
        val now = SystemClock.elapsedRealtime()
        val last = lastRestartMs.get()
        if (now - last < RESTART_COOLDOWN_MS) return
        if (!lastRestartMs.compareAndSet(last, now)) return
        reWakeDetector.suppressFor(RESTART_COOLDOWN_MS)
        partialPromptJob?.cancel(); partialPromptJob = null
        val jobsToCancel: List<Job>
        synchronized(toolJobsLock) {
            jobsToCancel = ArrayList(toolJobs)
            toolJobs.clear()
        }
        jobsToCancel.forEach { it.cancel() }
        toolDispatcher.cancel()
        toolDispatcher.resetTaskState()
        sessionGen.incrementAndGet()
        pendingToolBatches.set(0)
        toolRunning.set(false)
        onPhoneTaskRunning(false)
        outbound.clear()
        synchronized(preSetupAudio) { preSetupAudio.clear() }
        heardInputSinceSetup = false
        synchronized(transcriptLock) { rollingTranscript.setLength(0) }
        creatorAsked = false
        creatorOfferTurnDone = false
        reconnectCount = 0
        // Mic beep (sound #1) the moment a re-wake/switch is heard.
        com.jarvis.assistant.audio.ChimePlayer.playMicBeep()
        // Interrupt first, greet instantly, reconnect behind it. The
        // duck lease bridges the interrupt so video/call sound stays
        // down through the greeting instead of pumping back up.
        pcmPlayer.interrupt()
        audioRouter.duckLease(GREETING_DUCK_LEASE_MS)
        greetOnWake = true
        greetingSent.set(false)
        guardDone.set(false)
        synchronized(guardAudio) { guardAudio.reset() }
        localGreetingPlayed.set(false)
        val greetedLocally = playLocalGreetingIfCached()
        if (!greetedLocally) FenrirClipCache.ensureAsync(context, prefs)
        updateState(
            if (greetedLocally) OrbState.SPEAKING else OrbState.LISTENING
        )
        markActivity()
        reconnectQuietly(client)
    }

    /**
     * Transcription fallback for re-wake, only when the Vosk detector
     * is inactive (model not on the phone yet): a transcribed
     * "hey jarvis" / exact "jarvis" arriving while Fenrir speaks or
     * a tool runs restarts from the greeting. When the detector is
     * active it alone decides, so a lagging transcript of the
     * original command can never restart a healthy answer.
     */
    private fun maybeReWakeFromTranscript(text: String) {
        val fragment = text.lowercase().trim()
            .replace(Regex("""[^\p{L}\p{M}\p{N} ]+"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
        if (fragment.isEmpty()) return
        // Spoken switch ("Maya ko bulao", "মায়াকে ডাকো", bare name):
        // short utterance, different assistant, session settled (not
        // the wake utterance's own tail). Deterministic app-side, so
        // the switch happens even if the model would only roleplay it.
        val switchTo = PersonaSwitch.detect(fragment)
        if (switchTo != null && switchTo != prefs.getPersona() &&
            setupCompleted &&
            SystemClock.elapsedRealtime() - setupCompleteAtMs > 2_500L
        ) {
            restartWithPersona(switchTo)
            return
        }
        // Same-name re-wake fallback, only when the Vosk detector is
        // inactive (model not on the phone yet) and speech/tools run.
        if (reWakeDetector.isActive()) return
        if (!pcmPlayer.isPlaying() && !toolRunning.get()) return
        val current = prefs.getPersona()
        if (current.nameVariants.any {
                fragment == it || fragment.startsWith("hey $it")
            }
        ) {
            restartFromReWake(current)
        }
    }

    private fun decideSetupAction(): SetupAction {
        if (localGreetingPlayed.get()) {
            // The cached Fenrir greeting already played locally at
            // wake: suppress the duplicate server greeting, flush
            // only speech from after the greeting (its echo and the
            // wake-word tail are discarded), then listen.
            WakeHandoff.consume()
            greetingSent.set(true)
            return SetupAction(
                flushBufferedAudio = true,
                userText = null,
                flushAfterMs = localGreetingEndMs
            )
        }
        if (!greetingSent.get()) {
            val handoff = if (greetOnWake) {
                WakeHandoff.consume()
            } else {
                WakeHandoff.Handoff(null, false, false)
            }
            val trailingCommand = handoff.trailingCommand
            if (trailingCommand != null) {
                greetingSent.set(true)
                // Wake + command in one breath: the command text carries it;
                // buffered wake audio is discarded so it is not heard twice.
                return SetupAction(
                    flushBufferedAudio = false,
                    userText = "The user said right after the wake word: " +
                        "'$trailingCommand'. Do that or answer it now in Hindi. " +
                        "Do not greet first."
                )
            }
            if (handoff.viaPartial || handoff.hasTrailingSpeech) {
                // Partial wake / unrecognised trailing speech: a command
                // may already have been spoken right after the wake word
                // (part of it before the live mic even opened - that part
                // is unrecoverable, see WakeWordEngine). Never greet over
                // it: flush the buffered audio, listen immediately, and
                // only if nothing at all is heard ask for a repeat.
                greetingSent.set(true)
                scheduleMaybeMissedCommandPrompt(
                    commandKnownSpoken = handoff.hasTrailingSpeech
                )
                return SetupAction(flushBufferedAudio = true, userText = null)
            }
            if (greetOnWake && greetingSent.compareAndSet(false, true)) {
                return SetupAction(
                    flushBufferedAudio = false,
                    userText = "Wake word detected. Greet immediately in Hindi " +
                        "exactly: ${prefs.getPersona().greeting}. " +
                        "Say only that, then listen."
                )
            }
            greetingSent.set(true)
        }
        // Manual start / reconnect: keep only the recent buffered speech.
        return SetupAction(flushBufferedAudio = true, userText = null)
    }

    /**
     * After a partial/trailing wake, wait quietly: if the user is still
     * speaking the command, their audio + transcription reach the model
     * and its VAD turn handles it - no prompt is sent. Only when nothing
     * was transcribed and speech has stopped for a while do we prompt the
     * model to ask once (repeat / what work), instead of greeting blindly
     * or sitting silent until the silence watchdog ends the session.
     */
    private fun scheduleMaybeMissedCommandPrompt(commandKnownSpoken: Boolean) {
        val gen = sessionGen.get()
        partialPromptJob?.cancel()
        partialPromptJob = scope.launch {
            val hardDeadline =
                SystemClock.elapsedRealtime() + PARTIAL_PROMPT_MAX_WAIT_MS
            while (isActive && active.get() && gen == sessionGen.get()) {
                if (heardInputSinceSetup) return@launch
                val now = SystemClock.elapsedRealtime()
                val quietSince = maxOf(lastSpeechLevelAtMs, setupCompleteAtMs)
                if (setupCompleted && now - quietSince >= PARTIAL_PROMPT_QUIET_MS) break
                if (now >= hardDeadline) break
                delay(100L)
            }
            if (!active.get() || gen != sessionGen.get() ||
                !setupCompleted || heardInputSinceSetup
            ) {
                return@launch
            }
            val prompt = if (commandKnownSpoken) {
                "The user spoke a command right after the wake word but it " +
                    "was not heard clearly. Do not greet. Ask once briefly " +
                    "in Hindi to repeat it, then listen."
            } else {
                "The user said the wake word and may already have spoken " +
                    "a command right after it that was not heard. Do not " +
                    "greet. Ask once briefly in Hindi: " +
                    "${prefs.getPersona().greeting}. Then listen."
            }
            client?.sendClientUserText(prompt)
        }
    }

    /**
     * App-side developer-contact gate (transcript half; the dispatcher
     * holds the single-use consent). Arms only when, in this session, the
     * user first asked about the creator/developer and then - after the
     * model's offer turn, or at least a few seconds later in a separate
     * fragment - clearly said yes without a negation. A model call made
     * before that gets no numbers from the dispatcher. Limit: this relies
     * on input transcription arriving; if it is late/missing the tool
     * answers needs_user_yes, the model asks again, and the repeated yes
     * arms the gate for the second call.
     */
    private fun onUserTranscript(text: String) {
        val fragment = text.lowercase().trim()
        if (fragment.isEmpty()) return
        synchronized(transcriptLock) {
            rollingTranscript.append(' ').append(fragment)
            if (rollingTranscript.length > MAX_ROLLING_TRANSCRIPT_CHARS) {
                rollingTranscript.delete(
                    0, rollingTranscript.length - MAX_ROLLING_TRANSCRIPT_CHARS
                )
            }
            // A stale creator question must not let an unrelated later
            // "haan" arm the gate: the offer/yes exchange has to be one
            // fresh conversation thread.
            if (creatorAsked &&
                SystemClock.elapsedRealtime() - creatorAskedAtMs >
                CREATOR_QUESTION_MAX_AGE_MS
            ) {
                creatorAsked = false
                creatorOfferTurnDone = false
            }
            if (!creatorAsked) {
                val rolling = rollingTranscript.toString()
                if (CREATOR_QUESTION_MARKERS.any { rolling.contains(it) }) {
                    creatorAsked = true
                    creatorAskedAtMs = SystemClock.elapsedRealtime()
                    creatorOfferTurnDone = false
                }
                // A yes inside the creator-question turn itself never counts.
                return
            }
            val offerHeard = creatorOfferTurnDone ||
                SystemClock.elapsedRealtime() - creatorAskedAtMs >=
                CREATOR_OFFER_MIN_GAP_MS
            if (offerHeard && isAffirmation(fragment)) {
                toolDispatcher.armDeveloperContact()
                creatorAsked = false
                creatorOfferTurnDone = false
            }
        }
    }

    private fun isAffirmation(fragment: String): Boolean {
        val tokens = fragment.split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }.toSet()
        if (tokens.any { it in NEGATION_TOKENS }) return false
        if (AFFIRMATION_PHRASES.any { fragment.contains(it) }) return true
        return tokens.any { it in AFFIRMATION_TOKENS }
    }

    private fun startSetupTimeout(forClient: GeminiLiveClient) {
        setupTimeoutJob?.cancel()
        setupTimeoutJob = scope.launch {
            delay(SETUP_TIMEOUT_MS)
            if (!active.get() || client !== forClient || setupCompleted) return@launch
            if (reconnectCount < MAX_RECONNECTS) {
                reconnectCount++
                reconnectQuietly(forClient)
            } else {
                onError("connection timed out")
                stopInternal(notify = true)
            }
        }
    }

    private fun handleToolCalls(
        calls: List<GeminiLiveClient.FunctionCallItem>,
        fromClient: GeminiLiveClient
    ) {
        if (!active.get() || calls.isEmpty()) return
        val gen = sessionGen.get()
        pendingToolBatches.incrementAndGet()
        toolRunning.set(true)
        markActivity()
        updateState(OrbState.THINKING)
        // Serialize batches: a new toolCall can arrive while an earlier
        // batch is still running (long send/confirm waits). Phone actions
        // from two batches must never interleave, and responses must go
        // back in batch order, so every batch queues on the same mutex.
        val job = scope.launch {
            try {
                toolMutex.withLock {
                    if (!active.get() || gen != sessionGen.get()) return@withLock
                    markActivity()
                    val hasPhoneTask = calls.any { toolDispatcher.isPhoneTaskTool(it.name) }
                    if (hasPhoneTask) onPhoneTaskRunning(true)
                    val responses =
                        ArrayList<Pair<GeminiLiveClient.FunctionCallItem, JsonObject>>(calls.size)
                    try {
                        for (call in calls) {
                            if (!active.get() || gen != sessionGen.get()) break
                            // Every call gets a response, even on failure - a
                            // missing tool response leaves the model hanging.
                            val result = try {
                                toolDispatcher.dispatch(call.name, call.args)
                            } catch (e: Throwable) {
                                JsonObject().apply {
                                    addProperty("ok", false)
                                    addProperty("error", "tool_failed")
                                    addProperty(
                                        "message",
                                        (e.message ?: "tool error").take(120)
                                    )
                                }
                            }
                            responses.add(call to result)
                            markActivity()
                        }
                    } finally {
                        if (hasPhoneTask && pendingToolBatches.get() <= 1) {
                            onPhoneTaskRunning(false)
                        }
                    }
                    markActivity()
                    if (active.get() && gen == sessionGen.get() && responses.isNotEmpty()) {
                        val target = if (client === fromClient) fromClient else client
                        // Call just answered: keep the call sound
                        // ducked under Jarvis's confirmation speech.
                        if (responses.any { (call, result) ->
                                call.name == "answer_call" &&
                                    result.get("ok")?.takeIf { it.isJsonPrimitive }
                                        ?.let { runCatching { it.asBoolean }
                                            .getOrDefault(false) } == true
                            }
                        ) {
                            audioRouter.duckLease(ANSWER_DUCK_LEASE_MS, callLike = true)
                        }
                        val sent = target?.sendToolResponses(responses) ?: false
                        if (!sent && active.get() && gen == sessionGen.get()) {
                            delay(150L)
                            if (active.get() && gen == sessionGen.get()) {
                                client?.sendToolResponses(responses)
                            }
                        }
                        if (!pcmPlayer.isPlaying() && pendingToolBatches.get() <= 1) {
                            updateState(OrbState.LISTENING)
                        }
                    }
                }
            } finally {
                if (gen == sessionGen.get() &&
                    pendingToolBatches.decrementAndGet() <= 0
                ) {
                    pendingToolBatches.set(0)
                    toolRunning.set(false)
                }
            }
        }
        synchronized(toolJobsLock) { toolJobs.add(job) }
        job.invokeOnCompletion {
            synchronized(toolJobsLock) { toolJobs.remove(job) }
        }
    }

    private fun reconnectQuietly(fromClient: GeminiLiveClient?) {
        if (!active.get()) return
        if (fromClient != null && client !== fromClient) return // stale socket
        if (!reconnecting.compareAndSet(false, true)) return
        try {
            val apiKey = prefs.getApiKey() ?: run {
                stopInternal(notify = true)
                return
            }
            val old = client
            client = null
            setupCompleted = false
            runCatching { old?.close(1000, "reconnect") }
            if (active.get()) connectSocket(apiKey)
        } finally {
            reconnecting.set(false)
        }
    }

    private fun startSilenceWatchdog() {
        silenceWatchJob?.cancel()
        silenceWatchJob = scope.launch {
            while (isActive && active.get()) {
                delay(500L)
                // No focus-pause state any more: a call ringing or
                // running during the session does not freeze Jarvis;
                // ordinary silence still ends the session.
                val idleMs = SystemClock.elapsedRealtime() - lastActivityMs
                val busy = pcmPlayer.isPlaying() || toolRunning.get()
                if (!busy && idleMs >= SILENCE_TIMEOUT_MS) {
                    stopInternal(notify = true)
                    break
                }
            }
        }
    }

    private fun stopInternal(notify: Boolean) {
        if (!active.getAndSet(false)) return
        // Invalidate + cancel all session work, not just the socket:
        // queued tool batches must not run after stop, a running batch's
        // dispatcher future/confirmation prompts are cancelled, and the
        // maybe-missed-command prompt must not fire into a dead session.
        // (dispatch() blocks its thread in future.get, so coroutine
        // cancellation alone would not stop it - dispatcher.cancel() is
        // what unblocks it.)
        sessionGen.incrementAndGet()
        partialPromptJob?.cancel(); partialPromptJob = null
        val jobsToCancel: List<Job>
        synchronized(toolJobsLock) {
            jobsToCancel = ArrayList(toolJobs)
            toolJobs.clear()
        }
        jobsToCancel.forEach { it.cancel() }
        toolDispatcher.cancel()
        pendingToolBatches.set(0)
        toolRunning.set(false)
        silenceWatchJob?.cancel(); silenceWatchJob = null
        setupTimeoutJob?.cancel(); setupTimeoutJob = null
        senderJob?.cancel(); senderJob = null
        runCatching { client?.close(1000, "session_end") }
        client = null
        setupCompleted = false
        pendingSetupAction = null
        outbound.clear()
        synchronized(preSetupAudio) { preSetupAudio.clear() }
        micRecorder.stop()
        reWakeDetector.stop()
        pcmPlayer.stop()
        // Restores ducked stream volumes exactly, abandons focus,
        // and leaves a live call's mode/route untouched.
        audioRouter.release()
        localGreetingPlayed.set(false)
        onPhoneTaskRunning(false)
        onAudioLevel(0f)
        if (notify) onSessionFinished()
    }

    private fun markActivity() {
        lastActivityMs = SystemClock.elapsedRealtime()
    }

    private fun updateState(newState: OrbState) {
        currentState = newState
        onStateChanged(newState)
    }

    companion object {
        private const val SILENCE_TIMEOUT_MS = 30_000L
        private const val SPEECH_ACTIVITY_THRESHOLD = 0.008f // quiet speech counts
        private const val MAX_RECONNECTS = 2
        private const val SETUP_TIMEOUT_MS = 10_000L
        private const val ECHO_TAIL_MS = 300L
        private const val BARGE_IN_LEVEL = 0.30f
        private const val BARGE_IN_CHUNKS = 3 // ~60 ms of loud close speech
        private const val OUTBOUND_CAPACITY = 100 // 2 s of 20 ms chunks
        private const val PRE_SETUP_MAX_CHUNKS = 125 // ~2.5 s
        private const val PRE_SETUP_MAX_AGE_MS = 2_500L
        // Partial-wake listen window before asking for a repeat.
        private const val PARTIAL_PROMPT_QUIET_MS = 1_200L
        private const val PARTIAL_PROMPT_MAX_WAIT_MS = 8_000L
        private const val MAX_ROLLING_TRANSCRIPT_CHARS = 600
        // A yes this long after the creator question counts even if the
        // offer turn's turnComplete was missed/late; a yes in the same
        // breath as the question never does.
        private const val CREATOR_OFFER_MIN_GAP_MS = 4_000L
        private const val CREATOR_QUESTION_MAX_AGE_MS = 180_000L
        private val CREATOR_QUESTION_MARKERS = listOf(
            "kisne banaya", "kisne banai", "who made you", "who created you",
            "your developer", "developer kaun", "developer ke",
            "creator kaun", "banane wala", "ke baniyeche", "ke baniyese",
            "developer", "creator",
            "কে বানিয়েছে", "কে বানাইছে", "ডেভেলপার", "নির্মাতা",
            "किसने बअनीशा", "डेवलपर", "बनाने वाला"
        )
        private val AFFIRMATION_PHRASES = listOf(
            "app banana", "app banate", "app banano", "banate chai",
            "banana hai", "banwana hai", "theek hai", "thik ache",
            "বানাতে চাই", "অ্যাপ বানাতে", "बनाना है", "बनवाना"
        )
        private val AFFIRMATION_TOKENS = setOf(
            "haan", "haa", "yes", "bilkul", "chai", "chahiye",
            "হ্যাঁ", "হা", "চাই", "हाँ", "हा", "चाहिए"
        )
        private val NEGATION_TOKENS = setOf(
            "nahi", "nahin", "na", "no", "never", "mat",
            "না", "নাহ", "नहीं", "मत"
        )
        private const val GO_AWAY_RAPID_MS = 20_000L
        private const val MAX_GO_AWAY_STRIKES = 3
        private const val GREETING_DUCK_LEASE_MS = 4_500L
        private const val ANSWER_DUCK_LEASE_MS = 6_000L
        private const val RESTART_COOLDOWN_MS = 1_500L
    }
}
