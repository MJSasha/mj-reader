package com.mjreader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.FrameLayout;
import android.widget.ImageView;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Small catalog previews, decoded away from layout and catalog requests. */
final class CatalogCovers {
    private static final int LIMIT = 1_500_000;
    private static final int PREVIEW = 320;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newFixedThreadPool(2);
    private final Map<String, List<WeakReference<Artwork>>> pending = new HashMap<>();
    private static final LruCache<String, Bitmap> CACHE = new LruCache<>(4 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getAllocationByteCount(); }
    };
    private final LruCache<String, Boolean> unavailable = new LruCache<>(32);

    Artwork artwork(Context context, ReaderOptions theme, String address, Drawable fallback) {
        Artwork view = new Artwork(context, theme, fallback);
        bind(address, view, theme);
        return view;
    }

    private void bind(String address, Artwork view, ReaderOptions theme) {
        if (address.isEmpty()) return;
        Bitmap found = CACHE.get(address);
        if (found != null) { view.complete(found); return; }
        List<WeakReference<Artwork>> listeners = pending.get(address);
        if (unavailable.get(address) != null || (listeners == null && pending.size() >= 16)) return;
        view.loading(theme);
        if (listeners != null) { listeners.add(new WeakReference<>(view)); return; }
        listeners = new ArrayList<>();
        listeners.add(new WeakReference<>(view));
        pending.put(address, listeners);
        worker.execute(() -> {
            Bitmap artwork = null;
            try { artwork = fetch(address); } catch (IOException | IllegalArgumentException ignored) { }
            Bitmap result = artwork;
            main.post(() -> {
                var waiting = pending.remove(address);
                if (waiting == null) return;
                if (result == null) unavailable.put(address, true);
                else CACHE.put(address, result);
                for (var reference : waiting) {
                    Artwork current = reference.get();
                    if (current != null) current.complete(result);
                }
            });
        });
    }

    private static Bitmap fetch(String address) throws IOException {
        HttpURLConnection connection = Flibusta.open(address, null, 5000);
        try (InputStream input = connection.getInputStream()) {
            if (connection.getContentLengthLong() > LIMIT) return null;
            byte[] data = Flibusta.read(input, LIMIT);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (options.outWidth < 1 || options.outHeight < 1 || (long) options.outWidth * options.outHeight > 24_000_000) return null;
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > PREVIEW * 2) options.inSampleSize *= 2;
            return BitmapFactory.decodeByteArray(data, 0, data.length, options);
        } finally { connection.disconnect(); }
    }

    void close() { pending.clear(); worker.shutdownNow(); }

    static final class Artwork extends FrameLayout {
        private final ImageView image;
        private ReaderSkeleton skeleton;

        Artwork(Context context, ReaderOptions theme, Drawable fallback) {
            super(context);
            GradientDrawable surface = new GradientDrawable();
            surface.setColor(theme.surfaceHigh());
            surface.setCornerRadius(8 * getResources().getDisplayMetrics().density);
            setBackground(surface);
            setClipToOutline(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            image = new ImageView(context);
            image.setScaleType(fallback instanceof ReaderIcon ? ImageView.ScaleType.CENTER : ImageView.ScaleType.FIT_CENTER);
            image.setImageDrawable(fallback);
            addView(image, new LayoutParams(-1, -1));
        }

        void loading(ReaderOptions theme) {
            image.setVisibility(INVISIBLE);
            skeleton = new ReaderSkeleton(getContext(), theme, ReaderSkeleton.Layout.COVER);
            addView(skeleton, new LayoutParams(-1, -1));
        }

        void complete(Bitmap artwork) {
            if (artwork != null) {
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setImageBitmap(artwork);
            }
            if (skeleton != null) {
                removeView(skeleton);
                skeleton = null;
            }
            image.setVisibility(VISIBLE);
        }
    }
}
