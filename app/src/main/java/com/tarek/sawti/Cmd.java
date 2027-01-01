package com.tarek.sawti;

/** Arabic command parser: turns what was heard into one action. */
public class Cmd {
    public static final int UNKNOWN = 0, OPEN = 1, CLOSE = 2, BACK = 3, HOME = 4, RECENTS = 5,
            NOTIF = 6, READ = 7, LOCK = 8, VOL_UP = 9, VOL_DOWN = 10, ZOOM_IN = 11, ZOOM_OUT = 12,
            SCROLL_UP = 13, SCROLL_DOWN = 14, SCROLL_LEFT = 15, SCROLL_RIGHT = 16, CLICK = 17,
            TYPE = 18, WIFI = 19, BLUETOOTH = 20, STOP_TTS = 21;

    public int type = UNKNOWN;
    public String arg = "";
    public String raw = "";

    public static String norm(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x064B && c <= 0x0652) continue;      // tashkeel
            if (c == 0x0640) continue;                      // tatweel
            char x = c;
            if (x == '\u0623' || x == '\u0625' || x == '\u0622' || x == '\u0671') x = '\u0627';
            else if (x == '\u0649') x = '\u064A';
            else if (x == '\u0629') x = '\u0647';
            else if (x == '\u0624') x = '\u0648';
            else if (x == '\u0626') x = '\u064A';
            if (Character.isLetterOrDigit(x) || x == ' ') b.append(x);
        }
        return b.toString().toLowerCase().trim().replaceAll("\\s+", " ");
    }

    public static String compact(String s) {
        return norm(s).replace(" ", "");
    }

    private static boolean has(String t, String... words) {
        for (String w : words) if (t.contains(norm(w))) return true;
        return false;
    }

    private static boolean starts(String t, String... words) {
        for (String w : words) {
            String n = norm(w);
            if (t.equals(n) || t.startsWith(n + " ")) return true;
        }
        return false;
    }

    private static String clean(String s) {
        if (s == null) return "";
        String[] junk = {norm("على"), norm("في"), norm("الى"), norm("عن"), norm("تطبيق"), norm("برنامج"), norm("ابلكيشن"), norm("شاشة"), norm("ده"), norm("دي")};
        String out = s.trim();
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String j : junk) {
                if (out.equals(j)) { out = ""; changed = true; }
                else if (out.startsWith(j + " ")) { out = out.substring(j.length()).trim(); changed = true; }
            }
        }
        return out;
    }

    public static Cmd parse(String input) {
        Cmd c = new Cmd();
        c.raw = input == null ? "" : input;
        String t = norm(input);
        if (t.isEmpty()) return c;

        // قفل الشاشة
        if (t.contains("قفل الشاشه") || t.contains("اقفل الشاشه") || (t.contains("الشاشه") && starts(t, "اقفل", "قفل"))) {
            c.type = LOCK;
            return c;
        }
        if (t.equals("اسكت") || t.contains("بطل كلام") || t.contains("اقفل الصوت") || t.equals("سكوت")) {
            c.type = STOP_TTS;
            return c;
        }
        // الصوت
        if (has(t, "الصوت", "صوت")) {
            if (has(t, "وطي", "اوطي", "اخفض", "اقل", "هدي", "هدي")) { c.type = VOL_DOWN; return c; }
            if (has(t, "علي", "اعلي", "ارفع", "زود", "كبر")) { c.type = VOL_UP; return c; }
            if (has(t, "مايوت", "اسكت", "اقفل")) { c.type = STOP_TTS; return c; }
        }
        // واي فاي / بلوتوث
        if (has(t, "واي فاي", "وايفاي", "wifi", "الشبكه", "النت")) { c.type = WIFI; return c; }
        if (has(t, "بلوتوث", "bluetooth")) { c.type = BLUETOOTH; return c; }

        // فتح تطبيق
        if (starts(t, "افتح", "افتحلي", "افتحل", "افتحلى", "خش", "ادخل", "شغل", "روح", "اذهب", "هات", "جيب", "افتحو")) {
            String first = t.split(" ")[0];
            c.arg = clean(t.substring(first.length()).trim());
            c.type = c.arg.isEmpty() ? UNKNOWN : OPEN;
            return c;
        }
        // قفل تطبيق
        if (starts(t, "اقفل", "اقفلي", "غلق", "اخرج", "اطلع", "خروج", "اقفلو")) {
            String first = t.split(" ")[0];
            c.arg = clean(t.substring(first.length()).trim());
            c.type = CLOSE;
            return c;
        }
        // رجوع
        if (starts(t, "ارجع", "ارجعي", "رجوع", "باك", "ورا", "ارجعلي") || t.equals("رجوع")) { c.type = BACK; return c; }
        // الرئيسية
        if (starts(t, "الرئيسيه", "هوم", "رئيسيه", "هومي") || t.contains("الشاشه الرئيسيه")) { c.type = HOME; return c; }
        // المهام
        if (starts(t, "المهام", "التطبيقات", "الريكوتس", "ريكوتس") || t.contains("التطبيقات الاخيره") || t.contains("التطبيقات المفتوحه")) { c.type = RECENTS; return c; }
        // الإشعارات
        if (has(t, "الاشعارات", "اشعارات", "نوتيفيكيشن", "التنبيهات")) { c.type = NOTIF; return c; }
        // اقرأ الشاشة
        if (starts(t, "اقرا", "اقرالي", "اقراها", "اقراه", "قولي", "قول", "قولى", "سمعني", "وريني", "ايه") ||
                has(t, "اقرا الشاشه", "اللي على الشاشه", "اللي في الشاشه", "الشاشه فيها ايه")) { c.type = READ; return c; }
        // اكتب
        if (starts(t, "اكتب", "اكتبلي", "اكتبل", "اكتبى", "اكتبو")) {
            String first = t.split(" ")[0];
            c.arg = clean(t.substring(first.length()).trim());
            c.type = c.arg.isEmpty() ? UNKNOWN : TYPE;
            return c;
        }
        // اضغط
        if (starts(t, "اضغط", "دوس", "كليك", "اضغطي", "دوسي", "اضغطلي", "دوسلي", "اضغطو")) {
            String first = t.split(" ")[0];
            c.arg = clean(t.substring(first.length()).trim());
            c.type = CLICK;
            return c;
        }
        // سحب / سكرول
        if (starts(t, "اسحب", "سكرول", "انزل", "اطلع", "حرك", "لف", "زحلق")) {
            if (has(t, "فوق", "لفوق", "اعلى", "للاعلى")) { c.type = SCROLL_UP; return c; }
            if (has(t, "تحت", "لتحت", "اسفل", "للاسفل")) { c.type = SCROLL_DOWN; return c; }
            if (has(t, "يمين", "لليمين")) { c.type = SCROLL_RIGHT; return c; }
            if (has(t, "شمال", "للشمال", "يسار")) { c.type = SCROLL_LEFT; return c; }
            c.type = SCROLL_DOWN;
            return c;
        }
        // زوم
        if (has(t, "زوم", "zoom")) {
            if (has(t, "صغر", "تصغير", "بعد", "اخرج")) { c.type = ZOOM_OUT; return c; }
            c.type = ZOOM_IN;
            return c;
        }
        if (starts(t, "كبر", "كبرلي", "بسط", "قرب")) { c.type = ZOOM_IN; return c; }
        if (starts(t, "صغر", "صغرلي", "بعد")) { c.type = ZOOM_OUT; return c; }
        // كلمة واحدة
        if (t.equals("رجوع") || t.equals("باك")) { c.type = BACK; return c; }
        if (t.equals("هوم")) { c.type = HOME; return c; }
        return c;
    }
}
