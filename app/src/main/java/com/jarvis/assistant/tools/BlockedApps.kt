package com.jarvis.assistant.tools

/**
 * Code-enforced safety checks for blocked apps, sensitive fields/content,
 * risky labels, and strict label/name matching.
 *
 * Matching rule used everywhere in tools: exact match first, then whole-token
 * match. A substring inside a longer word is NEVER a match, so "Ali" does not
 * match "Alina" and "Send" does not match "Send money".
 */
object BlockedApps {

    private val BLOCKED_KEYWORDS = listOf(
        "bank", "banking", "wallet", "payment", "paypal", "paytm", "phonepe",
        "gpay", "tez", "venmo", "cashapp", "zelle", "stripe", "bhim", "upi",
        "credential", "authenticator", "totp", "authy", "1password",
        "bitwarden", "lastpass", "dashlane", "keepass", "password",
        "passcode", "binance", "coinbase", "metamask", "robinhood",
        "zerodha", "groww",
        // Bangladesh mobile money / banking (name or package fragment).
        "bkash", "bikash", "nagad", "upay", "dbbl", "dutch bangla",
        "dutch-bangla", "islami bank", "sonali bank", "brac bank",
        "city bank", "eastern bank", "pubali", "janata bank", "agrani",
        "rupali bank", "trust bank", "prime bank", "one bank",
        "meghna bank", "midland bank", "shahjalal islami", "jamuna bank",
        "premier bank", "southeast bank", "dhaka bank", "mercantile bank",
        "ncc bank", "exim bank", "bank asia", "basic bank", "krishi bank",
        "karmasangsthan", "ansar vdp", "mutual trust", "uttara bank",
        "national bank", "padma bank", "modhumoti", " NRB", "nrbc",
        "বিকাশ", "নগদ", "রকেট", "উপায়", "ব্যাংক"
    )

    private val BLOCKED_PACKAGES = setOf(
        "com.google.android.apps.walletnfcrel",
        "com.google.android.apps.nbu.paisa.user",
        "com.phonepe.app",
        "net.one97.paytm",
        "in.org.npci.upiapp",
        "com.paypal.android.p2pmobile",
        "com.venmo",
        "com.squareup.cash",
        "com.google.android.apps.authenticator2",
        "com.authy.authy",
        "com.azure.authenticator",
        "com.agilebits.onepassword",
        "com.x8bit.bitwarden",
        "com.lastpass.lpandroid",
        "com.dashlane",
        "keepass2android.keepass2android",
        // Bangladesh mobile money. A wrong/unknown package string here is
        // harmless; the keyword check above is the second line of defence.
        "com.bKash.customerapp",
        "com.bkash.customerapp",
        "com.bkash.business",
        "com.konasl.nagad",
        "com.dbbl.mbs.apps.main",
        "bd.com.upay.customer",
        "com.upay.customer",
        "com.rocket.customer",
        "com.dutchbanglabank.rocket",
        "com.celloscope.ibbl",
        "com.ibbl.ibanking",
        "com.bracbank.astitva",
        "com.citybank.citytouch",
        "com.sonalibank.sonaliepay",
        "com.agrani.agraniapp",
        "com.janatabank.janataapp",
        "com.pubalibank.pubaliapp",
        "com.easternbank.skybanking",
        "com.ucb.ucbapp",
        "com.trustbank.trustapp",
        "com.mutualtrustbank.mtbapp"
    ).map { it.lowercase() }.toSet()

    private val SENSITIVE_FIELD_HINTS = listOf(
        "password", "passcode", "pin", "pincode", "cvv", "cvc", "security code",
        "card number", "credit card", "debit card", "ssn", "aadhaar", "otp",
        "one-time", "one time code", "verification code",
        "পাসওয়ার্ড", "পিন", "ওটিপি"
    )

