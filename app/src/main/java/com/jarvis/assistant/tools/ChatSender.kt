package com.jarvis.assistant.tools

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.google.gson.JsonObject
import com.jarvis.assistant.service.JarvisAccessibilityService

/**
 * Sends one dictated message inside a chat app (IMO first, generic otherwise).
 *
 * Standing rule: the user's dictated recipient + message IS the confirmation,
 * so this sends at once and never asks again. It stops only on a real safety
 * problem: wrong app in front, ambiguous/absent recipient, chat title that
 * does not prove the right person, an existing draft in the message box, a
 * send button that cannot be proven to be send, or a send that cannot be
 * verified. Passwords, PINs, OTPs and card numbers are never typed.
 */
class ChatSender(private val context: Context) {

    /**
     * @param expectedPackage package the dispatcher actually launched/verified
     *   (e.g. IMO com.imo.android.imoimhd). When present, the foreground app
     *   must be exactly this package before anything is tapped or typed.
     * @param appName dictated app name, used to derive the expected package
     *   set when [expectedPackage] is absent.
     */

    /** v46: open a chat only (no message). [query] is a name or a
     *  1-based visible-row number ("2 number chat"). Verified by
     *  composer/title after tap; ambiguous name never taps. */
    fun openChatOnly(queryRaw: String, appName: String = "imo"): JsonObject {
        val query = queryRaw.trim()
        if (query.isEmpty()) return fail("recipient_missing", "Chat name missing.")
        val service = JarvisAccessibilityService.instance
            ?: return fail("accessibility_disabled", "Phone control is off.")
        val expected = expectedPackages(null, appName)
        waitForExpectedApp(service, expected, 5_000L)
            ?: return fail("wrong_app", "Chat app is not in front.")
        if (isComposerVisible(service)) {
            runCatching { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
            Thread.sleep(700L)
        }
        val number = query.filter { it.isDigit() }.toIntOrNull()
            ?.takeIf { query.replace(Regex("[^0-9]"),"").length == query.count{it.isDigit()} && query.length <= 12 }
        if (number != null && number in 1..20) {
            val rows = visibleChatRows(service)
            val row = rows.getOrNull(number - 1)
                ?: return fail("row_not_found", "Only ${rows.size} chats visible.")
            if (!tapRowAndVerify(service, row.second)) return fail("tap_failed", "Chat tap failed.")
            return JsonObject().apply {
                addProperty("ok", true); addProperty("recipient", row.first)
                addProperty("hint", "Chat opened: ${row.first}")
            }
        }
        return when (val opened = openRecipientChat(service, query, expected)) {
            is OpenResult.Opened -> JsonObject().apply {
                addProperty("ok", true); addProperty("recipient", opened.fullName)
                addProperty("hint", "Chat opened: ${opened.fullName}")
            }
            is OpenResult.Ambiguous -> fail("recipient_ambiguous", "More than one chat matches '$query'.")
            OpenResult.NotFound -> fail("recipient_not_found", "No chat named '$query' found.")
            OpenResult.WrongApp -> fail("wrong_app", "Foreground app changed.")
        }
    }

    /** Visible chat rows top-to-bottom: (label, node), deduped by bounds. */
    private fun visibleChatRows(service: JarvisAccessibilityService): List<Pair<String, AccessibilityNodeInfo>> {
        val root = service.rootInActiveWindow ?: return emptyList()
        val screen = Rect(); root.getBoundsInScreen(screen)
        val skip = setOf("imo","chats","chat","search","calls","contacts","stories","more","খুঁজুন")
        val out = mutableListOf<Pair<String, AccessibilityNodeInfo>>()
        val seenBounds = HashSet<String>()
        for (node in collectNodes(service)) {
            if (!node.isClickable || !node.isVisibleToUser) continue
            val b = Rect(); node.getBoundsInScreen(b)
            if (b.width() < screen.width() * 0.45 || b.height() !in 60..360) continue
            if (b.top < screen.top + screen.height() * 0.12) continue
            if (b.bottom > screen.bottom - screen.height() * 0.06) continue
            val label = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                .firstOrNull { it.isNotBlank() }?.trim()
                ?: run {
                    var found: String? = null
                    fun walk(n: AccessibilityNodeInfo?) {
                        if (n == null || found != null) return
                        val t = n.text?.toString()?.trim()
                        if (!t.isNullOrBlank() && t.length in 2..60) { found = t; return }
                        for (i in 0 until n.childCount) walk(n.getChild(i))
                    }
                    walk(node); found
                } ?: continue
            if (label.lowercase() in skip) continue
            val key = "${b.top / 20}-${b.left / 20}"
            if (!seenBounds.add(key)) continue
            out.add(label to node)
        }
        return out.sortedBy { val b = Rect(); it.second.getBoundsInScreen(b); b.top }
    }

    fun sendChatMessage(
        recipientRaw: String,
        message: String,
        expectedPackage: String? = null,
        appName: String = "imo"
    ): JsonObject {
        val recipient = recipientRaw.trim()
        if (recipient.isEmpty()) return fail("recipient_missing", "Recipient name is missing. Ask the user once who to send to.")
        if (message.isBlank()) return fail("message_missing", "Message text is missing. Ask the user once what to send.")
        if (BlockedApps.isSensitiveTextInput(false, "message", message)) {
            return fail("blocked_text", "Typing passwords, PINs, OTPs, or payment card numbers is blocked. Tell the user in Hindi once.")
        }
        val service = JarvisAccessibilityService.instance
            ?: return fail("accessibility_disabled", "Phone control is off. Tell the user in Hindi once to enable Jarvis phone control in Settings.")

        val expected = expectedPackages(expectedPackage, appName)
        // Wrong-app check: the live root window package must be the expected
        // chat app. A stale lastForegroundPackage is never trusted alone.
        val fg = waitForExpectedApp(service, expected, 5_000L)
            ?: return fail(
                "wrong_app",
                "Expected chat app (${expected.joinToString(" or ")}) is not in front; " +
                    "foreground is ${liveForegroundPackage(service) ?: "unknown"}. Nothing was tapped or typed. Tell the user in Hindi once; do not loop."
            )
        if (BlockedApps.isBlockedAppOrPackage(fg, null)) {
            return fail("blocked_app", "Sensitive app is blocked.")
        }

        // Wrong-person rule: "Ali" must never silently mean the open
        // "Ali Hasan" chat. An already-open chat is accepted only on an
        // EXACT tolerant title match against the dictated name. A chat
        // opened from a candidate row is title-checked against that
        // row's resolved full name, tolerantly/fuzzily (titles add
        // emoji/status or drop a token), but the row itself was the
        // unique best match across the scrolled list and search
        // results — a tie at the top score stops as ambiguous before
        // any tap. No title proof, no typing.
        var resolvedRecipient = recipient
        val alreadyInChat = isInChatWith(service, recipient)
        if (!alreadyInChat) {
            if (findMessageField(service) != null) {
                // Inside some chat whose title does not exactly prove the
                // recipient: go back to the list and resolve the person
                // from candidate rows instead of trusting this title.
                runCatching {
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                }
                Thread.sleep(700L)
                if (expected.isNotEmpty() && liveForegroundPackage(service) !in expected) {
                    return fail(
                        "wrong_app",
                        "Foreground app changed away from the expected chat app. Nothing was sent. Tell the user in Hindi once; do not loop."
                    )
                }
            }
            when (val opened = openRecipientChat(service, recipient, expected)) {
                is OpenResult.Opened -> resolvedRecipient = opened.fullName
                is OpenResult.Ambiguous -> return fail(
                    "recipient_ambiguous",
                    "More than one chat matches '$recipient'. Ask the user once which one; do not send to anyone yet."
                )
                OpenResult.NotFound -> return fail(
                    "recipient_not_found",
                    "No chat named '$recipient' found. Ask the user once for the exact name; do not send to anyone else."
                )
                OpenResult.WrongApp -> return fail(
                    "wrong_app",
                    "Foreground app changed away from the expected chat app. Nothing was sent. Tell the user in Hindi once; do not loop."
                )
            }
        }
        // Title re-verify AFTER any tap (and also when a chat was already
        // open): exact proof for an already-open chat, tolerant/fuzzy
        // proof against the resolved full row name for an opened chat.
        if (!waitForChatTitle(service, resolvedRecipient, 4_000L, exactOnly = alreadyInChat)) {
            return fail(
                "recipient_not_verified",
                "Open chat title does not prove it is '$resolvedRecipient'. Nothing was typed or sent. Ask the user once; do not send to the wrong chat."
            )
        }
        val fgBeforeTyping = liveForegroundPackage(service)
        if (fgBeforeTyping == null ||
            (expected.isNotEmpty() && fgBeforeTyping !in expected)
        ) {
            return fail("wrong_app", "Foreground app changed before typing. Nothing was sent. Tell the user in Hindi once.")
        }

        val field = waitForMessageField(service, 5_000L)
            ?: return fail("message_field_not_found", "Could not find the message box in this chat. Tell the user in Hindi once; do not loop.")

        // Draft preservation: never clobber text the user already typed.
        val draft = existingFieldText(field)
        if (draft.isNotBlank() && draft.trim() != message.trim()) {
            return fail(
                "draft_present",
                "The message box already has other text typed. It was left untouched and nothing was sent. Tell the user in Hindi once that a draft is already there and ask what to do."
            )
        }

        // Fingerprint the bottom-row buttons BEFORE typing, so a mic button
        // that merely sits there can never be mistaken for send afterwards.
        val preButtons = bottomButtonFingerprints(service)
        val beforeCount = countMessageOccurrences(service, message)

        if (draft.trim() != message.trim() && !typeIntoField(service, field, message, allowReplace = false)) {
            // Typing may have failed because a draft appeared meanwhile.
            val nowDraft = findMessageField(service)?.let { existingFieldText(it) }.orEmpty()
            return if (nowDraft.isNotBlank() && nowDraft.trim() != message.trim()) {
                fail("draft_present", "The message box already has other text typed. It was left untouched and nothing was sent. Tell the user in Hindi once.")
            } else {
                fail("type_failed", "Could not type the message into the message box. Tell the user in Hindi once.")
            }
        }

        Thread.sleep(400L)
        val fgAfterTyping = liveForegroundPackage(service)
        if (fgAfterTyping == null ||
            (expected.isNotEmpty() && fgAfterTyping !in expected)
        ) {
            return fail("wrong_app", "Foreground app changed after typing. Send was not tapped. Tell the user in Hindi once.")
        }
        if (findMessageField(service) == null ||
            !titleMatches(service, resolvedRecipient, exactOnly = alreadyInChat)
        ) {
            return fail("recipient_not_verified", "Chat title no longer proves '$resolvedRecipient'. Send was not tapped. Tell the user in Hindi once.")
        }

        var sent = false
        repeat(2) { attempt ->
            checkInterrupted()?.let { return it }
            val sendNode = waitForSendButton(service, preButtons, 3_000L)
                ?: return fail(
                    "send_button_not_verified",
                    "Message is typed but no button could be proven to be the send button, so nothing was tapped. Tell the user in Hindi once to tap send; do not keep tapping."
                )
            if (!tapNode(service, sendNode)) {
                return fail("send_tap_failed", "Could not tap send. Tell the user in Hindi once.")
            }
            if (verifySent(service, message, beforeCount, 4_000L)) {
                sent = true
                return@repeat
            }
            // Retry once only if the exact text is still in the field AND no
            // new copy of the message appeared (first tap clearly missed).
            val stillTyped = fieldTextEquals(service, message)
            val noNewCopy = countMessageOccurrences(service, message) <= beforeCount
            if (attempt == 0 && stillTyped && noNewCopy) {
                Thread.sleep(300L)
            } else {
                return@repeat
            }
        }
        if (!sent) {
            return fail(
                "send_not_verified",
                "Send was tapped but neither a cleared message box nor a new copy of the message could be verified. Tell the user in Hindi once; do NOT send again."
            )
        }
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("message", "Message sent to $recipient and verified in the chat")
            addProperty("recipient", recipient)
            addProperty("verified", "true")
            addProperty("hint", "Done. Say once in Hindi that the message was sent to $recipient. Do NOT send again, do NOT ask confirmation, do NOT bring Jarvis to front.")
        }
    }

