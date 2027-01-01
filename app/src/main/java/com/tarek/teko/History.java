package com.tarek.teko;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Remembers what was asked and what happened, so the app never looks like it forgot.
 * Kept in SharedPreferences: survives restarts and updates, last 20 entries.
 */
final class History {

    private static final String P = "teko_history";
    private static final String K_LIST = "entries";
    private static final String K_STATUS = "last_status";
    private static final int MAX = 20;

    private History() {
    }

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences(P, Context.MODE_PRIVATE);
    }

    static final class Entry {
        String time;
        String said;
        String result;
        boolean ok;

        String line() {
            return time + "  " + (ok ? "✔" : "✘") + "  " + said + "  ←  " + result;
        }
    }

    /** Records one command and its outcome. */
    static void add(Context c, String said, String result) {
        try {
            Entry e = new Entry();
            e.time = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
            e.said = said == null ? "" : said;
            e.result = result == null ? "" : result;
            String r = e.result;
            e.ok = !(r.startsWith("مش ") || r.startsWith("حصلت مشكلة") || r.contains("فشل")
                    || r.startsWith("خدمة التحكم محتاجة") || r.startsWith("مش لاقي") || r.startsWith("مش قادر"));

            JSONArray arr = list(c);
            JSONArray out = new JSONArray();
            out.put(toJson(e));
            for (int i = 0; i < arr.length() && i < MAX - 1; i++) {
                out.put(arr.get(i));
            }
            p(c).edit().putString(K_LIST, out.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    private static JSONObject toJson(Entry e) {
        JSONObject o = new JSONObject();
        try {
            o.put("t", e.time);
            o.put("s", e.said);
            o.put("r", e.result);
            o.put("ok", e.ok);
        } catch (Throwable ignored) {
        }
        return o;
    }

    private static JSONArray list(Context c) {
        try {
            return new JSONArray(p(c).getString(K_LIST, "[]"));
        } catch (Throwable t) {
            return new JSONArray();
        }
    }

    static Entry last(Context c) {
        JSONArray a = list(c);
        if (a.length() == 0) return null;
        try {
            JSONObject o = a.getJSONObject(0);
            Entry e = new Entry();
            e.time = o.optString("t");
            e.said = o.optString("s");
            e.result = o.optString("r");
            e.ok = o.optBoolean("ok");
            return e;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Newest first, one line each. */
    static String asText(Context c, int max) {
        JSONArray a = list(c);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length() && i < max; i++) {
            try {
                JSONObject o = a.getJSONObject(i);
                sb.append(o.optString("t")).append("  ")
                  .append(o.optBoolean("ok") ? "✔" : "✘").append("  ")
                  .append(o.optString("s")).append("  ←  ")
                  .append(o.optString("r")).append('\n');
            } catch (Throwable ignored) {
            }
        }
        return sb.toString();
    }

    /** Last rendered status block, shown instantly when the screen opens. */
    static void saveStatus(Context c, String s) {
        try {
            p(c).edit().putString(K_STATUS, s == null ? "" : s).apply();
        } catch (Throwable ignored) {
        }
    }

    static String cachedStatus(Context c) {
        return p(c).getString(K_STATUS, "");
    }
}