    private val RISKY_TAP_LABELS = listOf(
        "confirm payment", "place order", "checkout", "purchase", "transfer",
        "publish", "unsend", "delete", "remove", "send", "post", "pay",
        "buy", "order", "book", "confirm", "pay now", "send money",
        // Permission / install / account-exit actions are never tapped on
        // the model's say-so alone: the app-side dialog confirms first.
        "allow", "grant", "install", "uninstall", "logout", "log out",
        "sign out",
        // Bengali equivalents of the same actions.
        "অনুমতি দিন", "অনুমতি", "মঞ্জুর করুন", "মঞ্জুর",
        "ইনস্টল করুন", "ইনস্টল", "আনইনস্টল করুন", "আনইনস্টল",
        "লগ আউট", "লগআউট", "সাইন আউট"
    )

    // Extra words that turn a benign label into a different, riskier action.
    private val DANGEROUS_EXTRA_TOKENS = setOf(
        "money", "payment", "pay", "delete", "remove", "order", "buy",
        "checkout", "transfer", "call", "video", "all", "now", "forever",
        "account", "password", "pin", "otp"
    )

    fun isBlockedAppOrPackage(packageName: String?, appName: String? = null): Boolean {
        val pkg = packageName?.lowercase().orEmpty()
        val app = appName?.lowercase().orEmpty()
        if (pkg in BLOCKED_PACKAGES) return true
        // "rocket" alone is a common word (games etc.): block it only as an
        // app name / package token for the BD mobile-money app, not as a
        // substring of an unrelated longer word.
        if (app == "rocket" || app.startsWith("rocket ") ||
            pkg.split('.').any { it == "rocket" }
        ) return true
        return BLOCKED_KEYWORDS.any { kw ->
            val k = kw.trim().lowercase()
            k.isNotEmpty() && (pkg.contains(k) || app.contains(k))
        }
    }

    fun isSensitiveTextInput(isPasswordNode: Boolean, nodeLabel: String, textToType: String): Boolean {
        if (isPasswordNode) return true
        // Whole-token hint match only: "pin" must not fire on "typing",
        // "shopping", "pinned" or "spin" (substring false positive), while
        // "Enter PIN" / "PIN code" still block.
        if (SENSITIVE_FIELD_HINTS.any { containsTokenRun(nodeLabel, it) }) return true
        return isSensitiveContent(textToType)
    }

    /**
     * True when the text itself carries a secret: a card number (Luhn), or an
     * OTP / PIN / password / CVV value stated with its keyword. A normal
     * sentence that merely mentions the word ("pin ta pathao") with no value
     * is not blocked; a stated value always is. Used for chat messages, SMS
     * and generic typing alike — secrets are never typed or sent.
     */
    fun isSensitiveContent(text: String): Boolean {
        if (text.isBlank()) return false
        if (containsLuhnCardNumber(text)) return true
        val lower = text.lowercase()
        val keyword = "(otp|one[- ]?time (?:code|password)|verification code|" +
            "password|passcode|pin|cvv|cvc|security code|পাসওয়ার্ড|পিন|ওটিপি)"
        // keyword followed (within a few words) by a digit/alphanumeric value
        if (Regex("""\b$keyword\b[^0-9a-z]{0,12}(?:is|:|=|হলো|হচ্ছে)?\s*[0-9]{3,}""")
                .containsMatchIn(lower)
        ) return true
        // value first, then keyword: "123456 is my otp"
        if (Regex("""\b[0-9]{4,8}\b[^0-9a-z]{0,12}(?:is\s+)?(?:my\s+|the\s+)?$keyword\b""")
                .containsMatchIn(lower)
        ) return true
        // explicit password assignment with a non-numeric value
        if (Regex("""\b(password|passcode|পাসওয়ার্ড)\b\s*(?:is|:|=|হলো)\s*\S{3,}""")
                .containsMatchIn(lower)
        ) return true
        return false
    }

    fun isRiskyTapLabel(label: String): Boolean {
        if (label.isBlank() || label.trim() == "(no label)") return false
        // Whole-token run match (not a word-boundary regex, which never matches around
        // Bengali script): "allow" fires on "Allow all" but "install" does
        // not fire inside "uninstall" as a substring — uninstall is its
        // own risky token above.
        return RISKY_TAP_LABELS.any { risky -> containsTokenRun(label, risky) }
    }

