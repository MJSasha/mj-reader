package com.mjreader;

import android.content.Context;
import android.graphics.*;
import android.text.*;
import android.text.style.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.Collectors;

/** Presentation spans never modify stored text or its bookmark offsets. */
final class ReaderText {
    static SpannableString style(Context context, Books.Book book, ReaderOptions options, int from, int to) {
        String fragment = book.text().substring(from, to);
        SpannableString text = new SpannableString(fragment);
        float density = context.getResources().getDisplayMetrics().density;
        List<int[]> headings = new ArrayList<>();
        for (Books.Chapter chapter : book.chapters()) {
            int start = chapter.offset() - from;
            if (start < 0 || start >= text.length() || chapter.title().trim().isEmpty()) continue;
            String pattern = Arrays.stream(chapter.title().trim().split("[\\s\\p{Z}]+"))
                    .map(Pattern::quote).collect(Collectors.joining("[\\s\\p{Z}]+"));
            Matcher match = Pattern.compile(pattern).matcher(text);
            match.region(start, Math.min(text.length(), start + 600));
            if (!match.lookingAt()) continue;
            int end = match.end();
            headings.add(new int[]{start, end});
            text.setSpan(new AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new RelativeSizeSpan(1.18f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        int indent = Math.round(options.number("indent", 20) * density);
        for (int start = 0; start < text.length();) {
            int end = fragment.indexOf('\n', start);
            if (end < 0) end = text.length();
            boolean heading = false;
            for (int[] range : headings) if (start >= range[0] && start < range[1]) { heading = true; break; }
            boolean illustration = end > start && fragment.substring(start, end).trim().equals("\uFFFC");
            if (illustration) text.setSpan(new AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (end > start && indent > 0 && !heading && !illustration
                    && (start > 0 || from == 0 || book.text().charAt(from - 1) == '\n'))
                text.setSpan(new LeadingMarginSpan.Standard(indent, 0), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            start = end + 1;
        }
        // EPUB paragraphs commonly contain a blank line. Give it a deliberate gap rather than a full text line.
        int paragraphGap = Math.round(options.number("paragraphGap", 8) * density);
        int pictureGap = Math.round(8 * density);
        float lineSpacing = options.number("line", 150) / 100f;
        text.setSpan((LineHeightSpan) (value, start, end, spanstartv, v, fm) -> {
            if (end < value.length() && end == start + 2 && value.charAt(start) == '\uFFFC'
                    && value.charAt(start + 1) == '\n' && -fm.ascent > pictureGap) {
                // Android multiplies the line height after this callback. Keep the image baseline
                // and compensate only for the space below a standalone picture.
                fm.descent = fm.ascent + Math.round((pictureGap - fm.ascent) / lineSpacing);
                return;
            }
            boolean blank = end > start;
            for (int i = start; i < end; i++) if (!Character.isWhitespace(value.charAt(i))) { blank = false; break; }
            if (blank) { fm.ascent = -paragraphGap; fm.top = -paragraphGap; fm.descent = 0; fm.bottom = 0; }
        }, 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        for (Books.Note note : book.notes()) {
            int start = Math.max(from, note.start()) - from, end = Math.min(to, note.end()) - from;
            if (end > start) {
                text.setSpan(new ForegroundColorSpan(options.accent()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                text.setSpan(new UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return text;
    }
    static int noteHit(Books.Book book, Layout layout, int source, int from, int to, float x, float y, float density) {
        if (layout == null) return -1;
        int best = -1; float distance = Float.MAX_VALUE;
        Path path = new Path();
        RectF bounds = new RectF();
        for (Books.Note note : book.notes()) {
            int start = Math.max(from, note.start()) - source, end = Math.min(to, note.end()) - source;
            if (start < 0 || end <= start || end > layout.getText().length()) continue;
            int first = layout.getLineForOffset(start), last = layout.getLineForOffset(end - 1);
            for (int line = first; line <= last; line++) {
                path.reset(); layout.getSelectionPath(Math.max(start, layout.getLineStart(line)), Math.min(end, layout.getLineEnd(line)), path);
                path.computeBounds(bounds, true);
                float dx = Math.max(0, Math.max(bounds.left - x, x - bounds.right));
                float dy = Math.max(0, Math.max(bounds.top - y, y - bounds.bottom));
                float padX = Math.max(8 * density, (48 * density - bounds.width()) / 2);
                float padY = Math.max(6 * density, (48 * density - bounds.height()) / 2);
                float score = dx * dx + dy * dy;
                if (dx <= padX && dy <= padY && score < distance) { best = note.start(); distance = score; }
            }
        }
        return best;
    }
    static final int NOTE_ACTION = 0x01000000;
    static void noteActions(Books.Book book, android.view.accessibility.AccessibilityNodeInfo info, int from, int to) {
        for (int i = 0; i < book.notes().size(); i++) {
            Books.Note note = book.notes().get(i);
            if (note.start() < to && note.end() > from)
                info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(NOTE_ACTION + i,
                        book.text().substring(note.start(), note.end())));
        }
    }

    /** Sizing uses image headers only; pixels are decoded for visible pages on the worker. */
    static void illustrate(Books.Book book, SpannableString text, int from, int width, int height, int nightInk) {
        Map<Integer, Books.Illustration> images = new HashMap<>();
        for (Books.Illustration image : book.illustrations())
            if (image.offset() >= from && image.offset() < from + text.length()) images.put(image.offset() - from, image);
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) != '\uFFFC') continue;
            text.setSpan(new Picture(images.get(i), width, height, nightInk), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }
    static void loadPictures(Spanned text, int from, int to) {
        for (Picture picture : text.getSpans(0, text.length(), Picture.class)) {
            int start = text.getSpanStart(picture);
            if (start >= from && start < to) picture.load();
            else picture.bitmap = null;
        }
    }
    static final class Picture extends ReplacementSpan {
        final Books.Illustration image;
        final int width, height;
        volatile Bitmap bitmap;
        private final int nightInk, sampleSize;
        private final Paint imagePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF destination = new RectF();
        private Paint paper;
        private boolean colorsChecked;
        Picture(Books.Illustration image, int maxWidth, int maxHeight, int nightInk) {
            this.image = image;
            this.nightInk = nightInk;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            if (image != null) BitmapFactory.decodeByteArray(image.bytes(), 0, image.bytes().length, bounds);
            float ratio = bounds.outWidth > 0 && bounds.outHeight > 0 ? Math.min(1f,
                    Math.min(maxWidth / (float) bounds.outWidth, maxHeight / (float) bounds.outHeight)) : 0;
            width = ratio > 0 ? Math.max(1, Math.round(bounds.outWidth * ratio)) : 0;
            height = ratio > 0 ? Math.max(1, Math.round(bounds.outHeight * ratio)) : 0;
            int sample = 1;
            while (bounds.outWidth / sample > Math.min(width * 2, 1536)
                    || bounds.outHeight / sample > Math.min(height * 2, 1536)) sample *= 2;
            sampleSize = sample;
        }
        void load() {
            if (bitmap != null || image == null || width == 0 || height == 0) return;
            BitmapFactory.Options decode = new BitmapFactory.Options();
            decode.inSampleSize = sampleSize;
            byte[] bytes = image.bytes();
            Bitmap decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, decode);
            if (decoded != null && !colorsChecked) {
                if (nightInk != Color.TRANSPARENT && decoded.hasAlpha()) adaptToDarkPage(decoded);
                colorsChecked = true;
            }
            bitmap = decoded;
        }
        // Inspect only a visible, sampled bitmap on the worker. An alpha channel alone does
        // not imply transparency (many opaque PNGs have one). Keep the original pixels.
        private void adaptToDarkPage(Bitmap decoded) {
            int[] row = new int[decoded.getWidth()];
            boolean transparent = false, dark = false, inkOnly = true;
            for (int y = 0; y < decoded.getHeight(); y++) {
                decoded.getPixels(row, 0, row.length, 0, y, row.length, 1);
                for (int pixel : row) {
                    int alpha = Color.alpha(pixel);
                    if (alpha < 32) { transparent = true; continue; }
                    int r = Color.red(pixel), g = Color.green(pixel), b = Color.blue(pixel);
                    if (r * 3 + g * 6 + b < 1200) dark = true;
                    int peak = Math.max(r, Math.max(g, b));
                    if (peak > 96 || peak - Math.min(r, Math.min(g, b)) > 12) inkOnly = false;
                }
                if (transparent && dark && !inkOnly) break;
            }
            if (!transparent || !dark) return;
            if (inkOnly) {
                // Map black strokes to the reader's ink, preserving shading and edge alpha.
                imagePaint.setColorFilter(new ColorMatrixColorFilter(new float[]{
                        -1, 0, 0, 0, Color.red(nightInk),
                        0, -1, 0, 0, Color.green(nightInk),
                        0, 0, -1, 0, Color.blue(nightInk),
                        0, 0, 0, 1, 0}));
            } else {
                // Keep colored artwork intact and give its dark details a light ground.
                paper = new Paint();
                paper.setColor(nightInk);
                paper.setAlpha(210);
            }
        }
        @Override public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null && height > 0) { fm.ascent = -height; fm.top = -height; fm.descent = 0; fm.bottom = 0; }
            return width;
        }
        @Override public void draw(Canvas canvas, CharSequence text, int start, int end,
                                   float x, int top, int y, int bottom, Paint paint) {
            Bitmap ready = bitmap;
            if (ready != null) {
                destination.set(x, y - height, x + width, y);
                if (paper != null) canvas.drawRect(destination, paper);
                canvas.drawBitmap(ready, null, destination, imagePaint);
            }
        }
    }

    static int[] window(String text, int anchor) {
        int start = Math.max(0, anchor - 6000);
        int paragraph = text.lastIndexOf('\n', start);
        if (paragraph >= 0 && start - paragraph < 2000) start = paragraph + 1;
        else if (start > 0) {
            int word = text.lastIndexOf(' ', start);
            if (word >= 0 && start - word < 100) start = word + 1;
        }
        int end = Math.min(text.length(), start + 18000);
        if (end < text.length()) {
            int next = text.indexOf('\n', end);
            if (next >= 0 && next - end < 1000) end = next + 1;
            else {
                int word = text.lastIndexOf(' ', end);
                if (word > start && end - word < 100) end = word + 1;
            }
        }
        return new int[]{start, end};
    }

    static Locale language(String text) {
        int cyrillic = 0, latin = 0;
        for (int i = 0; i < Math.min(4096, text.length()); i++) {
            char c = text.charAt(i);
            if (Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CYRILLIC) cyrillic++;
            else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) latin++;
        }
        return Locale.forLanguageTag(cyrillic > latin ? "ru" : "en");
    }
}
