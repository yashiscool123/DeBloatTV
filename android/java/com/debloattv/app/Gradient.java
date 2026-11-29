package com.debloattv.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A gradient made of up to {@link #MAX_STOPS} colour stops, each with its own position in percent.
 *
 * <p>Deliberately free of Android imports so the parsing, clamping and interpolation can be checked
 * on a desktop JVM (like {@link Blocklist} and {@link Meminfo}). {@link GradientBackdrop} turns the
 * result into something drawable.</p>
 */
public final class Gradient {

    public static final int MIN_STOPS = 2;
    public static final int MAX_STOPS = 5;

    /** Stops offered in the theme screen: darks first, then accents, then lights. */
    public static final String[] PALETTE = {
            "#0B0C10", "#14161D", "#1B2130", "#0F2027", "#10241F", "#25121A", "#2B2118", "#3A2E2A",
            "#FF6A3D", "#FF8A5B", "#FFD166", "#35D07F", "#4DA3FF", "#7FE7DC", "#C77DFF", "#FF5C8A",
            "#EDEAE3", "#FFFFFF"
    };

    /** Angle presets in degrees; 0 runs left to right, 90 top to bottom. */
    public static final int[] ANGLES = {0, 45, 90, 135, 180, 225, 270, 315};
    public static final int DEFAULT_ANGLE = 135;

    public static final String DEFAULT = "#0B0C10@0|#1B2130@100";

    /** One colour and where it sits, 0..100 percent along the gradient. */
    public static final class Stop {
        public final int color;
        public final int position;

        public Stop(int color, int position) {
            this.color = color;
            // -1 means "not given": normalise() spaces it evenly.
            this.position = position < 0 ? -1 : clamp(position, 0, 100);
        }

        public Stop withColor(int newColor) {
            return new Stop(newColor, position);
        }

        public Stop withPosition(int newPosition) {
            return new Stop(color, newPosition);
        }

        @Override
        public String toString() {
            return hex(color) + "@" + position + "%";
        }
    }

    private Gradient() {
    }

    /** Two stops from two colours, evenly spaced. */
    public static List<Stop> defaults(int start, int end) {
        List<Stop> stops = new ArrayList<Stop>();
        stops.add(new Stop(start, 0));
        stops.add(new Stop(end, 100));
        return stops;
    }

    /**
     * Parses {@code #RRGGBB@40|#AARRGGBB@100}. Short stops are placed evenly; the first stop is
     * pinned to 0% and the last to 100%, so a half-typed value can never squash the gradient.
     */
    public static List<Stop> parse(String raw, int fallbackStart, int fallbackEnd) {
        List<Stop> stops = new ArrayList<Stop>();
        if (raw != null) {
            for (String chunk : raw.split("\\|")) {
                String piece = chunk.trim();
                if (piece.length() == 0) {
                    continue;
                }
                String colourPart = piece;
                int position = -1;
                int at = piece.lastIndexOf('@');
                if (at > 0) {
                    colourPart = piece.substring(0, at);
                    position = readInt(piece.substring(at + 1).replace("%", "").trim(), -1);
                }
                if (!isColour(colourPart)) {
                    continue;
                }
                stops.add(new Stop(parseColor(colourPart, 0xFF000000), position));
                if (stops.size() == MAX_STOPS) {
                    break;
                }
            }
        }
        if (stops.size() < MIN_STOPS) {
            return defaults(fallbackStart, fallbackEnd);
        }
        return normalise(stops);
    }

    /** Fills missing positions evenly, sorts by position and pins the ends. */
    public static List<Stop> normalise(List<Stop> input) {
        List<Stop> sorted = new ArrayList<Stop>(input);
        boolean anyMissing = false;
        for (Stop stop : sorted) {
            if (stop.position < 0) {
                anyMissing = true;
                break;
            }
        }
        if (anyMissing) {
            for (int i = 0; i < sorted.size(); i++) {
                sorted.set(i, sorted.get(i).withPosition(Math.round(100f * i / (sorted.size() - 1))));
            }
        } else {
            sortByPosition(sorted);
        }
        List<Stop> out = new ArrayList<Stop>();
        int count = sorted.size();
        for (int i = 0; i < count; i++) {
            int position = sorted.get(i).position;
            if (i == 0) {
                position = 0;
            } else if (i == count - 1) {
                position = 100;
            } else {
                // Never let a middle stop cross its neighbours: that looks like a broken gradient.
                int floor = sorted.get(i - 1).position + 1;
                int ceiling = 100 - (count - 1 - i);
                position = clamp(position, floor, Math.max(floor, ceiling));
            }
            out.add(new Stop(sorted.get(i).color, position));
        }
        return out;
    }

    private static void sortByPosition(List<Stop> stops) {
        for (int i = 1; i < stops.size(); i++) {
            Stop value = stops.get(i);
            int j = i - 1;
            while (j >= 0 && stops.get(j).position > value.position) {
                stops.set(j + 1, stops.get(j));
                j--;
            }
            stops.set(j + 1, value);
        }
    }

    public static String format(List<Stop> stops) {
        StringBuilder text = new StringBuilder();
        for (Stop stop : stops) {
            if (text.length() > 0) {
                text.append('|');
            }
            text.append(hex(stop.color)).append('@').append(stop.position);
        }
        return text.toString();
    }

    /** The colour at {@code t} (0..1), interpolated between the stops around it. */
    public static int at(List<Stop> stops, float t) {
        if (stops == null || stops.isEmpty()) {
            return 0xFF0B0C10;
        }
        if (stops.size() == 1) {
            return stops.get(0).color;
        }
        float point = clamp(t, 0f, 1f) * 100f;
        Stop left = stops.get(0);
        for (int i = 1; i < stops.size(); i++) {
            Stop right = stops.get(i);
            if (point <= right.position) {
                float span = right.position - left.position;
                float ratio = span <= 0f ? 1f : (point - left.position) / span;
                return mix(left.color, right.color, ratio);
            }
            left = right;
        }
        return stops.get(stops.size() - 1).color;
    }

    /** The colour halfway along the gradient: the honest base for readable text on top of it. */
    public static int blend(List<Stop> stops) {
        return at(stops, 0.5f);
    }

    /** The lightest and darkest stop, so text contrast can be checked against both ends. */
    public static int lightest(List<Stop> stops) {
        int best = stops.get(0).color;
        for (Stop stop : stops) {
            if (luminance(stop.color) > luminance(best)) {
                best = stop.color;
            }
        }
        return best;
    }

    public static int darkest(List<Stop> stops) {
        int best = stops.get(0).color;
        for (Stop stop : stops) {
            if (luminance(stop.color) < luminance(best)) {
                best = stop.color;
            }
        }
        return best;
    }

    public static double luminance(int color) {
        return 0.2126 * ((color >> 16) & 0xFF) + 0.7152 * ((color >> 8) & 0xFF)
                + 0.0722 * (color & 0xFF);
    }

    public static int mix(int first, int second, float ratio) {
        float r = clamp(ratio, 0f, 1f);
        int red = Math.round(((first >> 16) & 0xFF) * (1 - r) + ((second >> 16) & 0xFF) * r);
        int green = Math.round(((first >> 8) & 0xFF) * (1 - r) + ((second >> 8) & 0xFF) * r);
        int blue = Math.round((first & 0xFF) * (1 - r) + (second & 0xFF) * r);
        return 0xFF000000 | (red << 16) | (green << 8) | blue;
    }

    public static int clamp(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        return value > max ? max : value;
    }

    public static float clamp(float value, float min, float max) {
        if (value < min) {
            return min;
        }
        return value > max ? max : value;
    }

    /** #RGB / #RRGGBB / #AARRGGBB, or {@code fallback} for anything else. */
    public static int parseColor(String value, int fallback) {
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
        if (clean.length() == 4) {
            int red = readHex(clean.substring(1, 2));
            int green = readHex(clean.substring(2, 3));
            int blue = readHex(clean.substring(3, 4));
            if (red < 0 || green < 0 || blue < 0) {
                return fallback;
            }
            return 0xFF000000 | (red * 17) << 16 | (green * 17) << 8 | (blue * 17);
        }
        if (clean.length() == 7) {
            int rgb = readHex(clean.substring(1));
            return rgb < 0 ? fallback : 0xFF000000 | rgb;
        }
        if (clean.length() == 9) {
            long argb = readLong(clean.substring(1));
            return argb < 0 ? fallback : (int) argb;
        }
        return fallback;
    }

    public static String hex(int color) {
        return String.format(Locale.US, "#%06X", color & 0xFFFFFF);
    }

    /** "#RRGGBB" plus the alpha when the colour is translucent, for display in the editor. */
    public static String label(int color) {
        int alpha = (color >>> 24) & 0xFF;
        return alpha == 0xFF ? hex(color)
                : String.format(Locale.US, "#%02X%06X", alpha, color & 0xFFFFFF);
    }

    /** True only for #RGB, #RRGGBB or #AARRGGBB, so a half-parsed value never becomes a stop. */
    private static boolean isColour(String value) {
        String clean = value == null ? "" : value.trim();
        if (clean.startsWith("#")) {
            clean = clean.substring(1);
        }
        if (clean.length() != 3 && clean.length() != 6 && clean.length() != 8) {
            return false;
        }
        for (int i = 0; i < clean.length(); i++) {
            if (Character.digit(clean.charAt(i), 16) < 0) {
                return false;
            }
        }
        return true;
    }

    private static int readHex(String value) {
        try {
            return Integer.parseInt(value, 16);
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static long readLong(String value) {
        try {
            return Long.parseLong(value, 16);
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static int readInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
