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
 * ring on focus. The fill direction follows the surface, so a white theme gets smoked glass and a
 * dark theme gets frosted white.</p>
 *
 * <p>A fresh state list is built per view: {@link StateListDrawable} keeps its own bounds, so one
 * instance shared by 200 tiles would make them all draw at the last tile's size. The objects are
 * tiny; bitmaps are what cost memory on this stick, and the launcher keeps only scaled icons.</p>
 */
public final class Glass {

    private Glass() {
    }

    /**
     * The wash a panel puts over its surface.
     *
     * <p>80% rather than a faint 10%: a TV sits behind bright gradients and photos, and a nearly
     * transparent panel cannot promise a readable label over them. This is smoked glass - some of
     * the picture still shows through - and it makes the text contrast independent of the pixels
     * behind the panel.</p>
     */
    public static int tint(int surface) {
        return Theme.isLight(surface)
                ? Color.argb(0xCC, 250, 250, 252)
                : Color.argb(0xCC, 10, 12, 16);
    }

    /** Text colour for a panel drawn with {@link #tint(int)} over {@code surface}. */
    public static int onGlass(int surface) {
        return Theme.textOn(Theme.composite(surface, tint(surface)));
    }

    /**
     * A focus-aware glass panel. {@code accent} is already contrast-checked against the surface by
     * the caller; the ring is raised again against the panel fill so it stays visible.
     */
    public static Drawable panel(int accent, int surface, float radiusPx, Resources resources) {
        boolean light = Theme.isLight(surface);
        int top = light ? Color.argb(0xD9, 255, 255, 255) : Color.argb(0xD9, 24, 27, 34);
        int bottom = light ? Color.argb(0xC7, 236, 238, 242) : Color.argb(0xC7, 12, 14, 18);
        int edge = light ? Color.argb(0x33, 0, 0, 0) : Color.argb(0x38, 255, 255, 255);
        int pressed = light ? Color.argb(0xF0, 255, 255, 255) : Color.argb(0xF0, 34, 38, 48);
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
    public static Drawable rail(int surface) {
        boolean light = Theme.isLight(surface);
        return new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{
                        light ? Color.argb(0x1C, 0, 0, 0) : Color.argb(0x22, 255, 255, 255),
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
