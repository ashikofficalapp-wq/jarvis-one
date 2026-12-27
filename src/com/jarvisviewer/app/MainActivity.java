package com.jarvisviewer.app;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.os.StatFs;
import android.provider.AlarmClock;
import android.provider.MediaStore;
// AGENT-WRITTEN v3.5: call announce imports
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.telephony.PhoneStateListener;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyManager;
import java.util.concurrent.Executors;
import android.provider.Settings;
// AGENT-WRITTEN v3.15: native song-command recognizer
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.webkit.WebViewAssetLoader;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// Jarvis Phone v1.0 — native shell for the user own HOME OS page.
// Lean by design: WebView + Gemini Live audio (native mic fallback),
// the Full Power accessibility control service, and the small bridges
// the page's tools need. Forked from the proven NOVA Android base.
public class MainActivity extends Activity {

    private static final int REQ_RECORD_AUDIO = 1001;
    private static final String ENTRY_URL =
            "https://appassets.androidplatform.net/assets/www/index.html";

    private WebView webView;
    private JarvisMicBridge micBridge;
    private boolean sessionLive = false;
    private boolean pendingOrbConnect = false;

    // ---- Voice-session audio state ----
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private boolean sessionAudioActive = false;
    private final AudioManager.OnAudioFocusChangeListener focusListener = focusChange -> { };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                    this, new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
        }

        webView = new WebView(this);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);

        // v2.4: the native live-chat watcher pushes its events here;
        // each JSON event is Base64-wrapped (no escaping traps) and
        // handed to the page's window.__jarvisLiveEvent. The watcher
        // itself runs on its own native thread - this sink is only
        // the delivery door, never the clock.
        JarvisLiveWatcher.setSink(json -> {
            try {
                final String b64 = Base64.encodeToString(
                        json.getBytes("UTF-8"), Base64.NO_WRAP);
                runOnUiThread(() -> {
                    if (webView != null) {
                        webView.evaluateJavascript(
                                "window.__jarvisLiveEvent && window.__jarvisLiveEvent('"
                                        + b64 + "')", null);
                    }
                });
            } catch (Exception ignored) { }
        });

        micBridge = new JarvisMicBridge();
        webView.addJavascriptInterface(micBridge, "JarvisMic");
        webView.addJavascriptInterface(new JarvisAppsBridge(), "JarvisApps");
        webView.addJavascriptInterface(new JarvisSessionBridge(), "JarvisSession");
        webView.addJavascriptInterface(new JarvisSettingsBridge(), "JarvisSettings");
        webView.addJavascriptInterface(new JarvisNetBridge(), "JarvisNet");
        webView.addJavascriptInterface(new JarvisDeviceBridge(), "JarvisDevice");
        webView.addJavascriptInterface(new JarvisControlBridge(), "JarvisControl");
        webView.addJavascriptInterface(new JarvisOrbBridge(), "JarvisOrb");
        // AGENT-WRITTEN v3.5: call announce bridge + watcher
        webView.addJavascriptInterface(new JarvisCallBridge(), "JarvisCall");
        // AGENT-WRITTEN v3.15: song commands bina CONNECT ke bhi
        webView.addJavascriptInterface(new JarvisSongCmdBridge(), "JarvisSongCmd");
        startCallWatcher();

        // The foreground service's Stop action lands here: ask the page
        // to run its normal disconnect flow - and tear the session down
        // natively as well, so the session dies even if the page is
        // already gone or hung (v2.1: "band karne par bhi background me
        // chal raha hai" must be impossible).
        JarvisService.setStopListener(() -> runOnUiThread(() -> {
            if (webView != null) {
                webView.evaluateJavascript(
                        "window.__jarvisStop && window.__jarvisStop()", null);
            }
            nativeSessionTeardown();
        }));

        final WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
                .setDomain("appassets.androidplatform.net")
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return assetLoader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (pendingOrbConnect) {
                    pendingOrbConnect = false;
                    fireOrbConnect();
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> {
                    boolean micGranted = ContextCompat.checkSelfPermission(
                            MainActivity.this, Manifest.permission.RECORD_AUDIO)
                            == PackageManager.PERMISSION_GRANTED;
                    List<String> granted = new ArrayList<>();
                    for (String resource : request.getResources()) {
                        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource) && micGranted) {
                            granted.add(resource);
                        }
                    }
                    if (granted.isEmpty()) {
                        request.deny();
                    } else {
                        request.grant(granted.toArray(new String[0]));
                    }
                });
            }
        });

        webView.loadUrl(ENTRY_URL);
        handleOrbExtra(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOrbExtra(intent);
    }

    // Floating-orb tap: bring Jarvis forward and auto-connect, exactly
    // like tapping the reactor core. If the page is still loading, the
    // connect fires from onPageFinished instead.
    private void handleOrbExtra(Intent intent) {
        if (intent != null && intent.getBooleanExtra("orb_connect", false)) {
            intent.removeExtra("orb_connect");
            pendingOrbConnect = true;
            // If the page is already loaded this connects right away
            // (connect() itself ignores repeats); if not, the flag
            // makes onPageFinished fire it after the load.
            fireOrbConnect();
        }
    }

    private void fireOrbConnect() {
        if (webView != null) {
            webView.evaluateJavascript(
                    "window.__jarvisOrbConnect && window.__jarvisOrbConnect()", null);
        }
    }

    // ---------- Native audio session ----------
    // Some OEM audio HALs refuse to start recording for an app that holds
    // no audio focus or is not in communication mode. While a voice
    // session's mic runs we switch to MODE_IN_COMMUNICATION and hold
    // transient speech focus; both are restored when the session stops.
    private void beginVoiceSessionAudio() {
        if (sessionAudioActive) return;
        try {
            if (audioManager == null) {
                audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
            }
            if (audioManager == null) return;
            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build();
                focusRequest = new AudioFocusRequest.Builder(
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(attrs)
                        .setOnAudioFocusChangeListener(focusListener)
                        .build();
                audioManager.requestAudioFocus(focusRequest);
            } else {
                audioManager.requestAudioFocus(focusListener,
                        AudioManager.STREAM_VOICE_CALL,
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
            }
            sessionAudioActive = true;
        } catch (Exception ignored) { }
    }

    private void endVoiceSessionAudio() {
        if (!sessionAudioActive) return;
        sessionAudioActive = false;
        try {
            if (audioManager == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
                audioManager.abandonAudioFocusRequest(focusRequest);
                focusRequest = null;
            } else {
                audioManager.abandonAudioFocus(focusListener);
            }
            audioManager.setMode(AudioManager.MODE_NORMAL);
        } catch (Exception ignored) { }
    }

    // ---------- Native microphone bridge ----------
    // WebView getUserMedia cannot start capture on some devices. This
    // bridge captures 16 kHz mono PCM16 with AudioRecord on a background
    // thread and feeds ~100 ms Base64 chunks to the page, which forwards
    // them to the same Gemini Live realtimeInput channel.
    private class JarvisMicBridge {
        private AudioRecord recorder;
        private Thread thread;
        private volatile boolean running;

        @JavascriptInterface
        public boolean isAvailable() {
            return true;
        }

        @JavascriptInterface
        public void start() {
            synchronized (this) {
                if (running) return;
                if (ContextCompat.checkSelfPermission(MainActivity.this,
                        Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
                    notifyMicError("SecurityError");
                    return;
                }
                beginVoiceSessionAudio();
                running = true;
                thread = new Thread(this::captureLoop, "JarvisMicCapture");
                thread.start();
            }
        }

        @JavascriptInterface
        public void stop() {
            Thread t;
            synchronized (this) {
                running = false;
                AudioRecord rec = recorder;
                if (rec != null) {
                    try { rec.stop(); } catch (Exception ignored) { }
                }
                t = thread;
            }
            if (t != null && t != Thread.currentThread()) {
                try { t.join(500); } catch (InterruptedException ignored) { }
            }
            endVoiceSessionAudio();
        }

        private void captureLoop() {
            final int sampleRate = 16000;
            int minBuf = AudioRecord.getMinBufferSize(sampleRate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufSize = Math.max(minBuf > 0 ? minBuf : 0, 3200);
            AudioRecord rec = null;
            String initError = "AudioRecordInitFailed";
            int[] sources = {
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    MediaRecorder.AudioSource.MIC
            };
            for (int source : sources) {
                try {
                    AudioRecord candidate = new AudioRecord(source, sampleRate,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT, bufSize);
                    if (candidate.getState() == AudioRecord.STATE_INITIALIZED) {
                        rec = candidate;
                        break;
                    }
                    initError = "AudioRecordState" + candidate.getState();
                    candidate.release();
                } catch (Exception e) {
                    initError = e.getClass().getSimpleName();
                }
            }
            if (rec == null) {
                running = false;
                notifyMicError(initError);
                endVoiceSessionAudio();
                return;
            }
            synchronized (this) { recorder = rec; }
            android.media.audiofx.AcousticEchoCanceler aecFx = null;
            android.media.audiofx.NoiseSuppressor nsFx = null;
            try {
                if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                    aecFx = android.media.audiofx.AcousticEchoCanceler.create(rec.getAudioSessionId());
                    if (aecFx != null) aecFx.setEnabled(true);
                }
            } catch (Exception ignored) { }
            try {
                if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                    nsFx = android.media.audiofx.NoiseSuppressor.create(rec.getAudioSessionId());
                    if (nsFx != null) nsFx.setEnabled(true);
                }
            } catch (Exception ignored) { }
            try {
                rec.startRecording();
                if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    throw new IllegalStateException("AudioRecordNotRecording");
                }
                byte[] buffer = new byte[3200]; // 100 ms of 16 kHz PCM16 mono
                while (running) {
                    int read = rec.read(buffer, 0, buffer.length);
                    if (read > 0) {
                        byte[] chunk = (read == buffer.length)
                                ? buffer : Arrays.copyOf(buffer, read);
                        deliverChunk(Base64.encodeToString(chunk, Base64.NO_WRAP));
                    } else if (read < 0) {
                        notifyMicError("AudioRecordReadError" + read);
                        break;
                    }
                }
            } catch (Exception e) {
                if (running) {
                    notifyMicError(e.getClass().getSimpleName());
                }
            } finally {
                running = false;
                synchronized (this) {
                    if (recorder == rec) recorder = null;
                    if (thread == Thread.currentThread()) thread = null;
                }
                try { rec.stop(); } catch (Exception ignored) { }
                if (aecFx != null) { try { aecFx.release(); } catch (Exception ignored) { } }
                if (nsFx != null) { try { nsFx.release(); } catch (Exception ignored) { } }
                rec.release();
                endVoiceSessionAudio();
            }
        }

        private void deliverChunk(final String b64) {
            if (webView == null) return;
            runOnUiThread(() -> {
                if (webView != null) {
                    webView.evaluateJavascript(
                            "window.__jarvisMicChunk && window.__jarvisMicChunk('"
                                    + b64 + "')", null);
                }
            });
        }

        private void notifyMicError(final String name) {
            final String safe = (name == null)
                    ? "Error" : name.replaceAll("[^A-Za-z0-9_]", "");
            if (webView == null) return;
            runOnUiThread(() -> {
                if (webView != null) {
                    webView.evaluateJavascript(
                            "window.__jarvisMicError && window.__jarvisMicError('"
                                    + safe + "')", null);
                }
            });
        }
    }

    // ---------- Open apps by voice ----------
    private static class LaunchTarget {
        Intent intent;
        String label;
        String pkg;
    }

    private static final Map<String, String> PACKAGE_ALIASES = new HashMap<>();
    static {
        PACKAGE_ALIASES.put("youtube", "com.google.android.youtube");
        PACKAGE_ALIASES.put("whatsapp", "com.whatsapp");
        PACKAGE_ALIASES.put("instagram", "com.instagram.android");
        PACKAGE_ALIASES.put("chrome", "com.android.chrome");
        PACKAGE_ALIASES.put("gmail", "com.google.android.gm");
        PACKAGE_ALIASES.put("mail", "com.google.android.gm");
        PACKAGE_ALIASES.put("email", "com.google.android.gm");
        PACKAGE_ALIASES.put("maps", "com.google.android.apps.maps");
        PACKAGE_ALIASES.put("google maps", "com.google.android.apps.maps");
        PACKAGE_ALIASES.put("map", "com.google.android.apps.maps");
        PACKAGE_ALIASES.put("play store", "com.android.vending");
        PACKAGE_ALIASES.put("playstore", "com.android.vending");
        PACKAGE_ALIASES.put("google play", "com.android.vending");
        PACKAGE_ALIASES.put("spotify", "com.spotify.music");
        PACKAGE_ALIASES.put("telegram", "org.telegram.messenger");
        PACKAGE_ALIASES.put("facebook", "com.facebook.katana");
        PACKAGE_ALIASES.put("fb", "com.facebook.katana");
        PACKAGE_ALIASES.put("gallery", "com.google.android.apps.photos");
        PACKAGE_ALIASES.put("photos", "com.google.android.apps.photos");
        PACKAGE_ALIASES.put("google photos", "com.google.android.apps.photos");
        PACKAGE_ALIASES.put("alight motion", "com.alightcreative.motion");
        PACKAGE_ALIASES.put("youtube studio", "com.google.android.apps.youtube.creator");
        PACKAGE_ALIASES.put("yt studio", "com.google.android.apps.youtube.creator");
        PACKAGE_ALIASES.put("capcut", "com.lemon.lvoverseas");
        PACKAGE_ALIASES.put("samsung notes", "com.samsung.android.app.notes");
        PACKAGE_ALIASES.put("notes", "com.samsung.android.app.notes");
    }

    private static final Map<String, String[]> MULTI_ALIASES = new HashMap<>();
    static {
        MULTI_ALIASES.put("whatsapp", new String[]{"com.whatsapp", "com.whatsapp.w4b"});
        String[] files = {"com.sec.android.app.myfiles", "com.miui.filemanager",
                "com.coloros.filemanager", "com.google.android.documentsui",
                "com.android.documentsui"};
        MULTI_ALIASES.put("my files", files);
        MULTI_ALIASES.put("files", files);
        MULTI_ALIASES.put("file manager", files);
        MULTI_ALIASES.put("notepad", new String[]{"com.samsung.android.app.notes",
                "com.miui.notes", "com.coloros.note", "com.google.android.keep"});
        MULTI_ALIASES.put("google keep", new String[]{"com.google.android.keep"});
        MULTI_ALIASES.put("keep", new String[]{"com.google.android.keep"});
    }

    private class JarvisAppsBridge {

        @JavascriptInterface
        public void openApp(final String requestId, final String appName) {
            boolean ok = false;
            String message;
            try {
                LaunchTarget target = resolveApp(appName);
                if (target == null) {
                    message = "App not found: " + appName;
                } else {
                    target.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(target.intent);
                    ok = true;
                    message = "Opened " + target.label + ".";
                }
            } catch (Exception e) {
                message = "App not found: " + appName;
            }
            deliverAppResult(requestId, ok, message);
        }

        @JavascriptInterface
        public void openUrl(final String requestId, final String url) {
            boolean ok = false;
            String message;
            try {
                String u = url == null ? "" : url.trim();
                if (!u.startsWith("https://") && !u.startsWith("http://")) {
                    message = "Only web links can be opened.";
                } else {
                    Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(u));
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(intent);
                    ok = true;
                    message = "Opened the link: " + u;
                }
            } catch (Exception e) {
                message = "Could not open the link.";
            }
            deliverAppResult(requestId, ok, message);
        }

        private LaunchTarget resolveApp(String rawName) {
            PackageManager pm = getPackageManager();
            String display = rawName == null ? "" : rawName.trim();
            String name = display.toLowerCase(Locale.ROOT);
            if (name.endsWith(" app")) {
                name = name.substring(0, name.length() - 4).trim();
            }
            if (name.isEmpty()) return null;

            for (Intent candidate : specialCandidates(name)) {
                LaunchTarget t = intentTarget(pm, candidate, display);
                if (t != null) return t;
            }
            String[] multi = MULTI_ALIASES.get(name);
            if (multi != null) {
                for (String mp : multi) {
                    LaunchTarget t = packageTarget(pm, mp);
                    if (t != null) return t;
                }
            }
            String pkg = PACKAGE_ALIASES.get(name);
            if (pkg != null) {
                LaunchTarget t = packageTarget(pm, pkg);
                if (t != null) return t;
                if ("gallery".equals(name) || "photos".equals(name)
                        || "google photos".equals(name)) {
                    LaunchTarget view = intentTarget(pm, new Intent(Intent.ACTION_VIEW,
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI), display);
                    if (view != null) return view;
                }
            }
            return scanByLabel(pm, name);
        }

        private List<Intent> specialCandidates(String name) {
            List<Intent> list = new ArrayList<>();
            switch (name) {
                case "camera":
                    list.add(new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA));
                    break;
                case "settings":
                    list.add(new Intent(Settings.ACTION_SETTINGS));
                    break;
                case "phone":
                case "dialer":
                case "call":
                case "phone call":
                    list.add(new Intent(Intent.ACTION_DIAL));
                    break;
                case "messages":
                case "message":
                case "sms":
                case "text message":
                case "text messages":
                    list.add(new Intent(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_APP_MESSAGING));
                    list.add(new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")));
                    break;
                case "clock":
                case "alarm":
                case "alarm clock":
                    list.add(new Intent(AlarmClock.ACTION_SHOW_ALARMS));
                    break;
                case "calculator":
                    list.add(new Intent(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_APP_CALCULATOR));
                    break;
                default:
                    break;
            }
            return list;
        }

        private LaunchTarget intentTarget(PackageManager pm, Intent intent, String display) {
            ResolveInfo ri = pm.resolveActivity(intent, 0);
            if (ri == null) return null;
            LaunchTarget t = new LaunchTarget();
            t.intent = intent;
            t.pkg = ri.activityInfo != null ? ri.activityInfo.packageName : null;
            CharSequence label = ri.loadLabel(pm);
            t.label = label != null ? label.toString() : display;
            return t;
        }

        private LaunchTarget packageTarget(PackageManager pm, String pkg) {
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch == null) return null;
            LaunchTarget t = new LaunchTarget();
            t.intent = launch;
            t.pkg = pkg;
            try {
                t.label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
            } catch (Exception e) {
                t.label = pkg;
            }
            return t;
        }

        private LaunchTarget scanByLabel(PackageManager pm, String name) {
            Intent main = new Intent(Intent.ACTION_MAIN);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> all = pm.queryIntentActivities(main, 0);
            String squashed = name.replace(" ", "");
            ResolveInfo exact = null, prefix = null, contains = null;
            for (ResolveInfo ri : all) {
                CharSequence label = ri.loadLabel(pm);
                if (label == null) continue;
                String l = label.toString().trim().toLowerCase(Locale.ROOT);
                if (l.equals(name) || l.replace(" ", "").equals(squashed)) { exact = ri; break; }
                if (prefix == null && l.startsWith(name)) prefix = ri;
                if (contains == null && l.contains(name)) contains = ri;
            }
            ResolveInfo pick = exact != null ? exact : (prefix != null ? prefix : contains);
            if (pick == null) return null;
            Intent launch = pm.getLaunchIntentForPackage(pick.activityInfo.packageName);
            if (launch == null) return null;
            LaunchTarget t = new LaunchTarget();
            t.intent = launch;
            t.pkg = pick.activityInfo.packageName;
            CharSequence label = pick.loadLabel(pm);
            t.label = label != null ? label.toString() : pick.activityInfo.packageName;
            return t;
        }

        private void deliverAppResult(final String requestId, final boolean ok,
                                      final String message) {
            final String safeId = requestId == null
                    ? "" : requestId.replaceAll("[^A-Za-z0-9_\\-]", "");
            final String safeMsg = message == null ? ""
                    : message.replace("\\", "\\\\").replace("'", "\\'");
            runOnUiThread(() -> {
                if (webView != null) {
                    webView.evaluateJavascript(
                            "window.__jarvisAppResult && window.__jarvisAppResult('"
                                    + safeId + "', " + ok + ", '" + safeMsg + "')", null);
                }
            });
        }
    }

    // Shared result channel for device + control actions.
    private void deliverActionResult(final String requestId, final boolean ok,
                                     final String message) {
        final String safeId = requestId == null
                ? "" : requestId.replaceAll("[^A-Za-z0-9_\\-]", "");
        final String safeMsg = message == null ? ""
                : message.replace("\\", "\\\\").replace("'", "\\'")
                        .replace("\n", "\\n");
        runOnUiThread(() -> {
            if (webView != null) {
                webView.evaluateJavascript(
                        "window.__jarvisActionResult && window.__jarvisActionResult('"
                                + safeId + "', " + ok + ", '" + safeMsg + "')", null);
            }
        });
    }

    // ---------- Full Power: screen control bridge ----------
    // Thin page-facing wrapper over JarvisControlService.
    private static final String CONTROL_OFF_MSG =
            "Full Power Control is OFF, so I cannot read or touch the screen yet. "
            + "It is a one-time step: open Settings (the gear, top right), go to the "
            + "Full Power section, tap the button, find Jarvis in the Accessibility "
            + "list and turn it ON. After that I can read any app's screen, tap, "
            + "swipe and type on your command.";

    private class JarvisControlBridge {

        @JavascriptInterface
        public String controlStatus() {
            return JarvisControlService.instance != null
                    ? "ON - Jarvis has full screen control: it can read the screen, tap, swipe and type."
                    : "OFF - turn it on once: Settings > Full Power > the button > Jarvis > ON.";
        }

        // Real BINDING state: the service instance exists only when the
        // service actually connected (onServiceConnected). After a phone
        // restart Samsung can show the toggle ON while the service never
        // binds - this is the check that tells the truth.
        @JavascriptInterface
        public boolean serviceBound() {
            return JarvisControlService.instance != null;
        }

        // Real GRANT state: is this service's component in the
        // Settings.Secure enabled-accessibility list? Needs no permission
        // to read. Grant and binding are two different facts.
        @JavascriptInterface
        public boolean accessibilityGranted() {
            try {
                boolean master = Settings.Secure.getInt(getContentResolver(),
                        Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1;
                String list = Settings.Secure.getString(getContentResolver(),
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                return JarvisControlService.componentGranted(list, master,
                        "com.jarvisviewer.app",
                        "com.jarvisviewer.app.JarvisControlService");
            } catch (Exception e) { return false; }
        }

        // Voice unlock - swipe-level locks only. If the keyguard is
        // SECURE (PIN / pattern / password) this returns "SECURE" without
        // any dismiss attempt: there is NO PIN-typing path anywhere in
        // this app. Otherwise it wakes the screen, asks the keyguard to
        // dismiss, then re-checks the real state.
        @JavascriptInterface
        public String unlockScreen() {
            final KeyguardManager km =
                    (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            if (km == null) return "FAILED";
            try {
                if (!km.isKeyguardLocked()) return "UNLOCKED";
                if (km.isKeyguardSecure()) return "SECURE";
            } catch (Exception e) { return "FAILED"; }
            runOnUiThread(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        setShowWhenLocked(true);
                        setTurnScreenOn(true);
                    }
                    PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                    if (pm != null) {
                        PowerManager.WakeLock wl = pm.newWakeLock(
                                PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                        | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                                "jarvis:voice-unlock");
                        wl.setReferenceCounted(false);
                        wl.acquire(4000);
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        km.requestDismissKeyguard(MainActivity.this, null);
                    }
                } catch (Exception ignored) { }
            });
            try { Thread.sleep(1600); } catch (InterruptedException ignored) { }
            try {
                return km.isKeyguardLocked() ? "FAILED" : "DISMISSED";
            } catch (Exception e) { return "FAILED"; }
        }

        private String offMsg() {
            if (accessibilityGranted()) {
                return CONTROL_OFF_MSG
                        + "\n[FP-NOT-BOUND] Permission: GRANTED (Jarvis is ON in the Accessibility list), "
                        + "but the service is NOT actually bound. After a restart Samsung shows the "
                        + "toggle ON without binding the service - that is this state. Cure: in "
                        + "Accessibility, turn Full Power OFF and then ON again; the service will bind.";
            }
            return CONTROL_OFF_MSG
                    + "\n[FP-NOT-BOUND] Permission: NOT GRANTED - Jarvis is not ON in the "
                    + "Accessibility list (or accessibility is fully off), so the service cannot "
                    + "bind at all. First turn it ON: Settings > Accessibility > Installed apps "
                    + "> Jarvis Full Power Control.";
        }

        @JavascriptInterface
        public void openControlSettings() {
            // v3.19: seedha Jarvis Full Power Control wali jagah kholo
            // (fragment args), na khule to aam Accessibility list.
            String comp = getPackageName() + "/"
                    + JarvisControlService.class.getName();
            try {
                Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                android.os.Bundle args = new android.os.Bundle();
                args.putString(":settings:fragment_args_key", comp);
                i.putExtra(":settings:fragment_args_key", comp);
                i.putExtra(":settings:fragment_args", args);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            } catch (Exception ignored) { }
            try {
                Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void readScreen(final String requestId) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            String text = s.readScreen();
            if (text == null) {
                deliverActionResult(requestId, false,
                        "The screen content could not be read right now. "
                        + "[FP-BOUND] Full Power is bound; the active window gave no content - wait a moment and read again.");
            } else {
                deliverActionResult(requestId, true, "Current screen:\n" + text);
            }
        }

        @JavascriptInterface
        public void tap(final String requestId, final String text,
                        final double x, final double y) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            if (text != null && !text.trim().isEmpty()) {
                deliverActionResult(requestId, true, s.tapText(text.trim()));
            } else if (x >= 0 && y >= 0) {
                boolean ok = s.tapAt(x, y);
                deliverActionResult(requestId, ok,
                        ok ? "Tapped at that spot on the screen."
                           : "That tap did not go through.");
            } else {
                deliverActionResult(requestId, false,
                        "Say what to tap - a label on the screen, or a position.");
            }
        }

        @JavascriptInterface
        public void longPress(final String requestId, final double x, final double y) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            boolean ok = s.longPressAt(x, y);
            deliverActionResult(requestId, ok,
                    ok ? "Long-pressed at that spot on the real screen."
                       : "That long-press did not go through.");
        }

        @JavascriptInterface
        public void drag(final String requestId, final double x1, final double y1,
                         final double x2, final double y2) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            boolean ok = s.dragCoords(x1, y1, x2, y2);
            deliverActionResult(requestId, ok,
                    ok ? "Dragged on the real screen."
                       : "That drag did not go through.");
        }

        @JavascriptInterface
        public void scrollNode(final String requestId, final String direction) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            String msg = s.scrollNode(direction);
            deliverActionResult(requestId, msg != null && msg.startsWith("Scroll ho"), msg);
        }

        @JavascriptInterface
        public void setTextFast(final String requestId, final String text) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            String msg = s.setTextFast(text);
            deliverActionResult(requestId, msg != null && msg.startsWith("Text seedha"), msg);
        }

        @JavascriptInterface
        public void doubleTap(final String requestId, final double x, final double y) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            boolean ok = s.doubleTapAt(x, y);
            deliverActionResult(requestId, ok,
                    ok ? "Double-tapped on the real screen." : "That double-tap did not go through.");
        }

        @JavascriptInterface
        public void pinch(final String requestId, final double x, final double y,
                          final boolean zoomIn) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            boolean ok = s.pinchAt(x, y, zoomIn);
            deliverActionResult(requestId, ok,
                    ok ? "Pinch zoom " + (zoomIn ? "in" : "out") + " done on the real screen."
                       : "That pinch did not go through.");
        }

        @JavascriptInterface
        public void currentApp(final String requestId) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            deliverActionResult(requestId, true, "Current app: " + s.currentApp());
        }

        @JavascriptInterface
        public void waitForText(final String requestId, final String query,
                                final int timeoutMs) {
            final JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            new Thread(() -> {
                String msg = s.waitForText(query, timeoutMs);
                deliverActionResult(requestId, msg != null && msg.startsWith("Found"), msg);
            }).start();
        }

        // v3.24: screen load hone ka pakka wait (fixed delay nahi)
        @JavascriptInterface
        public void waitStable(final String requestId, final int timeoutMs) {
            final JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            new Thread(() -> {
                String msg = s.waitForStable(timeoutMs);
                deliverActionResult(requestId, msg != null && msg.startsWith("Screen stable"), msg);
            }).start();
        }

        @JavascriptInterface
        public void swipe(final String requestId, final String direction) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            boolean ok = s.swipe(direction);
            deliverActionResult(requestId, ok,
                    ok ? "Swiped " + direction + "."
                       : "That swipe did not go through.");
        }

        @JavascriptInterface
        public void key(final String requestId, final String key) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            // v2.9.1: "enter" (ya "search" / "go") koi GLOBAL key nahi
            // hai - ye khule hue field ka IME action hai. Use pressKey
            // ke global raaste par bhejna hamesha fail hota tha
            // (v2.9 ka YouTube search isi par atka tha). Aisi keys
            // seedha imeEnter() par jati hain, jo apna imaandaar
            // message khud deta hai; ok usi message se pehchano.
            String k = key == null ? "" : key.toLowerCase(java.util.Locale.ROOT).trim();
            if (k.equals("enter") || k.equals("search") || k.equals("go")) {
                String msg = s.imeEnter();
                boolean ok = msg != null
                        && msg.startsWith(JarvisControlService.IME_ENTER_OK);
                deliverActionResult(requestId, ok, msg);
                return;
            }
            boolean ok = s.pressKey(key);
            deliverActionResult(requestId, ok,
                    ok ? "Pressed " + key + "."
                       : "That key press did not work.");
        }

        @JavascriptInterface
        public void type(final String requestId, final String text) {
            final JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            // Human typing takes seconds; run it off the bridge thread.
            new Thread(() -> {
                String msg = s.typeText(text == null ? "" : text);
                deliverActionResult(requestId, msg != null && msg.startsWith("Typed"), msg);
            }).start();
        }

        @JavascriptInterface
        public void takeScreenshot(final String requestId) {
            final JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            s.takeScreenshot((ok, message) -> deliverActionResult(requestId, ok, message));
        }

        // ---------- v2.8: POINT-OUT / DRAW / SEE SCREEN ----------
        // point + draw only ever SHOW (a glowing ring, a circle, an
        // arrow) - they never tap; the service's own methods carry
        // the honest not-found messages, exactly like tapText does.
        @JavascriptInterface
        public void point(final String requestId, final String text,
                          final double x, final double y) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            deliverActionResult(requestId, true, s.pointOut(text, x, y));
        }

        @JavascriptInterface
        public void draw(final String requestId, final String shape, final String text,
                         final double x, final double y,
                         final double x2, final double y2) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            deliverActionResult(requestId, true, s.drawOnScreen(shape, text, x, y, x2, y2));
        }

        // The screenshot as DATA (Base64 JPEG in the result message)
        // for the page's see_screen tool - the photo twin of
        // readScreen. On failure the payload is the honest reason.
        @JavascriptInterface
        public void seeShot(final String requestId) {
            final JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            s.takeScreenshotForVision((ok, payload) ->
                    deliverActionResult(requestId, ok, payload));
        }

        // ---------- v2.9: VISION GROUNDING ----------
        // The screenshot WITH a labelled percent grid drawn over it
        // (Base64 JPEG in the result message) for the page's
        // find_by_vision / tap_by_vision tools - vision reads the
        // target's x/y percents off the grid.
        @JavascriptInterface
        public void visionShot(final String requestId) {
            final JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            s.takeScreenshotForVisionGrid((ok, payload) ->
                    deliverActionResult(requestId, ok, payload));
        }

        // ---------- v2.4: LIVE CHAT watcher (native polling) ----------
        // The watcher itself lives in JarvisLiveWatcher and polls on
        // its own HandlerThread - these bridge methods only start it,
        // stop it, feed it Jarvis's own sent text, and report its
        // state. No page timer is involved in the watching any more.

        @JavascriptInterface
        public void liveStart(final String requestId, final String appName,
                              final String peer, final boolean asOwner) {
            JarvisControlService s = JarvisControlService.instance;
            if (s == null) { deliverActionResult(requestId, false, offMsg()); return; }
            if (JarvisLiveWatcher.isRunning()) {
                deliverActionResult(requestId, true,
                        "Live chat is already running: " + JarvisLiveWatcher.startMessage());
                return;
            }
            String err = JarvisLiveWatcher.startWatch(appName, peer, asOwner);
            if (err != null) {
                deliverActionResult(requestId, false, err);
            } else {
                deliverActionResult(requestId, true, JarvisLiveWatcher.startMessage());
            }
        }

        @JavascriptInterface
        public String liveStatus() {
            return JarvisLiveWatcher.statusJson();
        }

        @JavascriptInterface
        public void liveStop() {
            JarvisLiveWatcher.stopFromPage();
        }

        @JavascriptInterface
        public void liveEcho(final String text) {
            JarvisLiveWatcher.noteOwn(text);
        }
    }

    // ---------- Native web fetch bridge ----------
    // The page's web_search and weather need feeds that send no CORS
    // headers, so the WebView cannot fetch them directly. Native HTTP
    // has no CORS limits: fetch on a background thread, return the body
    // Base64-encoded (safe through evaluateJavascript).
    private class JarvisNetBridge {

        @JavascriptInterface
        public void fetchText(final String requestId, final String url) {
            new Thread(() -> {
                String b64 = null;
                try {
                    HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(10000);
                    conn.setRequestProperty("User-Agent",
                            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36");
                    int code = conn.getResponseCode();
                    if (code >= 200 && code < 300) {
                        InputStream in = conn.getInputStream();
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int read, total = 0;
                        while ((read = in.read(buf)) != -1) {
                            out.write(buf, 0, read);
                            total += read;
                            if (total > 600000) break;
                        }
                        in.close();
                        b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
                    }
                    conn.disconnect();
                } catch (Exception e) {
                    b64 = null;
                }
                deliverNetResult(requestId, b64);
            }, "JarvisNetFetch").start();
        }

        private void deliverNetResult(final String requestId, final String b64) {
            final String safeId = requestId == null
                    ? "" : requestId.replaceAll("[^A-Za-z0-9_]", "");
            runOnUiThread(() -> {
                if (webView != null) {
                    if (b64 != null) {
                        webView.evaluateJavascript(
                                "window.__jarvisNetResult && window.__jarvisNetResult('"
                                        + safeId + "', true, '" + b64 + "')", null);
                    } else {
                        webView.evaluateJavascript(
                                "window.__jarvisNetResult && window.__jarvisNetResult('"
                                        + safeId + "', false, '')", null);
                    }
                }
            });
        }
    }

    // ---------- API key backup bridge ----------
    // The key is mirrored into SharedPreferences so it survives any
    // WebView storage loss; the page restores from here at startup.
    private class JarvisSettingsBridge {

        @JavascriptInterface
        public String getKey() {
            try {
                return getSharedPreferences("jarvis_prefs", MODE_PRIVATE)
                        .getString("api_key", "");
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void setKey(final String key) {
            try {
                getSharedPreferences("jarvis_prefs", MODE_PRIVATE).edit()
                        .putString("api_key", key == null ? "" : key).apply();
            } catch (Exception ignored) { }
        }

        // v2.8 SECOND BRAIN mirror: the brain notes live in a real
        // file in the app's private storage (brain_notes.txt), so the
        // standing notes survive even if the WebView's own storage is
        // ever cleared - the page restores from here. The page owns
        // the content (a JSON array of note lines); this bridge only
        // keeps the file.
        @JavascriptInterface
        public String getBrain() {
            try {
                java.io.File f = new java.io.File(getFilesDir(), "brain_notes.txt");
                if (!f.exists()) return "";
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int read;
                while ((read = in.read(buf)) != -1) out.write(buf, 0, read);
                in.close();
                return out.toString("UTF-8");
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void setBrain(final String json) {
            try {
                java.io.File f = new java.io.File(getFilesDir(), "brain_notes.txt");
                java.io.FileOutputStream out = new java.io.FileOutputStream(f, false);
                out.write((json == null ? "" : json).getBytes("UTF-8"));
                out.close();
            } catch (Exception ignored) { }
        }

        // Lightweight battery read for the reactor's rotating core
        // line (v2.1): real percent 0-100, or -1 when it cannot be
        // read (the page then shows the time only - nothing fake).
        @JavascriptInterface
        public int battery() {
            try {
                BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
                return bm != null
                        ? bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) : -1;
            } catch (Exception e) {
                return -1;
            }
        }

        // Real microphone permission probe for the header line.
        @JavascriptInterface
        public boolean micGranted() {
            return ContextCompat.checkSelfPermission(MainActivity.this,
                    Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        }

        @JavascriptInterface
        public void requestMic() {
            runOnUiThread(() -> ActivityCompat.requestPermissions(
                    MainActivity.this,
                    new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO));
        }
    }

    // ---------- Device powers ----------
    private class JarvisDeviceBridge {

        @JavascriptInterface
        public void alarm(final String requestId, final int hour, final int minute,
                          final String label) {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(AlarmClock.ACTION_SET_ALARM);
                    i.putExtra(AlarmClock.EXTRA_HOUR, hour);
                    i.putExtra(AlarmClock.EXTRA_MINUTES, minute);
                    i.putExtra(AlarmClock.EXTRA_MESSAGE, label == null ? "" : label);
                    i.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
                    startActivity(i);
                    deliverActionResult(requestId, true, String.format(Locale.US,
                            "Alarm set in the Clock app for %d:%02d.", hour, minute));
                } catch (Exception e) {
                    deliverActionResult(requestId, false,
                            "No Clock app was found to set the alarm in.");
                }
            });
        }

        @JavascriptInterface
        public void timer(final String requestId, final int seconds, final String label) {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(AlarmClock.ACTION_SET_TIMER);
                    i.putExtra(AlarmClock.EXTRA_LENGTH, seconds);
                    i.putExtra(AlarmClock.EXTRA_MESSAGE, label == null ? "" : label);
                    i.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
                    startActivity(i);
                    deliverActionResult(requestId, true,
                            "Timer started in the Clock app for " + seconds + " seconds.");
                } catch (Exception e) {
                    deliverActionResult(requestId, false,
                            "No Clock app was found to start the timer in.");
                }
            });
        }

        @JavascriptInterface
        public void flashlight(final String requestId, final boolean on) {
            new Thread(() -> {
                boolean ok = false;
                try {
                    CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
                    if (cm != null) {
                        for (String id : cm.getCameraIdList()) {
                            CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                            Boolean flash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                            Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
                            if (flash != null && flash && facing != null
                                    && facing == CameraCharacteristics.LENS_FACING_BACK) {
                                cm.setTorchMode(id, on);
                                ok = true;
                                break;
                            }
                        }
                    }
                } catch (Exception ignored) { }
                deliverActionResult(requestId, ok, ok
                        ? "The flashlight is now " + (on ? "on." : "off.")
                        : "The flashlight could not be controlled on this phone.");
            }, "JarvisTorch").start();
        }

        @JavascriptInterface
        public void volume(final String requestId, final String action) {
            try {
                AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
                String a = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                String msg;
                if (a.equals("up")) {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                            AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
                    msg = "Volume increased.";
                } else if (a.equals("down")) {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                            AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                    msg = "Volume decreased.";
                } else if (a.equals("max")) {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI);
                    msg = "Volume is now at maximum.";
                } else if (a.equals("min")) {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI);
                    msg = "Volume is now at minimum.";
                } else {
                    int pct = Integer.parseInt(a.replace("%", ""));
                    int level = Math.max(0, Math.min(max, Math.round(max * pct / 100f)));
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, level, AudioManager.FLAG_SHOW_UI);
                    msg = "Volume set to " + pct + " percent.";
                }
                deliverActionResult(requestId, true, msg);
            } catch (Exception e) {
                deliverActionResult(requestId, false, "The volume could not be changed.");
            }
        }

        // Brightness of THIS app's window (0-100 percent). Window-level
        // brightness needs no system-settings permission and is fully
        // real while Jarvis is on screen; -1 restores the system level
        // (the page passes percent >= 0 only).
        @JavascriptInterface
        public void brightness(final String requestId, final int percent) {
            runOnUiThread(() -> {
                try {
                    int p = Math.max(1, Math.min(100, percent));
                    WindowManager.LayoutParams lp = getWindow().getAttributes();
                    lp.screenBrightness = p / 100f;
                    getWindow().setAttributes(lp);
                    deliverActionResult(requestId, true,
                            "Screen brightness set to " + p + " percent (while Jarvis is on screen).");
                } catch (Exception e) {
                    deliverActionResult(requestId, false, "The brightness could not be changed.");
                }
            });
        }

        @JavascriptInterface
        public void status(final String requestId) {
            try {
                BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
                int pct = bm != null
                        ? bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) : -1;
                Intent bat = registerReceiver(null,
                        new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                boolean charging = false;
                if (bat != null) {
                    int st = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                    charging = st == BatteryManager.BATTERY_STATUS_CHARGING
                            || st == BatteryManager.BATTERY_STATUS_FULL;
                }
                StatFs sf = new StatFs(Environment.getDataDirectory().getPath());
                double freeGb = sf.getAvailableBytes() / 1000000000.0;
                double totalGb = sf.getTotalBytes() / 1000000000.0;
                String time = new java.text.SimpleDateFormat(
                        "h:mm a 'on' EEEE, d MMMM", Locale.US).format(new java.util.Date());
                String model = (Build.MANUFACTURER == null ? "" : Build.MANUFACTURER + " ")
                        + (Build.MODEL == null ? "" : Build.MODEL);
                String msg = "Phone status: " + model.trim()
                        + ", battery " + pct + " percent"
                        + (charging ? " and charging" : "")
                        + ", free storage " + String.format(Locale.US, "%.1f", freeGb)
                        + " GB of " + String.format(Locale.US, "%.1f", totalGb)
                        + " GB, Android " + Build.VERSION.RELEASE
                        + ", current time " + time + ".";
                deliverActionResult(requestId, true, msg);
            } catch (Exception e) {
                deliverActionResult(requestId, false, "The phone status could not be read.");
            }
        }

        // Opens the dialer with the number filled in. NEVER dials by
        // itself - user presses the call button (or, with Full Power
        // bound and his spoken confirmation, the page taps it for him).
        @JavascriptInterface
        public void dial(final String requestId, final String number) {
            runOnUiThread(() -> {
                try {
                    String n = number == null ? "" : number.trim();
                    Intent i = new Intent(Intent.ACTION_DIAL,
                            Uri.parse("tel:" + Uri.encode(n)));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    deliverActionResult(requestId, true,
                            "The dialer is open with " + n + " filled in. It has NOT been dialled - "
                            + "the call starts only when the call button is pressed.");
                } catch (Exception e) {
                    deliverActionResult(requestId, false, "The dialer could not be opened.");
                }
            });
        }

        // Opens the SMS app with the message filled in. NOT sent - the
        // send button inside the app is a separate, confirmed step.
        @JavascriptInterface
        public void smsOpen(final String requestId, final String number, final String text) {
            runOnUiThread(() -> {
                try {
                    String n = number == null ? "" : number.trim();
                    Intent i = new Intent(Intent.ACTION_SENDTO,
                            Uri.parse("smsto:" + Uri.encode(n)));
                    i.putExtra("sms_body", text == null ? "" : text);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    deliverActionResult(requestId, true,
                            "The SMS app is open with the message filled in. It has NOT been sent - "
                            + "sending is a separate step inside the app.");
                } catch (Exception e) {
                    deliverActionResult(requestId, false, "The SMS app could not be opened.");
                }
            });
        }
    }

    // ---------- Floating orb bridge ----------
    // The page owns the Settings switch; the truth lives in the shared
    // preferences (the orb's long-press writes the same flag when it
    // switches itself off, so the switch can never lie).
    private class JarvisOrbBridge {

        @JavascriptInterface
        public boolean canDrawOverlays() {
            return Settings.canDrawOverlays(MainActivity.this);
        }

        @JavascriptInterface
        public void openOverlaySettings() {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public boolean getEnabled() {
            return getSharedPreferences("jarvis_prefs", MODE_PRIVATE)
                    .getBoolean("orb_on", true);
        }

        @JavascriptInterface
        public void setEnabled(boolean on) {
            getSharedPreferences("jarvis_prefs", MODE_PRIVATE).edit()
                    .putBoolean("orb_on", on).apply();
        }

        @JavascriptInterface
        public void startOrb() {
            if (!Settings.canDrawOverlays(MainActivity.this)) return;
            try {
                JarvisOrbService.start(MainActivity.this);
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void stopOrb() {
            JarvisOrbService.stop(MainActivity.this);
        }

        @JavascriptInterface
        public boolean orbRunning() {
            return JarvisOrbService.running;
        }

        // v2.8: while Jarvis is SPEAKING, the floating orb pulses
        // with his voice (the GitHub Jarvis's orb ripples as it
        // speaks). The page reports the speaking state on change
        // only; the orb service does the animation.
        @JavascriptInterface
        public void setSpeaking(final boolean on) {
            if (!JarvisOrbService.running) return;
            try {
                Intent i = new Intent(MainActivity.this, JarvisOrbService.class)
                        .setAction(JarvisOrbService.ACTION_SPEAKING);
                i.putExtra("on", on);
                startService(i);
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void setColor(final String hex) {
            getSharedPreferences("jarvis_prefs", MODE_PRIVATE).edit()
                    .putString("orb_color", hex == null ? "#3de0f5" : hex).apply();
            if (JarvisOrbService.running) {
                try {
                    Intent i = new Intent(MainActivity.this, JarvisOrbService.class)
                            .setAction(JarvisOrbService.ACTION_COLOR);
                    startService(i);
                } catch (Exception ignored) { }
            }
        }
    }

    // Full native session teardown (v2.1): mic capture off, the
    // voice-session audio mode/focus restored, and the foreground
    // session service hard-stopped. Idempotent, and shared by every
    // teardown path - the page's disconnect (session bridge below),
    // the notification Stop action, and onDestroy - so a disconnect
    // is a FULL stop at the native layer even if the page's own
    // stopMic path hiccups or the page is already dead.
    private void nativeSessionTeardown() {
        sessionLive = false;
        if (micBridge != null) {
            micBridge.stop();
        }
        endVoiceSessionAudio();
        JarvisService.stop(this);
    }

    // ---------- Background session bridge ----------
    // The page calls sessionStarted() when the voice session goes live
    // and sessionStopped() when it ends; the foreground service keeps
    // the session alive across app switches and screen-off.
    private class JarvisSessionBridge {

        @JavascriptInterface
        public void sessionStarted() {
            runOnUiThread(() -> {
                sessionLive = true;
                try {
                    JarvisService.start(MainActivity.this);
                } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public void sessionStopped() {
            runOnUiThread(() -> nativeSessionTeardown());
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    // v3.16 (user order): app minimize ho to floating orb screen
    // par dikhe - overlay permission ho aur orb band na kiya gaya ho
    // to khud start. Duo/song/session background me chalta rahega
    // (mic onPause par band nahi hota, neeche wala note).
    @Override
    protected void onPause() {
        super.onPause();
        try {
            boolean orbOn = getSharedPreferences("jarvis_prefs", MODE_PRIVATE)
                    .getBoolean("orb_on", true);
            if (orbOn && Settings.canDrawOverlays(this)
                    && !JarvisOrbService.running) {
                JarvisOrbService.start(this);
            }
        } catch (Exception ignored) { }
    }

    // NOTE: onPause deliberately does NOT stop the mic. Jarvis keeps
    // listening while user is in other apps or the screen is off; the
    // foreground service keeps the process alive while the app is
    // merely backgrounded.
    //
    // onDestroy is different (v2.1): it fires when the app is swiped
    // away from recents or finished - the user "completely band karo"
    // - and then EVERYTHING session-related ends, unconditionally.
    // The old code skipped the teardown entirely when a session was
    // live (and nulled the service's stop listener first), which is
    // exactly how Jarvis kept running in the background after the app
    // was closed. The service's own onTaskRemoved + the manifest's
    // stopWithTask="true" back this up; this is the guarantee.
    // ===== AGENT-WRITTEN v3.5: CALL ANNOUNCE (feature 5) =====
    // Call aane par page ko window.__jarvisCall(json-b64) se khabar;
    // page Gemini Live awaaz me bolkar batata hai kaun call kar raha hai.
    // Permissions: READ_PHONE_STATE (call state), READ_CALL_LOG (number),
    // READ_CONTACTS (naam). Bina permission watcher chup rehta hai aur
    // Settings me status OFF saaf dikhta hai.
    private TelephonyManager telephonyManager;
    private PhoneStateListener callListener;
    private Object callCallback; // TelephonyCallback (API 31+)
    private String lastCallState = "";

    private boolean callPermsGranted() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void startCallWatcher() {
        try {
            telephonyManager = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            if (telephonyManager == null) return;
            // PhoneStateListener har Android version par chalta hai;
            // number na mile to call-log fallback hai (neeche).
            callListener = new PhoneStateListener() {
                @Override public void onCallStateChanged(int state, String number) {
                    onCallState(state, number);
                }
            };
            telephonyManager.listen(callListener,
                    PhoneStateListener.LISTEN_CALL_STATE);
        } catch (Exception ignored) { }
    }

    private void onCallState(int state, String number) {
        String st = state == TelephonyManager.CALL_STATE_RINGING ? "ringing"
                : state == TelephonyManager.CALL_STATE_OFFHOOK ? "offhook" : "idle";
        if (st.equals(lastCallState)) return;
        lastCallState = st;
        if (!"ringing".equals(st)) return;
        String num = number == null ? "" : number;
        if (num.isEmpty()) num = latestIncomingNumber();
        String name = lookupContactName(num);
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("state", st);
            o.put("number", num);
            o.put("name", name);
            final String b64 = Base64.encodeToString(
                    o.toString().getBytes("UTF-8"), Base64.NO_WRAP);
            runOnUiThread(() -> {
                if (webView != null) webView.evaluateJavascript(
                        "window.__jarvisCall && window.__jarvisCall('" + b64 + "')", null);
            });
        } catch (Exception ignored) { }
    }

    private String latestIncomingNumber() {
        // API 31+ par number call-log se (READ_CALL_LOG chahiye)
        try {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG)
                    != PackageManager.PERMISSION_GRANTED) return "";
            Cursor c = getContentResolver().query(
                    android.provider.CallLog.Calls.CONTENT_URI,
                    new String[]{android.provider.CallLog.Calls.NUMBER},
                    null, null, android.provider.CallLog.Calls.DATE + " DESC");
            if (c != null) {
                String n = c.moveToFirst() ? c.getString(0) : "";
                c.close();
                return n == null ? "" : n;
            }
        } catch (Exception ignored) { }
        return "";
    }

    private String lookupContactName(String number) {
        if (number == null || number.isEmpty()) return "";
        try {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
                    != PackageManager.PERMISSION_GRANTED) return "";
            Uri uri = Uri.withAppendedPath(
                    ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(number));
            Cursor c = getContentResolver().query(uri,
                    new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME},
                    null, null, null);
            if (c != null) {
                String n = c.moveToFirst() ? c.getString(0) : "";
                c.close();
                return n == null ? "" : n;
            }
        } catch (Exception ignored) { }
        return "";
    }

    private class JarvisCallBridge {
        @JavascriptInterface
        public String status() {
            return callPermsGranted() ? "granted" : "denied";
        }
        @JavascriptInterface
        public void request() {
            runOnUiThread(() -> ActivityCompat.requestPermissions(
                    MainActivity.this,
                    new String[]{Manifest.permission.READ_PHONE_STATE,
                            Manifest.permission.READ_CALL_LOG,
                            Manifest.permission.READ_CONTACTS},
                    1005));
        }
    }
    // ===== AGENT-WRITTEN v3.5 END =====


    // ===== AGENT-WRITTEN v3.15: native song-command recognizer =====
    // user ki shikayat: song chalte hue awaaz nahi suni jaati.
    // Live session chalu ho to mic Gemini ke paas hai (page khud
    // commands pehchanti hai); session band ho to ye recognizer
    // hi-IN me sunta rehta hai aur sirf command shabd page ko
    // bhejta hai. Koi screen indicator nahi - user ka order.
    private class JarvisSongCmdBridge {
        private SpeechRecognizer recognizer;
        private volatile boolean wanted;
        private boolean listening;
        private int errorStreak;
        private final Handler handler = new Handler(Looper.getMainLooper());

        @JavascriptInterface
        public void start() {
            wanted = true;
            errorStreak = 0;
            handler.post(this::startListening);
        }

        @JavascriptInterface
        public void stop() {
            wanted = false;
            handler.post(() -> {
                listening = false;
                if (recognizer != null) {
                    try { recognizer.stopListening(); } catch (Exception ignored) { }
                    try { recognizer.cancel(); } catch (Exception ignored) { }
                }
            });
        }

        private void startListening() {
            if (!wanted || listening) return;
            if (ContextCompat.checkSelfPermission(MainActivity.this,
                    Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                notifyDead();
                return;
            }
            try {
                if (!SpeechRecognizer.isRecognitionAvailable(MainActivity.this)) {
                    notifyDead();
                    return;
                }
                if (recognizer == null) {
                    recognizer = SpeechRecognizer.createSpeechRecognizer(
                            MainActivity.this);
                    recognizer.setRecognitionListener(listener);
                }
                Intent intent = new Intent(
                        RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN");
                intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
                intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
                intent.putExtra(
                        RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                        1400L);
                intent.putExtra(
                        RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                        900L);
                listening = true;
                recognizer.startListening(intent);
            } catch (Exception e) {
                listening = false;
                scheduleRestart(1500);
            }
        }

        private void scheduleRestart(long delayMs) {
            if (!wanted) return;
            handler.postDelayed(this::startListening, delayMs);
        }

        private void notifyDead() {
            wanted = false;
            listening = false;
            if (webView != null) {
                webView.evaluateJavascript(
                        "window.__songCmdDead && window.__songCmdDead()", null);
            }
        }

        private void deliver(String text, boolean isFinal) {
            if (text == null || text.trim().isEmpty() || webView == null) return;
            try {
                String b64 = Base64.encodeToString(
                        text.getBytes("UTF-8"), Base64.NO_WRAP);
                webView.evaluateJavascript(
                        "window.__songCmdText && window.__songCmdText('"
                                + b64 + "'," + isFinal + ")", null);
            } catch (Exception ignored) { }
        }

        private String firstResult(Bundle results) {
            if (results == null) return null;
            ArrayList<String> list = results.getStringArrayList(
                    SpeechRecognizer.RESULTS_RECOGNITION);
            return (list != null && !list.isEmpty()) ? list.get(0) : null;
        }

        private final RecognitionListener listener = new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) { }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float rmsdB) { }
            @Override public void onBufferReceived(byte[] buffer) { }
            @Override public void onEndOfSpeech() { }

            @Override
            public void onError(int error) {
                listening = false;
                if (!wanted) return;
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                        || error == SpeechRecognizer.ERROR_CLIENT) {
                    // Permission nahi / client band - baar-baar try mat karo.
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        notifyDead();
                        return;
                    }
                }
                // NO_MATCH / SPEECH_TIMEOUT song ke saath aam hai -
                // chup-chaap phir sunna shuru karo. Lagatar asal
                // errors par haar maan lo taaki battery/beep na mare.
                if (error == SpeechRecognizer.ERROR_NO_MATCH
                        || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    errorStreak = 0;
                    scheduleRestart(350);
                    return;
                }
                errorStreak++;
                if (errorStreak >= 8) {
                    notifyDead();
                    return;
                }
                scheduleRestart(error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                        ? 1200 : 800);
            }

            @Override
            public void onResults(Bundle results) {
                listening = false;
                errorStreak = 0;
                deliver(firstResult(results), true);
                scheduleRestart(300);
            }

            @Override
            public void onPartialResults(Bundle partialResults) {
                deliver(firstResult(partialResults), false);
            }

            @Override public void onEvent(int eventType, Bundle params) { }
        };
    }
    // ===== AGENT-WRITTEN v3.15 END =====

    @Override
    protected void onDestroy() {
        // v2.4: the page is going away for real - the native live-chat
        // watcher ends with it (its events would have nowhere to land).
        JarvisLiveWatcher.stopFromPage();
        JarvisLiveWatcher.setSink(null);
        nativeSessionTeardown();
        JarvisService.setStopListener(null);
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
