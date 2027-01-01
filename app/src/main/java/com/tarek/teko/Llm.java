package com.tarek.teko;

import android.content.Context;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

/**
 * Bridge to the on-device llama.cpp engine.
 *
 * The engine is shipped inside the APK as libsawti-llm-exec.so so Android installs it
 * into the app's native library directory, which is one of the few places a normal app
 * may execute a binary from. It is started once and kept alive: it loads the model a
 * single time and then answers one prompt per request over a line protocol.
 *
 * Protocol (one request at a time, guarded by a lock):
 *   -> prompt text, then a line "###PROMPT_END"
 *   <- generated text, then a line "###DONE"
 */
final class Llm {

    private static final String TAG = "SawtiLlm";
    private static final String BIN = "libsawti-llm-exec.so";
    private static final String MARK_END = "###PROMPT_END";
    private static final String MARK_DONE = "###DONE";

    private static Llm instance;

    private final Context app;
    private Process proc;
    private Writer stdin;
    private BufferedReader stdout;
    private final Object lock = new Object();
    private volatile boolean ready;
    private volatile String lastError = "";
    private int threads = 3;

    private Llm(Context c) {
        this.app = c.getApplicationContext();
    }

    static synchronized Llm get(Context c) {
        if (instance == null) {
            instance = new Llm(c);
        }
        return instance;
    }

    static final String MODEL_NAME = "teko-qwen2.5-1.5b-q4_k_m.gguf";

    /**
     * Model location. The external app folder is checked first so the file can be placed
     * with adb during testing; the internal folder is where the in-app importer puts it.
     */
    static File modelFile(Context c) {
        File ext = c.getExternalFilesDir(null);
        if (ext != null) {
            File f = new File(new File(ext, "models"), MODEL_NAME);
            if (f.isFile()) return f;
        }
        return new File(new File(c.getFilesDir(), "models"), MODEL_NAME);
    }

    static boolean hasModel(Context c) {
        File f = modelFile(c);
        return f.isFile() && f.length() > 500L * 1024 * 1024;
    }

    /** Pick a thread count that does not oversubscribe the phone: more threads than
     *  real cores makes llama.cpp dramatically slower, not faster. */
    static int defaultThreads() {
        int cores = Runtime.getRuntime().availableProcessors();
        if (cores <= 2) return 1;
        if (cores <= 4) return 3;
        return 4;
    }

    boolean isReady() {
        return ready && proc != null && proc.isAlive();
    }

