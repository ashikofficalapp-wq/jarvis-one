package com.jarvis.assistant.service

import android.app.Notification
import android.app.PendingIntent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Keeps the latest notifications in memory so Jarvis can read them aloud on
 * request. Nothing leaves the phone except what the model is told when the
 * user asks — so OTP / banking / verification codes are redacted HERE, before
 * storage, and can never reach the model or be spoken.
 *
 * Also dedupes: re-posts and reconnect replays replace the same notification
 * (by system key) instead of stacking copies, removed notifications are
 * dropped, group summaries (duplicates of their children) are skipped, and
 * entries older than 24 h expire instead of being read as fresh.
 *
 * It also keeps the ANSWER action of a fresh incoming-call notification
 * (phone / IMO / Messenger / WhatsApp) so the answer_call tool can fire
 * it: those apps expose no Telecom API, their notification action (or
 * full-screen intent, opened for an accessibility tap) is the way in.
 * Only the action PendingIntent + package + time are kept - never the
 * caller name/number - and it expires / is dropped on removal.
 */
class JarvisNotificationListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName == packageName) return
        val notification = sbn.notification ?: return
        captureIncomingCallAction(sbn, notification)
        captureReplyAction(sbn, notification)
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = notification.extras ?: return
        val title = ex.getCharSequence("android.title")?.toString().orEmpty()
        var text = ex.getCharSequence("android.text")?.toString().orEmpty()
        if (text.isBlank()) {
            text = ex.getCharSequence("android.bigText")?.toString().orEmpty()
        }
        if (title.isBlank() && text.isBlank()) return
        val entry = Entry(
            key = sbn.key ?: "${sbn.packageName}|$title|$text",
            postedAtMs = if (sbn.postTime > 0) sbn.postTime else System.currentTimeMillis(),
            line = redact("${sbn.packageName}: $title - $text".trim())
        )
        synchronized(recent) {
            recent.removeAll { it.key == entry.key }
            recent.addFirst(entry)
            pruneLocked()
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        val key = sbn.key ?: return
        synchronized(recent) { recent.removeAll { it.key == key } }
        synchronized(callActions) { callActions.removeAll { it.key == key } }
        synchronized(replyActions) { replyActions.removeAll { it.key == key } }
        synchronized(ongoingCalls) { ongoingCalls.removeAll { it.key == key } }
    }

    /**
     * Store the answer action of an incoming-call notification. A
     * notification counts as an incoming call when Android marks it
     * CATEGORY_CALL / callType=incoming, its text says a call is coming
     * in, or it is from a known calling app and carries an
     * Answer/Accept/Receive action. Anything else is ignored, so a
     * stray "Accept" on some other notification is never fired.
     */
    private fun captureIncomingCallAction(
        sbn: StatusBarNotification,
        notification: Notification
    ) {
        val pkg = sbn.packageName.orEmpty()
        val ex = notification.extras
        val title = ex?.getCharSequence("android.title")?.toString().orEmpty()
        val text = ex?.getCharSequence("android.text")?.toString().orEmpty()
        val haystack = "$title $text".lowercase()
        // Notification.EXTRA_CALL_TYPE (API 31): 1 = incoming. Read by
        // name so this also works on older Android.
        val callType = runCatching { ex?.getInt("android.callType", 0) ?: 0 }
            .getOrDefault(0)
        val answerAction = notification.actions?.firstOrNull { action ->
            val label = action.title?.toString()?.trim()?.lowercase().orEmpty()
            label.isNotEmpty() && ANSWER_LABELS.any { label == it || label.startsWith("$it ") } &&
                DECLINE_LABELS.none { label.contains(it) }
        }
        // Ongoing-call notification (after answering): kept only as
        // proof for answer_call verification, never as an action.
        val hasEndAction = notification.actions?.any { action ->
            val label = action.title?.toString()?.trim()?.lowercase().orEmpty()
            END_LABELS.any { label == it || label.startsWith("$it ") }
        } == true
        val isOngoing = callType == 2 ||
            haystack.contains("ongoing call") ||
            haystack.contains("চলমান কল") ||
            (notification.category == Notification.CATEGORY_CALL && hasEndAction &&
                answerAction == null)
        if (isOngoing) {
            val ongoing = IncomingCallAction(
                key = sbn.key ?: "$pkg|ongoing",
                packageName = pkg,
                postedAtMs = if (sbn.postTime > 0) sbn.postTime
                    else System.currentTimeMillis(),
                answerIntent = null, openIntent = null
            )
            synchronized(ongoingCalls) {
                ongoingCalls.removeAll { it.key == ongoing.key }
                ongoingCalls.addFirst(ongoing)
                pruneOngoingLocked()
            }
            return
        }
        val isCall = notification.category == Notification.CATEGORY_CALL ||
            callType == 1 ||
            INCOMING_CALL_PHRASES.any { haystack.contains(it) } ||
            (pkg in CALL_PACKAGES && answerAction != null)
        if (!isCall) return
        val answerIntent = answerAction?.actionIntent
        val openIntent = if (answerIntent == null) notification.fullScreenIntent else null
        if (answerIntent == null && openIntent == null) return
        val entry = IncomingCallAction(
            key = sbn.key ?: "$pkg|call",
            packageName = pkg,
            postedAtMs = if (sbn.postTime > 0) sbn.postTime
                else System.currentTimeMillis(),
            answerIntent = answerIntent,
            openIntent = openIntent
        )
        synchronized(callActions) {
            callActions.removeAll { it.key == entry.key }
            callActions.addFirst(entry)
            pruneCallActionsLocked()
        }
    }

    override fun onListenerConnected() {
        connected = true
        // Replay of active notifications replaces by key, so reconnecting
        // never duplicates what is already stored.
        runCatching { activeNotifications?.forEach { onNotificationPosted(it) } }
    }

    override fun onListenerDisconnected() {
        connected = false
    }

    private data class Entry(val key: String, val postedAtMs: Long, val line: String)

    /** Answer/open PendingIntent of one incoming-call notification. */
    data class IncomingCallAction(
        val key: String,
        val packageName: String,
        val postedAtMs: Long,
        val answerIntent: PendingIntent?,
        val openIntent: PendingIntent?
    )

    /** Keep the inline-reply action of a message notification so a
     *  dictated reply can be sent straight from the notification. */
    private fun captureReplyAction(sbn: StatusBarNotification, notification: Notification) {
        val action = notification.actions?.firstOrNull {
            !it.remoteInputs.isNullOrEmpty()
        } ?: return
        val ex = notification.extras
        val title = ex?.getCharSequence("android.title")?.toString().orEmpty()
        val entry = ReplyAction(
            key = sbn.key ?: "${sbn.packageName}|$title",
            packageName = sbn.packageName.orEmpty(),
            title = title,
            postedAtMs = if (sbn.postTime > 0) sbn.postTime else System.currentTimeMillis(),
            action = action
        )
        synchronized(replyActions) {
            replyActions.removeAll { it.key == entry.key }
            replyActions.addFirst(entry)
            while (replyActions.size > 10) replyActions.removeLast()
        }
    }

    data class ReplyAction(
        val key: String,
        val packageName: String,
        val title: String,
        val postedAtMs: Long,
        val action: Notification.Action
    )

    companion object {
        @Volatile var connected = false
            private set

        private const val MAX_ENTRIES = 20
        private const val MAX_AGE_MS = 24 * 60 * 60_000L
        private val recent = ArrayDeque<Entry>()

        // Incoming-call answer actions: only while the call can still
        // be ringing (2 min), newest first, a handful at most.
        private const val CALL_ACTION_MAX_AGE_MS = 2 * 60_000L
        private const val CALL_ACTION_MAX = 4
        private val callActions = ArrayDeque<IncomingCallAction>()
        private val ongoingCalls = ArrayDeque<IncomingCallAction>()

        private val CALL_PACKAGES = setOf(
            "com.imo.android.imoim", "com.facebook.orca",
            "com.whatsapp", "com.whatsapp.w4b",
            "com.google.android.dialer", "com.android.dialer",
            "com.android.incallui", "com.android.server.telecom",
            "com.samsung.android.incallui", "com.miui.securitycenter"
        )
        private val ANSWER_LABELS = listOf(
            "answer", "accept", "receive", "join call", "answer call",
            "কল ধরুন", "কল ধরো", "ধরুন", "উত্তর দিন", "কল রিসিভ",
            "কলটি ধরুন", "रिसीव", "उत्तर दें", "कॉल उठाएं"
        )
        private val END_LABELS = listOf(
            "end call", "hang up", "end", "কল শেষ", "কল কাটুন", "কল শেষ করুন"
        )
        private val DECLINE_LABELS = listOf(
            "decline", "reject", "dismiss", "end", "hang up",
            "কেটে দিন", "বাতিল", "প্রত্যাখ্যান"
        )
        private val INCOMING_CALL_PHRASES = listOf(
            "incoming call", "incoming video call", "incoming voice call",
            "is calling", "calling you", "কল আসছে", "কল করছে",
            "ভিডিও কল আসছে"
        )

        /** Newest still-fresh incoming-call action, or null. */
        fun latestIncomingCallAction(
            maxAgeMs: Long = CALL_ACTION_MAX_AGE_MS
        ): IncomingCallAction? = synchronized(callActions) {
            pruneCallActionsLocked()
            val cutoff = System.currentTimeMillis() - maxAgeMs
            callActions.firstOrNull { it.postedAtMs >= cutoff }
        }

        fun clearIncomingCallAction(key: String) {
            synchronized(callActions) { callActions.removeAll { it.key == key } }
        synchronized(replyActions) { replyActions.removeAll { it.key == key } }
        }

        /** True while a fresh ongoing-call notification exists (for
         *  [packageName] when given) - answer_call verification. */
        fun hasOngoingCallNotification(packageName: String? = null): Boolean =
            synchronized(ongoingCalls) {
                pruneOngoingLocked()
                ongoingCalls.any {
                    packageName.isNullOrBlank() || it.packageName == packageName
                }
            }

        private fun pruneOngoingLocked() {
            // Ongoing notifications re-post while the call runs; one
            // not seen for 10 min is stale (missed removal).
            val cutoff = System.currentTimeMillis() - 10 * 60_000L
            ongoingCalls.removeAll { it.postedAtMs < cutoff }
            while (ongoingCalls.size > CALL_ACTION_MAX) ongoingCalls.removeLast()
        }

        private fun pruneCallActionsLocked() {
            val cutoff = System.currentTimeMillis() - CALL_ACTION_MAX_AGE_MS
            callActions.removeAll { it.postedAtMs < cutoff }
            while (callActions.size > CALL_ACTION_MAX) callActions.removeLast()
        }

        private val replyActions = ArrayDeque<ReplyAction>()

        /**
         * Reply to the newest message notification (optionally the
         * one whose sender/app matches [hint]) via its inline reply
         * action. True only if the reply intent was sent.
         */
        fun replyToLatest(
            context: android.content.Context,
            hint: String,
            message: String
        ): Boolean {
            val entry = synchronized(replyActions) {
                val cutoff = System.currentTimeMillis() - 6 * 60 * 60_000L
                val fresh = replyActions.filter { it.postedAtMs >= cutoff }
                if (hint.isBlank()) fresh.firstOrNull()
                else fresh.firstOrNull {
                    it.title.contains(hint, ignoreCase = true) ||
                        it.packageName.contains(hint, ignoreCase = true)
                } ?: fresh.firstOrNull()
            } ?: return false
            return runCatching {
                val inputs = entry.action.remoteInputs ?: return false
                val intent = android.content.Intent()
                val bundle = android.os.Bundle()
                for (input in inputs) bundle.putCharSequence(input.resultKey, message)
                android.app.RemoteInput.addResultsToIntent(inputs, intent, bundle)
                entry.action.actionIntent.send(context, 0, intent)
                true
            }.getOrDefault(false)
        }

        fun latest(limit: Int = 10): List<String> = synchronized(recent) {
            pruneLocked()
            recent.take(limit).map { it.line }
        }

        private fun pruneLocked() {
            val cutoff = System.currentTimeMillis() - MAX_AGE_MS
            recent.removeAll { it.postedAtMs < cutoff }
            while (recent.size > MAX_ENTRIES) recent.removeLast()
        }

        // Tier 1: words that mark a secret code. Every 4+ digit group in
        // such a notification is hidden.
        private val CODE_WORDS = listOf(
            "otp", "one-time", "one time password", "verification",
            "security code", "login code", "pin", "password", "passcode",
            "ওটিপি", "কোড", "পিন", "পাসওয়ার্ড", "ओटीपी", "कोड", "पिन"
        )

        // Tier 2: banking/mobile-money words. Amounts stay readable (the
        // user may ask how much arrived); transaction IDs and explicit
        // codes are still hidden by the rules below.
        private val BANK_WORDS = listOf(
            "bkash", "nagad", "rocket", "upay", "bank", "transaction",
            "trxid", "txn", "cash in", "cash out",
            "বিকাশ", "নগদ", "ব্যাংক", "बैंक"
        )

        /**
         * Redact secret codes before storage. Card-like numbers, explicit
         * "code is 123456" values and transaction IDs are hidden anywhere.
         * In a code-carrying notification (OTP/PIN/password...), every digit
         * group of 4+ (including spaced digits like "1 2 3 4 5 6" and
         * Bengali/Devanagari digits) is hidden. Ordinary numbers (time,
         * percent, amounts, small counts) otherwise stay readable.
         */
        fun redact(raw: String): String {
            var out = raw
            // Card / long account numbers anywhere.
            out = out.replace(Regex("""\b\d(?:[ -]?\d){12,18}\b"""), "[number hidden]")
            // Transaction IDs anywhere: "TrxID 9HX7K2P1".
            out = out.replace(
                Regex("""(?i)\b(trxid|txn\s*id|transaction\s*id)\b(\s*[:=]?\s*)[A-Za-z0-9]{6,}""")
            ) { m -> "${m.groupValues[1]}${m.groupValues[2]}[id hidden]" }
            // Explicit code values anywhere: "code: 123456", "OTP is 4321".
            out = out.replace(
                Regex(
                    """(?i)\b(otp|code|pin|password|passcode|ওটিপি|কোড|পিন|ओटीपी|कोड)\b(\s*(is|:|=|-|হলো|হচ্ছে)?\s*)[\d০-৯०-९]{3,10}\b"""
                )
            ) { m -> "${m.groupValues[1]}${m.groupValues[2]}[code hidden]" }
            val lower = out.lowercase()
            if (CODE_WORDS.any { containsWord(lower, it) }) {
                // Spaced-out digits first ("1 2 3 4 5 6"), then plain groups.
                out = out.replace(
                    Regex("""(?<!\d)(?:[\d০-৯०-९][ ]){3,}[\d০-৯०-९](?!\d)"""),
                    "[code hidden]"
                )
                out = out.replace(Regex("""[\d০-৯०-९]{4,}"""), "[code hidden]")
            } else if (BANK_WORDS.any { containsWord(lower, it) }) {
                // Banking without a code word: hide long digit runs (account
                // numbers) but keep amounts and short numbers readable.
                out = out.replace(Regex("""[\d০-৯०-९]{9,}"""), "[number hidden]")
            }
            return out
        }

        /** Whole-word match for ASCII (so "shopping" is not "pin"). */
        private fun containsWord(lowerText: String, word: String): Boolean =
            if (word.all { it.code < 128 }) {
                Regex("\\b" + Regex.escape(word) + "\\b").containsMatchIn(lowerText)
            } else {
                lowerText.contains(word)
            }
    }
}
