package com.mjreader;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import dev.mjbase.foundation.MjDimensions;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Shared destination dock and tablet rail. */
final class ReaderNavigation {
    static final String TAG = "main-navigation";
    private static final int GAP = 8;
    private static final int CONTENT_INSET = 12;
    static final PathInterpolator EASE_OUT = new PathInterpolator(.23f, 1, .32f, 1);
    static final int INDICATOR_MS = 200;
    static final float SWIPE_ARRIVAL_FRACTION = .26f;
    static final int SWIPE_ARRIVAL_MS = 180;
    static final int MAX_WIDTH = 1040;

    enum Tab {
        HOME(R.string.my_library, "library"), SEARCH(R.string.find_books, "search"),
        DOWNLOADS(R.string.downloads, "download"), SETTINGS(R.string.settings, "settings");

        final int title;
        final String icon;
        Tab(int title, String icon) { this.title = title; this.icon = icon; }
    }

    record Motion(Tab from, boolean swipe, long started, float head, float tail, int duration) {
        int directionTo(Tab destination, int layoutDirection) {
            return Integer.signum(destination.ordinal() - from.ordinal())
                    * (layoutDirection == View.LAYOUT_DIRECTION_RTL ? 1 : -1);
        }

        void put(Intent intent) {
            intent.putExtra("tabMotionFrom", from.ordinal()).putExtra("tabMotionSwipe", swipe).putExtra("tabMotionStart", started)
                    .putExtra("tabHead", head).putExtra("tabTail", tail).putExtra("tabDuration", duration);
        }

        static Motion take(Intent intent) {
            int ordinal = intent.getIntExtra("tabMotionFrom", -1);
            if (ordinal < 0 || ordinal >= Tab.values().length) return null;
            Motion motion = new Motion(Tab.values()[ordinal], intent.getBooleanExtra("tabMotionSwipe", false),
                    intent.getLongExtra("tabMotionStart", 0), intent.getFloatExtra("tabHead", ordinal),
                    intent.getFloatExtra("tabTail", ordinal), intent.getIntExtra("tabDuration", SWIPE_ARRIVAL_MS));
            intent.removeExtra("tabHead");
            intent.removeExtra("tabTail");
            intent.removeExtra("tabDuration");
            intent.removeExtra("tabMotionFrom");
            intent.removeExtra("tabMotionSwipe");
            intent.removeExtra("tabMotionStart");
            if (!(motion.head >= 0 && motion.head <= Tab.values().length - 1
                    && motion.tail >= 0 && motion.tail <= Tab.values().length - 1)
                    || motion.duration < 100 || motion.duration > SWIPE_ARRIVAL_MS) return null;
            long age = SystemClock.uptimeMillis() - motion.started();
            return age >= 0 && age <= 1_000 ? motion : null;
        }

        int elapsed() {
            float scale = Build.VERSION.SDK_INT >= 33 ? ValueAnimator.getDurationScale() : 1f;
            return Math.max(0, Math.round((SystemClock.uptimeMillis() - started) / Math.max(.1f, scale)));
        }
    }

