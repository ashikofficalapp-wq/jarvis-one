package com.jarvis.assistant.service

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.MainActivity
import com.jarvis.assistant.R
import com.jarvis.assistant.data.JarvisPreferences

/**
 * Microphone foreground service for screen-off wake-word detection.
 *
 * Audit fixes:
 * - Wake lock is BOUNDED (10 min) and renewed while listening, never held
 *   forever if the service is orphaned.
 * - startForeground() runs on EVERY start path (normal, update, stop-task,
 *   stop-all) before anything else, so a startForegroundService() caller can
 *   never crash the app with "did not startForeground in time", and a mic-FGS
 *   refusal (Android 14 boot/background rules, revoked mic permission) is
 *   caught instead of crashing: bounded alarm retry, then a tap-to-resume
 *   notification. Opening the app also re-syncs listening.
 * - Stop actually stops: the notification Stop (when no phone task runs)
 *   persists user-stopped + wake-off, cancels any restart alarm, and every
 *   restart path (sticky, swipe-away alarm, boot, watchdog) checks it.
 * - Swipe-away restart only when the user enabled always-listen and has not
 *   pressed Stop.
 */
class JarvisForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var taskRunning: Boolean = false
    private val handler = Handler(Looper.getMainLooper())

    private val wakeLockRenew = object : Runnable {
        override fun run() {
            if (!shouldListen()) {
                releaseWakeLock()
                stopSelf()
                return
            }
            acquireWakeLockBounded()
            handler.postDelayed(this, WAKE_LOCK_RENEW_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        // Back-tap + face-down sensors must live with the service,
        // not only after the activity opens (background wake).
        runCatching { JarvisController.getInstance(this).ensureSensorGuard() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val action = intent?.action

        if (action == ACTION_STOP_ALL) {
            // Even a stop intent may arrive via startForegroundService():
            // satisfy the startForeground contract first, then really stop.
            startForegroundSafely(taskRunning = false)
            doUserStop()
            stopSelf()
            return START_NOT_STICKY
        }

        when (action) {
            ACTION_STOP_TASK -> taskRunning = false
            ACTION_UPDATE_TASK ->
                taskRunning = intent.getBooleanExtra(EXTRA_TASK_RUNNING, false)
        }

        val foregroundOk = startForegroundSafely(taskRunning)

        if (action == ACTION_STOP_TASK) {
            // Stop-task FIRST, before every early return below: the task
            // is cancelled even if the mic FGS start was refused or
            // listening is off. Previously cancelActiveTask() sat at the
            // bottom, so those paths returned without ever stopping the
            // task the user tapped Stop on.
            runCatching { JarvisController.getInstance(this).cancelActiveTask() }
            taskRunning = false
            if (foregroundOk && shouldListen()) {
                // Refresh the notification to the stopped-task state.
                startForegroundSafely(taskRunning = false)
                acquireWakeLockBounded()
                handler.removeCallbacks(wakeLockRenew)
                handler.postDelayed(wakeLockRenew, WAKE_LOCK_RENEW_MS)
                return START_STICKY
            }
            if (!shouldListen()) {
                cancelRestartAlarm(this)
                releaseWakeLock()
                stopSelf()
                return START_NOT_STICKY
            }
            // FGS refused but user still wants listening: fall through to
            // the bounded-retry handling below (task already cancelled).
        }

        if (!foregroundOk) {
            // Mic FGS refused (boot/background restriction or mic permission
            // gone). Never crash: retry a bounded number of times via alarm
            // if the user still wants listening, else leave a tap-to-resume
            // notification and stop cleanly.
            val attempt = intent?.getIntExtra(EXTRA_START_ATTEMPT, 0) ?: 0
            val fromBoot = intent?.getBooleanExtra(EXTRA_FROM_BOOT, false) == true
            if (shouldListen()) {
                if (attempt < MAX_START_RETRIES) {
                    scheduleRestartAlarm(
                        this,
                        delayMs = RETRY_DELAYS_MS[attempt.coerceIn(0, RETRY_DELAYS_MS.lastIndex)],
                        attempt = attempt + 1,
                        fromBoot = fromBoot
                    )
                }
                if (fromBoot || attempt >= MAX_START_RETRIES) {
                    postResumeNotification(this)
                }
            }
            releaseWakeLock()
            stopSelf()
            return START_NOT_STICKY
        }
        // Listening is up: any earlier tap-to-resume note is stale.
        runCatching {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .cancel(RESUME_NOTIFICATION_ID)
        }

        if (!shouldListen()) {
            // Resurrected by sticky restart / old alarm after the user turned
            // listening off or pressed Stop: do not resurrect. Stop for real.
            cancelRestartAlarm(this)
            releaseWakeLock()
            stopSelf()
            return START_NOT_STICKY
        }

        acquireWakeLockBounded()
        handler.removeCallbacks(wakeLockRenew)
        handler.postDelayed(wakeLockRenew, WAKE_LOCK_RENEW_MS)

        when (action) {
            // ACTION_STOP_TASK is handled (and returns) above, before any
            // early return can skip the cancellation.
            ACTION_UPDATE_TASK -> Unit // notification already refreshed above
            else -> JarvisController.getInstance(this).ensureWakeListeningIfStandby()
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiped away from recents: restart ONLY if the user enabled
        // always-listen and has not pressed Stop. (Manifest stopWithTask is
        // false, so normally this service simply keeps running; the alarm is
        // a fallback for OEMs that kill it anyway.)
        super.onTaskRemoved(rootIntent)
        if (shouldListen()) {
            scheduleRestartAlarm(this, delayMs = 1_000L, attempt = 0, fromBoot = false)
        } else {
            cancelRestartAlarm(this)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(wakeLockRenew)
        releaseWakeLock()
        super.onDestroy()
        // Deliberately no restart scheduling here: onDestroy also fires for a
        // user stop, and START_STICKY already covers system kills.
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun doUserStop() {
        val prefs = JarvisPreferences(this)
        // setWakeWordEnabled(false) also persists user-stopped=true.
        prefs.setWakeWordEnabled(false)
        cancelRestartAlarm(this)
        releaseWakeLock()
        runCatching { JarvisController.getInstance(this).stopAll() }
    }

    private fun shouldListen(): Boolean =
        JarvisPreferences(this).shouldAlwaysListen() && hasMicPermission(this)

    /** Returns false instead of crashing when the mic FGS start is refused. */
    private fun startForegroundSafely(taskRunning: Boolean): Boolean {
        val notification = buildNotification(taskRunning)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val typed = runCatching {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            }
            if (typed.isSuccess) return true
        }
        return runCatching { startForeground(NOTIFICATION_ID, notification) }.isSuccess
    }

    private fun acquireWakeLockBounded() {
        runCatching {
            val lock = wakeLock ?: run {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Jarvis::WakeWordLock")
                    .apply { setReferenceCounted(false) }
                    .also { wakeLock = it }
            }
            // Bounded acquire: even if renewals stop, the lock times out.
            // Release-then-acquire resets the timeout (a second acquire()
            // would leave the first timeout releaser armed).
            if (lock.isHeld) lock.release()
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
    }

    private fun buildNotification(taskRunning: Boolean): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            1,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val subtitle =
            if (taskRunning) "running phone task" else "listening for hey jarvis"
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(subtitle)
            .setContentIntent(contentPending)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        // Stop is always available. While a phone task runs it stops that
        // task (previous behaviour); otherwise it stops listening entirely
        // and nothing restarts it until the user turns it back on.
        val stopIntent = Intent(this, JarvisForegroundService::class.java).apply {
            action = if (taskRunning) ACTION_STOP_TASK else ACTION_STOP_ALL
        }
        // getForegroundService so the stop is delivered even from background;
        // onStartCommand satisfies startForeground first on the stop path too.
        val stopPending = PendingIntent.getForegroundService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.addAction(0, "Stop", stopPending)

        return builder.build()
    }

    private fun ensureChannel() = ensureChannel(this)

    companion object {
        private const val CHANNEL_ID = "jarvis_wake_channel"
        private const val NOTIFICATION_ID = 1001
        private const val RESUME_NOTIFICATION_ID = 1002
        private const val ACTION_STOP_TASK = "com.jarvis.assistant.ACTION_STOP_TASK"
        private const val ACTION_STOP_ALL = "com.jarvis.assistant.ACTION_STOP_ALL"
        private const val ACTION_UPDATE_TASK = "com.jarvis.assistant.ACTION_UPDATE_TASK"
        private const val EXTRA_TASK_RUNNING = "task_running"
        private const val EXTRA_START_ATTEMPT = "start_attempt"
        private const val EXTRA_FROM_BOOT = "from_boot"
        private const val RESTART_REQUEST_CODE = 3
        private const val MAX_START_RETRIES = 2
        private val RETRY_DELAYS_MS = longArrayOf(30_000L, 120_000L)
        private const val WAKE_LOCK_TIMEOUT_MS = 10 * 60_000L
        private const val WAKE_LOCK_RENEW_MS = 5 * 60_000L

        fun hasMicPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

        /**
         * Refresh the FGS notification. Never resurrects listening after a
         * user stop, and always goes through startForegroundService so the
         * service's startForeground-first contract holds.
         */
        fun updateNotificationState(context: Context, taskRunning: Boolean) {
            if (!JarvisPreferences(context).shouldAlwaysListen()) return
            val intent = Intent(context, JarvisForegroundService::class.java).apply {
                action = ACTION_UPDATE_TASK
                putExtra(EXTRA_TASK_RUNNING, taskRunning)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        /** Bounded restart alarm (swipe-away fallback / boot FGS retry). */
        fun scheduleRestartAlarm(
            context: Context,
            delayMs: Long,
            attempt: Int,
            fromBoot: Boolean
        ) {
            runCatching {
                val restart = Intent(context, JarvisForegroundService::class.java).apply {
                    putExtra(EXTRA_START_ATTEMPT, attempt)
                    putExtra(EXTRA_FROM_BOOT, fromBoot)
                }
                // getForegroundService (not getService): a plain background
                // service start from an alarm is illegal on Android 8+.
                val pending = PendingIntent.getForegroundService(
                    context, RESTART_REQUEST_CODE, restart,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                alarm.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + delayMs,
                    pending
                )
            }
        }

        fun cancelRestartAlarm(context: Context) {
            runCatching {
                val restart = Intent(context, JarvisForegroundService::class.java)
                val pending = PendingIntent.getForegroundService(
                    context, RESTART_REQUEST_CODE, restart,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                ) ?: return
                val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                alarm.cancel(pending)
                pending.cancel()
            }
        }

        /** Tap-to-resume note when boot/background rules refuse the mic FGS. */
        fun postResumeNotification(context: Context) {
            runCatching {
                ensureChannel(context)
                val openApp = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val pending = PendingIntent.getActivity(
                    context, 4, openApp,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_launcher_foreground)
                    .setContentTitle(context.getString(R.string.app_name))
                    .setContentText("listening paused - tap to resume jarvis")
                    .setContentIntent(pending)
                    .setAutoCancel(true)
                    .setSilent(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .build()
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE)
                    as NotificationManager
                nm.notify(RESUME_NOTIFICATION_ID, notification)
            }
        }

        private fun ensureChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE)
                as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.app_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    setShowBadge(false)
                    setSound(null, null)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }
}
