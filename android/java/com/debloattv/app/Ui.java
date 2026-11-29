package com.debloattv.app;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Small view helpers. Everything is built in code: no AndroidX, no layout files, runs on API 21. */
public final class Ui {

    public static final int BG = Color.parseColor("#0B0C10");
    public static final int CARD = Color.parseColor("#14161D");
    public static final int TEXT = Color.parseColor("#EDEEF2");
    public static final int MUTED = Color.parseColor("#9AA0B0");
    public static final int ACCENT = Color.parseColor("#FF6A3D");

    private Ui() {
    }

    public static int dp(Activity activity, int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                activity.getResources().getDisplayMetrics());
    }

    public static LinearLayout screen(Activity activity, String title, String subtitle) {
        ScrollView scroll = new ScrollView(activity);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(activity, 40), dp(activity, 28), dp(activity, 40), dp(activity, 40));
        scroll.addView(root);

        TextView heading = new TextView(activity);
        heading.setText(title);
        heading.setTextColor(TEXT);
        heading.setTextSize(26);
        heading.setGravity(Gravity.START);
        root.addView(heading);

        if (subtitle != null) {
            TextView sub = new TextView(activity);
            sub.setText(subtitle);
            sub.setTextColor(MUTED);
            sub.setTextSize(13);
            sub.setPadding(0, dp(activity, 4), 0, dp(activity, 16));
            root.addView(sub);
        }

        activity.setContentView(scroll);
        focusFirst(root);
        return root;
    }

    /**
     * A TV remote can only move between views that are focusable, and a screen with no focused view
     * ignores the D-pad entirely. Every screen funnels through here so the first control gets focus.
     */
    public static void focusFirst(final ViewGroup root) {
        root.post(new Runnable() {
            @Override
            public void run() {
                if (root.findFocus() != null) {
                    return;
                }
                focusFirstIn(root);
            }
        });
    }

    private static boolean focusFirstIn(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) {
                continue;
            }
            if (child instanceof ViewGroup && focusFirstIn((ViewGroup) child)) {
                return true;
            }
            if (child.isFocusable() && child.isEnabled()) {
                return child.requestFocus();
            }
        }
        return false;
    }

    /** A pill the D-pad can stop on and the OK button can activate; used for the theme/weather picks. */
    public static TextView chip(Activity activity, LinearLayout parent, String label,
                                View.OnClickListener listener) {
        TextView chip = new TextView(activity);
        chip.setText(label);
        chip.setTextSize(13);
        chip.setTextColor(ACCENT);
        chip.setGravity(Gravity.CENTER);
        chip.setFocusable(true);
        chip.setFocusableInTouchMode(true);
        chip.setClickable(true);
        chip.setBackgroundResource(R.drawable.chip_bg);
        chip.setPadding(dp(activity, 16), dp(activity, 8), dp(activity, 16), dp(activity, 8));
        chip.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.rightMargin = dp(activity, 8);
        params.topMargin = dp(activity, 6);
        parent.addView(chip, params);
        return chip;
    }

    /** Selected chips get the accent fill; every chip keeps the D-pad focus ring. */
    public static void styleChip(TextView chip, boolean selected) {
        chip.setSelected(selected);
        chip.setTextColor(selected ? Color.parseColor("#14161C") : ACCENT);
    }

    public static TextView text(Activity activity, LinearLayout parent, String value, int color,
                               int sizeSp) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(sizeSp);
        view.setPadding(0, dp(activity, 2), 0, dp(activity, 6));
        parent.addView(view);
        return view;
    }

    public static TextView section(Activity activity, LinearLayout parent, String title) {
        TextView view = text(activity, parent, title, ACCENT, 12);
        view.setPadding(0, dp(activity, 16), 0, dp(activity, 6));
        view.setAllCaps(true);
        return view;
    }

    public static CheckBox check(Activity activity, LinearLayout parent, String label, String detail,
                                 boolean checked) {
        CheckBox box = new CheckBox(activity);
        box.setText(detail == null ? label : label + "  ·  " + detail);
        box.setChecked(checked);
        box.setTextColor(TEXT);
        box.setTextSize(14);
        box.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10));
        box.setBackgroundResource(R.drawable.row_bg);
        box.setButtonTintList(null);
        // A tick box the remote cannot reach is useless: make it focusable explicitly instead of
        // relying on the widget default, which a vendor theme can override.
        box.setFocusable(true);
        box.setFocusableInTouchMode(true);
        box.setClickable(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(activity, 6);
        parent.addView(box, params);
        return box;
    }

    public static Button button(Activity activity, LinearLayout parent, String label,
                                View.OnClickListener listener) {
        Button button = new Button(activity);
        button.setText(label);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setTextColor(ACCENT);
        // Same focus selector as the rows, so the D-pad highlight is always visible on a TV.
        button.setBackgroundResource(R.drawable.row_bg);
        button.setPadding(dp(activity, 18), dp(activity, 8), dp(activity, 18), dp(activity, 8));
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.rightMargin = dp(activity, 12);
        params.topMargin = dp(activity, 10);
        parent.addView(button, params);
        return button;
    }

    /**
     * A row of controls that wraps instead of overflowing the screen. On a TV a settings page cannot
     * be scrolled sideways, so a fifth button past the right edge is simply unreachable; every row of
     * buttons, chips and labels goes through here.
     */
    public static LinearLayout row(Activity activity, LinearLayout parent) {
        WrapRow row = new WrapRow(activity);
        parent.addView(row);
        return row;
    }

    /** A caution confirmation: title, what will change, and an explicit confirm label. */
    public static void caution(final Activity activity, String title, String message,
                               String confirmLabel, final Runnable action) {
        new android.app.AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(confirmLabel, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        action.run();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    public static TextView log(Activity activity, LinearLayout parent) {
        TextView view = new TextView(activity);
        view.setTextColor(Color.parseColor("#B9C0D4"));
        view.setTextSize(12);
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Color.parseColor("#0F1116"));
        shape.setCornerRadius(dp(activity, 8));
        view.setBackground(shape);
        view.setTextIsSelectable(true);
        // Selectable text grabs D-pad focus on API 21 and would trap the remote inside the log.
        view.setFocusable(false);
        view.setFocusableInTouchMode(false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(activity, 14);
        parent.addView(view, params);
        return view;
    }

    public static String bytes(long value) {
        if (value < 1024) {
            return value + " B";
        }
        if (value < 1024 * 1024) {
            return String.format(java.util.Locale.US, "%.1f KB", value / 1024.0);
        }
        if (value < 1024L * 1024 * 1024) {
            return String.format(java.util.Locale.US, "%.1f MB", value / (1024.0 * 1024));
        }
        return String.format(java.util.Locale.US, "%.2f GB", value / (1024.0 * 1024 * 1024));
    }
}
