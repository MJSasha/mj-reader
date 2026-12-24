package com.mjreader;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.function.Consumer;

/** A single result above the list. The dock already reserves its height and system insets on the list. */
final class LibraryNotice extends FrameLayout {
    private final ListView list;
    private final LinearLayout bar, caption;
    private final TextView message, detail;
    private final Button undo;
    private final Runnable timeout = this::expire;
    private String bookId;
    private long until;

    LibraryNotice(ListView list, ReaderOptions theme, String action, Consumer<String> restore) {
        super(list.getContext());
        this.list = list;
        addView(list, new LayoutParams(-1, -1));
        Context context = getContext();
        bar = new LinearLayout(context);
        bar.setTag("library-notice");
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(ReaderNavigation.panel(context, theme));
        bar.setPaddingRelative(dp(16), dp(8), dp(8), dp(8));
        bar.setClickable(true); // Never pass a tap through to a book.
        bar.setFocusable(false);
        bar.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        bar.setVisibility(GONE);
        caption = new LinearLayout(context);
        caption.setOrientation(LinearLayout.VERTICAL);
        caption.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        caption.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        message = line(14, theme.ink());
        message.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        detail = line(12, theme.muted());
        detail.setMaxLines(1);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        caption.addView(message);
        caption.addView(detail);
        undo = new Button(context);
        undo.setTag("library-undo");
        undo.setAllCaps(false);
        undo.setText(action);
        undo.setTextSize(14);
        undo.setTextColor(theme.accent());
        undo.setStateListAnimator(null);
        undo.setMinHeight(dp(48));
        undo.setMinimumHeight(dp(48));
        undo.setMinWidth(dp(48));
        undo.setPadding(dp(12), dp(4), dp(12), dp(4));
        var fill = new android.graphics.drawable.GradientDrawable();
        fill.setColor(Color.TRANSPARENT);
        fill.setCornerRadius(dp(12));
        undo.setBackground(theme.tonalFeedback(fill, getResources().getDisplayMetrics().density));
        undo.setOnClickListener(v -> {
            String id = bookId;
            dismiss();
            if (id != null) restore.accept(id);
        });
        boolean stack = getResources().getConfiguration().fontScale >= 1.6f;
        bar.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        bar.addView(caption, stack ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams button = new LinearLayout.LayoutParams(-2, -2);
        button.gravity = Gravity.END;
        button.setMarginStart(dp(8));
        bar.addView(undo, button);
        addView(bar, new LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
    }

    private TextView line(int size, int color) {
        TextView text = new TextView(getContext());
        text.setTextSize(size);
        text.setTextColor(color);
        text.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return text;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    @Override protected void onMeasure(int width, int height) {
        LayoutParams params = (LayoutParams) bar.getLayoutParams();
        params.bottomMargin = Math.max(dp(8), list.getPaddingBottom());
        params.width = Math.min(dp(560), MeasureSpec.getSize(width));
        super.onMeasure(width, height);
    }

    void show(String text, String title, String id, long deadline) {
        removeCallbacks(timeout);
        bookId = id;
        until = deadline == 0 ? SystemClock.elapsedRealtime() + duration(getContext(), id != null) : deadline;
        if (until <= SystemClock.elapsedRealtime()) { dismiss(); return; }
        message.setText(text);
        detail.setText(title);
        detail.setVisibility(title.isEmpty() ? GONE : VISIBLE);
        undo.setVisibility(id == null ? GONE : VISIBLE);
        bar.setVisibility(VISIBLE);
        caption.setContentDescription(title.isEmpty() ? text : text + ". " + title);
        postDelayed(timeout, until - SystemClock.elapsedRealtime());
    }

    static int duration(Context context, boolean action) {
        AccessibilityManager manager = context.getSystemService(AccessibilityManager.class);
        int base = action ? 6000 : 3000;
        if (Build.VERSION.SDK_INT >= 29) return manager.getRecommendedTimeoutMillis(base,
                AccessibilityManager.FLAG_CONTENT_TEXT | (action ? AccessibilityManager.FLAG_CONTENT_CONTROLS : 0));
        return action && manager.isTouchExplorationEnabled() ? Integer.MAX_VALUE : base;
    }

    String undoId() { return bookId; }
    long deadline() { return until; }

    private void expire() {
        if (bar.hasFocus() || bar.isHovered() || undo.isPressed() || undo.isAccessibilityFocused()
                || caption.isAccessibilityFocused()) {
            until = SystemClock.elapsedRealtime() + 1000;
            postDelayed(timeout, 1000);
        } else dismiss();
    }

    void dismiss() {
        removeCallbacks(timeout);
        bookId = null;
        bar.setVisibility(GONE);
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE && bar != null && bar.getVisibility() == VISIBLE) {
            removeCallbacks(timeout);
            postDelayed(timeout, Math.max(0, until - SystemClock.elapsedRealtime()));
        }
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(timeout);
        super.onDetachedFromWindow();
    }
}