    /** True when [phrase]'s tokens appear as a contiguous run in [text]. */
    fun containsTokenRun(text: String, phrase: String): Boolean {
        val a = tokensOf(text)
        val b = tokensOf(phrase)
        if (a.isEmpty() || b.isEmpty() || b.size > a.size) return false
        return (0..a.size - b.size).any { a.subList(it, it + b.size) == b }
    }

    /** Normalized whole tokens: lowercase, punctuation dropped, unicode kept. */
    fun tokensOf(s: String): List<String> =
        s.lowercase()
            .replace(Regex("""[^\p{L}\p{M}\p{N}]+"""), " ")
            .trim()
            .split(Regex("""\s+"""))
            .filter { it.isNotEmpty() }

    fun isExactLabel(label: String, provided: String): Boolean {
        val a = tokensOf(label)
        val b = tokensOf(provided)
        return a.isNotEmpty() && a == b
    }

    /**
     * Strict label match for tapping/typing: exact, or the provided tokens are
     * a whole-token prefix/contiguous run of the label AND every extra token
     * is benign. "Send" matches "Send message" but never "Send money";
     * "Ali" never matches "Alina".
     */
    fun labelsMatch(label: String, provided: String): Boolean {
        val a = tokensOf(label)
        val b = tokensOf(provided)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        if (b.size > a.size) return false
        // provided must appear as a contiguous whole-token run
        var start = -1
        for (i in 0..a.size - b.size) {
            if (a.subList(i, i + b.size) == b) { start = i; break }
        }
        if (start < 0) return false
        val extras = a.filterIndexed { idx, _ -> idx < start || idx >= start + b.size }
        return extras.none { it in DANGEROUS_EXTRA_TOKENS }
    }

    /**
     * Person/chat name match, ONE WAY only: the dictated recipient's tokens
     * must be a whole-token prefix of the full label ("Ali" may resolve to
     * the single candidate "Ali Hasan"). The reverse NEVER matches:
     * recipient "Ali Hasan" does not match a row/contact titled just "Ali"
     * (that Ali may be Ali Rahman). Never a substring match ("Ali" !~
     * "Alina"). Callers must still check ambiguity when more than one
     * distinct candidate matches, and must verify the opened chat title
     * EXACTLY against the resolved full name before sending.
     */
    fun namesMatch(label: String, recipient: String): Boolean {
        val a = tokensOf(label)
        val b = tokensOf(recipient)
        if (a.isEmpty() || b.isEmpty() || b.size > a.size) return false
        return a.subList(0, b.size) == b
    }

    // Status words apps append to a chat title/row ("Rahim online",
    // "Rahim - active now"). They are never part of the person's name.
    private val NAME_STATUS_TOKENS = setOf(
        "online", "offline", "active", "now", "last", "seen", "typing",
        "অনলাইন", "অফলাইন", "সক্রিয়"
    )

    // Relation/honorific words (in folded form: bhai/vai/ভাই all fold to
    // "ba") the user adds when speaking ("Rahim bhai") or a row carries
    // ("Rahim Bhai 💀"). Dropped only when a real name token remains, so a
    // chat literally named just "Bhai"/"Mama" still matches itself. If
    // dropping one merges two distinct rows, they tie and the caller
    // stops as ambiguous instead of picking one.
    private val NAME_HONORIFIC_TOKENS = setOf(
        "ba", "apa", "apu", "caca", "mama", "kala", "fupu", "dada",
        "nana", "dadi", "nani", "uncle", "anti", "sir", "madam", "hujur"
    )

