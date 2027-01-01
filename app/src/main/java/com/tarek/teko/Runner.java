package com.tarek.teko;

import android.content.Context;

/**
 * One entry point for a spoken command. Uses the accessibility service when it is on,
 * and falls back to plain intents for the commands that do not need it.
 */
final class Runner {

    private Runner() {
    }

    static String run(Context c, String spoken) {
        String result;
        VoiceService svc = VoiceService.get();
        if (svc != null) {
            result = svc.run(spoken);
        } else {
            Cmd cmd = Cmd.parse(spoken);
            String direct = Direct.run(c, cmd);
            result = direct != null ? direct : "خدمة التحكم محتاجة تفعيل مرة واحدة عشان الأمر ده.";
        }
        if (result == null || !result.startsWith("بفكر")) {
            History.add(c, spoken, result);
        }
        return result;
    }
}
