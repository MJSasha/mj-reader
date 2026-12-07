package com.mjreader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import java.util.function.Consumer;

/** A small cover snapshot opens over the ready reader without moving its layout. */
final class BookOpening extends Drawable {
    private static final int LIFT_MS = 160;
    private static final int OPEN_MS = 380;
    private static final int MAX_SNAPSHOT_EDGE = 480;

    private final ViewGroup decor;
    private final Bitmap cover;
    private final Consumer<BookOpening> finished;
    private final RectF source;
    private final RectF rest;
    private final RectF frame = new RectF();
    private final RectF target = new RectF();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix perspective = new Matrix();
    private final Path page = new Path();
    private final float[] coverCorners;
    private final float[] foldCorners = new float[8];
    private final float density;
    private final Runnable giveWayToLoading = this::cancel;
    private ValueAnimator animator;
    private float lift;
    private float opening;
    private boolean revealing;
    private boolean active = true;
    private int paper;
    private int reverse;
    private int edge;

    static BookOpening start(ViewGroup decor, View cover, Consumer<BookOpening> finished) {
        if (!ValueAnimator.areAnimatorsEnabled() || !cover.isShown() || !decor.isLaidOut()) return null;
        Rect visible = new Rect();
        if (!cover.getLocalVisibleRect(visible) || visible.width() * 3 < cover.getWidth() * 2
                || visible.height() * 3 < cover.getHeight() * 2) return null;
        int longest = Math.max(visible.width(), visible.height());
        if (longest == 0) return null;
        float scale = Math.min(1f, MAX_SNAPSHOT_EDGE / (float) longest);
        Bitmap snapshot = Bitmap.createBitmap(Math.max(1, Math.round(visible.width() * scale)),
                Math.max(1, Math.round(visible.height() * scale)), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(snapshot);
        canvas.scale(scale, scale);
        canvas.translate(-visible.left, -visible.top);
        cover.draw(canvas);
        RectF position = inDecor(decor, cover, visible);
        BookOpening motion = new BookOpening(decor, snapshot, position, finished);
        decor.getOverlay().add(motion);
        decor.postDelayed(motion.giveWayToLoading, 700);
        motion.animate(LIFT_MS, fraction -> motion.lift = fraction, () -> {});
        return motion;
    }

    private BookOpening(ViewGroup decor, Bitmap cover, RectF source, Consumer<BookOpening> finished) {
        this.decor = decor;
        this.cover = cover;
        this.source = source;
        this.finished = finished;
        density = decor.getResources().getDisplayMetrics().density;
        float ratio = source.width() / source.height();
        float height = Math.min(Math.min(300 * density, decor.getHeight() * .53f), decor.getWidth() * .46f / ratio);
        float centerX = decor.getWidth() / 2f, centerY = decor.getHeight() / 2f, halfWidth = height * ratio / 2;
        rest = new RectF(centerX - halfWidth, centerY - height / 2, centerX + halfWidth, centerY + height / 2);
        coverCorners = new float[]{0f, 0f, cover.getWidth(), 0f, cover.getWidth(), cover.getHeight(), 0f, cover.getHeight()};
        setBounds(0, 0, decor.getWidth(), decor.getHeight());
    }

    void reveal(View viewport, ReaderOptions options) {
        if (!active || revealing) return;
        if (!ValueAnimator.areAnimatorsEnabled() || !viewport.isLaidOut()) { cancel(); return; }
        revealing = true;
        decor.removeCallbacks(giveWayToLoading);
        target.set(inDecor(decor, viewport, new Rect(0, 0, viewport.getWidth(), viewport.getHeight())));
        paper = options.background();
        reverse = options.surface();
        edge = options.accent();
        float start = lift;
        int remaining = Math.round(LIFT_MS * (1f - start));
        int duration = remaining + OPEN_MS;
        animate(duration, fraction -> {
            float elapsed = fraction * duration;
            lift = Math.min(1f, start + elapsed / LIFT_MS);
            opening = Math.max(0f, (elapsed - remaining) / OPEN_MS);
        }, this::cancel);
    }

    void cancel() {
        if (!active) return;
        active = false;
        decor.removeCallbacks(giveWayToLoading);
        stopAnimation();
        decor.getOverlay().remove(this);
        finished.accept(this);
    }

    private void animate(int duration, Consumer<Float> update, Runnable complete) {
        stopAnimation();
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(duration);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(value -> {
            update.accept(value.getAnimatedFraction());
            invalidateSelf();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { complete.run(); }
        });
        animator.start();
    }

    private void stopAnimation() {
        if (animator == null) return;
        animator.removeAllListeners();
        animator.cancel();
        animator = null;
    }

    @Override public void draw(Canvas canvas) {
        float radius = 12 * density;
        if (opening <= 0f) {
            float travel = ease(lift);
            frame.set(mix(source.left, rest.left, travel), mix(source.top, rest.top, travel),
                    mix(source.right, rest.right, travel), mix(source.bottom, rest.bottom, travel));
            paint.setColor(0xFF211D2E);
            canvas.drawRoundRect(frame, radius, radius, paint);
            page.reset();
            page.addRoundRect(frame, radius, radius, Path.Direction.CW);
            int saved = canvas.save();
            canvas.clipPath(page);
            paint.setAlpha(255);
            canvas.drawBitmap(cover, null, frame, paint);
            canvas.restoreToCount(saved);
            return;
        }

        float fold = ease(opening / .82f);
        float expand = ease(opening);
        float alpha = 1f - ease((opening - .58f) / .42f);
        float spine = mix(rest.left, target.centerX(), expand);
        float top = mix(rest.top, target.top, expand);
        float bottom = mix(rest.bottom, target.bottom, expand);
        float width = mix(rest.width(), target.width() / 2f, expand);
        float height = bottom - top;
        float bend = (float) Math.sin(Math.PI * fold);
        float outside = spine + width * (float) Math.cos(Math.PI * fold);
        float taper = height * .12f * bend;

        frame.set(spine, top, spine + width, bottom);
        drawPaper(canvas, frame, paper, radius * (1f - expand), alpha);
        setFold(spine, top, outside, top + taper, bottom - taper, bottom);
        if (fold < .5f) {
            perspective.setPolyToPoly(coverCorners, 0, foldCorners, 0, 4);
            paint.setAlpha(Math.round(alpha * 255));
            canvas.drawBitmap(cover, perspective, paint);
        } else {
            paint.setColor(fade(reverse, alpha));
            canvas.drawPath(page, paint);
        }
        paint.setColor(fade(edge, alpha * .32f * bend));
        canvas.drawRect(spine - density, top, spine + density, bottom, paint);
    }

    private void drawPaper(Canvas canvas, RectF rect, int color, float radius, float alpha) {
        paint.setColor(fade(color, alpha));
        canvas.drawRoundRect(rect, radius, radius, paint);
    }

    private void setFold(float left, float top, float outer, float outerTop, float outerBottom, float bottom) {
        foldCorners[0] = left; foldCorners[1] = top;
        foldCorners[2] = outer; foldCorners[3] = outerTop;
        foldCorners[4] = outer; foldCorners[5] = outerBottom;
        foldCorners[6] = left; foldCorners[7] = bottom;
        page.reset();
        page.moveTo(left, top);
        page.lineTo(outer, outerTop);
        page.lineTo(outer, outerBottom);
        page.lineTo(left, bottom);
        page.close();
    }

    private static RectF inDecor(ViewGroup decor, View view, Rect rect) {
        int[] origin = new int[2], position = new int[2];
        decor.getLocationOnScreen(origin);
        view.getLocationOnScreen(position);
        RectF bounds = new RectF(rect);
        bounds.offset(position[0] - origin[0], position[1] - origin[1]);
        return bounds;
    }

    private static int fade(int color, float alpha) {
        return (color & 0x00FFFFFF) | Math.round(alpha * Color.alpha(color)) << 24;
    }

    private static float mix(float from, float to, float fraction) { return from + (to - from) * fraction; }
    private static float ease(float value) {
        float t = Math.min(1f, Math.max(0f, value));
        return t * t * (3f - 2f * t);
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter filter) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
