package com.tarek.teko;

import android.content.Context;

import java.io.File;

import org.vosk.Model;
import org.vosk.android.StorageService;

/** Keeps the offline Arabic model in memory so each listen starts fast. */
public class ModelHolder {
    public interface Cb {
        void onProgress(int pct);
        void onReady();
        void onError(String msg);
        /** No bundled model and none on disk: the screen must offer download or import. */
        void onNeedSource();
    }

    private static volatile Model model;
    private static volatile boolean loading = false;

    public static Model get() { return model; }
    public static boolean ready() { return model != null; }
    public static boolean loading() { return loading; }

    /** Turns unpack failures into something the owner can act on. */
    static String explain(Throwable t) {
        String m = t == null ? "" : String.valueOf(t.getMessage());
        String low = m.toLowerCase();
        if (low.contains("uuid") || low.contains("asset") || low.contains("not found")) {
            return "الموديل العربي مش جوّه نسخة التطبيق دي. دي نسخة مبنية ناقصة.";
        }
        if (low.contains("space") || low.contains("no space") || low.contains("enospc")) {
            return "المساحة مش كفاية لفك الموديل. محتاج حوالي ٣٠٠ ميجا فاضية.";
        }
        if (low.contains("permission") || low.contains("denied")) {
            return "مش قادر يكتب في مساحة التطبيق. اقفل التطبيق وافتحه تاني.";
        }
        return m.isEmpty() ? "سبب غير معروف" : m;
    }

    /** Every place an unpacked Arabic model may live, newest scheme first. */
    public static File[] candidates(Context c) {
        java.util.List<File> out = new java.util.ArrayList<File>();
        out.add(new File(c.getFilesDir(), "model-ar"));                 // our own downloader
        File ext = c.getExternalFilesDir(null);
        if (ext != null) {
            out.add(new File(ext, "model"));                            // Vosk StorageService target
            out.add(new File(ext, "model-ar"));
        }
        out.add(c.getDir("model", Context.MODE_PRIVATE));               // older Vosk layout
        return out.toArray(new File[0]);
    }

    /** The folder to use: the first one that already holds a model, else the download target. */
    public static File dir(Context c) {
        for (File f : candidates(c)) {
            if (new File(f, "uuid").isFile()) return f;
        }
        return new File(c.getFilesDir(), "model-ar");
    }

    /** True when a complete model is already unpacked anywhere on the phone. */
    public static boolean onDisk(Context c) {
        for (File f : candidates(c)) {
            if (new File(f, "uuid").isFile()) return true;
        }
        return false;
    }

    /** True when this build carries the model inside its assets. */
    static boolean inAssets(Context c) {
        try {
            String[] l = c.getAssets().list("model-ar");
            return l != null && l.length > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Loads an already-unpacked model from disk. */
    static boolean loadFromDisk(Context c) {
        try {
            model = new Model(dir(c).getAbsolutePath());
            return true;
        } catch (Throwable t) {
            model = null;
            return false;
        }
    }

    public static void ensure(Context ctx, final Cb cb) {
        if (model != null) { cb.onReady(); return; }
        if (loading) { return; }
        loading = true;
        if (onDisk(ctx)) {
            if (loadFromDisk(ctx)) { loading = false; cb.onReady(); return; }
        }
        if (!inAssets(ctx)) {
            loading = false;
            cb.onNeedSource();
            return;
        }
        try {
            StorageService.unpack(ctx.getApplicationContext(), "model-ar", "model", new StorageService.Callback<Model>() {
                @Override public void onComplete(Model m) {
                    model = m;
                    loading = false;
                    cb.onReady();
                }
            }, new StorageService.Callback<java.io.IOException>() {
                @Override public void onComplete(java.io.IOException e) {
                    loading = false;
                    cb.onError(explain(e));
                }
            });
        } catch (Throwable t) {
            loading = false;
            cb.onError(explain(t));
        }
    }
}