    /**
     * Tolerant person-name tokens: emoji/punctuation already drop out in
     * [tokensOf]; status and honorific words are removed and each token
     * is folded/canonicalised so Bengali-script and English spellings of
     * the same name compare equal (রহিম = Rahim, আশিক = Ashik, ph/f,
     * ee/i, double letters, Md = Mohammad, Eslam = Islam). A leading
     * Md/Mohammad is dropped when other name tokens remain ("Md Rahim"
     * the chat is usually just "Rahim", and vice versa). This only
     * widens WHICH rows match; callers must still take the unique best
     * score and stop on a tie, so a tolerant match can never silently
     * pick between two people.
     */
    fun normalizedNameTokens(name: String): List<String> {
        val folded = tokensOf(name)
            .filter { it !in NAME_STATUS_TOKENS }
            .map { canonicalNameToken(foldNameToken(it)) }
            .filter { it.isNotEmpty() }
        val withoutHonorific = folded.filter { it !in NAME_HONORIFIC_TOKENS }
        val base = withoutHonorific.ifEmpty { folded }
        val withoutMd = if (base.size > 1) base.filter { it != "mohammad" } else base
        return withoutMd.ifEmpty { base }
    }

    /** Common Bangladeshi name spelling variants, in folded form. */
    private fun canonicalNameToken(t: String): String = when (t) {
        // Md / Mohd / Mohammad / Muhammad / Mohammed (folded forms).
        "md", "mahd", "mahamad", "muhamad", "mahamed", "muhamed" -> "mohammad"
        "eslam" -> "islam"
        "ahmad" -> "ahmed"
        "aktar" -> "akter"
        // Hossain folds to "hasan"; Hussain/Hosen fold to these.
        "husan", "hasen" -> "hasan"
        // Sheikh / Shaikh / Seikh (folded forms).
        "sek", "sak" -> "sheikh"
        // Chowdhury / Chaudhury (folded forms).
        "cawduri", "caduri" -> "chowdhury"
        "sarker" -> "sarkar"
        "rehman", "rahaman" -> "rahman"
        "begam" -> "begum"
        "mian" -> "mia"
        else -> t
    }

    /** Exact person match, tolerant to emoji, status text, spelling and
     *  token order ("Hasan Rahim" title = dictated "Rahim Hasan"). */
    fun isExactNameTolerant(label: String, recipient: String): Boolean {
        val a = normalizedNameTokens(label)
        val b = normalizedNameTokens(recipient)
        return a.isNotEmpty() && (a == b || a.sorted() == b.sorted())
    }

    /**
     * Scored tolerant person-name match, or null for no match. Higher is
     * a better match; callers must act only on a UNIQUE best score and
     * stop as ambiguous on a tie at the top score.
     *
     * Tiers: 100 exact, 97 same tokens any order, 92 every dictated
     * token present in the label in any order (first name only, surname
     * only, "Rahim" -> "Rahim Hasan 💀"), 84 label is a shorter form of
     * the dictated name containing its first token ("Md Rahim Hasan"
     * dictated, chat titled "Rahim" or "Rahim Hasan"), then fuzzy tiers
     * (78/74, 72/68) allowing edit distance 1 on tokens of 4+ letters
     * and 2 on tokens of 7+ letters, same first letter, total edits
     * at most 2. A single dictated token is stricter (distance 1 needs
     * 6+ letters, 2 needs 9+) so "Rahim" never fuzzy-matches "Rahima".
     * Emoji never matter (they drop out of tokenisation), and Bengali
     * script vs English spelling is folded before comparing, so a name
     * that exists in the app is found however it is written.
     */
    fun nameMatchScore(label: String, recipient: String): Int? {
        val a = normalizedNameTokens(label)
        val b = normalizedNameTokens(recipient)
        if (a.isEmpty() || b.isEmpty()) return null
        if (a == b) return 100
        if (a.sorted() == b.sorted()) return 97
        // Every dictated token present in the label, any order.
        if (b.size <= a.size && bestTokenPenalty(a, b, strictSingle = b.size == 1) == 0) {
            return 92
        }
        // Label is a shorter form of the dictated name. It must contain
        // the dictated first token (or at least two tokens), so a chat
        // titled only with a common surname ("Hasan") never resolves a
        // dictated "Rahim Hasan".
        if (a.size < b.size && (b.first() in a || a.size >= 2) &&
            bestTokenPenalty(b, a, strictSingle = a.size == 1) == 0
        ) {
            return 84
        }
        // Fuzzy: every dictated token matches a distinct label token.
        if (b.size <= a.size) {
            val penalty = bestTokenPenalty(a, b, strictSingle = b.size == 1)
            if (penalty != null && penalty in 1..2) return 82 - 4 * penalty
        }
        // Fuzzy shorter label, same first-token guard as the exact tier.
        if (a.size < b.size && (b.first() in a || a.size >= 2 ||
                fuzzyTokenPenalty(a.first(), b.first(), strictSingle = false) != null)
        ) {
            val penalty = bestTokenPenalty(b, a, strictSingle = a.size == 1)
            if (penalty != null && penalty in 1..2) return 76 - 4 * penalty
        }
        return null
    }

