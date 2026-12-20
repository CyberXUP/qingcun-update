package com.douyin.pocket;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.util.LruCache;
import android.util.Size;
import android.view.View;
import android.widget.ImageView;
import android.widget.Toast;
import java.util.concurrent.Executors;

final class SavedMedia {
    private static final java.util.concurrent.ExecutorService thumbnails = Executors.newFixedThreadPool(2);
    private static final Size THUMBNAIL_SIZE = new Size(240, 240);
    private static final LruCache<Uri, Bitmap> CACHE = new LruCache<>(48);
    private SavedMedia() {}

    static void clearMemory() { CACHE.evictAll(); }

    static boolean open(Context context, Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())) return false;
        try {
            String mime = context.getContentResolver().getType(uri);
            context.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime == null ? "*/*" : mime)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION));
            return true;
        } catch (RuntimeException e) {
            Toast.makeText(context, "无法打开文件，可能已被移除或没有可用播放器", Toast.LENGTH_LONG).show();
            return false;
        }
    }

    static void thumbnail(ImageView view, Uri uri, boolean image, View play) {
        view.setTag(uri);
        view.setImageTintList(null);
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap cached = CACHE.get(uri);
        view.setImageBitmap(cached);
        if (play != null) play.setVisibility(cached == null ? View.INVISIBLE : View.VISIBLE);
        if (cached != null) {
            view.setTag(null);
            return;
        }
        Context context = view.getContext().getApplicationContext();
        thumbnails.execute(() -> {
            var bitmap = "content".equals(uri.getScheme()) ? readThumbnail(context, uri) : null;
            if (bitmap != null) CACHE.put(uri, bitmap);
            view.post(() -> {
                if (!uri.equals(view.getTag())) return;
                view.setTag(null);
                if (bitmap != null) {
                    view.setImageBitmap(bitmap);
                    if (play != null) play.setVisibility(View.VISIBLE);
                } else {
                    view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                    view.setImageResource(image ? R.drawable.ic_broken_image : R.drawable.ic_broken_video);
                    view.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.muted(view.getContext())));
                }
            });
        });
    }

    // Called off the UI thread. A cached cover may outlive the file in the gallery.
    static boolean available(Context context, Uri uri) {
        try (var file = context.getContentResolver().openFileDescriptor(uri,"r")) {
            if (file == null || file.getStatSize() == 0) return false;
            if (CACHE.get(uri) != null) return true;
            var bitmap = readThumbnail(context,uri);
            if (bitmap == null) return false;
            CACHE.put(uri,bitmap);
            return true;
        } catch (java.io.IOException | RuntimeException ignored) {
            CACHE.remove(uri);
            return false;
        }
    }

    private static Bitmap readThumbnail(Context context, Uri uri) {
        var resolver = context.getContentResolver();
        try {
            var bitmap = resolver.loadThumbnail(uri, THUMBNAIL_SIZE, null);
            if (bitmap != null) return bitmap;
        } catch (java.io.IOException | RuntimeException ignored) { }
        try {
            String mime = resolver.getType(uri);
            if (mime != null && mime.startsWith("image/")) {
                var source = android.graphics.ImageDecoder.createSource(resolver, uri);
                return android.graphics.ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
                    int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                    float scale = Math.min(1f, 240f / Math.max(w, h));
                    decoder.setTargetSize(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)));
                });
            }
            try (var video = new MediaMetadataRetriever()) {
                video.setDataSource(context, uri);
                return video.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 240);
            }
        } catch (java.io.IOException | RuntimeException ignored) {
            return null;
        }
    }
}
