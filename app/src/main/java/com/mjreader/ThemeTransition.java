package com.mjreader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.PointF;
import android.view.View;
import android.view.ViewAnimationUtils;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/** Keep the previous root in place until the new palette can reveal over it. */
final class ThemeTransition {
    private final FrameLayout host;
    private final View outgoing;
    private final PointF origin;
    private final Runnable finished;
    private final Runnable timeout = this::cancel;
    private View incoming;
    private Animator motion;
    private boolean active = true;

    static PointF centerOnScreen(View view) {
        int[] position = new int[2];
        view.getLocationOnScreen(position);
        return new PointF(position[0] + view.getWidth() / 2f, position[1] + view.getHeight() / 2f);
    }

    static ThemeTransition start(View outgoing, PointF source, Runnable finished) {
        if (!ValueAnimator.areAnimatorsEnabled() || !outgoing.isHardwareAccelerated()
                || !outgoing.isLaidOut() || !(outgoing.getParent() instanceof FrameLayout host)) return null;
        int[] location = new int[2];
        outgoing.getLocationOnScreen(location);
        return new ThemeTransition(host, outgoing, new PointF(source.x - location[0], source.y - location[1]), finished);
    }

    private ThemeTransition(FrameLayout host, View outgoing, PointF origin, Runnable finished) {
        this.host = host;
        this.outgoing = outgoing;
        this.origin = origin;
        this.finished = finished;
    }

    boolean preparing() { return incoming == null; }

    void attach(View content) {
        incoming = content;
        outgoing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if (outgoing instanceof ViewGroup group) group.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        content.setAlpha(0f);
        // Consume taps on empty space before they reach controls in the old hierarchy.
        content.setClickable(true);
        host.addView(content, new FrameLayout.LayoutParams(-1, -1));
        host.postDelayed(timeout, 300);
    }

    void reveal() {
        if (!active || motion != null || incoming == null) return;
        if (!incoming.isLaidOut()) {
            incoming.postOnAnimation(this::reveal);
            return;
        }
        if (!ValueAnimator.areAnimatorsEnabled() || !incoming.isAttachedToWindow()) { cancel(); return; }
        host.removeCallbacks(timeout);
        int x = Math.round(origin.x), y = Math.round(origin.y);
        int dx = Math.max(Math.abs(x), Math.abs(x - incoming.getWidth()));
        int dy = Math.max(Math.abs(y), Math.abs(y - incoming.getHeight()));
        motion = ViewAnimationUtils.createCircularReveal(incoming, x, y, 0, (float) Math.hypot(dx, dy));
        motion.setDuration(250);
        motion.setInterpolator(ReaderNavigation.EASE_OUT);
        motion.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) { cancel(); }
        });
        incoming.setAlpha(1f);
        motion.start();
    }

    void cancel() {
        if (!active) return;
        active = false;
        host.removeCallbacks(timeout);
        if (motion != null && motion.isRunning()) motion.cancel();
        if (incoming != null) {
            incoming.setAlpha(1f);
            incoming.setClickable(false);
            host.removeView(outgoing);
        }
        finished.run();
    }
}
