package com.douyin.pocket;

import android.net.Uri;
import android.content.Intent;
import java.util.ArrayList;
import java.util.List;

/** Main-thread queue. Resolve one page at a time while the service transfers up to five works. */
final class BatchDownloads {
    static final int LIMIT = 50;
    enum State { WAITING, RESOLVING, CHOOSE, TRANSFER, DONE, FAILED }
    enum Mode { BATCH, FLOATING, MANUAL, FAVORITE }

    static final class Row {
        long displayOrder;
        final ShareLink input;
        Mode mode;
        final boolean force;
        SavedSource restore;
        MediaInfo media;
        DownloadTask task;
        int[] selection = new int[0];
        int variant = -1;
        Uri file;
        boolean transferStarted;
        State state = State.WAITING;
        String message = "等待解析";
        Row(ShareLink input, Mode mode, boolean force) {
            this.input = input; this.mode = mode; this.force = force;
        }
        String savedTitle;
        String title() {
            if (media != null) return media.title();
            if (state == State.DONE) return savedTitle == null || savedTitle.isBlank() ? "已保存的作品" : savedTitle;
            return input.url();
        }
        boolean skipped() {
            return state == State.FAILED && (SELECTION_CANCELLED.equals(message) || SELECTION_SKIPPED.equals(message));
        }
        boolean visibleInPanel() { return mode != Mode.MANUAL || task != null || state == State.DONE; }
    }

    private final PocketApp app;
    private final WebResolver web = new WebResolver();
    private final List<Row> rows = new ArrayList<>();
    private volatile Row resolving;
    // An unrelated download can retire a finished card. Keep only its small failure
    // summary for a later tap, never the MediaInfo, signed URLs or file contents.
    private record Failure(String message, boolean transferStarted) {}
    private final java.util.LinkedHashMap<String, Failure> failedLinks = new java.util.LinkedHashMap<>();
    private boolean serviceHeld;
    private boolean suspended;
    private volatile int resolveGeneration;

    BatchDownloads(PocketApp app) { this.app = app; }
    List<Row> rows() { return List.copyOf(rows); }
    boolean hasWork() {
        return rows.stream().anyMatch(r -> r.state != State.DONE && r.state != State.FAILED);
    }
    boolean hasPanelCards() { return rows.stream().anyMatch(Row::visibleInPanel); }
    int panelPending() { return (int)rows.stream().filter(r -> r.visibleInPanel() && !finished(r)).count(); }
    boolean panelChoice() { return rows.stream().anyMatch(r -> r.visibleInPanel() && r.state == State.CHOOSE); }
    int pending() { return (int) rows.stream().filter(r -> r.state != State.DONE && r.state != State.FAILED).count(); }
    int choices() { return (int) rows.stream().filter(r -> r.state == State.CHOOSE).count(); }
    boolean resolving() { return resolving != null; }

    boolean start(List<ShareLink> links) { return start(links,Mode.BATCH); }

    boolean startManual(List<ShareLink> links) { return start(links,Mode.MANUAL); }

    int startFavorites(List<ShareLink> selected) {
        var fresh = new java.util.LinkedHashMap<String,ShareLink>();
        for (ShareLink input : selected) {
            if (!containsActive(input)) fresh.putIfAbsent(app.resolvedKey(input),input);
        }
        if (fresh.isEmpty()) return 0;
        if (pending() + fresh.size() > LIMIT) return -1;
        // Replace only previous attempts for these works. Saved files and history are separate.
        rows.removeIf(row -> finished(row) && (fresh.containsKey(app.resolvedKey(row.input))
                || row.media != null && fresh.containsKey(row.media.key())));
        for (var input : fresh.values()) rows.add(new Row(input,Mode.FAVORITE,true));
        activate();
        return fresh.size();
    }

    private boolean start(List<ShareLink> links, Mode mode) {
        var next = links.stream().filter(link -> !containsActive(link)).collect(java.util.stream.Collectors.toList());
        if (next.isEmpty() || pending() + next.size() > LIMIT) return false;
        removeFinished();
        for (ShareLink link : next) rows.add(new Row(link, mode, true));
        activate();
        return true;
    }

    Row floatingRow(ShareLink link) {
        String key = link == null ? null : app.resolvedKey(link);
        for (int i = rows.size()-1; i >= 0; i--) {
            Row row = rows.get(i);
            if (row.mode == Mode.FLOATING && (key == null || key.equals(app.resolvedKey(row.input))))
                return row;
        }
        return null;
    }

