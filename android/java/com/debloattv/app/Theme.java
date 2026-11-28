package com.debloattv.app;

import android.graphics.Color;

/** Colour maths for the home screen theme, so text stays readable on any background. */
public final class Theme {

    public static final int DEFAULT_BACKGROUND = 0xFF0B0C10;
    public static final int DEFAULT_ACCENT = 0xFFFF6A3D;

    public static final String[] BACKGROUND_PRESETS = {
            "#0B0C10", "#14161D", "#1B2130", "#0F2027", "#10241F",
            "#25121A", "#2B2118", "#3A2E2A", "#EDEAE3", "#FFFFFF"
    };

    public static final String[] ACCENT_PRESETS = {
            "#FF6A3D", "#4DA3FF", "#35D07F", "#FFD166",
            "#C77DFF", "#FF5C8A", "#7FE7DC", "#EDEEF2"
    };

    private Theme() {
    }

    /** Relative luminance, good enough to decide dark-on-light vs light-on-dark. */
    public static boolean isLight(int color) {
        double luminance = 0.2126 * Color.red(color) + 0.7152 * Color.green(color)
                + 0.0722 * Color.blue(color);
        return luminance > 150;
    }

    public static int primaryText(int background) {
        return isLight(background) ? 0xFF14161C : 0xFFEDEEF2;
    }

    public static int secondaryText(int background) {
        return isLight(background) ? 0xFF4C5261 : 0xFF9AA0B0;
    }

    /** Scrim laid over a wallpaper so the clock stays readable. */
    public static int scrim(int background, int alpha) {
        return (alpha << 24) | (background & 0x00FFFFFF);
    }

    /** Mixes toward white (factor > 1) or black (factor < 1). */
    public static int shade(int color, float factor) {
        int red = Math.min(255, Math.round(Color.red(color) * factor));
        int green = Math.min(255, Math.round(Color.green(color) * factor));
        int blue = Math.min(255, Math.round(Color.blue(color) * factor));
        return Color.rgb(red, green, blue);
    }

    /** Average of two colours, used to pick readable text over a gradient. */
    public static int blend(int first, int second) {
        return Color.rgb((Color.red(first) + Color.red(second)) / 2,
                (Color.green(first) + Color.green(second)) / 2,
                (Color.blue(first) + Color.blue(second)) / 2);
    }

    public static String hex(int color) {
        return String.format(java.util.Locale.US, "#%06X", color & 0xFFFFFF);
    }

    /** Parses #RGB / #RRGGBB / #AARRGGBB, or returns fallback on anything else. */
    public static int parse(String value, int fallback) {
        if (value == null) {
            return fallback;
        }
        String clean = value.trim();
        if (clean.length() == 0) {
            return fallback;
        }
        if (!clean.startsWith("#")) {
            clean = "#" + clean;
        }
        if (clean.length() != 4 && clean.length() != 7 && clean.length() != 9) {
            return fallback;
        }
        try {
            return Color.parseColor(clean);
        } catch (Throwable ignored) {
            return fallback;
        }
    }
}
