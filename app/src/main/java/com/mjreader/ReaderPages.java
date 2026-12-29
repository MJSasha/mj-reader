package com.mjreader;

import android.content.Context;
import android.graphics.*;
import android.os.Bundle;
import android.text.*;
import android.util.TypedValue;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.*;

/** Bounded native layouts. Page ends are actual line boundaries in the original text. */
@android.annotation.SuppressLint("ViewConstructor") // Constructed with a book in code, never inflated from XML.
final class ReaderPages extends View {
    private final Books.Book book;
    private final ReaderOptions options;
    private final Executor worker;
    private final BiFunction<Integer, Integer, SpannableString> style;
    private final BiConsumer<Integer, Integer> moved;
    private final IntPredicate note;
    private final GestureDetector gestures;
    private final ArrayDeque<Integer> history = new ArrayDeque<>();
    private final ArrayDeque<Integer> commands = new ArrayDeque<>();
    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private List<Page> pages = List.of();
    private int anchor, end, pendingTurn;
    private volatile int generation;
    private float previewSize = -1;
    private boolean loading;
    private boolean swipeCandidate;
    private float downX, downY;
    private PageTurn pageTurn;
    private PanelFrame panelFrame;
    private final Paint rule = new Paint();
    record Page(int start, int end, StaticLayout layout, int sourceStart, int top) {}

