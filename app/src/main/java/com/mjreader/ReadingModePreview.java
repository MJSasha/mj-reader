package com.mjreader;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A self-contained sample. No book, reading offsets or option writes. */
@android.annotation.SuppressLint("ViewConstructor") // Requires live reader options and is always constructed in code.
final class ReadingModePreview extends FrameLayout {
    private final ReaderOptions theme;
    private final boolean pages, ru;
    private final int slop;
    private final TextView sample, counter;
    private final LinearLayout zones;
    private final String[] excerpts;
    private int index;
    private boolean edges, hints = true, moved;
    private float downX, downY;

    ReadingModePreview(Context context, ReaderOptions theme, boolean compact) {
        super(context);
        this.theme = theme;
        ru = "ru".equals(getResources().getConfiguration().getLocales().get(0).getLanguage());
        pages = theme.flag("pages", false);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setBackground(surface(theme.background(), 14));
        setClipToOutline(true);
        setTag("reading-mode-preview");
        excerpts = ru ? new String[]{"За окном станции медленно плыла ночная Земля.", "Лида закрыла журнал и подошла к окну.", "Внизу вспыхнул ещё один огонёк."}
                : new String[]{"Earth drifted slowly past the window.", "Maya closed her logbook and stepped closer.", "One more light appeared below."};
        sample = new TextView(context);
        sample.setTag("reading-mode-sample");
        sample.setTypeface(theme.typeface(context));
        sample.setTextColor(pages ? theme.ink() : theme.muted());
        sample.setTextSize(pages ? 21 : 18);
        sample.setIncludeFontPadding(false);
        sample.setLineSpacing(0, pages ? 1.35f : 1.46f);
        sample.setPadding(dp(22), 0, dp(22), 0);
        sample.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams textLayout = new LayoutParams(-1, -1);
        if (pages) {
            textLayout.bottomMargin = dp(32);
            sample.setEllipsize(android.text.TextUtils.TruncateAt.END);
            sample.setMaxLines(Math.max(1, dp(compact ? 120 : 170) / sample.getLineHeight()));
        }
        sample.setGravity(Gravity.CENTER_VERTICAL);
        addView(sample, textLayout);
        zones = new LinearLayout(context);
        zones.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        counter = new TextView(context);
        counter.setGravity(Gravity.CENTER);
        counter.setTextSize(13);
        counter.setTextColor(theme.accent());
        counter.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (!pages) {
            sample.setText(ru ? "В четыре утра станция проходила над ночной стороной Земли. По стеклу плыли отражения приборов, и казалось, будто кто-то рассыпал зелёные звёзды между настоящими."
                    : "At four in the morning the station passed over the night side of Earth. The instrument lights drifted across the window like green stars among the real ones.");
            sample.setAlpha(.4f);
            addView(swipeCue(), new LayoutParams(dp(52), dp(122), Gravity.CENTER));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            return;
        }
        addView(counter, new LayoutParams(-1, dp(32), Gravity.BOTTOM));
        addView(zones, new LayoutParams(-1, -1));
        zone("back", ru ? "Назад" : "Back", 1);
        zone(compact ? "book" : null, ru ? "Панели" : "Controls", 2);
        zone("forward", ru ? "Вперёд" : "Next", 1);
        setFocusable(true);
        setOnClickListener(v -> { hints = !hints; display(); });
        setEdgeTurns(theme.flag("edgeTurns", true));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable surface(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    private View swipeCue() {
        LinearLayout cue = new LinearLayout(getContext());
        cue.setTag("swipe-up-cue");
        cue.setOrientation(LinearLayout.VERTICAL);
        cue.setGravity(Gravity.CENTER);
        cue.setBackground(surface(theme.settingsSelection(), 26));
        ImageView arrow = new ImageView(getContext());
        arrow.setImageDrawable(new ReaderIcon(getContext(), "back", theme.accent()));
        arrow.setRotation(90);
        cue.addView(arrow, new LinearLayout.LayoutParams(dp(24), dp(24)));
        View path = new View(getContext());
        path.setBackground(surface(theme.accent(), 1));
        var track = new LinearLayout.LayoutParams(dp(2), dp(28));
        track.topMargin = track.bottomMargin = dp(9);
        cue.addView(path, track);
        View touch = new View(getContext());
        touch.setBackground(surface(theme.accent(), 10));
        cue.addView(touch, new LinearLayout.LayoutParams(dp(17), dp(17)));
        return cue;
    }

    private void zone(String icon, String label, int weight) {
        LinearLayout stack = new LinearLayout(getContext());
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.setGravity(Gravity.CENTER);
        TextView part = new TextView(getContext());
        int ink = weight == 1 ? theme.accent() : theme.ink();
        part.setGravity(Gravity.CENTER);
        if (weight == 1) stack.setBackgroundColor(theme.settingsSelection());
        part.setTextColor(ink);
        part.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        part.setTextSize(14);
        if (icon != null) {
            ImageView arrow = new ImageView(getContext());
            arrow.setImageDrawable(new ReaderIcon(getContext(), icon, ink));
            stack.addView(arrow, new LinearLayout.LayoutParams(dp(24), dp(24)));
            part.setPadding(0, dp(8), 0, 0);
        }
        part.setText(label);
        stack.addView(part);
        zones.addView(stack, new LinearLayout.LayoutParams(0, -1, weight));
    }

    void setEdgeTurns(boolean enabled) {
        edges = enabled;
        hints = enabled;
        display();
    }

    private void display() {
        boolean diagram = hints && edges;
        sample.setText(excerpts[index]);
        sample.setVisibility(diagram ? INVISIBLE : VISIBLE);
        zones.setVisibility(diagram ? VISIBLE : GONE);
        counter.setVisibility(hints ? GONE : VISIBLE);
        String page = (index + 1) + " / " + excerpts.length;
        counter.setText(page);
        setContentDescription((ru ? "Пример страницы " : "Sample page ") + page + ". " + excerpts[index]);
    }

    private void turn(int step) {
        index = (index + step + excerpts.length) % excerpts.length;
        hints = false;
        display();
        sample.animate().cancel();
        sample.setTranslationX(0);
        if (ValueAnimator.areAnimatorsEnabled()) {
            sample.setTranslationX(step * getWidth());
            sample.animate().translationX(0).setDuration(180).setInterpolator(ReaderNavigation.EASE_OUT).start();
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!pages) return false;
        float dx = event.getX() - downX, dy = event.getY() - downY;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getX();
                downY = event.getY();
                moved = false;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (Math.abs(dx) > slop || Math.abs(dy) > slop) moved = true;
                if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy))
                    getParent().requestDisallowInterceptTouchEvent(true);
            }
            case MotionEvent.ACTION_UP -> {
                if (Math.abs(dx) >= dp(48) && Math.abs(dx) > Math.abs(dy) * 1.5f) turn(dx < 0 ? 1 : -1);
                else if (!moved && Math.abs(dx) <= slop && Math.abs(dy) <= slop) {
                    if (event.getX() < getWidth() * .25f) { if (edges) turn(-1); }
                    else if (event.getX() > getWidth() * .75f) { if (edges) turn(1); }
                    else performClick();
                }
            }
        }
        return true;
    }

    @Override public boolean performClick() { return super.performClick(); }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (pages && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            turn(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (pages) {
            info.setScrollable(true);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        }
    }

    @Override public boolean performAccessibilityAction(int action, Bundle args) {
        if (pages && (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
            turn(action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? 1 : -1);
            return true;
        }
        return super.performAccessibilityAction(action, args);
    }
}
