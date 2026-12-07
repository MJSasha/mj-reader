package com.mjreader;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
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

/** Small OPDS previews, decoded away from layout and catalog requests. */
final class CatalogCovers {
    private static final int LIMIT = 1_500_000;
    private static final int PREVIEW = 320;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newFixedThreadPool(2);
    private final Map<String, List<WeakReference<ImageView>>> pending = new HashMap<>();
    private static final LruCache<String, Bitmap> CACHE = new LruCache<>(4 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getAllocationByteCount(); }
    };
    private final LruCache<String, Boolean> unavailable = new LruCache<>(32);

    void bind(String address, ImageView view) {
        if (address.isEmpty()) return;
        Bitmap found = CACHE.get(address);
        if (found != null) { display(view, found); return; }
        List<WeakReference<ImageView>> listeners = pending.get(address);
        if (listeners != null) { listeners.add(new WeakReference<>(view)); return; }
        if (pending.size() >= 16 || unavailable.get(address) != null) return;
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
                else {
                    CACHE.put(address, result);
                    for (var reference : waiting) {
                        ImageView current = reference.get();
                        if (current != null) display(current, result);
                    }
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

    private static void display(ImageView view, Bitmap artwork) {
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        view.setImageBitmap(artwork);
    }

    void close() { pending.clear(); worker.shutdownNow(); }
}
