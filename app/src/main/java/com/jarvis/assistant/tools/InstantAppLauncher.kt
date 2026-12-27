package com.jarvis.assistant.tools

import android.content.Context
import android.content.Intent
import com.jarvis.assistant.service.JarvisAccessibilityService

/**
 * v41 instant app launch (user spec 2026-12-25/26): exact alias ->
 * package, no LLM turn, zero-UI direct launch first, verify foreground,
 * honest not-installed. Opening an app only; no automation inside
 * banking/payment apps (screen seeing/automation stays blocked there).
 */
object InstantAppLauncher {
    data class Entry(val pkg: String, val label: String, val aliases: List<String>)
    data class Result(val matched: Boolean, val ok: Boolean, val label: String, val pkg: String, val notInstalled: Boolean)

    val OPEN_VERBS = listOf(
        "অন করো", "ওপেন করো", "খোলো", "চালু করো", "চালু কর", "open", "launch", "start",
        "kholo", "khol", "খুলো", "খুলুন", "खोलो", "chalu karo", "open karo", "open koro", "on karo", "on koro", "অন", "চালু"
    )

    // Exactly the user-pasted alias list.
    val ENTRIES: List<Entry> = listOf(
        Entry("com.facebook.katana", "Facebook", listOf("ফেসবুক", "fb", "facebook", "এফবি")),
        Entry("com.facebook.lite", "Facebook Lite", listOf("ফেসবুক লাইট", "fb lite", "facebook lite")),
        Entry("com.facebook.orca", "Messenger", listOf("মেসেঞ্জার", "messenger")),
        Entry("com.whatsapp", "WhatsApp", listOf("হোয়াটসঅ্যাপ", "whatsapp", "wa", "হোয়াটসঅ্যাপ")),
        Entry("com.whatsapp.w4b", "WhatsApp Business", listOf("হোয়াটসঅ্যাপ বিজনেস", "whatsapp business")),
        Entry("com.instagram.android", "Instagram", listOf("ইনস্টাগ্রাম", "instagram", "insta")),
        Entry("com.zhiliaoapp.musically", "TikTok", listOf("টিকটক", "tiktok")),
        Entry("org.telegram.messenger", "Telegram", listOf("টেলিগ্রাম", "telegram")),
        Entry("com.imo.android.imoim", "IMO", listOf("ইমো", "imo", "ইমু", "imu", "emo")),
        Entry("com.twitter.android", "X", listOf("টুইটার", "x", "twitter")),
        Entry("com.google.android.youtube", "YouTube", listOf("ইউটিউব", "youtube", "yt")),
        Entry("com.google.android.apps.youtube.creator", "YT Studio", listOf("ওয়াইটি স্টুডিও", "yt studio", "youtube studio")),
        Entry("com.spotify.music", "Spotify", listOf("স্পটিফাই", "spotify")),
        Entry("com.netflix.mediaclient", "Netflix", listOf("নেটফ্লিক্স", "netflix")),
        Entry("com.banglalink.toffee", "Toffee", listOf("টফি", "toffee")),
        Entry("com.mxtech.videoplayer.ad", "MX Player", listOf("এমএক্স প্লেয়ার", "mx player")),
        Entry("com.android.chrome", "Chrome", listOf("ক্রোম", "chrome", "ব্রাউজার")),
        Entry("com.google.android.gm", "Gmail", listOf("জিমেইল", "gmail", "মেইল")),
        Entry("com.google.android.apps.maps", "Maps", listOf("ম্যাপস", "maps", "google maps")),
        Entry("com.google.android.apps.docs", "Drive", listOf("ড্রাইভ", "drive", "google drive")),
        Entry("com.google.android.apps.photos", "Photos", listOf("ফটোস", "photos", "google photos")),
        Entry("com.android.vending", "Play Store", listOf("প্লে স্টোর", "play store")),
        Entry("com.bKash.customerapp", "bKash", listOf("বিকাশ", "bkash")),
        Entry("com.konasl.nagad", "Nagad", listOf("নগদ", "nagad")),
        Entry("com.dbbl.mbs.apps.main", "Rocket", listOf("রকেট", "rocket")),
        Entry("bd.com.upay.customer", "Upay", listOf("উপায়", "upay", "উপায়")),
        Entry("com.portonics.mygp", "MyGP", listOf("মাইজিপি", "mygp")),
        Entry("com.pathao.user", "Pathao", listOf("পাঠাও", "pathao")),
        Entry("com.global.foodpanda.android", "Foodpanda", listOf("ফুডপান্ডা", "foodpanda")),
        Entry("com.daraz.android", "Daraz", listOf("দারাজ", "daraz")),
        Entry("com.lemon.lvoverseas", "CapCut", listOf("ক্যাপকাট", "capcut")),
        Entry("com.canva.editor", "Canva", listOf("ক্যানভা", "canva")),
        Entry("com.picsart.studio", "Picsart", listOf("পিক্সআর্ট", "picsart")),
        Entry("com.openai.chatgpt", "ChatGPT", listOf("চ্যাটজিপিটি", "chatgpt")),
        Entry("com.google.android.apps.bard", "Gemini", listOf("জেমিনি", "gemini")),
        Entry("com.dts.freefireth", "Free Fire", listOf("ফ্রি ফায়ার", "free fire", "ff")),
        Entry("com.dts.freefiremax", "Free Fire Max", listOf("ফ্রি ফায়ার ম্যাক্স", "free fire max", "ff max")),
        Entry("com.tencent.ig", "PUBG", listOf("পাবজি", "pubg")),
        Entry("ru.zdevs.zarchiver", "ZArchiver", listOf("জেডআর্কাইভার", "zarchiver")),
        Entry("bin.mt.plus", "MT Manager", listOf("এমটি ম্যানেজার", "mt manager")),
        Entry("com.truecaller", "Truecaller", listOf("ট্রুকলার", "truecaller")),
        Entry("com.android.settings", "Settings", listOf("সেটিংস", "settings")),
        Entry("com.google.android.calculator", "Calculator", listOf("ক্যালকুলেটর", "calculator")),
        Entry("com.google.android.deskclock", "Clock", listOf("ঘড়ি", "অ্যালার্ম", "clock", "ঘড়ি"))
    )

