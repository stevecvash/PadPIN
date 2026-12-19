package io.github.padpin;

import android.os.SystemClock;
import android.view.KeyEvent;

import java.io.BufferedReader;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Background unlock helper. Started by the app through Shizuku with:
 *   CLASSPATH=<dir>/padpin.apk app_process /system/bin io.github.padpin.Helper <dir>
 * so it runs as the shell user, independent of the app.
 *
 * It reads the built-in controller directly, turns presses into digits only while the
 * lock screen is showing, and on submit opens Android's own PIN pad and types them.
 * Android verifies the PIN. The PIN itself is never stored; in live mode no button
 * names or digits are written to the log.
 */
public final class Helper {

    private static File dir;
    private static final Map<String, Integer> map = new HashMap<>();
    private static int autoLen;
    private static boolean dry;
    private static long timeoutMs;
    private static boolean grabEnabled;
    private static String version = "";
    private static boolean haptics;
    private static boolean live = true;      // type each press immediately
    private static boolean autoOpen = true;  // open the PIN pad as soon as the device wakes
    private static volatile long wakeEventAt; // when the last power/lid event happened (0 = handled)
    private static boolean padOpen;          // live mode: PIN pad opened and cleared for this attempt
    private static int liveCount;            // live mode: digits typed in this attempt
    private static final ExecutorService typer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "padpin-typer");
        t.setDaemon(true);
        return t;
    });
    private static int hapticPct = 70;
    private static boolean useOldVibratorCmd;
    private static final ExecutorService buzzer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "padpin-buzz");
        t.setDaemon(true);
        return t;
    });

    private static final int BUZZ_DIGIT = 1;
    private static final int BUZZ_CLEAR = 2;
    private static final int BUZZ_SUBMIT = 3;


    private static final StringBuilder buf = new StringBuilder();
    private static long lastPressMs;

    private static boolean lockKnown;
    private static boolean locked;
    private static long lockCheckedAt;
    private static volatile boolean wakeHint = true;
    private static boolean loggedIgnore;

    private static final Set<String> watched = Collections.synchronizedSet(new HashSet<>());

    private Helper() {}

    public static void main(String[] args) {
        dir = new File(args.length > 0 ? args[0] : "/data/local/tmp/padpin");
        try {
            writeFile("pid", String.valueOf(android.os.Process.myPid()));
            loadConfig();
            writeFile("version", version);
            log("helper started (PadPIN " + (version.isEmpty() ? "?" : version) + ") - "
                    + (dry ? "DRY RUN (nothing is typed)" : "live")
                    + ", auto-submit " + (autoLen > 0 ? "after " + autoLen + " digits" : "off")
                    + ", " + map.size() + " buttons mapped"
                    + ", hide controller on lock screen " + (grabEnabled ? "on" : "off")
                    + ", typing " + (live ? "live" : "collect, then submit")
                    + ", PIN pad on wake " + (autoOpen ? "on" : "off")
                    + ", vibration " + (haptics ? "on (strength " + hapticPct + "%)" : "off"));
            String why = KeyInjector.init();
            log(why == null
                    ? "fast typing ready" + (KeyInjector.canTargetDisplay() ? ", typing goes to the main screen" : "")
                    : "fast typing unavailable (" + why + ") - using the input command");
            startStopWatcher();
            startLockMonitor();
            startWakeWatchers();
            controllerLoop();
        } catch (Throwable t) {
            log("helper crashed: " + t);
            status("crashed: " + t);
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------ config

    private static void loadConfig() throws IOException {
        Properties p = new Properties();
        try (FileInputStream in = new FileInputStream(new File(dir, "config.properties"))) {
            p.load(in);
        }
        for (String b : Buttons.MAPPABLE) {
            String v = p.getProperty("map." + b);
            if (v == null) continue;
            try {
                int d = Integer.parseInt(v.trim());
                if (d >= 0 && d <= 9) map.put(b, d);
            } catch (NumberFormatException ignored) {
            }
        }
        autoLen = parseInt(p.getProperty("autoLen"), 0);
        dry = "true".equals(p.getProperty("dry"));
        timeoutMs = parseInt(p.getProperty("timeoutSec"), 10) * 1000L;
        grabEnabled = !"false".equals(p.getProperty("grab"));
        version = p.getProperty("version", "");
        haptics = !"false".equals(p.getProperty("haptics"));
        live = !"collect".equals(p.getProperty("typing"));
        autoOpen = !"false".equals(p.getProperty("autoOpen"));
        hapticPct = Math.max(10, Math.min(100, parseInt(p.getProperty("hapticPct"), 70)));
    }

    private static int parseInt(String s, int def) {
        try {
            return s == null ? def : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    // ------------------------------------------------------------------ input devices

    private static String sys(String event, String rel) {
        try (FileInputStream in = new FileInputStream("/sys/class/input/" + event + "/device/" + rel)) {
            byte[] b = new byte[256];
            int n = in.read(b);
            return n > 0 ? new String(b, 0, n, StandardCharsets.UTF_8).trim() : "";
        } catch (IOException e) {
            return "";
        }
    }

    private static List<String> events() {
        List<String> out = new ArrayList<>();
        String[] names = new File("/sys/class/input").list();
        if (names == null) return out;
        for (String n : names) if (n.startsWith("event")) out.add(n);
        return out;
    }

    private static int hexId(String ev, String rel) {
        try {
            return Integer.parseInt(sys(ev, rel), 16);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Tests one bit of a capability bitmap from /sys (space-separated hex words, most
     * significant first; words are 64-bit on 64-bit kernels).
     */
    private static boolean hasBit(String bitmap, int bit) {
        if (bitmap == null || bitmap.isEmpty()) return false;
        String[] words = bitmap.trim().split("\\s+");
        int wordBits = System.getProperty("os.arch", "").contains("64") ? 64 : 32;
        int idx = words.length - 1 - bit / wordBits;
        if (idx < 0) return false;
        try {
            long w = Long.parseUnsignedLong(words[idx], 16);
            return ((w >>> (bit % wordBits)) & 1L) != 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** A controller is any input device with gamepad face buttons (BTN_SOUTH or BTN_EAST). */
    private static boolean isGamepad(String ev) {
        String keys = sys(ev, "capabilities/key");
        return hasBit(keys, 304) || hasBit(keys, 305);
    }

    /** One connected controller and its reader. */
    private static final class Pad {
        final String ev;
        final String name;
        final int vendor;
        final int product;
        final boolean swap;
        final KeyLayout layout;
        final boolean triggerKeys;                 // L2/R2 send key presses (so ignore their axes)
        final Map<Integer, int[]> ranges = new HashMap<>(); // axis code -> {min, max}
        OutputStream grabCtl;
        boolean grabbed;

        Pad(String ev) {
            this.ev = ev;
            name = sys(ev, "name");
            vendor = hexId(ev, "id/vendor");
            product = hexId(ev, "id/product");
            swap = Buttons.retroidSwap(vendor, name);
            layout = KeyLayout.forDevice(vendor, product, hexId(ev, "id/version"), name);
            boolean tk = false;
            for (String k : layout.keys.values()) {
                if ("BUTTON_L2".equals(k) || "BUTTON_R2".equals(k)) tk = true;
            }
            triggerKeys = tk;
            readRanges();
        }

        /** Axis ranges from getevent, so analog triggers can count as pressed past halfway. */
        private void readRanges() {
            String out = exec("/system/bin/getevent", "-p", "/dev/input/" + ev);
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("([0-9a-f]{4})\\s*:\\s*value -?\\d+, min (-?\\d+), max (-?\\d+)")
                    .matcher(out);
            while (m.find()) {
                try {
                    ranges.put(Integer.parseInt(m.group(1), 16),
                            new int[]{Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))});
                } catch (NumberFormatException ignored) {
                }
            }
        }

        String describe() {
            String layoutName = layout.file.isEmpty() ? "none" : new File(layout.file).getName();
            return ev + " \"" + name + "\" [" + String.format(Locale.US, "%04x:%04x", vendor, product)
                    + "] layout file: " + layoutName + (swap ? ", Retroid Xbox-layout fix on" : "");
        }
    }

    private static final Map<String, Pad> pads = new java.util.concurrent.ConcurrentHashMap<>();
    private static boolean grabbedAny;

    /** Watches for controllers being connected or disconnected (built-in, USB or Bluetooth). */
    private static void controllerLoop() throws InterruptedException {
        boolean announcedNone = false;
        while (true) {
            for (String ev : events()) {
                if (pads.containsKey(ev) || !isGamepad(ev)) continue;
                Pad pad = new Pad(ev);
                pads.put(ev, pad);
                log("controller connected: " + pad.describe());
                Thread t = new Thread(() -> {
                    try {
                        readController(pad);
                    } catch (IOException e) {
                        // device went away
                    } finally {
                        pads.remove(pad.ev);
                        synchronized (Helper.class) {
                            recomputeGrabbed();
                        }
                        log("controller disconnected: " + pad.ev + " \"" + pad.name + "\"");
                        updateStatus();
                    }
                }, "padpin-pad-" + ev);
                t.setDaemon(true);
                t.start();
                announcedNone = false;
                updateStatus();
            }
            if (pads.isEmpty() && !announcedNone) {
                announcedNone = true;
                updateStatus();
            }
            Thread.sleep(2000);
        }
    }

    private static void updateStatus() {
        if (pads.isEmpty()) {
            status("waiting for a controller" + (dry ? " - DRY RUN" : ""));
            return;
        }
        StringBuilder sb = new StringBuilder("listening: ");
        boolean first = true;
        for (Pad p : pads.values()) {
            if (!first) sb.append("; ");
            first = false;
            sb.append(p.name).append(p.swap ? " (Xbox layout)" : "");
        }
        if (dry) sb.append(" - DRY RUN");
        status(sb.toString());
    }

    private static void readController(Pad pad) throws IOException {
        File tool = new File(dir, "padgrab");
        if (grabEnabled && tool.canExecute()) {
            Process gp = new ProcessBuilder(tool.getPath(), "/dev/input/" + pad.ev).start();
            Thread err = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(gp.getErrorStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) log("grab tool: " + line);
                } catch (IOException ignored) {
                }
            }, "padpin-grab-err");
            err.setDaemon(true);
            err.start();
            synchronized (Helper.class) {
                pad.grabCtl = gp.getOutputStream();
                pad.grabbed = false;
            }
            try {
                readEvents(pad, gp.getInputStream());
            } finally {
                synchronized (Helper.class) {
                    pad.grabCtl = null;
                    pad.grabbed = false;
                }
                gp.destroy();
            }
        } else {
            if (grabEnabled) log("grab tool not found - the lock screen will still see the controller");
            try (FileInputStream in = new FileInputStream("/dev/input/" + pad.ev)) {
                readEvents(pad, in);
            }
        }
    }

    private static void readEvents(Pad pad, InputStream in) throws IOException {
        int hatX = 0;
        int hatY = 0;
        boolean l2 = false;
        boolean r2 = false;
        byte[] e = new byte[24]; // struct input_event on 64-bit kernels
        while (true) {
            readFully(in, e);
            int type = u16(e, 16);
            int code = u16(e, 18);
            int value = s32(e, 20);
            String b = null;
            if (type == 1 && value == 1) {
                if (pad.layout.file.isEmpty()) {
                    b = Buttons.fromEvdevKey(code, pad.swap);
                } else {
                    b = Buttons.fromAndroidKeyName(pad.layout.keys.get(code), pad.swap);
                }
            } else if (type == 3 && code == 16) {          // ABS_HAT0X
                if (value != 0 && value != hatX) b = value < 0 ? "LEFT" : "RIGHT";
                hatX = value;
            } else if (type == 3 && code == 17) {          // ABS_HAT0Y
                if (value != 0 && value != hatY) b = value < 0 ? "UP" : "DOWN";
                hatY = value;
            } else if (type == 3 && !pad.triggerKeys) {
                // Analog-only triggers: count as a press once past halfway.
                String axis = pad.layout.axes.get(code);
                boolean left = "LTRIGGER".equals(axis) || "BRAKE".equals(axis);
                boolean right = "RTRIGGER".equals(axis) || "GAS".equals(axis);
                if (left || right) {
                    int[] range = pad.ranges.get(code);
                    int min = range != null ? range[0] : 0;
                    int max = range != null ? range[1] : 255;
                    boolean down = value > min + (max - min) / 2;
                    if (left) {
                        if (down && !l2) b = "L2";
                        l2 = down;
                    } else {
                        if (down && !r2) b = "R2";
                        r2 = down;
                    }
                }
            }
            if (b != null) onButton(b);
        }
    }

    /**
     * After power/lid events, and while the controller is hidden, keeps checking the lock
     * screen so the controller is hidden as soon as it appears and released as soon as
     * the device unlocks (by sequence or by touch).
     */
    private static void startLockMonitor() {
        Thread t = new Thread(() -> {
            while (true) {
                SystemClock.sleep(250);
                synchronized (Helper.class) {
                    boolean anyGrabbable = false;
                    for (Pad p : pads.values()) if (p.grabCtl != null && !p.grabbed) anyGrabbable = true;
                    if (wakeHint || grabbedAny || (grabEnabled && anyGrabbable && lockKnown && locked)) {
                        applyGrab(isLocked());
                    }
                    long at = wakeEventAt;
                    // Give the screen ~0.35 s to finish turning on (or off) before deciding.
                    if (at != 0 && SystemClock.elapsedRealtime() - at > 350) {
                        wakeEventAt = 0;
                        maybeOpenOnWake();
                    }
                }
            }
        }, "padpin-lock-monitor");
        t.setDaemon(true);
        t.start();
    }

    /** After a power/lid event: if the screen is now on and locked, go straight to the PIN pad. */
    private static void maybeOpenOnWake() {
        if (!autoOpen || dry || padOpen) return;
        if (!isLocked() || !screenOn()) return;
        applyGrab(true);
        padOpen = true;
        liveCount = 0;
        buf.setLength(0);
        typer.execute(() -> openPad(true));
        log("woke up - opened the PIN pad");
    }

    private static boolean screenOn() {
        String out = exec("/system/bin/dumpsys", "power");
        if (out.contains("mWakefulness=Awake")) return true;
        if (out.contains("mWakefulness=Asleep") || out.contains("mWakefulness=Dozing")) return false;
        return true; // unknown: assume on
    }

    /** Hides (or releases) every connected controller. */
    private static synchronized void applyGrab(boolean want) {
        if (!grabEnabled) return;
        boolean changed = false;
        for (Pad p : pads.values()) {
            if (p.grabCtl == null || p.grabbed == want) continue;
            try {
                p.grabCtl.write(want ? 'G' : 'U');
                p.grabCtl.flush();
                p.grabbed = want;
                changed = true;
            } catch (IOException e) {
                log("couldn't " + (want ? "hide" : "release") + " " + p.name + ": " + e.getMessage());
            }
        }
        recomputeGrabbed();
        if (changed) log(want ? "controller hidden from the lock screen" : "controller released");
    }

    private static void recomputeGrabbed() {
        boolean any = false;
        for (Pad p : pads.values()) if (p.grabbed) any = true;
        grabbedAny = any;
    }

    /**
     * Power key, wake gestures and lid events mean the screen may have locked or woken.
     * Watches every non-controller device that can send KEY_POWER or SW_LID.
     */
    private static void startWakeWatchers() {
        for (String ev : events()) {
            if (isGamepad(ev)) continue;
            boolean power = hasBit(sys(ev, "capabilities/key"), 116);
            boolean lid = hasBit(sys(ev, "capabilities/sw"), 0);
            if (!(power || lid) || !watched.add(ev)) continue;
            log("watching for wake-ups: " + ev + " \"" + sys(ev, "name") + "\""
                    + (power ? " (power)" : "") + (lid ? " (lid)" : ""));
            Thread t = new Thread(() -> {
                byte[] e = new byte[24];
                try (FileInputStream in = new FileInputStream("/dev/input/" + ev)) {
                    while (true) {
                        readFully(in, e);
                        int type = u16(e, 16);
                        int code = u16(e, 18);
                        if ((type == 1 && code == 116) || (type == 5 && code == 0)) { // KEY_POWER, SW_LID
                            if (!wakeHint) log("power/lid event - will re-check the lock screen");
                            wakeHint = true;
                            wakeEventAt = SystemClock.elapsedRealtime();
                            clear();
                            resetLive();
                        }
                    }
                } catch (IOException ignored) {
                    watched.remove(ev);
                }
            }, "padpin-wake-" + ev);
            t.setDaemon(true);
            t.start();
        }
    }

    /** Exits when the app drops a "stop" file, so it can be stopped even if the pid file is lost. */
    private static void startStopWatcher() {
        Thread t = new Thread(() -> {
            File stop = new File(dir, "stop");
            while (true) {
                if (stop.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    stop.delete();
                    log("helper stopped");
                    status("stopped");
                    System.exit(0);
                }
                SystemClock.sleep(1000);
            }
        }, "padpin-stop");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------------ logic

    private static synchronized void clear() {
        buf.setLength(0);
    }

    private static synchronized void resetLive() {
        padOpen = false;
        liveCount = 0;
    }

    private static synchronized void onButton(String b) {
        long now = SystemClock.elapsedRealtime();
        if (dry) log("button " + b);

        if (!dry && !isLocked()) {
            applyGrab(false);
            buf.setLength(0);
            padOpen = false;
            liveCount = 0;
            if (!loggedIgnore) {
                log("presses ignored: device is unlocked");
                loggedIgnore = true;
            }
            return;
        }
        if (!dry) applyGrab(true);
        if (live && !dry) {
            onLiveButton(b, now);
            return;
        }
        if (buf.length() > 0 && now - lastPressMs > timeoutMs) {
            buf.setLength(0);
            if (dry) log("too slow - started over");
        }
        lastPressMs = now;

        if (Buttons.SELECT.equals(b)) {
            buf.setLength(0);
            log("SELECT - cleared");
            buzz(BUZZ_CLEAR);
            return;
        }
        if (Buttons.START.equals(b)) {
            if (!dry) log("START pressed");
            buzz(BUZZ_SUBMIT);
            submit();
            return;
        }
        Integer d = map.get(b);
        if (d == null || buf.length() >= 32) return;
        if (buf.length() == 0 && !dry) log("lock screen: collecting a sequence");
        buf.append((char) ('0' + d));
        buzz(BUZZ_DIGIT);
        if (autoLen > 0 && buf.length() == autoLen) submit();
    }

    /** Live mode: every press goes straight into Android's PIN pad. */
    private static void onLiveButton(String b, long now) {
        boolean stale = padOpen && now - lastPressMs > timeoutMs;
        lastPressMs = now;
        if (stale) {
            padOpen = false;
            liveCount = 0;
        }

        if (Buttons.SELECT.equals(b)) {
            liveCount = 0;
            buzz(BUZZ_CLEAR);
            if (padOpen) typer.execute(Helper::clearPad);
            log("SELECT - cleared");
            return;
        }
        if (Buttons.START.equals(b)) {
            buzz(BUZZ_SUBMIT);
            if (!padOpen) {
                padOpen = true;
                typer.execute(() -> openPad(true));
                log("START - opened the PIN pad");
                return;
            }
            final int n = liveCount;
            liveCount = 0;
            typer.execute(() -> keys(KeyEvent.KEYCODE_ENTER));
            log("START - submitted " + n + " digits");
            lockCheckedAt = 0;
            return;
        }
        Integer d = map.get(b);
        if (d == null) return;
        if (!padOpen) {
            padOpen = true;
            liveCount = 0;
            typer.execute(() -> openPad(true));
            log("lock screen: PIN pad opened, typing live");
        }
        final int code = KeyInjector.digit((char) ('0' + d));
        typer.execute(() -> keys(code));
        liveCount++;
        buzz(BUZZ_DIGIT);
        if (autoLen > 0 && liveCount == autoLen) {
            final int n = liveCount;
            liveCount = 0;
            typer.execute(() -> keys(KeyEvent.KEYCODE_ENTER));
            log("auto-submitted " + n + " digits");
            lockCheckedAt = 0;
        }
    }

    /** Opens Android's PIN pad and, if asked, clears anything already typed. Runs on the typer thread. */
    private static void openPad(boolean clearFirst) {
        exec("/system/bin/wm", "dismiss-keyguard");
        SystemClock.sleep(400);
        if (clearFirst) clearPad();
    }

    private static void clearPad() {
        int[] dels = new int[16];
        java.util.Arrays.fill(dels, KeyEvent.KEYCODE_DEL);
        keys(dels);
    }

    private static long frontCheckedAt;
    private static boolean frontOk;
    private static String frontFocus = "";
    private static long lastBlockLog;

    /**
     * True only if Android's own lock screen is the focused window and no app covers it.
     * Checked right before typing so digits can never land in an app. Fails closed: an
     * unknown or missing focus blocks typing.
     */
    private static synchronized boolean lockScreenInFront() {
        long now = SystemClock.elapsedRealtime();
        if (now - frontCheckedAt < 250) return frontOk;
        String out = exec("/system/bin/dumpsys", "window");
        boolean showing = out.contains("isKeyguardShowing=true") || out.contains("mShowingLockscreen=true");
        boolean occluded = out.contains("mKeyguardOccluded=true");
        // Android's lock screen lives on the main display (0). On multi-screen devices another
        // screen can hold focus, so look at what's in front on the main display only.
        List<String> focus = new ArrayList<>();
        String onMain = focusOnDisplay(exec("/system/bin/dumpsys", "window", "displays"), KeyInjector.MAIN_DISPLAY);
        if (onMain != null) {
            if (!onMain.isEmpty() && !"null".equals(onMain)) focus.add(onMain);
        } else {
            // Per-display info not found: fall back to every focused window (strictest).
            int i = 0;
            while ((i = out.indexOf("mCurrentFocus=", i)) >= 0) {
                int end = out.indexOf('\n', i);
                String f = out.substring(i + "mCurrentFocus=".length(), end < 0 ? out.length() : end).trim();
                if (!f.isEmpty() && !"null".equals(f) && !focus.contains(f)) focus.add(f);
                i = end < 0 ? out.length() : end;
            }
        }
        boolean allSystemUi = !focus.isEmpty();
        for (String f : focus) {
            if (!(f.contains("NotificationShade") || f.contains("Keyguard") || f.contains("Bouncer")
                    || f.contains("StatusBar"))) {
                allSystemUi = false;
            }
        }
        frontOk = showing && !occluded && allSystemUi;
        frontFocus = occluded ? "covered by an app"
                : (focus.isEmpty() ? "no focused window" : String.join(", ", focus))
                + (onMain != null ? " on the main screen" : "");
        frontCheckedAt = now;
        return frontOk;
    }

    /** The focused window on one display, from `dumpsys window displays`, or null if not listed. */
    private static String focusOnDisplay(String dump, int displayId) {
        int current = -1;
        for (String line : dump.split("\n")) {
            int d = line.indexOf("Display: mDisplayId=");
            if (d >= 0) {
                int start = d + "Display: mDisplayId=".length();
                int end = start;
                while (end < line.length() && Character.isDigit(line.charAt(end))) end++;
                try {
                    current = Integer.parseInt(line.substring(start, end));
                } catch (NumberFormatException e) {
                    current = -1;
                }
                continue;
            }
            int f = line.indexOf("mCurrentFocus=");
            if (f >= 0 && current == displayId) return line.substring(f + "mCurrentFocus=".length()).trim();
        }
        return null;
    }

    private static void keys(int... codes) {
        if (!lockScreenInFront()) {
            synchronized (Helper.class) {
                padOpen = false;
                liveCount = 0;
                buf.setLength(0);
            }
            long now = SystemClock.elapsedRealtime();
            if (now - lastBlockLog > 2000) {
                lastBlockLog = now;
                log("typing blocked - Android's lock screen isn't in front (" + frontFocus + ")");
            }
            return;
        }
        KeyInjector.press(fallbackCodes -> {
            List<String> cmd = new ArrayList<>();
            cmd.add("/system/bin/input");
            cmd.add("-d");
            cmd.add(String.valueOf(KeyInjector.MAIN_DISPLAY));
            cmd.add("keyevent");
            for (int c : fallbackCodes) cmd.add(String.valueOf(c));
            exec(cmd.toArray(new String[0]));
        }, codes);
    }

    private static void submit() {
        String digits = buf.toString();
        buf.setLength(0);
        if (dry) {
            log("SUBMIT - would open the PIN pad and type " + digits.length() + " digit(s)");
            return;
        }
        exec("/system/bin/wm", "dismiss-keyguard");
        if (digits.isEmpty()) {
            log("START with no digits - opened the PIN pad");
            return;
        }
        SystemClock.sleep(450);
        clearPad();
        int[] codes = new int[digits.length() + 1];
        for (int i = 0; i < digits.length(); i++) codes[i] = KeyInjector.digit(digits.charAt(i));
        codes[digits.length()] = KeyEvent.KEYCODE_ENTER;
        keys(codes);

        log("submitted " + digits.length() + " digits");
        lockCheckedAt = 0;
        lockKnown = false;
    }

    /** Lock state check, cached so games don't trigger constant dumpsys calls. */
    private static synchronized boolean isLocked() {
        long now = SystemClock.elapsedRealtime();
        long age = now - lockCheckedAt;
        if (!lockKnown || wakeHint || (locked && age > 1500) || (!locked && age > 60000)) {
            boolean fromWake = wakeHint;
            boolean wasKnown = lockKnown;
            boolean before = locked;
            wakeHint = false;
            long t0 = SystemClock.elapsedRealtime();
            String out = exec("/system/bin/dumpsys", "window");
            long ms = SystemClock.elapsedRealtime() - t0;
            String how;
            if (out.contains("mKeyguardOccluded=true")) {
                // An app (alarm, camera, call...) is shown over the lock screen: leave it alone.
                locked = false;
                how = "lock screen covered by an app";
            } else if (out.contains("isKeyguardShowing=true")) {
                locked = true;
                how = "isKeyguardShowing=true";
            } else if (out.contains("isKeyguardShowing=false")) {
                locked = false;
                how = "isKeyguardShowing=false";
            } else if (out.contains("mShowingLockscreen=true")) {
                locked = true;
                how = "mShowingLockscreen=true";
            } else {
                locked = false;
                how = "no lock marker found (" + out.length() + " chars of output)";
            }
            lockKnown = true;
            lockCheckedAt = SystemClock.elapsedRealtime();
            loggedIgnore = false;
            if (fromWake || !wasKnown || before != locked) {
                log("lock check: " + (locked ? "LOCKED" : "unlocked") + " - " + how + ", " + ms + " ms");
            }
        }
        return locked;
    }

    // ------------------------------------------------------------------ vibration feedback

    /** Queues a vibration so the input loop never waits on it. */
    private static void buzz(int kind) {
        if (!haptics) return;
        // This motor responds to duration, not amplitude: the slider sets the length (30-120 ms).
        int digit = HapticTiming.digitMs(hapticPct);
        buzzer.execute(() -> {
            switch (kind) {
                case BUZZ_CLEAR:
                    vibrate(HapticTiming.clearMs(digit));
                    SystemClock.sleep(HapticTiming.clearMs(digit) + 110);
                    vibrate(HapticTiming.clearMs(digit));
                    break;
                case BUZZ_SUBMIT:
                    vibrate(HapticTiming.submitMs(digit));
                    break;
                default:
                    vibrate(digit);
                    break;
            }
        });
    }

    private static void vibrate(int ms) {
        if (!useOldVibratorCmd) {
            // Android 12+: -f plays it even when touch vibration is off.
            String out = exec("/system/bin/cmd", "vibrator_manager", "synced", "-f", "oneshot",
                    String.valueOf(ms), "255");
            String low = out.toLowerCase(Locale.US);
            if (!(low.contains("unknown") || low.contains("error") || low.contains("exception")
                    || low.contains("can't find service"))) {
                return;
            }
            useOldVibratorCmd = true;
            log("vibration: switching to the older vibrator command");
        }
        exec("/system/bin/cmd", "vibrator", "vibrate", "-f", String.valueOf(ms));
    }

    // ------------------------------------------------------------------ io helpers

    private static String exec(String... cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line).append('\n');
            }
            p.waitFor();
            return sb.toString();
        } catch (Exception e) {
            log("command failed: " + cmd[0] + " " + e);
            return "";
        }
    }

    private static void readFully(InputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) throw new EOFException("end of stream");
            off += n;
        }
    }

    private static int u16(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8);
    }

    private static int s32(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8) | ((b[o + 2] & 0xff) << 16) | (b[o + 3] << 24);
    }

    private static synchronized void log(String s) {
        File f = new File(dir, "helper.log");
        if (f.length() > 200_000) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
        String line = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + " " + s + "\n";
        try (FileOutputStream out = new FileOutputStream(f, true)) {
            out.write(line.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
        }
    }

    private static void status(String s) {
        writeFile("status", s);
    }

    private static void writeFile(String name, String content) {
        try (FileOutputStream out = new FileOutputStream(new File(dir, name))) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
        }
    }
}
