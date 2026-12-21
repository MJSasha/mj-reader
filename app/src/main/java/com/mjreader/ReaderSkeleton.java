package com.mjreader;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.widget.LinearLayout;

import androidx.core.graphics.ColorUtils;

/** Theme-aware placeholders for content and transfers whose progress isn't known yet. */
final class ReaderSkeleton extends View {
    // Match MJ Base's Compose pulse in the Views that still draw their own placeholders.
    private static final int PULSE_PERIOD_MS = 2200;
    private static final float PULSE_ALPHA = .08f;

    enum Layout { TRACK, COVER, TEXT, BOOK, FEATURED, SHELF, DOWNLOAD }
    private final Layout layout;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int base;
    private final int ink;
    private final float density;

    ReaderSkeleton(Context context, ReaderOptions theme, Layout layout) {
        super(context);
        this.layout = layout;
        density = getResources().getDisplayMetrics().density;
        base = theme.surfaceHigh();
        ink = theme.ink();
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    static ReaderSkeleton add(LinearLayout parent, ReaderOptions theme, Layout layout, int heightDp) {
        ReaderSkeleton placeholder = new ReaderSkeleton(parent.getContext(), theme, layout);
        parent.addView(placeholder, new LinearLayout.LayoutParams(-1, Math.round(heightDp * placeholder.density)));
        return placeholder;
    }

    boolean isAnimating() {
        return isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE
                && ValueAnimator.areAnimatorsEnabled();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth(), height = getHeight();
        if (width <= 0 || height <= 0) return;
        boolean animated = isAnimating();
        int color = base;
        if (animated) {
            float fraction = (getDrawingTime() % PULSE_PERIOD_MS) / (float) PULSE_PERIOD_MS;
            float intensity = (float) ((1 - Math.cos(2 * Math.PI * fraction)) / 2);
            color = ColorUtils.blendARGB(base, ink, PULSE_ALPHA * intensity);
        }
        paint.setColor(color);
        if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) {
            canvas.save();
            canvas.translate(width, 0);
            canvas.scale(-1, 1);
        }
        switch (layout) {
            case TRACK, COVER -> bar(canvas, 0, 0, width, height);
            case TEXT -> {
                bar(canvas, 0, height * .06f, width * .68f, height * .14f);
                bar(canvas, 0, height * .36f, width * .96f, height * .13f);
                bar(canvas, 0, height * .58f, width * .88f, height * .13f);
                bar(canvas, 0, height * .80f, width * .54f, height * .13f);
            }
            case BOOK, FEATURED -> {
                float cover = Math.min(height * .66f, width * .36f);
                bar(canvas, 0, 0, cover, height);
                float x = cover + 12 * density, text = width - x;
                bar(canvas, x, height * .19f, text * .86f, 12 * density);
                bar(canvas, x, height * .43f, text * .63f, 10 * density);
                if (layout == Layout.FEATURED) bar(canvas, x, height * .70f, text * .72f, 12 * density);
            }
            case SHELF -> {
                float gap = 8 * density;
                float tile = Math.min(140 * density, (width - gap * 2) / 3);
                for (int index = 0; index < 3; index++) {
                    float x = index * (tile + gap);
                    float coverHeight = Math.min(height * .82f, tile * 1.5f);
                    bar(canvas, x, 0, tile, coverHeight);
                    bar(canvas, x, coverHeight + 8 * density, tile * .82f, 10 * density);
                }
            }
            case DOWNLOAD -> {
                bar(canvas, 0, height * .04f, width * .31f, 9 * density);
                bar(canvas, 0, height * .26f, width * .76f, 14 * density);
                bar(canvas, 0, height * .56f, width * .49f, 10 * density);
                bar(canvas, 0, height * .86f, width, 4 * density);
            }
        }
        if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) canvas.restore();
        if (animated) postInvalidateOnAnimation();
    }

    private void bar(Canvas canvas, float x, float y, float width, float height) {
        float radius = Math.min(8 * density, height / 2);
        canvas.drawRoundRect(x, y, x + width, y + height, radius, radius, paint);
    }
}
