package com.jarvisviewer.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.ByteArrayOutputStream;
import java.util.Locale;

// Round 24 (v1.19, Full Power): NOVA's hands on the phone screen.
// Once user enables this service once in Android's Accessibility
// settings, NOVA can - only on his spoken command - read any app's
// screen as text, tap labels or positions, swipe, press Back/Home and
// type into the open field. That is what lets her finish multi-step
// jobs inside other apps (search in YouTube, tap the first video...).
public class JarvisControlService extends AccessibilityService {

    public static JarvisControlService instance;

    private String lastLine = "";

    // v2.8 POINT-OUT overlay state: one full-screen overlay view at a
    // time, owned by this service's WindowManager (TYPE_ACCESSIBILITY_
    // OVERLAY - an accessibility service may draw it with no extra
    // permission). All add/remove work happens on the main handler.
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WindowManager overlayWm;
    private View overlayView;

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        mainHandler.post(this::removeOverlayNow);
        // v2.4: if Full Power goes away mid-watch, the native live-chat
        // watcher can read nothing any more - it stops and tells the
        // page why, instead of polling a dead service forever.
        JarvisLiveWatcher.onServiceGone();
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override
    public void onInterrupt() { }

    // ---------- v1.38 Tab Edition: tablet pehchan ----------
    // Ek hi APK phone par bhi chalti hai aur tablet par bhi. Tablet ki
    // pehchan ka ek hi pakka tareeka: screen ki sabse chhoti side
    // (smallestScreenWidthDp) 600dp ya zyada ho to device tablet hai -
    // this does not change with rotation, so it is reliable. the user
    // Tab A9+ portrait 1080x1728 par ~686dp smallest width deta hai.
    public boolean isTabletDevice() {
        try {
            Configuration c = getResources().getConfiguration();
            return c != null && c.smallestScreenWidthDp >= 600;
        } catch (Exception ignored) { return false; }
    }

    // ---------- reading the screen ----------