    boolean showFailed(ShareLink link) {
        Row previous = floatingRow(link);
        if (previous != null) return previous.state == State.FAILED;
        Failure failure = failedLinks.get(app.resolvedKey(link));
        if (failure == null || containsActive(link)) return false;
        var row = new Row(link, Mode.FLOATING, false);
        row.displayOrder = DownloadOrder.next();
        row.state = State.FAILED;
        row.message = failure.message();
        row.transferStarted = failure.transferStarted();
        rows.add(row);
        app.singleInPanel = false;
        app.changed();
        return true;
    }

    boolean submitFloating(ShareLink link, boolean force) {
        if (!force && app.downloadCancelled(app.resolvedKey(link))) return true;
        if (!force && showFailed(link)) return true;
        return submit(link, Mode.FLOATING, force);
    }

    boolean redownload(SavedSource source) {
        if (pending() >= LIMIT || containsActive(source.link()) || app.activeDownload(source.key()) != null)
            return false;
        var row = new Row(source.link(),Mode.MANUAL,true);
        row.restore = source;
        rows.add(row);
        activate();
        return true;
    }

    boolean submitManual(ShareLink link) {
        return submit(link, Mode.MANUAL, true);
    }

    private boolean submit(ShareLink link, Mode mode, boolean force) {
        if (containsActive(link)) return true;
        if (pending() >= LIMIT) return false;
        if (!hasWork()) removeFinished();
        if (mode == Mode.FLOATING) {
            app.singleInPanel = false;
            // Keep earlier unresolved choices on the home page when the user switches works.
            for (Row previous : rows) {
                if (previous.mode == Mode.FLOATING && previous.state == State.CHOOSE)
                    previous.mode = Mode.MANUAL;
            }
        }
        rows.add(new Row(link, mode, force));
        activate();
        return true;
    }

    boolean homeWorkOnly() {
        return hasWork() && rows.stream().noneMatch(row -> !finished(row) && row.mode == Mode.FLOATING);
    }

    boolean retryingFloating(ShareLink link) {
        String key = app.resolvedKey(link);
        return rows.stream().anyMatch(row -> row.mode == Mode.FLOATING && row.force
                && row.task == null && !finished(row) && app.resolvedKey(row.input).equals(key));
    }

    void retryAfterLogin(ShareLink link) {
        for (Row row : rows) {
            if (row.input.key().equals(link.key()) && (row.state == State.CHOOSE || row.state == State.FAILED)) {
                retry(row);
                return;
            }
        }
    }

    private boolean containsActive(ShareLink link) {
        String key = app.resolvedKey(link);
        return app.activeDownload(key) != null || rows.stream().anyMatch(row ->
                app.resolvedKey(row.input).equals(key) && !finished(row));
    }

    private static String historyKey(ShareLink link) {
        if (!"bili".equals(link.platform()) || link.videoId().isEmpty()) return link.key();
        return "bili:" + link.videoId() + ":p" + link.page();
    }

    private Uri savedFile(Row row, ShareLink link) {
        return row.mode == Mode.FLOATING && !row.force ? app.savedFile(historyKey(link)) : null;
    }

    private void activate() {
        suspended = false;
        app.exiting = false;
        app.lastSavedUri = null;
        app.beginBatch();
        next();
        app.changed();
    }

    private void next() {
        if (resolving != null || app.exiting || suspended) return;
        for (Row row : rows) {
            if (row.state == State.WAITING) {
                resolve(row);
                return;
            }
        }
        if (serviceHeld) {
            serviceHeld = false;
            DownloadService.batchResolved();
        }
    }