    // Same app, other real package on this phone (IMO HD).
    private val ALT_PACKAGES = mapOf(
        "com.imo.android.imoim" to listOf("com.imo.android.imoimhd"),
        "com.zhiliaoapp.musically" to listOf("com.ss.android.ugc.trill"),
        "com.google.android.calculator" to listOf("com.miui.calculator"),
        "com.google.android.deskclock" to listOf("com.android.deskclock")
    )

    fun extractQuery(text: String): String? {
        var clean = text.lowercase().trim()
        clean = clean.replace(Regex("^(হে\\s*)?(জারভিস|jarvis|angel|anisha|maya|kuttus)[,:\\s]*"), "")
        for (verb in OPEN_VERBS.sortedByDescending { it.length }) {
            if (clean.endsWith(verb)) clean = clean.removeSuffix(verb).trim()
            if (clean.startsWith("$verb ")) clean = clean.removePrefix(verb).trim()
        }
        clean = clean.removeSuffix(" app").removeSuffix(" অ্যাপ").trim()
        return clean.ifBlank { null }
    }

    fun resolve(context: Context, text: String): Entry? {
        val query = extractQuery(text) ?: return null
        val prefs = context.getSharedPreferences("jarvis_launch_counts", Context.MODE_PRIVATE)
        fun count(e: Entry) = prefs.getInt(e.pkg, 0)
        // 1. Exact alias/label (longest alias first so FB Lite / FF Max win)
        ENTRIES.sortedByDescending { e -> e.aliases.maxOfOrNull { it.length } ?: 0 }
            .firstOrNull { e -> e.label.lowercase() == query || e.aliases.any { it.lowercase() == query } }
            ?.let { return it }
        // 2. Fuzzy (quiet/dialect mishearing): edit distance <=2 on
        // alias/label, unique best only; tie = no guess.
        val fuzzy = ENTRIES.map { e ->
            e to (listOf(e.label.lowercase()) + e.aliases.map { it.lowercase() })
                .minOf { editDistance(query, it) }
        }.filter { it.second <= 2 }.sortedBy { it.second }
        if (fuzzy.isNotEmpty() && (fuzzy.size == 1 || fuzzy[0].second < fuzzy[1].second)) {
            return fuzzy[0].first
        }
        // 3. Partial/contains + launchCount tie-break
        return ENTRIES.filter { e ->
            (listOf(e.label.lowercase()) + e.aliases.map { it.lowercase() })
                .any { it.contains(query) || query.contains(it) }
        }.sortedWith(compareByDescending<Entry> { count(it) }
            .thenByDescending { e -> e.aliases.maxOfOrNull { it.length } ?: 0 })
            .firstOrNull()
    }

    private fun editDistance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 2) return 99
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]; dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1,
                    prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }

    /** Launch now (blocking verify). [onAck] fires before launch so the
     *  caller can speak "khul raha hai" in parallel. */
    fun launch(context: Context, entry: Entry, onAck: ((String) -> Unit)? = null): Result {
        val pm = context.packageManager
        val candidates = listOf(entry.pkg) + (ALT_PACKAGES[entry.pkg] ?: emptyList())
        val target = candidates.firstOrNull { pm.getLaunchIntentForPackage(it) != null }
            ?: return Result(true, false, entry.label, entry.pkg, notInstalled = true)
        onAck?.invoke("${entry.label} khul raha hai Ashik Bhaiya")
        fun foreground() = runCatching {
            JarvisAccessibilityService.instance?.rootInActiveWindow?.packageName?.toString()
        }.getOrNull()
        if (foreground() == target) return Result(true, true, entry.label, target, false)
        val intent = pm.getLaunchIntentForPackage(target)!!.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        runCatching { (JarvisAccessibilityService.instance ?: context).startActivity(intent) }
        val deadline = System.currentTimeMillis() + 2500
        while (System.currentTimeMillis() < deadline) {
            if (foreground() == target) {
                val prefs = context.getSharedPreferences("jarvis_launch_counts", Context.MODE_PRIVATE)
                prefs.edit().putInt(entry.pkg, prefs.getInt(entry.pkg, 0) + 1)
                    .putLong(entry.pkg + "_at", System.currentTimeMillis()).apply()
                return Result(true, true, entry.label, target, false)
            }
            Thread.sleep(120)
        }
        return Result(true, false, entry.label, target, notInstalled = false)
    }
}
