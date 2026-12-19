package io.github.padpin;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * After a restart, starts the helper once Shizuku is available (if auto-start is on).
 * After PadPIN is updated, restarts a running helper so it uses the new version.
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        final Thread worker;
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            worker = AutoStart.maybeStart(context);
        } else if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            worker = AutoStart.restartAfterUpdate(context);
        } else {
            return;
        }
        if (worker == null) return;
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                worker.join(55_000);
            } catch (InterruptedException ignored) {
            } finally {
                pending.finish();
            }
        }, "padpin-boot").start();
    }
}
