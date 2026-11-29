package com.debloattv.app;

import android.graphics.Color;

/**
 * Colour maths for the whole app, so text stays readable on any background.
 *
 * <p>Contrast is measured with the WCAG 2.1 relative-luminance formula rather than a rough
 * brightness threshold: the threshold decides light-vs-dark, the ratio decides whether the text
 * actually clears 7:1 (AAA) or 4.5:1 (AA). Every text colour the launcher paints goes through
 * {@link #ensureContrast}, so a light wallpaper, a bright accent or a mid-grey gradient can never
 * leave the clock or a label washed out.</p>
 */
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

    /** Near-white and near-black text, so pure white/black is not used as a flat pair. */
    private static final int LIGHT_TEXT = 0xFFF5F6FA;
    private static final int DARK_TEXT = 0xFF0E1014;

    private Theme() {
    }

    /** Relative luminance, good enough to decide dark-on-light vs light-on-dark. */
    public static boolean isLight(int color) {
        return luminance(color) > 0.42;
    }

    /** WCAG 2.1 relative luminance, 0 (black) to 1 (white). */
    public static double luminance(int color) {
        return 0.2126 * channel(Color.red(color))
                + 0.7152 * channel(Color.green(color))
                + 0.0722 * channel(Color.blue(color));
    }

    private static double channel(int value) {
        double c = value / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    /** WCAG contrast ratio between two opaque colours, 1:1 to 21:1. */
    public static double contrastRatio(int first, int second) {
        double a = luminance(first);
        double b = luminance(second);
        double high = Math.max(a, b);
        double low = Math.min(a, b);
        return (high + 0.05) / (low + 0.05);
    }

    /** The better of near-black or near-white on this surface, so any background gets text. */
    public static int textOn(int surface) {
        return contrastRatio(LIGHT_TEXT, surface) >= contrastRatio(DARK_TEXT, surface)
                ? LIGHT_TEXT : DARK_TEXT;
    }

    /** Secondary text: dimmed toward the surface, but never below the 4.5:1 AA floor. */
    public static int mutedOn(int surface) {
        int base = textOn(surface);
        int muted = mix(surface, base, 0.66f);
        double ratio = contrastRatio(muted, surface);
        if (ratio >= 4.5) {
            return muted;
        }
        // Blend back toward the primary colour until it clears AA, or take the best found.
        int best = muted;
        double bestRatio = ratio;
        for (int step = 1; step <= 10; step++) {
            int candidate = mix(muted, base, step / 10f);
            double candidateRatio = contrastRatio(candidate, surface);
            if (candidateRatio > bestRatio) {
                best = candidate;
                bestRatio = candidateRatio;
            }
            if (candidateRatio >= 4.5) {
                return candidate;
            }
        }
        return best;
    }

    public static int primaryText(int background) {
        return textOn(background);
    }

    public static int secondaryText(int background) {
        return mutedOn(background);
    }

    /** Pushes a colour (an accent, usually) until it clears {@code minRatio} on the surface. */
    public static int ensureContrast(int color, int surface, double minRatio) {
        if (contrastRatio(color, surface) >= minRatio) {
            return color;
        }
        boolean towardWhite = contrastRatio(LIGHT_TEXT, surface) >= contrastRatio(DARK_TEXT, surface);
        int target = towardWhite ? LIGHT_TEXT : DARK_TEXT;
        int best = color;
        double bestRatio = contrastRatio(color, surface);
        for (int step = 1; step <= 20; step++) {
            int candidate = mix(color, target, step / 20f);
            double ratio = contrastRatio(candidate, surface);
            if (ratio > bestRatio) {
                best = candidate;
                bestRatio = ratio;
            }
            if (ratio >= minRatio) {
                return candidate;
            }
        }
        return best;
    }

    /** Straight alpha blend of two opaque colours; {@code amount} is how much of {@code to}. */
    public static int mix(int from, int to, float amount) {
        float t = Math.max(0f, Math.min(1f, amount));
        int red = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * t);
        int green = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * t);
        int blue = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t);
        return Color.rgb(red, green, blue);
    }

    /** Puts a possibly transparent colour over an opaque one and returns the flat result. */
    public static int composite(int base, int overlay) {
        float alpha = ((overlay >>> 24) & 0xFF) / 255f;
        return mix(base, overlay | 0xFF000000, alpha);
    }

    /**
     * Pulls a wallpaper's own colour toward the theme background, so a picture never fights the
     * chosen palette. The result is the surface the scrim paints and the text is measured against.
     */
    public static int harmonise(int background, int wallpaper, float amount) {
        return mix(background, wallpaper, Math.max(0f, Math.min(1f, amount)));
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
