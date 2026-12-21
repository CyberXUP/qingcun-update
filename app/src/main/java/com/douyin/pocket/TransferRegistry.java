package com.douyin.pocket;

/** Main-thread owner of active tasks and their share-link aliases. */
final class TransferRegistry {
    private final PocketApp app;
    final java.util.Map<String,DownloadTask> active = new java.util.LinkedHashMap<>();
    private final android.util.LruCache<String,String> resolvedLinks = new android.util.LruCache<>(128);

    TransferRegistry(PocketApp app) { this.app = app; }

    boolean finish(DownloadTask task) { return active.remove(task.id,task); }

    DownloadTask enqueueDownload(MediaInfo info, int variant, int[] selection, boolean single, ShareLink source) {
        if (app.exiting || activeDownload(info.key()) != null) return null;
        var task = new DownloadTask(app, info, variant, selection, single, source);
        active.put(task.id, task);
        app.lastSavedUri = null;
        try {
            if (!DownloadService.addToRunningService(task))
                app.startForegroundService(new android.content.Intent(app, DownloadService.class).putExtra("task", task.id));
            if (downloadCancelled(info.key())) app.prefs().edit().remove("cancelled_download:" + info.key()).apply();
            return task;
        } catch (RuntimeException e) {
            active.remove(task.id);
            Diagnostics.transfer(app,info.platform(),false,false,FailureKind.classify(e),0,0);
            return null;
        }
    }

    DownloadTask activeDownload(String workKey) {
        for (var task : active.values()) if (task.media.key().equals(workKey)) return task;
        return null;
    }

    String resolvedKey(ShareLink input) {
        String key = input.workKey();
        String current = resolvedLinks.get(key);
        return current != null ? current : app.prefs().getString("cancelled_link:" + key, key);
    }

    void recordSource(ShareLink input, String workKey) {
        if (input == null || !workKey.startsWith(input.platform()+":")) return;
        app.prefs().edit().putString("share_url:"+workKey,input.url()).apply();
    }

    void rememberLink(ShareLink input, String workKey) {
        if (input == null || input.workKey().equals(workKey)) return;
        String key = input.workKey();
        resolvedLinks.put(key, workKey);
        if (downloadCancelled(workKey))
            app.prefs().edit().putString("cancelled_link:" + key, workKey).apply();
    }

    boolean downloadCancelled(String workKey) {
        return app.prefs().getBoolean("cancelled_download:" + workKey, false);
    }

    void markDownloadCancelled(DownloadTask task) {
        task.userCancelled = true;
        String key = task.media.key();
        var edit = app.prefs().edit().putBoolean("cancelled_download:" + key, true);
        for (var alias : resolvedLinks.snapshot().entrySet()) {
            if (!alias.getKey().equals(key) && alias.getValue().equals(key))
                edit.putString("cancelled_link:" + alias.getKey(), key);
        }
        edit.apply();
        app.changed();
    }

    void togglePause(DownloadTask task) {
        if (active.get(task.id) != task) return;
        setPaused(task, !task.paused);
        app.changed();
    }

    void setPaused(DownloadTask task, boolean paused) {
        synchronized (task) {
            if (task.writing) return;
            task.paused = paused;
            task.remainingSeconds = -1;
            task.transferring = false;
            if (!task.paused) task.message = "等待继续下载";
            task.notifyAll();
        }
        if (task.single) app.downloadMessage = task.paused ? "已暂停" : task.message;
    }

    void downloadProgress(DownloadTask task, String message, int percent, long seconds) {
        if (active.get(task.id) != task || task.paused || task.userCancelled) return;
        task.message = message;
        task.progress = percent;
        task.transferring = true;
        task.remainingSeconds = seconds;
        if (task.single) {
            app.downloadMessage = task.paused ? "已暂停" : message;
            app.downloadPercent = percent;
        }
        app.changed();
    }
}
