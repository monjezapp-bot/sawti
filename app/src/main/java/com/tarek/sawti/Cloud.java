package com.tarek.sawti;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The cloud path, used only for commands the local model cannot do well.
 *
 * Rules enforced here, in code rather than by prompt:
 *  - nothing leaves the phone until the owner has agreed, in the moment, for this kind of request;
 *  - what leaves is redacted first (numbers, codes, passwords, emails, long digit strings);
 *  - every request that leaves is written to a local log the owner can read;
 *  - the API key is never in the APK: it is typed in by the owner and stored in app-private storage.
 */
final class Cloud {

    private static final String PREFS = "teko";
    private static final String K_CONSENT = "cloud_consent";
    private static final String K_KEY = "gemini_key";
    private static final String MODEL = "gemini-3.5-flash-lite";
    private static final String ENDPOINT =
            "https://generativelanguage.googleapis.com/v1beta/models/" + MODEL + ":generateContent";

    private Cloud() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean hasConsent(Context c) {
        return prefs(c).getBoolean(K_CONSENT, false);
    }

    static void setConsent(Context c, boolean ok) {
        prefs(c).edit().putBoolean(K_CONSENT, ok).apply();
    }

    static boolean hasKey(Context c) {
        return !prefs(c).getString(K_KEY, "").isEmpty();
    }

    static void setKey(Context c, String key) {
        prefs(c).edit().putString(K_KEY, key.trim()).apply();
    }

    /** Removes anything that should never leave the phone. */
    static String redact(String in) {
        if (in == null) return "";
        String s = in;
        // emails
        s = s.replaceAll("[\\w.+-]+@[\\w-]+\\.[\\w.]+", "[بريد]");
        // long digit runs (phone numbers, card numbers, national ids) in Arabic or Latin digits
        s = s.replaceAll("[0-9\\u0660-\\u0669\\u06F0-\\u06F9]{4,}", "[رقم]");
        // anything after a secret word up to the end of the line
        String[] secretWords = {"باسورد", "كلمة السر", "كلمه السر", "الباسورد", "رمز", "كود", "otp", "pin", "cvv"};
        for (String w : secretWords) {
            s = s.replaceAll("(?i)(" + Pattern.quote(w) + ")\\s*[:=]?\\s*\\S+", "$1 [محجوب]");
        }
        return s;
    }

    /** One request to the cloud model. Returns "" on any failure. */
    static String ask(Context c, String prompt, String screenText) {
        String key = prefs(c).getString(K_KEY, "");
        if (key.isEmpty() || !hasConsent(c)) return "";

        String cleanPrompt = redact(prompt);
        String cleanScreen = redact(screenText == null ? "" : screenText);
        if (cleanScreen.length() > 1500) cleanScreen = cleanScreen.substring(0, 1500);

        String body;
        try {
            body = buildBody(cleanPrompt, cleanScreen);
        } catch (Throwable t) {
            return "";
        }
        String sent = cleanPrompt + (cleanScreen.isEmpty() ? "" : "\n--- الشاشة ---\n" + cleanScreen);
        String answer = "";
        HttpURLConnection conn = null;
        try {
            URL url = new URL(ENDPOINT + "?key=" + key);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setDoOutput(true);
            OutputStream os = conn.getOutputStream();
            os.write(body.getBytes(StandardCharsets.UTF_8));
            os.close();
            int code = conn.getResponseCode();
            InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
                r.close();
            }
            if (code == 200) {
                answer = extractText(sb.toString());
            } else {
                answer = "";
            }
            logOutgoing(c, sent, answer.isEmpty() ? ("فشل " + code) : answer);
        } catch (Throwable t) {
            logOutgoing(c, sent, "فشل: " + t.getClass().getSimpleName());
            answer = "";
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) { }
        }
        return answer;
    }

    private static String buildBody(String prompt, String screen) throws Exception {
        String sys = "أنت مساعد على تليفون أندرويد، بتفهم الكلام المصري. "
                + "رد بأمر واحد بس بشكل JSON زي: {\"action\":\"open_app\",\"args\":{\"name\":\"...\"}} "
                + "أو {\"action\":\"ask\",\"args\":{\"question\":\"...\"}} لو الأمر مش واضح. "
                + "متخترعش أسماء ولا أرقام.";
        String user = prompt + (screen.isEmpty() ? "" : "\nاللي على الشاشة: " + screen);
        JSONObject root = new JSONObject();
        JSONArray contents = new JSONArray();
        JSONObject turn = new JSONObject();
        turn.put("role", "user");
        JSONArray parts = new JSONArray();
        parts.put(new JSONObject().put("text", user));
        turn.put("parts", parts);
        contents.put(turn);
        root.put("contents", contents);
        JSONObject sysInstr = new JSONObject();
        sysInstr.put("parts", new JSONArray().put(new JSONObject().put("text", sys)));
        root.put("systemInstruction", sysInstr);
        JSONObject gen = new JSONObject();
        gen.put("temperature", 0);
        gen.put("maxOutputTokens", 300);
        root.put("generationConfig", gen);
        return root.toString();
    }

    private static String extractText(String json) {
        try {
            JSONObject o = new JSONObject(json);
            JSONArray cands = o.optJSONArray("candidates");
            if (cands == null || cands.length() == 0) return "";
            JSONObject first = cands.getJSONObject(0);
            JSONObject content = first.optJSONObject("content");
            if (content == null) return "";
            JSONArray parts = content.optJSONArray("parts");
            if (parts == null || parts.length() == 0) return "";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                sb.append(parts.getJSONObject(i).optString("text", ""));
            }
            return sb.toString().trim();
        } catch (Throwable t) {
            return "";
        }
    }

    // ---------- local log of everything that left the phone ----------

    static File logFile(Context c) {
        return new File(c.getFilesDir(), "teko-outbox.log");
    }

    static void logOutgoing(Context c, String sent, String answer) {
        try {
            String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
            String entry = ts + "  →  " + sent.replace('\n', ' ') + "  ⟵  " + answer.replace('\n', ' ') + "\n";
            FileOutputStream os = new FileOutputStream(logFile(c), true);
            os.write(entry.getBytes(StandardCharsets.UTF_8));
            os.close();
        } catch (Throwable ignored) {
        }
    }

    static String readLog(Context c) {
        try {
            File f = logFile(c);
            if (!f.isFile()) return "";
            byte[] buf = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int n = in.read(buf);
            in.close();
            return new String(buf, 0, Math.max(n, 0), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    /** Rough test used to decide whether a sentence needs the cloud at all. */
    static boolean isComplex(String spoken) {
        return Planner.looksComplex(spoken);
    }
}
