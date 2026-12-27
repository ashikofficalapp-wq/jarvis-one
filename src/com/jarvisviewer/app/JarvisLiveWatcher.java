package com.jarvisviewer.app;

import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

// v2.4: the LIVE CHAT watcher, moved OUT of the page into native code.
//
// Why (the user on-phone report on v2.3): "live chat mode me chatting
// karte waqt ye beech-beech me ruk jaata hai." The v2.3 watcher polled
// from page JavaScript (setTimeout). While user is inside Instagram
// or WhatsApp, the Jarvis WebView is hidden, and Android throttles -
// on Samsung, effectively freezes - hidden-WebView JS timers. The
// polls stalled and the live chat died mid-conversation. This watcher
// runs on its own HandlerThread inside the accessibility-service
// process, which the system keeps alive regardless of which app is in
// front, so the ~2 s poll keeps ticking while user chats.
//
// Contract with the page (unchanged from v2.3, now enforced natively):
//  - start takes a BASELINE read of the open chat: everything already
//    on screen counts as seen, so old messages never fire.
//  - each poll diffs the chat window's lines against everything seen
//    so far; a genuinely new, non-chrome line that is not Jarvis's own
//    sent text (ownEcho, fed by the page's type_text tool through the
//    bridge) is a new incoming message and is pushed to the page
//    EXACTLY ONCE (marked seen before the push) as a JSON event:
//      {"type":"message","sid":N,"seq":M,"text":"..."}
//  - auto-stops push {"type":"stopped","sid":N,"seq":M,"reason":"..."}
//  - events carry a watch-session id (sid) and a per-session sequence
//    number (seq) so the page can ignore stale or duplicated pushes.
//  - NO account or username is hardcoded anywhere: the watcher serves
//    whichever account is open in whichever chat app is in front.
//
// v2.4 tolerant stop rules (the other half of the user bug - v2.3
// stopped on a single bad read or any package flicker):
//  - an unreadable/empty read is only a FAILURE TICK; the watch stops
//    after FAIL_LIMIT (5) consecutive failed reads, about 10 seconds.
//  - "the chat was left" is judged from the active APPLICATION window
//    only: input-method (keyboard) windows, system dialogs, the
//    System UI and Jarvis's own windows NEVER count as leaving - the
//    watcher reads the chat app's window underneath them. A genuine
//    app change must persist across CHANGE_LIMIT (2) consecutive
//    polls before the watch stops.
// Real stop conditions: the page's stop call (stop_live_chat /
// the user disconnect), a genuine app change (above), 5 consecutive
// failed reads (above), the 15-minute cap (stated at start and again
// when it fires), or Full Power itself going away.
public class JarvisLiveWatcher {

    // The page receives events through this sink (MainActivity turns
    // each JSON string into a window.__jarvisLiveEvent(...) call).
    public interface Sink {
        void onEvent(String json);
    }

    private static Sink sink;

    public static void setSink(Sink s) {
        sink = s;
    }

    private static final long POLL_MS = 2000;
    private static final long LIMIT_MS = 15L * 60L * 1000L;
    private static final int FAIL_LIMIT = 5;   // ~10 s of unreadable screens
    private static final int CHANGE_LIMIT = 2; // app change must persist 2 polls

    private static final Map<String, String> APP_NAMES = new HashMap<>();
    static {
        APP_NAMES.put("com.instagram.android", "Instagram");
        APP_NAMES.put("com.whatsapp", "WhatsApp");
        APP_NAMES.put("com.whatsapp.w4b", "WhatsApp Business");
        APP_NAMES.put("org.telegram.messenger", "Telegram");
        APP_NAMES.put("com.facebook.orca", "Messenger");
        APP_NAMES.put("com.google.android.apps.messaging", "Messages");
        APP_NAMES.put("com.samsung.android.messaging", "Samsung Messages");
    }

    // Chat furniture that is never a message (ported from the page's
    // v2.3 LIVE_CHROME list + its timestamp/day rules in isChrome()).
    private static final String[] CHROME = {
            "Message", "Message...", "Type a message", "Type a message...",
            "Send", "Seen", "Delivered", "Read", "Active now", "Online",
            "online", "Search", "GIF", "Aa", "Add a comment...",
            "Voice message"
    };

    private static JarvisLiveWatcher current;
    private static long nextSid = 0;

    private volatile boolean running = false;
    private HandlerThread thread;
    private Handler handler;
    private long sid = 0;
    private int seq = 0;
    private String watchedPkg = "";
    private String appName = "";
    private String peer = "";
    private boolean asOwner = false;
    private String imePkg = "";
    private long startedAt = 0;
    private int failStreak = 0;
    private int changeStreak = 0;
    private final Set<String> seen = new HashSet<>();
    private final List<String> ownEcho = new ArrayList<>();

    private JarvisLiveWatcher() { }

    // ---------- static API used by the bridge / the service ----------

    public static synchronized boolean isRunning() {
        return current != null && current.running;
    }

