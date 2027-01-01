package com.tarek.teko;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.provider.Settings;

/**
 * Commands that need no accessibility service at all: opening an app, opening a settings
 * panel, volume. These keep working when Android has the control service switched off.
 */
final class Direct {

    private Direct() {
    }

    /** Returns a spoken result, or null when this command needs the control service. */
    static String run(Context c, Cmd cmd) {
        switch (cmd.type) {
            case Cmd.OPEN: {
                String pkg = Apps.find(c, cmd.arg);
                if (pkg == null) return "مش لاقي تطبيق اسمه " + cmd.arg;
                try {
                    Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
                    if (i == null) return "التطبيق ده مش بيتفتح من برّه";
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.startActivity(i);
                    return "فتحت " + Apps.labelOf(c, pkg);
                } catch (Throwable t) {
                    return "مش قادر أفتح " + cmd.arg;
                }
            }
            case Cmd.WIFI:
                return panel(c, Settings.ACTION_WIFI_SETTINGS, "فتحت الشبكة");
            case Cmd.BLUETOOTH:
                return panel(c, Settings.ACTION_BLUETOOTH_SETTINGS, "فتحت البلوتوث");
            case Cmd.VOL_UP: {
                AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
                return "علّيت الصوت";
            }
            case Cmd.VOL_DOWN: {
                AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                return "وطّيت الصوت";
            }
            default:
                return null;
        }
    }

    private static String panel(Context c, String action, String ok) {
        try {
            Intent i = new Intent(action);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return ok;
        } catch (Throwable t) {
            return "مش قادر أفتح الإعدادات";
        }
    }
}
