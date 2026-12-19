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
        loadImage(view,url,referer,true);
    }

    static void favorite(ImageView view, Favorites.Video video, FavoriteStore store,boolean sameWork) {
        if (!sameWork) view.setImageDrawable(null);
        String url = video.cover();
        String id = video.link().videoId();
        var file = store.thumbnail(id);
        if (file == null) return;
        var token = new Object();
        view.setTag(token);
        var cached = url.isBlank() ? null : CACHE.get(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        var target = new WeakReference<>(view);
        boolean showLocal = view.getDrawable() == null;
        WORKERS.execute(() -> {
            if (target.get() == null || store.thumbnail(id)==null) return;
            if (showLocal && file.isFile()) {
                var image = BitmapFactory.decodeFile(file.getPath());
                if (image != null) MAIN.post(() -> {
                    var v = target.get();
                    if (v != null && v.getTag()==token) v.setImageBitmap(image);
                });
            }
            if (url.isBlank()) return;
            try {
                var image = read(url,video.link().referer(),video.link().platform());
                if (image == null || store.thumbnail(id)==null) return;
                CACHE.put(url,image);
                MAIN.post(() -> {
                    var v = target.get();
                    if (v == null || v.getTag()!=token) return;
                    boolean enter = v.getDrawable()==null;
                    v.setImageBitmap(image);
                    if (enter && UiMotion.canAnimate(v)) UiMotion.enter(v,0);
                });
                float scale = Math.min(1f,320f/Math.max(image.getWidth(),image.getHeight()));
                Bitmap thumb = Bitmap.createScaledBitmap(image,Math.max(1,Math.round(image.getWidth()*scale)),
                        Math.max(1,Math.round(image.getHeight()*scale)),true);
                var bytes = new ByteArrayOutputStream();
                if (thumb.compress(Bitmap.CompressFormat.JPEG,80,bytes)) store.saveThumbnail(id,bytes.toByteArray());
            } catch (java.io.IOException | IllegalArgumentException ignored) {}
        });
    }

    static void avatar(ImageView view, String url, String referer) {
        view.setImageDrawable(null);
        loadImage(view,url,referer,false);
    }

    private static void loadImage(ImageView view, String url, String referer, boolean cache) {
        Object request = cache ? url : new Object();
        view.setTag(request);
        if (url == null || url.isBlank()) return;
        var cached = cache ? CACHE.get(url) : null;
        if (cached != null) { view.setImageBitmap(cached); return; }
        var target = new WeakReference<>(view);
        String platform = ShareLink.platformForHost(URI.create(referer).getHost());
        WORKERS.execute(() -> {
            if (target.get() == null) return;
            Bitmap image = cache ? CACHE.get(url) : null;
            if (image == null) {
                try { image = read(url, referer, platform); }
                catch (java.io.IOException | IllegalArgumentException ignored) { return; }
                if (image == null) return;
                if (cache) CACHE.put(url, image);
            }
            Bitmap result = image;
            MAIN.post(() -> {
                var output = target.get();
                if (output != null && request.equals(output.getTag())) {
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
