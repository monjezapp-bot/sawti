package com.tarek.teko;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;

/**
 * Always-on listening: the phone waits for «تيكو» and then runs what follows.
 *
 * It is a foreground service with a notification, because Android kills a silent
 * microphone user. Listening pauses while the screen is off so the battery is not
 * drained all night, and resumes when the screen comes back.
 */
public class ListenService extends Service implements RecognitionListener {

    public static final String CHANNEL = "teko_listen";
    private static final int NOTE_ID = 42;

    private static volatile boolean running = false;

    public static boolean isRunning() {
        return running;
    }

    private SpeechService speech;
    private boolean paused;
    private boolean busy;
    private long lastCommandAt;
    private String pendingCommand;
    private long pendingAt;
    private BroadcastReceiver screenRx;

    public static void start(Context c) {
        try {
            Intent i = new Intent(c, ListenService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Throwable ignored) {
        }
    }

    public static void stop(Context c) {
        try {
            c.stopService(new Intent(c, ListenService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        makeChannel();
        startForeground(NOTE_ID, notification("بيسمع... قول «يا تيكو»"));
        registerScreen();
    }

    private void makeChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Teko listening", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("بيسمع كلمة التنبيه");
        nm.createNotificationChannel(ch);
    }

    private Notification notification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setContentTitle("Teko")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(pi)
                .setOngoing(true);
        return b.build();
    }

    private void note(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTE_ID, notification(text));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!startListening()) {
            note("الموديل العربي مش جاهز — افتح Teko");
        }
        return START_STICKY;
    }

    private boolean startListening() {
        if (speech != null) return true;
        try {
            Model m = ModelHolder.get();
            if (m == null) {
                if (!ModelHolder.onDisk(this)) return false;
                if (!ModelHolder.loadFromDisk(this)) return false;
                m = ModelHolder.get();
            }
            if (m == null) return false;
            Recognizer rec = new Recognizer(m, 16000.0f);
            speech = new SpeechService(rec, 16000.0f);
            speech.startListening(this);
            paused = false;
            return true;
        } catch (Throwable t) {
            MainActivity.log("السماع الدايم فشل: " + t.getClass().getSimpleName());
            return false;
        }
    }

    private void stopListening() {
        try {
            if (speech != null) {
                speech.stop();
                speech.shutdown();
            }
        } catch (Throwable ignored) {
        }
        speech = null;
    }

    // ---------- screen off = no listening ----------

    private void registerScreen() {
        screenRx = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                String a = intent.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                    paused = true;
                    stopListening();
                } else if (Intent.ACTION_SCREEN_ON.equals(a)) {
                    paused = false;
                    startListening();
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(screenRx, f);
    }

    @Override
    public void onDestroy() {
        running = false;
        stopListening();
        try {
            if (screenRx != null) unregisterReceiver(screenRx);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------- recognition ----------

    private static String textOf(String json) {
        if (json == null) return "";
        try {
            JSONObject o = new JSONObject(json);
            if (o.has("text")) return o.optString("text", "");
            if (o.has("partial")) return o.optString("partial", "");
        } catch (Throwable ignored) {
        }
        return "";
    }

    @Override
    public void onPartialResult(String json) {
        handle(textOf(json), false);
    }

    @Override
    public void onResult(String json) {
        handle(textOf(json), true);
    }

    @Override
    public void onFinalResult(String json) {
        String t = textOf(json);
        if (!t.isEmpty()) handle(t, true);
    }

    @Override
    public void onError(Exception e) {
        MainActivity.log("خطأ في السماع: " + (e == null ? "?" : e.getMessage()));
        stopListening();
    }

    @Override
    public void onTimeout() {
        // Vosk idle: keep listening
    }

    private void handle(String heard, boolean finalResult) {
        if (heard == null || heard.trim().isEmpty()) return;
        if (busy) return;
        long now = System.currentTimeMillis();
        if (now - lastCommandAt < 2500) return;

        // a command that followed «تيكو» on its own
        if (pendingCommand != null) {
            if (now - pendingAt < 9000) {
                String cmd = (pendingCommand + " " + heard).trim();
                if (finalResult) {
                    pendingCommand = null;
                    run(cmd);
                } else {
                    pendingCommand = cmd;
                    pendingAt = now;
                }
                return;
            }
            pendingCommand = null;
        }

        String rest = Wake.after(heard);
        if (rest == null) return;
        MainActivity.log("سمعت التنبيه: " + heard);
        if (rest.isEmpty()) {
            if (finalResult) {
                pendingCommand = "";
                pendingAt = now;
                note("قول الأمر");
            }
            return;
        }
        if (finalResult) {
            run(rest);
        } else {
            pendingCommand = rest;
            pendingAt = now;
        }
    }

    private void run(final String command) {
        busy = true;
        lastCommandAt = System.currentTimeMillis();
        note("بفكر...");
        new Thread(new Runnable() {
            public void run() {
                String result;
                try {
                    VoiceService svc = VoiceService.get();
                    if (svc == null) {
                        result = "خدمة التحكم مقفولة. افتح Teko وفعّلها.";
                    } else {
                        result = svc.run(command);
                    }
                } catch (Throwable t) {
                    result = "حصلت مشكلة: " + t.getClass().getSimpleName();
                }
                MainActivity.log("صوت دائم: " + command + "  ←  " + result);
                busy = false;
                note("بيسمع... قول «يا تيكو»");
            }
        }, "teko-wake-run").start();
    }
}
