package com.debloattv.app;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

/**
 * A horizontal row that wraps onto a second line instead of running off the screen.
 *
 * <p>{@link Ui#row} returns one of these. A TV has no horizontal scrolling in a settings page, so a
 * row of five buttons on a 960 dp wide screen used to lose its last button past the edge. Buttons and
 * chips keep their natural width and the row measures itself; nothing is scaled down and no label is
 * clipped.</p>
 */
public final class WrapRow extends LinearLayout {

    public WrapRow(Context context) {
        super(context);
        setOrientation(HORIZONTAL);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        int available = widthMode == MeasureSpec.UNSPECIFIED
                ? Integer.MAX_VALUE : widthSize - getPaddingLeft() - getPaddingRight();

        int x = 0;
        int y = 0;
        int lineHeight = 0;
        int widest = 0;

        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) {
                continue;
            }
            LinearLayout.LayoutParams params = paramsOf(child);
            child.measure(
                    MeasureSpec.makeMeasureSpec(Math.max(0, available - params.leftMargin
                            - params.rightMargin), MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int childWidth = child.getMeasuredWidth() + params.leftMargin + params.rightMargin;
            int childHeight = child.getMeasuredHeight() + params.topMargin + params.bottomMargin;
            if (x > 0 && x + childWidth > available) {
                widest = Math.max(widest, x);
                x = 0;
                y += lineHeight;
                lineHeight = 0;
            }
            x += childWidth;
            lineHeight = Math.max(lineHeight, childHeight);
        }
        widest = Math.max(widest, x);
        int totalHeight = y + lineHeight + getPaddingTop() + getPaddingBottom();
        int totalWidth = Math.min(available, widest) + getPaddingLeft() + getPaddingRight();
        setMeasuredDimension(resolveSize(totalWidth, widthMeasureSpec),
                resolveSize(totalHeight, heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int available = right - left - getPaddingLeft() - getPaddingRight();
        int x = 0;
        int y = 0;
        int lineHeight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) {
                continue;
            }
            LinearLayout.LayoutParams params = paramsOf(child);
            int childWidth = child.getMeasuredWidth() + params.leftMargin + params.rightMargin;
            int childHeight = child.getMeasuredHeight() + params.topMargin + params.bottomMargin;
            if (x > 0 && x + childWidth > available) {
                x = 0;
                y += lineHeight;
                lineHeight = 0;
            }
            int childLeft = getPaddingLeft() + x + params.leftMargin;
            int childTop = getPaddingTop() + y + params.topMargin;
            child.layout(childLeft, childTop, childLeft + child.getMeasuredWidth(),
                    childTop + child.getMeasuredHeight());
            x += childWidth;
            lineHeight = Math.max(lineHeight, childHeight);
        }
    }

    private static LinearLayout.LayoutParams paramsOf(View child) {
        ViewGroup.LayoutParams raw = child.getLayoutParams();
        if (raw instanceof LinearLayout.LayoutParams) {
            return (LinearLayout.LayoutParams) raw;
        }
        return new LinearLayout.LayoutParams(raw.width, raw.height);
    }

    /** Kept for source compatibility with code that still calls it on a row. */
    @Override
    public void setOrientation(int orientation) {
        super.setOrientation(HORIZONTAL);
    }

    @Override
    public void addView(View child, int index, ViewGroup.LayoutParams params) {
        if (params == null) {
            params = generateDefaultLayoutParams();
        }
        super.addView(child, index, params);
    }
}
