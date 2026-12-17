package io.github.padpin;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** After a restart, starts the helper once Shizuku is available (if auto-start is on). */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        final Thread worker = AutoStart.maybeStart(context);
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
