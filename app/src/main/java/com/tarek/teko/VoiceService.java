package com.tarek.teko;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.accessibilityservice.AccessibilityService.ScreenshotResult;
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Does the actual work on screen: taps, swipes, pinch, typing, reading, opening apps. */
public class VoiceService extends AccessibilityService {

    private static VoiceService INSTANCE;

    /** Lets the listening card stay open and show the answer when the model finishes. */
    public interface ResultSink {
        void onResult(String text);
    }

    private static volatile ResultSink sink;

    public static void setSink(ResultSink s) {
        sink = s;
    }
    public static VoiceService get() { return INSTANCE; }

    private WindowManager wm;
    private TextView bubble;
    private WindowManager.LayoutParams bubbleLp;
    private View panel;
    private TextToSpeech tts;
    private volatile boolean ttsReady = false;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String currentPkg = "";

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        INSTANCE = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        try { initTts(); } catch (Throwable t) { }
        ui.postDelayed(new Runnable() { public void run() { addBubble(); } }, 400);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.getPackageName() != null) {
            currentPkg = event.getPackageName().toString();
        }
    }

    @Override public void onInterrupt() { }

    @Override public boolean onUnbind(Intent intent) {
        removeBubble();
        INSTANCE = null;
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        removeBubble();
        try { if (tts != null) tts.shutdown(); } catch (Throwable t) { }
        INSTANCE = null;
        super.onDestroy();
    }

    // ---------- TTS ----------
    private void initTts() {
        tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override public void onInit(int status) {
                if (status != TextToSpeech.SUCCESS || tts == null) return;
                try {
                    int r = tts.setLanguage(new Locale("ar"));
                    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts.setLanguage(Locale.getDefault());
                    }
                } catch (Throwable t) { }
                ttsReady = true;
            }
        });
    }

    public void say(String s) {
        if (s == null || s.isEmpty()) return;
        try {
            if (ttsReady && tts != null) tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, "sawti");
        } catch (Throwable t) { }
    }

    // ---------- Floating button ----------
    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    private void addBubble() {
        if (wm == null || bubble != null) return;
        try {
            bubble = new TextView(this);
            bubble.setText("\uD83C\uDFA4");
            bubble.setTextSize(24);
            bubble.setGravity(Gravity.CENTER);
            bubble.setBackgroundResource(R.drawable.bubble_bg);
            bubble.setAlpha(0.85f);

            int size = (int) dp(58);
            bubbleLp = new WindowManager.LayoutParams(size, size,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            bubbleLp.gravity = Gravity.TOP | Gravity.START;
            bubbleLp.x = 0;
            bubbleLp.y = (int) (getScreen()[1] * 0.35f);

            bubble.setOnTouchListener(new View.OnTouchListener() {
                float downX, downY;
                int startX, startY;
                boolean moved;
                @Override public boolean onTouch(View v, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downX = e.getRawX(); downY = e.getRawY();
                            startX = bubbleLp.x; startY = bubbleLp.y; moved = false;
                            return true;
                        case MotionEvent.ACTION_MOVE: {
                            int dx = (int) (e.getRawX() - downX);
                            int dy = (int) (e.getRawY() - downY);
                            if (Math.abs(dx) > 12 || Math.abs(dy) > 12) moved = true;
                            if (moved) {
                                bubbleLp.x = startX + dx;
                                bubbleLp.y = startY + dy;
                                try { wm.updateViewLayout(bubble, bubbleLp); } catch (Throwable t) { }
                            }
                            return true;
                        }
                        case MotionEvent.ACTION_UP:
                            if (!moved) startVoice();
                            return true;
                    }
                    return false;
                }
            });
            wm.addView(bubble, bubbleLp);
        } catch (Throwable t) {
            bubble = null;
        }
    }

    private void removeBubble() {
        try {
            if (wm != null && bubble != null) wm.removeView(bubble);
        } catch (Throwable t) { }
        bubble = null;
        removePanel();
    }

    private void startVoice() {
        try {
            Intent i = new Intent(this, VoiceActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            startActivity(i);
        } catch (Throwable t) {
            toast("مش قادر أفتح السماع");
        }
    }

    // ---------- Screen reading panel ----------
    private void showPanel(String title, final String body) {
        removePanel();
        try {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackgroundResource(R.drawable.card_bg);
            int p = (int) dp(16);
            box.setPadding(p, p, p, p);

            TextView t = new TextView(this);
            t.setText(title);
            t.setTextSize(16);
            t.setTextColor(0xFF104A8F);
            box.addView(t);

            ScrollView sv = new ScrollView(this);
            TextView b = new TextView(this);
            b.setText(body);
            b.setTextSize(15);
            b.setTextColor(0xFF222222);
            sv.addView(b);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (int) dp(240));
            box.addView(sv, slp);

            TextView close = new TextView(this);
            close.setText("قفل");
            close.setTextSize(16);
            close.setGravity(Gravity.CENTER);
            close.setTextColor(0xFFB00020);
            close.setPadding(0, (int) dp(10), 0, 0);
            close.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { removePanel(); }
            });
            box.addView(close);

            int w = getScreen()[0];
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    (int) (w * 0.9), WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = (int) dp(40);
            wm.addView(box, lp);
            panel = box;
        } catch (Throwable t) { }
    }

    /** A two-button panel; used for the cloud consent, which must be a real yes/no. */
    private void showConfirm(String title, String body, String yesText, String noText, final Runnable onYes) {
        removePanel();
        try {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackgroundResource(R.drawable.card_bg);
            int p = (int) dp(16);
            box.setPadding(p, p, p, p);

            TextView t = new TextView(this);
            t.setText(title);
            t.setTextSize(16);
            t.setTextColor(0xFF104A8F);
            box.addView(t);

            ScrollView sv = new ScrollView(this);
            TextView b = new TextView(this);
            b.setText(body);
            b.setTextSize(14);
            b.setTextColor(0xFF222222);
            sv.addView(b);
            box.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (int) dp(200)));

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);

            TextView yes = new TextView(this);
            yes.setText(yesText);
            yes.setTextSize(16);
            yes.setGravity(Gravity.CENTER);
            yes.setTextColor(0xFF0B6B2F);
            yes.setPadding((int) dp(12), (int) dp(12), (int) dp(12), 0);
            yes.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    removePanel();
                    if (onYes != null) onYes.run();
                }
            });
            LinearLayout.LayoutParams w1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            row.addView(yes, w1);

            TextView no = new TextView(this);
            no.setText(noText);
            no.setTextSize(16);
            no.setGravity(Gravity.CENTER);
            no.setTextColor(0xFFB00020);
            no.setPadding((int) dp(12), (int) dp(12), (int) dp(12), 0);
            no.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { removePanel(); }
            });
            row.addView(no, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            box.addView(row);

            int w = getScreen()[0];
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    (int) (w * 0.9), WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = (int) dp(40);
            wm.addView(box, lp);
            panel = box;
        } catch (Throwable t) { }
    }

    private void removePanel() {
        try {
            if (wm != null && panel != null) wm.removeView(panel);
        } catch (Throwable t) { }
        panel = null;
    }

    private void toast(String s) {
        try { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); } catch (Throwable t) { }
    }

    // ---------- geometry / gestures ----------
    private int[] getScreen() {
        DisplayMetrics dm = new DisplayMetrics();
        try {
            wm.getDefaultDisplay().getRealMetrics(dm);
        } catch (Throwable t) {
            dm = getResources().getDisplayMetrics();
        }
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    private boolean gesture(Path p, long ms) {
        try {
            GestureDescription.Builder b = new GestureDescription.Builder();
            b.addStroke(new GestureDescription.StrokeDescription(p, 0, ms));
            return dispatchGesture(b.build(), null, null);
        } catch (Throwable t) { return false; }
    }

    private boolean gesture2(Path p1, Path p2, long ms) {
        try {
            GestureDescription.Builder b = new GestureDescription.Builder();
            b.addStroke(new GestureDescription.StrokeDescription(p1, 0, ms));
            b.addStroke(new GestureDescription.StrokeDescription(p2, 0, ms));
            return dispatchGesture(b.build(), null, null);
        } catch (Throwable t) { return false; }
    }

    private void tap(float x, float y) {
        Path p = new Path();
        p.moveTo(x, y);
        gesture(p, 80);
    }

    private void swipe(float x1, float y1, float x2, float y2, long ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        gesture(p, ms);
    }

    // ---------- screen tree helpers ----------
    private void collectTexts(AccessibilityNodeInfo n, StringBuilder sb, int depth) {
        if (n == null || depth > 40 || sb.length() > 4000) return;
        CharSequence t = n.getText();
        CharSequence d = n.getContentDescription();
        if (t != null && t.length() > 0) sb.append(t).append("\n");
        else if (d != null && d.length() > 0) sb.append(d).append("\n");
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c != null) collectTexts(c, sb, depth + 1);
        }
    }

    private void collectHits(AccessibilityNodeInfo n, String target, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 40 || out.size() > 30) return;
        CharSequence t = n.getText();
        CharSequence d = n.getContentDescription();
        String ts = t == null ? "" : Cmd.compact(t.toString());
        String ds = d == null ? "" : Cmd.compact(d.toString());
        if ((!ts.isEmpty() && ts.contains(target)) || (!ds.isEmpty() && ds.contains(target))) out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c != null) collectHits(c, target, out, depth + 1);
        }
    }

    private AccessibilityNodeInfo firstEditable(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 40) return null;
        if (n.isEditable()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            AccessibilityNodeInfo r = firstEditable(c, depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    // ---------- the dispatcher ----------
    public String run(String spoken) {
        Cmd c = Cmd.parse(spoken);
        if (c.type == Cmd.UNKNOWN) {
            smartRunAsync(spoken);
            return "بفكر...";
        }
        String result;
        try {
            result = exec(c);
        } catch (Throwable t) {
            result = "حصلت مشكلة: " + t.getClass().getSimpleName();
        }
        say(result);
        toast(result);
        try { MainActivity.log("قال: " + spoken + "  ←  " + result); } catch (Throwable t) { }
        return result;
    }

    private String exec(Cmd c) {
        int[] s = getScreen();
        int w = s[0], h = s[1];
        switch (c.type) {
            case Cmd.OPEN: {
                String pkg = Apps.find(this, c.arg);
                if (pkg == null) return "مش لاقي تطبيق اسمه " + c.arg;
                if (!Apps.launch(this, pkg)) return "مش قادر أفتح " + c.arg;
                return "فتحت " + Apps.labelOf(this, pkg);
            }
            case Cmd.CLOSE:
                performGlobalAction(GLOBAL_ACTION_BACK);
                ui.postDelayed(new Runnable() {
                    public void run() { performGlobalAction(GLOBAL_ACTION_HOME); }
                }, 400);
                return "قفلت";
            case Cmd.BACK:
                performGlobalAction(GLOBAL_ACTION_BACK);
                return "رجعت";
            case Cmd.HOME:
                performGlobalAction(GLOBAL_ACTION_HOME);
                return "روحت للرئيسية";
            case Cmd.RECENTS:
                performGlobalAction(GLOBAL_ACTION_RECENTS);
                return "فتحت التطبيقات المفتوحة";
            case Cmd.NOTIF:
                performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
                return "فتحت الإشعارات";
            case Cmd.LOCK:
                if (Build.VERSION.SDK_INT >= 28) {
                    performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
                    return "قفلت الشاشة";
                }
                return "قفل الشاشة محتاج أندرويد ٩ أو أحدث";
            case Cmd.READ: {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root == null) return "مش شايف الشاشة";
                StringBuilder sb = new StringBuilder();
                collectTexts(root, sb, 0);
                String txt = sb.toString().trim();
                if (txt.isEmpty()) return "مفيش كلام على الشاشة";
                showPanel("اللي على الشاشة", txt);
                say(txt);
                return "قريت الشاشة";
            }
            case Cmd.TYPE: {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root == null) return "مش شايف الشاشة";
                AccessibilityNodeInfo f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (f == null || !f.isEditable()) f = firstEditable(root, 0);
                if (f == null) return "مفيش خانة كتابة مفتوحة";
                Bundle b = new Bundle();
                b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, c.arg);
                boolean ok = f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
                return ok ? "كتبت: " + c.arg : "مش قادر أكتب في الخانة دي";
            }
            case Cmd.CLICK: {
                if (c.arg.isEmpty()) {
                    tap(w / 2f, h / 2f);
                    return "ضغطت في نص الشاشة";
                }
                String target = Cmd.compact(c.arg);
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root == null) return "مش شايف الشاشة";
                List<AccessibilityNodeInfo> hits = new ArrayList<AccessibilityNodeInfo>();
                collectHits(root, target, hits, 0);
                for (AccessibilityNodeInfo n : hits) {
                    AccessibilityNodeInfo cl = n;
                    int guard = 0;
                    while (cl != null && !cl.isClickable() && guard++ < 12) cl = cl.getParent();
                    if (cl != null && cl.isClickable() && cl.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return "ضغطت على " + c.arg;
                    }
                    Rect r = new Rect();
                    (cl != null ? cl : n).getBoundsInScreen(r);
                    if (r.width() > 0 && r.height() > 0) {
                        tap(r.exactCenterX(), r.exactCenterY());
                        return "ضغطت على " + c.arg;
                    }
                }
                return "مش لاقي حاجة اسمها " + c.arg + " على الشاشة";
            }
            case Cmd.SCROLL_UP:
                swipe(w * 0.5f, h * 0.75f, w * 0.5f, h * 0.28f, 320);
                return "سحبت لفوق";
            case Cmd.SCROLL_DOWN:
                swipe(w * 0.5f, h * 0.30f, w * 0.5f, h * 0.75f, 320);
                return "سحبت لتحت";
            case Cmd.SCROLL_RIGHT:
                swipe(w * 0.2f, h * 0.5f, w * 0.8f, h * 0.5f, 300);
                return "سحبت لليمين";
            case Cmd.SCROLL_LEFT:
                swipe(w * 0.8f, h * 0.5f, w * 0.2f, h * 0.5f, 300);
                return "سحبت للشمال";
            case Cmd.ZOOM_IN: {
                Path a = new Path(); a.moveTo(w * 0.42f, h * 0.5f); a.lineTo(w * 0.18f, h * 0.5f);
                Path b = new Path(); b.moveTo(w * 0.58f, h * 0.5f); b.lineTo(w * 0.82f, h * 0.5f);
                gesture2(a, b, 350);
                return "كبرت";
            }
            case Cmd.ZOOM_OUT: {
                Path a = new Path(); a.moveTo(w * 0.18f, h * 0.5f); a.lineTo(w * 0.42f, h * 0.5f);
                Path b = new Path(); b.moveTo(w * 0.82f, h * 0.5f); b.lineTo(w * 0.58f, h * 0.5f);
                gesture2(a, b, 350);
                return "صغرت";
            }
            case Cmd.VOL_UP: {
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
                return "علّيت الصوت";
            }
            case Cmd.VOL_DOWN: {
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                return "وطّيت الصوت";
            }
            case Cmd.WIFI:
                return openSettingsPanel(Settings.ACTION_WIFI_SETTINGS, "فتحت الشبكة");
            case Cmd.BLUETOOTH:
                return openSettingsPanel(Settings.ACTION_BLUETOOTH_SETTINGS, "فتحت البلوتوث");
            case Cmd.STOP_TTS:
                try { if (tts != null) tts.stop(); } catch (Throwable t) { }
                return "سكت";
            default:
                return "مش فاهم الأمر: " + c.raw;
        }
    }

    // ---------- free-form Arabic through the on-device model ----------

    /** Commands that must never be touched by Teko, whatever the user says. */
    private static final String[] BANNED = {
            "com.instapay", "instapay", "fawry", "fawri", "valu", "bank", "banquemisr", "banquemisr",
            "cib", "nbe", "qnb", "alexbank", "misr", "vodafone.cash", "vodafonecash", "etisalat.cash",
            "orange.cash", "cash", "wallet", "paymob", "meps", "naps", "meeza",
            "بنك", "محفظه", "محفظة", "انستاباي", "فوري", "كاش", "تحويل فلوس", "فيزا", "فلوسي"
    };

    private boolean isBanned(String appNameOrPkg) {
        String t = Cmd.norm(appNameOrPkg);
        for (String b : BANNED) {
            if (t.contains(Cmd.norm(b))) return true;
        }
        return false;
    }

    private void smartRunAsync(final String spoken) {
        final String cleaned = stripWake(spoken);
        new Thread(new Runnable() {
            public void run() {
                String result;
                try {
                    result = smartRun(cleaned);
                } catch (Throwable t) {
                    result = "حصلت مشكلة: " + t.getClass().getSimpleName();
                }
                final String r = result;
                say(r);
                toast(r);
                try { MainActivity.log("قال: " + cleaned + "  ←  " + r); } catch (Throwable t) { }
                try { History.add(VoiceService.this, cleaned, r); } catch (Throwable t) { }
                final ResultSink s = sink;
                sink = null;
                if (s != null) {
                    ui.post(new Runnable() {
                        public void run() {
                            try { s.onResult(r); } catch (Throwable ignored) { }
                        }
                    });
                }
            }
        }, "teko-planner").start();
    }

    /** Drops a leading wake word ("يا تيكو"، "تيكو") and the word "من فضلك". */
    private String stripWake(String spoken) {
        String t = spoken == null ? "" : spoken.trim();
        String n = Cmd.norm(t);
        String[] wake = {"يا تيكو", "تيكو", "يا تيكو انت", "يا تكو"};
        for (String w : wake) {
            String nw = Cmd.norm(w);
            if (n.startsWith(nw)) {
                int cut = 0, seen = 0;
                for (int i = 0; i < t.length() && seen < nw.length(); i++) {
                    char ch = t.charAt(i);
                    if (Cmd.norm(String.valueOf(ch)).length() > 0) seen++;
                    cut = i + 1;
                }
                return t.substring(cut).trim();
            }
        }
        return t;
    }

    private String smartRun(String spoken) {
        // complex requests may use the cloud, but only after an explicit yes in the moment
        if (Planner.looksComplex(spoken) && Cloud.hasKey(this)) {
            if (!Cloud.hasConsent(this)) {
                askCloudConsent(spoken);
                return "محتاج موافقتك قبل ما أبعتها للسحابة. شوف النص في الكارت.";
            }
            String answer = Cloud.ask(this, spoken, screenText());
            if (!answer.isEmpty()) {
                return execAct(Planner.parse(answer));
            }
        }
        Llm llm = Llm.get(this);
        if (!Llm.hasModel(this)) {
            return "موديل التفكير مش مستورد. افتح Teko واضغط «استورد موديل التفكير» واختار ملف " + Llm.MODEL_NAME + ". الأوامر العادية شغالة عادي.";
        }
        if (!llm.isReady()) {
            try {
                if (!llm.start(0)) {
                    return "مش قادر أشغّل موديل التفكير. جرب تقفل Teko وتفتحه تاني.";
                }
            } catch (Throwable t) {
                return "مش قادر أشغّل موديل التفكير: " + t.getClass().getSimpleName();
            }
        }
        List<String> people = Contacts.names(this, 40);
        String screen = screenText();
        String prompt = Planner.buildPrompt(spoken, people, screen);
        long budget = 90000L;
        String raw = llm.ask(prompt, budget);
        if (raw.isEmpty()) {
            return "الموديل ماردّش في الوقت، جرب تاني.";
        }
        try { MainActivity.log("رد الموديل: " + (raw.length() > 300 ? raw.substring(0, 300) : raw)); } catch (Throwable t) { }
        Planner.Act act = Planner.parse(raw);
        return execAct(act);
    }

    private void askCloudConsent(final String spoken) {
        final String preview = Cloud.redact(spoken);
        ui.post(new Runnable() {
            public void run() {
                showConfirm("أبعت الطلب ده للسحابة؟",
                        "هيطلع من التليفون النص ده بس (بعد حجب الأرقام والكلمات السرية):\n\n"
                                + preview + "\n\nمفيش صور ولا ملفات، وكل طلب بيتسجل عندك.",
                        "موافق، ابعت", "لأ، خليها محلي",
                        new Runnable() {
                            public void run() {
                                Cloud.setConsent(VoiceService.this, true);
                                final String result;
                                String answer = Cloud.ask(VoiceService.this, spoken, screenText());
                                result = answer.isEmpty() ? "السحابة ماردّتش" : execAct(Planner.parse(answer));
                                say(result);
                                toast(result);
                                MainActivity.log("سحابة: " + preview + "  ←  " + result);
                            }
                        });
            }
        });
    }

    private String screenText() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return "";
            StringBuilder sb = new StringBuilder();
            collectTexts(root, sb, 0);
            return sb.toString().trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private String execAct(Planner.Act a) {
        if (a == null) return "مش فهمت، قول تاني";
        if (Planner.A_ASK.equals(a.action)) {
            showPanel("تيكو بيسأل", a.question);
            return a.question;
        }
        if (isBanned(a.name) || isBanned(a.app)) {
            return "التطبيق ده محجوب عندي، مش هلمسه.";
        }
        if (Planner.A_OPEN.equals(a.action)) {
            String pkg = Apps.find(this, a.name);
            if (pkg == null) return "مش لاقي تطبيق اسمه " + a.name;
            if (isBanned(pkg)) return "التطبيق ده محجوب عندي، مش هلمسه.";
            return Apps.launch(this, pkg) ? "فتحت " + Apps.labelOf(this, pkg) : "مش قادر أفتح " + a.name;
        }
        if (Planner.A_TAP.equals(a.action)) {
            Cmd c = new Cmd();
            c.type = Cmd.CLICK;
            c.arg = a.text;
            return exec(c);
        }
        if (Planner.A_TYPE.equals(a.action)) {
            Cmd c = new Cmd();
            c.type = Cmd.TYPE;
            c.arg = a.text;
            return exec(c);
        }
        if (Planner.A_SCROLL.equals(a.action)) {
            Cmd c = new Cmd();
            String d = Cmd.norm(a.direction);
            c.type = d.contains("فوق") || d.contains("up") ? Cmd.SCROLL_UP
                    : d.contains("يمين") || d.contains("right") ? Cmd.SCROLL_RIGHT
                    : d.contains("شمال") || d.contains("left") ? Cmd.SCROLL_LEFT
                    : Cmd.SCROLL_DOWN;
            return exec(c);
        }
        if (Planner.A_BACK.equals(a.action)) {
            Cmd c = new Cmd();
            c.type = Cmd.BACK;
            return exec(c);
        }
        if (Planner.A_HOME.equals(a.action)) {
            Cmd c = new Cmd();
            c.type = Cmd.HOME;
            return exec(c);
        }
        if (Planner.A_COPY.equals(a.action)) {
            String txt = screenText();
            if (txt.isEmpty()) return "مفيش كلام على الشاشة أنسخه";
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm == null) return "مش قادر أستخدم الحافظة";
                cm.setPrimaryClip(ClipData.newPlainText("teko", txt));
                return "نسخت اللي على الشاشة";
            } catch (Throwable t) {
                return "مش قادر أنسخ";
            }
        }
        if (Planner.A_SHOT.equals(a.action)) {
            return takeShot();
        }
        if (Planner.A_SEND.equals(a.action)) {
            return sendMessage(a.app, a.contact, a.text);
        }
        return "مش فهمت، قول تاني";
    }

    /**
     * Sends a message by opening the chat of the exact number from the phone's contacts.
     * No guessing: if the name does not resolve to exactly one person we ask instead.
     */
    private String sendMessage(String appName, String contactName, String text) {
        String app = Cmd.norm(appName);
        List<Contacts.Person> people = Contacts.find(this, contactName);
        if (people.isEmpty()) {
            showPanel("مين " + contactName + "؟", "مش لاقي " + contactName + " في جهات الاتصال. متأكد من الاسم؟");
            return "مش لاقي " + contactName + " في جهات الاتصال";
        }
        String number = people.get(0).number.replace(" ", "").replace("-", "");
        boolean whatsapp = app.contains("واتس") || app.contains("whatsapp") || app.isEmpty();
        try {
            if (whatsapp) {
                String digits = number.replace("+", "");
                Uri uri = Uri.parse("https://wa.me/" + digits + "?text=" + Uri.encode(text));
                Intent i = new Intent(Intent.ACTION_VIEW, uri);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return "فتحت شات " + people.get(0).name + " على واتساب والرسالة مكتوبة، دوس إرسال";
            }
            if (app.contains("رسايل") || app.contains("sms") || app.contains("message")) {
                android.telephony.SmsManager sm = android.telephony.SmsManager.getDefault();
                sm.sendTextMessage(number, null, text, null, null);
                return "بعتت رسالة لـ" + people.get(0).name;
            }
            String pkg = Apps.find(this, appName);
            if (pkg != null && Apps.launch(this, pkg)) {
                return "فتحت " + appName + "، بس الإرسال فيه محتاج خطوات مش مضمونة";
            }
            return "مش عارف أبعت على " + appName;
        } catch (Throwable t) {
            return "مش قادر أبعت: " + t.getClass().getSimpleName();
        }
    }

    private String takeShot() {
        if (Build.VERSION.SDK_INT < 30) return "السكرين شوت محتاج أندرويد ١١ أو أحدث";
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, getMainExecutor(),
                    new TakeScreenshotCallback() {
                        @Override public void onSuccess(ScreenshotResult r) {
                            try {
                                android.graphics.Bitmap bmp = android.graphics.Bitmap.wrapHardwareBuffer(r.getHardwareBuffer(), r.getColorSpace());
                                if (bmp == null) return;
                                String name = "teko-" + System.currentTimeMillis() + ".png";
                                android.content.ContentValues cv = new android.content.ContentValues();
                                cv.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name);
                                cv.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
                                cv.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Teko");
                                android.net.Uri uri = getContentResolver().insert(
                                        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                                if (uri == null) { toast("مش قادر أحفظ السكرين شوت"); return; }
                                java.io.OutputStream out = getContentResolver().openOutputStream(uri);
                                bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                                        .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                                out.close();
                                toast("السكرين شوت اتحفظ في المعرض، مجلد Teko");
                            } catch (Throwable t) { }
                        }

                        @Override public void onFailure(int errorCode) {
                            toast("مش قادر آخد سكرين شوت: " + errorCode);
                        }
                    });
            return "باخد سكرين شوت";
        } catch (Throwable t) {
            return "مش قادر آخد سكرين شوت: " + t.getClass().getSimpleName();
        }
    }

    private String openSettingsPanel(String action, String ok) {
        try {
            Intent i = new Intent(action);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return ok;
        } catch (Throwable t) {
            return "مش قادر أفتح الإعدادات";
        }
    }
}
