package com.jarvis.assistant.tools

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.app.ActivityOptions
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.net.Uri as AndroidUri
import androidx.core.app.NotificationCompat
import com.jarvis.assistant.audio.AudioSessionRouter
import com.jarvis.assistant.service.JarvisAccessibilityService
import com.jarvis.assistant.service.JarvisCallScreeningService
import com.jarvis.assistant.service.JarvisNotificationListener
import android.provider.MediaStore
import android.telephony.SmsManager
import android.app.Activity
import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.IntentFilter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Direct system/app tools that bypass UI tapping whenever possible.
 */
class DirectTools(private val context: Context) {

    // App-side call confirmations: number -> expiry. A confirmation is valid
    // only briefly and only for that number, never forever.
    private val confirmedCalls = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun openApp(appName: String): JsonObject {
        val query = appName.trim()
        if (query.isEmpty()) return fail("invalid_arg", "app_name is required.")
        if (BlockedApps.isBlockedAppOrPackage(null, query)) return fail("blocked_app", "Opening banking, payment, wallet, or password apps is blocked.")
        val pm = context.packageManager
        // Normalise WITHOUT destroying Bengali names: keep unicode letters,
        // drop punctuation, strip command suffixes in English and Bengali.
        var norm = query.lowercase()
            .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        for (suffix in listOf(" app", " kholo", " khulun", " open", " অ্যাপ", " খোলো", " খুলুন", " ওপেন")) {
            if (norm.endsWith(suffix)) norm = norm.removeSuffix(suffix).trim()
        }
        // Bengali / transliterated names map to the English key. Bengali is
        // preserved in the cache key and in label matching below as well.
        val bengaliNames = mapOf(
            "ফেসবুক" to "facebook", "মেসেঞ্জার" to "messenger",
            "ফেসবুক মেসেঞ্জার" to "facebook messenger",
            "ইউটিউব" to "youtube", "ইউটিউব মিউজিক" to "youtube music",
            "ইমো" to "imo", "হোয়াটসঅ্যাপ" to "whatsapp", "হোয়াটস অ্যাপ" to "whatsapp",
            "ইনস্টাগ্রাম" to "instagram", "টিকটক" to "tiktok",
            "টেলিগ্রাম" to "telegram", "ক্রোম" to "chrome",
            "জিমেইল" to "gmail", "ক্যামেরা" to "camera",
            "সেটিংস" to "settings", "গ্যালারি" to "gallery",
            "ফটোস" to "photos", "ম্যাপস" to "maps",
            "প্লে স্টোর" to "play store", "ফোন" to "phone",
            "বিকাশ" to "bkash", "নগদ" to "nagad", "রকেট" to "rocket",
            "উপায়" to "upay"
        )
        val key = bengaliNames[norm] ?: norm
        if (BlockedApps.isBlockedAppOrPackage(null, key)) {
            return fail("blocked_app", "Opening banking, payment, wallet, or password apps is blocked.")
        }
        // Exact known packages first (IMO HD package is com.imo.android.imoimhd
        // on this phone). Longest key wins, so "facebook messenger" opens
        // Messenger (not Facebook) and "youtube music" opens YouTube Music
        // (not YouTube).
        val knownCandidates: Map<String, List<String>> = mapOf(
            "facebook messenger" to listOf("com.facebook.orca"),
            "messenger" to listOf("com.facebook.orca"),
            "facebook" to listOf("com.facebook.katana"), "fb" to listOf("com.facebook.katana"),
            "youtube music" to listOf("com.google.android.apps.youtube.music"),
            "youtube" to listOf("com.google.android.youtube"), "yt" to listOf("com.google.android.youtube"),
            "instagram" to listOf("com.instagram.android"), "insta" to listOf("com.instagram.android"),
            "imo hd" to listOf("com.imo.android.imoimhd", "com.imo.android.imoim"),
            "imo" to listOf("com.imo.android.imoimhd", "com.imo.android.imoim"),
            "emo" to listOf("com.imo.android.imoimhd", "com.imo.android.imoim"),
            "whatsapp" to listOf("com.whatsapp"),
            "tiktok" to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
            "telegram" to listOf("org.telegram.messenger"), "chrome" to listOf("com.android.chrome"),
            "gmail" to listOf("com.google.android.gm"), "camera" to listOf("com.android.camera"),
            "settings" to listOf("com.android.settings"), "gallery" to listOf("com.miui.gallery", "com.google.android.apps.photos"),
            "google photos" to listOf("com.google.android.apps.photos"),
            "photos" to listOf("com.google.android.apps.photos"), "maps" to listOf("com.google.android.apps.maps"),
            "google maps" to listOf("com.google.android.apps.maps"),
            "play store" to listOf("com.android.vending"), "phone" to listOf("com.android.dialer")
        )
        fun launchIntentFor(pkg: String): Intent? =
            launchComponentCache[pkg]?.let { comp ->
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(comp)
            } ?: pm.getLaunchIntentForPackage(pkg)?.also { intent ->
                intent.component?.let { launchComponentCache[pkg] = it }
            }
        var pkg: String? = packageCache[key]?.takeIf { cached ->
            val okIntent = launchIntentFor(cached) != null
            if (!okIntent) {
                // Stale cache entry: invalidate instead of trusting it.
                packageCache.remove(key)
                launchComponentCache.remove(cached)
            }
            okIntent
        }
        if (pkg == null) {
            val candidates = knownCandidates[key]
                ?: knownCandidates.entries
                    .filter { (k, _) ->
                        BlockedApps.tokensOf(key).let { keyTokens ->
                            val kTokens = BlockedApps.tokensOf(k)
                            kTokens.isNotEmpty() && keyTokens.size >= kTokens.size &&
                                (0..keyTokens.size - kTokens.size).any { start ->
                                    keyTokens.subList(start, start + kTokens.size) == kTokens
                                }
                        }
                    }
                    .maxByOrNull { it.key.length }?.value
            pkg = candidates?.firstOrNull { launchIntentFor(it) != null }
        }
        if (pkg == null) {
            val all = pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                PackageManager.MATCH_ALL
            )
            fun labelOf(info: android.content.pm.ResolveInfo): String =
                info.loadLabel(pm)?.toString().orEmpty()
            val exact = all.filter {
                labelOf(it).equals(query, true) || labelOf(it).equals(key, true) ||
                    BlockedApps.isExactLabel(labelOf(it), query)
            }.distinctBy { it.activityInfo.packageName }
            val tokenMatches = exact.ifEmpty {
                all.filter {
                    BlockedApps.labelsMatch(labelOf(it), query) ||
                        BlockedApps.labelsMatch(labelOf(it), key)
                }.distinctBy { it.activityInfo.packageName }
            }
            val pool = tokenMatches.ifEmpty {
                val squashed = key.replace(" ", "")
                if (squashed.length < 3) emptyList()
                else all.filter {
                    it.activityInfo.packageName.contains(squashed, true)
                }.distinctBy { it.activityInfo.packageName }
            }
            when {
                pool.isEmpty() -> return fail(
                    "app_not_found",
                    "No launcher app matching '$query'. Do not retry in a loop; ask the user for the exact app name once."
                )
                pool.size > 1 -> return fail(
                    "app_ambiguous",
                    "More than one app matches '$query': " +
                        pool.take(4).joinToString(", ") { labelOf(it) } +
                        ". Nothing was opened. Ask the user once which one."
                )
                else -> pkg = pool.first().activityInfo.packageName
            }
        }
        if (BlockedApps.isBlockedAppOrPackage(pkg, query)) return fail("blocked_app", "Sensitive app is blocked.")
        val target = pkg!!
        packageCache[key] = target
        fun foreground(): String? = liveForegroundPackage()
        fun doneOk(note: String): JsonObject {
            lastLaunchedPackage = target
            lastLaunchedAtMs = SystemClock.elapsedRealtime()
            return ok(note, mapOf(
                "package" to target, "foreground" to target, "verified" to "true",
                "announce_hindi" to "$query khul gaya Ashik Bhaiya",
                "hint" to "Done, $query is open in front and verified. If opening $query was the whole command, IMMEDIATELY say in Hindi, with no delay and nothing before it: $query khul gaya Ashik Bhaiya. If the user asked for more after opening, continue that task at once instead. Do NOT call open_app again for this command, do NOT bring Jarvis to front."
            ))
        }
        fun invalidateCache() {
            // A failed launch must not poison later commands: drop the
            // name->package and component caches for this target.
            packageCache.remove(key)
            launchComponentCache.remove(target)
            if (lastLaunchedPackage == target) lastLaunchedPackage = null
        }
        // One command = one launch. Serialize duplicate calls and never relaunch
        // an app that is already in front or was just launched for this command.
        synchronized(openLock) {
            if (foreground() == target) return doneOk("Opened $query, already in foreground and verified")
            val sinceLast = SystemClock.elapsedRealtime() - lastLaunchedAtMs
            if (lastLaunchedPackage == target && sinceLast < 4_000L) {
                if (waitForeground(target, 1_200L)) return doneOk("Opened $query and verified in foreground")
            }
            fun launchIntent(): Intent? = launchIntentFor(target)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
            // Attempt 1: direct launch via accessibility service context.
            runCatching { launchIntent()?.let { (JarvisAccessibilityService.instance ?: context).startActivity(it) } }
            if (waitForeground(target, 1_400L)) return doneOk("Opened $query and verified in foreground")
            // Attempt 2: visible 1px overlay gives BAL exemption on HyperOS/Android 14+.
            if (Settings.canDrawOverlays(context)) {
                runCatching {
                    val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                    val view = View(context)
                    val params = WindowManager.LayoutParams(1,1,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                        PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }
                    Handler(Looper.getMainLooper()).post { runCatching { wm.addView(view, params) } }
                    Thread.sleep(90)
                    runCatching { launchIntent()?.let { (JarvisAccessibilityService.instance ?: context).startActivity(it) } }
                    val okLaunch = waitForeground(target, 1_200L)
                    Handler(Looper.getMainLooper()).post { runCatching { wm.removeView(view) } }
                    if (okLaunch) return doneOk("Opened $query and verified in foreground")
                }
            }
            // Attempt 3: PendingIntent.send with BAL opt-in (creator + sender, API 34+)
            runCatching {
                val pi = PendingIntent.getActivity(context, target.hashCode()+7, launchIntent() ?: return@runCatching,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    balCreatorOptions())
                val opts = if (Build.VERSION.SDK_INT>=34) ActivityOptions.makeBasic().apply { setPendingIntentBackgroundActivityLaunchAllowed(true) }.toBundle() else null
                pi.send(context, 0, null, null, null, null, opts)
            }
            if (waitForeground(target, 1_200L)) return doneOk("Opened $query and verified in foreground")
            // Attempt 4: trampoline activity, then launches target from foreground.
            runCatching {
                val proxy = Intent(context, LaunchProxyActivity::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); putExtra("target_package", target) }
                val pi = PendingIntent.getActivity(context, target.hashCode()+11, proxy,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    balCreatorOptions())
                val opts = if (Build.VERSION.SDK_INT>=34) ActivityOptions.makeBasic().apply { setPendingIntentBackgroundActivityLaunchAllowed(true) }.toBundle() else null
                pi.send(context, 0, null, null, null, null, opts)
            }
            if (waitForeground(target, 1_500L)) return doneOk("Opened $query and verified in foreground")
            // Attempt 5: icon fallback - home screen / app drawer, find
            // the app icon by exact name and tap it, then verify.
            if (tryIconFallback(query, key, target)) {
                return doneOk("Opened $query by tapping its icon and verified in foreground")
            }
            // Attempt 6 (last resort): HOME then direct launch.
            runCatching { JarvisAccessibilityService.instance?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME) }
            Thread.sleep(350)
            runCatching { launchIntent()?.let { (JarvisAccessibilityService.instance ?: context).startActivity(it) } }
            if (waitForeground(target, 1_500L)) return doneOk("Opened $query and verified in foreground")
            val fg = foreground() ?: "unknown"
            val overlay = Settings.canDrawOverlays(context)
            invalidateCache()
            return JsonObject().apply {
                addProperty("ok", false); addProperty("error", "launch_not_verified")
                addProperty("hint", "NOT opened: direct launch and home/app-drawer icon tap both failed. Foreground is $fg, not $target. Do NOT say opening/opened and do NOT call open_app again in a loop. " + if (!overlay) "Tell user in Hindi once: Display over other apps permission is OFF for Jarvis; open Jarvis once and allow it from the prompt, then say open again." else "Tell user honestly in Hindi once that it did not open.")
                addProperty("package", target); addProperty("foreground", fg); addProperty("verified", "false")
            }
        }
    }

    /**
     * Icon fallback: go HOME, look for the app icon by exact name on the
     * home screen, then in the app drawer (swipe up, up to two pages),
     * tap it and verify foreground. Exact/tolerant name match only and
     * a single unambiguous icon: two same-name icons = no tap.
     */
    private fun tryIconFallback(query: String, key: String, target: String): Boolean {
        val service = JarvisAccessibilityService.instance ?: return false
        if (BlockedApps.isBlockedAppOrPackage(target, query)) return false
        runCatching {
            service.performGlobalAction(
                android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
            )
        }
        Thread.sleep(750L)
        if (liveForegroundPackage() == target) return true
        repeat(3) { page ->
            if (tapAppIcon(service, query, key)) {
                if (waitForeground(target, 1_800L)) return true
                // Tapped something that was not the app: go back home
                // before any further drawer page, never wander.
                runCatching {
                    service.performGlobalAction(
                        android.accessibilityservice.AccessibilityService
                            .GLOBAL_ACTION_HOME
                    )
                }
                Thread.sleep(600L)
                if (liveForegroundPackage() == target) return true
            }
            if (page < 2) {
                swipeUpForDrawer(service)
                Thread.sleep(800L)
                if (liveForegroundPackage() == target) return true
            }
        }
        return liveForegroundPackage() == target
    }

    private fun tapAppIcon(
        service: JarvisAccessibilityService,
        query: String,
        key: String
    ): Boolean {
        val root = runCatching { service.rootInActiveWindow }.getOrNull()
            ?: return false
        // Never tap icons inside Jarvis itself or a blocked app.
        val rootPkg = root.packageName?.toString().orEmpty()
        if (rootPkg == context.packageName ||
            BlockedApps.isBlockedAppOrPackage(rootPkg, null)
        ) return false
        val nodes = ArrayList<android.view.accessibility.AccessibilityNodeInfo>()
        var visited = 0
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo?) {
            if (node == null || nodes.size >= 600 || ++visited > 2500) return
            nodes.add(node)
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        fun labelOf(n: android.view.accessibility.AccessibilityNodeInfo): String =
            n.text?.toString()?.trim().orEmpty()
                .ifBlank { n.contentDescription?.toString()?.trim().orEmpty() }
                .lineSequence().firstOrNull()?.trim().orEmpty()
        val matches = nodes.filter { node ->
            if (!node.isVisibleToUser || !node.isEnabled || node.isEditable) {
                return@filter false
            }
            val label = labelOf(node)
            label.isNotBlank() &&
                (BlockedApps.isExactLabel(label, key) ||
                    BlockedApps.isExactLabel(label, query) ||
                    BlockedApps.isExactNameTolerant(label, key))
        }
        // Cluster nested label/icon nodes of the same icon; more than
        // one distinct icon with this name = ambiguous, tap nothing.
        val clusters = ArrayList<android.view.accessibility.AccessibilityNodeInfo>()
        val centers = ArrayList<Pair<Int, Int>>()
        for (node in matches) {
            val r = android.graphics.Rect(); node.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0) continue
            val cx = r.centerX(); val cy = r.centerY()
            if (centers.none { (ox, oy) ->
                    kotlin.math.abs(ox - cx) < 72 && kotlin.math.abs(oy - cy) < 72
                }
            ) {
                clusters.add(node)
                centers.add(cx to cy)
            }
        }
        if (clusters.size != 1) return false
        var cur: android.view.accessibility.AccessibilityNodeInfo? = clusters.first()
        com.jarvis.assistant.features.HandEffectOverlay.jarvisClickNode(context, cur)
        var hops = 0
        while (cur != null && hops < 5) {
            if (cur.isClickable && cur.isEnabled && runCatching {
                    cur.performAction(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK
                    )
                }.getOrDefault(false)
            ) return true
            cur = cur.parent; hops++
        }
        val r = android.graphics.Rect(); clusters.first().getBoundsInScreen(r)
        if (r.width() <= 0 || r.height() <= 0) return false
        val path = android.graphics.Path().apply {
            moveTo(r.centerX().toFloat(), r.centerY().toFloat())
        }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(
                android.accessibilityservice.GestureDescription
                    .StrokeDescription(path, 0L, 60L)
            ).build()
        return runCatching { service.dispatchGesture(gesture, null, null) }
            .getOrDefault(false)
    }

    private fun swipeUpForDrawer(service: JarvisAccessibilityService) {
        val metrics = context.resources.displayMetrics
        val cx = metrics.widthPixels / 2f
        val startY = metrics.heightPixels * 0.82f
        val endY = metrics.heightPixels * 0.35f
        val path = android.graphics.Path().apply {
            moveTo(cx, startY)
            lineTo(cx, endY)
        }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(
                android.accessibilityservice.GestureDescription
                    .StrokeDescription(path, 0L, 280L)
            ).build()
        com.jarvis.assistant.features.HandEffectOverlay.jarvisSwipe(context, cx, startY, cx, endY)
        runCatching { service.dispatchGesture(gesture, null, null) }
    }

    /** Live foreground package from the ACTIVE root window only. A null
     *  root means foreground is unknown and verification fails closed;
     *  the cached lastForegroundPackage is refreshed but never trusted,
     *  so a stale cache cannot claim an app is in front. */
    private fun liveForegroundPackage(): String? {
        val rootPkg = runCatching {
            JarvisAccessibilityService.instance?.rootInActiveWindow?.packageName?.toString()
        }.getOrNull()?.takeIf { it.isNotBlank() }
        if (rootPkg != null) {
            JarvisAccessibilityService.lastForegroundPackage = rootPkg
        }
        return rootPkg
    }

    private fun waitForegroundPackage(ms: Long, match: (String) -> Boolean): String? {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            val fg = liveForegroundPackage()
            if (fg != null && match(fg)) return fg
            Thread.sleep(80L)
        }
        return liveForegroundPackage()?.takeIf { match(it) }
    }

    private fun waitForeground(target: String, ms: Long): Boolean {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            if (liveForegroundPackage() == target) return true
            Thread.sleep(60L)
        }
        return liveForegroundPackage() == target
    }

    // Creator-side BAL opt-in is API 35; compileSdk is 34, so call it reflectively.
    private fun balCreatorOptions(): Bundle? {
        if (Build.VERSION.SDK_INT < 35) return null
        return runCatching {
            val options = ActivityOptions.makeBasic()
            options.javaClass
                .getMethod("setPendingIntentCreatorBackgroundActivityLaunchAllowed", Boolean::class.javaPrimitiveType)
                .invoke(options, true)
            options.toBundle()
        }.getOrNull()
    }

    fun openUrl(url: String): JsonObject {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return fail("invalid_arg", "url is required.")
        val normalized = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else if (trimmed.contains("://") || trimmed.startsWith("intent:") ||
            trimmed.startsWith("tel:") || trimmed.startsWith("sms:") ||
            trimmed.startsWith("market:") || trimmed.startsWith("file:")
        ) {
            // Deep links into other apps are not opened blind: they can land
            // inside banking/payment apps or trigger actions.
            return fail("blocked_deep_link", "Only http/https web links can be opened. Tell the user in Hindi once.")
        } else {
            "https://$trimmed"
        }
        val uri = Uri.parse(normalized)
        val host = uri.host.orEmpty().lowercase()
        if (host.isBlank()) return fail("invalid_arg", "URL has no host.")
        if (BlockedApps.isBlockedAppOrPackage(null, host)) {
            return fail("blocked_app", "Link into a sensitive banking/payment service is blocked.")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        // Blocked-app check on the app that would actually handle the link.
        val resolvedPkg = runCatching {
            context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
        }.getOrNull()
        if (resolvedPkg.isNullOrBlank()) {
            return fail("open_url_failed", "No app can open this link. Tell the user in Hindi once.")
        }
        if (BlockedApps.isBlockedAppOrPackage(resolvedPkg, host)) {
            return fail("blocked_app", "Link would open a sensitive app and is blocked.")
        }
        val before = liveForegroundPackage()
        val started = runCatching { context.startActivity(intent); true }.getOrDefault(false)
        if (!started) return fail("open_url_failed", "Could not open URL.")
        // Honest ok only after a browser/handler is verifiably in front.
        val fg = waitForegroundPackage(2_500L) { it != context.packageName && it == resolvedPkg }
            ?: waitForegroundPackage(800L) { it != context.packageName && it != before }
        return if (fg != null && !BlockedApps.isBlockedAppOrPackage(fg, null)) {
            ok("Opened URL", mapOf("url" to normalized, "foreground" to fg, "verified" to "true"))
        } else {
            JsonObject().apply {
                addProperty("ok", false); addProperty("error", "url_not_verified")
                addProperty("hint", "Link was sent to the browser but opening could not be verified. Tell the user in Hindi once; do not open it again in a loop.")
                addProperty("url", normalized); addProperty("verified", "false")
            }
        }
    }

    fun mediaControl(action: String): JsonObject {
        val normalized = action.lowercase().trim()
        val keyCode = when (normalized) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "play_pause", "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return fail("invalid_action", "Unknown media action: $action")
        }
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val wasPlaying = audioManager.isMusicActive
        val eventTime = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyCode, 0))
        // Verify the audible state actually reached the requested state.
        val deadline = SystemClock.elapsedRealtime() + 1_800L
        var nowPlaying = audioManager.isMusicActive
        while (SystemClock.elapsedRealtime() < deadline) {
            nowPlaying = audioManager.isMusicActive
            val reached = when (normalized) {
                "play" -> nowPlaying
                "pause", "stop" -> !nowPlaying
                "play_pause", "toggle" -> nowPlaying != wasPlaying
                else -> false // next/previous cannot be proven from audio state
            }
            if (reached) break
            Thread.sleep(120L)
        }
        val verified = when (normalized) {
            "play" -> nowPlaying
            "pause", "stop" -> !nowPlaying
            "play_pause", "toggle" -> nowPlaying != wasPlaying
            else -> false
        }
        return if (verified) {
            ok("Media $normalized verified", mapOf(
                "playing" to nowPlaying.toString(), "verified" to "true",
                "hint" to "Done. Say once in Hindi that media is " + if (nowPlaying) "playing." else "paused/stopped."
            ))
        } else {
            JsonObject().apply {
                addProperty("ok", false); addProperty("error", "media_not_verified")
                addProperty("playing", nowPlaying.toString()); addProperty("verified", "false")
                addProperty("hint", "Media command was sent but the result could not be verified (music active: $nowPlaying). Tell the user in Hindi once exactly that; do not repeat the command in a loop.")
            }
        }
    }

    /**
     * Play a named song/video on YouTube directly: open YouTube search for
     * the name, tap the first real result, then verify playback (YouTube
     * media session playing, music active, or player pause UI). Honest
     * failure at every step; never claims playing unverified, and never
     * substitutes a bare media play key for loading the song.
     */
    fun playYoutubeSong(songRaw: String): JsonObject {
        val song = songRaw.trim()
        if (song.isEmpty()) return fail("invalid_arg", "song_name is required. Ask the user once which song.")
        val ytPkg = "com.google.android.youtube"
        if (launchIntentMissing(ytPkg)) {
            return fail("youtube_not_found", "YouTube app is not installed. Tell the user in Hindi once; do not loop.")
        }
        val searchUri = Uri.parse(
            "https://www.youtube.com/results?search_query=" + Uri.encode(song)
        )
        val intent = Intent(Intent.ACTION_VIEW, searchUri).apply {
            setPackage(ytPkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val started = runCatching {
            (JarvisAccessibilityService.instance ?: context).startActivity(intent); true
        }.getOrDefault(false)
        if (!started) {
            return fail("youtube_open_failed", "Could not open YouTube search. Tell the user in Hindi once; do not loop.")
        }
        if (!waitForeground(ytPkg, 4_000L)) {
            return fail("youtube_not_verified", "YouTube did not come to front, so the song was not played. Tell the user in Hindi once; do not loop.")
        }
        // Wait for results, then tap the first real result row.
        val deadline = SystemClock.elapsedRealtime() + 6_000L
        var tappedLabel: String? = null
        while (SystemClock.elapsedRealtime() < deadline && tappedLabel == null) {
            if (Thread.currentThread().isInterrupted) {
                return fail("cancelled", "Stopped by user.")
            }
            if (liveForegroundPackage() != ytPkg) {
                return fail("youtube_not_verified", "YouTube left the front before a result could be tapped. Tell the user in Hindi once; do not loop.")
            }
            val candidate = firstYoutubeResult(song)
            if (candidate != null && tapYoutubeNode(candidate)) {
                tappedLabel = candidate.second
                break
            }
            Thread.sleep(400L)
        }
        if (tappedLabel == null) {
            return JsonObject().apply {
                addProperty("ok", false); addProperty("error", "song_result_not_found")
                addProperty("hint", "YouTube search for '$song' is open but no result could be tapped, so nothing is playing yet. Tell the user in Hindi once exactly that; do not claim it is playing and do not loop.")
                addProperty("verified", "false")
            }
        }
        // Verify playing: media session / music-active / player UI.
        val playDeadline = SystemClock.elapsedRealtime() + 7_000L
        var playing = false
        var skipTried = false
        var retapTried = false
        val verifyStart = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() < playDeadline && !playing) {
            playing = isYoutubePlaying(ytPkg)
            if (playing) break
            // Ad in the way: tap Skip once when it appears.
            if (!skipTried && tapYoutubeSkipAd()) skipTried = true
            // Still sitting on search results after ~2.8 s (tap did not
            // open the video): tap the first result once more. Guarded
            // by isYoutubePlaying above, so a playing video/miniplayer
            // is never re-tapped.
            if (!retapTried &&
                SystemClock.elapsedRealtime() - verifyStart > 2_800L
            ) {
                retapTried = true
                val again = firstYoutubeResult(song)
                if (again != null) tapYoutubeNode(again)
            }
            Thread.sleep(350L)
        }
        return if (playing) {
            ok("Playing on YouTube: $tappedLabel", mapOf(
                "song" to song, "result" to tappedLabel, "verified" to "true",
                "hint" to "Done. Say once in Hindi that '$song' is playing on YouTube. Do not tap anything else."
            ))
        } else {
            JsonObject().apply {
                addProperty("ok", false); addProperty("error", "song_not_verified")
                addProperty("hint", "Tapped the first YouTube result for '$song' ($tappedLabel) but playing could not be verified (an ad or buffering may be in the way). Tell the user in Hindi once exactly that; do NOT claim it is playing and do not tap again in a loop.")
                addProperty("verified", "false")
            }
        }
    }

    private fun launchIntentMissing(pkg: String): Boolean =
        runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }
            .getOrNull() == null

    /** First real search-result row: a wide clickable row with a title,
     *  below the search/filter bar, never a tab/chip/ad/menu item. */
    private fun firstYoutubeResult(song: String): Pair<android.view.accessibility.AccessibilityNodeInfo, String>? {
        val service = JarvisAccessibilityService.instance ?: return null
        val root = runCatching { service.rootInActiveWindow }.getOrNull() ?: return null
        if (root.packageName?.toString() != "com.google.android.youtube") return null
        val metrics = context.resources.displayMetrics
        val screenW = metrics.widthPixels
        val screenH = metrics.heightPixels
        val excluded = listOf(
            "search", "filter", "voice search", "home", "shorts",
            "subscriptions", "library", "you", "sign in", "sponsored",
            "ad ·", "visit advertiser", "more options", "cast",
            "notifications", "create", "account", "back", "clear"
        )
        val nodes = ArrayList<android.view.accessibility.AccessibilityNodeInfo>()
        var visited = 0
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo?) {
            if (node == null || nodes.size >= 600 || ++visited > 2500) return
            nodes.add(node)
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        fun labelOf(n: android.view.accessibility.AccessibilityNodeInfo): String =
            n.text?.toString()?.trim().orEmpty()
                .ifBlank { n.contentDescription?.toString()?.trim().orEmpty() }
        fun hasClickableAncestor(n: android.view.accessibility.AccessibilityNodeInfo): Boolean {
            var cur: android.view.accessibility.AccessibilityNodeInfo? = n
            var hops = 0
            while (cur != null && hops < 5) {
                if (cur.isClickable) return true
                cur = cur.parent; hops++
            }
            return false
        }
        val candidates = nodes.mapNotNull { node ->
            if (!node.isVisibleToUser || !node.isEnabled || node.isEditable) return@mapNotNull null
            val label = labelOf(node).replace('\n', ' ').trim()
            if (label.length < 4) return@mapNotNull null
            val lower = label.lowercase()
            if (excluded.any { lower == it || lower.startsWith("$it ") || lower.startsWith("$it ·") }) {
                return@mapNotNull null
            }
            val r = android.graphics.Rect(); node.getBoundsInScreen(r)
            // Result rows are wide, sit below the search bar (~top 12%)
            // and above the bottom tab strip (~bottom 10%).
            if (r.width() < screenW * 0.45f) return@mapNotNull null
            if (r.top < screenH * 0.12f || r.top > screenH * 0.90f) return@mapNotNull null
            if (r.height() < 24 || r.height() > screenH * 0.6f) return@mapNotNull null
            if (!hasClickableAncestor(node)) return@mapNotNull null
            Triple(node, label.take(120), r.top)
        }
        if (candidates.isEmpty()) return null
        // Prefer a result whose title shares a word with the song name;
        // otherwise the topmost real result. Cluster duplicates by top.
        val songWords = BlockedApps.tokensOf(song).filter { it.length >= 3 }.toSet()
        val scored = candidates.sortedWith(
            compareByDescending<Triple<android.view.accessibility.AccessibilityNodeInfo, String, Int>> { c ->
                if (songWords.isNotEmpty() &&
                    BlockedApps.tokensOf(c.second).any { it in songWords }
                ) 1 else 0
            }.thenBy { it.third }
        )
        val best = scored.first()
        return best.first to best.second
    }

    private fun tapYoutubeNode(
        target: Pair<android.view.accessibility.AccessibilityNodeInfo, String>
    ): Boolean {
        val service = JarvisAccessibilityService.instance ?: return false
        if (liveForegroundPackage() != "com.google.android.youtube") return false
        var cur: android.view.accessibility.AccessibilityNodeInfo? = target.first
        com.jarvis.assistant.features.HandEffectOverlay.jarvisClickNode(context, cur)
        var hops = 0
        while (cur != null && hops < 5) {
            if (cur.isClickable && cur.isEnabled && runCatching {
                    cur.performAction(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK
                    )
                }.getOrDefault(false)
            ) return true
            cur = cur.parent; hops++
        }
        // Gesture at the verified live bounds centre of the result row.
        val r = android.graphics.Rect(); target.first.getBoundsInScreen(r)
        if (r.width() <= 0 || r.height() <= 0) return false
        val path = android.graphics.Path().apply {
            moveTo(r.centerX().toFloat(), r.centerY().toFloat())
        }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(
                android.accessibilityservice.GestureDescription
                    .StrokeDescription(path, 0L, 60L)
            ).build()
        return runCatching { service.dispatchGesture(gesture, null, null) }
            .getOrDefault(false)
    }

    private fun tapYoutubeSkipAd(): Boolean {
        val service = JarvisAccessibilityService.instance ?: return false
        if (liveForegroundPackage() != "com.google.android.youtube") return false
        val root = runCatching { service.rootInActiveWindow }.getOrNull()
            ?: return false
        var found: android.view.accessibility.AccessibilityNodeInfo? = null
        var visited = 0
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo?) {
            if (node == null || found != null || ++visited > 1500) return
            val label = (node.contentDescription?.toString()
                ?: node.text?.toString()).orEmpty().trim().lowercase()
            if (node.isVisibleToUser && node.isEnabled &&
                (label == "skip ad" || label == "skip ads" ||
                    label.startsWith("skip ad "))
            ) found = node
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        val node = found ?: return false
        var cur: android.view.accessibility.AccessibilityNodeInfo? = node
        com.jarvis.assistant.features.HandEffectOverlay.jarvisClickNode(context, cur)
        var hops = 0
        while (cur != null && hops < 5) {
            if (cur.isClickable && runCatching {
                    cur.performAction(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK
                    )
                }.getOrDefault(false)
            ) return true
            cur = cur.parent; hops++
        }
        return false
    }

    private fun isYoutubePlaying(ytPkg: String): Boolean {
        if (liveForegroundPackage() != ytPkg) return false
        // Media session (needs notification-listener access; guarded).
        val sessionPlaying = runCatching {
            val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE)
                as android.media.session.MediaSessionManager
            val component = android.content.ComponentName(
                context, JarvisNotificationListener::class.java
            )
            msm.getActiveSessions(component).any { controller ->
                controller.packageName == ytPkg &&
                    controller.playbackState?.state ==
                    android.media.session.PlaybackState.STATE_PLAYING
            }
        }.getOrDefault(false)
        if (sessionPlaying) return true
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (am.isMusicActive) return true
        // Player UI: a Pause control means it is playing now.
        val service = JarvisAccessibilityService.instance ?: return false
        val root = runCatching { service.rootInActiveWindow }.getOrNull() ?: return false
        if (root.packageName?.toString() != ytPkg) return false
        var found = false
        var visited = 0
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo?) {
            if (node == null || found || ++visited > 1500) return
            val label = (node.contentDescription?.toString()
                ?: node.text?.toString()).orEmpty().trim().lowercase()
            if (node.isVisibleToUser &&
                (label == "pause" || label.startsWith("pause ") ||
                    label == "pause video")
            ) found = true
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        return found
    }

    fun setVolume(percent: Int?, direction: String?, streamName: String? = null): JsonObject {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val dir = direction?.lowercase()?.trim()
        if (percent == null && dir !in listOf("up","increase","higher","barao","badhao","down","decrease","lower","kam","ghatao","full","max","maximum","highest","low","min","minimum","lowest","mute","unmute")) {
            return fail("invalid_arg", "Provide percent (1-100) or direction (up/down/full/low/mute/unmute).")
        }
        // Jarvis voice plays on voice-communication (call) stream; screenshot
        // slider low was media. Plain "volume" must raise BOTH so user hears it.
        // Ring/alarm/notification only when explicitly named.
        val named = streamName?.lowercase()?.trim()
        val streams: List<Pair<Int,String>> = when (named) {
            "ring","ringer","ringtone" -> listOf(AudioManager.STREAM_RING to "ring")
            "alarm" -> listOf(AudioManager.STREAM_ALARM to "alarm")
            "notification","notifications" -> listOf(AudioManager.STREAM_NOTIFICATION to "notification")
            else -> listOf(AudioManager.STREAM_VOICE_CALL to "call", AudioManager.STREAM_MUSIC to "media")
        }
        data class R(val label:String,val beforePct:Int,val nowPct:Int,val ok:Boolean,val muted:Boolean)
        val results = streams.mapIndexed { index, (stream,label) ->
            // Show the system volume UI (slider + percent) on the last
            // stream set, so the user sees the change on screen. Earlier
            // streams set silently to avoid flickering two UIs.
            val showUi = index == streams.lastIndex
            val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            val before = am.getStreamVolume(stream)
            val target: Int = when {
                percent != null -> maxOf(1, kotlin.math.round(percent.coerceIn(1,100)/100f*max).toInt())
                dir in listOf("up","increase","higher","barao","badhao") -> (before+maxOf(1,max/7)).coerceAtMost(max)
                dir in listOf("down","decrease","lower","kam","ghatao") -> (before-maxOf(1,max/7)).coerceAtLeast(1)
                dir in listOf("full","max","maximum","highest") -> max
                dir in listOf("low","min","minimum","lowest") -> maxOf(1,max/10)
                dir == "mute" -> 0
                dir == "unmute" -> if (before==0) maxOf(1,max/2) else before
                else -> before
            }.coerceIn(0,max)
            if (dir=="unmute") runCatching { am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, if (showUi) AudioManager.FLAG_SHOW_UI else 0) }
            runCatching { am.setStreamVolume(stream, target, if (showUi) AudioManager.FLAG_SHOW_UI else 0) }
            var now = am.getStreamVolume(stream)
            if (now != target) {
                Thread.sleep(120L)
                runCatching { am.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI) }
                now = am.getStreamVolume(stream)
            }
            val muted = runCatching { am.isStreamMute(stream) }.getOrDefault(now==0)
            val muteOk = when { dir=="mute" -> now==0||muted; target>0 -> now>0&&!muted; else -> true }
            R(label, kotlin.math.round(before.toFloat()/max*100).toInt(),
              kotlin.math.round(now.toFloat()/max*100).toInt(), now==target&&muteOk, muted)
        }
        val label = results.joinToString("+"){it.label}
        val nowPct = results.first().nowPct
        val beforePct = results.first().beforePct
        val detail = results.joinToString(", "){ "${it.label} ${it.nowPct}% (was ${it.beforePct}%)" }
        if (results.any{!it.ok}) {
            return JsonObject().apply {
                addProperty("ok", false); addProperty("error", "volume_not_verified")
                addProperty("hint", "Volume could not be fully verified; live values: $detail. Say exactly that in Hindi once, do not loop, never guess.")
                addProperty("percent", nowPct.toString()); addProperty("before_percent", beforePct.toString())
                addProperty("stream", label); addProperty("detail", detail)
            }
        }
        return ok("volume is $nowPct% ($detail)", mapOf(
            "percent" to nowPct.toString(), "before_percent" to beforePct.toString(),
            "changed_percent" to (nowPct-beforePct).toString(),
            "stream" to label, "detail" to detail, "verified" to "true",
            "hint" to "Done. Say once in Hindi: volume $nowPct percent ho gaya. Do not repeat the command, never guess."
        ))
    }

    fun setFlashlight(on: Boolean): JsonObject {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = runCatching {
            cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull() ?: return fail("no_flash", "No flashlight hardware available.")
        // Verify through the torch callback: ok only when the hardware
        // reports the requested state.
        val latch = CountDownLatch(1)
        val reported = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
        val callback = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(id: String, enabled: Boolean) {
                if (id == cameraId) {
                    reported.set(enabled)
                    if (enabled == on) latch.countDown()
                }
            }
            override fun onTorchModeUnavailable(id: String) {
                if (id == cameraId) latch.countDown()
            }
        }
        return try {
            cm.registerTorchCallback(callback, Handler(Looper.getMainLooper()))
            Thread.sleep(80L) // initial state callback
            cm.setTorchMode(cameraId, on)
            val inTime = latch.await(1_800L, TimeUnit.MILLISECONDS)
            if (inTime && reported.get() == on) {
                ok(if (on) "Flashlight on" else "Flashlight off", mapOf("verified" to "true"))
            } else {
                JsonObject().apply {
                    addProperty("ok", false); addProperty("error", "flashlight_not_verified")
                    addProperty("hint", "Flashlight command was sent but the torch state could not be verified. Tell the user in Hindi once; do not toggle it again in a loop.")
                    addProperty("verified", "false")
                }
            }
        } catch (t: Throwable) {
            if (t is InterruptedException) throw t
            fail("flashlight_failed", t.message ?: "Could not toggle flashlight.")
        } finally {
            runCatching { cm.unregisterTorchCallback(callback) }
        }
    }

    fun setAlarm(hour: Int, minute: Int, label: String?): JsonObject {
        if (hour !in 0..23 || minute !in 0..59) {
            return fail("invalid_time", "Hour must be 0..23 and minute 0..59.")
        }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label.trim())
        }
        val resolvedPkg = runCatching {
            context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
        }.getOrNull()
        if (resolvedPkg.isNullOrBlank()) {
            return fail("alarm_failed", "No clock app can set an alarm. Tell the user in Hindi once.")
        }
        if (BlockedApps.isBlockedAppOrPackage(resolvedPkg, null)) {
            return fail("blocked_app", "Alarm handler is a blocked sensitive app.")
        }
        val started = runCatching { context.startActivity(intent); true }.getOrDefault(false)
        if (!started) return fail("alarm_failed", "Could not set alarm.")
        // Verify: the system's next alarm clock must be the requested time,
        // or the clock app must verifiably come to front.
        val timeText = "%02d:%02d".format(hour, minute)
        val deadline = SystemClock.elapsedRealtime() + 2_500L
        var verified = false
        while (SystemClock.elapsedRealtime() < deadline && !verified) {
            val next = runCatching {
                (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
                    .nextAlarmClock?.triggerTime
            }.getOrNull()
            if (next != null) {
                val cal = java.util.Calendar.getInstance().apply { timeInMillis = next }
                if (cal.get(java.util.Calendar.HOUR_OF_DAY) == hour &&
                    cal.get(java.util.Calendar.MINUTE) == minute
                ) verified = true
            }
            if (!verified && liveForegroundPackage() == resolvedPkg) verified = true
            if (!verified) Thread.sleep(150L)
        }
        return if (verified) {
            ok("Alarm set for $timeText", mapOf(
                "verified" to "true",
                "hint" to "Done. Say once in Hindi the exact alarm time $timeText. Do not guess another time."
            ))
        } else {
            JsonObject().apply {
                addProperty("ok", false); addProperty("error", "alarm_not_verified")
                addProperty("hint", "Alarm request was sent to the clock app but setting it for $timeText could not be verified. Tell the user in Hindi once to check the clock app; do not set it again in a loop.")
                addProperty("verified", "false")
            }
        }
    }

    fun setTimer(seconds: Int, label: String?): JsonObject {
        if (seconds <= 0) return fail("invalid_duration", "Timer seconds must be positive.")
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label.trim())
        }
        val resolvedPkg = runCatching {
            context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
        }.getOrNull()
        if (resolvedPkg.isNullOrBlank()) {
            return fail("timer_failed", "No clock app can set a timer. Tell the user in Hindi once.")
        }
        if (BlockedApps.isBlockedAppOrPackage(resolvedPkg, null)) {
            return fail("blocked_app", "Timer handler is a blocked sensitive app.")
        }
        val started = runCatching { context.startActivity(intent); true }.getOrDefault(false)
        if (!started) return fail("timer_failed", "Could not set timer.")
        val durationText = when {
            seconds % 3600 == 0 -> "${seconds / 3600} hour"
            seconds % 60 == 0 -> "${seconds / 60} minute"
            else -> "$seconds seconds"
        }
        // Android exposes no timer-readback API; the strongest honest check
        // is the clock app verifiably receiving it in the foreground.
        val fg = waitForegroundPackage(2_500L) { it == resolvedPkg }
        return if (fg != null) {
            ok("Timer started for $seconds seconds", mapOf(
                "verified" to "true",
                "hint" to "Done. Say once in Hindi the exact timer duration: $durationText. Do not guess."
            ))
        } else {
            JsonObject().apply {
                addProperty("ok", false); addProperty("error", "timer_not_verified")
                addProperty("hint", "Timer request was sent to the clock app but starting it could not be verified. Tell the user in Hindi once; do not start it again in a loop.")
                addProperty("verified", "false")
            }
        }
    }

    private sealed class ContactResolution {
        data class One(val displayName: String, val number: String) : ContactResolution()
        data class Ambiguous(val names: List<String>) : ContactResolution()
        object NotFound : ContactResolution()
    }

    /**
     * Resolve a contact by exact name first, then whole-token name match
     * (never substring: "Ali" does not resolve "Alina"). Multiple distinct
     * numbers — same name or different — are ambiguous: report, never pick
     * the first. A directly dictated phone number resolves to itself.
     */
    private fun resolveContact(queryRaw: String): ContactResolution {
        val query = queryRaw.trim()
        val digits = query.filter { it.isDigit() }
        val looksLikeNumber = digits.length >= 7 &&
            query.all { it.isDigit() || it in "+-() " }
        if (looksLikeNumber) {
            return ContactResolution.One(query, query.filter { it.isDigit() || it == '+' })
        }
        val rows = ArrayList<Pair<String, String>>()
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null, null, null
        ) ?: return ContactResolution.NotFound
        cursor.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0)?.trim().orEmpty()
                val number = c.getString(1)?.trim().orEmpty()
                if (name.isNotBlank() && number.isNotBlank()) rows.add(name to number)
            }
        }
        val exact = rows.filter { BlockedApps.isExactLabel(it.first, query) }
        val pool = exact.ifEmpty { rows.filter { BlockedApps.namesMatch(it.first, query) } }
        val distinct = pool.distinctBy { it.second.filter { ch -> ch.isDigit() }.takeLast(10) }
        return when {
            distinct.isEmpty() -> ContactResolution.NotFound
            distinct.size == 1 -> ContactResolution.One(distinct.first().first, distinct.first().second)
            else -> ContactResolution.Ambiguous(
                distinct.take(5).map { (name, number) ->
                    "$name (..." + number.filter { it.isDigit() }.takeLast(4) + ")"
                }
            )
        }
    }

    fun callContact(name: String, userConfirmed: Boolean): JsonObject {
        // userConfirmed is model-supplied and never trusted alone: the
        // app-side dialog confirms, valid briefly for that number only.
        val query = name.trim()
        if (query.isEmpty()) return fail("invalid_arg", "Contact name or number is required.")

        val granted = runBlocking {
            PermissionProxyActivity.ensurePermissions(
                context,
                arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
            )
        }
        if (!granted) {
            return fail("permission_denied", "Contacts or call permission was denied.")
        }

        val resolved = when (val r = resolveContact(query)) {
            is ContactResolution.One -> r
            is ContactResolution.Ambiguous -> return fail(
                "contact_ambiguous",
                "More than one contact matches '$query': ${r.names.joinToString(", ")}. " +
                    "Nobody was called. Ask the user once which one."
            )
            ContactResolution.NotFound -> return fail(
                "contact_not_found", "No contact found matching '$query'. Nobody was called."
            )
        }
        val numberKey = resolved.number.filter { it.isDigit() || it == '+' }
        val confirmedUntil = confirmedCalls[numberKey] ?: 0L
        if (System.currentTimeMillis() > confirmedUntil) {
            val last4 = resolved.number.filter { it.isDigit() }.takeLast(4)
            val confirmed = runBlocking {
                PermissionProxyActivity.ensureConfirmation(
                    context, "Jarvis confirmation",
                    "Call ${resolved.displayName} (...$last4)?"
                )
            }
            if (!confirmed) {
                return fail(
                    "needs_confirmation",
                    "The user did not confirm calling ${resolved.displayName} on the phone dialog. Nobody was called. Ask once in Hindi; do not retry in a loop."
                )
            }
            // Short window, this number only — never a forever pass.
            confirmedCalls[numberKey] = System.currentTimeMillis() + CALL_CONFIRM_WINDOW_MS
        }

        val hasCallPermission = ContextCompat.checkSelfPermission(
            context, Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasCallPermission) {
            // A dialer screen is not a call; report it honestly as not called.
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_DIAL, Uri.parse("tel:$numberKey"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            return fail(
                "call_permission_denied",
                "Call permission is off, so the dialer was opened but nobody was called. Tell the user in Hindi once."
            )
        }
        val started = runCatching {
            context.startActivity(
                Intent(Intent.ACTION_CALL, Uri.parse("tel:$numberKey"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
        if (!started) return fail("call_failed", "Could not place call.")
        // Verify the call actually started: in-call audio mode or the dialer
        // / in-call UI in front.
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val deadline = SystemClock.elapsedRealtime() + 3_000L
        var verified = false
        while (SystemClock.elapsedRealtime() < deadline && !verified) {
            if (am.mode == AudioManager.MODE_IN_CALL ||
                am.mode == AudioManager.MODE_IN_COMMUNICATION
            ) verified = true
            val fg = liveForegroundPackage().orEmpty()
            if (fg.contains("dialer") || fg.contains("incall") ||
                fg == "com.google.android.dialer" || fg == "com.android.dialer" ||
                fg == "com.android.server.telecom"
            ) verified = true
            if (!verified) Thread.sleep(150L)
        }
        return if (verified) {
            ok("Calling ${resolved.displayName}", mapOf("verified" to "true"))
        } else {
            JsonObject().apply {
                addProperty("ok", false); addProperty("error", "call_not_verified")
                addProperty("hint", "Call was started for ${resolved.displayName} but an active call could not be verified. Tell the user in Hindi once; do not call again in a loop.")
                addProperty("verified", "false")
            }
        }
    }

    /**
     * Answer the currently ringing call, however it arrived:
     *  1. VoIP (IMO/Messenger/WhatsApp) or phone notification ANSWER
     *     action stored by JarvisNotificationListener - fired first,
     *     no permission dialog delays it;
     *  2. ringing SIM call via TelecomManager.acceptRingingCall
     *     (ANSWER_PHONE_CALLS + READ_PHONE_STATE, requested through
     *     PermissionProxyActivity when missing);
     *  3. accessibility tap on an Answer/Accept/Receive/কল ধরুন button
     *     in a known calling app / dialer (opening the call screen via
     *     the notification full-screen intent first when needed).
     * Success is claimed only when an in-call state is verified
     * (Telecom in-call / MODE_IN_CALL / ongoing-call notification /
     * end-call button on screen); otherwise the honest failure says
     * the answer could not be verified. No caller name/number is read.
     */
    fun answerCall(): JsonObject {
        val attempted = ArrayList<String>()
        var stored = JarvisNotificationListener.latestIncomingCallAction()
        val ringing = phoneRinging()
        val answerNodePkg = findAnswerNode()?.second

        // Already talking and nothing ringing: that IS the wanted state.
        if (stored == null && ringing != true && answerNodePkg == null &&
            isVerifiedInCall(null)
        ) {
            AudioSessionRouter.requestDuckLease(6_000L, callLike = true)
            return ok(
                "Call is already answered and in progress",
                mapOf(
                    "status" to "already_in_call", "verified" to "true",
                    "method" to "already_in_call"
                )
            )
        }

        // 1) Notification answer action (VoIP + phone heads-up).
        val storedAnswer = stored?.answerIntent
        if (stored != null && storedAnswer != null) {
            attempted.add("notification_action")
            val pkg = stored.packageName
            val sent = runCatching { storedAnswer.send(); true }
                .getOrDefault(false)
            if (sent && waitAnswered(pkg, 4_000L)) {
                JarvisNotificationListener.clearIncomingCallAction(stored.key)
                return answeredOk("notification_action", pkg)
            }
            if (sent) JarvisNotificationListener.clearIncomingCallAction(stored.key)
            stored = JarvisNotificationListener.latestIncomingCallAction()
        }

        // 2) Ringing SIM call, permission already granted.
        if (phoneRinging() == true && hasAnswerCallPermissions()) {
            attempted.add("telecom")
            if (acceptRingingViaTelecom() && waitAnswered(null, 3_500L)) {
                return answeredOk("telecom", null)
            }
        }

        // 3) Accessibility tap on the on-screen answer button.
        if (tapAnswerNode()) {
            attempted.add("accessibility")
            if (waitAnswered(answerNodePkg, 4_000L)) {
                return answeredOk("accessibility", answerNodePkg)
            }
        }

        // 4) Open the incoming-call screen (full-screen intent), then tap.
        val storedOpen = stored?.openIntent
        if (stored != null && storedOpen != null) {
            attempted.add("notification_open_then_tap")
            val pkg = stored.packageName
            val sent = runCatching { storedOpen.send(); true }
                .getOrDefault(false)
            if (sent) {
                Thread.sleep(800L)
                if (tapAnswerNode() && waitAnswered(pkg, 4_000L)) {
                    JarvisNotificationListener.clearIncomingCallAction(stored.key)
                    return answeredOk("accessibility", pkg)
                }
            }
        }

        // 5) Telecom path, requesting the runtime permissions first.
        //    Done last so a permission dialog never delays a VoIP
        //    answer above; still done with no call evidence so the
        //    first "call ধরো" grants permission for the next ring.
        // Never pop a permission dialog over a VoIP call that was
        // just answered but not verified: only ask when nothing else
        // was attempted, or a SIM call is known to be ringing.
        if (!hasAnswerCallPermissions() &&
            (attempted.isEmpty() || phoneRinging() == true)
        ) {
            val granted = runBlocking {
                PermissionProxyActivity.ensurePermissions(
                    context,
                    arrayOf(
                        Manifest.permission.ANSWER_PHONE_CALLS,
                        Manifest.permission.READ_PHONE_STATE
                    )
                )
            }
            if (!granted) {
                return fail(
                    "permission_denied",
                    "Answer-call permission was denied, so a ringing phone " +
                        "call could not be answered by Jarvis. Tell the user " +
                        "in Hindi once to allow the phone permission, or to " +
                        "answer on the phone himself. Do not retry in a loop."
                )
            }
            // Permission just granted: the call may still be ringing,
            // and a fresh notification action may have arrived meanwhile.
            val fresh = JarvisNotificationListener.latestIncomingCallAction()
            val freshAnswer = fresh?.answerIntent
            if (fresh != null && freshAnswer != null &&
                runCatching { freshAnswer.send(); true }.getOrDefault(false) &&
                waitAnswered(fresh.packageName, 4_000L)
            ) {
                JarvisNotificationListener.clearIncomingCallAction(fresh.key)
                return answeredOk("notification_action", fresh.packageName)
            }
            if (tapAnswerNode() && waitAnswered(null, 4_000L)) {
                return answeredOk("accessibility", null)
            }
        }
        if (phoneRinging() == true ||
            audioMode() == AudioManager.MODE_RINGTONE
        ) {
            attempted.add("telecom")
            if (acceptRingingViaTelecom() && waitAnswered(null, 3_500L)) {
                return answeredOk("telecom", null)
            }
        }

        if (isVerifiedInCall(null)) {
            AudioSessionRouter.requestDuckLease(6_000L, callLike = true)
            return ok(
                "Call is answered and in progress",
                mapOf(
                    "status" to "already_in_call", "verified" to "true",
                    "method" to "already_in_call"
                )
            )
        }
        return if (attempted.isEmpty()) {
            fail(
                "no_incoming_call",
                "No ringing or incoming call was found, so nothing was " +
                    "answered. Tell the user in Hindi once that no call " +
                    "is coming in right now."
            )
        } else {
            JsonObject().apply {
                addProperty("ok", false)
                addProperty("error", "answer_not_verified")
                addProperty("status", "outcome_unknown")
                addProperty("verified", "false")
                addProperty("attempted", attempted.joinToString(","))
                addProperty(
                    "hint",
                    "Answering was attempted (${attempted.joinToString(", ")}) " +
                        "but an active call could not be verified; it may " +
                        "already be answered or may have ended. Tell the " +
                        "user in Hindi once to check the phone; do not " +
                        "claim the call was answered and do not retry in a loop."
                )
            }
        }
    }

    private fun answeredOk(method: String, pkg: String?): JsonObject {
        // কল ধরতে বললে call sound কমবে: duck the just-answered call
        // under Jarvis's confirmation speech, restore exactly after.
        AudioSessionRouter.requestDuckLease(6_000L, callLike = true)
        val extras = mutableMapOf(
            "status" to "answered", "verified" to "true", "method" to method
        )
        if (!pkg.isNullOrBlank()) extras["package"] = pkg
        return ok("Call answered", extras)
    }

    private fun hasAnswerCallPermissions(): Boolean =
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.ANSWER_PHONE_CALLS
        ) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.READ_PHONE_STATE
            ) == PackageManager.PERMISSION_GRANTED

    private fun telecomManager(): android.telecom.TelecomManager? =
        context.getSystemService(Context.TELECOM_SERVICE)
            as? android.telecom.TelecomManager

    /** True/false when readable, null when permission/API cannot tell. */
    @android.annotation.SuppressLint("MissingPermission")
    private fun phoneRinging(): Boolean? {
        if (Build.VERSION.SDK_INT < 31) return null
        if (!hasAnswerCallPermissions()) return null
        return runCatching { telecomManager()?.let { it.javaClass.getMethod("isRinging").invoke(it) as? Boolean } }.getOrNull()
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun acceptRingingViaTelecom(): Boolean {
        if (!hasAnswerCallPermissions()) return false
        return runCatching {
            val telecom = telecomManager() ?: return false
            telecom.acceptRingingCall()
            true
        }.getOrDefault(false)
    }

    private fun audioMode(): Int =
        (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
            ?.mode ?: AudioManager.MODE_NORMAL

    /**
     * Strong in-call proof only. MODE_IN_COMMUNICATION is NOT used:
     * Jarvis's own live session sets it, so it proves nothing about a
     * phone/VoIP call.
     */
    @android.annotation.SuppressLint("MissingPermission")
    private fun isVerifiedInCall(pkg: String?): Boolean {
        if (Build.VERSION.SDK_INT >= 31 && hasAnswerCallPermissions()) {
            if (runCatching { telecomManager()?.isInCall }
                    .getOrDefault(false) == true
            ) return true
        }
        if (audioMode() == AudioManager.MODE_IN_CALL) return true
        if (JarvisNotificationListener.hasOngoingCallNotification(pkg)) {
            return true
        }
        return hasEndCallNode()
    }

    private fun waitAnswered(pkg: String?, timeoutMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (isVerifiedInCall(pkg)) return true
            Thread.sleep(150L)
        }
        return isVerifiedInCall(pkg)
    }

    private fun callNodeLabel(
        node: android.view.accessibility.AccessibilityNodeInfo
    ): String = node.text?.toString()?.trim().orEmpty()
        .ifBlank { node.contentDescription?.toString()?.trim().orEmpty() }
        .lineSequence().firstOrNull()?.trim()?.lowercase().orEmpty()

    private fun walkCallNodes(
        root: android.view.accessibility.AccessibilityNodeInfo
    ): List<android.view.accessibility.AccessibilityNodeInfo> {
        val nodes = ArrayList<android.view.accessibility.AccessibilityNodeInfo>()
        var visited = 0
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo?) {
            if (node == null || nodes.size >= 600 || ++visited > 2500) return
            nodes.add(node)
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        walk(root)
        return nodes
    }

    private fun isAnswerLabel(label: String): Boolean =
        label.isNotEmpty() &&
            ANSWER_CALL_LABELS.any { label == it || label.startsWith("$it ") } &&
            DECLINE_CALL_LABELS.none { label.contains(it) }

    /**
     * Answer button on the current screen + its package, or null.
     * Restricted to known calling apps/dialer/system UI, unless the
     * label itself is unmistakably a call answer ("answer call",
     * "কল ধরুন"), so a stray "Accept" elsewhere is never tapped.
     */
    private fun findAnswerNode():
        Pair<android.view.accessibility.AccessibilityNodeInfo, String>? {
        val service = JarvisAccessibilityService.instance ?: return null
        val root = runCatching { service.rootInActiveWindow }.getOrNull()
            ?: return null
        val rootPkg = root.packageName?.toString().orEmpty()
        if (rootPkg == context.packageName) return null
        val knownCallApp = rootPkg in ANSWER_CALL_PACKAGES
        // Plain "Accept"/"Answer" inside a chat app can be a message
        // request, not a call: in VoIP apps it counts only with call
        // evidence (stored incoming-call notification / ringing).
        // Dialer/in-call/system UI and unmistakable call labels count
        // on their own.
        val callEvidence =
            JarvisNotificationListener.latestIncomingCallAction() != null ||
                phoneRinging() == true ||
                audioMode() == AudioManager.MODE_RINGTONE
        val node = walkCallNodes(root).firstOrNull { candidate ->
            if (!candidate.isVisibleToUser || !candidate.isEnabled ||
                candidate.isEditable
            ) {
                false
            } else {
                val label = callNodeLabel(candidate)
                val strong = label in STRONG_ANSWER_LABELS ||
                    STRONG_ANSWER_LABELS.any { label.startsWith("$it ") }
                isAnswerLabel(label) &&
                    (strong || rootPkg in DIALER_CALL_PACKAGES ||
                        (knownCallApp && callEvidence))
            }
        } ?: return null
        return node to rootPkg
    }

    private fun hasEndCallNode(): Boolean {
        val service = JarvisAccessibilityService.instance ?: return false
        val root = runCatching { service.rootInActiveWindow }.getOrNull()
            ?: return false
        val rootPkg = root.packageName?.toString().orEmpty()
        if (rootPkg == context.packageName) return false
        return walkCallNodes(root).any { candidate ->
            if (!candidate.isVisibleToUser || candidate.isEditable) {
                false
            } else {
                val label = callNodeLabel(candidate)
                END_CALL_LABELS.any { label == it || label.startsWith("$it ") }
            }
        }
    }

    private fun tapAnswerNode(): Boolean {
        val service = JarvisAccessibilityService.instance ?: return false
        val (node, _) = findAnswerNode() ?: return false
        var cur: android.view.accessibility.AccessibilityNodeInfo? = node
        com.jarvis.assistant.features.HandEffectOverlay.jarvisClickNode(context, cur)
        var hops = 0
        while (cur != null && hops < 5) {
            if (cur.isClickable && cur.isEnabled && runCatching {
                    cur.performAction(
                        android.view.accessibility.AccessibilityNodeInfo
                            .ACTION_CLICK
                    )
                }.getOrDefault(false)
            ) return true
            cur = cur.parent; hops++
        }
        val r = android.graphics.Rect(); node.getBoundsInScreen(r)
        if (r.width() <= 0 || r.height() <= 0) return false
        val path = android.graphics.Path().apply {
            moveTo(r.centerX().toFloat(), r.centerY().toFloat())
        }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(
                android.accessibilityservice.GestureDescription
                    .StrokeDescription(path, 0L, 60L)
            ).build()
        return runCatching { service.dispatchGesture(gesture, null, null) }
            .getOrDefault(false)
    }

    fun sendSms(to: String, message: String, userConfirmed: Boolean): JsonObject {
        // userConfirmed is model-supplied and never trusted alone.
        if (to.isBlank() || message.isBlank()) return fail("invalid_arg", "to and message required.")
        if (BlockedApps.isSensitiveContent(message)) {
            return fail("blocked_text", "Sending passwords, PINs, OTPs, or payment card numbers by SMS is blocked. Tell the user in Hindi once.")
        }
        val granted = runBlocking {
            PermissionProxyActivity.ensurePermissions(
                context,
                arrayOf(Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS)
            )
        }
        if (!granted) return fail("permission_denied", "SMS permission denied.")
        val resolved = when (val r = resolveContact(to)) {
            is ContactResolution.One -> r
            is ContactResolution.Ambiguous -> return fail(
                "contact_ambiguous",
                "More than one contact matches '$to': ${r.names.joinToString(", ")}. No SMS was sent. Ask the user once which one."
            )
            ContactResolution.NotFound -> return fail(
                "contact_not_found", "No contact matching '$to'. No SMS was sent."
            )
        }
        val confirmed = runBlocking {
            PermissionProxyActivity.ensureConfirmation(
                context, "Jarvis confirmation",
                "Send SMS to ${resolved.displayName}?\n\n$message"
            )
        }
        if (!confirmed) {
            return fail(
                "needs_confirmation",
                "The user did not confirm the SMS on the phone dialog. No SMS was sent. Ask once in Hindi; do not retry in a loop."
            )
        }
        val number = resolved.number.filter { it.isDigit() || it == '+' }
        // Verify with the sent-result broadcast: ok only on RESULT_OK for
        // every part. Failure and timeout are reported, never claimed sent.
        val action = "com.jarvis.assistant.SMS_SENT." +
            smsRequestCounter.incrementAndGet().toString()
        val sm = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION") SmsManager.getDefault()
        }
        val parts = runCatching { sm.divideMessage(message) }.getOrNull()
            ?: return fail("sms_failed", "Could not prepare SMS.")
        val remaining = AtomicInteger(parts.size)
        val failures = AtomicInteger(0)
        val latch = CountDownLatch(1)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (resultCode != Activity.RESULT_OK) failures.incrementAndGet()
                if (remaining.decrementAndGet() <= 0) latch.countDown()
            }
        }
        var registered = false
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(receiver, IntentFilter(action))
            }
            registered = true
            fun sentIntent(part: Int): PendingIntent = PendingIntent.getBroadcast(
                context, part, Intent(action).setPackage(context.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            if (parts.size > 1) {
                val intents = ArrayList<PendingIntent>()
                for (i in parts.indices) intents.add(sentIntent(i))
                sm.sendMultipartTextMessage(number, null, parts, intents, null)
            } else {
                sm.sendTextMessage(number, null, message, sentIntent(0), null)
            }
            val inTime = latch.await(10L, TimeUnit.SECONDS)
            when {
                inTime && failures.get() == 0 ->
                    ok("SMS sent to ${resolved.displayName}", mapOf("verified" to "true"))
                inTime -> fail(
                    "sms_failed",
                    "SMS to ${resolved.displayName} failed to send. Tell the user in Hindi once; do not resend in a loop."
                )
                else -> JsonObject().apply {
                    addProperty("ok", false); addProperty("error", "sms_not_verified")
                    addProperty("hint", "SMS to ${resolved.displayName} was submitted but sending could not be verified; it may still have sent. Tell the user in Hindi once; do NOT send it again.")
                    addProperty("verified", "false")
                }
            }
        } catch (t: Throwable) {
            if (t is InterruptedException) throw t
            fail("sms_failed", t.message ?: "SMS failed")
        } finally {
            if (registered) runCatching { context.unregisterReceiver(receiver) }
        }
    }

    // Brightness percent = the slider percent the user sees. Android/HyperOS
    // stores screen_brightness_float in LINEAR space while the slider works in
    // gamma (HLG) space: writing float=0.10 for "10%" put the slider at ~54%
    // (the phone-test bug: 10% looked half, 5% a little less than half).
    // Convert slider percent -> linear float with the AOSP HLG transfer, keep
    // the legacy int in sync from that float, then read back and report the
    // true slider percent. Mapping check: 5%->float 0.00083, 10%->0.00333,
    // 50%->0.0833, 100%->1.0; inverse returns 5/10/50/100.
    private fun sliderPctToLinearFloat(pct: Int): Float {
        val gamma = pct.coerceIn(0, 100) / 100f
        val ret = if (gamma <= 0.5f) {
            val x = gamma / 0.5f; x * x
        } else {
            kotlin.math.exp((gamma - 0.55991073f) / 0.17883277f) + 0.28466892f
        }
        return (ret.coerceIn(0f, 12f) / 12f).coerceIn(0f, 1f)
    }

    private fun linearFloatToSliderPct(linear: Float): Int {
        val normalized = linear.coerceIn(0f, 1f) * 12f
        val gamma = if (normalized <= 1f) {
            kotlin.math.sqrt(normalized) * 0.5f
        } else {
            0.17883277f * kotlin.math.ln(normalized - 0.28466892f) + 0.55991073f
        }
        return kotlin.math.round(gamma.coerceIn(0f, 1f) * 100).toInt()
    }

    /** Live brightness slider percent, or -1 if unreadable. Never guessed. */
    private fun currentBrightnessPct(): Int {
        val resolver = context.contentResolver
        val floatVal = runCatching {
            Settings.System.getFloat(resolver, "screen_brightness_float")
        }.getOrNull()
        if (floatVal != null && floatVal >= 0f) return linearFloatToSliderPct(floatVal)
        val raw = runCatching {
            Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrNull() ?: return -1
        // Legacy int is linear 0..255 synced from the float.
        return linearFloatToSliderPct(raw.coerceIn(0, 255) / 255f)
    }

    fun setBrightness(percent: Int?, direction: String? = null): JsonObject {
        if (!Settings.System.canWrite(context)) {
            val nowMs = SystemClock.elapsedRealtime()
            if (nowMs - lastBrightnessPromptAtMs > 60_000L) {
                lastBrightnessPromptAtMs = nowMs
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, AndroidUri.parse("package:" + context.packageName))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
            return fail("permission_needed", "Modify system settings is OFF for Jarvis and its exact permission page was opened once. Tell user in Hindi once to turn it ON for Jarvis and come back, then say brightness again. Do not loop.")
        }
        val resolver = context.contentResolver
        // Live-read only. Unknown is reported as unknown, never guessed as 50.
        val currentPct = currentBrightnessPct().takeIf { it >= 0 }
        val dir = direction?.lowercase()?.trim()
        val targetPct = when {
            percent != null -> percent.coerceIn(1, 100)
            dir in listOf("up", "increase", "higher", "barao", "badhao") ->
                (currentPct ?: return fail(
                    "brightness_unknown",
                    "Current brightness could not be read, so up/down cannot be calculated. Tell the user in Hindi once and ask for an exact percent (1-100). Never guess."
                )) .let { (it + 20).coerceAtMost(100) }
            dir in listOf("down", "decrease", "lower", "kam", "ghatao") ->
                (currentPct ?: return fail(
                    "brightness_unknown",
                    "Current brightness could not be read, so up/down cannot be calculated. Tell the user in Hindi once and ask for an exact percent (1-100). Never guess."
                )).let { (it - 20).coerceAtLeast(1) }
            dir in listOf("full", "max", "maximum", "highest") -> 100
            dir in listOf("low", "min", "minimum", "lowest") -> 10
            else -> return fail("invalid_arg", "Provide percent (1-100) or direction (up/down/full/low).")
        }
        val previousMode = runCatching {
            Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE)
        }.getOrNull()
        val wasAuto = previousMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        val targetFloat = sliderPctToLinearFloat(targetPct)
        val targetRaw = kotlin.math.round(targetFloat * 255).toInt().coerceIn(1, 255)
        fun applyBrightness(): Int {
            // Manual mode during the set, or auto-brightness overrides the
            // level at once. Previous auto state is restored afterwards.
            runCatching {
                Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            }
            runCatching { Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, targetRaw) }
            runCatching { Settings.System.putFloat(resolver, "screen_brightness_float", targetFloat) }
            Thread.sleep(200L)
            return currentBrightnessPct()
        }
        var readPct = applyBrightness()
        if (readPct < 0 || kotlin.math.abs(readPct - targetPct) > 2) {
            readPct = applyBrightness()
        }
        val beforeText = currentPct?.toString() ?: "unknown"
        if (readPct < 0 || kotlin.math.abs(readPct - targetPct) > 2) {
            // Restore auto even on failure so we never leave the phone in a
            // mode the user did not choose.
            if (wasAuto) runCatching {
                Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            }
            val liveText = if (readPct >= 0) "$readPct%" else "unknown"
            return JsonObject().apply {
                addProperty("ok", false); addProperty("error", "brightness_not_verified")
                addProperty("hint", "Brightness could not be verified within 2 percent of $targetPct%; live phone value reads $liveText. Say exactly that in Hindi once, do not loop, never guess.")
                addProperty("percent", if (readPct >= 0) readPct.toString() else "unknown")
                addProperty("before_percent", beforeText)
                addProperty("auto_restored", wasAuto.toString())
            }
        }
        // Verified at target in manual mode. Restore the previous auto state
        // if there was one, then live-read again: auto may move the level,
        // and the reported percent is the final live value.
        var autoRestored = false
        if (wasAuto) {
            autoRestored = runCatching {
                Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            }.getOrDefault(false)
            if (autoRestored) Thread.sleep(250L)
        }
        val finalPct = currentBrightnessPct().takeIf { it >= 0 } ?: readPct
        showBrightnessPercent(finalPct)
        val autoNote = if (autoRestored) {
            " Auto-brightness was restored, so the level may change with light; live value now $finalPct percent."
        } else ""
        return ok("Brightness $finalPct%", mapOf(
            "percent" to finalPct.toString(), "before_percent" to beforeText,
            "verified_percent" to readPct.toString(),
            "auto_restored" to autoRestored.toString(),
            "verified" to "true",
            "hint" to "Done. Say once in Hindi: brightness $finalPct percent.$autoNote Do not repeat the command, never guess."
        ))
    }

    /**
     * Show the new brightness percent on screen: a brief overlay pill
     * (system brightness UI cannot be summoned by an app), or a toast
     * when overlay permission is off. Posted to the main thread; never
     * blocks or fails the brightness change itself.
     */
    private fun showBrightnessPercent(pct: Int) {
        val text = "Brightness $pct%"
        Handler(Looper.getMainLooper()).post {
            runCatching {
                if (Settings.canDrawOverlays(context)) {
                    val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                    val view = android.widget.TextView(context).apply {
                        this.text = text
                        textSize = 15f
                        setTextColor(0xFFFFFFFF.toInt())
                        setPadding(36, 18, 36, 18)
                        background = android.graphics.drawable.GradientDrawable().apply {
                            cornerRadius = 48f
                            setColor(0xCC1B3A24.toInt())
                        }
                    }
                    val params = WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                        PixelFormat.TRANSLUCENT
                    ).apply {
                        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                        y = 120
                    }
                    wm.addView(view, params)
                    Handler(Looper.getMainLooper()).postDelayed({
                        runCatching { wm.removeView(view) }
                    }, 1_400L)
                } else {
                    android.widget.Toast.makeText(
                        context, text, android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    /** Live phone facts: clock (Asia/Dhaka) and battery. Never guessed. */
    fun phoneStatus(what: String): JsonObject {
        val tz = java.util.TimeZone.getTimeZone("Asia/Dhaka")
        val now = java.util.Date()
        val timeFmt = java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).apply { timeZone = tz }
        val dateFmt = java.text.SimpleDateFormat("EEEE, d MMMM yyyy", java.util.Locale.US).apply { timeZone = tz }
        val batteryIntent = context.registerReceiver(
            null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)
        )
        val level = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
        // Unknown is "unknown", never -1 percent and never guessed.
        val batteryPct: Int? = if (level >= 0 && scale > 0) {
            kotlin.math.round(level.toFloat() / scale * 100).toInt()
        } else null
        val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
            status == android.os.BatteryManager.BATTERY_STATUS_FULL
        val brightnessPct: Int? = currentBrightnessPct().takeIf { it >= 0 }
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fun volPct(stream: Int): Int {
            val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            return kotlin.math.round(am.getStreamVolume(stream).toFloat() / max * 100).toInt()
        }
        val mediaVol = volPct(AudioManager.STREAM_MUSIC)
        val ringVol = volPct(AudioManager.STREAM_RING)
        val callVol = volPct(AudioManager.STREAM_VOICE_CALL)
        val alarmVol = volPct(AudioManager.STREAM_ALARM)
        val notifVol = volPct(AudioManager.STREAM_NOTIFICATION)
        val batteryText = batteryPct?.let { "$it percent" } ?: "unknown"
        val brightnessText = brightnessPct?.let { "$it percent" } ?: "unknown"
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("time_dhaka", timeFmt.format(now))
            addProperty("date_dhaka", dateFmt.format(now))
            if (batteryPct != null) addProperty("battery_percent", batteryPct)
            else addProperty("battery_percent", "unknown")
            addProperty("charging", charging)
            if (brightnessPct != null) addProperty("brightness_percent", brightnessPct)
            else addProperty("brightness_percent", "unknown")
            addProperty("media_volume_percent", mediaVol)
            addProperty("ring_volume_percent", ringVol)
            addProperty("call_volume_percent", callVol)
            addProperty("alarm_volume_percent", alarmVol)
            addProperty("notification_volume_percent", notifVol)
            addProperty("hint", "These are live phone values. Say exactly the asked one in Hindi: time ${timeFmt.format(now)}, battery $batteryText" +
                (if (charging) ", charging" else "") +
                ", brightness $brightnessText, media volume $mediaVol percent, ring volume $ringVol percent, call volume $callVol percent. If a value is unknown, say it could not be read. Never guess or change the numbers.")
        }
    }

    fun openCamera(): JsonObject {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolvedPkg = runCatching {
            context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
        }.getOrNull()
        if (resolvedPkg.isNullOrBlank()) return openApp("camera")
        if (BlockedApps.isBlockedAppOrPackage(resolvedPkg, null)) {
            return fail("blocked_app", "Camera handler is a blocked sensitive app.")
        }
        val started = runCatching { context.startActivity(intent); true }.getOrDefault(false)
        if (!started) return openApp("camera")
        val fg = waitForegroundPackage(2_500L) { it == resolvedPkg }
            ?: waitForegroundPackage(600L) { it != context.packageName && it.contains("camera") }
        return if (fg != null) {
            ok("Camera opened", mapOf("foreground" to fg, "verified" to "true"))
        } else {
            JsonObject().apply {
                addProperty("ok", false); addProperty("error", "camera_not_verified")
                addProperty("hint", "Camera was requested but opening could not be verified. Tell the user in Hindi once; do not open it again in a loop.")
                addProperty("verified", "false")
            }
        }
    }

    fun readNotifications(): JsonObject {
        if (!JarvisNotificationListener.connected) {
            runCatching { context.startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return fail("permission_needed", "Notification access page opened; tell user in Hindi to allow Jarvis notification access, then ask again.")
        }
        val items = JarvisNotificationListener.latest(10)
        val caller = JarvisCallScreeningService.lastCaller
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("notifications", if (items.isEmpty()) "none" else items.joinToString(" | "))
            if (caller.isNotBlank()) addProperty("last_caller", caller)
            addProperty("hint", "Read only what user asked, in Hindi. Do not read private text unasked.")
        }
    }


    companion object {
        private val openLock = Any()
        private val packageCache = java.util.concurrent.ConcurrentHashMap<String, String>()
        private val launchComponentCache = java.util.concurrent.ConcurrentHashMap<String, android.content.ComponentName>()
        @Volatile private var lastLaunchedPackage: String? = null
        @Volatile private var lastLaunchedAtMs: Long = 0L
        @Volatile private var lastBrightnessPromptAtMs: Long = 0L
        private const val CALL_CONFIRM_WINDOW_MS = 2 * 60_000L
        private val ANSWER_CALL_PACKAGES = setOf(
            "com.imo.android.imoim", "com.facebook.orca",
            "com.whatsapp", "com.whatsapp.w4b",
            "com.google.android.dialer", "com.android.dialer",
            "com.android.incallui", "com.android.server.telecom",
            "com.android.systemui", "com.samsung.android.incallui",
            "com.miui.securitycenter"
        )
        private val DIALER_CALL_PACKAGES = setOf(
            "com.google.android.dialer", "com.android.dialer",
            "com.android.incallui", "com.android.server.telecom",
            "com.android.systemui", "com.samsung.android.incallui"
        )
        private val ANSWER_CALL_LABELS = listOf(
            "answer", "accept", "receive", "answer call", "accept call",
            "receive call", "join call",
            "কল ধরুন", "কল ধরো", "ধরুন", "উত্তর দিন", "কল রিসিভ",
            "কলটি ধরুন", "रिसीव", "उत्तर दें", "कॉल उठाएं"
        )
        private val STRONG_ANSWER_LABELS = listOf(
            "answer call", "accept call", "receive call",
            "কল ধরুন", "কল ধরো", "উত্তর দিন", "কল রিসিভ", "কলটি ধরুন"
        )
        private val DECLINE_CALL_LABELS = listOf(
            "decline", "reject", "dismiss", "end", "hang up",
            "কেটে দিন", "বাতিল", "প্রত্যাখ্যান"
        )
        private val END_CALL_LABELS = listOf(
            "end call", "hang up", "কল শেষ", "কল কাটুন", "কল শেষ করুন"
        )
        private val smsRequestCounter = AtomicInteger(0)
    }

    private fun ok(message: String, extras: Map<String, String> = emptyMap()): JsonObject {
        return JsonObject().apply {
            addProperty("ok", true)
            addProperty("message", message)
            for ((k, v) in extras) addProperty(k, v)
        }
    }

    private fun fail(error: String, hint: String): JsonObject {
        return JsonObject().apply {
            addProperty("ok", false)
            addProperty("error", error)
            addProperty("hint", hint)
        }
    }
}
