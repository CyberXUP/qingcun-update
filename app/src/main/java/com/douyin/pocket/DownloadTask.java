package com.douyin.pocket;

import android.net.Uri;
import java.util.UUID;

final class DownloadTask {
    final long displayOrder = DownloadOrder.next();
    final String id = UUID.randomUUID().toString();
    final MediaInfo media;
    final ShareLink source;
    final int variant;
    final int[] selection;
    final boolean single;
    final Uri folder;
    final String pictures;
    final String movies;
    volatile boolean paused;
    boolean userCancelled;
    String message = "等待下载";
    int progress = -1;
    boolean transferring;
    long remainingSeconds = -1;
    long transferBytes = -1;
    volatile boolean writing;

    DownloadTask(PocketApp app, MediaInfo media, int variant, int[] selection, boolean single) {
        this(app,media,variant,selection,single,null);
    }

    DownloadTask(PocketApp app, MediaInfo media, int variant, int[] selection, boolean single, ShareLink source) {
        this.source = source;
        this.media = media;
        this.variant = variant;
        this.selection = selection == null ? null : selection.clone();
        this.single = single;
        folder = app.saveTree();
        pictures = app.relativeSavePath(android.os.Environment.DIRECTORY_PICTURES);
        movies = app.relativeSavePath(android.os.Environment.DIRECTORY_MOVIES);
    }

    String overlayStatus() {
        if (paused) return "已暂停";
        if (!transferring || writing) return writing ? "正在保存" : "等待下载";
        var lines = new java.util.ArrayList<String>(3);
        long bytes = transferBytes;
        if (!media.isAlbum() && variant >= 0 && variant < media.variants().size()) {
            var selected = media.variants().get(variant);
            int edge = Math.min(selected.width(),selected.height());
            lines.add(edge > 0 ? edge+"p" : "默认画质");
            if (bytes <= 0) bytes = selected.size();
        }
        if (bytes > 0) lines.add(MediaInfo.bytes(bytes));
        String info = String.join(" · ",lines);
        return (info.isEmpty() ? "" : info+"\n") + DownloadService.remainingLabel(remainingSeconds);
    }

    String title() { return media.title(); }
}
