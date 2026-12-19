package com.mjreader;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.BreakIterator;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

final class ReadingSelection extends FrameLayout {
    interface Geometry {
        Path path(int from, int to);
        int offset(float x, float y);
    }

    private final View source;
    private final Geometry geometry;
    private final ReaderOptions theme;
    private final String text;
    private final int base;
    private final BreakIterator words;
    private final ReaderTranslation.Engine translator;
    private final Consumer<String> copy;
    private final Runnable dismiss;
    private final LinearLayout actions;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect visible = new Rect();
    private final RectF bounds = new RectF(), first = new RectF(), last = new RectF();
    private final int[] sourceLocation = new int[2], location = new int[2];
    private int from, to, drag, generation;
    private boolean translating;
    private Runnable cancelRequest;
    private LinearLayout result;
    private Button resultAction;

    ReadingSelection(Context context, View source, Geometry geometry, ReaderOptions theme,
                     String text, int base, int offset, ReaderTranslation.Engine translator,
                     Consumer<String> copy, BiConsumer<Integer, Integer> quote, Runnable dismiss) {
        super(context);
        this.source = source;
        this.geometry = geometry;
        this.theme = theme;
        this.text = text;
        this.base = base;
        this.translator = translator;
        this.copy = copy;
        this.dismiss = dismiss;
        words = BreakIterator.getWordInstance(ReaderText.language(text));
        words.setText(text);
        pickWord(offset);
        setTag("reader-selection");
        setWillNotDraw(false);
        setClickable(true);
        actions = new LinearLayout(context);
        actions.setGravity(Gravity.CENTER);
        actions.setPadding(dp(4), dp(4), dp(4), dp(4));
        actions.setBackground(panel(theme.surface(), 16, true));
        actions.addView(button(tr("Копировать", "Copy"), false, () -> { copy.accept(selected()); dismiss.run(); }), actionWidth());
        actions.addView(button(tr("В цитаты", "Save quote"), false, () -> quote.accept(from + base, to + base)), actionWidth());
        actions.addView(button(tr("Перевести", "Translate"), true, this::translate), actionWidth());
        int width = Math.min(330, context.getResources().getConfiguration().screenWidthDp - 32);
        addView(actions, new LayoutParams(dp(Math.max(1, width)), -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
    }

    private void pickWord(int offset) {
        int index = Math.max(0, Math.min(text.length() - 1, offset - base));
        while (index > 0 && Character.isWhitespace(text.charAt(index))) index--;
        from = words.isBoundary(index) ? index : words.preceding(index);
        to = words.following(index);
    }

    String selected() { return text.substring(from, to).replace("\uFFFC", "").strip(); }

    private Path path(int start, int end) {
        source.getLocationOnScreen(sourceLocation);
        getLocationOnScreen(location);
        Path path = geometry.path(start + base, end + base);
        path.offset(sourceLocation[0] - location[0], sourceLocation[1] - location[1]);
        return path;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Path selection = path(from, to);
        selection.computeBounds(bounds, true);
        int startEnd = Math.min(to, from + Character.charCount(text.codePointAt(from)));
        int endStart = Math.max(from, to - Character.charCount(text.codePointBefore(to)));
        path(from, startEnd).computeBounds(first, true);
        path(endStart, to).computeBounds(last, true);
        if (!source.getLocalVisibleRect(visible)) return;
        visible.offset(sourceLocation[0] - location[0], sourceLocation[1] - location[1]);
        int count = canvas.save();
        canvas.clipRect(visible);
        paint.setColor(theme.accent());
        paint.setAlpha(theme.light() ? 56 : 100);
        canvas.drawPath(selection, paint);
        paint.setAlpha(255);
        if (!translating && !selection.isEmpty()) {
            canvas.drawCircle(first.left, first.top, dp(4), paint);
            canvas.drawCircle(last.right, last.bottom, dp(4), paint);
        }
        canvas.restoreToCount(count);
        if (actions.getVisibility() == VISIBLE) {
            int bottom = getHeight() - getPaddingBottom() - actions.getHeight();
            int below = (selection.isEmpty() ? visible.bottom : (int) last.bottom) + dp(12);
            int y = below <= bottom ? below : (int) first.top - actions.getHeight() - dp(12);
            actions.setTranslationY(Math.max(getPaddingTop(), y) - actions.getTop());
        }
    }

    float[] handle(boolean start) {
        return start ? new float[]{first.left, first.top} : new float[]{last.right, last.bottom};
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX(), y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                double start = Math.hypot(x - first.left, y - first.top);
                double end = Math.hypot(x - last.right, y - last.bottom);
                drag = translating || bounds.isEmpty() || Math.min(start, end) > dp(26) ? 0 : start < end ? -1 : 1;
                if (drag != 0) actions.setVisibility(INVISIBLE);
            }
            case MotionEvent.ACTION_MOVE -> extend(x, y);
            case MotionEvent.ACTION_UP -> {
                if (drag == 0) performClick();
                else { extend(x, y); endDrag(); }
            }
            case MotionEvent.ACTION_CANCEL -> endDrag();
            default -> {}
        }
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        dismiss.run();
        return true;
    }

