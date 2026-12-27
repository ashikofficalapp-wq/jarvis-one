package com.jarvis.assistant.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

/**
 * Accessibility service backing ScreenInspector and screen-control tools on a
 * dedicated HandlerThread.
 *
 * Audit fixes:
 * - onServiceConnected can fire again on reconnect: the old HandlerThread is
 *   quit before a new one starts (no thread leak), and onUnbind/onDestroy
 *   both clean up.
 * - isEnabled compares normalised component names (Settings may store the
 *   long "pkg/pkg.Class" form while flattenToString gives "pkg/.Class", which
 *   previously read as disabled) and trusts the Settings list over a stale
 *   in-process instance.
 * - Foreground-package tracking ignores dialog, keyboard/IME, permission and
 *   system-UI windows, so lastForegroundPackage stays the real app the user
 *   is in instead of going stale on a popup or keyboard.
 */
class JarvisAccessibilityService : AccessibilityService() {

    private var handlerThread: HandlerThread? = null
    private var serviceHandler: Handler? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        startHandlerThread()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString()?.takeIf { it.isNotBlank() } ?: return
        if (isTransientWindowPackage(pkg)) return
        // Dialog windows report the host app's package with a Dialog class;
        // they are not a foreground-app change.
        val className = event.className?.toString().orEmpty()
        if (className.contains("Dialog", ignoreCase = true) ||
            className.contains("PopupWindow", ignoreCase = true)
        ) return
        lastForegroundPackage = pkg
        lastForegroundAtMs = SystemClock.elapsedRealtime()
    }

    override fun onInterrupt() {
        // Nothing ongoing to interrupt.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    /** Hand-mode cursor click at screen coordinates. */
    fun gestureTap(x: Float, y: Float) {
        com.jarvis.assistant.features.HandEffectOverlay.jarvisClick(this, x, y)
        runCatching {
            val path = android.graphics.Path().apply { moveTo(x, y) }
            val stroke = android.accessibilityservice.GestureDescription
                .StrokeDescription(path, 0L, 90L)
            dispatchGesture(
                android.accessibilityservice.GestureDescription.Builder()
                    .addStroke(stroke).build(), null, null
            )
        }
    }

    /** Hand-mode scroll swipe. */
    fun gestureSwipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        com.jarvis.assistant.features.HandEffectOverlay.jarvisSwipe(this, x1, y1, x2, y2)
        runCatching {
            val path = android.graphics.Path().apply {
                moveTo(x1, y1); lineTo(x2, y2)
            }
            val stroke = android.accessibilityservice.GestureDescription
                .StrokeDescription(path, 0L, 320L)
            dispatchGesture(
                android.accessibilityservice.GestureDescription.Builder()
                    .addStroke(stroke).build(), null, null
            )
        }
    }

    /**
     * Visual screen seeing: one screenshot as JPEG bytes (API 30+),
     * so pictures/video on screen can be described, not only labels.
     * Blocking up to ~4 s; null when unavailable/blocked.
     */
    fun screenshotJpeg(): ByteArray? {
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: ByteArray? = null
        runCatching {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                java.util.concurrent.Executors.newSingleThreadExecutor(),
                object : TakeScreenshotCallback {
                    override fun onSuccess(
                        screenshot: ScreenshotResult
                    ) {
                        runCatching {
                            val bitmap = android.graphics.Bitmap
                                .wrapHardwareBuffer(
                                    screenshot.hardwareBuffer,
                                    screenshot.colorSpace
                                )?.copy(
                                    android.graphics.Bitmap.Config.ARGB_8888,
                                    false
                                )
                            if (bitmap != null) {
                                val scaled = android.graphics.Bitmap
                                    .createScaledBitmap(
                                        bitmap,
                                        bitmap.width / 2,
                                        bitmap.height / 2, true
                                    )
                                val out = java.io.ByteArrayOutputStream()
                                scaled.compress(
                                    android.graphics.Bitmap.CompressFormat.JPEG,
                                    80, out
                                )
                                result = out.toByteArray()
                            }
                        }
                        latch.countDown()
                    }

                    override fun onFailure(errorCode: Int) {
                        latch.countDown()
                    }
                }
            )
        }.onFailure { return null }
        latch.await(4, java.util.concurrent.TimeUnit.SECONDS)
        return result
    }

    fun getInspectorHandler(): Handler? {
        val handler = serviceHandler
        if (handler != null && handler.looper.thread.isAlive) return handler
        // Handler thread died (or never started) while still connected:
        // restart it instead of handing callers a dead looper.
        if (instance === this) {
            startHandlerThread()
            return serviceHandler
        }
        return null
    }

    @Synchronized
    private fun startHandlerThread() {
        handlerThread?.quitSafely()
        val thread = HandlerThread("JarvisAccessibilityThread").apply { start() }
        handlerThread = thread
        serviceHandler = Handler(thread.looper)
    }

    @Synchronized
    private fun cleanup() {
        if (instance === this) {
            instance = null
        }
        handlerThread?.quitSafely()
        handlerThread = null
        serviceHandler = null
    }

    private fun isTransientWindowPackage(pkg: String): Boolean {
        if (pkg in TRANSIENT_PACKAGES) return true
        if (pkg.contains("inputmethod", ignoreCase = true) ||
            pkg.contains("keyboard", ignoreCase = true) ||
            pkg.endsWith(".ime", ignoreCase = true)
        ) return true
        // The user's currently selected keyboard, whatever it is called.
        val ime = runCatching {
            Settings.Secure.getString(
                contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD
            )
        }.getOrNull()
        val imePackage = ime?.let { ComponentName.unflattenFromString(it)?.packageName }
        return pkg == imePackage
    }

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        /** Last real foreground app (dialogs/keyboards/system UI ignored). */
        @Volatile var lastForegroundPackage: String? = null

        /** elapsedRealtime of the last foreground-package update. */
        @Volatile var lastForegroundAtMs: Long = 0L
            private set

        private val TRANSIENT_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.miui.securitycenter", // MIUI permission dialogs
            "com.samsung.android.permissioncontroller"
        )

        /**
         * Accurate enabled check: the Settings list is the truth (a stale
         * in-process instance after the user switches the service off must
         * not read as enabled). Component names are compared normalised, so
         * both "pkg/.Class" and "pkg/pkg.Class" forms match. Falls back to
         * the live instance only when Settings cannot be read at all.
         */
        fun isEnabled(context: Context): Boolean {
            val enabledServices = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
            }.getOrNull()
            if (enabledServices == null) return instance != null
            val expected = ComponentName(context, JarvisAccessibilityService::class.java)
            val listed = enabledServices.split(':').any { entry ->
                val trimmed = entry.trim()
                if (trimmed.isEmpty()) return@any false
                val parsed = ComponentName.unflattenFromString(trimmed)
                if (parsed != null) {
                    parsed.packageName == expected.packageName &&
                        parsed.className == expected.className
                } else {
                    trimmed.equals(expected.flattenToString(), ignoreCase = true) ||
                        trimmed.equals(expected.flattenToShortString(), ignoreCase = true)
                }
            }
            if (!listed) return false
            // Listed but the master accessibility switch is off: not usable.
            val masterOn = runCatching {
                Settings.Secure.getInt(
                    context.contentResolver,
                    Settings.Secure.ACCESSIBILITY_ENABLED, 1
                )
            }.getOrDefault(1)
            return masterOn == 1
        }
    }
}
