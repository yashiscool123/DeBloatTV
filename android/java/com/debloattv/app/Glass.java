package com.debloattv.app;

import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;

/**
 * Frosted-glass surfaces for the launcher.
 *
 * <p>API 22 has no {@code RenderEffect}, so "glass" here means the parts that actually read as
 * glass on a TV: a translucent fill with a soft top sheen, a 1 px hairline edge, and a bright accent
 * ring on focus. Three finishes are offered:</p>
 *
 * <ul>
 *   <li>{@code auto} - smoked glass on a dark surface, white frost on a light one;</li>
 *   <li>{@code smoke} - always the dark smoked finish, whatever the wallpaper;</li>
 *   <li>{@code milk} - milky white glass with dark text, made for a black background.</li>
 * </ul>
 *
 * <p>A fresh state list is built per view: {@link StateListDrawable} keeps its own bounds, so one
 * instance shared by 200 tiles would make them all draw at the last tile's size. The objects are
 * tiny; bitmaps are what cost memory on this stick, and the launcher keeps only scaled icons.</p>
 */
public final class Glass {

    private Glass() {
    }

    /** The wash a panel puts over its surface, in the chosen finish. */
    public static int tint(int surface, String style) {
        if (ThemeProfile.GLASS_MILK.equals(style)) {
            // Milk: white enough to read as enamel over a black wallpaper, still see-through.
            return Color.argb(0xD9, 252, 252, 255);
        }
        if (ThemeProfile.GLASS_SMOKE.equals(style)) {
            return Color.argb(0xCC, 10, 12, 16);
        }
        return Theme.isLight(surface)
                ? Color.argb(0xCC, 250, 250, 252)
                : Color.argb(0xCC, 10, 12, 16);
    }

    /** Text colour for a panel drawn with {@link #tint(int, String)} over {@code surface}. */
    public static int onGlass(int surface, String style) {
        return Theme.textOn(Theme.composite(surface, tint(surface, style)));
    }

    public static Drawable panel(int accent, int surface, float radiusPx, Resources resources,
                                 String style) {
        boolean milk = ThemeProfile.GLASS_MILK.equals(style);
        boolean light = milk || (ThemeProfile.GLASS_SMOKE.equals(style) == false
                && Theme.isLight(surface));
        int top;
        int bottom;
        int edge;
        int pressed;
        if (milk) {
            top = Color.argb(0xE6, 255, 255, 255);
            bottom = Color.argb(0xCC, 238, 240, 246);
            edge = Color.argb(0x30, 0, 0, 0);
            pressed = Color.argb(0xFF, 255, 255, 255);
        } else if (light) {
            top = Color.argb(0xD9, 255, 255, 255);
            bottom = Color.argb(0xC7, 236, 238, 242);
            edge = Color.argb(0x33, 0, 0, 0);
            pressed = Color.argb(0xF0, 255, 255, 255);
        } else {
            top = Color.argb(0xD9, 24, 27, 34);
            bottom = Color.argb(0xC7, 12, 14, 18);
            edge = Color.argb(0x38, 255, 255, 255);
            pressed = Color.argb(0xF0, 34, 38, 48);
        }
        int ring = Theme.ensureContrast(accent, Theme.composite(surface, top), 3.0);
        float stroke = Math.max(1f, resources.getDisplayMetrics().density);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                shape(top, pressed, ring, stroke * 2f, radiusPx));
        states.addState(new int[]{android.R.attr.state_pressed},
                shape(top, pressed, edge, stroke, radiusPx));
        states.addState(new int[]{}, shape(top, bottom, edge, stroke, radiusPx));
        return states;
    }

    /** The rail: a left-to-right frost that fades out, so app tiles read as sitting on top of it. */
    public static Drawable rail(int surface, String style) {
        boolean milk = ThemeProfile.GLASS_MILK.equals(style);
        boolean light = milk || (!ThemeProfile.GLASS_SMOKE.equals(style) && Theme.isLight(surface));
        return new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{
                        light ? Color.argb(milk ? 0x40 : 0x1C, 0, 0, 0)
                                : Color.argb(0x22, 255, 255, 255),
                        light ? Color.argb(0x05, 0, 0, 0) : Color.argb(0x05, 255, 255, 255)
                });
    }

    private static GradientDrawable shape(int top, int bottom, int stroke, float strokePx,
                                          float radiusPx) {
        GradientDrawable shape = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        shape.setCornerRadius(radiusPx);
        shape.setStroke(Math.max(1, Math.round(strokePx)), stroke);
        return shape;
    }
}
