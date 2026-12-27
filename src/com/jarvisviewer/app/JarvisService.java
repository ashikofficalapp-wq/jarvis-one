package com.jarvisviewer.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

// Foreground service that keeps a live Jarvis voice session running while
// the user is in other apps or the screen is off. It owns no audio itself —
// the WebView session in MainActivity keeps running in the same process;
// this service keeps the process important, holds a partial wake lock, and
// shows the persistent notification with a "Band karo" stop action.
public class JarvisService extends Service {

    public static final String ACTION_STOP = "com.jarvisviewer.app.ACTION_STOP_SESSION";
    private static final String CHANNEL_ID = "jarvis_session";
    private static final int NOTIF_ID = 41;
    private static final long WAKELOCK_TIMEOUT_MS = 6L * 60L * 60L * 1000L; // 6 hours

    // MainActivity registers here so the notification's stop action can ask
    // the page to disconnect cleanly (which also tears down the mic + socket).
    public interface StopListener {
        void onStopRequested();
    }

    private static StopListener stopListener;

    // The live instance, so stop() can hard-stop the service itself
    // (notification removed + stopSelf) instead of only dropping a
    // stopService intent and hoping it lands.
    private static JarvisService instance;

    public static void setStopListener(StopListener listener) {
        stopListener = listener;
    }

    public static void start(Context context) {
        ContextCompat.startForegroundService(
                context, new Intent(context, JarvisService.class));
    }

    public static void stop(Context context) {
        JarvisService svc = instance;
        if (svc != null) {
            svc.hardStop();
        }
        context.stopService(new Intent(context, JarvisService.class));
    }

    // v2.1 full stop: the foreground notification comes down NOW and
    // the service ends itself. START_NOT_STICKY (see onStartCommand)
    // means the system never resurrects it afterwards.
    private void hardStop() {
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private PowerManager.WakeLock wakeLock;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            StopListener listener = stopListener;
            if (listener != null) {
                listener.onStopRequested();
            }
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        Notification notification = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                int types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                        | ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
                startForeground(NOTIF_ID, notification, types);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                int types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
                startForeground(NOTIF_ID, notification, types);
            } else {
                startForeground(NOTIF_ID, notification);
            }
        } catch (Exception e) {
            // Some builds reject the typed call (e.g. background-start rules);
            // fall back to the plain call, and give up cleanly if even that fails.
            try {
                startForeground(NOTIF_ID, notification);
            } catch (Exception e2) {
                stopSelf();
                return START_NOT_STICKY;
            }
        }
        acquireWakeLock();
        // Round 6: NOT_STICKY — after the service is stopped (including via
        // onTaskRemoved below) the system must not resurrect it on its own.
        return START_NOT_STICKY;
    }

    // Round 6 fix: when the user removes Jarvis from recents (the "completely
    // close" gesture), the session must stop too — previously the sticky
    // foreground service kept Jarvis running even after the app was swiped
    // away. Switching apps or pressing Home does NOT fire this callback, so
    // normal background running is unaffected.
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        StopListener listener = stopListener;
        if (listener != null) {
            listener.onStopRequested();
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Jarvis Session", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Jarvis voice session is running");
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, JarvisService.class).setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(this, 1, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        int icon = getApplicationInfo().icon;
        if (icon == 0) icon = android.R.drawable.ic_btn_speak_now;

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(icon)
                .setContentTitle("Jarvis is running")
                .setContentText("Jarvis is listening - tap Stop to end the session")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setContentIntent(contentIntent)
                .addAction(0, "Stop", stopPending)
                .build();
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) return;
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null) return;
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:session");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(WAKELOCK_TIMEOUT_MS);
        } catch (Exception ignored) { }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) { }
        wakeLock = null;
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        releaseWakeLock();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
