package com.douyin.pocket;

import android.net.Uri;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;

/** Main-thread index for the visible favorites. File access always runs off the UI thread. */
final class FavoriteDownloads implements AutoCloseable {
    private final PocketApp app;
    private final Runnable changed;
    private final Map<String,BatchDownloads.Row> rows = new HashMap<>();
    private final Map<String,DownloadTask> tasks = new HashMap<>();
    private Set<String> active = Set.of();
    private final Map<String,Boolean> readable = new HashMap<>();
    private final Set<String> checking = new HashSet<>();
    private final Set<String> checked = new HashSet<>();
    private final java.util.concurrent.ExecutorService files = Executors.newSingleThreadExecutor();
    private boolean closed;

    FavoriteDownloads(PocketApp app,Runnable changed) {
        this.app = app;
        this.changed = changed;
    }

    boolean refresh() {
        Set<String> current = new HashSet<>();
        rows.clear();
        tasks.clear();
        // Later submissions override a previous finished attempt for the same work.
        for (var row : app.batch.rows()) {
            rows.put(row.input.workKey(),row);
            if (row.state != BatchDownloads.State.DONE && row.state != BatchDownloads.State.FAILED) {
                current.add(row.input.workKey());
                current.add(app.resolvedKey(row.input));
                if (row.media != null) current.add(row.media.key());
            }
            if (row.media != null) rows.put(row.media.key(),row);
        }
        for (var task : app.downloads.values()) {
            current.add(task.media.key());
            if (task.source != null) current.add(task.source.workKey());
            tasks.put(task.media.key(),task);
            if (task.source != null) tasks.put(task.source.workKey(),task);
        }
        boolean different = !current.equals(active);
        active = current;
        return different;
    }

    boolean active(ShareLink link) { return active.contains(link.workKey()); }

    DownloadTask task(ShareLink link) {
        var task = tasks.get(link.workKey());
        var row = rows.get(link.workKey());
        return task == null && row != null ? row.task : task;
    }

    void recheckFiles() {
        // Keep the last confirmed result on screen during asynchronous revalidation.
        checked.clear();
        refresh();
    }

    private static boolean exists(PocketApp app,String path) {
        Uri uri = Uri.parse(path);
        if (!"content".equals(uri.getScheme())) return false;
        try (var file = app.getContentResolver().openFileDescriptor(uri,"r")) {
            return file != null && file.getStatSize() != 0;
        } catch (java.io.IOException | RuntimeException e) {
            return false;
        }
    }

    private String savedUri(ShareLink link, BatchDownloads.Row row) {
        String key = link.workKey();
        String file = app.prefs().getString("saved_file:" + key,"");
        if (file.isEmpty()) {
            String resolved = app.resolvedKey(link);
            if (!resolved.equals(key)) file = app.prefs().getString("saved_file:" + resolved,"");
        }
        if (file.isEmpty() && row != null && row.file != null) file = row.file.toString();
        return file;
    }

    // Offscreen selections may never have been bound to a badge. Check their files too.
    void checkSaved(java.util.List<ShareLink> links,java.util.function.Consumer<Boolean> result) {
        var uris = links.stream().map(link -> savedUri(link,rows.get(link.workKey())))
                .filter(uri -> !uri.isEmpty()).distinct().collect(java.util.stream.Collectors.toList());
        if (uris.isEmpty()) { result.accept(false); return; }
        files.execute(() -> {
            boolean found = uris.stream().anyMatch(uri -> exists(app,uri));
            app.main.post(() -> { if (!closed) result.accept(found); });
        });
    }

    private Badge saved(ShareLink link, BatchDownloads.Row row) {
        String uri = savedUri(link,row);
        if (uri.isEmpty()) return Badge.NONE;
        if (!closed && !checked.contains(uri) && checking.add(uri)) {
            files.execute(() -> {
                boolean valid = exists(app,uri);
                app.main.post(() -> {
                    if (closed) return;
                    checking.remove(uri);
                    checked.add(uri);
                    Boolean previous = readable.put(uri,valid);
                    if (previous == null || previous != valid) changed.run();
                });
            });
        }
        // An existing download record remains eligible for retry even if the file went missing.
        boolean justSaved = row != null && row.state == BatchDownloads.State.DONE && row.file != null
                && uri.equals(row.file.toString());
        return readable.getOrDefault(uri,justSaved) ? Badge.SAVED : Badge.RETRY;
    }

    record Badge(String text,boolean active,boolean retry,int percent) {
        private static final int NO_TRANSFER = -2;
        Badge(String text,boolean active,boolean retry) { this(text,active,retry,NO_TRANSFER); }
        boolean downloading() { return percent != NO_TRANSFER; }
        static Badge transfer(int progress) {
            int value = Math.max(-1,Math.min(100,progress));
            return new Badge(value < 0 ? "" : value + "%",true,false,value);
        }
        static final Badge NONE = new Badge("",false,false);
        static final Badge SAVED = new Badge("已下载",false,true);
        static final Badge RETRY = new Badge("",false,true);
        static final Badge FAILED = new Badge("下载失败",false,true);
        static Badge pending(String label) { return new Badge(label,true,false); }
    }

    Badge state(ShareLink link) {
        String key = link.workKey();
        var task = task(link);
        var row = rows.get(key);
        if (task != null) {
            if (task.userCancelled) return Badge.pending("正在取消");
            if (task.writing) return Badge.transfer(task.progress);
            if (task.paused) return Badge.pending("已暂停");
            if (!task.transferring) return Badge.pending("等待下载");
            return Badge.transfer(task.progress);
        }
        if (row != null) {
            switch (row.state) {
                case WAITING: return Badge.pending("等待下载");
                case RESOLVING: return Badge.pending("正在解析");
                case CHOOSE: return Badge.pending("待确认");
                case FAILED:
                    if (!BatchDownloads.SELECTION_CANCELLED.equals(row.message)
                            && !BatchDownloads.SELECTION_SKIPPED.equals(row.message)) return Badge.FAILED;
                    break;
                default: break;
            }
        }
        return saved(link,row);
    }

    @Override public void close() {
        closed = true;
        files.shutdownNow();
    }
}
