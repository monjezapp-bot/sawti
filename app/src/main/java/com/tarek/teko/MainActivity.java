package com.tarek.teko;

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
    private Button btnAcc, btnMic, btnModel, btnTest, btnRun, btnLlm, btnKey, btnLog, btnEngine, btnListen;
    private static final int REQ_LLM = 4242;
    private static final int REQ_AR_ZIP = 4343;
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
        // show what we already know before any live check, so the screen is never blank
        String cached = History.cachedStatus(this);
        if (!cached.isEmpty()) status.setText(cached);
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
        btnListen = (Button) findViewById(R.id.btnListen);
        btnListen.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleListen(); }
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
        autoStartListening();
        afterUpdate();
        autoFetchModel();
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
        boolean arOnDisk = ModelHolder.onDisk(this);
        StringBuilder sb = new StringBuilder();

        if (!a) {
            // one line, not a wall of red marks: the app still works without the service
            sb.append("Teko شغال. خدمة التحكم محتاجة تفعيل مرة واحدة (للضغط جوه التطبيقات وقراءة الشاشة).")
              .append("\nفتح التطبيقات والإعدادات والصوت شغالين من غيرها.");
            if (!mic) sb.append("\nومحتاج إذن الميكروفون كمان (اضغط ٢).");
        } else {
            sb.append("✔ خدمة التحكم شغالة").append("\n");
            sb.append(mic ? "✔ الميكروفون تمام" : "✘ محتاج إذن الميكروفون — اضغط ٢").append("\n");
            sb.append(arOnDisk ? "✔ الموديل العربي جاهز" : "• بنزّل الموديل العربي (مرة واحدة)").append("\n");
            sb.append(contacts ? "✔ جهات الاتصال مسموحة" : "• جهات الاتصال مش مسموحة (للإرسال بالاسم)").append("\n");
            sb.append(Llm.hasModel(this) ? "✔ موديل التفكير مستورد" : "• موديل التفكير مش مستورد — اضغط ٤").append("\n");
            sb.append(ListenService.isRunning() ? "✔ السماع الدايم شغال (قول «يا تيكو»)" : "• السماع الدايم بيجهز...").append("\n");
        }
        if (importNote != null && !importNote.isEmpty()) {
            sb.append("\n").append(importNote);
        }
        History.Entry lastCmd = History.last(this);
        if (lastCmd != null) {
            sb.append("\n").append(lastCmd.ok ? "آخر أمر: " : "آخر محاولة فشلت: ")
              .append(lastCmd.said).append(" — ").append(lastCmd.time)
              .append("\n").append(lastCmd.result);
        }
        status.setText(sb.toString());
        History.saveStatus(this, sb.toString());
        btnAcc.setEnabled(!a);
        btnMic.setEnabled(!mic);
        btnModel.setEnabled(!arOnDisk);
        btnTest.setEnabled(mic && model);
        if (log != null) {
            String hist = History.asText(this, 12);
            log.setText(hist.isEmpty() ? LOG.toString() : hist + "\n" + LOG.toString());
        }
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
            @Override public void onNeedSource() {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        bar.setVisibility(View.GONE);
                        btnModel.setEnabled(true);
                        btnModel.setText("٣) نزّل الموديل العربي");
                        askModelSource();
                    }
                });
            }
            @Override public void onError(final String msg) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        bar.setVisibility(View.GONE);
                        btnModel.setText("٣) نزّل الموديل العربي");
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
        String res = Runner.run(this, t);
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

    // ---------- model import (survives screen changes, always reports back) ----------

    private static volatile String importNote = "";
    private static volatile boolean importing = false;

    private void setImportNote(String s) {
        importNote = s;
        runOnUiThread(new Runnable() {
            public void run() { refresh(); }
        });
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_AR_ZIP) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                final Uri zipUri = data.getData();
                status.setText("بستورد ملف الموديل...");
                bar.setVisibility(View.VISIBLE);
                new Thread(new Runnable() {
                    public void run() {
                        ModelFetch.importFromUri(MainActivity.this, zipUri, new ModelFetch.Cb() {
                            @Override public void onProgress(final int stage, final int pct, final String note) {
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        bar.setProgress(pct);
                                        status.setText("استيراد: " + pct + "% " + note);
                                    }
                                });
                            }
                            @Override public void onDone() {
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        bar.setVisibility(View.GONE);
                                        status.setText("الموديل العربي اتحط من الملف.");
                                        prepModel();
                                    }
                                });
                            }
                            @Override public void onError(final String msg) {
                                runOnUiThread(new Runnable() {
                                    public void run() {
                                        bar.setVisibility(View.GONE);
                                        status.setText("استيراد الموديل فشل: " + msg);
                                    }
                                });
                            }
                        });
                    }
                }, "teko-ar-import").start();
            }
            return;
        }
        if (req != REQ_LLM || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        final long size = sizeOf(uri);

        if (size > 0 && size < 300L * 1024 * 1024) {
            setImportNote("الملف ده صغير أوي (" + (size / (1024 * 1024)) + " ميجا). ده مش ملف موديل.");
            return;
        }
        long free = 0;
        try {
            android.os.StatFs st = new android.os.StatFs(getFilesDir().getAbsolutePath());
            free = st.getAvailableBytes();
        } catch (Throwable ignored) { }
        long need = (size > 0 ? size : 1200L * 1024 * 1024) + 300L * 1024 * 1024;
        if (free > 0 && free < need) {
            setImportNote("المساحة مش كفاية: فاضي " + (free / (1024 * 1024)) + " ميجا، ومحتاج "
                    + (need / (1024 * 1024)) + " ميجا.");
            return;
        }

        importing = true;
        setImportNote("بستورد الموديل... ٠%");
        new Thread(new Runnable() {
            public void run() {
                File dir = new File(getFilesDir(), "models");
                File out = new File(dir, Llm.MODEL_NAME);
                File tmp = new File(dir, Llm.MODEL_NAME + ".part");
                try {
                    if (!dir.exists() && !dir.mkdirs()) {
                        setImportNote("مش قادر أعمل مجلد الموديل: " + dir.getAbsolutePath());
                        importing = false;
                        return;
                    }
                    InputStream in = getContentResolver().openInputStream(uri);
                    if (in == null) {
                        setImportNote("مش قادر أقرا الملف المختار");
                        importing = false;
                        return;
                    }
                    FileOutputStream os = new FileOutputStream(tmp);
                    byte[] buf = new byte[512 * 1024];
                    long done = 0;
                    int n;
                    int lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        done += n;
                        int pct = size > 0 ? (int) (done * 100 / size) : -1;
                        if (pct != lastPct) {
                            lastPct = pct;
                            final int p = pct;
                            final long d = done;
                            runOnUiThread(new Runnable() {
                                public void run() {
                                    bar.setProgress(p < 0 ? 0 : p);
                                    status.setText("بستورد الموديل... " + (d / (1024 * 1024)) + " ميجا"
                                            + (p >= 0 ? " (" + p + "%)" : ""));
                                }
                            });
                        }
                    }
                    os.flush();
                    os.close();
                    in.close();

                    // a gguf file starts with the four bytes "GGUF"
                    if (!isGguf(tmp)) {
                        tmp.delete();
                        setImportNote("الملف ده مش موديل gguf سليم (البصمة غلط). نزّله تاني من اللينك.");
                        importing = false;
                        return;
                    }
                    if (out.exists()) out.delete();
                    if (!tmp.renameTo(out)) {
                        setImportNote("نقل الملف فشل. الملف اتنزل في: " + tmp.getAbsolutePath());
                        importing = false;
                        return;
                    }
                    long got = out.length();
                    setImportNote("الموديل جاهز: " + (got / (1024 * 1024)) + " ميجا في " + out.getAbsolutePath());
                } catch (Throwable t) {
                    setImportNote("الاستيراد وقف: " + t.getClass().getSimpleName() + " " + t.getMessage()
                            + ". الملف الناقص في: " + tmp.getAbsolutePath());
                }
                importing = false;
            }
        }, "teko-import").start();
    }

    private boolean isGguf(File f) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] head = new byte[4];
            int r = in.read(head);
            in.close();
            return r == 4 && head[0] == 'G' && head[1] == 'G' && head[2] == 'U' && head[3] == 'F';
        } catch (Throwable t) {
            return false;
        }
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

    // ---------- Arabic speech model: download once, or import a zip ----------

    private void askModelSource() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("الموديل العربي مش متجهز")
                .setMessage("الموديل محتاج ينزل مرة واحدة (١٠٤ ميجا) ويفك (٣٠٠ ميجا). بعد كده كل حاجة أوفلاين.\n\n"
                        + "لو نزّلته بنفسك، اختار الاستيراد وحدد ملف الـzip من التنزيلات.")
                .setPositiveButton("نزّله دلوقتي", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) { startModelDownload(); }
                })
                .setNeutralButton("استيراد من التنزيلات", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) { pickArZip(); }
                })
                .setNegativeButton("بعدين", null)
                .show();
    }

    private void pickArZip() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_AR_ZIP);
        } catch (Throwable t) {
            status.setText("مش قادر أفتح مستكشف الملفات");
        }
    }

    private void startModelDownload() {
        long free = 0;
        try {
            android.os.StatFs st = new android.os.StatFs(getFilesDir().getAbsolutePath());
            free = st.getAvailableBytes();
        } catch (Throwable ignored) { }
        if (free > 0 && free < 420L * 1024 * 1024) {
            status.setText("المساحة مش كفاية: فاضي " + (free / (1024 * 1024)) + " ميجا، ومحتاج ٤٢٠ ميجا على الأقل.");
            return;
        }
        bar.setVisibility(View.VISIBLE);
        bar.setProgress(0);
        btnModel.setEnabled(false);
        btnModel.setText("بنزّل...");
        new Thread(new Runnable() {
            public void run() {
                ModelFetch.download(MainActivity.this, new ModelFetch.Cb() {
                    @Override public void onProgress(final int stage, final int pct, final String note) {
                        runOnUiThread(new Runnable() {
                            public void run() {
                                bar.setProgress(pct);
                                btnModel.setText(stage == 0 ? "بنزّل... " + pct + "%" : stage == 1 ? "بتأكد..." : "بفك الضغط... " + pct + "%");
                                status.setText(note);
                            }
                        });
                    }
                    @Override public void onDone() {
                        runOnUiThread(new Runnable() {
                            public void run() {
                                bar.setVisibility(View.GONE);
                                btnModel.setEnabled(true);
                                fetching = false;
                                status.setText("الموديل العربي اتحط. جربه دلوقتي.");
                                prepModel();
                            }
                        });
                    }
                    @Override public void onError(final String msg) {
                        runOnUiThread(new Runnable() {
                            public void run() {
                                bar.setVisibility(View.GONE);
                                btnModel.setEnabled(true);
                                fetching = false;
                                btnModel.setText("٣) نزّل الموديل العربي");
                                status.setText("تنزيل الموديل فشل: " + msg);
                            }
                        });
                    }
                });
            }
        }, "teko-ar-download").start();
    }

    // ---------- always-on listening ----------

    private boolean listenWanted() {
        return Cloud.prefs(this).getBoolean("listen_on", true);
    }

    private void toggleListen() {
        boolean on = !listenWanted();
        Cloud.prefs(this).edit().putBoolean("listen_on", on).apply();
        if (on) {
            refresh();
        autoStartListening();
        afterUpdate();
        autoFetchModel();
        } else {
            ListenService.stop(this);
        }
        refresh();
    }

    /** Keeps the listener alive without asking the owner to redo anything. */
    private void autoStartListening() {
        try {
            boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
            if (!mic || !ModelHolder.onDisk(this) || !listenWanted()) {
                if (ListenService.isRunning()) ListenService.stop(this);
                return;
            }
            if (!ListenService.isRunning()) {
                ListenService.start(this);
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
                    }
                }
            }
        } catch (Throwable t) {
            log("تشغيل السماع الدايم فشل: " + t.getClass().getSimpleName());
        }
    }

    // ---------- zero-setup after updates ----------

    private int versionCodeNow() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Android turns the accessibility service off when an app is updated: reopen its page once. */
    private void afterUpdate() {
        int v = versionCodeNow();
        int last = Cloud.prefs(this).getInt("last_version", 0);
        if (v == last) return;
        Cloud.prefs(this).edit().putInt("last_version", v).apply();
        if (!accOn()) {
            try {
                status.setText("التحديث قفل خدمة التحكم عند أندرويد. هفتحلك صفحتها، فعّلها مرة واحدة بس.");
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Throwable ignored) { }
        }
    }

    /** Pulls the Arabic model without waiting for a tap, when it is missing. */
    private static boolean fetching = false;

    private void autoFetchModel() {
        try {
            if (fetching || ModelHolder.onDisk(this) || ModelHolder.inAssets(this)) return;
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
            fetching = true;
            status.setText("بنزّل الموديل العربي لوحده (١٠٤ ميجا، مرة واحدة)...");
            startModelDownload();
        } catch (Throwable ignored) { }
    }
}
