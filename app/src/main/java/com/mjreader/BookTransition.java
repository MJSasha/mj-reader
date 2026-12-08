package com.mjreader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

/** Moves the reader as a single sheet over a stationary library. */
final class BookTransition {
    private static final int PREPARE_MS = 300;
    private static final PathInterpolator OPEN = new PathInterpolator(.2f, .8f, .25f, 1f);
    private static final PathInterpolator CLOSE = new PathInterpolator(.4f, 0f, .8f, .35f);

    private final FrameLayout host;
    private final View outgoing, blocker;
    private final boolean opening;
    private final Runnable finished;
    private final Runnable loadingTimeout = this::cancel;
    private View incoming;
    private ValueAnimator motion;
    private boolean active = true;

    static BookTransition start(View outgoing, boolean opening, Runnable finished) {
        if (!ValueAnimator.areAnimatorsEnabled() || outgoing == null || !outgoing.isLaidOut()
                || !(outgoing.getParent() instanceof FrameLayout host)) return null;
        return new BookTransition(host, outgoing, opening, finished);
    }

    private BookTransition(FrameLayout host, View outgoing, boolean opening, Runnable finished) {
        this.host = host;
        this.outgoing = outgoing;
        this.opening = opening;
        this.finished = finished;
        outgoing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        blocker = new View(host.getContext());
        blocker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        blocker.setClickable(true);
        host.addView(blocker, new FrameLayout.LayoutParams(-1, -1));
        host.postDelayed(loadingTimeout, PREPARE_MS);
    }

    void attach(View content) {
        if (incoming != null) host.removeView(incoming);
        incoming = content;
        content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if (opening) content.setAlpha(0f);
        host.addView(content, opening ? host.indexOfChild(blocker) : host.indexOfChild(outgoing),
                new FrameLayout.LayoutParams(-1, -1));
        if (!opening) {
            host.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    host.getViewTreeObserver().removeOnPreDrawListener(this);
                    reveal();
                    return true;
                }
            });
        }
    }

    void reveal() {
        if (!active || motion != null) return;
        if (!ValueAnimator.areAnimatorsEnabled() || incoming == null || !incoming.isLaidOut()) { cancel(); return; }
        host.removeCallbacks(loadingTimeout);
        View sheet = opening ? incoming : outgoing;
        float edge = host.getWidth() * (sheet.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -1f : 1f);
        motion = ValueAnimator.ofFloat(opening ? edge : 0f, opening ? 0f : edge);
        sheet.setTranslationX(opening ? edge : 0f);
        sheet.setAlpha(1f);
        motion.setDuration(opening ? 220 : 180);
        motion.setInterpolator(opening ? OPEN : CLOSE);
        motion.addUpdateListener(frame -> sheet.setTranslationX((float) frame.getAnimatedValue()));
        motion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { cancel(); }
        });
        motion.start();
    }

    void cancel() {
        if (!active) return;
        active = false;
        host.removeCallbacks(loadingTimeout);
        if (motion != null) {
            motion.removeAllListeners();
            motion.cancel();
        }
        host.removeView(blocker);
        if (incoming != null) {
            host.removeView(outgoing);
            incoming.setAlpha(1f);
            incoming.setTranslationX(0f);
            incoming.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        } else {
            outgoing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        }
        finished.run();
    }
}
