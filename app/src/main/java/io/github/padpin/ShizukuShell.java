package io.github.padpin;

import android.content.pm.PackageManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

import rikka.shizuku.Shizuku;

/** Small helpers around Shizuku. Commands run with Shizuku's identity (shell, or root if Shizuku was started by root). */
final class ShizukuShell {

    private ShizukuShell() {}

    static boolean isRunning() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean hasPermission() {
        try {
            return isRunning()
                    && !Shizuku.isPreV11()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    static int uid() {
        try {
            return Shizuku.getUid();
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * Starts a process through Shizuku. Shizuku 13 hides newProcess(); it still exists and is
     * the simplest way to stream a command's output, so it is called by reflection here.
     */
    static Process newProcess(String[] cmd) throws Exception {
        Method m = Shizuku.class.getDeclaredMethod(
                "newProcess", String[].class, String[].class, String.class);
        m.setAccessible(true);
        return (Process) m.invoke(null, cmd, null, null);
    }

    /**
     * Runs a short shell script, optionally feeding it stdin, and returns its combined output.
     * Gives up after {@code timeoutSec} seconds so a stuck command can't hang the app.
     * Call from a background thread.
     */
    static String run(String script, InputStream stdin, int timeoutSec) throws Exception {
        Process p = newProcess(new String[]{"sh", "-c", "exec 2>&1; " + script});
        final ByteArrayOutputStream bo = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) {
                    synchronized (bo) {
                        if (bo.size() < 1024 * 1024) bo.write(b, 0, n);
                    }
                }
            } catch (IOException ignored) {
            }
        }, "padpin-shell-out");
        reader.start();
        try (OutputStream out = p.getOutputStream()) {
            if (stdin != null) {
                byte[] b = new byte[65536];
                int n;
                while ((n = stdin.read(b)) > 0) out.write(b, 0, n);
            }
        } finally {
            if (stdin != null) stdin.close();
        }
        // Shizuku's process object doesn't support waitFor(timeout), so wait on a thread instead.
        Thread waiter = new Thread(() -> {
            try {
                p.waitFor();
            } catch (InterruptedException ignored) {
            }
        }, "padpin-shell-wait");
        waiter.start();
        waiter.join(timeoutSec * 1000L);
        boolean done = !waiter.isAlive();
        reader.join(done ? 2000 : 200);
        String result;
        synchronized (bo) {
            result = new String(bo.toByteArray(), StandardCharsets.UTF_8);
        }
        if (!done) {
            p.destroy();
            result += "\n(command timed out after " + timeoutSec + " s)";
        }
        return result;
    }
}
