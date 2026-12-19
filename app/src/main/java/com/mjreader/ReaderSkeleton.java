package com.mjreader;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;
import android.widget.LinearLayout;

/** Theme-aware placeholders for content and transfers whose progress isn't known yet. */
final class ReaderSkeleton extends View {
    enum Layout { TRACK, COVER, TEXT, BOOK, FEATURED, SHELF, DOWNLOAD }
    private static final long PERIOD_MS = 1500;
    private final Layout layout;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix sweep = new Matrix();
    private final LinearGradient highlight;
    private final int base;
    private final float density;

    ReaderSkeleton(Context context, ReaderOptions theme, Layout layout) {
        super(context);
        this.layout = layout;
        density = getResources().getDisplayMetrics().density;
        base = blend(theme.surfaceHigh(), theme.muted(), .16f);
        int peak = blend(base, theme.accent(), .36f);
        highlight = new LinearGradient(0, 0, 1, 0, new int[]{base, peak, base}, null, Shader.TileMode.CLAMP);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    static ReaderSkeleton add(LinearLayout parent, ReaderOptions theme, Layout layout, int heightDp) {
        ReaderSkeleton placeholder = new ReaderSkeleton(parent.getContext(), theme, layout);
        parent.addView(placeholder, new LinearLayout.LayoutParams(-1, Math.round(heightDp * placeholder.density)));
        return placeholder;
    }

    private static int blend(int from, int to, float fraction) {
        return Color.rgb(Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * fraction),
                Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * fraction),
                Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * fraction));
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
        paint.setColor(base);
        if (animated) {
            float band = Math.min(200 * density, width * .7f);
            float phase = (SystemClock.uptimeMillis() % PERIOD_MS) / (float) PERIOD_MS;
            sweep.setScale(band, 1);
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            sweep.postTranslate((rtl ? 1 - phase : phase) * (width + band) - band, 0);
            highlight.setLocalMatrix(sweep);
        }
        paint.setShader(animated ? highlight : null);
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
