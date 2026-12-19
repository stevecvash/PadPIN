package io.github.padpin;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Starts, stops and inspects the background helper through Shizuku. Call from a background thread. */
final class HelperLauncher {

    private HelperLauncher() {}

    static final String D = "/data/local/tmp/padpin";

    private static final String ALIVE = "P=$(cat " + D + "/pid 2>/dev/null); "
            + "[ -n \"$P\" ] && grep -qE 'padpin|app_process' /proc/$P/cmdline 2>/dev/null";

    static final String STATUS_SCRIPT = "if " + ALIVE + "; then echo \"Helper: RUNNING (pid $P)\"; "
            + "else echo 'Helper: not running'; fi; "
            + "echo \"Status: $(cat " + D + "/status 2>/dev/null)\"; "
            + "echo '--- helper log (latest) ---'; tail -n 40 " + D + "/helper.log 2>/dev/null; "
            + "tail -n 5 " + D + "/helper.out 2>/dev/null";

    // Bracketed patterns so pkill doesn't match this script's own command line.
    private static final String KILL_SCRIPT = "pkill -f 'padpin-helpe[r]'; pkill -f 'io.github.padpin.Helpe[r]'; "
            + "sleep 1; rm -f " + D + "/pid " + D + "/status";

    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("padpin", Context.MODE_PRIVATE);
    }

    static Map<String, Integer> mapping(SharedPreferences p) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (String b : Buttons.MAPPABLE) {
            int d = p.getInt("map_" + b, -1);
            if (d >= 0 && d <= 9) m.put(b, d);
        }
        return m;
    }

    static int autoLen(SharedPreferences p) {
        if (!p.getBoolean("autoOn", false)) return 0;
        int n = p.getInt("autoLen", 6);
        return n >= 4 && n <= 16 ? n : 0;
    }

    static String buildConfig(SharedPreferences p, boolean dry) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : mapping(p).entrySet()) {
            sb.append("map.").append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        sb.append("autoLen=").append(autoLen(p)).append('\n');
        sb.append("dry=").append(dry).append('\n');
        sb.append("grab=").append(p.getBoolean("grab", true)).append('\n');
        sb.append("haptics=").append(p.getBoolean("haptics", true)).append('\n');
        sb.append("hapticPct=").append(hapticPct(p)).append('\n');
        sb.append("typing=").append(p.getBoolean("liveTyping", true) ? "live" : "collect").append('\n');
        sb.append("autoOpen=").append(p.getBoolean("autoOpen", true)).append('\n');
        sb.append("timeoutSec=10\n");
        return sb.toString();
    }

    /** Vibration strength slider, 10-100 %. */
    static int hapticPct(SharedPreferences p) {
        return Math.max(10, Math.min(100, p.getInt("hapticPct", 70)));
    }

    static String appVersion(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    /** Version of the running helper ("" if unknown, e.g. a helper from before v0.7.1), or null if not running. */
    static String runningVersion() throws Exception {
        String out = ShizukuShell.run("if " + ALIVE + "; then echo \"RUNNING:$(cat " + D
                + "/version 2>/dev/null)\"; fi", null, 10).trim();
        int i = out.indexOf("RUNNING:");
        return i < 0 ? null : out.substring(i + "RUNNING:".length()).trim();
    }

    static boolean isRunning() throws Exception {
        return ShizukuShell.run("if " + ALIVE + "; then echo YES; fi", null, 10).contains("YES");
    }

    /** Copies the app and grab tool into place, writes the config and (re)starts the helper. */
    static String start(Context c, boolean dry) throws Exception {
        StringBuilder out = new StringBuilder();
        SharedPreferences p = prefs(c);
        String config = buildConfig(p, dry) + "version=" + appVersion(c) + "\n";

        // umask 077 + chmod: only the shell user (the helper itself) can read these files.
        ShizukuShell.run("umask 077; mkdir -p " + D + " && chmod 700 " + D + " && rm -f " + D + "/stop && cat > " + D
                + "/padpin.apk.tmp && mv " + D + "/padpin.apk.tmp " + D + "/padpin.apk",
                new FileInputStream(c.getApplicationInfo().sourceDir), 30);

        InputStream grabTool = null;
        try {
            grabTool = c.getAssets().open("padgrab");
        } catch (IOException e) {
            out.append("Note: this build has no grab tool, so the lock screen will still see the controller.\n");
        }
        if (grabTool != null) {
            String r = ShizukuShell.run("umask 077; cat > " + D + "/padgrab.tmp && chmod 700 " + D + "/padgrab.tmp && mv "
                    + D + "/padgrab.tmp " + D + "/padgrab && echo ok", grabTool, 15);
            if (!r.contains("ok")) out.append("Couldn't install the grab tool: ").append(r.trim()).append('\n');
        }

        ShizukuShell.run("umask 077; cat > " + D + "/config.properties",
                new ByteArrayInputStream(config.getBytes(StandardCharsets.UTF_8)), 10);
        ShizukuShell.run(KILL_SCRIPT + "; umask 077; : > " + D + "/helper.log", null, 15);
        // Subshell + & so the helper is fully detached and this command returns at once.
        ShizukuShell.run("umask 077; cd " + D + " && ( CLASSPATH=" + D + "/padpin.apk setsid app_process"
                + " /system/bin --nice-name=padpin-helper io.github.padpin.Helper " + D
                + " > " + D + "/helper.out 2>&1 < /dev/null & ); chmod -R go-rwx " + D + "; echo launched", null, 10);
        Thread.sleep(2000);
        out.append(ShizukuShell.run(STATUS_SCRIPT, null, 10).trim());

        p.edit().putBoolean("helperWanted", !dry).apply();
        return out.toString();
    }

    static String stop(Context c) throws Exception {
        prefs(c).edit().putBoolean("helperWanted", false).apply();
        // Show the final log once, then wipe it so nothing (dry-run presses included) stays on disk.
        return ShizukuShell.run(KILL_SCRIPT + "; touch " + D + "/stop; " + STATUS_SCRIPT
                + "; : > " + D + "/helper.log", null, 15).trim();
    }

    static String status() throws Exception {
        return ShizukuShell.run(STATUS_SCRIPT, null, 10).trim();
    }
}