    /** Starts the engine. Blocking: model load takes a few seconds on a phone. */
    synchronized boolean start(int nThreads) throws IOException {
        if (isReady()) {
            return true;
        }
        stop();
        this.threads = nThreads > 0 ? nThreads : defaultThreads();
        File model = modelFile(app);
        if (!model.isFile()) {
            return false;
        }
        File bin = new File(app.getApplicationInfo().nativeLibraryDir, BIN);
        if (!bin.isFile()) {
            return false;
        }
        ProcessBuilder pb = new ProcessBuilder(
                bin.getAbsolutePath(),
                "-m", model.getAbsolutePath(),
                "-t", String.valueOf(this.threads),
                "-c", "2048",
                "-n", "192");
        pb.redirectErrorStream(false);
        pb.directory(app.getFilesDir());
        // the engine is linked against the shared llama/ggml libraries that sit next to it
        pb.environment().put("LD_LIBRARY_PATH", app.getApplicationInfo().nativeLibraryDir);
        try {
            proc = pb.start();
        } catch (IOException e) {
            lastError = "exec: " + e.getMessage();
            return false;
        }
        // keep the engine's stderr, it is the only clue when it refuses to start
        final Process p0 = proc;
        new Thread(new Runnable() {
            public void run() {
                try {
                    java.io.BufferedReader er = new java.io.BufferedReader(
                            new java.io.InputStreamReader(p0.getErrorStream(), StandardCharsets.UTF_8));
                    StringBuilder sb = new StringBuilder();
                    String l;
                    while ((l = er.readLine()) != null) {
                        sb.append(l).append('\n');
                        if (sb.length() > 4000) sb.delete(0, 2000);
                    }
                    if (sb.length() > 0) lastError = sb.toString().trim();
                } catch (Throwable ignored) { }
            }
        }, "teko-engine-log").start();
        stdin = new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8);
        stdout = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8));
        ready = true;
        return true;
    }

    void stop() {
        ready = false;
        try {
            if (stdin != null) {
                stdin.write("###QUIT\n");
                stdin.flush();
            }
        } catch (Exception ignored) {
        }
        try {
            if (proc != null) {
                proc.destroy();
            }
        } catch (Exception ignored) {
        }
        proc = null;
        stdin = null;
        stdout = null;
    }

    /**
     * Sends one prompt and returns the raw generated text (may be empty).
     * Never blocks longer than timeoutMs; on timeout the engine is killed so the next
     * call starts clean rather than reading a stale answer.
     */
    String ask(String prompt, long timeoutMs) {
        synchronized (lock) {
            if (!isReady()) {
                return "";
            }
            try {
                stdin.write(prompt);
                stdin.write("\n" + MARK_END + "\n");
                stdin.flush();
            } catch (IOException e) {
                stop();
                return "";
            }

            final StringBuilder out = new StringBuilder();
            final boolean[] timedOut = {false};
            Thread watchdog = new Thread(new Runnable() {
                public void run() {
                    try {
                        Thread.sleep(timeoutMs);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                    timedOut[0] = true;
                    try {
                        if (proc != null) proc.destroy();
                    } catch (Exception ignored) {
                    }
                }
            });
            watchdog.setDaemon(true);
            watchdog.start();
            try {
                String line;
                while ((line = stdout.readLine()) != null) {
                    if (MARK_DONE.equals(line)) {
                        break;
                    }
                    out.append(line).append('\n');
                }
            } catch (IOException ignored) {
                stop();
            } finally {
                watchdog.interrupt();
            }
            if (timedOut[0]) {
                stop();
                return "";
            }
            return out.toString().trim();
        }
    }

    /** Runs one tiny prompt and returns "ok" or the failure detail, for the on-phone self test. */
    String selfTest() {
        try {
            if (!hasModel(app)) {
                return "لا يوجد موديل. المتوقع في: " + modelFile(app).getAbsolutePath() + "\n" + folderReport();
            }
            if (!start(0)) {
                return "المحرك لم يبدأ. " + (lastError.isEmpty() ? "الملف التنفيذي مش موجود" : lastError);
            }
            String probe = "<|im_start|>system\nرد بكلمة واحدة بس، من غير أي شرح.<|im_end|>\n"
                    + "<|im_start|>user\nقول كلمة: تم<|im_end|>\n<|im_start|>assistant\n";
            String out = ask(probe, 120000L);
            return out.isEmpty() ? "المحرك اشتغل بس ماردّش" : "المحرك شغال: " + out;
        } catch (Throwable t) {
            return "فشل: " + t.getClass().getSimpleName() + " " + t.getMessage();
        }
    }

    /** What is actually inside the model folder: sizes of every file, partial downloads included. */
    String folderReport() {
        StringBuilder sb = new StringBuilder("اللي في مجلد الموديل:\n");
        File dir = new File(app.getFilesDir(), "models");
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) {
            sb.append("مفيش أي ملف في ").append(dir.getAbsolutePath());
        } else {
            for (File f : files) {
                sb.append(f.getName()).append(" = ").append(f.length() / (1024 * 1024)).append(" ميجا\n");
            }
        }
        try {
            android.os.StatFs st = new android.os.StatFs(app.getFilesDir().getAbsolutePath());
            sb.append("المساحة الفاضية جوه التطبيق: ").append(st.getAvailableBytes() / (1024 * 1024)).append(" ميجا");
        } catch (Throwable ignored) { }
        return sb.toString();
    }

    String deviceNote() {
        return Build.MANUFACTURER + " " + Build.MODEL + " · " + threads + " threads";
    }
}
