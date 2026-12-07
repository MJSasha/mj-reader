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
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import java.util.function.Consumer;

/** Expands the selected cover into a mask over the already laid-out reader. */
final class BookOpening extends Drawable {
    private static final int DURATION_MS = 340;
    private static final int LOADING_WAIT_MS = 240;
    private static final int MAX_SNAPSHOT_EDGE = 960;

    private final ViewGroup decor;
    private final Bitmap library;
    private final RectF libraryBounds;
    private final RectF source;
    private final Rect sourcePixels;
    private final Consumer<BookOpening> finished;
    private final RectF frame = new RectF();
    private final RectF artwork = new RectF();
    private final RectF destination = new RectF();
    private final Path clip = new Path();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final float cornerRadius;
    private final Runnable giveWayToLoading = this::cancel;
    private ValueAnimator animator;
    private float progress;
    private int paper;
    private boolean active = true;

    static BookOpening start(ViewGroup decor, View library, View cover, Consumer<BookOpening> finished) {
        if (!ValueAnimator.areAnimatorsEnabled() || !cover.isShown() || !library.isLaidOut()) return null;
        Rect visible = new Rect();
        if (!cover.getLocalVisibleRect(visible) || visible.width() * 3 < cover.getWidth() * 2
                || visible.height() * 3 < cover.getHeight() * 2) return null;
        RectF libraryBounds = inDecor(decor, library, new Rect(0, 0, library.getWidth(), library.getHeight()));
        RectF source = inDecor(decor, cover, visible);
        if (!source.intersect(libraryBounds)) return null;
        float scale = Math.min(1f, MAX_SNAPSHOT_EDGE / Math.max(libraryBounds.width(), libraryBounds.height()));
        Bitmap snapshot = Bitmap.createBitmap(Math.max(1, Math.round(libraryBounds.width() * scale)),
                Math.max(1, Math.round(libraryBounds.height() * scale)), Bitmap.Config.ARGB_8888);
        Canvas capture = new Canvas(snapshot);
        capture.scale(snapshot.getWidth() / libraryBounds.width(), snapshot.getHeight() / libraryBounds.height());
        // A tap can still be in its pressed state when Android dispatches performClick.
        for (View view = cover; view != library && view != null;
             view = view.getParent() instanceof View parent ? parent : null) {
            if (view.isPressed()) view.setPressed(false);
        }
        library.draw(capture);
        BookOpening motion = new BookOpening(decor, snapshot, libraryBounds, source, finished);
        decor.getOverlay().add(motion);
        decor.postDelayed(motion.giveWayToLoading, LOADING_WAIT_MS);
        return motion;
    }

    private BookOpening(ViewGroup decor, Bitmap library, RectF libraryBounds, RectF source,
                        Consumer<BookOpening> finished) {
        this.decor = decor;
        this.library = library;
        this.libraryBounds = libraryBounds;
        this.source = source;
        this.finished = finished;
        cornerRadius = 16 * decor.getResources().getDisplayMetrics().density;
        float scaleX = library.getWidth() / libraryBounds.width();
        float scaleY = library.getHeight() / libraryBounds.height();
        sourcePixels = new Rect((int) ((source.left - libraryBounds.left) * scaleX),
                (int) ((source.top - libraryBounds.top) * scaleY),
                (int) Math.ceil((source.right - libraryBounds.left) * scaleX),
                (int) Math.ceil((source.bottom - libraryBounds.top) * scaleY));
        sourcePixels.intersect(0, 0, library.getWidth(), library.getHeight());
        setBounds(0, 0, decor.getWidth(), decor.getHeight());
    }

    void reveal(View reader, ReaderOptions options) {
        if (!active || animator != null) return;
        if (!ValueAnimator.areAnimatorsEnabled() || !reader.isLaidOut()) { cancel(); return; }
        decor.removeCallbacks(giveWayToLoading);
        destination.set(inDecor(decor, reader, new Rect(0, 0, reader.getWidth(), reader.getHeight())));
        paper = options.background();
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(DURATION_MS);
        animator.setInterpolator(new PathInterpolator(.25f, 0f, .22f, 1f));
        animator.addUpdateListener(value -> {
            progress = (float) value.getAnimatedValue();
            invalidateSelf();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { cancel(); }
        });
        animator.start();
    }

    void cancel() {
        if (!active) return;
        active = false;
        decor.removeCallbacks(giveWayToLoading);
        if (animator != null) {
            animator.removeAllListeners();
            animator.cancel();
        }
        decor.getOverlay().remove(this);
        finished.accept(this);
    }

    @Override public void draw(Canvas canvas) {
        paint.setAlpha(255);
        if (progress <= 0) {
            canvas.drawBitmap(library, null, libraryBounds, paint);
            return;
        }
        frame.set(mix(source.left, destination.left), mix(source.top, destination.top),
                mix(source.right, destination.right), mix(source.bottom, destination.bottom));
        float radius = cornerRadius * (1f - progress);
        clip.reset();
        clip.addRoundRect(frame, radius, radius, Path.Direction.CW);
        int saved = canvas.save();
        canvas.clipOutPath(clip);
        float libraryAlpha = 1f - phase(.42f, .94f);
        if (libraryAlpha < 1f) {
            paint.setColor(paper);
            canvas.drawRect(libraryBounds, paint);
            paint.setAlpha(Math.round(255 * libraryAlpha));
        }
        canvas.drawBitmap(library, null, libraryBounds, paint);
        canvas.restoreToCount(saved);

        // Let the cover clear to paper before beginning to reveal the reader text.
        float paperAlpha = 1f - phase(.7f, .98f);
        if (paperAlpha == 0f) return;
        saved = canvas.save();
        canvas.clipPath(clip);
        paint.setColor(paper);
        paint.setAlpha(Math.round(255 * paperAlpha));
        canvas.drawRect(frame, paint);
        float coverAlpha = 1f - phase(0f, .48f);
        if (coverAlpha > 0f) {
            paint.setAlpha(Math.round(255 * coverAlpha));
            float scale = Math.max(frame.width() / sourcePixels.width(), frame.height() / sourcePixels.height());
            float halfWidth = sourcePixels.width() * scale / 2f, halfHeight = sourcePixels.height() * scale / 2f;
            artwork.set(frame.centerX() - halfWidth, frame.centerY() - halfHeight,
                    frame.centerX() + halfWidth, frame.centerY() + halfHeight);
            canvas.drawBitmap(library, sourcePixels, artwork, paint);
        }
        canvas.restoreToCount(saved);
    }

    private static RectF inDecor(ViewGroup decor, View view, Rect rect) {
        int[] origin = new int[2], position = new int[2];
        decor.getLocationOnScreen(origin);
        view.getLocationOnScreen(position);
        RectF bounds = new RectF(rect);
        bounds.offset(position[0] - origin[0], position[1] - origin[1]);
        return bounds;
    }

    private float mix(float from, float to) { return from + (to - from) * progress; }
    private float phase(float start, float end) { return Math.max(0f, Math.min(1f, (progress - start) / (end - start))); }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter filter) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
