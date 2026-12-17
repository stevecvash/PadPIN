package io.github.padpin;

import android.content.Context;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuProvider;

/**
 * Shizuku's provider, plus a hook: whenever Shizuku hands this app its connection
 * (for example when Shizuku is started after a reboot), restart the helper if it
 * should be running.
 */
public class PadPinShizukuProvider extends ShizukuProvider {

    @Override
    public boolean onCreate() {
        boolean result = super.onCreate();
        final Context c = getContext();
        if (c != null) {
            Shizuku.addBinderReceivedListenerSticky(() -> AutoStart.maybeStart(c));
        }
        return result;
    }
}
