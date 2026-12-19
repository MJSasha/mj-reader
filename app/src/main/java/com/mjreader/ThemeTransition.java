package com.mjreader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PointF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** Keeps the old palette outside an expanding circle while the live view uses the new palette. */
final class ThemeTransition extends Drawable {
    private static final int PREPARE_MS = 300;
    private static final int MAX_PIXELS = 4_000_000;
    private final View host;
    private final Bitmap snapshot;
    private final PointF origin;
    private final Runnable finished;
    private final Runnable timeout = this::cancel;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Path circle = new Path();
    private ValueAnimator motion;
    private boolean active = true;
    private float radius;

    static PointF centerOnScreen(View view) {
        int[] position = new int[2];
        view.getLocationOnScreen(position);
        return new PointF(position[0] + view.getWidth() / 2f, position[1] + view.getHeight() / 2f);
    }

    static ThemeTransition capture(View host, View outgoing, PointF source, Runnable finished) {
        if (!ValueAnimator.areAnimatorsEnabled() || outgoing == null || !outgoing.isAttachedToWindow()) return null;
        int width = outgoing.getWidth(), height = outgoing.getHeight();
        if (width <= 0 || height <= 0) return null;
        double scale = Math.min(1, Math.sqrt((double) MAX_PIXELS / ((double) width * height)));
        Bitmap snapshot = Bitmap.createBitmap(Math.max(1, (int) (width * scale)),
                Math.max(1, (int) (height * scale)), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(snapshot);
        canvas.scale((float) snapshot.getWidth() / width, (float) snapshot.getHeight() / height);
        outgoing.draw(canvas);

        int[] hostPosition = new int[2], viewPosition = new int[2];
        host.getLocationOnScreen(hostPosition);
        outgoing.getLocationOnScreen(viewPosition);
        int left = viewPosition[0] - hostPosition[0], top = viewPosition[1] - hostPosition[1];
        ThemeTransition transition = new ThemeTransition(host, snapshot,
                new PointF(source.x - hostPosition[0], source.y - hostPosition[1]), finished);
        transition.setBounds(left, top, left + width, top + height);
        return transition;
    }

    private ThemeTransition(View host, Bitmap snapshot, PointF origin, Runnable finished) {
        this.host = host;
        this.snapshot = snapshot;
        this.origin = origin;
        this.finished = finished;
    }

    void attach() {
        host.getOverlay().add(this);
        host.postDelayed(timeout, PREPARE_MS);
    }

    void reveal() {
        if (!active || motion != null) return;
        if (!ValueAnimator.areAnimatorsEnabled()) { cancel(); return; }
        host.removeCallbacks(timeout);
        var bounds = getBounds();
        float dx = Math.max(Math.abs(origin.x - bounds.left), Math.abs(origin.x - bounds.right));
        float dy = Math.max(Math.abs(origin.y - bounds.top), Math.abs(origin.y - bounds.bottom));
        motion = ValueAnimator.ofFloat(0, (float) Math.hypot(dx, dy));
        motion.setDuration(300);
        motion.setInterpolator(new DecelerateInterpolator());
        motion.addUpdateListener(frame -> {
            radius = (float) frame.getAnimatedValue();
            invalidateSelf();
        });
        motion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { cancel(); }
        });
        motion.start();
    }

    void cancel() {
        if (!active) return;
        active = false;
        host.removeCallbacks(timeout);
        if (motion != null) {
            motion.removeAllListeners();
            motion.cancel();
        }
        host.getOverlay().remove(this);
        finished.run();
    }

    @Override public void draw(Canvas canvas) {
        int save = canvas.save();
        if (radius > 0) {
            circle.reset();
            circle.addCircle(origin.x, origin.y, radius, Path.Direction.CW);
            canvas.clipOutPath(circle);
        }
        canvas.drawBitmap(snapshot, null, getBounds(), paint);
        canvas.restoreToCount(save);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
