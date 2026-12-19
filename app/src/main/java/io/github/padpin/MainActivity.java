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
import android.widget.SeekBar;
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

    private static final String[] SUGGESTED = {
            "UP", "2", "LEFT", "4", "RIGHT", "6", "DOWN", "8",
            "A", "5", "B", "0", "X", "7", "Y", "9", "L1", "1", "R1", "3"
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final StringBuilder logBuf = new StringBuilder();
    private boolean logDirty = false;
    private SharedPreferences prefs;

    private LinearLayout split;
    private TextView shizukuChip;
    private TextView helperChip;
    private TextView padChip;
    private Button helperMainBtn;
    private LinearLayout diagBody;
    private Boolean helperRunning = null;
    private boolean helperOutdated = false;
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
        getWindow().getDecorView().setBackgroundColor(Ui.BG);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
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
        checkHelperQuietly();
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
        split.setBackgroundColor(Ui.BG);
        int pad = dp(16);

        ScrollView controlsScroll = new ScrollView(this);
        controlsScroll.setFillViewport(true);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(20), dp(18), dp(12), dp(24));
        controlsScroll.addView(c);

        // ---- Header
        c.addView(Ui.text(this, "PadPIN", 28, Ui.TEXT, true));
        TextView tagline = Ui.text(this, "Unlock with a controller sequence that types your real PIN. "
                + "Android checks it, so passkeys keep working. Your PIN is never stored.", 14, Ui.SUB, false);
        tagline.setPadding(0, dp(4), 0, dp(8));
        c.addView(tagline);
        LinearLayout chips = Ui.row(this);
        shizukuChip = Ui.chip(this);
        helperChip = Ui.chip(this);
        padChip = Ui.chip(this);
        Ui.addGapped(chips, shizukuChip);
        Ui.addGapped(chips, helperChip);
        Ui.addGapped(chips, padChip);
        c.addView(chips);
        grantBtn = Ui.button(this, "Grant Shizuku access", true, v -> requestShizuku());
        LinearLayout grantRow = Ui.row(this);
        Ui.addGapped(grantRow, grantBtn);
        c.addView(grantRow);

        bannerView = Ui.text(this, "", 17, 0xFF1A1300, true);
        bannerView.setBackground(Ui.rect(this, Ui.WARN, 0, 0, 14));
        bannerView.setPadding(pad, dp(12), pad, dp(12));
        bannerView.setVisibility(View.GONE);
        addCard(c, bannerView);

        // ---- Helper
        LinearLayout helperCard = Ui.card(this, "Unlock helper",
                "Wake the device (power or lid), press your sequence, then Start. Select clears. "
                        + "Start on its own opens the PIN pad for touch entry.");
        LinearLayout hRow = Ui.row(this);
        helperMainBtn = Ui.button(this, "Start helper", true, v -> {
            if (Boolean.TRUE.equals(helperRunning)) stopHelper();
            else startHelper(false);
        });
        Ui.addGapped(hRow, helperMainBtn);
        Ui.addGapped(hRow, Ui.button(this, "Dry run", false, v -> startHelper(true)));
        Ui.addGapped(hRow, Ui.button(this, "Refresh", false, v -> {
            refreshStatus();
            helperStatus();
        }));
        helperCard.addView(hRow);
        helperButtons.add(helperMainBtn);
        helperButtons.add((Button) hRow.getChildAt(1));
        helperButtons.add((Button) hRow.getChildAt(2));
        CheckBox liveCheck = Ui.check(this, "Type each press live (dots appear as you press)",
                prefs.getBoolean("liveTyping", true));
        liveCheck.setOnCheckedChangeListener((v, on) -> {
            prefs.edit().putBoolean("liveTyping", on).apply();
            toast("Restart the helper to apply.");
        });
        LinearLayout.LayoutParams lvlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lvlp.topMargin = dp(10);
        helperCard.addView(liveCheck, lvlp);
        CheckBox openCheck = Ui.check(this, "Go straight to the PIN pad when the device wakes",
                prefs.getBoolean("autoOpen", true));
        openCheck.setOnCheckedChangeListener((v, on) -> {
            prefs.edit().putBoolean("autoOpen", on).apply();
            toast("Restart the helper to apply.");
        });
        helperCard.addView(openCheck);
        CheckBox grabCheck = Ui.check(this, "Hide the controller from the lock screen",
                prefs.getBoolean("grab", true));
        grabCheck.setOnCheckedChangeListener((v, on) -> {
            prefs.edit().putBoolean("grab", on).apply();
            toast("Restart the helper to apply.");
        });
        LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cblp.topMargin = dp(10);
        helperCard.addView(grabCheck);
        CheckBox hapticCheck = Ui.check(this, "Vibrate for each counted press",
                prefs.getBoolean("haptics", true));
        helperCard.addView(hapticCheck);
        LinearLayout strengthRow = Ui.row(this);
        strengthRow.setPadding(dp(8), 0, 0, dp(4));
        strengthRow.addView(Ui.text(this, "Buzz length", 14, Ui.TEXT, false));
        SeekBar strength = new SeekBar(this);
        strength.setMax(90); // 10..100 %
        int pct = Math.max(10, Math.min(100, prefs.getInt("hapticPct", 70)));
        strength.setProgress(pct - 10);
        strength.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        strength.setThumbTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        strength.setKeyProgressIncrement(10);
        TextView strengthValue = Ui.text(this, HapticTiming.digitMs(pct) + " ms", 14, Ui.SUB, true);
        strengthValue.setMinWidth(dp(64));
        strengthValue.setGravity(Gravity.END);
        strength.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private long lastPreview;

            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                int p2 = progress + 10;
                strengthValue.setText(HapticTiming.digitMs(p2) + " ms");
                prefs.edit().putInt("hapticPct", p2).apply();
                long now = android.os.SystemClock.uptimeMillis();
                if (fromUser && now - lastPreview > 150) {
                    lastPreview = now;
                    previewVibration();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                previewVibration();
                toast("Restart the helper to apply.");
            }
        });
        strengthRow.addView(strength, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        strengthRow.addView(strengthValue);
        helperCard.addView(strengthRow);
        hapticCheck.setOnCheckedChangeListener((v, on) -> {
            prefs.edit().putBoolean("haptics", on).apply();
            strength.setEnabled(on);
            toast("Restart the helper to apply.");
        });
        strength.setEnabled(hapticCheck.isChecked());
        CheckBox autoStartCheck = Ui.check(this, "Start automatically after a restart",
                prefs.getBoolean("autoStart", false));
        autoStartCheck.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean("autoStart", on).apply());
        helperCard.addView(autoStartCheck);
        TextView hNote = Ui.text(this, "Live typing off: digits are collected silently and typed when you "
                + "press Start.\n"
                + "Vibration: short tap = digit counted, double tap = cleared, "
                + "long buzz = submitted, nothing = that button has no digit.\n"
                + "Keeps running when this app is closed. After a restart it comes "
                + "back once Shizuku is running. The first unlock after a restart is by touch.",
                12.5f, Ui.SUB, false);
        hNote.setPadding(0, dp(6), 0, 0);
        helperCard.addView(hNote);
        addCard(c, helperCard);

        // ---- Mapping
        LinearLayout mapCard = Ui.card(this, "Button digits",
                "Button names follow Android's names for your controller (check them with the sequence "
                        + "test). On Retroid handhelds they match the printed letters in both layouts. "
                        + "Start submits and Select clears, so they can't be digits.");
        String[] choices = {"\u2013", "0", "1", "2", "3", "4", "5", "6", "7", "8", "9"};
        LinearLayout gridRow = null;
        for (int i = 0; i < Buttons.MAPPABLE.length; i++) {
            String b = Buttons.MAPPABLE[i];
            if (i % 2 == 0) {
                gridRow = new LinearLayout(this);
                gridRow.setOrientation(LinearLayout.HORIZONTAL);
                mapCard.addView(gridRow);
            }
            LinearLayout cell = Ui.row(this);
            cell.setBackground(Ui.rect(this, Ui.INSET, 0, 0, 10));
            cell.setPadding(dp(12), dp(2), dp(4), dp(2));
            TextView label = Ui.text(this, Buttons.label(b), 14, Ui.TEXT, false);
            cell.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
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
            cell.addView(s);
            spinners.put(b, s);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.setMargins(0, dp(4), i % 2 == 0 ? dp(8) : 0, dp(4));
            gridRow.addView(cell, clp);
        }
        LinearLayout mapRow = Ui.row(this);
        Ui.addGapped(mapRow, Ui.button(this, "Use suggested", false, v -> applySuggested()));
        Ui.addGapped(mapRow, Ui.button(this, "Clear all", false, v -> clearMapping()));
        mapCard.addView(mapRow);
        mapSummary = Ui.text(this, "", 13, Ui.SUB, false);
        mapSummary.setPadding(0, dp(8), 0, 0);
        mapCard.addView(mapSummary);
        updateMapSummary();
        addCard(c, mapCard);

        // ---- Submit
        LinearLayout subCard = Ui.card(this, "Submitting",
                "Off: press Start after your sequence; mistakes cost nothing until then. "
                        + "On: submits as soon as that many digits are pressed (stores your PIN length, "
                        + "and a mis-press counts as a wrong attempt).");
        autoCheck = Ui.check(this, "Submit automatically after", prefs.getBoolean("autoOn", false));
        autoCheck.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean("autoOn", on).apply());
        autoLenEdit = new EditText(this);
        autoLenEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        autoLenEdit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2)});
        autoLenEdit.setText(String.valueOf(prefs.getInt("autoLen", 6)));
        autoLenEdit.setEms(2);
        autoLenEdit.setTextColor(Ui.TEXT);
        autoLenEdit.setGravity(Gravity.CENTER);
        autoLenEdit.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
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
        LinearLayout autoRow = Ui.row(this);
        autoRow.addView(autoCheck);
        autoRow.addView(autoLenEdit);
        autoRow.addView(Ui.text(this, " digits", 14, Ui.TEXT, false));
        subCard.addView(autoRow);
        addCard(c, subCard);

        // ---- Test
        LinearLayout testCard = Ui.card(this, "Test your sequence",
                "Shows the PIN your sequence types; nothing is unlocked. Set exactly that PIN in "
                        + "Settings \u203A Security \u203A Screen lock (6+ digits is best).");
        seqBtn = Ui.button(this, "Start sequence test", false, v -> toggleSeqTest());
        LinearLayout tRow = Ui.row(this);
        Ui.addGapped(tRow, seqBtn);
        testCard.addView(tRow);
        seqView = Ui.text(this, "", 15, Ui.TEXT, false);
        seqView.setTypeface(Typeface.MONOSPACE);
        seqView.setBackground(Ui.rect(this, Ui.INSET, 0, 0, 10));
        seqView.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        svlp.topMargin = dp(12);
        testCard.addView(seqView, svlp);
        renderSeq(null);
        addCard(c, testCard);

        // ---- Diagnostics (collapsed)
        LinearLayout diagCard = Ui.card(this, null, null);
        LinearLayout dHead = Ui.row(this);
        dHead.addView(Ui.text(this, "Diagnostics", 18, Ui.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        diagBody = new LinearLayout(this);
        diagBody.setOrientation(LinearLayout.VERTICAL);
        diagBody.setVisibility(View.GONE);
        Button dToggle = Ui.button(this, "Show", false, null);
        dToggle.setOnClickListener(v -> {
            boolean show = diagBody.getVisibility() != View.VISIBLE;
            diagBody.setVisibility(show ? View.VISIBLE : View.GONE);
            dToggle.setText(show ? "Hide" : "Show");
        });
        dHead.addView(dToggle);
        diagCard.addView(dHead);
        TextView dText = Ui.text(this, "Button test shows what Android reports for each control ("
                + CAPTURE_SECONDS + " s). The raw diagnostic reads the controller directly and checks the "
                + "lock screen (about 40 s: press every control once, then lock the device).", 13.5f, Ui.SUB, false);
        dText.setPadding(0, dp(10), 0, dp(4));
        diagBody.addView(dText);
        LinearLayout d1 = Ui.row(this);
        captureBtn = Ui.button(this, "Start button test", false, v -> toggleCapture());
        diagBtn = Ui.button(this, "Run raw diagnostic", false, v -> runDiagnostic());
        Ui.addGapped(d1, captureBtn);
        Ui.addGapped(d1, diagBtn);
        diagBody.addView(d1);
        LinearLayout d2 = Ui.row(this);
        Ui.addGapped(d2, Ui.button(this, "Save root script", false, v -> exportScript()));
        Ui.addGapped(d2, Ui.button(this, "Open a results file", false, v -> openResultsFile()));
        diagBody.addView(d2);
        diagCard.addView(diagBody);
        addCard(c, diagCard);

        // ---- Log panel
        LinearLayout logPanel = new LinearLayout(this);
        logPanel.setOrientation(LinearLayout.VERTICAL);
        logPanel.setPadding(dp(8), dp(18), dp(20), dp(18));
        LinearLayout lHead = Ui.row(this);
        lHead.addView(Ui.text(this, "Activity", 18, Ui.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Ui.addGapped(lHead, Ui.button(this, "Save", false, v -> saveLog()));
        Ui.addGapped(lHead, Ui.button(this, "Copy", false, v -> copyLog()));
        Ui.addGapped(lHead, Ui.button(this, "Clear", false, v -> clearLog()));
        logPanel.addView(lHead);
        logScroll = new ScrollView(this);
        logScroll.setBackground(Ui.rect(this, Ui.INSET, Ui.STROKE, 1, 16));
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        logView.setTextColor(0xFFC9D1D9);
        logView.setLineSpacing(0, 1.1f);
        logView.setPadding(dp(14), dp(12), dp(14), dp(12));
        logScroll.addView(logView);
        LinearLayout.LayoutParams lslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lslp.topMargin = dp(10);
        logPanel.addView(logScroll, lslp);

        // Android 15+ draws apps edge to edge; keep content clear of the status and navigation bars.
        split.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets b = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                v.setPadding(b.left, b.top, b.right, b.bottom);
            } else {
                v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });

        split.addView(controlsScroll, new LinearLayout.LayoutParams(0, 0, 3f));
        split.addView(logPanel, new LinearLayout.LayoutParams(0, 0, 2f));
        applyOrientation(getResources().getConfiguration());
        return split;
    }

    private void addCard(LinearLayout parent, View card) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        parent.addView(card, lp);
    }

    private void applyOrientation(Configuration cfg) {
        boolean horizontal = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE;
        split.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        float[] weights = horizontal ? new float[]{3f, 2f} : new float[]{3f, 1.4f};
        for (int i = 0; i < split.getChildCount(); i++) {
            View v = split.getChildAt(i);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) v.getLayoutParams();
            lp.width = horizontal ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
            lp.height = horizontal ? ViewGroup.LayoutParams.MATCH_PARENT : 0;
            lp.weight = weights[Math.min(i, 1)];
            v.setLayoutParams(lp);
        }
    }

    private int dp(int v) {
        return Ui.dp(this, v);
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
        showBanner(head + " \u2022 " + seconds + " s\n" + body);
        timer = new CountDownTimer(seconds * 1000L, 250) {
            @Override
            public void onTick(long ms) {
                showBanner(head + " \u2022 " + ((ms + 999) / 1000) + " s\n" + body);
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
        boolean running = ShizukuShell.isRunning();
        boolean ready = ShizukuShell.hasPermission();
        if (!running) Ui.setChip(shizukuChip, "Shizuku off", Ui.BAD);
        else if (!ready) Ui.setChip(shizukuChip, "Shizuku: allow access", Ui.WARN);
        else Ui.setChip(shizukuChip, "Shizuku ready", Ui.OK);
        String pad = controllerSummary();
        Ui.setChip(padChip, pad, pad.startsWith("No") ? Ui.WARN : Ui.ACCENT);
        setHelperChip();

        grantBtn.setVisibility(running && !ready ? View.VISIBLE : View.GONE);
        diagBtn.setEnabled(diagProcess != null || ready);
        for (Button b : helperButtons) b.setEnabled(ready && !helperBusy);
    }

    private void setHelperChip() {
        if (helperRunning == null) Ui.setChip(helperChip, "Helper: unknown", Ui.SUB);
        else if (helperRunning && dryRunActive) Ui.setChip(helperChip, "Helper: dry run", Ui.WARN);
        else if (helperRunning && helperOutdated) Ui.setChip(helperChip, "Helper outdated: restart it", Ui.WARN);
        else if (helperRunning) Ui.setChip(helperChip, "Helper running", Ui.OK);
        else Ui.setChip(helperChip, "Helper stopped", Ui.SUB);
        helperMainBtn.setText(Boolean.TRUE.equals(helperRunning) ? "Stop helper" : "Start helper");
    }

    private void updateHelperState(String statusOutput) {
        boolean r = statusOutput != null && statusOutput.contains("Helper: RUNNING");
        ui.post(() -> {
            helperRunning = r;
            if (!r) helperOutdated = false;
            if (!r) dryRunActive = false;
            setHelperChip();
        });
    }

    private void checkHelperQuietly() {
        if (!ShizukuShell.hasPermission() || helperBusy) return;
        final String mine = HelperLauncher.appVersion(this);
        new Thread(() -> {
            try {
                String running = HelperLauncher.runningVersion();
                ui.post(() -> {
                    helperRunning = running != null;
                    if (running == null) dryRunActive = false;
                    helperOutdated = running != null && !running.equals(mine);
                    setHelperChip();
                    if (helperOutdated) {
                        log("The running helper is from an older version of PadPIN. Tap Stop helper, "
                                + "then Start helper, to use this version.");
                    }
                });
            } catch (Throwable ignored) {
            }
        }, "padpin-check").start();
    }

    private String controllerSummary() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && !d.isVirtual() && isPadSource(d.getSources())) {
                String n = d.getName();
                if (d.getVendorId() == 0x2022) {
                    return Buttons.retroidSwap(d.getVendorId(), n) ? "Retroid (Xbox layout)" : "Retroid (Retro layout)";
                }
                return n.length() > 28 ? n.substring(0, 27) + "\u2026" : n;
            }
        }
        return "No controller";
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
        return HelperLauncher.mapping(prefs);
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
        return HelperLauncher.autoLen(prefs);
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
        setHelperBusy(true);
        log("");
        log("=== " + (dry ? "Starting helper in DRY RUN" : "Starting helper") + " " + now());
        final Context app = getApplicationContext();
        new Thread(() -> {
            try {
                String out = HelperLauncher.start(app, dry);
                log(out);
                updateHelperState(out);
                ui.post(() -> {
                    dryRunActive = dry;
                    helperOutdated = false; // just started from this version
                    setHelperChip();
                    if (dry) {
                        log("Dry run: press buttons, then tap Helper status to see them. Tap Stop helper "
                                + "when done. The dry-run log shows your sequence; tap Clear afterwards.");
                    } else {
                        log("Helper is live. Lock the device and try: wake, your sequence, Start.");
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
        final Context app = getApplicationContext();
        new Thread(() -> {
            try {
                String out = HelperLauncher.stop(app);
                log(out);
                updateHelperState(out);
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
                String out = HelperLauncher.status();
                log(out);
                updateHelperState(out);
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
                    InputDevice dev = e.getDevice();
                    boolean swap = dev != null && Buttons.retroidSwap(dev.getVendorId(), dev.getName());
                    String b = Buttons.fromAndroidKey(e.getKeyCode(), swap);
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
                // Controllers whose L2/R2 are analog only (no key press): count past halfway.
                InputDevice dev = e.getDevice();
                boolean[] tk = dev != null ? dev.hasKeys(KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2)
                        : new boolean[]{true, true};
                if (!tk[0] && lt > 0.5f && last[2] <= 0.5f) onSeqButton("L2");
                if (!tk[1] && rt > 0.5f && last[3] <= 0.5f) onSeqButton("R2");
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

    /** Lets you feel the chosen strength: the same tap the helper uses for a digit. */
    private void previewVibration() {
        int ms = HapticTiming.digitMs(HelperLauncher.hapticPct(prefs));
        if (ShizukuShell.hasPermission()) {
            // Same command the helper uses, so it feels identical (and ignores touch-vibration settings).
            new Thread(() -> {
                try {
                    ShizukuShell.run("cmd vibrator_manager synced -f oneshot " + ms + " 255", null, 5);
                } catch (Throwable ignored) {
                }
            }, "padpin-preview").start();
            return;
        }
        android.os.Vibrator v = (android.os.Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (v != null && v.hasVibrator()) {
            v.vibrate(android.os.VibrationEffect.createOneShot(ms, 255));
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
