package com.tarek.sawti;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a free Egyptian-Arabic sentence into ONE action, using the on-device model.
 *
 * The model is only allowed to fill a fixed schema: it picks one of the actions below and
 * fills its slots. Anything else is rejected by {@link #parse}. It never invents a contact
 * name: contacts come from the phone and are passed in as a closed list.
 */
final class Planner {

    static final String A_OPEN = "open_app";
    static final String A_TAP = "tap";
    static final String A_TYPE = "type_text";
    static final String A_SEND = "send_message";
    static final String A_SHOT = "screenshot";
    static final String A_COPY = "copy_screen_text";
    static final String A_SCROLL = "scroll";
    static final String A_BACK = "back";
    static final String A_HOME = "home";
    static final String A_ASK = "ask";

    /** One parsed action. */
    static final class Act {
        String action = A_ASK;
        String name = "";      // open_app: app name
        String text = "";      // tap: label, type_text: text, send: message
        String app = "";       // send: app name
        String contact = "";   // send: contact name
        String direction = ""; // scroll
        String question = "";  // ask
        boolean valid;
    }

    private static final String SYSTEM = String.join("\n",
            "أنت مساعد على تليفون أندرويد، بتفهم الكلام المصري.",
            "مهمتك تفهم جملة المستخدم وتطلع أمر واحد بس بشكل JSON.",
            "",
            "الأوامر المسموحة:",
            "{\"action\":\"open_app\",\"args\":{\"name\":\"<اسم التطبيق>\"}}",
            "{\"action\":\"tap\",\"args\":{\"text\":\"<نص الزرار>\"}}",
            "{\"action\":\"type_text\",\"args\":{\"text\":\"<النص>\"}}",
            "{\"action\":\"send_message\",\"args\":{\"app\":\"<التطبيق>\",\"contact\":\"<اسم من القائمة>\",\"text\":\"<نص الرسالة>\"}}",
            "{\"action\":\"screenshot\",\"args\":{}}",
            "{\"action\":\"copy_screen_text\",\"args\":{}}",
            "{\"action\":\"scroll\",\"args\":{\"direction\":\"<up|down|left|right>\"}}",
            "{\"action\":\"back\",\"args\":{}}",
            "{\"action\":\"home\",\"args\":{}}",
            "{\"action\":\"ask\",\"args\":{\"question\":\"<سؤالك>\"}}",
            "",
            "أمثلة:",
            "المستخدم: افتح يوتيوب",
            "{\"action\":\"open_app\",\"args\":{\"name\":\"يوتيوب\"}}",
            "المستخدم: ابعت لمحمد على واتساب إني هتأخر",
            "{\"action\":\"send_message\",\"args\":{\"app\":\"واتساب\",\"contact\":\"محمد\",\"text\":\"إني هتأخر\"}}",
            "المستخدم: كلم ماما على واتساب وقولها هتأخر",
            "{\"action\":\"send_message\",\"args\":{\"app\":\"واتساب\",\"contact\":\"ماما\",\"text\":\"هتأخر\"}}",
            "المستخدم: انسخ الكلام اللي على الشاشة",
            "{\"action\":\"copy_screen_text\",\"args\":{}}",
            "المستخدم: اعمل اللي قلتلك عليه امبارح",
            "{\"action\":\"ask\",\"args\":{\"question\":\"تقصد إيه بالظبط؟\"}}",
            "",
            "قواعد صارمة:",
            "١) رد بـJSON بس، من غير أي كلام قبله أو بعده.",
            "٢) الكلمة اللي بتبدأ بـ«افتح» أو «شغّل» معناها open_app، مش أي أمر تاني.",
            "٣) استخدم بس أسماء جهات الاتصال اللي في القائمة. لو الاسم مش في القائمة استخدم ask.",
            "٤) متخترعش أسماء ولا إيميلات ولا أرقام، ومتنسخش النص اللي بين <>.",
            "٥) لو الأمر ناقص أو مش واضح استخدم ask واسأل سؤال قصير.",
            "٦) أمر واحد بس. لو الطلب فيه حاجتين، اختار الأولى واسأل عن التانية.");

    private Planner() {
    }

    static String buildPrompt(String spoken, List<String> contacts, String screenText) {
        StringBuilder sb = new StringBuilder();
        sb.append("<|im_start|>system\n").append(SYSTEM).append("<|im_end|>\n");
        sb.append("<|im_start|>user\n");
        sb.append("جهات الاتصال: ").append(toJsonArray(contacts)).append('\n');
        if (screenText != null && !screenText.isEmpty()) {
            String cut = screenText.length() > 1200 ? screenText.substring(0, 1200) : screenText;
            sb.append("اللي على الشاشة: ").append(cut.replace('\n', ' ')).append('\n');
        }
        sb.append("المستخدم قال: ").append(spoken).append('\n');
        sb.append("<|im_end|>\n<|im_start|>assistant\n");
        return sb.toString();
    }

    private static String toJsonArray(List<String> names) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) b.append(',');
            b.append('"').append(names.get(i).replace("\"", "")).append('"');
        }
        return b.append(']').toString();
    }

    /** Extracts the first JSON object from the model output and validates it. */
    static Act parse(String raw) {
        Act a = new Act();
        if (raw == null) {
            return a;
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return a;
        }
        String json = raw.substring(start, end + 1);
        JSONObject o;
        try {
            o = new JSONObject(json);
        } catch (Exception e) {
            return a;
        }
        String action = o.optString("action", "");
        JSONObject args = o.optJSONObject("args");
        if (args == null) {
            args = o;
        }
        a.action = action;
        a.name = args.optString("name", "");
        a.text = args.optString("text", "");
        a.app = args.optString("app", "");
        a.contact = args.optString("contact", "");
        a.direction = args.optString("direction", "");
        a.question = args.optString("question", "");

        switch (action) {
            case A_OPEN:
                a.valid = !a.name.isEmpty();
                break;
            case A_TAP:
            case A_TYPE:
                a.valid = !a.text.isEmpty();
                break;
            case A_SEND:
                a.valid = !a.contact.isEmpty() && !a.text.isEmpty();
                break;
            case A_SHOT:
            case A_COPY:
            case A_BACK:
            case A_HOME:
                a.valid = true;
                break;
            case A_SCROLL:
                if (a.direction.isEmpty()) a.direction = "down";
                a.valid = true;
                break;
            case A_ASK:
                if (a.question.isEmpty()) a.question = "مش فهمت، قول تاني";
                a.valid = true;
                break;
            default:
                a.valid = false;
                break;
        }
        if (!a.valid) {
            a.action = A_ASK;
            a.question = "مش فهمت، قول تاني";
            a.valid = true;
        }
        return a;
    }

    /** True when the sentence looks like more than one command; those go to the cloud path. */
    static boolean looksComplex(String spoken) {
        String t = Cmd.norm(spoken);
        if (t.isEmpty()) return false;
        String[] chained = {"وبعدين", "و بعد كده", "وكمان", "وبعدها", "ثم"};
        for (String w : chained) if (t.contains(Cmd.norm(w))) return true;
        int verbs = 0;
        String[] v = {"افتح", "ابعت", "انسخ", "خد", "اضغط", "دوس", "اكتب", "روح", "اقفل", "ارسل", "كلم", "اعمل", "شغل", "سجل", "صور"};
        for (String x : v) if (t.contains(Cmd.norm(x))) verbs++;
        if (verbs >= 2) return true;
        return t.split(" ").length > 14;
    }

    static List<String> emptyContacts() {
        return new ArrayList<>();
    }
}
