package com.jarvisviewer.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

// Floating Orb - the Android equivalent of the Nus Desktop companion:
// a small reactor-style bubble that floats over other apps. It does NOT
// listen or process voice itself (honest limit): a tap brings Jarvis to
// the front and auto-connects the Live session, and the conversation
// happens in the app. Draggable anywhere (position persists);
// long-press hides it and switches it OFF for real.
public class JarvisOrbService extends Service {

    public static volatile boolean running = false;
    private static final String CHANNEL_ID = "jarvis_orb";
    private static final int NOTIF_ID = 42;
    public static final String ACTION_COLOR = "com.jarvisviewer.app.ORB_COLOR";
    // v2.8: the page reports Jarvis's speaking state (ACTION_SPEAKING
    // intent); while it is true the orb pulses fast and bright with
    // his voice, like the GitHub Jarvis's orb rippling as it speaks.
    public static final String ACTION_SPEAKING = "com.jarvisviewer.app.ORB_SPEAKING";
    public static volatile boolean speaking = false;

    private WindowManager wm;
    private OrbView orbView;
    private WindowManager.LayoutParams params;
    private Handler handler;

    // v1.2: the orb animation pauses while the screen is off (battery).
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (orbView == null || intent == null) return;
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                orbView.pauseAnim();
            } else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                orbView.resumeAnim();
            }
        }
    };
    private boolean screenReceiverRegistered = false;

    public static void start(Context context) {
        ContextCompat.startForegroundService(
                context, new Intent(context, JarvisOrbService.class));
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, JarvisOrbService.class));
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("jarvis_prefs", MODE_PRIVATE);
    }

    private int orbColor() {
        try {
            return Color.parseColor(prefs().getString("orb_color", "#3de0f5"));
        } catch (Exception e) {
            return Color.rgb(61, 224, 245);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        Notification notification = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, notification);
            }
        } catch (Exception e) {
            try { startForeground(NOTIF_ID, notification); }
            catch (Exception e2) { stopSelf(); return; }
        }
        if (!Settings.canDrawOverlays(this)) {
            // No overlay permission - stop honestly instead of pretending.
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        handler = new Handler(Looper.getMainLooper());
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        int sizePx = Math.round(56 * getResources().getDisplayMetrics().density);
        orbView = new OrbView(this);
        params = new WindowManager.LayoutParams(
                sizePx, sizePx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        SharedPreferences p = prefs();
        params.x = p.getInt("orb_x", 24);
        params.y = p.getInt("orb_y", 320);
        orbView.setOnTouchListener(new OrbTouch());
        try {
            wm.addView(orbView, params);
            running = true;
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            registerReceiver(screenReceiver, filter);
            screenReceiverRegistered = true;
            orbView.startAnim();
        } catch (Exception e) {
            stopSelf();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_COLOR.equals(intent.getAction()) && orbView != null) {
            orbView.color = orbColor();
            orbView.invalidate();
        }
        if (intent != null && ACTION_SPEAKING.equals(intent.getAction())) {
            speaking = intent.getBooleanExtra("on", false);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        speaking = false;
        if (screenReceiverRegistered) {
            try { unregisterReceiver(screenReceiver); } catch (Exception ignored) { }
            screenReceiverRegistered = false;
        }
        if (orbView != null) {
            orbView.stopAnim();
            try { wm.removeView(orbView); } catch (Exception ignored) { }
            orbView = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Jarvis Orb", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("The floating Jarvis orb is on screen");
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        int icon = getApplicationInfo().icon;
        if (icon == 0) icon = android.R.drawable.ic_btn_speak_now;
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(icon)
                .setContentTitle("Jarvis orb is floating")
                .setContentText("Tap the orb to open Jarvis. Long-press the orb to switch it off.")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setContentIntent(contentIntent)
                .build();
    }

    private void onOrbTap() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra("orb_connect", true);
        startActivity(i);
    }

    private void onOrbLongPress() {
        // Real OFF: the Settings switch reads this same preference.
        prefs().edit().putBoolean("orb_on", false).apply();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private class OrbTouch implements View.OnTouchListener {
        private int startX, startY;
        private float touchX, touchY;
        private long downAt;
        private boolean dragged, longFired;
        private final Runnable longRunnable = () -> {
            if (!dragged) {
                longFired = true;
                onOrbLongPress();
            }
        };

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startX = params.x; startY = params.y;
                    touchX = e.getRawX(); touchY = e.getRawY();
                    downAt = System.currentTimeMillis();
                    dragged = false; longFired = false;
                    handler.postDelayed(longRunnable, 600);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int dx = Math.round(e.getRawX() - touchX);
                    int dy = Math.round(e.getRawY() - touchY);
                    if (Math.abs(dx) + Math.abs(dy) > 14) {
                        dragged = true;
                        handler.removeCallbacks(longRunnable);
                    }
                    params.x = startX + dx;
                    params.y = startY + dy;
                    try { wm.updateViewLayout(orbView, params); } catch (Exception ignored) { }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(longRunnable);
                    if (!longFired) {
                        if (dragged) {
                            prefs().edit()
                                    .putInt("orb_x", params.x)
                                    .putInt("orb_y", params.y)
                                    .apply();
                        } else if (System.currentTimeMillis() - downAt < 600) {
                            onOrbTap();
                        }
                    }
                    return true;
                default:
                    return false;
            }
        }
    }

    // Reactor-style orb (v1.2 - visibly ALIVE): two sets of arc segments
    // rotating in opposite directions at different speeds, plus a soft
    // breathing pulse on the halo and the glowing centre, all in the
    // palette colour. Driven by a Handler loop at ~30 fps with
    // time-based angles (smooth regardless of frame rate); the loop
    // stops while the screen is off (see screenReceiver) and as a
    // belt-and-braces check it also skips frames while the device is
    // not interactive.
    private class OrbView extends View {
        int color;
        private boolean animating = false;
        private boolean paused = false;
        private long startMs = 0L;
        private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arcPaint2 = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        // v2.9 reactor polish: a thin concentric ring, a slowly
        // turning segmented tick ring, and ripple rings that emanate
        // while Jarvis speaks.
        private final Paint thinPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF arcRect = new RectF();
        private final PowerManager pm;
        private final Runnable frame = new Runnable() {
            @Override public void run() {
                if (!animating || paused) return; // resumeAnim() reposts
                if (pm != null && !pm.isInteractive()) {
                    // Screen is off - do not draw, just check back later.
                    handler.postDelayed(this, 400);
                    return;
                }
                invalidate();
                handler.postDelayed(this, 33); // ~30 fps cap
            }
        };

        OrbView(Context context) {
            super(context);
            color = orbColor();
            pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            arcPaint.setStyle(Paint.Style.STROKE);
            arcPaint.setStrokeCap(Paint.Cap.ROUND);
            arcPaint2.setStyle(Paint.Style.STROKE);
            arcPaint2.setStrokeCap(Paint.Cap.ROUND);
            ringPaint.setStyle(Paint.Style.STROKE);
            corePaint.setStyle(Paint.Style.FILL);
            glowPaint.setStyle(Paint.Style.FILL);
            thinPaint.setStyle(Paint.Style.STROKE);
            tickPaint.setStyle(Paint.Style.STROKE);
            ripplePaint.setStyle(Paint.Style.STROKE);
        }

        void startAnim() {
            if (animating) return;
            animating = true;
            paused = false;
            startMs = SystemClock.uptimeMillis();
            handler.removeCallbacks(frame);
            handler.post(frame);
        }

        void stopAnim() {
            animating = false;
            if (handler != null) handler.removeCallbacks(frame);
        }

        void pauseAnim() {
            paused = true;
        }

        void resumeAnim() {
            if (!paused) return;
            paused = false;
            if (animating && handler != null) {
                handler.removeCallbacks(frame);
                handler.post(frame);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f;
            float rOut = Math.min(w, h) / 2f - 3f;
            long t = SystemClock.uptimeMillis() - startMs;
            // Breathing pulse: one full breath every ~2.8 s, 0..1.
            // v2.8: while Jarvis is SPEAKING the pulse turns into a
            // fast, strong ripple (~0.65 s) - the orb visibly talks.
            boolean sp = JarvisOrbService.speaking;
            double period = sp ? 650.0 : 2800.0;
            float pulse = (float) (0.5 + 0.5 * Math.sin(t * (2.0 * Math.PI / period) - Math.PI / 2.0));
            // Outer segments turn clockwise ~24 deg/s, inner arcs
            // counter-clockwise ~14 deg/s.
            float angleA = (t * 0.024f) % 360f;
            float angleB = -((t * 0.014f) % 360f);

            // soft halo, breathing (stronger + wider while speaking)
            glowPaint.setColor(color);
            glowPaint.setAlpha(sp ? 46 + Math.round(74f * pulse) : 26 + Math.round(26f * pulse));
            canvas.drawCircle(cx, cy, rOut * (sp ? 0.94f + 0.10f * pulse : 0.96f + 0.05f * pulse), glowPaint);

            // v2.9: while speaking, ripple rings emanate from the
            // core and fade as they swell past the rim - three rings
            // staggered over a ~1.95 s cycle, drawn before the core
            // so they appear to pour out of the reactor.
            if (sp) {
                ripplePaint.setColor(color);
                ripplePaint.setStrokeWidth(2.2f);
                float coreEdge = rOut - 12.5f;
                for (int i = 0; i < 3; i++) {
                    double ph = ((t % 1950L) / 1950.0 + i / 3.0) % 1.0;
                    float rr = (float) (coreEdge + ph * (rOut * 1.07f - coreEdge));
                    ripplePaint.setAlpha(Math.round(150f * (1f - (float) ph)));
                    canvas.drawCircle(cx, cy, rr, ripplePaint);
                }
            }

            // v2.9: at idle the whole reactor breathes - the outer
            // rings gently swell and settle with the pulse (while
            // speaking they hold steady and the ripples do the work).
            float breathe = sp ? 1f : 0.985f + 0.03f * pulse;

            // v2.9: a thin concentric reactor ring just inside the rim
            thinPaint.setColor(color);
            thinPaint.setStrokeWidth(1.1f);
            thinPaint.setAlpha(80);
            canvas.drawCircle(cx, cy, (rOut - 0.8f) * breathe, thinPaint);

            // outer rotating arc segments (3 segments with gaps)
            arcPaint.setColor(color);
            arcPaint.setStrokeWidth(4.4f);
            arcPaint.setAlpha(235);
            float rArc = (rOut - 2.5f) * breathe;
            arcRect.set(cx - rArc, cy - rArc, cx + rArc, cy + rArc);
            for (int i = 0; i < 3; i++) {
                canvas.drawArc(arcRect, angleA + i * 120f, 64f, false, arcPaint);
            }

            // v2.9: a segmented tick ring (24 ticks) turning very
            // slowly (~6 deg/s) between the two arc sets - the
            // arc-reactor's segmented ring.
            float angleC = (t * 0.006f) % 360f;
            tickPaint.setColor(color);
            tickPaint.setStrokeWidth(2f);
            tickPaint.setAlpha(150);
            double a0 = Math.toRadians(angleC);
            for (int i = 0; i < 24; i++) {
                double a = a0 + i * (Math.PI * 2.0 / 24.0);
                float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
                canvas.drawLine(cx + ca * (rOut - 7.6f), cy + sa * (rOut - 7.6f),
                        cx + ca * (rOut - 5.4f), cy + sa * (rOut - 5.4f), tickPaint);
            }

            // inner counter-rotating arcs (2 longer, dimmer)
            arcPaint2.setColor(color);
            arcPaint2.setStrokeWidth(2.4f);
            arcPaint2.setAlpha(165);
            arcRect.set(cx - (rOut - 9f), cy - (rOut - 9f),
                    cx + (rOut - 9f), cy + (rOut - 9f));
            for (int i = 0; i < 2; i++) {
                canvas.drawArc(arcRect, angleB + i * 180f, 104f, false, arcPaint2);
            }

            // dark core
            corePaint.setColor(Color.rgb(2, 10, 14));
            canvas.drawCircle(cx, cy, rOut - 12.5f, corePaint);
            // thin solid ring on the core edge
            ringPaint.setColor(color);
            ringPaint.setStrokeWidth(1.6f);
            ringPaint.setAlpha(200);
            canvas.drawCircle(cx, cy, rOut - 12.5f, ringPaint);
            // glowing centre, breathing with the halo (while
            // speaking it swells much further with each ripple)
            float coreR = rOut - 12.5f;
            glowPaint.setColor(color);
            glowPaint.setAlpha(200 + Math.round(55f * pulse));
            canvas.drawCircle(cx, cy, coreR * (sp ? 0.30f + 0.24f * pulse : 0.34f + 0.10f * pulse), glowPaint);
            glowPaint.setColor(Color.WHITE);
            glowPaint.setAlpha(200);
            canvas.drawCircle(cx, cy, coreR * 0.16f, glowPaint);
        }
    }
}