    private sealed class OpenResult {
        data class Opened(val fullName: String) : OpenResult()
        data class Ambiguous(val topScore: Int = 0) : OpenResult()
        object NotFound : OpenResult()
        object WrongApp : OpenResult()
    }

    private fun expectedPackages(expectedPackage: String?, appName: String): Set<String> {
        if (!expectedPackage.isNullOrBlank()) return setOf(expectedPackage)
        return when (appName.lowercase().trim()) {
            "imo", "emo", "imo hd", "ইমো" ->
                setOf("com.imo.android.imoimhd", "com.imo.android.imoim")
            "whatsapp", "হোয়াটসঅ্যাপ" -> setOf("com.whatsapp")
            "messenger", "facebook messenger", "মেসেঞ্জার" -> setOf("com.facebook.orca")
            "telegram", "টেলিগ্রাম" -> setOf("org.telegram.messenger")
            "instagram", "insta", "ইনস্টাগ্রাম" -> setOf("com.instagram.android")
            else -> emptySet()
        }
    }

    /** Live foreground package from the ACTIVE root window only. A null
     *  root means foreground is UNKNOWN and every check fails closed;
     *  the cached lastForegroundPackage is refreshed for other readers
     *  but is never trusted here — a stale cache must not prove the
     *  chat app is in front when it may have been left. */
    private fun liveForegroundPackage(service: JarvisAccessibilityService): String? {
        val rootPkg = runCatching {
            service.rootInActiveWindow?.packageName?.toString()
        }.getOrNull()?.takeIf { it.isNotBlank() }
        if (rootPkg != null) {
            JarvisAccessibilityService.lastForegroundPackage = rootPkg
        }
        return rootPkg
    }

