package com.mjreader;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.Typeface;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.Consumer;

/** Shared destination dock and tablet rail. */
final class ReaderNavigation {
    static final String TAG = "main-navigation";
    private static final int ITEM_HEIGHT = 48;
    private static final int DOCK_HEIGHT = 52;
    private static final int GAP = 8;
    private static final int CONTENT_INSET = 12;
    static final int MAX_WIDTH = 1040;

    enum Tab {
        LIBRARY(R.string.library, "home-filled"), SEARCH(R.string.search, "search"),
        DOWNLOADS(R.string.downloads, "download-filled"), SETTINGS(R.string.settings, "settings-filled");

        final int title;
        final String icon;
        Tab(int title, String icon) { this.title = title; this.icon = icon; }
    }

    static void add(LinearLayout parent, View body, View scrolling, ReaderOptions theme, Tab selected, Consumer<Tab> navigate) {
        Context context = parent.getContext();
        int railWidth = railWidth(context);
        if (railWidth > 0) {
            addRail(parent, theme, selected, navigate, railWidth);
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
        FrameLayout stage = new FrameLayout(context);
        var contentParams = new FrameLayout.LayoutParams(-1, -1);
        contentParams.setMarginStart(dp(context, CONTENT_INSET));
        contentParams.setMarginEnd(dp(context, CONTENT_INSET));
        stage.addView(body, contentParams);
        parent.addView(stage, index, bodyParams);
        Dock dock = new Dock(context, scrolling);
        dock.setTag(TAG);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setPadding(dp(context, GAP / 2), 0, dp(context, GAP / 2), 0);
        dock.setBackground(panel(context, theme, 22));
        for (Tab tab : Tab.values()) {
            var params = new LinearLayout.LayoutParams(0, dp(context, DOCK_HEIGHT), 1);
            if (tab != Tab.LIBRARY) params.setMarginStart(dp(context, GAP));
            dock.addView(destination(context, theme, tab, selected, navigate, false), params);
        }
        stage.addView(dock, new FrameLayout.LayoutParams(-1, dp(context, DOCK_HEIGHT), Gravity.BOTTOM));
        dock.applyInsets(parent.getRootWindowInsets());
        parent.requestApplyInsets();
    }

    static int railWidth(Context context) {
        var config = context.getResources().getConfiguration();
        return config.screenWidthDp >= 600 && config.screenHeightDp >= 480 ? 88 : 0;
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
        TextView mark = new TextView(context);
        mark.setText("MJ");
        mark.setTextSize(26);
        mark.setTypeface(Typeface.DEFAULT_BOLD);
        mark.setTextColor(theme.brand());
        mark.setGravity(Gravity.CENTER);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var markParams = new LinearLayout.LayoutParams(-1, -2);
        markParams.bottomMargin = dp(context, 26);
        rail.addView(mark, markParams);
        for (Tab tab : Tab.values()) {
            if (tab == Tab.SETTINGS) rail.addView(new View(context), new LinearLayout.LayoutParams(1, 0, 1));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(context, ITEM_HEIGHT), dp(context, ITEM_HEIGHT));
            params.bottomMargin = dp(context, 12);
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
        indicator.setLayerSize(0, dp(context, rail ? ITEM_HEIGHT : Math.min(60, slotWidth)),
                dp(context, rail ? ITEM_HEIGHT : 32));
        indicator.setLayerGravity(0, Gravity.CENTER);
        indicator.setDrawable(0, theme.tonalFeedback(shape(context,
                tab == selected ? theme.selection() : Color.TRANSPARENT, rail ? 12 : 16),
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

    /** Move only the incoming content. The heading, dock and window stay in place. */
    static void enter(View content) {
        if (content == null || !ValueAnimator.areAnimatorsEnabled()) return;
        content.animate().cancel();
        content.setTranslationY(dp(content.getContext(), 8));
        content.setAlpha(.7f);
        content.animate().translationY(0).alpha(1).setDuration(240)
                .setInterpolator(new DecelerateInterpolator()).start();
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
        button.setMinWidth(dp(context, 48)); button.setMinimumWidth(dp(context, 48));
        button.setMinHeight(dp(context, 48)); button.setMinimumHeight(dp(context, 48));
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

    private static final class Dock extends LinearLayout {
        private final View scrolling;
        private final int initialPadding;

        Dock(Context context, View scrolling) {
            super(context);
            this.scrolling = scrolling;
            initialPadding = scrolling.getPaddingBottom();
            if (scrolling instanceof ViewGroup group) group.setClipToPadding(false);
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
            int reserve = keyboard ? 0 : bottom + dp(getContext(), DOCK_HEIGHT + GAP);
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