    // Starts a watch on the chat that is open right now. Returns null
    // on success, or the honest error message for the brain.
    public static synchronized String startWatch(String appArg, String peerArg,
                                                 boolean asOwnerArg) {
        if (isRunning()) {
            return null; // the page reports "already running" itself
        }
        JarvisControlService svc = JarvisControlService.instance;
        if (svc == null) {
            return "Live chat needs Full Power bound, but the service is not bound.";
        }
        JarvisLiveWatcher w = new JarvisLiveWatcher();
        WinPick pick = w.pickAppWindow(svc);
        if (pick == null) {
            return "Live chat could not read the current screen: no app window is readable right now.";
        }
        List<String> baseline = svc.collectLines(pick.root);
        if (baseline.isEmpty()) {
            return "Live chat could not read the current screen: the open window gave no text. Open the chat first, then start live chat.";
        }
        w.sid = ++nextSid;
        w.watchedPkg = pick.pkg;
        String named = APP_NAMES.get(pick.pkg);
        w.appName = appArg != null && !appArg.trim().isEmpty()
                ? appArg.trim()
                : (named != null ? named : "the open app");
        w.peer = peerArg == null ? "" : peerArg.trim();
        w.asOwner = asOwnerArg;
        w.imePkg = w.readImePackage(svc);
        w.startedAt = System.currentTimeMillis();
        for (String l : baseline) w.seen.add(l);
        current = w;
        w.begin();
        return null;
    }

    // The brain-facing start message (same honest wording as v2.3,
    // plus the one fact that changed: the watcher is native now).
    public static synchronized String startMessage() {
        JarvisLiveWatcher w = current;
        if (w == null) return "Live chat watcher is not running.";
        return "Live chat watcher is ON for " + w.appName
                + (!w.peer.isEmpty() ? " with " + w.peer : "")
                + " in " + (w.asOwner ? "AS-OWNER" : "ASSIST") + " mode. "
                + "It runs natively on the phone, so it keeps watching every "
                + "~2 seconds even while you are inside the chat app, and a "
                + "dropped voice connection does not end it - new messages "
                + "then reach you as text turns. It hands you each NEW "
                + "incoming message as a tagged [LIVE CHAT] turn - reply to "
                + "it and send inside the chat (type_text, then tap the send "
                + "control, then read_screen to verify). It auto-stops after "
                + "15 minutes, when the chat is left, or on stop_live_chat.";
    }

    public static synchronized String statusJson() {
        JSONObject o = new JSONObject();
        try {
            JarvisLiveWatcher w = current;
            o.put("on", w != null && w.running);
            if (w != null) {
                o.put("sid", w.sid);
                o.put("pkg", w.watchedPkg);
                o.put("app", w.appName);
            }
        } catch (Exception ignored) { }
        return o.toString();
    }

    // The page's own stop (stop_live_chat / the user disconnect): the
    // page prints its own terminal line, so no event is pushed back.
    public static synchronized void stopFromPage() {
        JarvisLiveWatcher w = current;
        if (w != null) w.stopInternal(null, false);
    }

    // Full Power went away (service destroyed): the watch cannot read
    // anything any more - stop and tell the page why.
    public static synchronized void onServiceGone() {
        JarvisLiveWatcher w = current;
        if (w != null && w.running) {
            w.stopInternal("Full Power was turned off, so the watch stopped", true);
        }
    }

    // The page registers every message Jarvis himself sends (through
    // the type_text tool) so the watcher never mistakes Jarvis's own
    // sent text for an incoming message.
    public static synchronized void noteOwn(String text) {
        JarvisLiveWatcher w = current;
        if (w == null || text == null || text.isEmpty()) return;
        synchronized (w.ownEcho) {
            w.ownEcho.add(text);
            while (w.ownEcho.size() > 20) w.ownEcho.remove(0);
        }
    }

    // ---------- the poll loop (native - no WebView timers involved) ----------

