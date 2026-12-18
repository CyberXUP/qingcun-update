package com.douyin.pocket;

record DownloadSummary(boolean batch, boolean busy, boolean running, int percent, String time) {
    static DownloadSummary from(PocketApp app) {
        return from(app,false);
    }

    static DownloadSummary from(PocketApp app, boolean panel) {
        boolean resolving = app.resolving && (!panel || app.singleInPanel);
        boolean batch = (panel ? app.batch.panelPending()>0 : app.batch.hasWork()) || app.downloads.values().stream().anyMatch(task -> !task.single);
        if (!batch) {
            boolean running = app.downloads.values().stream().anyMatch(task -> !task.paused);
            return new DownloadSummary(false, resolving || app.downloading, running, app.downloadPercent, "");
        }

        int count = 0, total = 0, running = 0, paused = 0, waiting = 0;
        long finish = 0;
        boolean knownProgress = false, unknownTime = resolving;
        for (var row : app.batch.rows()) {
            if (panel && !row.visibleInPanel()) continue;
            if (row.state == BatchDownloads.State.FAILED) continue;
            if (row.state == BatchDownloads.State.DONE) {
                if (row.transferStarted) {
                    count++;
                    total += 100;
                    knownProgress = true;
                }
            } else if (row.task == null) {
                count++;
                waiting++;
            }
        }
        for (var task : app.downloads.values()) {
            count++;
            total += Math.max(0, task.progress);
            knownProgress |= task.progress >= 0;
            if (task.paused) paused++;
            else if (task.transferring) {
                running++;
                if (task.remainingSeconds <= 0) unknownTime = true;
                else finish = Math.max(finish, task.remainingSeconds);
            } else waiting++;
        }

        String time = paused > 0 ? "有任务已暂停"
                : app.batch.resolvingPaused() && waiting > 0 && running == 0 ? "解析已暂停"
                : app.batch.resolving() && running == 0 ? "正在解析"
                : (panel ? app.batch.panelChoice() : app.batch.choices()>0) ? "有任务待选择"
                : waiting > 0 ? "剩余时间估算中"
                : unknownTime || finish == 0 ? "剩余时间估算中" : DownloadService.remainingLabel(finish);
        int percent = count == 0 || !knownProgress ? -1 : total / count;
        return new DownloadSummary(true, true, running > 0, percent, time);
    }

    String label() {
        return "总进度 " + (percent < 0 ? "—" : percent + "%") + "  ·  " + time;
    }
}
