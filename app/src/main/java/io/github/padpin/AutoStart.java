package io.github.padpin;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Restarts the helper when it should be running but isn't (for example after a reboot).
 * Only acts if "start automatically" is on and the user last tapped Start helper
 * (not Stop helper or Dry run).
 */
final class AutoStart {

    private AutoStart() {}

    private static final AtomicBoolean busy = new AtomicBoolean();

    /**
     * After an app update: if the helper was meant to be running, restart it so it runs the new
     * code (the old helper keeps running the old copy otherwise). Doesn't need auto-start on.
     */
    static Thread restartAfterUpdate(Context ctx) {
        final Context app = ctx.getApplicationContext();
        SharedPreferences p = HelperLauncher.prefs(app);
        if (!p.getBoolean("helperWanted", false) || HelperLauncher.mapping(p).isEmpty()) return null;
        if (!busy.compareAndSet(false, true)) return null;
        Thread t = new Thread(() -> {
            try {
                for (int i = 0; i < 10 && !ShizukuShell.hasPermission(); i++) SystemClock.sleep(2000);
                if (!ShizukuShell.hasPermission()) return; // the app shows "restart needed" instead
                HelperLauncher.start(app, false);
            } catch (Throwable ignored) {
            } finally {
                busy.set(false);
            }
        }, "padpin-update-restart");
        t.start();
        return t;
    }

    /** Returns the worker thread, or null if nothing needs doing. */
    static Thread maybeStart(Context ctx) {
        final Context app = ctx.getApplicationContext();
        SharedPreferences p = HelperLauncher.prefs(app);
        if (!p.getBoolean("autoStart", false) || !p.getBoolean("helperWanted", false)) return null;
        if (HelperLauncher.mapping(p).isEmpty()) return null;
        if (!busy.compareAndSet(false, true)) return null;
        Thread t = new Thread(() -> {
            try {
                // Shizuku may still be starting; wait up to ~50 s for it.
                for (int i = 0; i < 25 && !ShizukuShell.hasPermission(); i++) SystemClock.sleep(2000);
                if (!ShizukuShell.hasPermission()) return;
                if (HelperLauncher.isRunning()) return;
                HelperLauncher.start(app, false);
            } catch (Throwable ignored) {
            } finally {
                busy.set(false);
            }
        }, "padpin-autostart");
        t.start();
        return t;
    }
}
