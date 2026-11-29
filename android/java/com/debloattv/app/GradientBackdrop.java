package com.debloattv.app;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import java.util.List;

/**
 * Draws a {@link Gradient} at any angle, with every stop at its own percentage.
 *
 * <p>{@code GradientDrawable} only knows eight fixed orientations and ignores stop positions, so the
 * home background is painted with a shader instead. The shader is rebuilt only when the bounds or the
 * stops change, never per frame.</p>
 */
public final class GradientBackdrop extends Drawable {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF area = new RectF();
    private final RectF clipped = new RectF();
    private final Path path = new Path();
    private final List<Gradient.Stop> stops;
    private final int angle;
    private final float radius;

    private Shader shader;
    private Rect builtFor;
    private int builtAngle;
    private float builtRadius;

    public GradientBackdrop(List<Gradient.Stop> stops, int angle) {
        this(stops, angle, 0f);
    }

    public GradientBackdrop(List<Gradient.Stop> stops, int angle, float cornerRadius) {
        this.stops = stops;
        this.angle = angle;
        this.radius = Math.max(0f, cornerRadius);
        paint.setDither(true);
    }

    /** The same stops as a flat colour source, for text contrast decisions. */
    public int middleColor() {
        return Gradient.blend(stops);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty() || stops == null || stops.isEmpty()) {
            return;
        }
        ensureShader(bounds);
        if (radius > 0f) {
            area.set(bounds);
            clipped.set(area);
            path.reset();
            path.addRoundRect(clipped, radius, radius, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(path);
            canvas.drawRect(area, paint);
            canvas.restore();
            return;
        }
        canvas.drawRect(bounds, paint);
    }

    private void ensureShader(Rect bounds) {
        if (shader != null && builtFor != null && builtFor.equals(bounds)
                && builtAngle == angle && builtRadius == radius) {
            return;
        }
        int[] colors = new int[stops.size()];
        float[] positions = new float[stops.size()];
        for (int i = 0; i < stops.size(); i++) {
            colors[i] = stops.get(i).color;
            positions[i] = stops.get(i).position / 100f;
        }
        float width = bounds.width();
        float height = bounds.height();
        double radians = Math.toRadians(angle);
        float dx = (float) Math.cos(radians);
        float dy = (float) Math.sin(radians);
        // Cover the whole rectangle: project half its diagonal onto the gradient axis.
        float reach = Math.abs(width * dx) / 2f + Math.abs(height * dy) / 2f;
        float centerX = bounds.exactCenterX();
        float centerY = bounds.exactCenterY();
        shader = new LinearGradient(centerX - dx * reach, centerY - dy * reach,
                centerX + dx * reach, centerY + dy * reach, colors, positions, Shader.TileMode.CLAMP);
        paint.setShader(shader);
        builtFor = new Rect(bounds);
        builtAngle = angle;
        builtRadius = radius;
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        shader = null;
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
