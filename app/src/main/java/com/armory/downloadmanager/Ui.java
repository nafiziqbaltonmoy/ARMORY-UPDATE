package com.armory.downloadmanager;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.IntConsumer;

/** Small helpers for building the screens in the Armory style. */
final class Ui {
    static final int BG = 0xFF0E1116;
    static final int CARD = 0xFF171C24;
    static final int LINE = 0xFF4A5568;
    static final int TRACK = 0xFF2A323F;
    static final int TEXT = 0xFFF2F5F8;
    static final int MUTED = 0xFF9AA6B6;
    static int ACCENT = 0xFFB6F35C;     // changed by Accent
    static final int LIVE = 0xFFFF6B5E;

    private Ui() {}

    static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable round(Context c, int fill, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radius));
        return d;
    }

    static TextView text(Context c, CharSequence value, float sp, int color, boolean bold) {
        TextView v = new TextView(c);
        v.setText(value);
        v.setTextSize(sp);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    static Button button(Context c, String label, boolean filled, Runnable action) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setStateListAnimator(null);
        b.setMinHeight(dp(c, 48));
        b.setMinimumHeight(dp(c, 48));
        b.setPadding(dp(c, 12), 0, dp(c, 12), 0);
        style(b, filled);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    static void style(Button b, boolean filled) {
        Context c = b.getContext();
        GradientDrawable shape = round(c, filled ? ACCENT : CARD, 14);
        if (!filled) shape.setStroke(dp(c, 1), LINE);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), shape, null));
        b.setTextColor(filled ? BG : TEXT);
    }

    static EditText input(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextSize(14);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        GradientDrawable shape = round(c, CARD, 12);
        shape.setStroke(dp(c, 1), LINE);
        e.setBackground(shape);
        e.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        e.setMinHeight(dp(c, 48));
        return e;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = column(c);
        l.setBackground(round(c, CARD, 16));
        l.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        return l;
    }

    /** Adds a full width child with a gap above it. */
    static <T extends View> T add(LinearLayout parent, T child, int gap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(parent.getContext(), gap);
        parent.addView(child, p);
        return child;
    }

    /** Adds children of equal width to a row. */
    static <T extends View> T share(LinearLayout row, T child) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        if (row.getChildCount() > 0) p.leftMargin = dp(row.getContext(), 8);
        row.addView(child, p);
        return child;
    }

    static LinearLayout chips(Context c, String[] labels, int selected, IntConsumer onPick) {
        LinearLayout row = row(c);
        Button[] buttons = new Button[labels.length];
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            buttons[i] = button(c, labels[i], i == selected, () -> {
                for (int j = 0; j < buttons.length; j++) style(buttons[j], j == index);
                onPick.accept(index);
            });
            buttons[i].setPadding(0, 0, 0, 0);
            buttons[i].setTextSize(13);
            buttons[i].setMinWidth(0);
            buttons[i].setMinimumWidth(0);
            share(row, buttons[i]);
        }
        return row;
    }

    static Switch toggle(Context c, String label, boolean on, java.util.function.Consumer<Boolean> change) {
        Switch s = new Switch(c);
        s.setText(label);
        s.setTextColor(TEXT);
        s.setTextSize(15);
        s.setChecked(on);
        s.setBackground(round(c, CARD, 16));
        s.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        s.setOnCheckedChangeListener((button, checked) -> change.accept(checked));
        return s;
    }

    static ScrollView scroll(Context c, LinearLayout content) {
        ScrollView s = new ScrollView(c);
        s.setFillViewport(true);
        content.setPadding(dp(c, 18), dp(c, 18), dp(c, 18), dp(c, 24));
        s.addView(content);
        return s;
    }

    static void toast(Context c, String message) {
        Toast.makeText(c, message, Toast.LENGTH_LONG).show();
    }

    /** Returns a usable web address, or null. */
    static String webAddress(String input) {
        String s = input.trim();
        if (s.isEmpty() || s.contains(" ")) return null;
        if (!s.matches("(?i)^[a-z][a-z0-9+.-]*://.*")) s = "https://" + s;
        String lower = s.toLowerCase(java.util.Locale.ROOT);
        boolean web = lower.startsWith("http://") || lower.startsWith("https://");
        return web && s.indexOf('.') > 0 ? s : null;
    }
}
