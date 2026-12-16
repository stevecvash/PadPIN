package io.github.padpin;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final int REQ_SHIZUKU = 42;
    private static final int REQ_OPEN = 43;
    private static final int MAX_LOG = 400_000;   // characters kept for saving
    private static final int MAX_SHOWN = 60_000;  // characters shown on screen
    private static final int CAPTURE_SECONDS = 30;
    private static final String SCRIPT_ASSET = "rp_duo_diag.sh";
    private static final String BUTTON_ORDER =
            "D-pad Up, Down, Left, Right, A, B, X, Y, L1, R1, L2, R2, Start, Select, L3, R3";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder logBuf = new StringBuilder();
    private boolean logDirty = false;

    private LinearLayout split;
    private TextView statusView;
    private TextView bannerView;
    private TextView logView;
    private ScrollView logScroll;
    private Button grantBtn;
    private Button captureBtn;
    private Button diagBtn;

    private boolean capturing = false;
    private volatile Process diagProcess;
    private CountDownTimer timer;
    private final Map<Integer, float[]> lastAxes = new HashMap<>();

    private final Shizuku.OnBinderReceivedListener binderReceived =
            () -> ui.post(this::refreshStatus);
    private final Shizuku.OnBinderDeadListener binderDead =
            () -> ui.post(this::refreshStatus);
    private final Shizuku.OnRequestPermissionResultListener permissionResult =
            (requestCode, grantResult) -> ui.post(this::refreshStatus);

    private final Runnable flushLog = new Runnable() {
        @Override
        public void run() {
            String text;
            synchronized (logBuf) {
                logDirty = false;
                int start = Math.max(0, logBuf.length() - MAX_SHOWN);
                text = logBuf.substring(start);
            }
            logView.setText(text);
            logScroll.post(() -> logScroll.scrollTo(0, logView.getHeight()));
        }
    };

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());

        Shizuku.addBinderReceivedListenerSticky(binderReceived);
        Shizuku.addBinderDeadListener(binderDead);
        Shizuku.addRequestPermissionResultListener(permissionResult);

        refreshStatus();
        log("PadPIN " + appVersion() + " - " + Build.MANUFACTURER + " " + Build.MODEL
                + ", Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")");
        log("Nothing in this version changes your lock screen or settings.");
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceived);
        Shizuku.removeBinderDeadListener(binderDead);
        Shizuku.removeRequestPermissionResultListener(permissionResult);
        Process p = diagProcess;
        if (p != null) p.destroy();
        if (timer != null) timer.cancel();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (split != null) split.setOrientation(orientationFor(newConfig));
    }

    // ------------------------------------------------------------------ UI

    private View buildUi() {
        split = new LinearLayout(this);
        split.setOrientation(orientationFor(getResources().getConfiguration()));

        // Left / top: controls
        ScrollView controlsScroll = new ScrollView(this);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        c.setPadding(pad, pad, pad, pad);
        controlsScroll.addView(c);

        c.addView(title("PadPIN setup lab"));
        c.addView(para("Goal: unlock this handheld with a button sequence that types your real "
                + "Android PIN, so passkeys and other secure prompts keep working.\n"
                + "This version only collects information. It does not change your lock screen, "
                + "settings or files outside Downloads."));

        statusView = para("");
        statusView.setTypeface(Typeface.MONOSPACE);
        c.addView(heading("Status"));
        c.addView(statusView);
        LinearLayout statusRow = row();
        statusRow.addView(button("Refresh", v -> refreshStatus()));
        grantBtn = button("Grant Shizuku access", v -> requestShizuku());
        statusRow.addView(grantBtn);
        c.addView(statusRow);

        bannerView = new TextView(this);
        bannerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        bannerView.setTypeface(Typeface.DEFAULT_BOLD);
        bannerView.setTextColor(Color.BLACK);
        bannerView.setBackgroundColor(0xFFFFD54F);
        bannerView.setPadding(pad, pad, pad, pad);
        bannerView.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(12);
        c.addView(bannerView, blp);

        c.addView(heading("Step 1 - Button test (no special access)"));
        c.addView(para("Shows what Android reports for each control. Start the test, then press "
                + "every control once: " + BUTTON_ORDER + ".\n"
                + "Do it in Xbox layout, then switch to Retro layout in Settings and do it again. "
                + "The test stops by itself after " + CAPTURE_SECONDS + " seconds."));
        captureBtn = button("Start button test", v -> toggleCapture());
        c.addView(captureBtn);

        c.addView(heading("Step 2 - Raw diagnostic with Shizuku"));
        c.addView(para("Reads the controller below Android's button mapping and checks how the lock "
                + "screen reports itself. Takes about 40 seconds:\n"
                + "- first 20 s: press every control once, same order as above\n"
                + "- next 18 s: press the power button to lock, and wait\n"
                + "- then unlock and come back here.\n"
                + "Run it in both layouts."));
        diagBtn = button("Run diagnostic", v -> runDiagnostic());
        c.addView(diagBtn);

        c.addView(heading("Step 2 (other way) - Retroid \"Run script as root\""));
        c.addView(para("Use this if Shizuku isn't running. Save the script, run it from "
                + "Settings > Handheld settings > Run script as root, follow the same 40-second "
                + "timeline, then open the files it writes in Download/rp_diag."));
        LinearLayout rootRow = row();
        rootRow.addView(button("Save script to Downloads", v -> exportScript()));
        rootRow.addView(button("Open a results file", v -> openResultsFile()));
        c.addView(rootRow);

        c.addView(heading("Log"));
        LinearLayout logRow = row();
        logRow.addView(button("Save log", v -> saveLog()));
        logRow.addView(button("Copy", v -> copyLog()));
        logRow.addView(button("Clear", v -> clearLog()));
        c.addView(logRow);
        c.addView(para("Send the saved log files (both layouts) to get the unlock script built."));

        c.addView(heading("Coming next"));
        c.addView(para("Button-to-digit setup: choose which button types which PIN digit, test it, "
                + "and turn on the unlock helper. This needs the diagnostic results first."));

        // Right / bottom: log
        logScroll = new ScrollView(this);
        logScroll.setBackgroundColor(0xFF111111);
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        logView.setTextColor(0xFFDDDDDD);
        logView.setTextIsSelectable(false);
        logView.setPadding(dp(10), dp(10), dp(10), dp(10));
        logScroll.addView(logView);

        split.addView(controlsScroll, new LinearLayout.LayoutParams(0, 0, 1f));
        split.addView(logScroll, new LinearLayout.LayoutParams(0, 0, 1f));
        fixWeights();
        return split;
    }

    /** Weighted children need 0 size along the split axis and MATCH_PARENT across it. */
    private void fixWeights() {
        boolean horizontal = split.getOrientation() == LinearLayout.HORIZONTAL;
        for (int i = 0; i < split.getChildCount(); i++) {
            View v = split.getChildAt(i);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
            lp.width = horizontal ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
            lp.height = horizontal ? ViewGroup.LayoutParams.MATCH_PARENT : 0;
            lp.weight = 1f;
            v.setLayoutParams(lp);
        }
    }

    private int orientationFor(Configuration cfg) {
        int o = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE
                ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL;
        if (split != null && split.getOrientation() != o) {
            split.setOrientation(o);
            fixWeights();
        }
        return o;
    }

    private TextView title(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView heading(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(18), 0, dp(4));
        return t;
    }

    private TextView para(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setPadding(0, dp(2), 0, dp(6));
        return t;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void showBanner(String text) {
        bannerView.setText(text);
        bannerView.setVisibility(View.VISIBLE);
    }

    private void hideBanner() {
        bannerView.setVisibility(View.GONE);
    }

    /** Shows a banner with a live countdown; runs {@code done} at the end (may be null). */
    private void countdown(String heading, String body, int seconds, Runnable done) {
        if (timer != null) timer.cancel();
        showBanner(heading + " - " + seconds + " s\n" + body);
        timer = new CountDownTimer(seconds * 1000L, 250) {
            @Override
            public void onTick(long ms) {
                showBanner(heading + " - " + ((ms + 999) / 1000) + " s\n" + body);
            }

            @Override
            public void onFinish() {
                hideBanner();
                if (done != null) done.run();
            }
        };
        timer.start();
    }

    // ------------------------------------------------------------------ status / Shizuku

    private void refreshStatus() {
        StringBuilder s = new StringBuilder();
        s.append("Device:  ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        s.append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        s.append("Shizuku: ").append(shizukuState()).append('\n');
        s.append("Controllers: ").append(countPads());
        statusView.setText(s.toString());

        boolean running = ShizukuShell.isRunning();
        grantBtn.setEnabled(running && !ShizukuShell.hasPermission());
        diagBtn.setEnabled(diagProcess != null || ShizukuShell.hasPermission());
    }

    private String shizukuState() {
        if (!ShizukuShell.isRunning()) return "not running (start it in the Shizuku app)";
        try {
            if (Shizuku.isPreV11()) return "too old - update Shizuku";
        } catch (Throwable ignored) {
        }
        if (!ShizukuShell.hasPermission()) return "running - tap Grant Shizuku access";
        int uid = ShizukuShell.uid();
        String who = uid == 0 ? "root" : uid == 2000 ? "shell/ADB" : ("uid " + uid);
        return "ready (" + who + ")";
    }

    private void requestShizuku() {
        if (!ShizukuShell.isRunning()) {
            toast("Shizuku isn't running.");
            return;
        }
        try {
            if (Shizuku.shouldShowRequestPermissionRationale()) {
                toast("Access was denied earlier. Allow PadPIN in the Shizuku app.");
                return;
            }
            Shizuku.requestPermission(REQ_SHIZUKU);
        } catch (Throwable t) {
            toast("Couldn't ask Shizuku: " + t.getMessage());
        }
    }

    // ------------------------------------------------------------------ Step 1: button test

    private static boolean isPadSource(int src) {
        return (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                || (src & InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD;
    }

    private int countPads() {
        int n = 0;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && !d.isVirtual() && isPadSource(d.getSources())) n++;
        }
        return n;
    }

    private void toggleCapture() {
        if (capturing) {
            stopCapture();
            return;
        }
        capturing = true;
        lastAxes.clear();
        captureBtn.setText("Stop button test");
        log("");
        log("=== Button test started " + now());
        logPads();
        countdown("BUTTON TEST", "Press once each: " + BUTTON_ORDER, CAPTURE_SECONDS,
                this::stopCapture);
    }

    private void stopCapture() {
        if (!capturing) return;
        capturing = false;
        if (timer != null) timer.cancel();
        hideBanner();
        captureBtn.setText("Start button test");
        log("=== Button test ended " + now());
    }

    private void logPads() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null || !isPadSource(d.getSources())) continue;
            TreeSet<String> axes = new TreeSet<>();
            for (InputDevice.MotionRange r : d.getMotionRanges()) {
                axes.add(MotionEvent.axisToString(r.getAxis()).replace("AXIS_", ""));
            }
            log(String.format(Locale.US,
                    "DEVICE id=%d \"%s\" vendor=0x%04x product=0x%04x sources=0x%x controller#=%d%s",
                    d.getId(), d.getName(), d.getVendorId(), d.getProductId(), d.getSources(),
                    d.getControllerNumber(), d.isVirtual() ? " (virtual)" : ""));
            log("       descriptor=" + d.getDescriptor());
            log("       axes=" + axes);
        }
    }

    private static String devLabel(InputDevice d) {
        if (d == null) return "?";
        return String.format(Locale.US, "%s [%04x:%04x]", d.getName(), d.getVendorId(), d.getProductId());
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (capturing && isPadSource(e.getSource())) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                log(String.format(Locale.US, "KEY  %-24s code=%-4d scan=%-4d %s",
                        KeyEvent.keyCodeToString(e.getKeyCode()), e.getKeyCode(), e.getScanCode(),
                        devLabel(e.getDevice())));
            }
            return true; // keep presses from moving around the app while testing
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (capturing
                && (e.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                && e.getAction() == MotionEvent.ACTION_MOVE) {
            int id = e.getDeviceId();
            float[] last = lastAxes.get(id);
            if (last == null) {
                last = new float[]{0f, 0f, 0f, 0f};
                lastAxes.put(id, last);
            }
            float hx = e.getAxisValue(MotionEvent.AXIS_HAT_X);
            float hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
            float lt = Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER),
                    e.getAxisValue(MotionEvent.AXIS_BRAKE));
            float rt = Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER),
                    e.getAxisValue(MotionEvent.AXIS_GAS));
            String dev = devLabel(e.getDevice());
            if (Math.round(hx) != Math.round(last[0])) {
                log(String.format(Locale.US, "HAT  HAT_X=%+d %-14s %s", Math.round(hx),
                        hx < -0.5f ? "(D-pad Left)" : hx > 0.5f ? "(D-pad Right)" : "(released)", dev));
            }
            if (Math.round(hy) != Math.round(last[1])) {
                log(String.format(Locale.US, "HAT  HAT_Y=%+d %-14s %s", Math.round(hy),
                        hy < -0.5f ? "(D-pad Up)" : hy > 0.5f ? "(D-pad Down)" : "(released)", dev));
            }
            if ((lt > 0.5f) != (last[2] > 0.5f)) {
                log(String.format(Locale.US, "AXIS left trigger %s (%.2f) %s",
                        lt > 0.5f ? "pressed" : "released", lt, dev));
            }
            if ((rt > 0.5f) != (last[3] > 0.5f)) {
                log(String.format(Locale.US, "AXIS right trigger %s (%.2f) %s",
                        rt > 0.5f ? "pressed" : "released", rt, dev));
            }
            last[0] = hx;
            last[1] = hy;
            last[2] = lt;
            last[3] = rt;
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    // ------------------------------------------------------------------ Step 2: Shizuku diagnostic

    private void runDiagnostic() {
        Process running = diagProcess;
        if (running != null) {
            running.destroy();
            log("Diagnostic stopped.");
            return;
        }
        if (!ShizukuShell.hasPermission()) {
            toast("Shizuku isn't ready. See Status.");
            return;
        }
        final String script;
        try {
            script = readAsset(SCRIPT_ASSET);
        } catch (IOException e) {
            log("Couldn't read the script: " + e);
            return;
        }
        stopCapture();
        diagBtn.setText("Stop diagnostic");
        log("");
        log("=== Diagnostic via Shizuku started " + now());

        new Thread(() -> {
            try {
                Process p = ShizukuShell.newProcess(
                        new String[]{"sh", "-c", script, "padpin", "--stdout"});
                diagProcess = p;
                Thread errPump = pump(p.getErrorStream(), "ERR ");
                BufferedReader r = new BufferedReader(
                        new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.startsWith("@@PHASE ")) {
                        final String phase = line.substring(8).trim();
                        ui.post(() -> onPhase(phase));
                    } else {
                        log(line);
                    }
                }
                int code = p.waitFor();
                errPump.join(2000);
                log("=== Diagnostic finished (exit " + code + ") " + now());
                log("Tip: tap Save log, then switch layouts and run it again.");
            } catch (Throwable t) {
                log("Diagnostic failed: " + t);
            } finally {
                diagProcess = null;
                ui.post(() -> {
                    if (timer != null) timer.cancel();
                    hideBanner();
                    diagBtn.setText("Run diagnostic");
                    refreshStatus();
                });
            }
        }, "padpin-diag").start();
        refreshStatus();
    }

    private void onPhase(String phase) {
        String[] parts = phase.split("\\s+");
        int secs = 0;
        try {
            if (parts.length > 1) secs = Integer.parseInt(parts[1]);
        } catch (NumberFormatException ignored) {
        }
        switch (parts[0]) {
            case "PRESS":
                countdown("PRESS EACH CONTROL ONCE", BUTTON_ORDER, secs, null);
                break;
            case "LOCK":
                countdown("NOW LOCK THE DEVICE",
                        "Press the power button and wait. Unlock when this time is up.", secs, null);
                break;
            default:
                if (timer != null) timer.cancel();
                hideBanner();
                break;
        }
    }

    private Thread pump(InputStream in, String prefix) {
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) log(prefix + line);
            } catch (IOException ignored) {
            }
        }, "padpin-stderr");
        t.start();
        return t;
    }

    // ------------------------------------------------------------------ root-script route / files

    private void exportScript() {
        try {
            String script = readAsset(SCRIPT_ASSET);
            String name = saveToDownloads("rp_duo_diag.sh", "application/octet-stream", script);
            if (name != null) {
                log("Saved Download/" + name + ". Run it from Settings > Handheld settings > "
                        + "Run script as root, then use \"Open a results file\" on the files in "
                        + "Download/rp_diag.");
            }
        } catch (IOException e) {
            log("Couldn't save the script: " + e);
        }
    }

    private void openResultsFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(i, REQ_OPEN);
        } catch (Exception e) {
            toast("No file picker available.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_OPEN || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("can't open");
            String text = readAll(in, 2 * 1024 * 1024);
            log("");
            log("=== File: " + displayName(uri));
            for (String line : text.split("\n", -1)) log(line);
        } catch (IOException e) {
            log("Couldn't read that file: " + e);
        }
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {
        }
        return uri.getLastPathSegment();
    }

    /** Writes a file to the public Downloads folder. Returns the name actually used, or null. */
    private String saveToDownloads(String name, String mime, String content) {
        if (Build.VERSION.SDK_INT < 29) {
            log("Saving to Downloads needs Android 10 or newer.");
            return null;
        }
        ContentResolver cr = getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) {
            log("Couldn't create " + name + " in Downloads.");
            return null;
        }
        try (OutputStream out = cr.openOutputStream(uri)) {
            if (out == null) throw new IOException("no output stream");
            out.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            log("Couldn't write " + name + ": " + e);
            return null;
        }
        String actual = displayName(uri);
        return actual != null ? actual : name;
    }

    // ------------------------------------------------------------------ log

    private void log(String s) {
        synchronized (logBuf) {
            logBuf.append(s).append('\n');
            if (logBuf.length() > MAX_LOG) logBuf.delete(0, logBuf.length() - MAX_LOG);
            if (!logDirty) {
                logDirty = true;
                ui.postDelayed(flushLog, 250);
            }
        }
    }

    private String logText() {
        synchronized (logBuf) {
            return logBuf.toString();
        }
    }

    private void saveLog() {
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        String name = saveToDownloads("padpin_log_" + stamp + ".txt", "text/plain", logText());
        if (name != null) toast("Saved Download/" + name);
    }

    private void copyLog() {
        String text = logText();
        if (text.length() > 100_000) text = text.substring(text.length() - 100_000);
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("PadPIN log", text));
            toast("Log copied");
        }
    }

    private void clearLog() {
        synchronized (logBuf) {
            logBuf.setLength(0);
        }
        logView.setText("");
    }

    // ------------------------------------------------------------------ helpers

    private String readAsset(String name) throws IOException {
        try (InputStream in = getAssets().open(name)) {
            return readAll(in, 1024 * 1024).replace("\r", "");
        }
    }

    private static String readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) {
            bo.write(b, 0, n);
            if (bo.size() >= max) break;
        }
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String now() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
    }

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
