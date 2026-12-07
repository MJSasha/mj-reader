package com.mjreader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.RectEvaluator;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import java.util.function.Consumer;

/** Reveals the finished reader from the tapped cover while keeping the library on screen. */
final class BookOpening {
    private static final int PREPARE_MS = 300;
    private static final int DURATION_MS = 300;
    private static final int COVER_FADE_MS = 180;
    private static final int MAX_COVER_EDGE = 384;
    private static final PathInterpolator MOTION = new PathInterpolator(.25f, .1f, .25f, 1f);

    private final FrameLayout host;
    private final View library, blocker;
    private final ImageView artwork;
    private final Rect source;
    private final Consumer<BookOpening> finished;
    private final Runnable loadingTimeout = this::cancel;
    private View reader;
    private boolean active = true;
    private ObjectAnimator clipAnimation;

    static BookOpening start(View library, View cover, Consumer<BookOpening> finished) {
        if (!ValueAnimator.areAnimatorsEnabled() || !cover.isShown() || !library.isLaidOut()
                || !(library.getParent() instanceof FrameLayout host)) return null;
        Rect visible = new Rect();
        if (!cover.getLocalVisibleRect(visible) || visible.width() * 3 < cover.getWidth() * 2
                || visible.height() * 3 < cover.getHeight() * 2 || visible.isEmpty()) return null;
        float scale = Math.min(1f, MAX_COVER_EDGE / (float) Math.max(visible.width(), visible.height()));
        Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(visible.width() * scale)),
                Math.max(1, Math.round(visible.height() * scale)), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.scale(bitmap.getWidth() / (float) visible.width(), bitmap.getHeight() / (float) visible.height());
        canvas.translate(-visible.left, -visible.top);
        for (View view = cover; view != library && view != null;
             view = view.getParent() instanceof View parent ? parent : null) {
            if (view.isPressed()) view.setPressed(false);
        }
        cover.draw(canvas);
        int[] hostPosition = new int[2], coverPosition = new int[2];
        host.getLocationOnScreen(hostPosition);
        cover.getLocationOnScreen(coverPosition);
        visible.offset(coverPosition[0] - hostPosition[0], coverPosition[1] - hostPosition[1]);
        return new BookOpening(host, library, bitmap, visible, finished);
    }

    private BookOpening(FrameLayout host, View library, Bitmap bitmap, Rect source, Consumer<BookOpening> finished) {
        this.host = host;
        this.library = library;
        this.source = source;
        this.finished = finished;
        library.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        artwork = new ImageView(host.getContext());
        artwork.setImageBitmap(bitmap);
        artwork.setScaleType(ImageView.ScaleType.FIT_XY);
        artwork.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        artwork.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(source.width(), source.height(),
                Gravity.TOP | Gravity.LEFT);
        position.leftMargin = source.left;
        position.topMargin = source.top;
        host.addView(artwork, position);
        blocker = new View(host.getContext());
        blocker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        blocker.setClickable(true);
        host.addView(blocker, new FrameLayout.LayoutParams(-1, -1));
        host.postDelayed(loadingTimeout, PREPARE_MS);
    }

    void attach(View content) {
        if (reader != null) host.removeView(reader);
        reader = content;
        reader.setAlpha(0f);
        reader.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        host.addView(reader, host.indexOfChild(artwork), new FrameLayout.LayoutParams(-1, -1));
    }

    void reveal() {
        if (!active || clipAnimation != null) return;
        if (!ValueAnimator.areAnimatorsEnabled() || reader == null || !reader.isLaidOut()) { cancel(); return; }
        host.removeCallbacks(loadingTimeout);
        // The clip exposes the laid-out text without scaling it or redrawing the library.
        reader.setClipBounds(source);
        reader.setAlpha(1f);
        Rect destination = new Rect(0, 0, reader.getWidth(), reader.getHeight());
        clipAnimation = ObjectAnimator.ofObject(reader, "clipBounds", new RectEvaluator(new Rect()),
                source, destination);
        clipAnimation.setDuration(DURATION_MS);
        clipAnimation.setInterpolator(MOTION);
        clipAnimation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { cancel(); }
        });
        clipAnimation.start();
        artwork.setVisibility(View.VISIBLE);
        float centerX = host.getWidth() / 2f, centerY = host.getHeight() / 2f;
        artwork.animate().translationX((centerX - source.exactCenterX()) * .35f)
                .translationY((centerY - source.exactCenterY()) * .35f).scaleX(1.2f).scaleY(1.2f).alpha(0f)
                .setDuration(COVER_FADE_MS).setInterpolator(MOTION);
    }

    void cancel() {
        if (!active) return;
        active = false;
        host.removeCallbacks(loadingTimeout);
        artwork.animate().cancel();
        if (clipAnimation != null) {
            clipAnimation.removeAllListeners();
            clipAnimation.cancel();
        }
        host.removeView(blocker);
        host.removeView(artwork);
        if (reader != null) {
            reader.setAlpha(1f);
            reader.setClipBounds(null);
            reader.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            host.removeView(library);
        } else {
            library.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        }
        finished.accept(this);
    }
}