    private void begin() {
        running = true;
        thread = new HandlerThread("jarvis-live-watch");
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.postDelayed(tick, POLL_MS);
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            if (System.currentTimeMillis() - startedAt > LIMIT_MS) {
                stopInternal("the 15-minute limit was reached - live chat "
                        + "auto-stops after 15 minutes", true);
                return;
            }
            pollOnce();
            if (running && handler != null) handler.postDelayed(this, POLL_MS);
        }
    };

    private void pollOnce() {
        JarvisControlService svc = JarvisControlService.instance;
        if (svc == null) {
            failTick();
            return;
        }
        WinPick pick = pickAppWindow(svc);
        if (pick == null) {
            failTick();
            return;
        }
        if (!pick.pkg.equals(watchedPkg)) {
            // A different APPLICATION window is in front. It only
            // counts as "the chat was left" when it persists.
            failStreak = 0;
            changeStreak++;
            if (changeStreak >= CHANGE_LIMIT) {
                stopInternal("the chat was left - " + appName
                        + " is no longer the open app", true);
            }
            return;
        }
        changeStreak = 0;
        List<String> lines = svc.collectLines(pick.root);
        if (lines.isEmpty()) {
            failTick();
            return;
        }
        failStreak = 0;
        List<String> fresh = new ArrayList<>();
        synchronized (seen) {
            for (String l : lines) {
                if (seen.contains(l)) continue;
                seen.add(l); // marked seen BEFORE the push: exactly-once
                if (isChrome(l)) continue;
                if (isOwnEcho(l)) continue;
                fresh.add(l);
            }
        }
        if (!fresh.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String l : fresh) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(l);
            }
            emit("message", sb.toString(), null);
        }
    }

    // One unreadable/empty read is only a tick. FAIL_LIMIT in a row
    // (about 10 seconds of them) is a real stop, stated honestly.
    private void failTick() {
        failStreak++;
        if (failStreak >= FAIL_LIMIT) {
            stopInternal("the screen could not be read " + FAIL_LIMIT
                    + " times in a row (about 10 seconds), so the watch stopped", true);
        }
    }

    private void stopInternal(String reason, boolean notify) {
        if (!running) return;
        running = false;
        if (notify && reason != null) emit("stopped", null, reason);
        Handler h = handler;
        handler = null;
        if (h != null) h.removeCallbacksAndMessages(null);
        HandlerThread t = thread;
        thread = null;
        if (t != null) t.quitSafely();
        synchronized (JarvisLiveWatcher.class) {
            if (current == this) current = null;
        }
    }

    private void emit(String type, String text, String reason) {
        Sink s = sink;
        if (s == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("type", type);
            o.put("sid", sid);
            o.put("seq", ++seq);
            if (text != null) o.put("text", text);
            if (reason != null) o.put("reason", reason);
            s.onEvent(o.toString());
        } catch (Exception ignored) { }
    }

    // ---------- window picking: the active APPLICATION window only ----------

    private static class WinPick {
        String pkg;
        AccessibilityNodeInfo root;
    }

    // Finds the app window that is really in front. Only windows of
    // type APPLICATION are considered, and packages that merely float
    // OVER the chat - the keyboard's app is not even an application
    // window, but system dialogs / the System UI / Jarvis himself can
    // be - are skipped, so the chat app underneath them is what gets
    // read. This is what "the chat was left" is judged from.
    private WinPick pickAppWindow(JarvisControlService svc) {
        List<AccessibilityWindowInfo> wins;
        try {
            wins = svc.getWindows();
        } catch (Exception e) {
            return null;
        }
        if (wins == null) return null;
        WinPick active = null;
        WinPick topmost = null;
        int topLayer = -1;
        for (AccessibilityWindowInfo win : wins) {
            if (win == null) continue;
            try {
                if (win.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = win.getRoot();
                if (root == null) continue;
                CharSequence p = root.getPackageName();
                if (p == null) continue;
                String pkg = p.toString();
                if (isIgnorablePackage(svc, pkg)) continue;
                WinPick pick = new WinPick();
                pick.pkg = pkg;
                pick.root = root;
                if (win.isActive()) {
                    active = pick;
                    break;
                }
                if (win.getLayer() > topLayer) {
                    topLayer = win.getLayer();
                    topmost = pick;
                }
            } catch (Exception ignored) { }
        }
        return active != null ? active : topmost;
    }

    private boolean isIgnorablePackage(JarvisControlService svc, String pkg) {
        if (pkg.equals(svc.getPackageName())) return true; // Jarvis himself / his orb
        if (pkg.equals("com.android.systemui")) return true;
        if (pkg.equals("android")) return true;
        if (pkg.equals("com.android.permissioncontroller")) return true;
        if (pkg.equals("com.google.android.permissioncontroller")) return true;
        return !imePkg.isEmpty() && pkg.equals(imePkg);
    }

    private String readImePackage(JarvisControlService svc) {
        try {
            String flat = Settings.Secure.getString(
                    svc.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
            if (flat != null) {
                int slash = flat.indexOf('/');
                return slash > 0 ? flat.substring(0, slash) : flat;
            }
        } catch (Exception ignored) { }
        return "";
    }

    // ---------- line classification (ported from the page's v2.3 rules) ----------

    private static boolean isChrome(String l) {
        for (String c : CHROME) if (c.equals(l)) return true;
        if (l.matches("^\\d{1,2}:\\d{2}\\s?([AaPp][Mm])?$")) return true; // a bare timestamp bubble
        if (l.matches("(?i)^(Today|Yesterday|MONDAY|TUESDAY|WEDNESDAY|THURSDAY|NOVA|SATURDAY|SUNDAY)$")) return true;
        return false;
    }

    private boolean isOwnEcho(String l) {
        synchronized (ownEcho) {
            for (String e : ownEcho) {
                if (e == null || e.isEmpty()) continue;
                if (l.equals(e) || (e.length() >= 4 && l.contains(e))) return true;
            }
        }
        return false;
    }
}
