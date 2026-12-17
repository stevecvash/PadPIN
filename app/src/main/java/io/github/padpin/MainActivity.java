package io.github.padpin;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final int REQ_SHIZUKU = 42;
    private static final int REQ_OPEN = 43;
    private static final int MAX_LOG = 400_000;
    private static final int MAX_SHOWN = 60_000;
    private static final int CAPTURE_SECONDS = 30;
    private static final int SEQ_TEST_SECONDS = 60;
    private static final String SCRIPT_ASSET = "rp_duo_diag.sh";
    private static final String BUTTON_ORDER =
            "D-pad Up, Down, Left, Right, A, B, X, Y, L1, R1, L2, R2, Start, Select, L3, R3";

    private static final String D = "/data/local/tmp/padpin";
    private static final String ALIVE = "P=$(cat " + D + "/pid 2>/dev/null); "
            + "[ -n \"$P\" ] && grep -qE 'padpin|app_process' /proc/$P/cmdline 2>/dev/null";
    private static final String STATUS_SCRIPT = "if " + ALIVE + "; then echo \"Helper: RUNNING (pid $P)\"; "
            + "else echo 'Helper: not running'; fi; "
            + "echo \"Status: $(cat " + D + "/status 2>/dev/null)\"; "
            + "echo '--- helper log (latest) ---'; tail -n 40 " + D + "/helper.log 2>/dev/null; "
            + "tail -n 5 " + D + "/helper.out 2>/dev/null";
    // Bracketed patterns so pkill doesn't match this script's own command line.
    private static final String KILL_SCRIPT = "pkill -f 'padpin-helpe[r]'; pkill -f 'io.github.padpin.Helpe[r]'; "
            + "sleep 1; rm -f " + D + "/pid " + D + "/status";

    private static final String[] SUGGESTED = {
            "UP", "2", "LEFT", "4", "RIGHT", "6", "DOWN", "8",
            "A", "5", "B", "0", "X", "7", "Y", "9", "L1", "1", "R1", "3"
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder logBuf = new StringBuilder();
    private boolean logDirty = false;
    private SharedPreferences prefs;

    private LinearLayout split;
    private TextView statusView;
    private TextView bannerView;
    private TextView logView;
    private ScrollView logScroll;
    private Button grantBtn;
    private Button captureBtn;
    private Button diagBtn;
    private Button seqBtn;
    private TextView mapSummary;
    private TextView seqView;
    private CheckBox autoCheck;
    private EditText autoLenEdit;
    private final Map<String, Spinner> spinners = new LinkedHashMap<>();
    private final List<Button> helperButtons = new ArrayList<>();

    private boolean capturing = false;
    private boolean seqTesting = false;
    private boolean dryRunActive = false;
    private volatile boolean helperBusy = false;
    private volatile Process diagProcess;
    private CountDownTimer timer;
    private final Map<Integer, float[]> lastAxes = new HashMap<>();
    private final StringBuilder seqDigits = new StringBuilder();
    private final List<String> seqButtons = new ArrayList<>();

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
        prefs = getSharedPreferences("padpin", MODE_PRIVATE);
        setContentView(buildUi());

        Shizuku.addBinderReceivedListenerSticky(binderReceived);
        Shizuku.addBinderDeadListener(binderDead);
        Shizuku.addRequestPermissionResultListener(permissionResult);

        refreshStatus();
        log("PadPIN " + appVersion() + " - " + Build.MANUFACTURER + " " + Build.MODEL
                + ", Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")");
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
        if (split != null) applyOrientation(newConfig);
    }

    // ------------------------------------------------------------------ UI

    private View buildUi() {
        split = new LinearLayout(this);

        ScrollView controlsScroll = new ScrollView(this);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        c.setPadding(pad, pad, pad, pad);
        controlsScroll.addView(c);

        c.addView(title("PadPIN"));
        c.addView(para("Unlock with a controller button sequence. Each button types one digit of "
                + "your real Android PIN, so Android checks it and passkeys keep working. "
                + "Your PIN is never stored."));

        // Status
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

        // 1. Mapping
        c.addView(heading("1 - Choose a digit for each button"));
        c.addView(para("Start submits and Select starts over, so they can't be used as digits. "
                + "Buttons are matched by their printed letter, so Xbox or Retro layout doesn't matter."));
        String[] choices = {"-", "0", "1", "2", "3", "4", "5", "6", "7", "8", "9"};
        for (String b : Buttons.MAPPABLE) {
            LinearLayout r = row();
            TextView label = para(Buttons.label(b));
            r.addView(label, new LinearLayout.LayoutParams(dp(190), ViewGroup.LayoutParams.WRAP_CONTENT));
            Spinner s = new Spinner(this);
            ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, choices);
            ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            s.setAdapter(ad);
            s.setSelection(prefs.getInt("map_" + b, -1) + 1, false);
            s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    prefs.edit().putInt("map_" + b, position - 1).apply();
                    updateMapSummary();
                }

                @Override
                public void onNothingSelected(AdapterView<?> parent) {
                }
            });
            r.addView(s);
            spinners.put(b, s);
            c.addView(r);
        }
        LinearLayout mapRow = row();
        mapRow.addView(button("Use suggested", v -> applySuggested()));
        mapRow.addView(button("Clear all", v -> clearMapping()));
        c.addView(mapRow);
        mapSummary = para("");
        c.addView(mapSummary);
        updateMapSummary();

        // 2. Submit
        c.addView(heading("2 - How to submit"));
        autoCheck = new CheckBox(this);
        autoCheck.setText("Submit automatically after this many digits:");
        autoCheck.setChecked(prefs.getBoolean("autoOn", false));
        autoCheck.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean("autoOn", on).apply());
        autoLenEdit = new EditText(this);
        autoLenEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        autoLenEdit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2)});
        autoLenEdit.setText(String.valueOf(prefs.getInt("autoLen", 6)));
        autoLenEdit.setEms(3);
        autoLenEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int d) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int d) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                int n = parseIntOr(s.toString(), 0);
                if (n >= 4 && n <= 16) prefs.edit().putInt("autoLen", n).apply();
            }
        });
        LinearLayout autoRow = row();
        autoRow.addView(autoCheck);
        autoRow.addView(autoLenEdit);
        c.addView(autoRow);
        c.addView(para("Off: press Start after your sequence. Mistakes cost nothing until you press Start.\n"
                + "On: the PIN is submitted as soon as you've pressed that many digit buttons, so it must "
                + "match your PIN length (4-16). This saves your PIN's length on the device, and a "
                + "mis-press counts as a wrong attempt. Start still works to submit early."));

        // 3. Test
        c.addView(heading("3 - Test your sequence (nothing is unlocked)"));
        c.addView(para("Press your sequence, then Start. This shows the PIN it types. Set exactly "
                + "that as your screen-lock PIN in Settings > Security > Screen lock (6+ digits is "
                + "best). Select starts over."));
        seqBtn = button("Start sequence test", v -> toggleSeqTest());
        c.addView(seqBtn);
        seqView = para("");
        seqView.setTypeface(Typeface.MONOSPACE);
        seqView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        c.addView(seqView);

        // 4. Helper
        c.addView(heading("4 - Unlock helper (needs Shizuku)"));
        c.addView(para("The helper runs in the background, even after you close this app, until you "
                + "stop it or restart the device. It only acts while the lock screen is showing.\n\n"
                + "To unlock: press power, then on the lock screen (don't swipe) press your sequence, "
                + "then Start. Select starts over. Start on its own opens the PIN pad so you can "
                + "use the touchscreen.\n\n"
                + "Dry run first: the helper only writes what it sees to the log and types nothing."));
        LinearLayout h1 = row();
        h1.addView(helperButton("Dry run", v -> startHelper(true)));
        h1.addView(helperButton("Start helper", v -> startHelper(false)));
        c.addView(h1);
        LinearLayout h2 = row();
        h2.addView(helperButton("Stop helper", v -> stopHelper()));
        h2.addView(helperButton("Helper status", v -> helperStatus()));
        c.addView(h2);
        c.addView(para("After a restart: start Shizuku, open PadPIN, tap Start helper. The first "
                + "unlock after a restart is always by touch."));

        // Log
        c.addView(heading("Log"));
        LinearLayout logRow = row();
        logRow.addView(button("Save log", v -> saveLog()));
        logRow.addView(button("Copy", v -> copyLog()));
        logRow.addView(button("Clear", v -> clearLog()));
        c.addView(logRow);

        // Diagnostics (v0.1 tools)
        c.addView(heading("Diagnostics"));
        c.addView(para("Button test: shows what Android reports for every control ("
                + CAPTURE_SECONDS + " s). Raw diagnostic: reads the controller directly and checks the "
                + "lock screen (about 40 s: press every control once, then lock the device)."));
        captureBtn = button("Start button test", v -> toggleCapture());
        c.addView(captureBtn);
        diagBtn = button("Run raw diagnostic", v -> runDiagnostic());
        c.addView(diagBtn);
        LinearLayout rootRow = row();
        rootRow.addView(button("Save root script", v -> exportScript()));
        rootRow.addView(button("Open a results file", v -> openResultsFile()));
        c.addView(rootRow);

        // Right / bottom: log
        logScroll = new ScrollView(this);
        logScroll.setBackgroundColor(0xFF111111);
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        logView.setTextColor(0xFFDDDDDD);
        logView.setPadding(dp(10), dp(10), dp(10), dp(10));
        logScroll.addView(logView);

        split.addView(controlsScroll, new LinearLayout.LayoutParams(0, 0, 1f));
        split.addView(logScroll, new LinearLayout.LayoutParams(0, 0, 1f));
        applyOrientation(getResources().getConfiguration());
        return split;
    }

    private void applyOrientation(Configuration cfg) {
        boolean horizontal = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE;
        split.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        for (int i = 0; i < split.getChildCount(); i++) {
            View v = split.getChildAt(i);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
            lp.width = horizontal ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
            lp.height = horizontal ? ViewGroup.LayoutParams.MATCH_PARENT : 0;
            lp.weight = 1f;
            v.setLayoutParams(lp);
        }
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

    private Button helperButton(String text, View.OnClickListener l) {
        Button b = button(text, l);
        helperButtons.add(b);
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

    private void countdown(String head, String body, int seconds, Runnable done) {
        if (timer != null) timer.cancel();
        showBanner(head + " - " + seconds + " s\n" + body);
        timer = new CountDownTimer(seconds * 1000L, 250) {
            @Override
            public void onTick(long ms) {
                showBanner(head + " - " + ((ms + 999) / 1000) + " s\n" + body);
            }

            @Override
            public void onFinish() {
                hideBanner();
                if (done != null) done.run();
            }
        };
        timer.start();
    }

    private static int parseIntOr(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    // ------------------------------------------------------------------ status / Shizuku

    private void refreshStatus() {
        StringBuilder s = new StringBuilder();
        s.append("Device:  ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        s.append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        s.append("Shizuku: ").append(shizukuState()).append('\n');
        s.append("Controller: ").append(controllerSummary());
        statusView.setText(s.toString());

        boolean ready = ShizukuShell.hasPermission();
        grantBtn.setEnabled(ShizukuShell.isRunning() && !ready);
        diagBtn.setEnabled(diagProcess != null || ready);
        for (Button b : helperButtons) b.setEnabled(ready && !helperBusy);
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

    private String controllerSummary() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && !d.isVirtual() && isPadSource(d.getSources())) {
                return d.getName() + " (" + (Buttons.isXbox(d.getName()) ? "Xbox" : "Retro") + " layout)";
            }
        }
        return "none found";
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

    // ------------------------------------------------------------------ mapping

    private void applySuggested() {
        clearMapping();
        SharedPreferences.Editor e = prefs.edit();
        for (int i = 0; i < SUGGESTED.length; i += 2) {
            int d = Integer.parseInt(SUGGESTED[i + 1]);
            e.putInt("map_" + SUGGESTED[i], d);
            Spinner s = spinners.get(SUGGESTED[i]);
            if (s != null) s.setSelection(d + 1);
        }
        e.apply();
        updateMapSummary();
    }

    private void clearMapping() {
        for (Spinner s : spinners.values()) s.setSelection(0);
        SharedPreferences.Editor e = prefs.edit();
        for (String b : Buttons.MAPPABLE) e.putInt("map_" + b, -1);
        e.apply();
        updateMapSummary();
    }

    private Map<String, Integer> mapping() {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (String b : Buttons.MAPPABLE) {
            int d = prefs.getInt("map_" + b, -1);
            if (d >= 0 && d <= 9) m.put(b, d);
        }
        return m;
    }

    private void updateMapSummary() {
        if (mapSummary == null) return;
        Map<String, Integer> m = mapping();
        TreeSet<Integer> missing = new TreeSet<>();
        for (int i = 0; i <= 9; i++) missing.add(i);
        missing.removeAll(m.values());
        String s = m.size() + " buttons mapped.";
        if (m.isEmpty()) s = "No buttons mapped yet. Tap Use suggested or pick digits above.";
        else if (!missing.isEmpty()) s += " No button types: " + missing
                + ". Your PIN can't contain those digits.";
        else s += " Every digit 0-9 has a button.";
        mapSummary.setText(s);
    }

    private int autoLenSetting() {
        if (!prefs.getBoolean("autoOn", false)) return 0;
        int n = prefs.getInt("autoLen", 6);
        return n >= 4 && n <= 16 ? n : 0;
    }

    // ------------------------------------------------------------------ 3: sequence test

    private void toggleSeqTest() {
        if (seqTesting) {
            stopSeqTest();
            return;
        }
        if (mapping().isEmpty()) {
            toast("Map some buttons first.");
            return;
        }
        stopCapture();
        seqTesting = true;
        lastAxes.clear();
        seqDigits.setLength(0);
        seqButtons.clear();
        seqBtn.setText("Stop sequence test");
        renderSeq(null);
        countdown("SEQUENCE TEST", "Press your sequence, then Start. Select starts over.",
                SEQ_TEST_SECONDS, this::stopSeqTest);
    }

    private void stopSeqTest() {
        if (!seqTesting) return;
        seqTesting = false;
        if (timer != null) timer.cancel();
        hideBanner();
        seqBtn.setText("Start sequence test");
    }

    private void onSeqButton(String b) {
        if (Buttons.SELECT.equals(b)) {
            seqDigits.setLength(0);
            seqButtons.clear();
            renderSeq("Cleared.");
            return;
        }
        if (Buttons.START.equals(b)) {
            submitSeq();
            return;
        }
        Integer d = mapping().get(b);
        seqButtons.add(b + (d == null ? "(-)" : ""));
        if (d != null) seqDigits.append((char) ('0' + d));
        renderSeq(d == null ? b + " has no digit, so it's ignored." : null);
        int auto = autoLenSetting();
        if (auto > 0 && seqDigits.length() == auto) submitSeq();
    }

    private void submitSeq() {
        if (seqDigits.length() == 0) {
            renderSeq("Start with no digits: the helper would just open the PIN pad.");
            return;
        }
        String result = "SUBMIT: your sequence types the PIN " + seqDigits
                + " (" + seqDigits.length() + " digits).";
        if (seqDigits.length() < 4) result += " Android PINs need at least 4 digits.";
        renderSeq(result);
        seqDigits.setLength(0);
        seqButtons.clear();
    }

    private void renderSeq(String note) {
        String s = "Buttons: " + (seqButtons.isEmpty() ? "-" : String.join(" ", seqButtons))
                + "\nDigits:  " + (seqDigits.length() == 0 ? "-" : seqDigits.toString());
        if (note != null) s += "\n" + note;
        seqView.setText(s);
    }

    // ------------------------------------------------------------------ 4: helper

    private String buildConfig(boolean dry) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : mapping().entrySet()) {
            sb.append("map.").append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        sb.append("autoLen=").append(autoLenSetting()).append('\n');
        sb.append("dry=").append(dry).append('\n');
        sb.append("timeoutSec=10\n");
        return sb.toString();
    }

    private void startHelper(boolean dry) {
        if (!ShizukuShell.hasPermission()) {
            toast("Shizuku isn't ready. See Status.");
            return;
        }
        if (mapping().isEmpty()) {
            toast("Map some buttons first.");
            return;
        }
        stopCapture();
        stopSeqTest();
        final String config = buildConfig(dry);
        final String apk = getApplicationInfo().sourceDir;
        setHelperBusy(true);
        log("");
        log("=== " + (dry ? "Starting helper in DRY RUN" : "Starting helper") + " " + now());
        new Thread(() -> {
            try {
                ShizukuShell.run("mkdir -p " + D + " && rm -f " + D + "/stop && cat > " + D
                        + "/padpin.apk.tmp && mv " + D + "/padpin.apk.tmp " + D + "/padpin.apk",
                        new FileInputStream(apk), 30);
                ShizukuShell.run("cat > " + D + "/config.properties",
                        new ByteArrayInputStream(config.getBytes(StandardCharsets.UTF_8)), 10);
                ShizukuShell.run(KILL_SCRIPT + "; : > " + D + "/helper.log", null, 15);
                // Subshell + & so the helper is fully detached and this command returns at once.
                ShizukuShell.run("cd " + D + " && ( CLASSPATH=" + D + "/padpin.apk setsid app_process"
                        + " /system/bin --nice-name=padpin-helper io.github.padpin.Helper " + D
                        + " > " + D + "/helper.out 2>&1 < /dev/null & ); echo launched", null, 10);
                Thread.sleep(2000);
                log(ShizukuShell.run(STATUS_SCRIPT, null, 10).trim());
                ui.post(() -> {
                    dryRunActive = dry;
                    if (dry) {
                        log("Dry run: press buttons now - each one should appear above after you "
                                + "tap Helper status. Then tap Stop helper.");
                        log("The dry-run log shows your sequence; tap Clear when you're done.");
                    } else {
                        log("Helper is live. Lock the device and try: power, your sequence, Start.");
                    }
                });
            } catch (Throwable t) {
                log("Couldn't start the helper: " + t);
            } finally {
                ui.post(() -> setHelperBusy(false));
            }
        }, "padpin-start").start();
    }

    private void stopHelper() {
        setHelperBusy(true);
        log("");
        log("=== Stopping helper " + now());
        new Thread(() -> {
            try {
                String out = ShizukuShell.run(KILL_SCRIPT + "; touch " + D + "/stop; " + STATUS_SCRIPT, null, 15);
                log(out.trim());
            } catch (Throwable t) {
                log("Couldn't stop the helper: " + t);
            } finally {
                ui.post(() -> {
                    dryRunActive = false;
                    setHelperBusy(false);
                });
            }
        }, "padpin-stop").start();
    }

    private void helperStatus() {
        setHelperBusy(true);
        new Thread(() -> {
            try {
                log("");
                log("=== Helper status " + now());
                log(ShizukuShell.run(STATUS_SCRIPT, null, 10).trim());
            } catch (Throwable t) {
                log("Couldn't read helper status: " + t);
            } finally {
                ui.post(() -> setHelperBusy(false));
            }
        }, "padpin-status").start();
    }

    private void setHelperBusy(boolean busy) {
        helperBusy = busy;
        refreshStatus();
    }

    // ------------------------------------------------------------------ input handling

    private static boolean isPadSource(int src) {
        return (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                || (src & InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD;
    }

    private static String devName(InputDevice d) {
        return d == null ? "" : d.getName();
    }

    private static String devLabel(InputDevice d) {
        if (d == null) return "?";
        return String.format(Locale.US, "%s [%04x:%04x]", d.getName(), d.getVendorId(), d.getProductId());
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (isPadSource(e.getSource())) {
            boolean firstDown = e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0;
            if (seqTesting) {
                if (firstDown) {
                    String b = Buttons.fromAndroidKey(e.getKeyCode(), Buttons.isXbox(devName(e.getDevice())));
                    if (b != null) onSeqButton(b);
                }
                return true;
            }
            if (capturing) {
                if (firstDown) {
                    log(String.format(Locale.US, "KEY  %-24s code=%-4d scan=%-4d %s",
                            KeyEvent.keyCodeToString(e.getKeyCode()), e.getKeyCode(), e.getScanCode(),
                            devLabel(e.getDevice())));
                }
                return true;
            }
            // While the diagnostic or a dry run is listening, keep B from closing the app.
            if (diagProcess != null || dryRunActive) return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if ((seqTesting || capturing)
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
            float lt = Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE));
            float rt = Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS));
            int rx = Math.round(hx);
            int ry = Math.round(hy);
            if (seqTesting) {
                if (rx != 0 && rx != Math.round(last[0])) onSeqButton(rx < 0 ? "LEFT" : "RIGHT");
                if (ry != 0 && ry != Math.round(last[1])) onSeqButton(ry < 0 ? "UP" : "DOWN");
            } else {
                String dev = devLabel(e.getDevice());
                if (rx != Math.round(last[0])) {
                    log(String.format(Locale.US, "HAT  HAT_X=%+d %-14s %s", rx,
                            rx < 0 ? "(D-pad Left)" : rx > 0 ? "(D-pad Right)" : "(released)", dev));
                }
                if (ry != Math.round(last[1])) {
                    log(String.format(Locale.US, "HAT  HAT_Y=%+d %-14s %s", ry,
                            ry < 0 ? "(D-pad Up)" : ry > 0 ? "(D-pad Down)" : "(released)", dev));
                }
                if ((lt > 0.5f) != (last[2] > 0.5f)) {
                    log(String.format(Locale.US, "AXIS left trigger %s (%.2f) %s",
                            lt > 0.5f ? "pressed" : "released", lt, dev));
                }
                if ((rt > 0.5f) != (last[3] > 0.5f)) {
                    log(String.format(Locale.US, "AXIS right trigger %s (%.2f) %s",
                            rt > 0.5f ? "pressed" : "released", rt, dev));
                }
            }
            last[0] = hx;
            last[1] = hy;
            last[2] = lt;
            last[3] = rt;
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    // ------------------------------------------------------------------ diagnostics: button test

    private void toggleCapture() {
        if (capturing) {
            stopCapture();
            return;
        }
        stopSeqTest();
        capturing = true;
        lastAxes.clear();
        captureBtn.setText("Stop button test");
        log("");
        log("=== Button test started " + now());
        logPads();
        countdown("BUTTON TEST", "Press once each: " + BUTTON_ORDER, CAPTURE_SECONDS, this::stopCapture);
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

    // ------------------------------------------------------------------ diagnostics: raw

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
        stopSeqTest();
        diagBtn.setText("Stop diagnostic");
        log("");
        log("=== Raw diagnostic started " + now());

        new Thread(() -> {
            try {
                Process p = ShizukuShell.newProcess(new String[]{"sh", "-c", script, "padpin", "--stdout"});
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
            } catch (Throwable t) {
                log("Diagnostic failed: " + t);
            } finally {
                diagProcess = null;
                ui.post(() -> {
                    if (timer != null) timer.cancel();
                    hideBanner();
                    diagBtn.setText("Run raw diagnostic");
                    refreshStatus();
                });
            }
        }, "padpin-diag").start();
        refreshStatus();
    }

    private void onPhase(String phase) {
        String[] parts = phase.split("\\s+");
        int secs = parts.length > 1 ? parseIntOr(parts[1], 0) : 0;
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
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) log(prefix + line);
            } catch (IOException ignored) {
            }
        }, "padpin-stderr");
        t.start();
        return t;
    }

    // ------------------------------------------------------------------ files

    private void exportScript() {
        try {
            String name = saveToDownloads("rp_duo_diag.sh", "application/octet-stream", readAsset(SCRIPT_ASSET));
            if (name != null) {
                log("Saved Download/" + name + ". Run it from Settings > Handheld settings > "
                        + "Run script as root, then open its files in Download/rp_diag.");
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
        if (requestCode != REQ_OPEN || resultCode != RESULT_OK || data == null || data.getData() == null) return;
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