    /** Tolerant person match at any tier; see [nameMatchScore]. Callers
     *  that can see several candidates must compare scores and stop on
     *  a tie instead of using this boolean alone. */
    fun namesMatchTolerant(label: String, recipient: String): Boolean =
        nameMatchScore(label, recipient) != null

    /**
     * Open-chat title proof against the RESOLVED full name of the row
     * that was opened: exact/any-order, token-subset and fuzzy tiers of
     * [nameMatchScore] all count, because titles add emoji/status or
     * drop a token the row showed (and vice versa). This is only safe
     * against the resolved row name; against a merely dictated first
     * name it would bless the wrong "Rahim Hasan" chat, so callers keep
     * [isExactNameTolerant] for an already-open chat.
     */
    fun nameTitleMatches(label: String, resolvedFullName: String): Boolean =
        nameMatchScore(label, resolvedFullName) != null

    /**
     * Minimum total edit penalty matching every token of [wanted] to a
     * distinct token of [pool], or null when some wanted token has no
     * acceptable match. Penalty 0 means every wanted token is present
     * exactly. Fuzzy matches need an exact anchor token unless every
     * wanted token is long (5+), so two short near-misses never combine
     * into a different person.
     */
    private fun bestTokenPenalty(
        pool: List<String>,
        wanted: List<String>,
        strictSingle: Boolean
    ): Int? {
        if (wanted.isEmpty() || wanted.size > pool.size || pool.size > 16) return null
        var best: Int? = null
        fun dfs(idx: Int, usedMask: Int, penalty: Int, exactCount: Int) {
            if (penalty > 2) return
            if (best != null && penalty >= best!!) return
            if (idx == wanted.size) {
                if (penalty == 0 || exactCount >= 1 ||
                    wanted.all { it.length >= 5 }
                ) {
                    best = penalty
                }
                return
            }
            for (j in pool.indices) {
                if (usedMask and (1 shl j) != 0) continue
                val p = fuzzyTokenPenalty(pool[j], wanted[idx], strictSingle)
                    ?: continue
                dfs(
                    idx + 1, usedMask or (1 shl j), penalty + p,
                    exactCount + if (p == 0) 1 else 0
                )
            }
        }
        dfs(0, 0, 0, 0)
        return best
    }

    /** Edit penalty for one token pair, or null if too different. */
    private fun fuzzyTokenPenalty(
        labelToken: String,
        dictatedToken: String,
        strictSingle: Boolean
    ): Int? {
        if (labelToken == dictatedToken) return 0
        if (labelToken.first() != dictatedToken.first()) return null
        val distance = editDistance(labelToken, dictatedToken)
        val minLen = minOf(labelToken.length, dictatedToken.length)
        val allowed = if (strictSingle) {
            when {
                minLen >= 9 -> 2
                minLen >= 6 -> 1
                else -> 0
            }
        } else {
            when {
                minLen >= 7 -> 2
                minLen >= 4 -> 1
                else -> 0
            }
        }
        return if (distance in 1..allowed) distance else null
    }

