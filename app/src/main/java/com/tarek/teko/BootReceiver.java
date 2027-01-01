package com.tarek.teko;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Starts the always-on listener again after a restart, when the owner had it on.
 * Android 14 may refuse a microphone foreground service started from boot; the
 * failure is swallowed and the service simply starts the next time Teko is opened.
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        try {
            if (!Cloud.prefs(c).getBoolean("listen_on", false)) return;
            if (!ModelHolder.onDisk(c)) return;
            ListenService.start(c);
        } catch (Throwable ignored) {
        }
    }
}