    private void extend(float x, float y) {
        if (drag == 0) return;
        int offset = geometry.offset(x + location[0] - sourceLocation[0], y + location[1] - sourceLocation[1]);
        if (offset < 0) return;
        int index = Math.max(0, Math.min(text.length() - 1, offset - base));
        while (index > 0 && Character.isWhitespace(text.charAt(index))) index--;
        if (drag < 0) from = Math.min(to - 1, words.isBoundary(index) ? index : words.preceding(index));
        else to = Math.max(from + 1, words.following(index));
        invalidate();
    }

    private void endDrag() {
        drag = 0;
        if (!translating) actions.setVisibility(VISIBLE);
        invalidate();
    }

    void translate() {
        String passage = selected();
        if (passage.isEmpty()) return;
        translating = true;
        actions.setVisibility(GONE);
        createCard(passage);
        request(passage);
        invalidate();
    }

    private void createCard(String passage) {
        String direction = ReaderText.language(passage).getLanguage().equals("ru") ? "ru" : "en";
        ScrollView scroll = new ScrollView(getContext()) {
            @Override protected void onMeasure(int width, int height) {
                int limit = Math.max(1, MeasureSpec.getSize(height) * 3 / 5);
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
            }
        };
        scroll.setBackground(panel(theme.surface(), 24, true));
        scroll.setClipToOutline(true);
        scroll.setTag("translation-card");
        LinearLayout card = column();
        card.setPadding(dp(16), dp(8), dp(16), dp(14));
        LinearLayout title = new LinearLayout(getContext());
        title.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = label(tr("Перевод", "Translation"), 22, theme.ink());
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        title.addView(heading, actionWidth());
        title.addView(ReaderNavigation.readingItem(getContext(), theme, tr("Закрыть перевод", "Close translation"),
                "close", dismiss), new LinearLayout.LayoutParams(dp(48), dp(48)));
        card.addView(title);
        LinearLayout languages = new LinearLayout(getContext());
        languages.setGravity(Gravity.CENTER_VERTICAL);
        boolean russian = direction.equals("ru");
        languages.addView(language(russian ? tr("Русский", "Russian") : tr("Английский", "English"), false));
        TextView arrow = label(" → ", 16, theme.muted());
        arrow.setPadding(dp(5), 0, dp(5), 0);
        languages.addView(arrow);
        languages.addView(language(russian ? tr("Английский", "English") : tr("Русский", "Russian"), true));
        addBlock(card, languages);
        LinearLayout original = column();
        original.setBackground(panel(theme.background(), 12, false));
        original.setPadding(dp(12), dp(9), dp(12), dp(10));
        original.addView(label(tr("ОРИГИНАЛ", "ORIGINAL"), 11, theme.muted()));
        TextView originalText = label(passage, 15, theme.muted());
        originalText.setTypeface(Typeface.SERIF);
        original.addView(originalText);
        addBlock(card, original);
        result = column();
        result.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addBlock(card, result);
        resultAction = button("", false, () -> {});
        resultAction.setBackground(theme.tonalFeedback(panel(theme.selection(), 12, false), getResources().getDisplayMetrics().density));
        resultAction.setTextColor(theme.onSelection());
        addBlock(card, resultAction);
        scroll.addView(card);
        int width = Math.min(520, getResources().getConfiguration().screenWidthDp - 32);
        LayoutParams placement = new LayoutParams(dp(Math.max(1, width)), -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        addView(scroll, placement);
    }

    private void request(String passage) {
        stopRequest();
        int token = generation;
        result.removeAllViews();
        resultAction.setVisibility(GONE);
        result.addView(label(tr("Переводим фрагмент…", "Translating passage…"), 16, theme.ink()));
        ReaderSkeleton.add(result, theme, ReaderSkeleton.Layout.TEXT, 50);
        Locale sourceLanguage = ReaderText.language(passage);
        String input = sourceLanguage.getLanguage();
        String output = input.equals("ru") ? "en" : "ru";
        Runnable failure = () -> showFailure(token, passage);
        try {
            cancelRequest = translator.translate(passage, input, output, translated -> {
                if (token != generation || !isAttachedToWindow()) return;
                if (translated == null || translated.isBlank()) { failure.run(); return; }
                stopRequest();
                result.removeAllViews();
                result.addView(label(tr("ПЕРЕВОД", "TRANSLATION"), 11, theme.accent()));
                TextView text = label(translated, 21, theme.ink());
                text.setTypeface(Typeface.SERIF);
                text.setTag("translation-result");
                result.addView(text);
                ImageView attribution = new ImageView(getContext());
                attribution.setImageResource(R.drawable.google_translate_attribution);
                attribution.setContentDescription("Powered by Google Translate");
                attribution.setScaleType(ImageView.ScaleType.FIT_CENTER);
                attribution.setPadding(dp(4), dp(2), dp(4), dp(2));
                attribution.setBackground(panel(Color.WHITE, 4, false));
                var badge = new LinearLayout.LayoutParams(dp(130), dp(22));
                badge.topMargin = dp(6);
                result.addView(attribution, badge);
                action(tr("Копировать перевод", "Copy translation"), () -> copy.accept(translated));
            }, failure);
        } catch (RuntimeException unavailable) { failure.run(); }
    }

    private void showFailure(int token, String passage) {
        if (token != generation || !isAttachedToWindow()) return;
        stopRequest();
        result.removeAllViews();
        result.addView(label(tr("Не удалось перевести", "Could not translate"), 17, theme.ink()));
        result.addView(label(tr("Для первого перевода нужна загрузка языковой модели. Проверьте подключение и повторите.",
                "The first translation needs a language model download. Check your connection and retry."), 14, theme.muted()));
        action(tr("Повторить", "Retry"), () -> request(passage));
    }

    private void stopRequest() {
        generation++;
        if (cancelRequest != null) {
            cancelRequest.run();
            cancelRequest = null;
        }
    }

    @Override protected void onDetachedFromWindow() {
        stopRequest();
        super.onDetachedFromWindow();
    }

    private void action(String title, Runnable click) {
        resultAction.setText(title);
        resultAction.setOnClickListener(v -> click.run());
        resultAction.setVisibility(VISIBLE);
    }

    private TextView language(String value, boolean target) {
        TextView label = label(value, 14, target ? theme.onSelection() : theme.ink());
        label.setGravity(Gravity.CENTER);
        label.setMinimumHeight(dp(34));
        label.setPadding(dp(12), 0, dp(12), 0);
        label.setBackground(panel(target ? theme.selection() : theme.surfaceHigh(), 12, false));
        return label;
    }
    private TextView label(String value, int size, int color) {
        TextView view = new TextView(getContext());
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }
    private Button button(String text, boolean primary, Runnable action) {
        Button button = new Button(getContext());
        button.setAllCaps(false);
        button.setText(text);
        button.setTextSize(14);
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(4), dp(4), dp(4), dp(4));
        button.setStateListAnimator(null);
        button.setTextColor(primary ? theme.onAccent() : theme.ink());
        button.setBackground(theme.tonalFeedback(panel(primary ? theme.accent() : Color.TRANSPARENT, 12, false),
                getResources().getDisplayMetrics().density));
        button.setOnClickListener(v -> action.run());
        return button;
    }
    private GradientDrawable panel(int color, int radius, boolean outline) {
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(color);
        fill.setCornerRadius(dp(radius));
        if (outline) fill.setStroke(dp(1), theme.outline());
        return fill;
    }
    private LinearLayout column() {
        LinearLayout result = new LinearLayout(getContext());
        result.setOrientation(LinearLayout.VERTICAL);
        return result;
    }
    private LinearLayout.LayoutParams actionWidth() { return new LinearLayout.LayoutParams(0, -2, 1); }
    private void addBlock(LinearLayout parent, View child) {
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(12);
        parent.addView(child, params);
    }
    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }
    private String tr(String ru, String en) { return getResources().getConfiguration().getLocales().get(0).getLanguage().equals("ru") ? ru : en; }
}