    private void resolve(Row row) {
        int generation = ++resolveGeneration;
        if (!serviceHeld) {
            try {
                app.startForegroundService(new Intent(app, DownloadService.class).setAction("batch-start"));
                serviceHeld = true;
            } catch (IllegalStateException | SecurityException ignored) {
                // The task can still be resolved and retried from the foreground.
            }
        }
        resolving = row;
        row.displayOrder = DownloadOrder.next();
        row.state = State.RESOLVING;
        row.message = "正在解析";
        app.changed();
        app.main.postDelayed(() -> {
            if (resolving != row || generation != resolveGeneration) return;
            web.cancel();
            resolved(row, null, "解析超时，请重试");
        }, PocketApp.RESOLVE_TIMEOUT_MS);
        app.io.execute(() -> {
            PlatformResolver.Result result = null;
            String error = "";
            Uri previous = savedFile(row, row.input);
            try {
                if (previous == null) {
                    result = PlatformResolver.resolve(row.input, target -> !target.equals(row.input)
                            && (savedFile(row, target) != null
                            || row.mode == Mode.FLOATING && !row.force && app.downloadCancelled(app.resolvedKey(target))),
                            () -> resolving == row && generation == resolveGeneration);
                    if (row.mode == Mode.FLOATING && !row.force) {
                        if (result.media() != null && result.media().images().size() <= 1)
                            previous = app.savedFile(result.media().key());
                        if (previous == null && !result.link().equals(row.input))
                            previous = savedFile(row, result.link());
                    }
                }
            }
            catch (Exception e) { error = FailureKind.display(e); }
            var response = result;
            var saved = previous;
            String problem = error;
            app.main.post(() -> {
                if (resolving != row || generation != resolveGeneration) return;
                var target = response == null ? row.input : response.link();
                String key = response != null && response.media() != null
                        ? response.media().key() : app.resolvedKey(target);
                if (finishIfAlreadyHandled(row, key)) return;
                if (saved != null) {
                    if (response != null) row.media = response.media();
                    resolvedSaved(row, saved);
                } else if (response != null && response.media() != null) resolved(row, response.media(), "");
                else if (!PlatformResolver.needsWeb(target,problem))
                    resolved(row, null, problem.isEmpty() ? "无法展开分享链接" : problem);
                else web.start(app, target, (media, message) -> {
                    if (resolving != row || generation != resolveGeneration) return;
                    if (media == null || row.mode != Mode.FLOATING || row.force || media.images().size() > 1) {
                        resolved(row, media, message);
                        return;
                    }
                    app.io.execute(() -> {
                        var file = app.savedFile(media.key());
                        app.main.post(() -> {
                            if (resolving != row || generation != resolveGeneration) return;
                            if (file == null) resolved(row, media, message);
                            else {
                                row.media = media;
                                resolvedSaved(row, file);
                            }
                        });
                    });
                });
            });
        });
    }

    private void resolvedSaved(Row row, Uri file) {
        resolving = null;
        row.file = file;
        if (row.media != null) app.recordSource(row.input,row.media.key());
        if (row.media == null) {
            var history = app.history();
            for (int i=0; i<history.length(); i++) {
                var entry = history.optJSONObject(i);
                if (entry != null && file.toString().equals(entry.optString("uri"))) {
                    row.savedTitle = entry.optString("title");
                    break;
                }
            }
        }
        app.showSaved(file);
        row.state = State.DONE;
        row.message = app.lastSavedMessage;
        rememberAlias(row);
        app.changed();
        next();
    }

    static boolean needsAlbumPicker(Mode mode,int count) {
        // Selecting a favorite downloads its whole album, including live photos.
        return count > 1 && mode != Mode.FAVORITE;
    }

    private void resolved(Row row, MediaInfo media, String message) {
        if (media != null) {
            app.recordSource(row.input,media.key());
            failedLinks.remove(app.resolvedKey(row.input));
            failedLinks.remove(media.key());
        }
        if (media != null && finishIfAlreadyHandled(row, media.key())) return;
        resolving = null;
        row.media = media;
        if (media == null) {
            fail(row, message == null || message.isEmpty() ? "解析失败，请重试" : message);
            Diagnostics.parseFailure(app,row.input,row.message);
        } else if (row.restore != null && !row.restore.key().equals(media.key())) {
            fail(row,"分享链接与原作品不符，请重新复制链接");
        } else if (row.restore != null && !media.qualityLimited() && !media.needsBiliLogin()
                && (!media.isAlbum() || row.restore.selection(media) != null)) {
            save(row,app.closestVariant(media),row.restore.selection(media));
        } else if (row.mode == Mode.MANUAL || needsAlbumPicker(row.mode,media.images().size())
                || media.qualityLimited() || media.needsBiliLogin()
                || row.mode == Mode.FLOATING && (!app.autoDownload() || app.autoVariant(media) < 0)) {
            row.state = State.CHOOSE;
            row.message = media.isAlbum() ? "请选择要保存的项目" : "请选择画质";
            if (row.mode == Mode.MANUAL && media.images().size() == 1) row.selection = new int[]{0};
        } else {
            // Pasting a batch explicitly requests downloading. Use the best available variant.
            save(row, row.mode == Mode.FLOATING ? app.autoVariant(media) : app.highestVariant(media), null);
        }
        app.changed();
        next();
    }

    private boolean finishIfAlreadyHandled(Row row, String key) {
        app.rememberLink(row.input, key);
        boolean cancelled = row.mode == Mode.FLOATING && !row.force && app.downloadCancelled(key);
        if (!cancelled && app.activeDownload(key) == null) return false;
        if (resolving == row) resolving = null;
        rows.remove(row);
        app.changed();
        next();
        return true;
    }

