package com.tarek.sawti;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import android.database.Cursor;
import android.provider.OpenableColumns;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.List;
import android.accessibilityservice.AccessibilityServiceInfo;

/** Setup screen: permissions, model, and a typed-command fallback. */
public class MainActivity extends Activity {

    private TextView status, log;
    private EditText input;
    private ProgressBar bar;
    private Button btnAcc, btnMic, btnModel, btnTest, btnRun, btnLlm, btnKey, btnLog, btnEngine;
    private static final int REQ_LLM = 4242;
    private static final StringBuilder LOG = new StringBuilder();

    public static void log(String s) {
        synchronized (LOG) {
            LOG.insert(0, s + "\n");
            if (LOG.length() > 6000) LOG.setLength(6000);
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.main);
        status = (TextView) findViewById(R.id.status);
        log = (TextView) findViewById(R.id.log);
        input = (EditText) findViewById(R.id.input);
        bar = (ProgressBar) findViewById(R.id.bar);
        btnAcc = (Button) findViewById(R.id.btnAcc);
        btnMic = (Button) findViewById(R.id.btnMic);
        btnModel = (Button) findViewById(R.id.btnModel);
        btnTest = (Button) findViewById(R.id.btnTest);
        btnRun = (Button) findViewById(R.id.btnRun);
        btnLlm = (Button) findViewById(R.id.btnLlm);
        btnLlm.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickLlm(); }
        });
        btnKey = (Button) findViewById(R.id.btnKey);
        btnKey.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { askKey(); }
        });
        btnEngine = (Button) findViewById(R.id.btnEngine);
        btnEngine.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { testEngine(); }
        });
        btnLog = (Button) findViewById(R.id.btnLog);
        btnLog.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showOutbox(); }
        });

        refreshLlmButton();
        refreshCloudButton();
        btnAcc.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); } catch (Throwable t) { }
            }
        });
        btnMic.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS}, 5);
                } else {
                    refresh();
                }
            }
        });
        btnModel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { prepModel(); }
        });
        btnTest.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(MainActivity.this, VoiceActivity.class)); }
        });
        btnRun.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runTyped(); }
        });
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
        if (log != null) log.setText(LOG.toString());
    }

    private boolean accOn() {
        try {
            AccessibilityManager am = (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
            List<AccessibilityServiceInfo> list = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
            for (AccessibilityServiceInfo i : list) {
                if (i.getId() != null && i.getId().contains(getPackageName())) return true;
            }
        } catch (Throwable t) { }
        return false;
    }

    private void refresh() {
        boolean a = accOn();
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean contacts = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
        boolean model = ModelHolder.ready();
        StringBuilder sb = new StringBuilder();
        sb.append(a ? "✔ خدمة التحكم شغالة" : "✘ خدمة التحكم مقفولة — اضغط ١").append("\n");
        sb.append(mic ? "✔ إذن الميكروفون تمام" : "✘ محتاج إذن الميكروفون — اضغط ٢").append("\n");
        sb.append(model ? "✔ الموديل العربي جاهز" : "✘ الموديل لسه مش متجهز — اضغط ٣").append("\n");
        sb.append(contacts ? "✔ جهات الاتصال مسموحة" : "✘ محتاج إذن جهات الاتصال (للإرسال بالاسم) — اضغط ٢").append("\n");
        sb.append(Llm.hasModel(this)
                ? "✔ موديل التفكير مستورد"
                : "✘ موديل التفكير مش مستورد — اضغط ٤ (الأوامر العادية شغالة من غيره)").append("\n");
        sb.append(Cloud.hasKey(this) ? "✔ مفتاح السحابة محفوظ" : "• السحابة مش مفعّلة (اختياري)").append("\n");
        sb.append("العربي أوفلاين، مفيش سيرفر.");
        status.setText(sb.toString());
        btnAcc.setEnabled(!a);
        btnMic.setEnabled(!mic);
        btnModel.setEnabled(!model);
        btnTest.setEnabled(a && mic && model);
        if (log != null) log.setText(LOG.toString());
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        refresh();
    }

    private void prepModel() {
        try {
            java.io.File d = getExternalFilesDir(null);
            long free = d == null ? -1 : d.getUsableSpace();
            if (free > 0 && free < 400L * 1024 * 1024) {
                status.setText("المساحة الفاضية " + (free / (1024 * 1024)) + " ميجا بس. الموديل محتاج حوالي ٣٠٠ ميجا. فضّي شوية وارجع.");
                return;
            }
        } catch (Throwable t) { }
        bar.setVisibility(View.VISIBLE);
        bar.setProgress(0);
        btnModel.setEnabled(false);
        btnModel.setText("بجهز...");
        ModelHolder.ensure(this, new ModelHolder.Cb() {
            @Override public void onProgress(final int pct) {
                runOnUiThread(new Runnable() { @Override public void run() { bar.setProgress(pct); } });
            }
            @Override public void onReady() {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        bar.setVisibility(View.GONE);
                        btnModel.setText("٣) جهّز الموديل العربي");
                        refresh();
                    }
                });
            }
            @Override public void onError(final String msg) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        bar.setVisibility(View.GONE);
                        btnModel.setText("٣) جهّز الموديل العربي");
                        btnModel.setEnabled(true);
                        status.setText("الموديل فشل: " + msg);
                    }
                });
            }
        });
    }

    private void runTyped() {
        String t = input.getText().toString().trim();
        if (t.isEmpty()) return;
        VoiceService svc = VoiceService.get();
        String res;
        if (svc == null) {
            Cmd c = Cmd.parse(t);
            res = "خدمة التحكم مقفولة — فعّلها الأول. (فهمت الأمر رقم " + c.type + ")";
        } else {
            res = svc.run(t);
        }
        log("كتب: " + t + "  ←  " + res);
        if (log != null) log.setText(LOG.toString());
    }

    // ---------- on-device thinking model ----------

    private void pickLlm() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_LLM);
        } catch (Throwable t) {
            status.setText("مش قادر أفتح مستكشف الملفات");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_LLM || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        final long size = sizeOf(uri);
        try {
            android.os.StatFs st = new android.os.StatFs(getFilesDir().getAbsolutePath());
            long free = st.getAvailableBytes();
            long need = (size > 0 ? size : 1200L * 1024 * 1024) + 300L * 1024 * 1024;
            if (free < need) {
                status.setText("المساحة مش كفاية: فاضي " + (free / (1024 * 1024)) + " ميجا، ومحتاج "
                        + (need / (1024 * 1024)) + " ميجا. فضّي شوية وجرب تاني.");
                return;
            }
        } catch (Throwable ignored) { }
        if (size > 0 && size < 300L * 1024 * 1024) {
            status.setText("الملف ده صغير أوي (" + (size / (1024 * 1024)) + " ميجا). ده مش ملف موديل.");
            return;
        }
        btnLlm.setEnabled(false);
        btnLlm.setText("بستورد...");
        new Thread(new Runnable() {
            public void run() {
                String msg;
                try {
                    File dir = new File(getFilesDir(), "models");
                    if (!dir.exists()) dir.mkdirs();
                    File out = new File(dir, Llm.MODEL_NAME);
                    File tmp = new File(dir, Llm.MODEL_NAME + ".part");
                    InputStream in = getContentResolver().openInputStream(uri);
                    FileOutputStream os = new FileOutputStream(tmp);
                    byte[] buf = new byte[256 * 1024];
                    long done = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        done += n;
                        if (size > 0) {
                            final int pct = (int) (done * 1000 / size);
                            runOnUiThread(new Runnable() {
                                public void run() { bar.setProgress(pct / 10); }
                            });
                        }
                    }
                    os.close();
                    in.close();
                    if (!tmp.renameTo(out)) {
                        msg = "مش قادر أحفظ الموديل";
                    } else {
                        msg = "الموديل جاهز: " + (out.length() / (1024 * 1024)) + " ميجا";
                    }
                } catch (Throwable t) {
                    msg = "الاستيراد فشل: " + t.getClass().getSimpleName();
                }
                final String m = msg;
                runOnUiThread(new Runnable() {
                    public void run() {
                        status.setText(m);
                        btnLlm.setEnabled(true);
                        refreshLlmButton();
                        refresh();
                    }
                });
            }
        }, "teko-import").start();
    }

    private long sizeOf(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null);
            if (c != null && c.moveToFirst()) return c.getLong(0);
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) { }
        }
        return -1;
    }

    private void refreshLlmButton() {
        if (btnLlm == null) return;
        if (Llm.hasModel(this)) {
            File f = Llm.modelFile(this);
            btnLlm.setText("٤) موديل التفكير جاهز (" + (f.length() / (1024 * 1024)) + " ميجا)");
        } else {
            btnLlm.setText("٤) استورد موديل التفكير (ملف gguf، مرة واحدة)");
        }
    }

    // ---------- cloud key and outbox ----------

    private void askKey() {
        final EditText e = new EditText(this);
        e.setHint("الصق مفتاح Gemini هنا");
        e.setTextSize(14);
        new android.app.AlertDialog.Builder(this)
                .setTitle("مفتاح السحابة")
                .setMessage("المفتاح بيتخزن جوه التطبيق بس، ومش بيتبعت لأي حد غير جوجل وقت الطلب.")
                .setView(e)
                .setPositiveButton("احفظ", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String k = e.getText().toString().trim();
                        if (!k.isEmpty()) Cloud.setKey(MainActivity.this, k);
                        refreshCloudButton();
                        status.setText(k.isEmpty() ? "مفيش مفتاح محفوظ" : "المفتاح اتحفظ");
                    }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void refreshCloudButton() {
        if (btnKey == null) return;
        btnKey.setText(Cloud.hasKey(this)
                ? "٥) مفتاح السحابة محفوظ ✓"
                : "٥) مفتاح السحابة (اختياري، للأوامر المعقدة)");
    }

    private void showOutbox() {
        String l = Cloud.readLog(this);
        if (l.isEmpty()) l = "مفيش أي حاجة طلعت برّه لحد دلوقتي.";
        status.setText(l.length() > 4000 ? l.substring(0, 4000) : l);
    }

    private void testEngine() {
        status.setText("بختبر المحرك... (بياخد شوية)");
        new Thread(new Runnable() {
            public void run() {
                final String r = Llm.get(MainActivity.this).selfTest();
                runOnUiThread(new Runnable() {
                    public void run() { status.setText(r); log(r); }
                });
            }
        }, "teko-selftest").start();
    }
}
