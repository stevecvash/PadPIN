package io.github.padpin;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colors and small view factories for PadPIN's dark, card-based look. */
final class Ui {

    private Ui() {}

    static final int BG = 0xFF111317;
    static final int CARD = 0xFF1B1E24;
    static final int STROKE = 0xFF2A2F37;
    static final int INSET = 0xFF0C0E11;
    static final int TEXT = 0xFFE8EAED;
    static final int SUB = 0xFF9AA3AD;
    static final int ACCENT = 0xFF5EC4B6;
    static final int ON_ACCENT = 0xFF06201D;
    static final int OK = 0xFF66BB6A;
    static final int WARN = 0xFFFFB74D;
    static final int BAD = 0xFFEF6C6C;
    static final int FOCUS = 0xFFFFFFFF;

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    static GradientDrawable rect(Context c, int fill, int stroke, int strokeDp, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (strokeDp > 0) g.setStroke(dp(c, strokeDp), stroke);
        return g;
    }

    /** Button background with a clear outline when focused, so controller navigation is easy to follow. */
    private static Drawable buttonBg(Context c, int fill, int pressed) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{-android.R.attr.state_enabled}, rect(c, 0xFF24282F, 0, 0, 12));
        s.addState(new int[]{android.R.attr.state_pressed}, rect(c, pressed, FOCUS, 2, 12));
        s.addState(new int[]{android.R.attr.state_focused}, rect(c, fill, FOCUS, 3, 12));
        s.addState(new int[]{}, rect(c, fill, 0, 0, 12));
        return s;
    }

    static Button button(Context c, String text, boolean primary, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setStateListAnimator(null);
        b.setMinHeight(dp(c, 44));
        b.setMinimumHeight(dp(c, 44));
        b.setPadding(dp(c, 18), dp(c, 8), dp(c, 18), dp(c, 8));
        int[][] states = {new int[]{-android.R.attr.state_enabled}, new int[]{}};
        if (primary) {
            b.setBackground(buttonBg(c, ACCENT, 0xFF7FD6CA));
            b.setTextColor(new ColorStateList(states, new int[]{0xFF6B7280, ON_ACCENT}));
        } else {
            b.setBackground(buttonBg(c, 0xFF2A2F37, 0xFF363C46));
            b.setTextColor(new ColorStateList(states, new int[]{0xFF6B7280, TEXT}));
        }
        b.setOnClickListener(l);
        return b;
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    static CheckBox check(Context c, String s, boolean checked) {
        CheckBox cb = new CheckBox(c);
        cb.setText(s);
        cb.setTextColor(TEXT);
        cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        cb.setButtonTintList(ColorStateList.valueOf(ACCENT));
        cb.setChecked(checked);
        cb.setPadding(dp(c, 6), dp(c, 6), 0, dp(c, 6));
        return cb;
    }

    /** A rounded card; returns the card, content goes straight into it. */
    static LinearLayout card(Context c, String title, String subtitle) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rect(c, CARD, STROKE, 1, 16));
        int p = dp(c, 18);
        card.setPadding(p, dp(c, 16), p, dp(c, 18));
        if (title != null) card.addView(text(c, title, 18, TEXT, true));
        if (subtitle != null) {
            TextView st = text(c, subtitle, 13.5f, SUB, false);
            st.setPadding(0, dp(c, 4), 0, dp(c, 10));
            card.addView(st);
        }
        return card;
    }

    static LinearLayout row(Context c) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    /** Adds a view to a horizontal row with a gap to its right. */
    static void addGapped(LinearLayout row, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(row.getContext(), 10);
        lp.topMargin = dp(row.getContext(), 6);
        row.addView(v, lp);
    }

    static TextView chip(Context c) {
        TextView t = text(c, "", 13, TEXT, true);
        t.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        return t;
    }

    static void setChip(TextView t, String text, int color) {
        t.setText("\u25CF  " + text);
        t.setTextColor(color);
        int fill = (color & 0x00FFFFFF) | 0x22000000;
        t.setBackground(rect(t.getContext(), fill, (color & 0x00FFFFFF) | 0x55000000, 1, 999));
    }
}
