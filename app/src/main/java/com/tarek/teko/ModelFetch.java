package com.tarek.teko;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Gets the offline Arabic speech model onto the phone, three ways, in order:
 *   1. from inside the APK (when the build bundles it) — see ModelHolder;
 *   2. download once over HTTPS from our own release, checked against a known sha256;
 *   3. a zip the owner already has, picked from Downloads.
 *
 * Everything lands unpacked in files/model-ar/ with a uuid file, which is what Vosk expects.
 */
final class ModelFetch {

    static final String URL_PRIMARY =
            "https://github.com/monjezapp-bot/sawti/releases/download/vosk-model-ar/vosk-model-small-ar-0.3.zip";
    static final String URL_BACKUP =
            "https://alphacephei.com/vosk/models/vosk-model-small-ar-0.3.zip";
    static final String SHA256 = "8696c91f39ec67a08c513845cfac26dbd4e81937be4fba25233e6c5435c18ca9";
    static final long EXPECTED_BYTES = 104351896L;
    static final String INNER_DIR = "vosk-model-small-ar-0.3";
    static final String UUID_TEXT = "sawti-ar-0.3\n";

    interface Cb {
        /** stage: 0 downloading, 1 checking, 2 unpacking. pct 0..100 */
        void onProgress(int stage, int pct, String note);

        void onDone();

        void onError(String msg);
    }

    private ModelFetch() {
    }

    static File zipFile(Context c) {
        return new File(c.getFilesDir(), "model-ar.zip");
    }

    // ---------- download ----------

    static void download(Context c, Cb cb) {
        String[] urls = {URL_PRIMARY, URL_BACKUP};
        String last = "";
        for (int i = 0; i < urls.length; i++) {
            String err = fetchTo(urls[i], zipFile(c), cb);
            if (err == null) {
                afterZip(c, cb);
                return;
            }
            last = err;
            if (cb != null) cb.onProgress(0, 0, "المصدر " + (i + 1) + " فشل: " + err);
        }
        cb.onError(last.isEmpty() ? "مش قادر أنزّل الموديل" : last);
    }

    /** Returns null on success, or a short Arabic reason. */
    private static String fetchTo(String urlStr, File out, Cb cb) {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(urlStr);
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);
            int code = conn.getResponseCode();
            if (code != 200) {
                return "الخادم رد " + code;
            }
            long total = conn.getContentLengthLong();
            if (total <= 0) total = EXPECTED_BYTES;
            InputStream in = conn.getInputStream();
            File tmp = new File(out.getAbsolutePath() + ".part");
            FileOutputStream os = new FileOutputStream(tmp);
            byte[] buf = new byte[256 * 1024];
            long done = 0;
            int n;
            int lastPct = -1;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                done += n;
                int pct = (int) (done * 100 / total);
                if (pct != lastPct) {
                    lastPct = pct;
                    if (cb != null) cb.onProgress(0, pct, (done / (1024 * 1024)) + " من " + (total / (1024 * 1024)) + " ميجا");
                }
            }
            os.flush();
            os.close();
            in.close();
            if (out.exists()) out.delete();
            if (!tmp.renameTo(out)) {
                return "مش قادر أحفظ الملف المنزّل";
            }
            return null;
        } catch (Throwable t) {
            String m = String.valueOf(t.getMessage());
            if (m.contains("ENOSPC") || m.toLowerCase().contains("space")) {
                return "المساحة مش كفاية";
            }
            if (m.contains("Unable to resolve host") || m.contains("Network")) {
                return "مفيش نت أو الشبكة واقعة";
            }
            return m;
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) { }
        }
    }

    // ---------- verify + unpack ----------

    private static void afterZip(Context c, Cb cb) {
        File zip = zipFile(c);
        if (cb != null) cb.onProgress(1, 0, "بتأكد من الملف");
        String sha = sha256(zip);
        if (sha == null || !sha.equalsIgnoreCase(SHA256)) {
            zip.delete();
            cb.onError("الملف المنزّل تالف (البصمة مختلفة). جرب تاني.");
            return;
        }
        unpack(c, zip, cb);
    }

    static void importFromUri(Context c, Uri uri, Cb cb) {
        try {
            InputStream in = c.getContentResolver().openInputStream(uri);
            if (in == null) {
                cb.onError("مش قادر أقرا الملف المختار");
                return;
            }
            File zip = zipFile(c);
            FileOutputStream os = new FileOutputStream(zip);
            byte[] buf = new byte[256 * 1024];
            long done = 0;
            int n;
            int lastPct = -1;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                done += n;
                int pct = (int) Math.min(99, done * 100 / EXPECTED_BYTES);
                if (pct != lastPct) {
                    lastPct = pct;
                    cb.onProgress(0, pct, (done / (1024 * 1024)) + " ميجا");
                }
            }
            os.close();
            in.close();
            afterZip(c, cb);
        } catch (Throwable t) {
            cb.onError("الاستيراد فشل: " + t.getClass().getSimpleName());
        }
    }

    private static void unpack(Context c, File zip, Cb cb) {
        File dest = ModelHolder.dir(c);
        try {
            deleteTree(dest);
            if (!dest.mkdirs() && !dest.isDirectory()) {
                cb.onError("مش قادر أعمل مجلد الموديل");
                return;
            }
            ZipInputStream zis = new ZipInputStream(new FileInputStream(zip));
            ZipEntry e;
            byte[] buf = new byte[256 * 1024];
            long totalOut = 301225955L;
            long done = 0;
            int count = 0;
            while ((e = zis.getNextEntry()) != null) {
                String name = e.getName();
                if (name.startsWith(INNER_DIR + "/")) {
                    name = name.substring(INNER_DIR.length() + 1);
                }
                if (name.isEmpty()) continue;
                File f = new File(dest, name);
                if (!f.getCanonicalPath().startsWith(dest.getCanonicalPath())) {
                    continue; // no path escapes
                }
                if (e.isDirectory()) {
                    f.mkdirs();
                    continue;
                }
                File parent = f.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                FileOutputStream os = new FileOutputStream(f);
                int n;
                while ((n = zis.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    done += n;
                    if (count % 8 == 0 && cb != null) {
                        cb.onProgress(2, (int) Math.min(99, done * 100 / totalOut), "بفك الضغط");
                    }
                }
                os.close();
                count++;
                zis.closeEntry();
            }
            zis.close();
            FileOutputStream u = new FileOutputStream(new File(dest, "uuid"));
            u.write(UUID_TEXT.getBytes("UTF-8"));
            u.close();
            zip.delete();
            if (cb != null) cb.onProgress(2, 100, "خلص");
            cb.onDone();
        } catch (Throwable t) {
            cb.onError(explainUnzip(t));
        }
    }

    private static String explainUnzip(Throwable t) {
        String m = String.valueOf(t.getMessage());
        String low = m.toLowerCase();
        if (low.contains("space") || low.contains("enospc")) {
            return "المساحة مش كفاية لفك الموديل (محتاج ٣٠٠ ميجا فاضية)";
        }
        if (t instanceof java.util.zip.ZipException) {
            return "ملف الضغط تالف";
        }
        return "فك الضغط فشل: " + m;
    }

    static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) deleteTree(k);
        }
        f.delete();
    }

    static String sha256(File f) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            FileInputStream in = new FileInputStream(f);
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            in.close();
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }
}
