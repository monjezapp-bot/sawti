package com.tarek.sawti;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaPlayer;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Scanner;

/**
 * Gemini TTS (model gemini-3.8-flash-tts, voice enceladus — Egyptian).
 *
 * Only the reply text handed to maybeSpeak() is ever sent. Nothing from the screen.
 * Any failure — no network, bad key, quota — stays silent; the reply is already on screen.
 */
final class TtsGemini {

    static final String MODEL = "gemini-3.8-flash-tts";
    static final String VOICE = "enceladus";
    static final int DAILY_LIMIT = 10;

    private static final String ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models/" + MODEL + ":generateContent";
    private static final String K_VOICE_ON = "voice";          // master switch
    private static final String K_DAY = "tts_day";
    private static final String K_USED = "tts_used";

    private TtsGemini() { }

    static SharedPreferences prefs(Context c) {
        return Cloud.prefs(c);
    }

    static boolean enabled(Context c) {
        return prefs(c).getBoolean(K_VOICE_ON, true);
    }

    static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean(K_VOICE_ON, on).apply();
    }

    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    /** How many voice requests were used today (resets on a new day). */
    static int usedToday(Context c) {
        SharedPreferences p = prefs(c);
        if (!today().equals(p.getString(K_DAY, ""))) return 0;
        return p.getInt(K_USED, 0);
    }

    private static void countOne(Context c) {
        SharedPreferences p = prefs(c);
        int used = usedToday(c);
        p.edit().putString(K_DAY, today()).putInt(K_USED, used + 1).apply();
    }

    /** One line for the settings screen: "صوت: مفعّل · استخدمت ٣ من ١٠". */
    static String statusLine(Context c) {
        String on = enabled(c) ? "مفعّل" : "مقفول";
        return "صوت: " + on + " · استخدمت " + usedToday(c) + " من " + DAILY_LIMIT;
    }

    /**
     * Speaks only when the policy allows it, the switch is on, the key exists,
     * and today's budget is not spent. Called AFTER the reply is on screen.
     */
    static void maybeSpeak(final Context c, final String text, TtsPolicy.Kind kind) {
        if (text == null || text.trim().isEmpty()) return;
        if (!TtsPolicy.maySpeak(kind)) return;          // default: written only
        if (!enabled(c)) return;
        if (!Cloud.hasKey(c)) return;
        if (usedToday(c) >= DAILY_LIMIT) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    byte[] wav = synth(c, text);
                    if (wav != null && wav.length > 0) play(c, wav);
                } catch (Throwable t) {
                    // silent by design
                }
            }
        }, "teko-tts").start();
    }

    private static byte[] synth(Context c, String text) throws Exception {
        String key = Cloud.prefs(c).getString("gemini_key", "");
        if (key.isEmpty()) return null;
        JSONObject voice = new JSONObject()
                .put("prebuiltVoiceConfig", new JSONObject().put("voiceName", VOICE));
        JSONObject cfg = new JSONObject()
                .put("responseModalities", new JSONArray().put("AUDIO"))
                .put("speechConfig", new JSONObject().put("voiceConfig", voice));
        JSONObject body = new JSONObject()
                .put("contents", new JSONArray().put(
                        new JSONObject().put("parts", new JSONArray().put(
                                new JSONObject().put("text", text)))))
                .put("generationConfig", cfg);

        HttpURLConnection con = (HttpURLConnection) new URL(ENDPOINT + "?key=" + key).openConnection();
        con.setRequestMethod("POST");
        con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        con.setConnectTimeout(10000);
        con.setReadTimeout(20000);
        con.setDoOutput(true);
        OutputStream os = con.getOutputStream();
        os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        os.close();
        int code = con.getResponseCode();
        if (code != 200) return null;
        InputStream is = con.getInputStream();
        Scanner s = new Scanner(is, "UTF-8").useDelimiter("\\A");
        String raw = s.hasNext() ? s.next() : "";
        is.close();
        JSONObject json = new JSONObject(raw);
        JSONArray cands = json.optJSONArray("candidates");
        if (cands == null || cands.length() == 0) return null;
        JSONObject parts = cands.getJSONObject(0).getJSONObject("content");
        JSONArray arr = parts.optJSONArray("parts");
        if (arr == null) return null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject p = arr.optJSONObject(i);
            if (p == null) continue;
            JSONObject inline = p.optJSONObject("inlineData");
            if (inline == null) inline = p.optJSONObject("inline_data");
            if (inline == null) continue;
            String data = inline.optString("data", "");
            if (data.isEmpty()) continue;
            countOne(c);                                  // only a real reply costs a request
            return Base64.decode(data, Base64.DEFAULT);
        }
        return null;
    }

    private static void play(Context c, byte[] audio) {
        try {
            File f = new File(c.getCacheDir(), "teko_tts.wav");
            FileOutputStream fo = new FileOutputStream(f);
            fo.write(audio);
            fo.close();
            final MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(f.getAbsolutePath());
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer m) {
                    try { m.release(); } catch (Throwable t) { }
                }
            });
            mp.prepare();
            mp.start();
        } catch (Throwable t) {
            // silent
        }
    }
}
