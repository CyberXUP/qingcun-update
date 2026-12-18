package com.douyin.pocket;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.ByteArrayOutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.concurrent.Executors;

final class PreviewImages {
    private static final int LIMIT = 8 * 1024 * 1024;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final java.util.concurrent.ExecutorService WORKERS = Executors.newFixedThreadPool(3);
    private static final LruCache<String, Bitmap> CACHE = new LruCache<>(16 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap image) { return image.getByteCount(); }
    };

    private PreviewImages() {}
    static void clearMemory() { CACHE.evictAll(); }

    static void load(ImageView view, String url, String referer) {
        view.setImageDrawable(null);
        loadCover(view, url, referer);
    }

    static void loadCover(ImageView view, String url, String referer) {
        view.setTag(url);
        if (url == null || url.isBlank()) return;
        var cached = CACHE.get(url);
        if (cached != null) { view.setImageBitmap(cached); return; }
        var target = new WeakReference<>(view);
        String platform = ShareLink.platformForHost(URI.create(referer).getHost());
        WORKERS.execute(() -> {
            if (target.get() == null) return;
            Bitmap image = CACHE.get(url);
            if (image == null) {
                try { image = read(url, referer, platform); }
                catch (java.io.IOException | IllegalArgumentException ignored) { return; }
                if (image == null) return;
                CACHE.put(url, image);
            }
            Bitmap result = image;
            MAIN.post(() -> {
                var output = target.get();
                if (output != null && url.equals(output.getTag())) {
                    output.setImageBitmap(result);
                    if (UiMotion.canAnimate(output)) UiMotion.enter(output,0);
                }
            });
        });
    }

    private static Bitmap read(String url, String referer, String platform) throws java.io.IOException {
        for (int redirects = 0; redirects < 5; redirects++) {
            URI uri = NetworkTargets.media(url, platform, false);
            var connection = (HttpURLConnection) uri.toURL().openConnection();
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(8_000);
                connection.setReadTimeout(8_000);
                connection.setRequestProperty("User-Agent", HttpAccess.MOBILE);
                connection.setRequestProperty("Referer", referer);
                int code = connection.getResponseCode();
                if (code >= 300 && code < 400) {
                    String next = connection.getHeaderField("Location");
                    if (next == null) return null;
                    url = uri.resolve(next).toString();
                    continue;
                }
                if (code != 200 || connection.getContentLengthLong() > LIMIT) return null;
                try (var source = connection.getInputStream(); var data = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[16_384];
                    int read;
                    while ((read = source.read(buffer)) != -1) {
                        if (data.size() + read > LIMIT) return null;
                        data.write(buffer, 0, read);
                    }
                    return decode(data.toByteArray());
                }
            } finally { connection.disconnect(); }
        }
        return null;
    }

    private static Bitmap decode(byte[] bytes) {
        var options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (options.outWidth <= 0 || options.outHeight <= 0) return null;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1024) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }
}
