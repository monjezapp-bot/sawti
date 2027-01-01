package com.tarek.sawti;

import android.content.Context;

import org.vosk.Model;
import org.vosk.android.StorageService;

/** Keeps the offline Arabic model in memory so each listen starts fast. */
public class ModelHolder {
    public interface Cb {
        void onProgress(int pct);
        void onReady();
        void onError(String msg);
    }

    private static volatile Model model;
    private static volatile boolean loading = false;

    public static Model get() { return model; }
    public static boolean ready() { return model != null; }
    public static boolean loading() { return loading; }

    public static void ensure(Context ctx, final Cb cb) {
        if (model != null) { cb.onReady(); return; }
        if (loading) { return; }
        loading = true;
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
                    cb.onError(e == null ? "unknown" : e.getMessage());
                }
            });
        } catch (Throwable t) {
            loading = false;
            cb.onError(t.getMessage() == null ? t.toString() : t.getMessage());
        }
    }
}