    static void add(LinearLayout parent, View body, View scrolling, ReaderOptions theme, Tab selected, BiConsumer<Tab, Motion> navigate) {
        Context context = parent.getContext();
        int railWidth = railWidth(context);
        if (railWidth > 0) {
            addRail(parent, theme, selected, tab -> navigate.accept(tab, null), railWidth);
            return;
        }
        int index = parent.indexOfChild(body);
        ViewGroup.LayoutParams bodyParams = body.getLayoutParams();
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child == body) continue;
            var params = (LinearLayout.LayoutParams) child.getLayoutParams();
            params.setMarginStart(params.getMarginStart() + dp(context, CONTENT_INSET));
            params.setMarginEnd(params.getMarginEnd() + dp(context, CONTENT_INSET));
            child.setLayoutParams(params);
        }
        parent.removeViewAt(index);
        Dock dock = new Dock(context, scrolling, theme, selected);
        Stage stage = new Stage(context, body, dock, selected, navigate);
        var contentParams = new FrameLayout.LayoutParams(-1, -1);
        int inset = dp(context, selected == Tab.SETTINGS ? 8 : CONTENT_INSET);
        contentParams.setMarginStart(inset);
        contentParams.setMarginEnd(inset);
        stage.addView(body, contentParams);
        parent.addView(stage, index, bodyParams);
        dock.setTag(TAG);
        populateDock(dock, theme, selected, stage::select);
        stage.addView(dock, new FrameLayout.LayoutParams(
                -1, dp(context, MjDimensions.BOTTOM_NAVIGATION_HEIGHT_DP), Gravity.BOTTOM));
        dock.applyInsets(parent.getRootWindowInsets());
        parent.requestApplyInsets();
    }

    static Dock catalogDock(Context context, ReaderOptions theme, Tab selected, Consumer<Tab> select) {
        Dock dock = new Dock(context, null, theme, selected);
        populateDock(dock, theme, selected, select);
        return dock;
    }

    private static void populateDock(Dock dock, ReaderOptions theme, Tab selected, Consumer<Tab> select) {
        Context context = dock.getContext();
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setPadding(dp(context, GAP / 2), 0, dp(context, GAP / 2), 0);
        dock.setBackground(panel(context, theme, 22));
        for (Tab tab : Tab.values()) {
            var params = new LinearLayout.LayoutParams(0, dp(context, MjDimensions.BOTTOM_NAVIGATION_HEIGHT_DP), 1);
            if (tab != Tab.HOME) params.setMarginStart(dp(context, GAP));
            dock.addView(destination(context, theme, tab, selected, select, false), params);
        }
    }

    static int railWidth(Context context) {
        var config = context.getResources().getConfiguration();
        return config.screenWidthDp >= 600 && config.screenHeightDp >= 320 ? 88 : 0;
    }

    static int shellGutter(Context context) {
        int width = context.getResources().getConfiguration().screenWidthDp;
        return Math.max(20, (width - MAX_WIDTH) / 2) - CONTENT_INSET;
    }

    private static void addRail(LinearLayout parent, ReaderOptions theme, Tab selected,
                                Consumer<Tab> navigate, int railWidth) {
        Context context = parent.getContext();
        LinearLayout horizontal = new LinearLayout(context);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        while (parent.getChildCount() > 0) {
            View child = parent.getChildAt(0);
            parent.removeViewAt(0);
            content.addView(child);
        }
        LinearLayout rail = new LinearLayout(context);
        rail.setTag(TAG);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setGravity(Gravity.CENTER_HORIZONTAL);
        rail.setPaddingRelative(0, dp(context, 16), dp(context, 16), 0);
        var border = new LayerDrawable(new Drawable[]{shape(context, theme.surface(), 0)});
        border.setLayerWidth(0, dp(context, 1));
        border.setLayerInsetRelative(0, 0, 0, dp(context, 8), 0);
        border.setLayerGravity(0, Gravity.END | Gravity.FILL_VERTICAL);
        rail.setBackground(border);
        boolean compact = context.getResources().getConfiguration().screenHeightDp < 480;
        for (Tab tab : Tab.values()) {
            if (tab == Tab.SETTINGS) rail.addView(new View(context), new LinearLayout.LayoutParams(1, 0, 1));
            int target = dp(context, MjDimensions.MIN_TOUCH_TARGET_DP);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(target, target);
            params.bottomMargin = dp(context, compact ? 8 : 12);
            rail.addView(destination(context, theme, tab, selected, navigate, true), params);
        }
        horizontal.addView(rail, new LinearLayout.LayoutParams(dp(context, railWidth), -1));
        var contentParams = new LinearLayout.LayoutParams(0, -1, 1);
        contentParams.setMarginStart(dp(context, CONTENT_INSET));
        contentParams.setMarginEnd(dp(context, CONTENT_INSET));
        horizontal.addView(content, contentParams);
        parent.addView(horizontal, new LinearLayout.LayoutParams(-1, 0, 1));
        updateInsets(parent, parent.getRootWindowInsets());
        parent.requestApplyInsets();
    }

    private static Button destination(Context context, ReaderOptions theme, Tab tab, Tab selected,
                                      Consumer<Tab> navigate, boolean rail) {
        Button button = toolbarItem(context, theme, context.getString(tab.title), tab.icon,
                tab == selected, () -> navigate.accept(tab));
        button.setTag(tab);
        LayerDrawable indicator = (LayerDrawable) button.getBackground();
        indicator.setLayerInset(0, 0, 0, 0, 0);
        int slotWidth = (context.getResources().getConfiguration().screenWidthDp - 16) / Tab.values().length - GAP;
        int target = MjDimensions.MIN_TOUCH_TARGET_DP;
        indicator.setLayerSize(0, dp(context, rail ? target : Math.min(60, slotWidth)),
                dp(context, rail ? target : 32));
        indicator.setLayerGravity(0, Gravity.CENTER);
        indicator.setDrawable(0, theme.tonalFeedback(shape(context,
                rail && tab == selected ? theme.selection() : Color.TRANSPARENT, rail ? 12 : 16),
                context.getResources().getDisplayMetrics().density));
        return button;
    }

    static GradientDrawable panel(Context context, ReaderOptions theme) {
        return panel(context, theme, 22);
    }

    private static GradientDrawable panel(Context context, ReaderOptions theme, int radius) {
        var shape = shape(context, theme.surface(), radius);
        shape.setStroke(dp(context, 1), theme.surfaceHigh());
        return shape;
    }

    static boolean touchMotion(View content) {
        if (!ValueAnimator.areAnimatorsEnabled()) return false;
        // Dialog panels and Compose-hosted pages can still be waiting for attachment.
        if (!content.isAttachedToWindow() && content.getContext() instanceof android.app.Activity activity)
            return activity.getWindow().getDecorView().isInTouchMode();
        return content.isInTouchMode();
    }
    /** Move only the incoming content. The heading, dock and window stay in place. */
    static void enter(View content) {
        if (content == null || !touchMotion(content)) return;
        content.animate().cancel();
        content.setTranslationY(dp(content.getContext(), 8));
        content.setAlpha(.82f);
        content.animate().translationY(0).alpha(1).setDuration(220).setInterpolator(EASE_OUT).start();
    }

    static void arrive(View root, View content, Motion motion) {
        if (root == null || !ValueAnimator.areAnimatorsEnabled()) return;
        View navigation = root.findViewWithTag(TAG);
        if (motion != null && navigation instanceof Dock dock && dock.getParent() instanceof Stage stage) {
            stage.arrive(motion, content);
        } else enter(content);
    }

    static int imeBottom(WindowInsets insets) {
        // Android 15+ enforces edge-to-edge. adjustResize dispatches the IME inset
        // there, but leaves it to us to keep the scrolling viewport above it.
        return Build.VERSION.SDK_INT >= 35 ? insets.getInsets(WindowInsets.Type.ime()).bottom : 0;
    }

    static Button readingItem(Context context, ReaderOptions theme, String title, String icon, Runnable click) {
        return toolbarItem(context, theme, title, icon, false, click);
    }
    static Button toolbarItem(Context context, ReaderOptions theme, String title, String icon, boolean selected, Runnable click) {
        return item(context, theme, title, icon, selected, true, click);
    }

    private static Button item(Context context, ReaderOptions theme, String title, String icon, boolean selected, boolean reading, Runnable click) {
        Button button = new Button(context);
        button.setContentDescription(title);
        button.setTooltipText(title);
        int target = dp(context, MjDimensions.MIN_TOUCH_TARGET_DP);
        button.setMinWidth(target); button.setMinimumWidth(target);
        button.setMinHeight(target); button.setMinimumHeight(target);
        button.setStateListAnimator(null);
        boolean localFeedback = reading || theme.light();
        if (localFeedback) button.setDefaultFocusHighlightEnabled(false);
        button.setSelected(selected);
        float density = context.getResources().getDisplayMetrics().density;
        var fill = shape(context, selected ? theme.selection() : Color.TRANSPARENT, 16);
        var indicator = new LayerDrawable(new Drawable[]{
                localFeedback ? theme.tonalFeedback(fill, density) : theme.feedback(fill, density),
                new ReaderIcon(context, icon, selected ? theme.onSelection() : theme.muted())});
        indicator.setLayerInset(0, dp(context, 2), dp(context, 3), dp(context, 2), dp(context, 3));
        indicator.setLayerSize(1, dp(context, 24), dp(context, 24));
        indicator.setLayerGravity(1, Gravity.CENTER);
        button.setBackground(indicator);
        button.setPadding(0, 0, 0, 0);
        button.setOnClickListener(v -> click.run());
        return button;
    }

    static void updateInsets(View root, WindowInsets insets) {
        View navigation = root.findViewWithTag(TAG);
        if (navigation instanceof Dock dock) dock.applyInsets(insets);
        else if (navigation != null) {
            navigation.setVisibility(keyboardVisible(insets) ? View.GONE : View.VISIBLE);
            View content = ((ViewGroup) navigation.getParent()).getChildAt(1);
            int bottom = insets == null || keyboardVisible(insets) ? 0 : insets.getSystemWindowInsetBottom();
            if (content.getPaddingBottom() != bottom) content.setPadding(0, 0, 0, bottom);
            navigation.setPaddingRelative(0, dp(navigation.getContext(), 16), dp(navigation.getContext(), 16), bottom);
        }
    }

    private static boolean keyboardVisible(WindowInsets insets) {
        return insets != null && (Build.VERSION.SDK_INT >= 30 ? insets.isVisible(WindowInsets.Type.ime())
                : insets.getSystemWindowInsetBottom() > insets.getStableInsetBottom());
    }

    static boolean hitsHorizontalControl(View view, float x, float y, Rect bounds) {
        if (!view.isShown()) return false;
        if (view instanceof EditText || view instanceof HorizontalScrollView) {
            if (!view.getLocalVisibleRect(bounds)) return false;
            int[] location = new int[2]; view.getLocationOnScreen(location);
            bounds.offset(location[0], location[1]);
            return x >= bounds.left && x < bounds.right && y >= bounds.top && y < bounds.bottom;
        }
        if (view instanceof ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++)
                if (hitsHorizontalControl(group.getChildAt(i), x, y, bounds)) return true;
        return false;
    }

    private static final class Stage extends FrameLayout {
        private final View body;
        private final Dock dock;
        private final Tab selected;
        private final BiConsumer<Tab, Motion> navigate;
        private final int slop;
        private float downX, downY;
        private boolean tracking;
        private Tab target;
        private VelocityTracker velocity;
        private ValueAnimator horizontal;
        private float startOffset;
        private int arrivalDuration = SWIPE_ARRIVAL_MS;
        private boolean departing, pendingArrival;

        Stage(Context context, View body, Dock dock, Tab selected, BiConsumer<Tab, Motion> navigate) {
            super(context);
            this.body = body;
            this.dock = dock;
            this.selected = selected;
            this.navigate = navigate;
            slop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        void select(Tab destination) {
            depart(destination, false, SWIPE_ARRIVAL_MS);
        }

        private void depart(Tab destination, boolean swipe, int duration) {
            Motion motion = dock.begin(selected, destination, swipe, duration);
            departing = motion != null;
            navigate.accept(destination, motion);
        }

        void arrive(Motion motion, View content) {
            departing = false;
            dock.travel(motion, selected);
            if (!motion.swipe() || motion.from() == selected) { enter(content); return; }
            float offset = -motion.directionTo(selected, getLayoutDirection()) * swipeWidth() * SWIPE_ARRIVAL_FRACTION;
            translateContent(offset);
            arrivalDuration = motion.duration();
            pendingArrival = true;
            if (hasWindowFocus()) settleArrival();
        }

        // A drag owns only X. Cancelling View.animate() here would also freeze the
        // entrance's opacity and vertical offset on a partially visible settings page.
        private void settleArrival() {
            pendingArrival = false;
            if (horizontal != null) horizontal.cancel();
            if (!ValueAnimator.areAnimatorsEnabled() || body.getTranslationX() == 0) {
                translateContent(0);
                return;
            }
            horizontal = ValueAnimator.ofFloat(body.getTranslationX(), 0);
            horizontal.setDuration(arrivalDuration);
            horizontal.setInterpolator(EASE_OUT);
            horizontal.addUpdateListener(frame -> translateContent((float) frame.getAnimatedValue()));
            horizontal.start();
        }

        private int swipeWidth() {
            if (getParent() instanceof View shell && shell.getWidth() > 0) return shell.getWidth();
            return dp(getContext(), getResources().getConfiguration().screenWidthDp);
        }

        private void forContent(Consumer<View> action) {
            action.accept(body);
            if (getParent() instanceof ViewGroup shell) {
                for (int i = 0; i < shell.getChildCount(); i++) {
                    View child = shell.getChildAt(i);
                    if (child != this) action.accept(child);
                }
            }
        }

        @Override protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
            if (child != body || dock.getVisibility() != VISIBLE || dock.getBottom() <= 0)
                return super.drawChild(canvas, child, drawingTime);
            int saved = canvas.save();
            // Content can move behind the dock, but never reappear below it in the system gesture area.
            canvas.clipRect(0, 0, getWidth(), dock.getBottom());
            boolean drawn = super.drawChild(canvas, child, drawingTime);
            canvas.restoreToCount(saved);
            return drawn;
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                downX = event.getX(); downY = event.getY(); target = null;
                if (velocity == null) velocity = VelocityTracker.obtain();
                else velocity.clear();
                velocity.addMovement(event);
                tracking = getResources().getConfiguration().screenWidthDp < 600
                        && dock.getVisibility() == VISIBLE && event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)
                        && outsideBackGestureInsets(event)
                        && !hitsHorizontalControl(body, event.getRawX(), event.getRawY(), new Rect());
            } else if (tracking && event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                float dx = event.getX() - downX, dy = event.getY() - downY;
                if (Math.max(Math.abs(dx), Math.abs(dy)) > slop) {
                    if (Math.abs(dx) > 1.3f * Math.abs(dy)) {
                        int forward = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 1 : -1;
                        int index = selected.ordinal() + (dx * forward > 0 ? 1 : -1);
                        if (index >= 0 && index < Tab.values().length) target = Tab.values()[index];
                    }
                    tracking = target != null;
                    if (tracking) {
                        velocity.addMovement(event);
                        if (horizontal != null) horizontal.cancel();
                        startOffset = body.getTranslationX();
                    }
                    return tracking;
                }
            } else if (event.getActionMasked() != MotionEvent.ACTION_MOVE) tracking = false;
            return false;
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> { return tracking; }
                case MotionEvent.ACTION_MOVE -> {
                    // With no child touch target, Android sends moves directly to this view.
                    if (target == null && tracking) onInterceptTouchEvent(event);
                    else if (target != null) velocity.addMovement(event);
                    if (target != null && ValueAnimator.areAnimatorsEnabled()) {
                        int sign = swipeDirection();
                        float distance = Math.max(0, (event.getX() - downX) * sign);
                        float limit = swipeWidth() * SWIPE_ARRIVAL_FRACTION;
                        float drag = limit * distance / (limit + distance);
                        translateContent(startOffset + (sign * limit - startOffset) * (drag / limit));
                    }
                }
                case MotionEvent.ACTION_UP -> {
                    int direction = target == null ? 0 : swipeDirection();
                    float distance = direction * (event.getX() - downX);
                    velocity.addMovement(event);
                    velocity.computeCurrentVelocity(1000);
                    float speed = direction * velocity.getXVelocity();
                    // Same projected travel as MJ Base's compact catalog swipe.
                    if (tracking && distance >= slop && distance + speed * .12f >= dp(getContext(), 56)
                            && hasWindowFocus() && dock.getVisibility() == VISIBLE) {
                        int duration = Math.round(1000 * swipeWidth() * SWIPE_ARRIVAL_FRACTION / Math.max(1, speed));
                        depart(target, true, Math.max(100, Math.min(SWIPE_ARRIVAL_MS, duration)));
                    } else cancelSwipe();
                    tracking = false; target = null;
                }
                case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancelSwipe();
            }
            return true;
        }

        private boolean outsideBackGestureInsets(MotionEvent event) {
            WindowInsets insets = getRootWindowInsets();
            int left = dp(getContext(), 16), right = left;
            if (Build.VERSION.SDK_INT >= 29 && insets != null) {
                var system = insets.getSystemGestureInsets();
                left = Math.max(left, system.left); right = Math.max(right, system.right);
            }
            return event.getX() >= left && event.getX() < getWidth() - right;
        }

        private int swipeDirection() {
            return Integer.signum(target.ordinal() - selected.ordinal())
                    * (getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 1 : -1);
        }

        private void translateContent(float offset) {
            forContent(view -> view.setTranslationX(offset));
        }

        private void cancelSwipe() {
            if (target != null) {
                arrivalDuration = SWIPE_ARRIVAL_MS;
                settleArrival();
            }
            tracking = false;
            target = null;
        }

        @Override public void onWindowFocusChanged(boolean focused) {
            super.onWindowFocusChanged(focused);
            if (focused && pendingArrival) settleArrival();
            else if (!focused && departing) {
                departing = false;
                translateContent(0);
                dock.travel(null, selected);
            }
        }

        @Override protected void onDetachedFromWindow() {
            if (horizontal != null) horizontal.cancel();
            if (velocity != null) {
                velocity.recycle();
                velocity = null;
            }
            forContent(view -> view.animate().cancel());
            super.onDetachedFromWindow();
        }
    }

    static final class Dock extends LinearLayout {
        private final View scrolling;
        private final int initialPadding;
        private final Paint indicator = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path silhouette = new Path();
        private final RectF arc = new RectF();
        private float leading, trailing;
        private Tab destination;
        private final ReaderOptions theme;
        private ValueAnimator travel;

        Dock(Context context, View scrolling, ReaderOptions theme, Tab selected) {
            super(context);
            this.scrolling = scrolling;
            this.theme = theme;
            destination = selected;
            leading = trailing = selected.ordinal();
            indicator.setColor(theme.selection());
            initialPadding = scrolling == null ? 0 : scrolling.getPaddingBottom();
            if (scrolling instanceof ViewGroup group) group.setClipToPadding(false);
        }

        Motion begin(Tab from, Tab target, boolean swipe, int duration) {
            if (from == target || (!swipe && !isInTouchMode()) || !ValueAnimator.areAnimatorsEnabled()) return null;
            Motion motion = new Motion(from, swipe, SystemClock.uptimeMillis(), leading, trailing, duration);
            travel(motion, target);
            return motion;
        }

        void show(Tab selected, Tab preview) {
            for (int i = 0; i < getChildCount(); i++) {
                View item = getChildAt(i);
                Tab tab = (Tab) item.getTag();
                if (item.isSelected() == (tab == selected)) continue;
                item.setSelected(tab == selected);
                ((LayerDrawable) item.getBackground()).setDrawable(1, new ReaderIcon(getContext(), tab.icon,
                        tab == selected ? theme.onSelection() : theme.muted()));
            }
            Tab target = preview == null ? selected : preview;
            if (destination != target) {
                Motion motion = begin(destination, target, false, SWIPE_ARRIVAL_MS);
                if (motion == null) travel(null, target);
            }
        }

        void travel(Motion motion, Tab target) {
            if (travel != null) travel.cancel();
            destination = target;
            int elapsed = motion == null ? INDICATOR_MS : motion.elapsed();
            if (elapsed >= INDICATOR_MS || !ValueAnimator.areAnimatorsEnabled()) {
                leading = trailing = target.ordinal();
                invalidate();
                return;
            }
            travel = ValueAnimator.ofFloat(elapsed, INDICATOR_MS);
            travel.setInterpolator(new LinearInterpolator());
            travel.setDuration(INDICATOR_MS - elapsed);
            travel.addUpdateListener(frame -> {
                float time = (float) frame.getAnimatedValue();
                leading = motion.head + (target.ordinal() - motion.head) * ease(time / 160f);
                trailing = motion.tail + (target.ordinal() - motion.tail) * ease(time / INDICATOR_MS);
                invalidate();
            });
            travel.start();
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            View from = getChildAt(0), to = getChildAt(getChildCount() - 1);
            float start = (from.getLeft() + from.getRight()) / 2f;
            float step = ((to.getLeft() + to.getRight()) / 2f - start) / (getChildCount() - 1);
            float head = start + step * leading;
            float tail = start + step * trailing;
            float center = (head + tail) / 2f;
            float half = Math.min(dp(getContext(), 60), from.getWidth()) / 2f;
            float radius = dp(getContext(), 16), y = getHeight() / 2f;
            float limit = Math.min(dp(getContext(), 36), half * 1.2f);
            float stretch = Math.min(limit, Math.abs(head - tail));
            if (stretch < .5f) {
                canvas.drawRoundRect(center - half, y - radius, center + half, y + radius, radius, radius, indicator);
            } else {
                float thin = radius * (1 - .36f * stretch / limit);
                float waist = radius * (1 - .58f * stretch / limit);
                float back = -half - stretch / 2 + thin;
                float front = half + stretch / 2 - radius;
                float middle = back + (front - back) * .45f;
                silhouette.reset();
                arc.set(back - thin, -thin, back + thin, thin);
                silhouette.arcTo(arc, 90, 180, true);
                silhouette.cubicTo(middle, -thin, middle, -waist, front, -radius);
                arc.set(front - radius, -radius, front + radius, radius);
                silhouette.arcTo(arc, -90, 180, false);
                silhouette.cubicTo(middle, radius, middle, waist, back, thin);
                silhouette.close();
                int saved = canvas.save();
                canvas.translate(center, y);
                if (head < tail) canvas.scale(-1, 1);
                canvas.drawPath(silhouette, indicator);
                canvas.restoreToCount(saved);
            }
            super.dispatchDraw(canvas);
        }

        private static float ease(float fraction) {
            return EASE_OUT.getInterpolation(Math.max(0, Math.min(1, fraction)));
        }

        @Override protected void onDetachedFromWindow() {
            if (travel != null) travel.cancel();
            leading = trailing = destination.ordinal();
            super.onDetachedFromWindow();
        }

        void applyInsets(WindowInsets insets) {
            boolean keyboard = keyboardVisible(insets);
            int bottom = bottomPadding(getContext(), insets == null ? 0 : insets.getSystemWindowInsetBottom());
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) getLayoutParams();
            if (params.bottomMargin != bottom) {
                params.bottomMargin = bottom;
                setLayoutParams(params);
            }
            setVisibility(keyboard ? GONE : VISIBLE);
            int reserve = keyboard ? 0 : bottom + dp(getContext(), MjDimensions.BOTTOM_NAVIGATION_HEIGHT_DP + GAP);
            if (scrolling.getPaddingBottom() != initialPadding + reserve)
                scrolling.setPadding(scrolling.getPaddingLeft(), scrolling.getPaddingTop(), scrolling.getPaddingRight(), initialPadding + reserve);
        }
    }

    static int bottomPadding(Context context, int systemInset) {
        return Math.max(dp(context, GAP), systemInset);
    }

    private static GradientDrawable shape(Context context, int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radius));
        return shape;
    }

    private static int dp(Context context, int size) {
        return Math.round(size * context.getResources().getDisplayMetrics().density);
    }
}
