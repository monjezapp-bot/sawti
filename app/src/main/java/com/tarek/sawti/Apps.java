package com.tarek.sawti;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Finds and opens installed apps by their Arabic / English name. */
public class Apps {
    private static final Map<String, String> byLabel = new HashMap<String, String>();
    private static final Map<String, String> aliases = new HashMap<String, String>();
    private static long builtAt = 0;

    private static void al(String k, String v) { aliases.put(Cmd.compact(k), v); }

    static {
        al("واتساب", "com.whatsapp");
        al("واتس", "com.whatsapp");
        al("واتساببزنس", "com.whatsapp.w4b");
        al("فيسبوك", "com.facebook.katana");
        al("فيس", "com.facebook.katana");
        al("ماسنجر", "com.facebook.orca");
        al("يوتيوب", "com.google.android.youtube");
        al("تليجرام", "org.telegram.messenger");
        al("تلجرام", "org.telegram.messenger");
        al("انستجرام", "com.instagram.android");
        al("انستقرام", "com.instagram.android");
        al("تيكتوك", "com.zhiliaoapp.musically");
        al("خرايط", "com.google.android.apps.maps");
        al("خرايطجوجل", "com.google.android.apps.maps");
        al("مابس", "com.google.android.apps.maps");
        al("جوجل", "com.google.android.googlequicksearchbox");
        al("جيميل", "com.google.android.gm");
        al("الايميل", "com.google.android.gm");
        al("الاعدادات", "com.android.settings");
        al("سيتنجز", "com.android.settings");
        al("المتجر", "com.android.vending");
        al("بلايستور", "com.android.vending");
        al("كاميرا", "com.google.android.GoogleCamera");
        al("الرسايل", "com.google.android.apps.messaging");
        al("المعرض", "com.google.android.apps.photos");
        al("فوتوغراف", "com.google.android.apps.photos");
        al("صوتي", "com.tarek.sawti");
        al("توجو", "com.togo.rider");
    }

    public static synchronized void build(Context c) {
        if (!byLabel.isEmpty() && System.currentTimeMillis() - builtAt < 120000) return;
        byLabel.clear();
        PackageManager pm = c.getPackageManager();
        try {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> list = pm.queryIntentActivities(i, 0);
            for (ResolveInfo ri : list) {
                if (ri.activityInfo == null) continue;
                String label = ri.loadLabel(pm).toString();
                String pkg = ri.activityInfo.packageName;
                String key = Cmd.compact(label);
                if (!key.isEmpty() && !byLabel.containsKey(key)) byLabel.put(key, pkg);
            }
        } catch (Throwable t) {
        }
        builtAt = System.currentTimeMillis();
    }

    public static String find(Context c, String query) {
        build(c);
        String n = Cmd.compact(query);
        if (n.isEmpty()) return null;
        String hit = byLabel.get(n);
        if (hit != null) return hit;
        String al = aliases.get(n);
        if (al != null) return al;
        if (n.length() > 2) {
            for (Map.Entry<String, String> e : byLabel.entrySet()) {
                if (e.getKey().contains(n) || n.contains(e.getKey())) return e.getValue();
            }
            for (Map.Entry<String, String> e : aliases.entrySet()) {
                if (e.getKey().contains(n) || n.contains(e.getKey())) return e.getValue();
            }
        }
        return null;
    }

    public static String labelOf(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable t) {
            return pkg;
        }
    }

    public static boolean launch(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            Intent i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            c.startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
