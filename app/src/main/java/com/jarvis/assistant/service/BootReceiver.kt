package com.jarvis.assistant.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.jarvis.assistant.data.JarvisPreferences

/**
 * Restarts wake listening after reboot / app update, only if the user left
 * always-listen enabled and has not pressed Stop.
 *
 * Android 14+ refuses microphone foreground services started from
 * BOOT_COMPLETED (and mic permission may have been revoked), so the start
 * is fully guarded: on refusal, schedule the service's bounded alarm retry
 * and leave a tap-to-resume notification instead of crashing or silently
 * staying deaf. Opening the app re-syncs listening either way.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action !in
            listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
        ) return
        runCatching {
            val prefs = JarvisPreferences(context)
            if (!prefs.shouldAlwaysListen()) return
            if (!JarvisForegroundService.hasMicPermission(context)) {
                // No mic permission: listening cannot start. Tell the user
                // how to resume instead of failing silently.
                JarvisForegroundService.postResumeNotification(context)
                return
            }
            val start = Intent(context, JarvisForegroundService::class.java).apply {
                putExtra(EXTRA_FROM_BOOT, true)
                putExtra(EXTRA_START_ATTEMPT, 0)
            }
            val started = runCatching {
                ContextCompat.startForegroundService(context, start)
            }
            if (started.isFailure) {
                JarvisForegroundService.scheduleRestartAlarm(
                    context, delayMs = 30_000L, attempt = 1, fromBoot = true
                )
                JarvisForegroundService.postResumeNotification(context)
            }
        }
    }

    private companion object {
        // Must match JarvisForegroundService's extra keys.
        const val EXTRA_FROM_BOOT = "from_boot"
        const val EXTRA_START_ATTEMPT = "start_attempt"
    }
}
