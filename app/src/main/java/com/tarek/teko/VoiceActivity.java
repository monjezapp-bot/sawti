package com.tarek.teko;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;

/** The listening card: shows what it heard and runs the command. */
public class VoiceActivity extends Activity implements RecognitionListener {

    private TextView heard, hint;
    private SpeechService speech;
    private Recognizer recognizer;
    private boolean done = false;
    private String last = "";
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        try {
            getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        } catch (Throwable t) { }
        setContentView(R.layout.voice);
        heard = (TextView) findViewById(R.id.heard);
        hint = (TextView) findViewById(R.id.hint);
        Button cancel = (Button) findViewById(R.id.cancel);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 7);
            return;
        }
        prepare();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code == 7) {
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) prepare();
            else {
                hint.setText("محتاج إذن الميكروفون. افتح التطبيق واسمح بيه.");
                h.postDelayed(new Runnable() { public void run() { finish(); } }, 2500);
            }
        }
    }

    private void prepare() {
        Model m = ModelHolder.get();
        if (m != null) { startListening(); return; }
        hint.setText("بجهز الموديل العربي... أول مرة بس");
        ModelHolder.ensure(this, new ModelHolder.Cb() {
            @Override public void onProgress(int pct) {
                runOnUiThread(new Runnable() {
                    @Override public void run() { hint.setText("بجهز الموديل العربي..."); }
                });
            }
            @Override public void onReady() {
                runOnUiThread(new Runnable() {
                    @Override public void run() { startListening(); }
                });
            }
            @Override public void onNeedSource() {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        hint.setText("الموديل العربي محتاج ينزل مرة واحدة. افتح Teko واضغط ٣.");
                        h.postDelayed(new Runnable() { public void run() { finish(); } }, 2500);
                    }
                });
            }
            @Override public void onError(String msg) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        hint.setText("الموديل مش جاهز: " + msg + " — افتح Teko وجهزه");
                        h.postDelayed(new Runnable() { public void run() { finish(); } }, 3000);
                    }
                });
            }
        });
    }

    private void startListening() {
        Model m = ModelHolder.get();
        if (m == null) { hint.setText("الموديل مش جاهز"); return; }
        try {
            recognizer = new Recognizer(m, 16000.0f);
            speech = new SpeechService(recognizer, 16000.0f);
            speech.startListening(this);
            hint.setText("اتكلم...");
            h.postDelayed(new Runnable() {
                @Override public void run() { if (!done) stopAudio(); }
            }, 12000);
        } catch (Throwable t) {
            hint.setText("مشكلة في تشغيل السماع: " + t.getMessage());
        }
    }

    private void stopAudio() {
        try { if (speech != null) speech.stop(); } catch (Throwable t) { }
    }

    private void release() {
        try { if (speech != null) speech.shutdown(); } catch (Throwable t) { }
        speech = null;
        try { if (recognizer != null) recognizer.close(); } catch (Throwable t) { }
        recognizer = null;
    }

    private static String textOf(String json) {
        if (json == null) return "";
        try {
            JSONObject o = new JSONObject(json);
            if (o.has("text")) return o.optString("text", "");
            if (o.has("partial")) return o.optString("partial", "");
        } catch (Throwable t) { }
        return "";
    }

    private void doIt(final String said) {
        if (done) return;
        done = true;
        release();
        VoiceService svc = VoiceService.get();
        String res;
        if (svc == null) {
            res = "خدمة التحكم مقفولة. افتح تطبيق صوتي وفعّل خدمة التحكم من إعدادات إمكانية الوصول.";
            hint.setText(res);
        } else {
            // the model may take many seconds: keep this card open and show the answer here
            VoiceService.setSink(new VoiceService.ResultSink() {
                @Override public void onResult(final String text) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isFinishing()) return;
                            hint.setText(text);
                            heard.setText(last);
                            h.postDelayed(new Runnable() { public void run() { finish(); } }, 3000);
                        }
                    });
                }
            });
            res = svc.run(said);
            hint.setText(res);
        }
        if (res != null && res.startsWith("بفكر")) {
            h.postDelayed(new Runnable() {
                @Override public void run() {
                    VoiceService.setSink(null);
                    if (!isFinishing()) finish();
                }
            }, 150000);
            return;
        }
        h.postDelayed(new Runnable() { public void run() { finish(); } }, 1400);
    }

    // ---- RecognitionListener ----
    @Override public void onPartialResult(String json) {
        final String t = textOf(json);
        if (!t.isEmpty()) runOnUiThread(new Runnable() {
            @Override public void run() { heard.setText(t); }
        });
    }

    @Override public void onResult(String json) {
        final String t = textOf(json);
        if (t.isEmpty()) return;
        last = t;
        runOnUiThread(new Runnable() {
            @Override public void run() { heard.setText(t); doIt(t); }
        });
    }

    @Override public void onFinalResult(String json) {
        String t = textOf(json);
        if (!t.isEmpty()) last = t;
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (done) return;
                if (!last.isEmpty()) { heard.setText(last); doIt(last); }
                else {
                    hint.setText("مسمعتش حاجة، جرب تاني");
                    h.postDelayed(new Runnable() { public void run() { finish(); } }, 1500);
                }
            }
        });
    }

    @Override public void onError(Exception e) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (done) return;
                if (!last.isEmpty()) doIt(last);
                else {
                    hint.setText("حصلت مشكلة في الميكروفون");
                    h.postDelayed(new Runnable() { public void run() { finish(); } }, 1500);
                }
            }
        });
    }

    @Override public void onTimeout() {
        if (!done) stopAudio();
    }

    @Override protected void onDestroy() {
        release();
        super.onDestroy();
    }
}
