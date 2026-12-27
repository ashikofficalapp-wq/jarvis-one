package com.jarvis.assistant.tools

import android.content.Context
import com.google.gson.JsonObject

/**
 * On-phone direct command router: clear, everyday commands execute
 * immediately on the phone with NO AI/server turn. Anything that is not
 * a strict match returns null and the caller falls back to Gemini Live
 * exactly as before.
 *
 * Strictness is the safety rule: short command, known keyword AND known
 * action word, nothing else. A sentence that merely mentions volume, a
 * message to send, a question about an app - none of those route here.
 * Bengali script, Devanagari, Hindi-roman, Bengali-roman and English
 * variants are all accepted. Banking/payment apps never route.
 *
 * Results are announced by the caller in Hindi (phone TTS); this class
 * only executes (through the same verified [DirectTools] the AI tools
 * use, so volume/brightness UI and foreground verification are shared)
 * and returns the Hindi announcement text.
 */
class DirectCommandRouter(
    context: Context,
    private val personaProvider: () -> com.jarvis.assistant.data.Persona =
        { com.jarvis.assistant.data.Persona.JARVIS }
) {
    private val appContext = context.applicationContext

    data class Routed(val announcementHindi: String, val ok: Boolean, val followUpImoChat: Boolean = false)

    private val directTools = DirectTools(context.applicationContext)

    /** Execute if [rawText] is a strict direct command, else null. */
    fun tryRoute(rawText: String?, onAck: ((String) -> Unit)? = null): Routed? {
        val text = normalize(rawText) ?: return null
        val tokens = text.split(" ").filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        // v39 voice screen navigation: longer spoken navigation commands
        // route on-phone before the short-command cap.
        if (tokens.size <= 16) {
            routeGalleryLastPhoto(text)?.let { return it }
            routeYoutubePlay(text)?.let { return it }
        }
        if (tokens.size > 8) return null

        routeJarvisOff(text)?.let { return it }
        routeSong(text)?.let { return it }
        routeIdentity(text)?.let { return it }
        routeTorch(text, tokens)?.let { return it }
        routeBattery(text, tokens)?.let { return it }
        routeTimeDate(text, tokens)?.let { return it }
        routeVolumeBrightness(text, tokens)?.let { return it }
        routeAppOpen(text, tokens, onAck)?.let { return it }
        return null
    }

    private fun routeJarvisOff(text: String): Routed? {
        val offPhrases = listOf(
            "tum off ho jao", "off ho jao", "jarvis off", "turn off jarvis",
            "you off", "go off", "go to sleep", "অফ হয়ে যাও", "বন্ধ হয়ে যাও",
            "তুমি অফ হয়ে যাও", "off hoye jao", "bondho hoye jao", "chup ho jao"
        )
        if (offPhrases.none { text.contains(it) }) return null
        return Routed("JARVIS_OFF", true)
    }

    private fun routeSong(text: String): Routed? {
        val stop = listOf("stop song", "song off", "song stop", "gaana band", "গান বন্ধ", "gaan bondho")
        if (stop.any { text.contains(it) }) {
            com.jarvis.assistant.audio.EmbeddedSongPlayer.stop()
            return Routed("Ho gaya Ashik Bhaiya", true)
        }
        val play = listOf(
            "play song", "play the song", "song play", "song on", "gaana chalao",
            "gaan chalao", "গান চালাও", "গানটা চালাও", "saved song"
        )
        if (play.none { text == it || text.contains(it) }) return null
        val ok = com.jarvis.assistant.audio.EmbeddedSongPlayer.play(appContext)
        return Routed(
            if (ok) "Gaana chala raha hoon Ashik Bhaiya" else "Nahi ho paya Ashik Bhaiya", ok
        )
    }

    private fun routeIdentity(text: String): Routed? {
        val asks = listOf(
            "who made you", "who created you", "your developer", "tumhe kisne banaya",
            "কে তৈরি করছে", "তোমাকে কে বানাইছে", "developer ke", "creator ke"
        )
        if (asks.none { text.contains(it) }) return null
        return Routed(personaProvider().identityText, true)
    }

    // ---- torch ----
    private fun routeTorch(text: String, tokens: List<String>): Routed? {
        if (!containsAny(text, TORCH_WORDS)) return null
        if (tokens.size > 6) return null
        val on = containsAny(text, ON_WORDS)
        val off = containsAny(text, OFF_WORDS)
        if (on == off) return null // both or neither: not clear, AI decides
        val result = directTools.setFlashlight(on)
        val ok = result.ok()
        return Routed(
            when {
                ok && on -> "Torch jal gaya Ashik Bhaiya"
                ok -> "Torch band ho gaya Ashik Bhaiya"
                else -> "Ashik Bhaiya, torch " + if (on) "jal nahi paya" else "band nahi ho paya"
            }, ok
        )
    }

    // ---- battery ----
    private fun routeBattery(text: String, tokens: List<String>): Routed? {
        if (!containsAny(text, listOf("battery", "ব্যাটারি", "बैटरी", "charge", "চার্জ"))) return null
        if (tokens.size > 6) return null
        val status = directTools.phoneStatus("battery")
        val pct = status.get("battery_percent")?.takeIf { it.isJsonPrimitive }
            ?.let { runCatching { it.asInt }.getOrNull() }
        val charging = status.get("charging")?.takeIf { it.isJsonPrimitive }
            ?.let { runCatching { it.asBoolean }.getOrDefault(false) } ?: false
        return if (pct != null) {
            Routed(
                "Battery $pct percent hai Ashik Bhaiya" +
                    if (charging) ", charge ho raha hai" else "", true
            )
        } else {
            Routed("Ashik Bhaiya, battery percent padh nahi paya", false)
        }
    }

    // ---- time / date ----
    private fun routeTimeDate(text: String, tokens: List<String>): Routed? {
        if (tokens.size > 6) return null
        val isDate = containsAny(
            text,
            listOf(
                "date", "তারিখ", "tarikh", "तारीख", "aaj kya hai", "আজ কি বার",
                "aj ki bar", "what day", "din kya hai"
            )
        )
        val isTime = containsAny(
            text,
            listOf(
                "time",
                "কয়টা বাজে", "কটা বাজে", "koyta baje", "kota baje", "koita baje",
                "time kitna", "time kya", "samay kitna", "সময় কত", "shomoy koto",
                "what time", "time batao", "baje hain", "বাজে এখন", "ekhon koyta"
            )
        )
        if (!isDate && !isTime) return null
        val status = directTools.phoneStatus(if (isDate) "date" else "time")
        return if (isDate) {
            val date = status.get("date_dhaka")?.asString.orEmpty()
            Routed("Aaj $date hai Ashik Bhaiya", date.isNotBlank())
        } else {
            val time = status.get("time_dhaka")?.asString.orEmpty()
            Routed("Abhi $time hai Ashik Bhaiya", time.isNotBlank())
        }
    }

    // ---- volume / brightness ----
    private fun routeVolumeBrightness(text: String, tokens: List<String>): Routed? {
        val isVolume = containsAny(
            text, listOf("volume", "ভলিউম", "आवाज़", "आवाज", "awaz", "aawaz", "sound")
        )
        val isBrightness = containsAny(
            text,
            listOf("brightness", "ব্রাইটনেস", "रोशनी", "roshni", "ujjwal", "উজ্জ্বলতা")
        )
        if (isVolume == isBrightness) return null
        if (tokens.size > 7) return null
        val percent = extractPercent(text)
        val direction = when {
            containsAny(text, UP_WORDS) -> "up"
            containsAny(text, DOWN_WORDS) -> "down"
            containsAny(text, listOf("full", "max", "maximum", "ফুল", "पूरा", "pura")) -> "full"
            containsAny(text, listOf("low", "min", "minimum", "কমে", "halka")) &&
                percent == null -> "low"
            else -> null
        }
        if (percent == null && direction == null) return null
        val result = if (isVolume) {
            directTools.setVolume(percent, if (percent == null) direction else null)
        } else {
            directTools.setBrightness(percent, if (percent == null) direction else null)
        }
        val ok = result.ok()
        val pct = result.get("percent")?.takeIf { it.isJsonPrimitive }
            ?.let { runCatching { it.asString }.getOrNull() }
        val what = if (isVolume) "Volume" else "Brightness"
        return Routed(
            if (ok && pct != null) "$what $pct percent ho gaya Ashik Bhaiya"
            else "Ashik Bhaiya, $what badal nahi paya", ok
        )
    }

    // ---- app open (v41 instant launch, skip LLM) ----
    private fun routeAppOpen(text: String, tokens: List<String>, onAck: ((String) -> Unit)? = null): Routed? {
        val entry = InstantAppLauncher.resolve(appContext, text)
        if (entry != null) {
            val query = InstantAppLauncher.extractQuery(text).orEmpty()
            val bareName = entry.aliases.any { it.lowercase() == query } || entry.label.lowercase() == query
            val withOpenVerb = InstantAppLauncher.OPEN_VERBS.any { containsWord(text, it) }
            if (!bareName && !withOpenVerb) return null
            if (tokens.size > 6) return null
            val allowed = HashSet<String>()
            entry.aliases.forEach { allowed.addAll(it.lowercase().split(" ")) }
            allowed.addAll(entry.label.lowercase().split(" "))
            InstantAppLauncher.OPEN_VERBS.forEach { allowed.addAll(it.split(" ")) }
            allowed.addAll(listOf("app","অ্যাপ","karo","koro","করো","please","hey","jarvis","angel","anisha","maya","kuttus"))
            if (tokens.any { it !in allowed }) return null
            // Zero-UI direct launch first, ack spoken in parallel.
            val r = InstantAppLauncher.launch(appContext, entry, onAck)
            if (r.ok && entry.label == "IMO") return Routed(com.jarvis.assistant.live.FenrirClipCache.IMO_ASK_TEXT, true, followUpImoChat = true)
            if (r.ok) return Routed("${r.label} khul gaya Ashik Bhaiya", true)
            if (r.notInstalled) return Routed("Ashik Bhaiya, ${r.label} phone mein install nahi hai", false)
            // Fallback: robust verified launch (overlay/pending/icon).
            val result = directTools.openApp(entry.label)
            val ok = result.ok()
            if (ok && entry.label == "IMO") return Routed(com.jarvis.assistant.live.FenrirClipCache.IMO_ASK_TEXT, true, followUpImoChat = true)
            return Routed(if (ok) "${entry.label} khul gaya Ashik Bhaiya" else "Ashik Bhaiya, ${entry.label} khul nahi paya", ok)
        }
        val app = KNOWN_APPS.firstOrNull { (_, variants) ->
            variants.any { v -> text == v || containsWord(text, v) }
        } ?: return null
        val (canonical, variants) = app
        val bareName = variants.any { text == it }
        if (!bareName && !containsAny(text, OPEN_WORDS)) return null
        if (tokens.size > 5) return null
        val allowed = HashSet<String>()
        variants.forEach { allowed.addAll(it.split(" ")) }
        OPEN_WORDS.forEach { allowed.addAll(it.split(" ")) }
        allowed.addAll(listOf("app","অ্যাপ","karo","koro","করো","please","hey","jarvis","angel","anisha","maya","kuttus"))
        if (tokens.any { it !in allowed }) return null
        onAck?.invoke("${canonical.replaceFirstChar { it.uppercase() }} khul raha hai Ashik Bhaiya")
        val result = directTools.openApp(canonical)
        val ok = result.ok()
        val display = canonical.replaceFirstChar { it.uppercase() }
        if (ok && canonical == "imo") return Routed(com.jarvis.assistant.live.FenrirClipCache.IMO_ASK_TEXT, true, followUpImoChat = true)
        return Routed(if (ok) "$display khul gaya Ashik Bhaiya" else "Ashik Bhaiya, $display khul nahi paya", ok)
    }

    // ---- v39 screen navigation (voice drives the screen) ----
    private fun routeGalleryLastPhoto(text: String): Routed? {
        val gallery = containsAny(text, listOf("gallery","গ্যালারি","photos","ফটোস","ছবি"))
        val last = containsAny(text, listOf("last","শেষ","shesh","latest","recent","সর্বশেষ"))
        val photo = containsAny(text, listOf("photo","ছবি","chobi","picture","image"))
        val open = containsAny(text, OPEN_WORDS + listOf("dekhao","দেখাও","show","khule dao"))
        if (!(gallery && last && photo && open)) return null
        val opened = directTools.openApp("gallery")
        if (!opened.ok()) {
            val alt = directTools.openApp("photos")
            if (!alt.ok()) return Routed("Ashik Bhaiya, gallery khul nahi paya", false)
        }
        Thread.sleep(900L)
        val result = ScreenInspector(appContext).openFirstPhoto()
        val ok = result.ok()
        return Routed(
            if (ok) "Shesh photo khul gaya Ashik Bhaiya"
            else "Ashik Bhaiya, gallery khula lekin photo khul nahi paya", ok)
    }

    private fun routeYoutubePlay(text: String): Routed? {
        if (!containsAny(text, listOf("youtube","ইউটিউব","yt"))) return null
        if (!containsAny(text, listOf("chalao","চালাও","play","bajao","বাজাও","chalau"))) return null
        var query = text
        listOf("youtube","ইউটিউব","yt","e giye","te giye","gi ye","giye","search kore","search","chalao","চালাও","play","bajao","বাজাও","chalau","gaan","গান","song","video","টা","ta","please","jarvis","angel","anisha","maya","kuttus")
            .sortedByDescending { it.length }
            .forEach { query = " $query ".replace(" $it "," ").trim() }
        query = query.replace(Regex("\\s+")," ").trim()
        if (query.length < 2) return null // no name: AI/live decides
        val result = directTools.playYoutubeSong(query)
        val ok = result.ok()
        return Routed(
            if (ok) "YouTube par chala diya Ashik Bhaiya"
            else "Ashik Bhaiya, YouTube par chala nahi paya", ok)
    }

    // ---- helpers ----
    private fun JsonObject.ok(): Boolean =
        get("ok")?.takeIf { it.isJsonPrimitive }
            ?.let { runCatching { it.asBoolean }.getOrDefault(false) } ?: false

    private fun normalize(raw: String?): String? {
        var text = raw?.trim()?.lowercase().orEmpty()
        if (text.isEmpty()) return null
        // Bengali/Devanagari digits -> Latin digits for percent parsing.
        text = text.map { ch ->
            when (ch) {
                in '০'..'৯' -> '0' + (ch - '০')
                in '०'..'९' -> '0' + (ch - '०')
                else -> ch
            }
        }.joinToString("")
        // Dialect/mishearing fixes (Magura/Jessore, quiet speech).
        val dialect = mapOf(
            "ইমু" to "ইমো", "imu" to "imo", "fesbuk" to "facebook",
            "খুইলা" to "খোলো", "খুলে" to "খোলো", "khuila" to "kholo",
            "চালু কর" to "চালু করো", "অন কর" to "অন করো",
            "বন্ধ কর" to "বন্ধ করো", "bondho kor" to "bondho koro"
        )
        for ((k, v) in dialect) text = " $text ".replace(" $k ", " $v ").trim()
        text = text.replace(Regex("""[^\p{L}\p{M}\p{N} ]+"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
        return text.ifBlank { null }
    }

    private fun containsWord(text: String, phrase: String): Boolean =
        " $text ".contains(" $phrase ")

    private fun containsAny(text: String, phrases: List<String>): Boolean =
        phrases.any { containsWord(text, it) }

    private fun extractPercent(text: String): Int? {
        Regex("""\b(\d{1,3})\b""").find(text)?.let { m ->
            val v = m.groupValues[1].toIntOrNull()
            if (v != null && v in 1..100) return v
            if (v != null && v > 100) return null
        }
        // Common spoken numbers (Hindi/Bengali roman + script).
        val words = mapOf(
            "dus" to 10, "দশ" to 10, "dosh" to 10, "दस" to 10,
            "bees" to 20, "বিশ" to 20, "bish" to 20, "बीस" to 20,
            "tees" to 30, "ত্রিশ" to 30, "trish" to 30, "तीस" to 30,
            "chalis" to 40, "চল্লিশ" to 40, "चालीस" to 40,
            "pachas" to 50, "পঞ্চাশ" to 50, "ponchash" to 50, "पचास" to 50,
            "sath" to 60, "ষাট" to 60, "shat" to 60, "साठ" to 60,
            "sattar" to 70, "সত্তর" to 70, "सत्तर" to 70,
            "assi" to 80, "আশি" to 80, "ashi" to 80, "अस्सी" to 80,
            "nabbe" to 90, "নব্বই" to 90, "नब्बे" to 90,
            "sau" to 100, "একশো" to 100, "eksho" to 100, "सौ" to 100,
            "panch" to 5, "পাঁচ" to 5, "pach" to 5, "पाँच" to 5
        )
        // Only as a percent when a percent-ish context or bare number word
        // with volume/brightness (already proven by the caller).
        return words.entries.firstOrNull { (w, _) -> containsWord(text, w) }?.value
    }

    companion object {
        private val TORCH_WORDS = listOf(
            "torch", "flashlight", "flash light", "টর্চ", "टॉर्च", "फ्लैश"
        )
        private val ON_WORDS = listOf(
            "on", "jalao", "jala do", "jala", "chalu", "জ্বালাও", "জালাও",
            "চালু", "অন", "जलाओ", "चालू", "on karo", "on koro"
        )
        private val OFF_WORDS = listOf(
            "off", "band", "band karo", "বন্ধ", "অফ", "নিভাও", "बंद",
            "bujhiye dao", "nibhao", "off karo", "off koro"
        )
        private val UP_WORDS = listOf(
            "badhao", "barao", "baraw", "বাড়াও", "বাড়াও", "increase", "up",
            "zyada", "বেশি", "बढ़ाओ", "tez karo"
        )
        private val DOWN_WORDS = listOf(
            "kam karo", "kam", "ghatao", "কমাও", "komaw", "decrease", "down",
            "কম", "कम", "घटाओ", "dhire"
        )
        private val OPEN_WORDS = listOf(
            "kholo", "khulun", "khol", "open", "খোলো", "খুলুন", "খুলো",
            "खोलो", "खोल", "chalu karo", "open karo", "open koro", "kholo to"
        )
        private val BLOCKED_APP_WORDS = listOf(
            "bkash", "bikash", "বিকাশ", "nagad", "নগদ", "rocket", "রকেট",
            "upay", "উপায়", "bank", "ব্যাংক"
        )
        private val KNOWN_APPS: List<Pair<String, List<String>>> = listOf(
            "imo" to listOf("imo", "ইমো", "emo"),
            "facebook" to listOf("facebook", "ফেসবুক", "fb"),
            "youtube" to listOf("youtube", "ইউটিউব", "yt"),
            "whatsapp" to listOf("whatsapp", "হোয়াটসঅ্যাপ", "হোয়াটস অ্যাপ"),
            "messenger" to listOf("messenger", "মেসেঞ্জার", "facebook messenger"),
            "instagram" to listOf("instagram", "ইনস্টাগ্রাম", "insta"),
            "tiktok" to listOf("tiktok", "টিকটক"),
            "telegram" to listOf("telegram", "টেলিগ্রাম"),
            "chrome" to listOf("chrome", "ক্রোম"),
            "gmail" to listOf("gmail", "জিমেইল"),
            "camera" to listOf("camera", "ক্যামেরা"),
            "gallery" to listOf("gallery", "গ্যালারি"),
            "settings" to listOf("settings", "সেটিংস"),
            "phone" to listOf("phone", "ফোন"),
            "play store" to listOf("play store", "প্লে স্টোর"),
            "maps" to listOf("maps", "ম্যাপস", "google maps"),
            "photos" to listOf("photos", "ফটোস", "google photos")
        )
    }
}