    private fun waitForExpectedApp(
        service: JarvisAccessibilityService,
        expected: Set<String>,
        ms: Long
    ): String? {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            if (Thread.currentThread().isInterrupted) return null
            val fg = liveForegroundPackage(service)
            if (fg != null && fg != context.packageName) {
                // Unknown generic app: any non-Jarvis foreground is accepted
                // only when we have no expected set to check against.
                if (expected.isEmpty() || fg in expected) return fg
                // Wrong app is in front: keep waiting briefly in case the
                // chat app is still launching, then fail as wrong_app.
            }
            Thread.sleep(120L)
        }
        val fg = liveForegroundPackage(service)
        return fg?.takeIf {
            it.isNotBlank() && it != context.packageName &&
                (expected.isEmpty() || it in expected)
        }
    }

    /**
     * Find and open the recipient's chat. A name that exists in the app
     * must be found however it is written (Bengali script, English,
     * emoji, spelling variants), so this looks in order:
     * 1. visible chat list (exact unique match taps at once),
     * 2. chat list scrolled several screens, collecting scored matches,
     * 3. in-app search with name variants (full name, cleaned name,
     *    first token), scrolling the results too,
     * 4. chat list scrolled again from the top after search.
     * Only a UNIQUE best score is ever tapped; a tie at the top score
     * is ambiguous and stops before any tap, so fuzzy matching can
     * never silently choose between two people.
     */
    private fun openRecipientChat(
        service: JarvisAccessibilityService,
        recipient: String,
        expected: Set<String>
    ): OpenResult {
        // Still inside some chat (composer visible): there is no chat
        // list to search, and scrolling would scroll chat history.
        if (isComposerVisible(service)) return OpenResult.NotFound
        var sawAmbiguous = false
        val triedChosen = HashSet<String>()

        // 1) Visible chat list. Only an exact-tier unique row taps
        // immediately; a lower-tier unique row first goes through the
        // scroll scan so a second matching row below is not missed.
        when (val rows = recipientRows(service, recipient)) {
            is Rows.Ambiguous -> {
                if (rows.topScore >= 97) return OpenResult.Ambiguous(rows.topScore)
                sawAmbiguous = true
            }
            is Rows.One -> {
                if (rows.score >= 97) {
                    triedChosen.add(normalizedKey(rows.fullName))
                    if (tapRowAndVerify(service, rows.node)) {
                        return OpenResult.Opened(rows.fullName)
                    }
                }
            }
            Rows.None -> Unit
        }
        if (wrongApp(service, expected)) return OpenResult.WrongApp

        // 2) Scroll the chat list several screens before searching.
        when (val scan = scanByScrolling(service, recipient, expected, maxScrolls = 4)) {
            is ScanResult.One -> {
                if (triedChosen.add(normalizedKey(scan.fullName))) {
                    scrollBackToTop(service, expected)
                    when (val opened = tapChosenByScrolling(
                        service, scan.fullName, recipient, expected, maxScrolls = 5
                    )) {
                        is OpenResult.Opened -> return opened
                        is OpenResult.Ambiguous -> return opened
                        OpenResult.WrongApp -> return opened
                        OpenResult.NotFound -> Unit
                    }
                }
            }
            is ScanResult.Ambiguous -> sawAmbiguous = true
            ScanResult.WrongApp -> return OpenResult.WrongApp
            ScanResult.None -> Unit
        }
        if (wrongApp(service, expected)) return OpenResult.WrongApp

        // 3) In-app search, trying name variants. An exact-tier tie in
        // search results is final; a lower-tier tie may still be
        // resolved by a later variant or the final list scroll.
        for (variant in searchVariants(recipient)) {
            when (val result = searchInApp(service, recipient, variant, expected)) {
                is OpenResult.Opened -> return result
                is OpenResult.Ambiguous -> {
                    if (result.topScore >= 97) return result
                    sawAmbiguous = true
                }
                OpenResult.WrongApp -> return result
                OpenResult.NotFound -> Unit
            }
            if (wrongApp(service, expected)) return OpenResult.WrongApp
        }

        // 4) Scroll the chat list again after search, from the top:
        // search may have refreshed/reordered the list, and a row the
        // app's own search missed can still be found by scrolling.
        // Skipped when already ambiguous: rescrolling the same list
        // cannot disambiguate a tie.
        if (!sawAmbiguous) {
            scrollBackToTop(service, expected)
            when (val scan = scanByScrolling(service, recipient, expected, maxScrolls = 4)) {
                is ScanResult.One -> {
                    if (triedChosen.add(normalizedKey(scan.fullName))) {
                        scrollBackToTop(service, expected)
                        when (val opened = tapChosenByScrolling(
                            service, scan.fullName, recipient, expected, maxScrolls = 5
                        )) {
                            is OpenResult.Opened -> return opened
                            is OpenResult.Ambiguous -> return opened
                            OpenResult.WrongApp -> return opened
                            OpenResult.NotFound -> Unit
                        }
                    }
                }
                is ScanResult.Ambiguous -> sawAmbiguous = true
                ScanResult.WrongApp -> return OpenResult.WrongApp
                ScanResult.None -> Unit
            }
        }
        return if (sawAmbiguous) OpenResult.Ambiguous() else OpenResult.NotFound
    }

    private fun wrongApp(service: JarvisAccessibilityService, expected: Set<String>): Boolean =
        expected.isNotEmpty() && liveForegroundPackage(service) !in expected

    private fun normalizedKey(name: String): String =
        BlockedApps.normalizedNameTokens(name).joinToString(" ")

    /** Search strings to try, best first: the name as dictated, the
     *  emoji/punctuation-cleaned name, then the first token alone
     *  (apps often index only the first name, or the full dictated
     *  name carries a surname the chat title does not). */
    private fun searchVariants(recipient: String): List<String> {
        val variants = LinkedHashSet<String>()
        variants.add(recipient.trim())
        val cleaned = BlockedApps.tokensOf(recipient).joinToString(" ")
        if (cleaned.isNotBlank()) variants.add(cleaned)
        val firstToken = BlockedApps.tokensOf(recipient).firstOrNull()
        if (!firstToken.isNullOrBlank()) variants.add(firstToken)
        return variants.filter { it.isNotBlank() }
    }

    /**
     * One in-app search attempt with [variant]: open search, type the
     * variant, then apply the same unique-best-score rule to the
     * results, scrolling them several screens before deciding.
     */
    private fun searchInApp(
        service: JarvisAccessibilityService,
        recipient: String,
        variant: String,
        expected: Set<String>
    ): OpenResult {
        if (isComposerVisible(service)) return OpenResult.NotFound
        val searchNode = collectNodes(service)
            .filter { node ->
                val label = labelOf(node).lowercase()
                node.isVisibleToUser &&
                    (label.contains("search") || label.contains("খুঁজ") ||
                        label.contains("অনুসন্ধান")) &&
                    (node.isClickable || node.isEditable)
            }
            .minByOrNull { node ->
                val r = Rect(); node.getBoundsInScreen(r); r.top
            }
            ?: return OpenResult.NotFound
        if (!tapNode(service, searchNode)) return OpenResult.NotFound
        Thread.sleep(600L)
        // The search box is its own field kind: typing the recipient
        // name must land there, never in a message box (and the
        // message-field finder below must never return this box).
        val searchField = waitForSearchField(service, 2_500L)
        if (searchField == null ||
            !typeIntoField(service, searchField, variant, allowReplace = true, kind = FieldKind.SEARCH)
        ) {
            leaveSearch(service)
            return if (wrongApp(service, expected)) {
                OpenResult.WrongApp
            } else {
                OpenResult.NotFound
            }
        }
        Thread.sleep(1_200L)
        if (wrongApp(service, expected)) return OpenResult.WrongApp

        // Exact unique result taps at once; anything else goes through
        // the scroll scan of the results before deciding.
        when (val rows = recipientRows(service, recipient)) {
            is Rows.One -> {
                if (rows.score >= 97 && tapRowAndVerify(service, rows.node)) {
                    return OpenResult.Opened(rows.fullName)
                }
            }
            is Rows.Ambiguous -> {
                if (rows.topScore >= 97) {
                    leaveSearch(service)
                    return OpenResult.Ambiguous(rows.topScore)
                }
            }
            Rows.None -> Unit
        }
        return when (val scan = scanByScrolling(service, recipient, expected, maxScrolls = 3)) {
            is ScanResult.One -> {
                scrollBackToTop(service, expected, maxScrolls = 4)
                val opened = tapChosenByScrolling(
                    service, scan.fullName, recipient, expected, maxScrolls = 4
                )
                if (opened !is OpenResult.Opened && opened !is OpenResult.WrongApp) {
                    leaveSearch(service)
                }
                opened
            }
            is ScanResult.Ambiguous -> {
                leaveSearch(service)
                OpenResult.Ambiguous(scan.topScore)
            }
            ScanResult.WrongApp -> OpenResult.WrongApp
            ScanResult.None -> {
                leaveSearch(service)
                OpenResult.NotFound
            }
        }
    }

    private fun leaveSearch(service: JarvisAccessibilityService) {
        runCatching { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
        Thread.sleep(400L)
        // First back may only close the keyboard, leaving the search
        // text in place; back once more only while that text is still
        // there, never blindly (an extra back on the chat list would
        // leave the app).
        val field = findField(service, FieldKind.SEARCH)
        if (field != null && existingFieldText(field).isNotBlank() &&
            !isComposerVisible(service)
        ) {
            runCatching { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
            Thread.sleep(400L)
        }
    }

    private sealed class ScanResult {
        data class One(val fullName: String, val score: Int) : ScanResult()
        data class Ambiguous(val topScore: Int) : ScanResult()
        object None : ScanResult()
        object WrongApp : ScanResult()
    }

    /**
     * Scroll down up to [maxScrolls] screens, scoring the matching
     * rows on each screen (current screen included), and decide the
     * unique best name overall. The same row reappearing on the next
     * screen (scroll overlap) is the same candidate, not a tie; two
     * distinct names tied at the top score on any screen, or a
     * different name tying the best score on a later screen, is
     * ambiguous. A higher score found later beats an earlier tie.
     * Nothing is tapped here; the caller scrolls back and taps the
     * chosen row by its full name.
     */
    private fun scanByScrolling(
        service: JarvisAccessibilityService,
        recipient: String,
        expected: Set<String>,
        maxScrolls: Int
    ): ScanResult {
        var bestScore = -1
        var bestName: String? = null
        var ambiguous = false
        fun consider(matches: List<RowMatch>) {
            if (matches.isEmpty()) return
            val top = matches.maxOf { it.score }
            val topNames = matches.filter { it.score == top }
                .distinctBy { normalizedKey(it.fullName) }
            when {
                top > bestScore -> {
                    bestScore = top
                    bestName = topNames.first().fullName
                    ambiguous = topNames.size > 1
                }
                top == bestScore -> {
                    if (topNames.any { normalizedKey(it.fullName) != normalizedKey(bestName.orEmpty()) }) {
                        ambiguous = true
                    }
                }
            }
        }
        consider(recipientRowMatches(service, recipient))
        if (ambiguous && bestScore >= 97) return ScanResult.Ambiguous(bestScore)
        for (i in 1..maxScrolls) {
            if (wrongApp(service, expected)) return ScanResult.WrongApp
            if (isComposerVisible(service)) break
            val before = screenSignature(service)
            if (!scrollList(service, down = true)) break
            if (wrongApp(service, expected)) return ScanResult.WrongApp
            if (screenSignature(service) == before) break // end of list
            consider(recipientRowMatches(service, recipient))
            // An exact-tier tie cannot be beaten by scrolling further.
            if (ambiguous && bestScore >= 97) return ScanResult.Ambiguous(bestScore)
        }
        return when {
            ambiguous -> ScanResult.Ambiguous(bestScore)
            bestName != null -> ScanResult.One(bestName!!, bestScore)
            else -> ScanResult.None
        }
    }

    /**
     * Starting from the top, scroll down until the chosen row (exact
     * tolerant full-name match) is visible, then tap it and verify a
     * chat composer opened. Two distinct rows with that exact name on
     * one screen are ambiguous and neither is tapped.
     */
    private fun tapChosenByScrolling(
        service: JarvisAccessibilityService,
        chosenFullName: String,
        recipient: String,
        expected: Set<String>,
        maxScrolls: Int
    ): OpenResult {
        for (screen in 0..maxScrolls) {
            if (wrongApp(service, expected)) return OpenResult.WrongApp
            val rows = recipientRowMatches(service, recipient).filter {
                BlockedApps.isExactNameTolerant(it.fullName, chosenFullName)
            }
            if (rows.size > 1) return OpenResult.Ambiguous(rows.maxOf { it.score })
            if (rows.size == 1) {
                return if (tapRowAndVerify(service, rows.first().node)) {
                    OpenResult.Opened(rows.first().fullName)
                } else {
                    OpenResult.NotFound
                }
            }
            if (screen == maxScrolls || isComposerVisible(service)) break
            val before = screenSignature(service)
            if (!scrollList(service, down = true)) break
            if (screenSignature(service) == before) break
        }
        return OpenResult.NotFound
    }

    /** Scroll back towards the top until the screen stops changing. */
    private fun scrollBackToTop(
        service: JarvisAccessibilityService,
        expected: Set<String>,
        maxScrolls: Int = 6
    ) {
        for (i in 1..maxScrolls) {
            if (wrongApp(service, expected) || isComposerVisible(service)) return
            val before = screenSignature(service)
            if (!scrollList(service, down = false)) return
            if (screenSignature(service) == before) return
        }
    }

    /** One list scroll gesture (swipe up = further down the list). */
    private fun scrollList(service: JarvisAccessibilityService, down: Boolean): Boolean {
        val metrics = context.resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val startY = if (down) metrics.heightPixels * 0.78f else metrics.heightPixels * 0.32f
        val endY = if (down) metrics.heightPixels * 0.32f else metrics.heightPixels * 0.78f
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 380L))
            .build()
        com.jarvis.assistant.features.HandEffectOverlay.jarvisSwipe(context, x, startY, x, endY)
        val dispatched = runCatching {
            service.dispatchGesture(gesture, null, null)
        }.getOrDefault(false)
        Thread.sleep(750L)
        return dispatched
    }

    /** Cheap fingerprint of what is on screen, to detect list ends. */
    private fun screenSignature(service: JarvisAccessibilityService): String {
        val sb = StringBuilder()
        for (node in collectNodes(service)) {
            if (!node.isVisibleToUser) continue
            val label = labelOf(node).lineSequence().firstOrNull()?.trim().orEmpty()
            if (label.isEmpty()) continue
            val r = Rect(); node.getBoundsInScreen(r)
            sb.append(label).append('@').append(r.top).append(';')
            if (sb.length > 4_000) break
        }
        return sb.toString().hashCode().toString()
    }

    /**
     * Tap a candidate row and verify a chat actually opened (composer
     * in the lower part of the screen). If the tap opened something
     * else (profile page, menu), go back once — only when the screen
     * really changed, so a tap that did nothing never backs out of
     * the chat list.
     */
    private fun tapRowAndVerify(
        service: JarvisAccessibilityService,
        node: AccessibilityNodeInfo
    ): Boolean {
        val before = screenSignature(service)
        if (!tapNode(service, node)) return false
        if (waitForComposer(service, 4_500L)) return true
        if (screenSignature(service) != before && !isComposerVisible(service)) {
            runCatching {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            }
            Thread.sleep(500L)
        }
        return false
    }

    /** A message composer sits in the lower part of the screen; a
     *  search box at the top is never mistaken for one here. */
    private fun isComposerVisible(service: JarvisAccessibilityService): Boolean {
        val field = findMessageField(service) ?: return false
        val r = Rect(); field.getBoundsInScreen(r)
        return r.top > context.resources.displayMetrics.heightPixels / 3
    }

    private fun waitForComposer(service: JarvisAccessibilityService, ms: Long): Boolean {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            if (isComposerVisible(service)) return true
            Thread.sleep(150L)
        }
        return isComposerVisible(service)
    }

    private data class RowMatch(
        val node: AccessibilityNodeInfo,
        val fullName: String,
        val score: Int
    )

    private data class RowCluster(
        val centerX: Int,
        val centerY: Int,
        var best: RowMatch
    )

    private sealed class Rows {
        data class One(
            val node: AccessibilityNodeInfo,
            val fullName: String,
            val score: Int
        ) : Rows()
        data class Ambiguous(val topScore: Int) : Rows()
        object None : Rows()
    }

    /** Visible-screen decision: unique best score, tie, or none. */
    private fun recipientRows(service: JarvisAccessibilityService, recipient: String): Rows {
        val matches = recipientRowMatches(service, recipient)
        if (matches.isEmpty()) return Rows.None
        val top = matches.maxOf { it.score }
        val winners = matches.filter { it.score == top }
        return if (winners.size == 1) {
            Rows.One(winners.first().node, winners.first().fullName, top)
        } else {
            Rows.Ambiguous(top)
        }
    }

    /**
     * Distinct chat rows on the current screen matching the recipient,
     * each with its [BlockedApps.nameMatchScore]. Rows do NOT need a
     * clickable ancestor: many chat apps expose the name as a plain
     * text node inside a non-clickable container, and [tapNode]'s
     * live-node gesture fallback taps it. Nested nodes of one row
     * (name, preview, duplicate labels) are clustered by row band so
     * one row never counts twice, while side-by-side rows stay
     * distinct. Long labels are rejected so a message preview that
     * merely mentions the name is not a candidate row.
     */
    private fun recipientRowMatches(
        service: JarvisAccessibilityService,
        recipient: String
    ): List<RowMatch> {
        // Inside an open chat there is no chat list: title/header/
        // bubble nodes are never recipient rows.
        if (isComposerVisible(service)) return emptyList()
        val screenH = context.resources.displayMetrics.heightPixels
        val recipientTokens = BlockedApps.normalizedNameTokens(recipient).size
        val scored = ArrayList<RowMatch>()
        for (node in collectNodes(service)) {
            if (!node.isVisibleToUser || node.isEditable) continue
            val fullName = labelOf(node).lineSequence().firstOrNull()?.trim().orEmpty()
            if (fullName.isEmpty() || fullName.length > 64) continue
            // A name, not a sentence: at most a few tokens beyond the
            // dictated name (surname, status already folded away).
            val labelTokens = BlockedApps.normalizedNameTokens(fullName).size
            if (labelTokens == 0 || labelTokens > recipientTokens + 3 || labelTokens > 8) {
                continue
            }
            val score = BlockedApps.nameMatchScore(fullName, recipient) ?: continue
            val r = Rect(); node.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0 || r.height() > screenH / 3) continue
            scored.add(RowMatch(node, fullName, score))
        }
        if (scored.isEmpty()) return emptyList()
        // Best score first; within a score prefer a clickable row node
        // (direct click beats gesture), then the fuller name.
        val sorted = scored.sortedWith(
            compareByDescending<RowMatch> { it.score }
                .thenByDescending { hasClickableAncestor(it.node) }
                .thenByDescending { it.fullName.length }
        )
        val clusters = ArrayList<RowCluster>()
        for (match in sorted) {
            val r = Rect(); match.node.getBoundsInScreen(r)
            val cx = r.centerX(); val cy = r.centerY()
            val cluster = clusters.firstOrNull { c ->
                kotlin.math.abs(c.centerY - cy) < 84 &&
                    kotlin.math.abs(c.centerX - cx) < 260
            }
            if (cluster == null) {
                clusters.add(RowCluster(cx, cy, match))
            } else if (match.score == cluster.best.score &&
                !hasClickableAncestor(cluster.best.node) &&
                hasClickableAncestor(match.node)
            ) {
                // Same row, same score: tap the clickable node, keep
                // the best-scored full name for title verification.
                cluster.best = RowMatch(match.node, cluster.best.fullName, match.score)
            }
        }
        return clusters.map { it.best }
    }

    private fun hasClickableAncestor(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 5) {
            if (current.isClickable) return true
            current = current.parent
            hops++
        }
        return false
    }

    private fun isInChatWith(service: JarvisAccessibilityService, recipient: String): Boolean {
        if (!isComposerVisible(service)) return false
        // EXACT tolerant title only: an already-open "Ali Hasan" chat
        // never proves a dictated "Ali".
        return titleMatches(service, recipient, exactOnly = true)
    }

    private fun titleMatches(
        service: JarvisAccessibilityService,
        recipient: String,
        exactOnly: Boolean
    ): Boolean {
        val screenH = context.resources.displayMetrics.heightPixels
        val recipientTokens = BlockedApps.normalizedNameTokens(recipient).size
        return collectNodes(service).any { node ->
            if (!node.isVisibleToUser || node.isEditable) return@any false
            val rect = Rect(); node.getBoundsInScreen(rect)
            if (rect.top >= screenH / 5 || rect.height() !in 1..(screenH / 6)) {
                return@any false
            }
            val title = labelOf(node).lineSequence().firstOrNull()?.trim().orEmpty()
            if (title.isEmpty() || title.length > 64) return@any false
            val titleTokens = BlockedApps.normalizedNameTokens(title).size
            if (titleTokens == 0 || titleTokens > recipientTokens + 3) return@any false
            // Exact mode (already-open chat): "Ali" never matches an
            // "Ali Hasan" title. Resolved mode (row was opened): the
            // title is checked tolerantly/fuzzily against the resolved
            // full row name, since titles add emoji/status or drop a
            // token the row showed. Emoji, status text ("online") and
            // Bengali/English spelling variants count either way.
            if (exactOnly) {
                BlockedApps.isExactNameTolerant(title, recipient)
            } else {
                BlockedApps.nameTitleMatches(title, recipient)
            }
        }
    }

    private fun waitForChatTitle(
        service: JarvisAccessibilityService,
        recipient: String,
        ms: Long,
        exactOnly: Boolean
    ): Boolean {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            if (isComposerVisible(service) &&
                titleMatches(service, recipient, exactOnly)
            ) return true
            Thread.sleep(150L)
        }
        return isComposerVisible(service) && titleMatches(service, recipient, exactOnly)
    }

    private enum class FieldKind { MESSAGE, SEARCH }

    /** Search-labelled editable (hint/description/view-id), any language. */
    private fun isSearchField(node: AccessibilityNodeInfo): Boolean {
        val label = labelOf(node)
        val viewId = node.viewIdResourceName.orEmpty().lowercase()
        return BlockedApps.containsTokenRun(label, "search") ||
            BlockedApps.containsTokenRun(label, "খুঁজুন") ||
            BlockedApps.containsTokenRun(label, "অনুসন্ধান") ||
            viewId.contains("search")
    }

    private fun findField(
        service: JarvisAccessibilityService,
        kind: FieldKind
    ): AccessibilityNodeInfo? {
        val fields = collectNodes(service).filter { node ->
            node.isVisibleToUser && node.isEditable && !node.isPassword && node.isEnabled
        }
        if (fields.isEmpty()) return null
        return when (kind) {
            FieldKind.SEARCH ->
                // Search box: search-labelled first, else topmost editable
                // (search bars sit at the top; a message box never does).
                fields.filter { isSearchField(it) }
                    .minByOrNull { val r = Rect(); it.getBoundsInScreen(r); r.top }
                    ?: fields.minByOrNull { val r = Rect(); it.getBoundsInScreen(r); r.top }
            FieldKind.MESSAGE -> {
                // A search field is NEVER the message box, even when its
                // hint says "type to search" and the real message box has
                // a blank/"Aa" hint. Among the rest, message-hinted and
                // lowest on screen wins.
                val messageFields = fields.filter { !isSearchField(it) }
                messageFields.maxWithOrNull(
                    compareBy<AccessibilityNodeInfo> { node ->
                        val hint = labelOf(node).lowercase()
                        if (hint.contains("message") || hint.contains("মেসেজ")) 1 else 0
                    }.thenBy { node ->
                        val r = Rect(); node.getBoundsInScreen(r); r.top
                    }
                )
            }
        }
    }

    private fun findMessageField(service: JarvisAccessibilityService): AccessibilityNodeInfo? =
        findField(service, FieldKind.MESSAGE)

    private fun waitForSearchField(
        service: JarvisAccessibilityService,
        ms: Long
    ): AccessibilityNodeInfo? {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            findField(service, FieldKind.SEARCH)?.let { return it }
            Thread.sleep(150L)
        }
        return findField(service, FieldKind.SEARCH)
    }

    private fun waitForMessageField(service: JarvisAccessibilityService, ms: Long): AccessibilityNodeInfo? {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            findMessageField(service)?.let { return it }
            Thread.sleep(150L)
        }
        return findMessageField(service)
    }

    /** Real typed text in the field, excluding hint text some apps expose
     *  through the text property when the field is empty. */
    private fun existingFieldText(field: AccessibilityNodeInfo): String {
        val text = field.text?.toString().orEmpty()
        if (text.isBlank()) return ""
        val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            field.hintText?.toString().orEmpty()
        } else ""
        if (hint.isNotBlank() && text.trim() == hint.trim()) return ""
        val desc = field.contentDescription?.toString().orEmpty()
        if (desc.isNotBlank() && text.trim() == desc.trim() &&
            (desc.contains("message", true) || desc.contains("type", true) ||
                desc.contains("search", true) || desc.contains("মেসেজ"))
        ) return ""
        return text
    }

    private fun typeIntoField(
        service: JarvisAccessibilityService,
        field: AccessibilityNodeInfo,
        text: String,
        allowReplace: Boolean,
        kind: FieldKind = FieldKind.MESSAGE
    ): Boolean {
        com.jarvis.assistant.features.HandEffectOverlay.jarvisClickNode(context, field)
        runCatching { field.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        runCatching { field.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        Thread.sleep(200L)
        // Re-find the SAME kind of field: recipient search text must never
        // be verified/pasted against the message box, or vice versa.
        val fresh = findField(service, kind) ?: field
        if (fresh.isPassword) return false
        val existing = existingFieldText(fresh)
        if (!allowReplace && existing.isNotBlank() && existing.trim() != text.trim()) {
            return false // draft: never clobber
        }
        if (existing.trim() == text.trim()) return true
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (runCatching { fresh.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)) {
            Thread.sleep(200L)
            if (fieldTextEquals(service, text, kind)) return true
        }
        // Clipboard paste fallback ONLY into an empty field, so the pasted
        // text can never be appended to an existing draft.
        val beforePaste = findField(service, kind)?.let { existingFieldText(it) }.orEmpty()
        if (beforePaste.isNotBlank()) return fieldTextEquals(service, text, kind)
        return runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("jarvis", text)
            if (Build.VERSION.SDK_INT >= 33) {
                clip.description.extras = PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
            }
            cm.setPrimaryClip(clip)
            val target = findField(service, kind) ?: fresh
            if (existingFieldText(target).isNotBlank()) return@runCatching false
            target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            Thread.sleep(200L)
            fieldTextEquals(service, text, kind)
        }.getOrDefault(false)
    }

    private fun fieldTextEquals(
        service: JarvisAccessibilityService,
        text: String,
        kind: FieldKind = FieldKind.MESSAGE
    ): Boolean {
        val field = findField(service, kind) ?: return false
        return existingFieldText(field).trim() == text.trim()
    }

    /** Fingerprints of clickable buttons in the message-field band, keyed by
     *  coarse bounds, captured before typing. */
    private fun bottomButtonFingerprints(service: JarvisAccessibilityService): Map<String, String> {
        val field = findMessageField(service) ?: return emptyMap()
        val fr = Rect(); field.getBoundsInScreen(fr)
        val out = HashMap<String, String>()
        for (node in collectNodes(service)) {
            if (!node.isVisibleToUser || node.isEditable) continue
            if (!node.isClickable && node.parent?.isClickable != true) continue
            val r = Rect(); node.getBoundsInScreen(r)
            if (r.centerY() !in (fr.top - 48)..(fr.bottom + 48)) continue
            out[boundsKey(r)] = fingerprint(node)
        }
        return out
    }

    private fun boundsKey(r: Rect): String =
        "${r.left / 16},${r.top / 16},${r.right / 16},${r.bottom / 16}"

    private fun fingerprint(node: AccessibilityNodeInfo): String {
        val r = Rect(); node.getBoundsInScreen(r)
        return listOf(
            labelOf(node).lowercase().trim(),
            node.className?.toString().orEmpty(),
            node.viewIdResourceName.orEmpty(),
            node.isEnabled.toString(),
            node.isSelected.toString(),
            node.isChecked.toString(),
            r.width().toString(),
            r.height().toString()
        ).joinToString("|")
    }

    private fun waitForSendButton(
        service: JarvisAccessibilityService,
        preButtons: Map<String, String>,
        ms: Long
    ): AccessibilityNodeInfo? {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            findSendButton(service, preButtons)?.let { return it }
            Thread.sleep(150L)
        }
        return findSendButton(service, preButtons)
    }

    private fun findSendButton(
        service: JarvisAccessibilityService,
        preButtons: Map<String, String>
    ): AccessibilityNodeInfo? {
        val field = findMessageField(service) ?: return null
        // Send is only considered while our exact text is in the field.
        if (existingFieldText(field).isBlank()) return null
        val fieldRect = Rect(); field.getBoundsInScreen(fieldRect)
        val nodes = collectNodes(service).filter {
            it.isVisibleToUser && it.isEnabled && !it.isEditable
        }
        val micLabels = listOf("mic", "microphone", "voice", "record", "audio")
        val excluded = micLabels + listOf(
            "emoji", "sticker", "attach", "camera", "photo", "gallery",
            "plus", "gift", "more", "gif"
        )
        // 1) Known send labels first (exact, never "send money") — but
        // only inside the message-field band, on the send side of the
        // field. A "Send" label elsewhere (top bar, bubble, menu) is
        // never the send button.
        nodes.firstOrNull { node ->
            val label = labelOf(node)
            val lower = label.lowercase().trim()
            val r = Rect(); node.getBoundsInScreen(r)
            (BlockedApps.isExactLabel(label, "send") ||
                BlockedApps.isExactLabel(label, "send message") ||
                lower == "পাঠান" || lower == "পাঠাও") &&
                hasClickableAncestor(node) &&
                r.centerY() in (fieldRect.top - 40)..(fieldRect.bottom + 40) &&
                r.centerX() > fieldRect.centerX() &&
                r.right >= fieldRect.right - 24 &&
                r.width() in 16..300 && r.height() in 16..300
        }?.let { return it }

        // 2) Button at the right edge / inside the right end of the field
        // in the same band (IMO: the mic button inside the right end of
        // the message box BECOMES send once text is present, which is
        // already proven above). A button still labelled mic/voice/record
        // (or emoji/attach/camera/...) is NEVER tapped. Prefer a button
        // that changed versus before typing (mic turning into send); if
        // none changed visibly, the rightmost unlabelled button flush
        // with the field's right edge is send while text is present.
        val insideZonePx = (88 * context.resources.displayMetrics.density).toInt()
        val candidates = nodes.filter { node ->
            val r = Rect(); node.getBoundsInScreen(r)
            val label = labelOf(node).lowercase()
            hasClickableAncestor(node) &&
                r.left >= fieldRect.right - insideZonePx &&
                r.centerX() > fieldRect.centerX() &&
                r.centerY() in (fieldRect.top - 40)..(fieldRect.bottom + 40) &&
                r.width() in 24..260 && r.height() in 24..260 &&
                excluded.none { label.contains(it) }
        }
        val changed = candidates.filter { node ->
            val r = Rect(); node.getBoundsInScreen(r)
            val before = preButtons[boundsKey(r)]
            before == null || before != fingerprint(node)
        }
        changed.maxByOrNull { node ->
            val r = Rect(); node.getBoundsInScreen(r); r.left
        }?.let { return it }
        return candidates.filter { node ->
            val r = Rect(); node.getBoundsInScreen(r)
            // Flush with the right edge: inside the right end of the box
            // or immediately right of it, never a mid-box icon.
            r.right >= fieldRect.right - 32 || r.left >= fieldRect.right - 24
        }.maxByOrNull { node ->
            val r = Rect(); node.getBoundsInScreen(r); r.centerX()
        }
    }

    /** Distinct on-screen copies of the exact message (clustered so nested
     *  nodes for one bubble count once). */
    private fun countMessageOccurrences(service: JarvisAccessibilityService, message: String): Int {
        val target = message.trim()
        val centers = ArrayList<Pair<Int, Int>>()
        for (node in collectNodes(service)) {
            if (!node.isVisibleToUser || node.isEditable) continue
            val label = labelOf(node).trim()
            val isCopy = label == target ||
                label.startsWith("$target\n") ||
                Regex("""^${Regex.escape(target)}\s+\d{1,2}:\d{2}""").containsMatchIn(label)
            if (!isCopy) continue
            val r = Rect(); node.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0) continue
            val cx = r.centerX(); val cy = r.centerY()
            if (centers.none { (ox, oy) -> kotlin.math.abs(ox - cx) < 48 && kotlin.math.abs(oy - cy) < 48 }) {
                centers.add(cx to cy)
            }
        }
        return centers.size
    }

    /**
     * Success is EITHER signal after the send tap: the message box cleared
     * OR a new copy of the message appeared in the chat. Some apps clear
     * the box without the bubble being readable yet, others show the
     * bubble while the box still holds text briefly; requiring both made
     * real sends report as failed. A pre-existing identical message alone
     * (count not increased, box still full) is never reported as sent.
     */
    private fun verifySent(
        service: JarvisAccessibilityService,
        message: String,
        beforeCount: Int,
        ms: Long
    ): Boolean {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            val field = findMessageField(service)
            val fieldCleared = field != null && existingFieldText(field).isBlank()
            val newCopy = countMessageOccurrences(service, message) > beforeCount
            if (fieldCleared || newCopy) return true
            Thread.sleep(200L)
        }
        val field = findMessageField(service)
        return (field != null && existingFieldText(field).isBlank()) ||
            countMessageOccurrences(service, message) > beforeCount
    }

    private fun tapNode(service: JarvisAccessibilityService, node: AccessibilityNodeInfo): Boolean {
        com.jarvis.assistant.features.HandEffectOverlay.jarvisClickNode(context, node)
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 5) {
            if (current.isClickable && current.isEnabled && runCatching {
                    current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }.getOrDefault(false)
            ) return true
            current = current.parent
            hops++
        }
        // Gesture fallback only at a LIVE re-found node with the same
        // bounds and label in the active window. If the row/button was
        // recycled or moved, there is no blind gesture at stale bounds.
        val r = Rect(); node.getBoundsInScreen(r)
        if (r.width() <= 0 || r.height() <= 0) return false
        val wantedLabel = labelOf(node).trim()
        val live = collectNodes(service).firstOrNull { candidate ->
            if (!candidate.isVisibleToUser || !candidate.isEnabled) return@firstOrNull false
            val cr = Rect(); candidate.getBoundsInScreen(cr)
            cr == r && labelOf(candidate).trim() == wantedLabel
        } ?: return false
        val liveRect = Rect(); live.getBoundsInScreen(liveRect)
        val path = Path().apply {
            moveTo(liveRect.centerX().toFloat(), liveRect.centerY().toFloat())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
            .build()
        return runCatching { service.dispatchGesture(gesture, null, null) }.getOrDefault(false)
    }

    private fun collectNodes(service: JarvisAccessibilityService): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>(384)
        var visited = 0
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || out.size >= 900 || ++visited > 2500) return
            out.add(node)
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        // ACTIVE window only. Inactive windows (split-screen pane behind,
        // leftover popup, previous app) are never merged in: a recipient
        // row, title, field or send button from an inactive window is
        // not in front of the user and must never be tapped/typed into.
        runCatching { service.rootInActiveWindow }.getOrNull()?.let { walk(it) }
        return out
    }

    private fun labelOf(node: AccessibilityNodeInfo): String {
        val text = node.text?.toString().orEmpty()
        if (text.isNotBlank()) return text
        val desc = node.contentDescription?.toString().orEmpty()
        if (desc.isNotBlank()) return desc
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString().orEmpty()
        } else ""
    }

    private fun checkInterrupted(): JsonObject? =
        if (Thread.currentThread().isInterrupted) {
            fail("cancelled", "Stopped by user. Do not send again unless the user asks again.")
        } else null

    private fun fail(error: String, hint: String): JsonObject = JsonObject().apply {
        addProperty("ok", false)
        addProperty("error", error)
        addProperty("hint", hint)
    }
}