    private fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(
                    prev[j] + 1,
                    curr[j - 1] + 1,
                    prev[j - 1] + cost
                )
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }

    private fun foldNameToken(token: String): String {
        var t = transliterateBengali(token)
        t = t.replace("ph", "f").replace("bh", "b").replace("dh", "d")
            .replace("th", "t").replace("kh", "k").replace("gh", "g")
            .replace("sh", "s").replace("ch", "c").replace("jh", "j")
            .replace("zh", "j").replace('z', 'j').replace('v', 'b')
            .replace("ee", "i").replace("oo", "u").replace("aa", "a")
            .replace("ai", "a").replace("au", "o").replace("ei", "e")
            .replace("ck", "k").replace("x", "ks").replace('q', 'k')
            .replace('y', 'i').replace('o', 'a')
        // Collapse doubled letters (Rahhim -> Rahim) and drop a trailing h.
        t = t.replace(Regex("(.)\\1+"), "$1")
        if (t.length > 2 && t.endsWith("h")) t = t.dropLast(1)
        return t
    }

    /** Rough Bengali -> Latin transliteration for name comparison only. */
    private fun transliterateBengali(token: String): String {
        if (token.none { it in '\u0980'..'\u09FF' }) return token
        val map = mapOf(
            'অ' to "o", 'আ' to "a", 'ই' to "i", 'ঈ' to "i", 'উ' to "u",
            'ঊ' to "u", 'এ' to "e", 'ঐ' to "ai", 'ও' to "o", 'ঔ' to "au",
            'ক' to "k", 'খ' to "kh", 'গ' to "g", 'ঘ' to "gh", 'ঙ' to "ng",
            'চ' to "c", 'ছ' to "ch", 'জ' to "j", 'ঝ' to "jh", 'ঞ' to "n",
            'ট' to "t", 'ঠ' to "th", 'ড' to "d", 'ঢ' to "dh", 'ণ' to "n",
            'ত' to "t", 'থ' to "th", 'দ' to "d", 'ধ' to "dh", 'ন' to "n",
            'প' to "p", 'ফ' to "f", 'ব' to "b", 'ভ' to "bh", 'ম' to "m",
            'য' to "j", 'র' to "r", 'ল' to "l", 'শ' to "s", 'ষ' to "s",
            'স' to "s", 'হ' to "h", '়' to "",
            'া' to "a", 'ি' to "i", 'ী' to "i", 'ু' to "u", 'ূ' to "u",
            'ে' to "e", 'ৈ' to "ai", 'ো' to "o", 'ৌ' to "au",
            'ং' to "ng", 'ঃ' to "h", 'ঁ' to "", '্' to "", 'ৃ' to "ri"
        )
        // Bengali consonants carry an inherent vowel (রহিম = ro-hi-m):
        // add it when no vowel sign/virama follows and it is not final,
        // so রহিম folds to the same key as Rahim/Rohim.
        val consonants = "কখগঘঙচছজঝঞটঠডঢণতথদধনপফবভমযরলশষসহ"
        val vowelSigns = "ািীুূেৈোৌৃ্"
        val sb = StringBuilder()
        for ((i, ch) in token.withIndex()) {
            sb.append(map[ch] ?: ch.toString())
            if (ch in consonants && i < token.length - 1 &&
                token[i + 1] !in vowelSigns
            ) sb.append('o')
        }
        return sb.toString()
    }

    private fun containsLuhnCardNumber(input: String): Boolean {
        val candidates = Regex("""[\d\s-]{13,25}""").findAll(input)
        for (match in candidates) {
            val digits = match.value.filter { it.isDigit() }
            if (digits.length in 13..19 && passesLuhn(digits)) return true
        }
        return false
    }

    private fun passesLuhn(digits: String): Boolean {
        var sum = 0
        var alternate = false
        for (i in digits.length - 1 downTo 0) {
            var n = digits[i] - '0'
            if (alternate) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            alternate = !alternate
        }
        return sum % 10 == 0
    }
}
