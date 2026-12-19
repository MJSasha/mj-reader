package com.mjreader;

import android.content.Context;
import android.graphics.Color;
import android.text.Selection;
import android.text.Spannable;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.TextView;
import java.text.BreakIterator;
import java.util.Locale;

/** A read-only excerpt with a selection that survives moving focus to the dialog actions. */
final class ReaderPassage extends TextView {
    record Range(int start, int end) {}

    private final BreakIterator words;
    private final int slop;
    private final BackgroundColorSpan highlight;
    private final ForegroundColorSpan highlightText;
    private Range range;
    private float downX, downY;
    private int dragStart;
    private boolean dragging;

    ReaderPassage(Context context, ReaderOptions theme, String text, int offset, Locale language) {
        super(context);
        words = BreakIterator.getWordInstance(language);
        words.setText(text);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setTextSize(17);
        setTextColor(theme.ink());
        highlight = new BackgroundColorSpan(theme.accent());
        highlightText = new ForegroundColorSpan(theme.onAccent());
        setHighlightColor(Color.TRANSPARENT);
        setTextLocale(language);
        setTextIsSelectable(true);
        setText(text, BufferType.SPANNABLE);
        setTag("selectable-passage");
        select(offset, offset);
    }

    Range range() { return range; }

    String selected() { return getText().subSequence(range.start(), range.end()).toString(); }

    private Range word(int offset) {
        CharSequence text = getText();
        int index = Math.max(0, Math.min(offset, text.length() - 1));
        if (index > 0 && Character.isLowSurrogate(text.charAt(index))) index--;
        while (index > 0 && Character.isWhitespace(text.charAt(index))) index--;
        while (index < text.length() - 1 && Character.isWhitespace(text.charAt(index))) index++;
        int from = words.isBoundary(index) ? index : words.preceding(index);
        int to = words.following(index);
        return new Range(from, to);
    }

    private void select(int from, int to) {
        Range first = word(Math.min(from, to)), last = word(Math.max(from, to));
        Range next = new Range(first.start(), last.end());
        Selection.setSelection((Spannable) getText(), next.start(), next.end());
        showSelection(next);
    }

    @Override protected void onSelectionChanged(int start, int end) {
        super.onSelectionChanged(start, end);
        if (highlight != null && start >= 0 && end >= 0 && start != end)
            showSelection(new Range(Math.min(start, end), Math.max(start, end)));
    }

    private void showSelection(Range next) {
        if (next.equals(range)) return;
        range = next;
        // Android may hide its cursor highlight when the excerpt or its handles lose focus.
        Spannable text = (Spannable) getText();
        text.setSpan(highlight, range.start(), range.end(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(highlightText, range.start(), range.end(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            dragStart = getOffsetForPosition(downX, downY);
            dragging = false;
        } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE && !dragging) {
            float dx = Math.abs(event.getX() - downX), dy = Math.abs(event.getY() - downY);
            if (dx > slop && dx > dy && event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout()) {
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.onTouchEvent(cancel);
                cancel.recycle();
                getParent().requestDisallowInterceptTouchEvent(true);
                dragging = true;
            }
        }
        if (!dragging) return super.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP ->
                    select(dragStart, getOffsetForPosition(event.getX(), event.getY()));
            default -> {}
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            getParent().requestDisallowInterceptTouchEvent(false);
            dragging = false;
        }
        return true;
    }
}
