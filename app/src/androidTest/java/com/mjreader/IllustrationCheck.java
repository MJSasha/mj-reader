package com.mjreader;

import android.graphics.*;
import java.io.ByteArrayOutputStream;

/** Check rendered pixels, including alpha, rather than the mere presence of an image span. */
final class IllustrationCheck {
    static void run() {
        int blue = 0xff2151c8;
        for (int theme = 0; theme < 4; theme++) {
            ReaderOptions options = new ReaderOptions("{}");
            options.put("theme", theme);
            Bitmap lines = render(options, Color.TRANSPARENT, Color.BLACK, 0x80000000);
            int ink = options.light() ? Color.BLACK : options.ink();
            if (lines.getPixel(0, 0) != options.background() || lines.getPixel(1, 0) != ink)
                throw new AssertionError("Invisible line or lost transparency in theme " + theme);
            int edge = Color.red(lines.getPixel(2, 0));
            if (Math.abs(edge - (Color.red(ink) + Color.red(options.background())) / 2) > 2)
                throw new AssertionError("Lost anti-aliased edge in theme " + theme);
            Bitmap color = render(options, Color.TRANSPARENT, Color.BLACK, blue);
            if (color.getPixel(1, 0) != Color.BLACK || color.getPixel(2, 0) != blue
                    || (options.light() ? color.getPixel(0, 0) != options.background() : Color.red(color.getPixel(0, 0)) < 180))
                throw new AssertionError("Colored diagram lost detail in theme " + theme);
            Bitmap opaque = render(options, Color.BLACK, Color.DKGRAY, Color.BLACK);
            Bitmap light = render(options, Color.TRANSPARENT, Color.WHITE, Color.WHITE);
            if (opaque.getPixel(0, 0) != Color.BLACK || opaque.getPixel(1, 0) != Color.DKGRAY
                    || light.getPixel(0, 0) != options.background() || light.getPixel(1, 0) != Color.WHITE)
                throw new AssertionError("Opaque or light artwork changed in theme " + theme);
        }
    }

    private static Bitmap render(ReaderOptions options, int... pixels) {
        Bitmap source = Bitmap.createBitmap(pixels, pixels.length, 1, Bitmap.Config.ARGB_8888);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        source.compress(Bitmap.CompressFormat.PNG, 100, png);
        Books.Illustration image = new Books.Illustration(0, "test.png", "", png.toByteArray());
        ReaderText.Picture span = new ReaderText.Picture(image, pixels.length, 1, options.illustrationInk());
        span.load();
        Bitmap result = Bitmap.createBitmap(pixels.length, 1, Bitmap.Config.ARGB_8888);
        result.eraseColor(options.background());
        span.draw(new Canvas(result), "\uFFFC", 0, 1, 0, 0, 1, 1, new Paint());
        return result;
    }
}