    void save(Row row, int variant, int[] selection) {
        if (!rows.contains(row) || row.media == null || row.state == State.TRANSFER) return;
        if (app.activeDownload(row.media.key()) != null && finishIfAlreadyHandled(row, row.media.key())) return;
        if (row.media.expired()) {
            retry(row);
            return;
        }
        row.task = app.enqueueDownload(row.media, variant, selection, false, row.input);
        if (row.task != null) {
            row.transferStarted = true;
            row.state = State.TRANSFER;
            row.message = "等待下载";
        } else fail(row, "无法启动下载，请重试");
        app.changed();
    }

    private void fail(Row row, String error) {
        row.state = State.FAILED;
        row.message = error;
    }

    void retry(Row row) {
        if (!rows.contains(row) || row.state == State.TRANSFER || row.state == State.RESOLVING) return;
        failedLinks.remove(app.resolvedKey(row.input));
        row.transferStarted = false;
        row.state = State.WAITING;
        row.message = "等待解析";
        row.media = null;
        row.selection = new int[0];
        row.variant = -1;
        suspended = false;
        app.changed();
        next();
    }

    static final String SELECTION_CANCELLED = "已取消";
    static final String SELECTION_SKIPPED = "已跳过";

    void skip(Row row) {
        if (row.state != State.CHOOSE) return;
        fail(row, row.media.isAlbum() ? SELECTION_CANCELLED : SELECTION_SKIPPED);
        app.changed();
    }

    void singleSaved(ShareLink input, DownloadTask task, Uri file, String message) {
        var row = new Row(input, Mode.MANUAL, true);
        row.displayOrder = task.displayOrder;
        row.media = task.media;
        row.transferStarted = true;
        rows.add(row);
        complete(row, task, file, message);
    }

    String replacedUri(DownloadTask task, int[] album) {
        for (Row row : rows) {
            if (row.task == task && row.restore != null)
                return row.restore.replacedUri(task.media,album);
        }
        return null;
    }

    void finished(DownloadTask task, Uri file, String message) {
        if (file == null && task.userCancelled) {
            rows.removeIf(row -> row.task == task);
            return;
        }
        for (Row row : List.copyOf(rows)) {
            if (row.task != task) continue;
            complete(row, task, file, message);
            return;
        }
    }

    private void complete(Row row, DownloadTask task, Uri file, String message) {
        row.task = null;
        row.variant = task.variant;
        row.file = file;
        row.state = file == null ? State.FAILED : State.DONE;
        row.message = message;
        if (file != null) {
            failedLinks.remove(task.media.key());
            failedLinks.remove(app.resolvedKey(row.input));
            rows.removeIf(old -> old != row && old.mode == Mode.FLOATING && old.state == State.FAILED
                    && app.resolvedKey(old.input).equals(task.media.key()));
        }
        if (file != null && (row.media.images().size() <= 1
                || row.mode == Mode.FAVORITE
                && (task.selection == null || task.selection.length == row.media.images().size()))) rememberAlias(row);
    }

    private void rememberAlias(Row row) {
        app.prefs().edit().putString("saved_file:" + historyKey(row.input), row.file.toString()).apply();
    }

    void clearFinished() {
        removeFinished();
        // Clearing a card also dismisses its compact Open action. Keep the saved file and history.
        if (app.lastSavedUri != null) {
            app.lastSavedUri = null;
            if (!app.downloading && app.error.isEmpty()) app.downloadMessage = "";
        }
        app.changed();
    }

    private static boolean finished(Row row) { return row.state == State.DONE || row.state == State.FAILED; }
    private void removeFinished() {
        for (Row row : rows) {
            if (row.mode != Mode.FLOATING || row.state != State.FAILED) continue;
            String key = app.resolvedKey(row.input);
            failedLinks.put(key, new Failure(row.message, row.transferStarted));
            if (failedLinks.size() > LIMIT) failedLinks.remove(failedLinks.keySet().iterator().next());
        }
        rows.removeIf(BatchDownloads::finished);
    }

    void suspend() {
        suspended = true;
        web.cancel();
        for (Row row : rows) {
            if (row.state == State.RESOLVING || row.state == State.WAITING) {
                row.state = State.WAITING;
                row.message = "解析已暂停";
            }
        }
        resolving = null;
        releaseService();
    }

    void continueResolving() {
        app.exiting = false;
        suspended = false;
        next();
        app.changed();
    }

    boolean resolvingPaused() { return suspended; }

    private void releaseService() {
        if (!serviceHeld) return;
        serviceHeld = false;
        DownloadService.batchResolved();
    }

    void close() {
        web.cancel();
        resolving = null;
        rows.clear();
        failedLinks.clear();
        serviceHeld = false;
    }
}