    public String readScreen() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        StringBuilder sb = new StringBuilder();
        CharSequence pkg = root.getPackageName();
        sb.append("App: ").append(pkg == null ? "unknown" : pkg).append("\n");
        lastLine = "";
        int[] count = {0};
        collect(root, sb, count, 0);
        String out = sb.toString().trim();
        // v1.38: tablet ki screen par phone se dugna text hota hai (IG
        // do-pane, CapCut tools) - wahan limit 7500 rakho taaki NOVA
        // aadhi screen dekh kar galat tap na kare. Phone par 3800 hi.
        int limit = isTabletDevice() ? 9000 : 5200; // v3.24: markers ke saath zyada screen
        if (out.length() > limit) out = out.substring(0, limit) + "\n...(more on screen)";
        return out;
    }

    // v2.4: the text lines of ONE specific window's root, normalised
    // exactly like readScreen() output (the "  [tap]" marker stripped,
    // lines trimmed, empties dropped, consecutive duplicates already
    // collapsed by collect()). The native live-chat watcher reads the
    // CHAT APP's window with this - even while the keyboard or a
    // system dialog sits on top of it - instead of whichever window
    // happens to be "active" for the whole display.
    public java.util.List<String> collectLines(AccessibilityNodeInfo root) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (root == null) return out;
        StringBuilder sb = new StringBuilder();
        lastLine = "";
        int[] count = {0};
        collect(root, sb, count, 0);
        for (String raw : sb.toString().split("\n")) {
            String l = raw.replaceAll("\\s*\\[tap\\]\\s*$", "").trim();
            if (!l.isEmpty()) out.add(l);
        }
        return out;
    }

    private String nodeText(AccessibilityNodeInfo node) {
        CharSequence t = node.getText();
        if (t == null || t.toString().trim().isEmpty()) t = node.getContentDescription();
        if (t == null) return "";
        return t.toString().trim().replace('\n', ' ');
    }

    // v3.24 PAKKA CONTROL: read_screen ab sirf label nahi deta -
    // [tap]/[edit]/[focused]/[off] markers, hint text, view-id ka
    // aakhri hissa aur @x,y percent position bhi, taaki model
    // Play Store / Samsung Notes jaisi complicated screen par bhi
    // sahi element chune aur position fallback turant mile.
    private java.util.HashSet<String> collectSeen;
    private void collect(AccessibilityNodeInfo node, StringBuilder sb, int[] count, int depth) {
        if (node == null || count[0] > 700 || depth > 30) return;
        count[0]++;
        if (depth == 0) collectSeen = new java.util.HashSet<>();
        String line = nodeText(node);
        String hint = hintOf(node);
        boolean editable = false, clickable = false, focused = false, enabled = true;
        try { editable = node.isEditable(); } catch (Exception ignored) { }
        try { clickable = node.isClickable(); } catch (Exception ignored) { }
        try { focused = node.isFocused(); } catch (Exception ignored) { }
        try { enabled = node.isEnabled(); } catch (Exception ignored) { }
        if (line.isEmpty() && !hint.isEmpty()) line = "(hint: " + hint + ")";
        if (!line.isEmpty() || editable || clickable) {
            StringBuilder m = new StringBuilder(line.isEmpty() ? "(no label)" : line);
            if (clickable) m.append("  [tap]");
            if (editable) m.append("  [edit]");
            if (focused) m.append("  [focused]");
            if (!enabled) m.append("  [off]");
            if (clickable || editable) {
                Rect b = boundsOf(node);
                DisplayMetrics dm = getResources().getDisplayMetrics();
                if (b.width() > 0 && dm.widthPixels > 0) {
                    m.append(" @").append(Math.round(100f * b.centerX() / dm.widthPixels))
                     .append(",").append(Math.round(100f * b.centerY() / dm.heightPixels));
                }
                String id = idSuffix(node);
                if (!id.isEmpty() && id.length() <= 36) m.append(" #").append(id);
            }
            String marked = m.toString();
            if (collectSeen == null || collectSeen.add(marked)) {
                sb.append(marked).append('\n');
                lastLine = marked;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collect(node.getChild(i), sb, count, depth + 1);
        }
    }


    // ===== v3.24 PAKKA ELEMENT ENGINE (user order 2026-12-20) =====
    // Shikayat: Play Store 'Install' button aur Samsung Notes text
    // field verify/control nahi ho rahe the, accuracy kam thi.
    // Asal wajah: purana findNode pehla "contains" hit le leta tha -
    // 'Install' kisi description ke beech me bhi mil jata tha, asli
    // button baad me hota tha. Ab har candidate ko score milta hai:
    // exact text > shuruaat > pura shabd > contains; content-desc,
    // hint aur view-id bhi; clickable/enabled/visible ko bonus,
    // disabled/invisible/bahut bade card ko penalty. Saari windows
    // dekhi jati hain (dialog/keyboard ke peeche wala element bhi).
    static String normText(String t) {
        if (t == null) return "";
        return t.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N} ]+", " ")
                .replaceAll("\\s+", " ").trim();
    }
    private String hintOf(AccessibilityNodeInfo node) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                CharSequence h = node.getHintText();
                if (h != null) return h.toString().trim();
            }
        } catch (Exception ignored) { }
        return "";
    }
    private String idSuffix(AccessibilityNodeInfo node) {
        try {
            String id = node.getViewIdResourceName();
            if (id == null) return "";
            int slash = id.lastIndexOf('/');
            return (slash >= 0 ? id.substring(slash + 1) : id).trim();
        } catch (Exception ignored) { return ""; }
    }
    private java.util.List<AccessibilityNodeInfo> allRoots() {
        java.util.List<AccessibilityNodeInfo> roots = new java.util.ArrayList<>();
        AccessibilityNodeInfo active = null;
        try { active = getRootInActiveWindow(); } catch (Exception ignored) { }
        if (active != null) roots.add(active);
        try {
            java.util.List<android.view.accessibility.AccessibilityWindowInfo> wins = getWindows();
            if (wins != null) for (android.view.accessibility.AccessibilityWindowInfo w : wins) {
                try {
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r != null && r != active) roots.add(r);
                } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
        return roots;
    }
    static int matchScore(String field, String q, int exact, int starts, int word, int contains) {
        String f = normText(field);
        if (f.isEmpty() || q.isEmpty()) return 0;
        if (f.equals(q)) return exact;
        if (f.startsWith(q + " ")) return starts;
        if ((" " + f + " ").contains(" " + q + " ")) return word;
        // v3.24 guard: 'install' ka match 'uninstall'/'reinstall' ke
        // beech me kabhi nahi - match shabd ki shuruaat par hi ho.
        int idx = f.indexOf(q);
        while (idx >= 0) {
            if (idx == 0 || f.charAt(idx - 1) == ' ') return contains;
            idx = f.indexOf(q, idx + 1);
        }
        return 0;
    }
    private static class Cand {
        AccessibilityNodeInfo node; int score; Rect bounds; String label;
    }
    private void collectCands(AccessibilityNodeInfo node, String q,
                              java.util.List<Cand> out, int[] count, int depth) {
        if (node == null || count[0] > 900 || depth > 30) return;
        count[0]++;
        try {
            String text = "", desc = "";
            CharSequence t = node.getText();
            if (t != null) text = t.toString();
            CharSequence d = node.getContentDescription();
            if (d != null) desc = d.toString();
            int sc = Math.max(matchScore(text, q, 100, 82, 68, 42),
                     Math.max(matchScore(desc, q, 96, 78, 64, 40),
                     Math.max(matchScore(hintOf(node), q, 74, 60, 50, 30),
                              matchScore(idSuffix(node).replace('_', ' '), q, 88, 70, 62, 38))));
            if (sc > 0) {
                Rect b = boundsOf(node);
                DisplayMetrics dm = getResources().getDisplayMetrics();
                if (node.isClickable()) sc += 26;
                else {
                    AccessibilityNodeInfo par = node.getParent();
                    int hops = 0;
                    while (par != null && hops++ < 4) {
                        if (par.isClickable()) { sc += 16; break; }
                        par = par.getParent();
                    }
                }
                if (node.isEnabled()) sc += 10; else sc -= 70;
                if (node.isVisibleToUser()) sc += 10; else sc -= 90;
                if (b.width() > 0 && b.height() > 0) {
                    sc += 8;
                    float area = (float) b.width() * b.height()
                            / Math.max(1f, (float) dm.widthPixels * dm.heightPixels);
                    if (area > 0.55f) sc -= 38;          // pura card, button nahi
                    if (b.height() < dp(18)) sc -= 12;   // bahut patli line
                } else sc -= 25;
                if (node.isEditable()) sc += 6;
                Cand c = new Cand();
                c.node = node; c.score = sc; c.bounds = b;
                c.label = !text.trim().isEmpty() ? text.trim()
                        : (!desc.trim().isEmpty() ? desc.trim() : hintOf(node));
                out.add(c);
            }
        } catch (Exception ignored) { }
        for (int i = 0; i < node.getChildCount(); i++)
            collectCands(node.getChild(i), q, out, count, depth + 1);
    }
    private java.util.List<Cand> findCandidates(String query) {
        String q = normText(query);
        java.util.List<Cand> all = new java.util.ArrayList<>();
        if (q.isEmpty()) return all;
        for (AccessibilityNodeInfo root : allRoots()) {
            int[] count = {0};
            collectCands(root, q, all, count, 0);
        }
        java.util.Collections.sort(all, (a, b) -> b.score - a.score);
        // Ek hi button do windows me dikhe to ek hi rakho (bounds dedup)
        java.util.List<Cand> dedup = new java.util.ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (Cand c : all) {
            String key = (c.bounds.centerX() / 12) + ":" + (c.bounds.centerY() / 12)
                    + ":" + normText(c.label);
            if (seen.add(key)) dedup.add(c);
        }
        return dedup;
    }
    // Screen ka signature: package + saare label + focus/checked/
    // enabled haal. Tap ke baad ye badla = asar verify.
    private String screenSignature() {
        StringBuilder sb = new StringBuilder();
        for (AccessibilityNodeInfo root : allRoots()) {
            try { sb.append(root.getPackageName()).append('|'); } catch (Exception ignored) { }
            int[] count = {0};
            sigWalk(root, sb, count, 0);
        }
        return sb.toString();
    }
    private void sigWalk(AccessibilityNodeInfo node, StringBuilder sb, int[] count, int depth) {
        if (node == null || count[0] > 600 || depth > 28) return;
        count[0]++;
        try {
            String line = nodeText(node);
            if (!line.isEmpty()) sb.append(line).append(';');
            if (node.isFocused()) sb.append("[F]");
            if (node.isChecked()) sb.append("[C]");
            if (node.isSelected()) sb.append("[S]");
            if (!node.isEnabled() && node.isClickable()) sb.append("[off]");
        } catch (Exception ignored) { }
        for (int i = 0; i < node.getChildCount(); i++)
            sigWalk(node.getChild(i), sb, count, depth + 1);
    }
    private boolean waitScreenChange(String before, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            try { Thread.sleep(120); } catch (InterruptedException ignored) { }
            if (!screenSignature().equals(before)) return true;
        }
        return false;
    }
    // Screen load hone ka pakka wait: fixed delay nahi - signature
    // do baar ek jaisa aaye tab screen stable. Timing issue khatm.
    public String waitForStable(int timeoutMs) {
        long end = System.currentTimeMillis() + Math.max(600, Math.min(20000, timeoutMs));
        String prev = screenSignature();
        while (System.currentTimeMillis() < end) {
            try { Thread.sleep(220); } catch (InterruptedException ignored) { }
            String now = screenSignature();
            if (now.equals(prev) && !now.isEmpty())
                return "Screen stable ho gayi - load pura, ab act kar sakte ho.";
            prev = now;
        }
        return "Screen abhi bhi badal rahi hai (loading chal raha hoga) - "
                + "wait_for_text se khaas cheez ka intezaar karo ya read_screen karo.";
    }
    private boolean gestureTapPx(int x, int y) {
        final java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(1);
        final boolean[] done = {false};
        Path p = new Path(); p.moveTo(x, y);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 90)).build();
        boolean sent = dispatchGesture(g, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gd) {
                done[0] = true; latch.countDown();
            }
            @Override public void onCancelled(GestureDescription gd) { latch.countDown(); }
        }, null);
        if (!sent) return false;
        try { latch.await(1200, java.util.concurrent.TimeUnit.MILLISECONDS); }
        catch (InterruptedException ignored) { }
        return done[0];
    }

    // ---------- tapping ----------

    // v2.8: the one node search tapText and pointOut share - the
    // system's own text search first, then the manual tree walk.
    private AccessibilityNodeInfo findNode(AccessibilityNodeInfo root, String query) {
        java.util.List<Cand> cands = findCandidates(query);
        return cands.isEmpty() ? null : cands.get(0).node;
    }

    private Rect boundsOf(AccessibilityNodeInfo node) {
        Rect b = new Rect();
        try { node.getBoundsInScreen(b); } catch (Exception ignored) { }
        return b;
    }

    // v3.24: tap ab VERIFIED hai aur raaste khud badalta hai -
    // (1) scored best element par ACTION_CLICK, screen badli to
    // pakka; (2) na badle to usi jagah asli gesture tap; (3) phir
    // bhi na ho to dusra candidate. Element na mile to 2 baar
    // scroll karke dhoondhta hai (Play Store Install neeche ho to).
    // user se kuch nahi puchhta.
    public String tapText(String query) {
        if (allRoots().isEmpty()) return "No screen content is available right now.";
        String qlow = query.toLowerCase(Locale.ROOT);
        if (qlow.contains("send") || query.contains("\u092d\u0947\u091c")) {
            String[] sendIds = {"com.whatsapp:id/send", "com.whatsapp.w4b:id/send"};
            for (String id : sendIds) {
                try {
                    AccessibilityNodeInfo root = getRootInActiveWindow();
                    if (root == null) break;
                    java.util.List<AccessibilityNodeInfo> byId =
                            root.findAccessibilityNodeInfosByViewId(id);
                    if (byId != null && !byId.isEmpty()) {
                        Rect sb = boundsOf(byId.get(0));
                        if (sb.width() > 0 && sb.height() > 0)
                            ringBeforeTap(sb.centerX(), sb.centerY(),
                                    Math.max(sb.width(), sb.height()) / 2 + dp(14));
                        String before = screenSignature();
                        if (byId.get(0).performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                            boolean changed = waitScreenChange(before, 1200);
                            return "Tapped the Send button."
                                    + (changed ? " Verified: screen badli."
                                               : " Screen par asar verify nahi hua - read_screen se check karo, again tap mat karo.");
                        }
                    }
                } catch (Exception ignored) { }
            }
        }
        java.util.List<Cand> cands = findCandidates(query);
        int scrolled = 0;
        while (cands.isEmpty() && scrolled < 2) {
            String beforeScroll = screenSignature();
            String sc = scrollNode("down");
            if (sc == null || !sc.startsWith("Scroll ho")) break;
            scrolled++;
            waitForStable(1800);
            if (screenSignature().equals(beforeScroll)) break;
            cands = findCandidates(query);
        }
        if (cands.isEmpty()) {
            return "Nothing matching '" + query + "' was found on this screen"
                    + (scrolled > 0 ? " (2 baar scroll karke bhi dhoondha)" : "")
                    + ". Read the screen first to see the exact labels.";
        }
        int tries = Math.min(2, cands.size());
        for (int i = 0; i < tries; i++) {
            Cand c = cands.get(i);
            if (i > 0 && c.score < 55) break;
            AccessibilityNodeInfo n = c.node;
            int hops = 0;
            while (n != null && !n.isClickable() && hops++ < 6) n = n.getParent();
            Rect b = n != null ? boundsOf(n) : c.bounds;
            if (b.width() <= 0 || b.height() <= 0) b = c.bounds;
            if (b.width() <= 0 || b.height() <= 0) continue;
            if (i == 0) ringBeforeTap(b.centerX(), b.centerY(),
                    Math.max(b.width(), b.height()) / 2 + dp(14));
            String before = screenSignature();
            boolean clicked = false;
            if (n != null && n.isClickable()) {
                try { clicked = n.performAction(AccessibilityNodeInfo.ACTION_CLICK); }
                catch (Exception ignored) { }
            }
            if (clicked && waitScreenChange(before, 1000)) {
                return "Tapped '" + query + "' (best match: '" + c.label
                        + "', score " + c.score + "). Verified: screen badli, asar dikha."
                        + (scrolled > 0 ? " Scroll karke mila tha." : "");
            }
            // Dusra raasta khud: asli ungli jaisa gesture usi jagah
            String before2 = screenSignature();
            if (gestureTapPx(b.centerX(), b.centerY())
                    && waitScreenChange(before2, 1000)) {
                return "Tapped '" + query + "' (best match: '" + c.label
                        + "', gesture route). Verified: screen badli, asar dikha."
                        + (scrolled > 0 ? " Scroll karke mila tha." : "");
            }
            // Field focus ho gaya ho to wahi asar hai (Samsung Notes)
            try {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                AccessibilityNodeInfo f = root == null ? null
                        : root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (f != null && c.node.isEditable())
                    return "Tapped '" + query + "'. Verified: text field focus ho gaya.";
            } catch (Exception ignored) { }
        }
        return "Tapped '" + query + "' lekin screen par asar verify nahi hua. "
                + "Tap gaya hai - again tap mat karo, pehle read_screen se dekho kya haal hai, "
                + "phir dusra raasta khud chuno.";
    }

    private AccessibilityNodeInfo findByText(AccessibilityNodeInfo node, String q, int depth) {
        if (node == null || depth > 30) return null;
        String t = nodeText(node).toLowerCase(Locale.ROOT);
        if (!t.isEmpty() && t.contains(q)) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo r = findByText(node.getChild(i), q, depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    public boolean tapAt(double xp, double yp) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float x = (float) (dm.widthPixels * xp / 100.0);
        float y = (float) (dm.heightPixels * yp / 100.0);
        // v2.8 POINT-OUT: the ring shows at the tap point first
        // (~600 ms), THEN the gesture goes through.
        ringBeforeTap(Math.round(x), Math.round(y), dp(48));
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 90))
                .build();
        return dispatchGesture(g, null, null);
    }

    // ---------- swiping / keys / typing ----------

    // v3.18 FULL POWER: long-press + drag, ek hi asli screen par
    // (koi chhupi dusri screen nahi - sab user ko dikhte hue hota hai)
    public boolean longPressAt(double xp, double yp) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float x = (float) (dm.widthPixels * xp / 100.0);
        float y = (float) (dm.heightPixels * yp / 100.0);
        ringBeforeTap(Math.round(x), Math.round(y), dp(56));
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 650))
                .build();
        return dispatchGesture(g, null, null);
    }

    public boolean dragCoords(double x1p, double y1p, double x2p, double y2p) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float x1 = (float) (dm.widthPixels * x1p / 100.0);
        float y1 = (float) (dm.heightPixels * y1p / 100.0);
        float x2 = (float) (dm.widthPixels * x2p / 100.0);
        float y2 = (float) (dm.heightPixels * y2p / 100.0);
        ringBeforeTap(Math.round(x1), Math.round(y1), dp(48));
        Path p = new Path();
        p.moveTo(x1, y1);
        // Halka curve, insaan jaisa drag
        p.quadTo((x1 + x2) / 2f, (y1 + y2) / 2f - dp(14), x2, y2);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 520))
                .build();
        return dispatchGesture(g, null, null);
    }

    // ===== v3.18 FULL POWER ADVANCED (ek asli screen) =====
    // Scrollable hisse ko seedha scroll (gesture se zyada pakka/tez)
    public String scrollNode(String direction) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return "Screen padh nahi paya.";
        boolean fwd = direction == null || !direction.toLowerCase(Locale.ROOT).contains("up")
                && !direction.toLowerCase(Locale.ROOT).contains("back");
        AccessibilityNodeInfo target = findScrollable(root, 0);
        if (target == null) return "Is screen par scroll hone wala hissa nahi mila.";
        int act = fwd ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                      : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
        boolean ok = false;
        try { ok = target.performAction(act); } catch (Exception ignored) { }
        return ok ? "Scroll ho gaya (" + (fwd ? "aage" : "peeche") + ")."
                  : "Scroll action nahi chala - swipe try karo.";
    }
    private AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo n, int depth) {
        AccessibilityNodeInfo[] best = {null};
        long[] bestArea = {-1};
        findScrollableWalk(n, depth, best, bestArea);
        return best[0];
    }
    private void findScrollableWalk(AccessibilityNodeInfo n, int depth,
                                    AccessibilityNodeInfo[] best, long[] bestArea) {
        if (n == null || depth > 24) return;
        try {
            if (n.isScrollable() && n.isVisibleToUser()) {
                Rect b = boundsOf(n);
                long area = (long) b.width() * b.height();
                if (area > bestArea[0]) { bestArea[0] = area; best[0] = n; }
            }
        } catch (Exception ignored) { }
        for (int i = 0; i < n.getChildCount(); i++)
            findScrollableWalk(n.getChild(i), depth + 1, best, bestArea);
    }

    // Focused field me seedha text set (character-by-character se tez)
    // v3.24: set_text_fast ab VERIFIED hai - focused field pehle,
    // warna sabse bada visible editable (Samsung Notes ka body);
    // SET_TEXT -> verify -> paste -> verify. Password field par kabhi nahi.
    public String setTextFast(String text) {
        if (allRoots().isEmpty()) return "Screen padh nahi paya.";
        AccessibilityNodeInfo f = bestEditable();
        if (f == null) return "Koi text field nahi mila - pehle field par tap karo, phir set_text_fast ya type_text chalao.";
        try {
            if (f.isPassword())
                return "That looks like a password field, so I will not type there. Passwords, PINs and OTP codes are never typed by me.";
        } catch (Exception ignored) { }
        String want = text == null ? "" : text;
        try { f.performAction(AccessibilityNodeInfo.ACTION_CLICK); } catch (Exception ignored) { }
        try { f.performAction(AccessibilityNodeInfo.ACTION_FOCUS); } catch (Exception ignored) { }
        try { Thread.sleep(220); } catch (InterruptedException ignored) { }
        AccessibilityNodeInfo f2 = bestEditable();
        if (f2 != null) f = f2;
        if (setFieldText(f, want)) {
            try { Thread.sleep(180); } catch (InterruptedException ignored) { }
            String now = fieldText(f);
            if (now.equals(want) || (!want.isEmpty() && now.contains(want)))
                return "Text seedha set ho gaya. Verified: field me wahi text hai.";
        }
        // Dusra raasta khud: clipboard paste (Samsung Notes jaise editor)
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("jarvis", want));
                try { f.performAction(AccessibilityNodeInfo.ACTION_FOCUS); } catch (Exception ignored) { }
                if (f.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                    try { Thread.sleep(220); } catch (InterruptedException ignored) { }
                    String now = fieldText(f);
                    if (now.contains(want))
                        return "Text seedha set ho gaya (paste route). Verified: field me wahi text hai.";
                }
            }
        } catch (Exception ignored) { }
        return "Seedha set verify nahi hua - type_text chalao, wo character-by-character karke verify karega.";
    }
    // Sabse sahi editable: focused sabse upar, phir bada visible area
    private AccessibilityNodeInfo bestEditable() {
        AccessibilityNodeInfo[] best = {null};
        long[] bestScore = {-1};
        for (AccessibilityNodeInfo root : allRoots()) {
            try {
                AccessibilityNodeInfo f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (f != null && f.isEditable()) return f;
            } catch (Exception ignored) { }
            int[] count = {0};
            editableWalk(root, best, bestScore, count, 0);
        }
        return best[0];
    }
    private void editableWalk(AccessibilityNodeInfo n, AccessibilityNodeInfo[] best,
                              long[] bestScore, int[] count, int depth) {
        if (n == null || count[0] > 700 || depth > 28) return;
        count[0]++;
        try {
            if (n.isEditable() && n.isVisibleToUser() && n.isEnabled()) {
                Rect b = boundsOf(n);
                long score = (long) b.width() * b.height();
                if (n.isFocused()) score += 100000000L;
                if (score > bestScore[0]) { bestScore[0] = score; best[0] = n; }
            }
        } catch (Exception ignored) { }
        for (int i = 0; i < n.getChildCount(); i++)
            editableWalk(n.getChild(i), best, bestScore, count, depth + 1);
    }
    private AccessibilityNodeInfo findEditableDeep(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 24) return null;
        try { if (n.isEditable()) return n; } catch (Exception ignored) { }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo hit = findEditableDeep(n.getChild(i), depth + 1);
            if (hit != null) return hit;
        }
        return null;
    }

    public boolean doubleTapAt(double xp, double yp) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float x = (float) (dm.widthPixels * xp / 100.0);
        float y = (float) (dm.heightPixels * yp / 100.0);
        ringBeforeTap(Math.round(x), Math.round(y), dp(48));
        Path p = new Path(); p.moveTo(x, y);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 60))
                .addStroke(new GestureDescription.StrokeDescription(p, 140, 60))
                .build();
        return dispatchGesture(g, null, null);
    }

    // Do ungli pinch zoom (in = bada, out = chhota), asli screen par
    public boolean pinchAt(double xp, double yp, boolean zoomIn) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float cx = (float) (dm.widthPixels * xp / 100.0);
        float cy = (float) (dm.heightPixels * yp / 100.0);
        float near = dp(36), far = dp(150);
        float s = zoomIn ? near : far, e = zoomIn ? far : near;
        Path p1 = new Path(); p1.moveTo(cx - s, cy); p1.lineTo(cx - e, cy);
        Path p2 = new Path(); p2.moveTo(cx + s, cy); p2.lineTo(cx + e, cy);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p1, 0, 420))
                .addStroke(new GestureDescription.StrokeDescription(p2, 0, 420))
                .build();
        return dispatchGesture(g, null, null);
    }

    public String currentApp() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return "unknown";
        CharSequence pkg = root.getPackageName();
        return pkg == null ? "unknown" : pkg.toString();
    }

    // Text screen par aane ka intezaar (native poll, tez)
    // v3.24: "|" se kai cheezon me se koi ek (Install|Open|Cancel),
    // 150ms poll, scored match - loading ka pakka wait, guess nahi.
    public String waitForText(String query, int timeoutMs) {
        long end = System.currentTimeMillis() + Math.max(500, Math.min(20000, timeoutMs));
        String[] parts = (query == null ? "" : query).split("\\|");
        while (System.currentTimeMillis() < end) {
            for (String part : parts) {
                String p = part.trim();
                if (p.isEmpty()) continue;
                java.util.List<Cand> c = findCandidates(p);
                if (!c.isEmpty() && c.get(0).score >= 55)
                    return "Found: " + p;
            }
            try { Thread.sleep(150); } catch (InterruptedException ignored) { }
        }
        return "Nahi mila (" + (timeoutMs / 1000) + "s me): " + query
                + " - read_screen karke asal haal dekho, dusra raasta khud chuno.";
    }

    public boolean swipe(String direction) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float cx = dm.widthPixels / 2f, cy = dm.heightPixels / 2f;
        float x1 = cx, y1 = cy, x2 = cx, y2 = cy;
        String d = direction == null ? "" : direction.toLowerCase(Locale.ROOT);
        if (d.contains("up")) { y1 = cy + dm.heightPixels * 0.30f; y2 = cy - dm.heightPixels * 0.30f; }
        else if (d.contains("down")) { y1 = cy - dm.heightPixels * 0.30f; y2 = cy + dm.heightPixels * 0.30f; }
        else if (d.contains("left")) { x1 = cx + dm.widthPixels * 0.35f; x2 = cx - dm.widthPixels * 0.35f; }
        else if (d.contains("right")) { x1 = cx - dm.widthPixels * 0.35f; x2 = cx + dm.widthPixels * 0.35f; }
        else return false;
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 280))
                .build();
        return dispatchGesture(g, null, null);
    }

    public boolean pressKey(String key) {
        String k = key == null ? "" : key.toLowerCase(Locale.ROOT);
        int action;
        if (k.contains("back")) action = GLOBAL_ACTION_BACK;
        else if (k.contains("home")) action = GLOBAL_ACTION_HOME;
        else if (k.contains("recent")) action = GLOBAL_ACTION_RECENTS;
        else if (k.contains("notif")) action = GLOBAL_ACTION_NOTIFICATIONS;
        else if (k.contains("lock") && !k.contains("unlock")) {
            // Real LOCK action (GLOBAL_ACTION_LOCK_SCREEN, Android 9+).
            // On older Android, return false honestly instead of faking
            // success. "unlock" must never fall into the lock branch.
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P) return false;
            action = GLOBAL_ACTION_LOCK_SCREEN;
        }
        else return false;
        return performGlobalAction(action);
    }

    // ---------- v2.9.1: IME Enter (search submit) ----------
    // the user v2.9 live report: YouTube search field focus + fill ho
    // gaya, lekin search submit nahi hua - press_key "enter" kaam hi
    // nahi kiya. Wajah pakki hai: pressKey sirf GLOBAL actions bhejta
    // hai (back/home/...); Enter unme hai hi nahi. Aur Accessibility-
    // Service hardware key events bhej hi nahi sakti, aur keyboard ek
    // alag IME window hoti hai - isliye keyboard ke Enter/Search button
    // par gesture tap bhi aksar pass nahi hota. Sahi Android raasta:
    // focused editable node par ACTION_IME_ENTER (API 30+) perform
    // karna - ye field ke apne IME action (Search / Go / Done) ko
    // trigger karta hai, bilkul jaise asli keyboard ka button.
    // Return: apna imaandaar message (typeText ki tarah) - success
    // wala message IME_ENTER_OK se shuru hota hai, bridge usi se
    // ok/fail pehchanta hai.
    public static final String IME_ENTER_OK = "Search/Enter action bhej diya";

    public String imeEnter() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
            return "The Enter action needs Android 11 or newer on this phone, "
                    + "so the search could not be submitted this way.";
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            return "No screen is available right now, so the Enter action could not be sent.";
        }
        AccessibilityNodeInfo target = null;
        try { target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT); }
        catch (Exception ignored) { }
        if (target == null) target = findEditable(root, 0);
        if (target == null) {
            return "No text field is open on this screen, so there was nothing "
                    + "to submit. Tap the search field first, then send Enter.";
        }
        boolean ok = false;
        // ACTION_IME_ENTER is an AccessibilityAction (API 30+), not a
        // plain int constant - performAction takes its id.
        try { ok = target.performAction(
                AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId()); }
        catch (Exception ignored) { }
        if (ok) return IME_ENTER_OK + ": the field's own Search/Go action was triggered.";
        return "The field did not accept the Enter action. Read the screen and tap "
                + "the first suggestion under the field, or the on-screen search button.";
    }

    // ---------- v1.37 Human Typing helpers ----------

    private boolean setFieldText(AccessibilityNodeInfo node, String value) {
        Bundle b = new Bundle();
        b.putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        try { return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b); }
        catch (Exception ignored) { return false; }
    }

    private String fieldText(AccessibilityNodeInfo node) {
        try {
            CharSequence t = node.getText();
            return t == null ? "" : t.toString();
        } catch (Exception ignored) { return ""; }
    }

    private void typeSleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    public String typeText(String text) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return "No screen is available right now.";
        AccessibilityNodeInfo target = bestEditable();
        if (target == null) {
            // v3.24 Samsung Notes jaise custom editor: editable node
            // tree me nahi dikhta, lekin focused node par paste chal
            // sakta hai - khud try karo, user ko mat bulao.
            try {
                AccessibilityNodeInfo f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (f != null && text != null && !text.isEmpty() && !f.isPassword()) {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("jarvis", text));
                        if (f.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                            typeSleep(300);
                            if (screenSignature().toLowerCase(Locale.ROOT)
                                    .contains(text.substring(0, Math.min(20, text.length()))
                                            .toLowerCase(Locale.ROOT)))
                                return "Typed: " + text + " (paste route, verified on screen.)";
                        }
                    }
                }
            } catch (Exception ignored) { }
            return "No text field is open on this screen. Tap the field first, then ask me to type.";
        }
        // v1.31: many note editors (Notepad, Samsung Notes, Keep) refuse
        // ACTION_SET_TEXT unless the field is really focused first.
        // Click the field to place the cursor, take input focus, then
        // re-fetch the focused node before setting the text.
        try { target.performAction(AccessibilityNodeInfo.ACTION_CLICK); }
        catch (Exception ignored) { }
        try { target.performAction(AccessibilityNodeInfo.ACTION_FOCUS); }
        catch (Exception ignored) { }
        try {
            AccessibilityNodeInfo f2 = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (f2 != null) target = f2;
        } catch (Exception ignored) { }
        // Safety (pakka guardrail): password / PIN / OTP fields par typing
        // never - not via human typing, not via the fallback.
        try {
            if (target.isPassword()) {
                return "That looks like a password field, so I will not type there. Passwords, PINs and OTP codes are never typed by me.";
            }
        } catch (Exception ignored) { }
        if (text == null) text = "";
        String existing = fieldText(target);
        int totalCp = Character.codePointCount(text, 0, text.length());

        // ---- Human Typing: character by character, like a person typing
        // karta hai. Har step par field ka text thoda aur badha kar set
        // karte hain taaki screen par typing hoti hui dikhe. Unicode
        // suraksha: code point ke hisaab se badhao, taaki emoji ka
        // surrogate pair beech se na toote.
        // Delay: short text ~55ms per character, less for long text,
        // kul typing samay ~6-8 second se zyada na ho.
        long delay = totalCp <= 40 ? 55L
                : totalCp <= 120 ? 40L
                : totalCp <= 250 ? 25L : 12L;
        boolean grew = false;
        int noGrowSteps = 0;
        int typedCp = 0;
        try {
            for (int step = 1; step <= totalCp; step++) {
                int end = Character.offsetByCodePoints(text, 0, step);
                if (!setFieldText(target, existing + text.substring(0, end))) break;
                typedCp = step;
                String now = fieldText(target);
                // v3.24 BUG FIX: pehle yahan existing = now ho jata tha,
                // isliye har agla step purana text again jod deta tha
                // (Samsung Notes me text duplicate/gadbad). Base hamesha
                // asal purana text hi rahega.
                if (now.length() > existing.length()) {
                    grew = true;
                    noGrowSteps = 0;
                } else if (++noGrowSteps >= 3) {
                    break; // the field is not advancing - time for the fallback
                }
                if (step < totalCp) typeSleep(delay);
            }
        } catch (Exception ignored) { }

        String after = fieldText(target);
        if (grew && after.endsWith(text)) {
            return "Typed " + totalCp + " characters, verified on screen: " + text;
        }
        if (grew) {
            // The field's own changes (like auto-capitalise) can alter the text slightly
            // alag dikhe to jo asal me screen par hai wahi sach hai.
            return "Typed " + typedCp + " of " + totalCp
                    + " characters (the field now shows: " + after + ").";
        }

        // ---- Fallback (v1.31 wala): pehle ek saath pura SET_TEXT, phir
        // clipboard paste. Kuch apps beech-beech ke SET_TEXT rok dete
        // hain; wahan ye purana raasta hi kaam karta hai. Fallback chale
        // so it must be reported plainly, never hidden.
        if (setFieldText(target, existing + text)) {
            return "Typed: " + text
                    + " (Note: character-by-character typing did not work in this field, so the text was filled in all at once.)";
        }
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                if (fieldText(target).contains(text))
                    return "Typed: " + text + " (verified on screen.)";
                cm.setPrimaryClip(android.content.ClipData.newPlainText("jarvis", text));
                boolean pok = target.performAction(AccessibilityNodeInfo.ACTION_PASTE);
                if (pok) return "Typed: " + text
                        + " (Note: character-by-character typing did not work in this field, so the text was filled in all at once - via paste.)";
            }
        } catch (Exception ignored) { }
        return "The text could not be typed into that field. Tap the exact place in the field once, then ask me to type again.";
    }

    private AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 25) return null;
        if (node.isEditable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo r = findEditable(node.getChild(i), depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    // ---------- v2.8: POINT-OUT + DRAW ON SCREEN ----------
    // The GitHub Jarvis's signature, on the phone: before touching
    // anything, Jarvis SHOWS what he means - a glowing cyan ring
    // around the target. pointOut/drawOnScreen only ever SHOW; they
    // never tap. The ring is drawn by a full-screen overlay this
    // service owns (TYPE_ACCESSIBILITY_OVERLAY).

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // The overlay drawing itself: mode 0 = a glowing ring/circle at
    // (cx, cy) with radius r; mode 1 = a glowing arrow from (cx, cy)
    // to (x2, y2) with the arrowhead size in r. Cyan in three passes -
    // a wide soft glow, a mid band, a bright core line - so it reads
    // as light, not as a flat circle.
    private static class RingView extends View {
        final int mode;
        final float cx, cy, r, x2, y2;
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);

        RingView(android.content.Context ctx, int mode,
                 float cx, float cy, float r, float x2, float y2) {
            super(ctx);
            this.mode = mode; this.cx = cx; this.cy = cy; this.r = r;
            this.x2 = x2; this.y2 = y2;
            int cyan = Color.rgb(61, 224, 245);
            glow.setStyle(Paint.Style.STROKE); glow.setColor(cyan); glow.setAlpha(46);
            mid.setStyle(Paint.Style.STROKE); mid.setColor(cyan); mid.setAlpha(130);
            core.setStyle(Paint.Style.STROKE);
            core.setColor(Color.rgb(190, 246, 255)); core.setAlpha(255);
        }

        private void widths(float w) {
            glow.setStrokeWidth(w * 4.2f);
            mid.setStrokeWidth(w * 2.0f);
            core.setStrokeWidth(w);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (mode == 1) {
                widths(3.2f);
                drawArrow(canvas, glow); drawArrow(canvas, mid); drawArrow(canvas, core);
                widths(3.2f);
                canvas.drawCircle(cx, cy, r * 0.28f, glow);
                canvas.drawCircle(cx, cy, r * 0.28f, core);
            } else {
                widths(3.4f);
                canvas.drawCircle(cx, cy, r, glow);
                canvas.drawCircle(cx, cy, r, mid);
                canvas.drawCircle(cx, cy, r, core);
            }
        }

        private void drawArrow(Canvas canvas, Paint p) {
            canvas.drawLine(cx, cy, x2, y2, p);
            double ang = Math.atan2(y2 - cy, x2 - cx);
            double head = r;
            for (double s : new double[]{Math.PI * 0.82, -Math.PI * 0.82}) {
                float hx = (float) (x2 + head * Math.cos(ang + s));
                float hy = (float) (y2 + head * Math.sin(ang + s));
                canvas.drawLine(x2, y2, hx, hy, p);
            }
        }
    }

    private void removeOverlayNow() {
        if (overlayView != null && overlayWm != null) {
            try { overlayWm.removeView(overlayView); } catch (Exception ignored) { }
            overlayView = null;
        }
    }

    // Shows the overlay for `millis`, fading over the last ~250 ms.
    // Runs entirely on the main handler; safe to call from any thread.
    private void showOverlay(final RingView v, final long millis) {
        mainHandler.post(() -> {
            try {
                if (overlayWm == null) {
                    overlayWm = (WindowManager) getSystemService(WINDOW_SERVICE);
                }
                if (overlayWm == null) return;
                removeOverlayNow();
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.LEFT;
                overlayWm.addView(v, lp);
                overlayView = v;
                mainHandler.postDelayed(() -> {
                    try { v.animate().alpha(0f).setDuration(250).start(); }
                    catch (Exception ignored) { }
                }, Math.max(0, millis - 250));
                mainHandler.postDelayed(this::removeOverlayNow, millis + 60);
            } catch (Exception ignored) { }
        });
    }

    // The pre-tap ring: show it, and hold THIS (bridge) thread briefly
    // so the ring is really on screen before the tap lands.
    private void ringBeforeTap(int cx, int cy, int radiusPx) {
        showOverlay(new RingView(this, 0, cx, cy, radiusPx, 0, 0), 600);
        try { Thread.sleep(650); } catch (InterruptedException ignored) { }
    }

    // point_out tool: ring an element (by label) or a position,
    // ~2.5 s, WITHOUT tapping anything.
    public String pointOut(String text, double x, double y) {
        if (text != null && !text.trim().isEmpty()) {
            String q = text.trim();
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return "No screen content is available right now.";
            AccessibilityNodeInfo hit = findNode(root, q);
            if (hit == null) {
                return "Nothing matching '" + q + "' was found on this screen. "
                        + "Read the screen first to see the exact labels.";
            }
            Rect b = boundsOf(hit);
            if (b.width() <= 0 || b.height() <= 0) {
                return "'" + q + "' is on the screen but has no visible position to point at.";
            }
            showOverlay(new RingView(this, 0, b.centerX(), b.centerY(),
                    Math.max(b.width(), b.height()) / 2 + dp(14), 0, 0), 2500);
            return "Pointed at '" + q + "' - a glowing cyan ring is around it on the "
                    + "screen for a few seconds. Nothing was tapped.";
        }
        if (x >= 0 && y >= 0) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            int px = (int) (dm.widthPixels * x / 100.0);
            int py = (int) (dm.heightPixels * y / 100.0);
            showOverlay(new RingView(this, 0, px, py, dp(48), 0, 0), 2500);
            return "Pointed at that spot - a glowing cyan ring is showing on the "
                    + "screen for a few seconds. Nothing was tapped.";
        }
        return "Say what to point at - a label on the screen, or a position.";
    }

    // draw_on_screen tool: a circle (around an element or a position)
    // or an arrow from one place to another, ~3 s, then it clears
    // itself. Showing only - never a tap.
    public String drawOnScreen(String shape, String text,
                               double x, double y, double x2, double y2) {
        String s = shape == null ? "" : shape.toLowerCase(Locale.ROOT);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        if (s.contains("arrow")) {
            int sx, sy;
            if (text != null && !text.trim().isEmpty()) {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root == null) return "No screen content is available right now.";
                AccessibilityNodeInfo hit = findNode(root, text.trim());
                if (hit == null) {
                    return "Nothing matching '" + text.trim() + "' was found on this "
                            + "screen, so the arrow has no start. Read the screen first.";
                }
                Rect b = boundsOf(hit);
                sx = b.centerX(); sy = b.centerY();
            } else if (x >= 0 && y >= 0) {
                sx = (int) (dm.widthPixels * x / 100.0);
                sy = (int) (dm.heightPixels * y / 100.0);
            } else {
                return "For an arrow, give a start - a label on the screen or a "
                        + "position (x, y) - and an end position (x2, y2).";
            }
            if (x2 < 0 || y2 < 0) {
                return "For an arrow I also need the end position (x2 and y2, as "
                        + "percents of the screen).";
            }
            int ex = (int) (dm.widthPixels * x2 / 100.0);
            int ey = (int) (dm.heightPixels * y2 / 100.0);
            showOverlay(new RingView(this, 1, sx, sy, dp(26), ex, ey), 3000);
            return "Drew a glowing arrow on the screen for a few seconds. "
                    + "Nothing was tapped.";
        }
        // default: circle
        if (text != null && !text.trim().isEmpty()) {
            String q = text.trim();
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return "No screen content is available right now.";
            AccessibilityNodeInfo hit = findNode(root, q);
            if (hit == null) {
                return "Nothing matching '" + q + "' was found on this screen. "
                        + "Read the screen first to see the exact labels.";
            }
            Rect b = boundsOf(hit);
            if (b.width() <= 0 || b.height() <= 0) {
                return "'" + q + "' is on the screen but has no visible position to circle.";
            }
            showOverlay(new RingView(this, 0, b.centerX(), b.centerY(),
                    Math.max(b.width(), b.height()) / 2 + dp(14), 0, 0), 3000);
            return "Drew a glowing circle around '" + q + "' on the screen for a "
                    + "few seconds. Nothing was tapped.";
        }
        if (x >= 0 && y >= 0) {
            int px = (int) (dm.widthPixels * x / 100.0);
            int py = (int) (dm.heightPixels * y / 100.0);
            showOverlay(new RingView(this, 0, px, py, dp(48), 0, 0), 3000);
            return "Drew a glowing circle at that spot on the screen for a few "
                    + "seconds. Nothing was tapped.";
        }
        return "Say what to circle - a label on the screen, or a position.";
    }

    // ---------- v2.8: SEE SCREEN - the screenshot as DATA ----------
    // takeScreenshot() above saves a PNG to the gallery for user.
    // This one hands the photo itself back (scaled JPEG, Base64) so
    // the page can show it to Gemini vision and answer questions
    // about what the screen LOOKS like - read_screen's photo twin.
    public interface VisionCallback {
        void onVision(boolean ok, String payload);
    }

    public void takeScreenshotForVision(final VisionCallback cb) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
            cb.onVision(false, "Seeing the screen by photo needs Android 11 or newer on this phone.");
            return;
        }
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, getMainExecutor(),
                new TakeScreenshotCallback() {
                    @Override
                    public void onSuccess(ScreenshotResult result) {
                        android.graphics.Bitmap bmp = null;
                        try {
                            android.hardware.HardwareBuffer hb = result.getHardwareBuffer();
                            android.graphics.Bitmap wrapped =
                                    android.graphics.Bitmap.wrapHardwareBuffer(hb, result.getColorSpace());
                            if (wrapped != null) {
                                bmp = wrapped.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                                wrapped.recycle();
                            }
                            if (hb != null) hb.close();
                        } catch (Exception ignored) { }
                        if (bmp == null) { cb.onVision(false, "The screenshot came back empty."); return; }
                        try {
                            int w = bmp.getWidth(), h = bmp.getHeight();
                            int maxSide = Math.max(w, h);
                            android.graphics.Bitmap scaled = bmp;
                            if (maxSide > 1024) {
                                float f = 1024f / maxSide;
                                scaled = android.graphics.Bitmap.createScaledBitmap(
                                        bmp, Math.round(w * f), Math.round(h * f), true);
                            }
                            ByteArrayOutputStream baos = new ByteArrayOutputStream();
                            scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 72, baos);
                            if (scaled != bmp) scaled.recycle();
                            bmp.recycle();
                            cb.onVision(true, Base64.encodeToString(
                                    baos.toByteArray(), Base64.NO_WRAP));
                        } catch (Exception e) {
                            cb.onVision(false, "The screenshot was taken but could not be prepared: "
                                    + e.getClass().getSimpleName() + ".");
                        }
                    }

                    @Override
                    public void onFailure(int errorCode) {
                        cb.onVision(false, "The screenshot failed (system error " + errorCode
                                + "). The screen may be a secure one (banking or DRM), which Android never lets any app capture.");
                    }
                });
        } catch (Exception e) {
            cb.onVision(false, "The screenshot could not be started on this phone.");
        }
    }

    // ---------- v2.9: VISION GROUNDING - the screenshot WITH a grid ----------
    // The same photo as takeScreenshotForVision, but with a labelled
    // 10x10 percent grid drawn over it: vertical lines carry X
    // percents (0 = left edge, 100 = right edge) along the top,
    // horizontal lines carry Y percents (0 = top, 100 = bottom)
    // along the left. Gemini vision reads the target's position off
    // the grid, so Jarvis can find and tap things that have no
    // readable label (photos, icons, thumbnails, custom-drawn
    // buttons) - the PC Jarvis's grounding trick, on the phone.
    public void takeScreenshotForVisionGrid(final VisionCallback cb) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
            cb.onVision(false, "Finding things by photo needs Android 11 or newer on this phone.");
            return;
        }
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, getMainExecutor(),
                new TakeScreenshotCallback() {
                    @Override
                    public void onSuccess(ScreenshotResult result) {
                        android.graphics.Bitmap bmp = null;
                        try {
                            android.hardware.HardwareBuffer hb = result.getHardwareBuffer();
                            android.graphics.Bitmap wrapped =
                                    android.graphics.Bitmap.wrapHardwareBuffer(hb, result.getColorSpace());
                            if (wrapped != null) {
                                bmp = wrapped.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                                wrapped.recycle();
                            }
                            if (hb != null) hb.close();
                        } catch (Exception ignored) { }
                        if (bmp == null) { cb.onVision(false, "The screenshot came back empty."); return; }
                        try {
                            int w = bmp.getWidth(), h = bmp.getHeight();
                            int maxSide = Math.max(w, h);
                            android.graphics.Bitmap scaled = bmp;
                            if (maxSide > 1024) {
                                float f = 1024f / maxSide;
                                scaled = android.graphics.Bitmap.createScaledBitmap(
                                        bmp, Math.round(w * f), Math.round(h * f), true);
                            }
                            // The capture copy is immutable - the grid
                            // needs a mutable working copy to draw on.
                            android.graphics.Bitmap work =
                                    scaled.copy(android.graphics.Bitmap.Config.ARGB_8888, true);
                            if (scaled != bmp) scaled.recycle();
                            bmp.recycle();
                            if (work == null) {
                                cb.onVision(false, "The screenshot was taken but the grid could not be drawn on it.");
                                return;
                            }
                            drawVisionGrid(work);
                            ByteArrayOutputStream baos = new ByteArrayOutputStream();
                            work.compress(android.graphics.Bitmap.CompressFormat.JPEG, 72, baos);
                            work.recycle();
                            cb.onVision(true, Base64.encodeToString(
                                    baos.toByteArray(), Base64.NO_WRAP));
                        } catch (Exception e) {
                            cb.onVision(false, "The screenshot was taken but could not be prepared: "
                                    + e.getClass().getSimpleName() + ".");
                        }
                    }

                    @Override
                    public void onFailure(int errorCode) {
                        cb.onVision(false, "The screenshot failed (system error " + errorCode
                                + "). The screen may be a secure one (banking or DRM), which Android never lets any app capture.");
                    }
                });
        } catch (Exception e) {
            cb.onVision(false, "The screenshot could not be started on this phone.");
        }
    }

    // Draws the labelled percent grid over a mutable screenshot:
    // lines every 10% of width/height, numbers 0..100 - X labels
    // along the top edge, Y labels along the left edge.
    static void drawVisionGrid(android.graphics.Bitmap bmp) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        android.graphics.Canvas c = new android.graphics.Canvas(bmp);
        android.graphics.Paint line = new android.graphics.Paint();
        line.setColor(android.graphics.Color.CYAN);
        line.setAlpha(140);
        line.setStrokeWidth(Math.max(2f, w / 360f));
        android.graphics.Paint text = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        text.setColor(android.graphics.Color.YELLOW);
        text.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        text.setTextSize(Math.max(18f, w / 26f));
        text.setShadowLayer(5f, 0f, 0f, android.graphics.Color.BLACK);
        float ts = text.getTextSize();
        for (int i = 0; i <= 10; i++) {
            float x = w * i / 10f, y = h * i / 10f;
            c.drawLine(x, 0, x, h, line);
            c.drawLine(0, y, w, y, line);
            String n = String.valueOf(i * 10);
            float tw = text.measureText(n);
            // X percent labels along the top (clamped inside the edge)
            c.drawText(n, Math.max(2f, Math.min(x + 4f, w - tw - 2f)), ts + 4f, text);
            // Y percent labels along the left (clamped inside the edge)
            c.drawText(n, 4f, Math.max(ts + 4f, Math.min(y + ts + 4f, h - 2f)), text);
        }
    }

    // ---------- Full Power grant check (pure) ----------
    // Is this service's component present in the Settings.Secure enabled
    // list? Two written forms count: "pkg/pkg.Class" and "pkg/.Class".
    public static boolean componentGranted(String list, boolean masterOn,
                                           String pkg, String cls) {
        if (!masterOn || list == null) return false;
        String shortCls = cls.startsWith(pkg) ? cls.substring(pkg.length()) : cls;
        for (String part : list.split(":")) {
            String p = part.trim();
            if (p.equals(pkg + "/" + cls) || p.equals(pkg + "/" + shortCls)) return true;
        }
        return false;
    }

    // ---------- Screenshot (AccessibilityService.takeScreenshot, API 30+) ----------
    public interface ShotCallback {
        void onShot(boolean ok, String message);
    }

    public void takeScreenshot(final ShotCallback cb) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) {
            cb.onShot(false, "Screenshots through Full Power need Android 11 or newer on this phone.");
            return;
        }
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, getMainExecutor(),
                new TakeScreenshotCallback() {
                    @Override
                    public void onSuccess(ScreenshotResult result) {
                        android.graphics.Bitmap bmp = null;
                        try {
                            android.hardware.HardwareBuffer hb = result.getHardwareBuffer();
                            android.graphics.Bitmap wrapped =
                                    android.graphics.Bitmap.wrapHardwareBuffer(hb, result.getColorSpace());
                            if (wrapped != null) {
                                bmp = wrapped.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                                wrapped.recycle();
                            }
                            if (hb != null) hb.close();
                        } catch (Exception ignored) { }
                        if (bmp == null) { cb.onShot(false, "The screenshot came back empty."); return; }
                        String name = "jarvis-" + System.currentTimeMillis() + ".png";
                        try {
                            android.content.ContentValues cv = new android.content.ContentValues();
                            cv.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name);
                            cv.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
                            cv.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                                    android.os.Environment.DIRECTORY_PICTURES + "/Jarvis");
                            android.net.Uri uri = getContentResolver().insert(
                                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                            if (uri == null) throw new IllegalStateException("insert failed");
                            java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                            if (os == null) throw new IllegalStateException("open failed");
                            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, os);
                            os.close();
                            bmp.recycle();
                            cb.onShot(true, "Screenshot saved to Pictures/Jarvis/" + name + ".");
                        } catch (Exception e) {
                            cb.onShot(false, "The screenshot was taken but could not be saved: "
                                    + e.getClass().getSimpleName() + ".");
                        }
                    }

                    @Override
                    public void onFailure(int errorCode) {
                        cb.onShot(false, "The screenshot failed (system error " + errorCode
                                + "). The screen may be a secure one (banking or DRM), which Android never lets any app capture.");
                    }
                });
        } catch (Exception e) {
            cb.onShot(false, "The screenshot could not be started on this phone.");
        }
    }
}