    ReaderPages(Context context, Books.Book book, ReaderOptions options, int anchor, Executor worker,
                BiFunction<Integer, Integer, SpannableString> style, BiConsumer<Integer, Integer> moved,
                IntConsumer paragraph, IntPredicate note, Runnable center) {
        super(context);
        this.book = book; this.options = options; this.anchor = anchor; this.end = anchor;
        this.note = note;
        setOnLongClickListener(view -> {
            if (!ready()) return false;
            paragraph.accept(anchor);
            return true;
        });
        this.worker = worker; this.style = style; this.moved = moved;
        paint.setColor(options.ink());
        paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                options.number("size", 21), getResources().getDisplayMetrics()));
        paint.setTypeface(options.typeface(context));
        paint.setTextLocale(ReaderText.language(book.text()));
        setFocusable(true); setClickable(true); setLongClickable(true);
        setOnClickListener(v -> center.run());
        setOnLongClickListener(v -> { paragraph.accept(this.anchor); return true; });
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) {
                downX = event.getX();
                downY = event.getY();
                swipeCandidate = true;
                return true;
            }
            @Override public boolean onSingleTapUp(MotionEvent event) {
                if (ready() && note.test(noteOffsetAt(event.getX(), event.getY()))) return true;
                int edge = event.getX() < getWidth() * .25f ? -1 : event.getX() > getWidth() * .75f ? 1 : 0;
                if (edge == 0) performClick();
                else if (options.flag("edgeTurns", true)) turn(edge);
                return true;
            }
            @Override public void onLongPress(MotionEvent event) {
                swipeCandidate = false;
                if (ready()) paragraph.accept(offsetAt(event.getX(), event.getY()));
            }
        });
    }
    int columns() {
        float scale = getResources().getConfiguration().fontScale;
        return getWidth() / getResources().getDisplayMetrics().density >= Math.max(640, 560 * scale) ? 2 : 1;
    }
    int start() { return anchor; }
    int end() { return end; }
    boolean ready() { return panelFrame == null && !loading && pageTurn == null && !pages.isEmpty(); }
    List<Page> visiblePages() { return pages; }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private int margin() { return dp(options.number("margin", 8)); }
    private int pageWidth() { return Math.max(1, (getWidth() - (columns() - 1) * dp(32)) / columns() - margin() * 2); }
    private int pageHeight() { return Math.max(1, getHeight() - dp(24)); }
    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        int queued = panelFrame == null ? 0 : pendingTurn;
        finishTurn();
        pendingTurn = queued;
        history.clear();
        render(anchor, false, 0, false);
    }
    @Override protected void onDetachedFromWindow() {
        panelFrame = null;
        commands.clear();
        generation++;
        finishTurn();
        super.onDetachedFromWindow();
    }
    @Override public boolean performClick() { super.performClick(); return true; }
    @android.annotation.SuppressLint("ClickableViewAccessibility") // GestureDetector routes center taps to performClick.
    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_UP && swipeCandidate) {
            // Resolve the drag before tap detection, even if intermediate move events were coalesced.
            float dx = event.getX() - downX;
            float dy = event.getY() - downY;
            if (Math.abs(dx) >= dp(48) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                swipeCandidate = false;
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                gestures.onTouchEvent(cancel);
                cancel.recycle();
                turn(dx < 0 ? 1 : -1);
                return true;
            }
        }
        gestures.onTouchEvent(event);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_DOWN
                || action == MotionEvent.ACTION_CANCEL) swipeCandidate = false;
        return true;
    }
    void turn(int direction) {
        if (pages.isEmpty()) return;
        if (!ready()) {
            pendingTurn = direction;
            return;
        }
        move(direction, true);
    }
    // Key presses and repeated button clicks are discrete commands. Each needs the
    // previous layout's exact boundary, even if several arrive within one frame.
    void command(int direction) {
        commands.addLast(direction);
        if (pageTurn != null) pageTurn.animator.end();
        else turnPending();
    }
    private void move(int direction, boolean animate) {
        if (direction > 0 && end < book.text().length()) {
            history.addLast(anchor);
            if (history.size() > 100) history.removeFirst();
            render(end, false, 1, animate);
        } else if (direction < 0 && anchor > 0) {
            if (!history.isEmpty()) render(history.removeLast(), false, -1, animate);
            else render(anchor, true, -1, animate);
        }
    }
    private void render(int requested, boolean backwards, int direction, boolean animate) {
        render(requested, backwards, direction, new TextPaint(paint), false, animate);
    }
    void previewTextSize(int size) {
        float pixels = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, getResources().getDisplayMetrics());
        if (previewSize == pixels) return;
        previewSize = pixels;
        finishTurn();
        TextPaint previewPaint = new TextPaint(paint);
        previewPaint.setTextSize(pixels);
        render(anchor, false, 0, previewPaint, true, false);
    }
    void applyTextSize(int size) {
        previewSize = -1;
        paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, getResources().getDisplayMetrics()));
        finishTurn();
        history.clear();
        render(anchor, false, 0, false);
    }
    private void render(int requested, boolean backwards, int direction, TextPaint textPaint, boolean preview, boolean animate) {
        if (getWidth() == 0 || getHeight() == 0) return;
        int version = ++generation, width = pageWidth(), height = pageHeight(), count = columns();
        loading = true;
        worker.execute(() -> {
            if (version != generation) return;
            List<Page> built = new ArrayList<>();
            int start = requested, next = requested;
            if (backwards) {
                // Slice one bounded layout backwards: reflowing its suffix could change line breaks.
                int from = Math.max(0, requested - 18000);
                if (from > 0 && Character.isLowSurrogate(book.text().charAt(from))) from--;
                StaticLayout previous = buildLayout(from, requested, width, height, textPaint);
                int line = previous.getLineCount();
                for (int page = 0; page < count && line > 0; page++) {
                    int bottom = previous.getLineTop(line), first = line;
                    while (first > 0 && bottom - previous.getLineTop(first - 1) <= height) first--;
                    first = first == line ? Math.max(0, line - 1) : first;
                    int begin = from + previous.getLineStart(first);
                    int stop = from + previous.getLineStart(line);
                    if (stop > begin) built.add(0, new Page(begin, stop, previous, from, previous.getLineTop(first)));
                    line = first;
                }
                start = from + previous.getLineStart(line);
                ReaderText.loadPictures((Spanned) previous.getText(), start - from, requested - from);
            } else {
                for (int i = 0; i < count && next < book.text().length(); i++) {
                    int limit = Math.min(book.text().length(), next + 18000);
                    if (limit < book.text().length() && Character.isLowSurrogate(book.text().charAt(limit))) limit--;
                    if (version != generation) return;
                    StaticLayout layout = buildLayout(next, limit, width, height, textPaint);
                    int lines = 0;
                    while (lines < layout.getLineCount() && layout.getLineBottom(lines) <= height) lines++;
                    lines = Math.max(1, lines);
                    int stop = next + layout.getLineEnd(lines - 1);
                    ReaderText.loadPictures((Spanned) layout.getText(), 0, stop - next);
                    built.add(new Page(next, stop, layout, next, 0));
                    next = stop;
                }
            }
            int newStart = start, newEnd = next;
            post(() -> {
                if (version != generation || !isAttachedToWindow()) return;
                List<Page> previous = pages;
                pages = built; anchor = newStart; end = newEnd; loading = false;
                if (panelFrame != null && panelFrame.finished) panelFrame = null;
                if (preview) {
                    invalidate();
                    return;
                }
                if (animate && commands.isEmpty() && !previous.isEmpty() && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    pageTurn = new PageTurn(previous, direction);
                    pageTurn.animator.start();
                }
                SpannableStringBuilder description = new SpannableStringBuilder(book.text().substring(anchor, end));
                for (int i = book.illustrations().size() - 1; i >= 0; i--) {
                    Books.Illustration picture = book.illustrations().get(i);
                    if (picture.offset() >= anchor && picture.offset() < end && !picture.alt().isEmpty())
                        description.replace(picture.offset() - anchor, picture.offset() - anchor + 1, picture.alt());
                }
                setContentDescription(description.toString().replace("\uFFFC", ""));
                moved.accept(anchor, direction); invalidate();
                if (pageTurn == null && panelFrame == null) turnPending();
            });
        });
    }
    @android.annotation.SuppressLint("NewApi") // LineBreaker constants are inlined; APIs exist on 26.
    private StaticLayout buildLayout(int from, int to, int width, int height, TextPaint textPaint) {
        SpannableString text = style.apply(from, to);
        ReaderText.illustrate(book, text, from, width, Math.max(1, height - dp(8)), options.illustrationInk());
        return StaticLayout.Builder.obtain(text, 0, text.length(), new TextPaint(textPaint), width)
                .setAlignment(options.number("alignment", 0) == 2 ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0, options.number("line", 150) / 100f).setIncludePad(false)
                .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_HIGH_QUALITY)
                .setHyphenationFrequency(options.flag("hyphenation", true) ? Layout.HYPHENATION_FREQUENCY_FULL : Layout.HYPHENATION_FREQUENCY_NONE)
                .setJustificationMode(options.number("alignment", 0) == 1 ? android.graphics.text.LineBreaker.JUSTIFICATION_MODE_INTER_WORD : android.graphics.text.LineBreaker.JUSTIFICATION_MODE_NONE).build();
    }
    // During a controls toggle the View keeps its measured bounds. Move the drawn lines
    // with the header and reveal the additional rows from the existing bounded layout.
    // The final size change still paginates exactly once on the worker.
    void panelProgress(float shown, int header, int footer) {
        if (pages.isEmpty() || pageTurn != null) return;
        if (panelFrame == null) panelFrame = new PanelFrame(pages);
        panelFrame.finished = false;
        panelFrame.shown = shown;
        panelFrame.top = header;
        panelFrame.bottom = footer;
        invalidate();
    }
    void finishPanels(boolean hidden) {
        if (panelFrame == null) return;
        panelFrame.finished = true;
        View parent = (View) getParent();
        int target = parent.getHeight() - parent.getPaddingTop() - parent.getPaddingBottom()
                - (hidden ? 0 : panelFrame.top + panelFrame.bottom);
        if (getHeight() == target && !loading) {
            panelFrame = null;
            turnPending();
        }
        invalidate();
    }
    private final class PanelFrame {
        final List<Page> original;
        float shown;
        int top, bottom;
        boolean finished;

        PanelFrame(List<Page> original) { this.original = original; }

        void draw(Canvas canvas) {
            View parent = (View) getParent();
            int full = parent.getHeight() - parent.getPaddingTop() - parent.getPaddingBottom();
            int height = Math.max(1, full - dp(24) - Math.round((top + bottom) * shown));
            int save = canvas.save();
            canvas.translate(0, parent.getPaddingTop() + Math.round(top * shown) - getTop());
            drawRule(canvas, height);
            Page first = original.get(0);
            int width = pageWidth();
            StaticLayout layout = first.layout();
            // The right column follows the same moving line boundary as the left.
            int compact = full - dp(24) - top - bottom;
            int expanded = full - dp(24);
            int start = lineBoundary(layout, first.top(), compact);
            int end = lineBoundary(layout, first.top(), expanded);
            int inset = Math.round(start + (end - start) * (1f - shown));
            drawSlice(canvas, layout, first.top(), 0, width, Math.min(height, inset - first.top()));
            if (columns() == 2 && inset < layout.getHeight()) {
                int shortEnd = lineBoundary(layout, start, compact);
                int fullEnd = lineBoundary(layout, end, expanded);
                int limit = Math.round(shortEnd + (fullEnd - shortEnd) * (1f - shown));
                drawSlice(canvas, layout, inset, width + margin() * 2 + dp(32), width, Math.min(height, limit - inset));
            }
            canvas.restoreToCount(save);
        }
        private int lineBoundary(StaticLayout layout, int offset, int height) {
            if (offset >= layout.getHeight()) return layout.getHeight();
            int line = layout.getLineForVertical(offset + height);
            while (line < layout.getLineCount() && layout.getLineBottom(line) <= offset + height) line++;
            return layout.getLineTop(Math.min(layout.getLineCount(), Math.max(line, layout.getLineForVertical(offset) + 1)));
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (panelFrame != null) { panelFrame.draw(canvas); return; }
        drawRule(canvas, pageHeight());
        if (pageTurn != null) pageTurn.draw(canvas);
        else drawPages(canvas, pages);
    }
    private void drawRule(Canvas canvas, int height) {
        if (columns() == 2) {
            rule.setColor(options.muted()); rule.setAlpha(55);
            canvas.drawRect(getWidth() / 2f, dp(12), getWidth() / 2f + dp(1), dp(12) + height, rule);
        }
    }
    private void drawSlice(Canvas canvas, StaticLayout layout, int top, int left, int width, int height) {
        int save = canvas.save();
        canvas.translate(margin() + left, dp(12));
        canvas.clipRect(0, 0, width, height);
        canvas.translate(0, -top);
        layout.draw(canvas);
        canvas.restoreToCount(save);
    }
    private void drawPages(Canvas canvas, List<Page> shown) {
        int width = pageWidth(), stride = width + margin() * 2 + dp(32);
        for (int i = 0; i < shown.size(); i++) {
            Page page = shown.get(i);
            // Clip after the last complete line, never expose text repeated on the next page.
            int last = page.layout().getLineForOffset(Math.max(0, page.end() - page.sourceStart() - 1));
            drawSlice(canvas, page.layout(), page.top(), i * stride, width,
                    Math.min(pageHeight(), page.layout().getLineBottom(last) - page.top()));
        }
    }
    private void finishTurn() {
        pendingTurn = 0;
        PageTurn finished = pageTurn;
        pageTurn = null;
        if (finished != null) finished.animator.cancel();
        invalidate();
    }
    private void turnPending() {
        while (ready() && !commands.isEmpty()) move(commands.removeFirst(), false);
        if (!ready()) return;
        int direction = pendingTurn;
        pendingTurn = 0;
        if (direction != 0) turn(direction);
    }
    /** Slide the existing bounded layouts; no page textures or simulated paper. */
    private final class PageTurn {
        final android.animation.ValueAnimator animator = android.animation.ValueAnimator.ofFloat(0, 1);
        final List<Page> previous;
        final int direction;
        float progress;
        PageTurn(List<Page> previous, int direction) {
            this.previous = previous; this.direction = direction;
            animator.setDuration(180);
            animator.setInterpolator(ReaderNavigation.EASE_OUT);
            animator.addUpdateListener(value -> { progress = (float) value.getAnimatedValue(); invalidate(); });
            animator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator animation) {
                    if (pageTurn == PageTurn.this) {
                        pageTurn = null;
                        invalidate();
                        turnPending();
                    }
                }
            });
        }
        void draw(Canvas canvas) {
            int saved = canvas.save();
            canvas.clipRect(0, 0, getWidth(), getHeight());
            canvas.translate(-direction * progress * getWidth(), 0);
            drawPages(canvas, previous);
            canvas.translate(direction * getWidth(), 0);
            drawPages(canvas, pages);
            canvas.restoreToCount(saved);
        }
    }
    private int noteOffsetAt(float x, float y) {
        int stride = pageWidth() + margin() * 2 + dp(32);
        int index = Math.max(0, (int) x / stride);
        if (index >= pages.size()) return -1;
        Page page = pages.get(index);
        return ReaderText.noteHit(book, page.layout(), page.sourceStart(), page.start(), page.end(),
                x - index * stride - margin(), y - dp(12) + page.top(), getResources().getDisplayMetrics().density);
    }
    Path selection(int from, int to) {
        Path result = new Path();
        int stride = pageWidth() + margin() * 2 + dp(32);
        for (int i = 0; i < pages.size(); i++) {
            Page page = pages.get(i); int start = Math.max(from, page.start()), end = Math.min(to, page.end());
            if (end <= start) continue;
            Path part = new Path(); page.layout().getSelectionPath(start - page.sourceStart(), end - page.sourceStart(), part);
            part.offset(margin() + i * stride, dp(12) - page.top());
            Path clip = new Path(); clip.addRect(margin() + i * stride, dp(12), margin() + i * stride + pageWidth(), getHeight() - dp(12), Path.Direction.CW);
            part.op(clip, Path.Op.INTERSECT); result.addPath(part);
        }
        return result;
    }
    int offsetAt(float x, float y) {
        if (pages.isEmpty()) return anchor;
        int stride = pageWidth() + margin() * 2 + dp(32);
        int index = Math.max(0, Math.min(pages.size() - 1, (int) x / stride));
        Page page = pages.get(index);
        int line = page.layout().getLineForVertical(Math.max(0, (int) y - dp(12)) + page.top());
        return Math.min(page.end() - 1, page.sourceStart() + page.layout().getOffsetForHorizontal(line, x - index * stride - margin()));
    }
    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.TextView"); info.setScrollable(true);
        ReaderText.noteActions(book, info, anchor, end);
        if (anchor > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        if (end < book.text().length()) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
    }
    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        int index = action - ReaderText.NOTE_ACTION;
        if (index >= 0 && index < book.notes().size()) return note.test(book.notes().get(index).start());
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) { command(1); return true; }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) { command(-1); return true; }
        return super.performAccessibilityAction(action, arguments);
    }
}
