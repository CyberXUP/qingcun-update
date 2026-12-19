package com.douyin.pocket;

import android.content.Context;
import android.content.Intent;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.view.View;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.ToLongFunction;

final class DownloadRows {
    private DownloadRows() {}

    private record WorkItem(long order, BatchDownloads.Row row, DownloadTask task) {}

    static <T> List<T> newestFirst(List<T> items, ToLongFunction<T> order) {
        return items.stream().sorted(Comparator.comparingLong(order).reversed()).collect(java.util.stream.Collectors.toList());
    }

    static boolean hasRows(PocketApp app) {
        return app.batch.rows().stream().anyMatch(row -> row.task == null || !row.task.userCancelled)
                || app.downloads.values().stream().anyMatch(task -> task.single && !task.userCancelled);
    }

    static boolean hasFinishedRows(PocketApp app) {
        return app.batch.rows().stream().anyMatch(row -> row.state == BatchDownloads.State.DONE
                || row.state == BatchDownloads.State.FAILED);
    }

    // Keep task lookup tags free for the live progress controls. The transition name
    // identifies the visible phase, so progress ticks never animate the whole card.
    private static String transitionName(BatchDownloads.Row row) {
        return "work:" + System.identityHashCode(row) + ":" + row.state;
    }

    static void addAll(LinearLayout parent, PocketApp app, int ink) {
        addAll(parent, app, ink, true);
    }

    static void addAll(LinearLayout parent, PocketApp app, int ink, boolean showHeading) {
        boolean panel = parent.getContext() instanceof OverlayService;
        var rows = app.batch.rows().stream().filter(row -> !panel || row.visibleInPanel())
                .filter(row -> row.task == null || !row.task.userCancelled).collect(java.util.stream.Collectors.toList());
        var singleTasks = app.downloads.values().stream().filter(task -> task.single && !task.userCancelled).collect(java.util.stream.Collectors.toList());
        if (rows.isEmpty() && singleTasks.isEmpty()) return;
        Context c = parent.getContext();
        if (showHeading) {
            var heading = Ui.row(c);
            heading.setId(R.id.transfer_heading);
            heading.setGravity(android.view.Gravity.CENTER_VERTICAL);
            heading.addView(Ui.heading(c, "下载任务", 17), new LinearLayout.LayoutParams(0, -2, 1));
            int pending = app.batch.pending() + singleTasks.size();
            if (pending > 0 && !(c instanceof OverlayService))
                heading.addView(Ui.text(c, pending + " 项待完成", 12, MediaPicker.muted(ink)));
            if (rows.stream().anyMatch(r -> r.state == BatchDownloads.State.DONE || r.state == BatchDownloads.State.FAILED)) {
                var clear = Ui.iconAction(c,R.drawable.ic_clear_link,"清理下载任务",app.batch::clearFinished);
                var clearParams = new LinearLayout.LayoutParams(Ui.dp(c,44),Ui.dp(c,44));
                clearParams.setMarginStart(Ui.dp(c, 8));
                heading.addView(clear, clearParams);
            }
            parent.addView(heading);
        }
        if (app.batch.resolvingPaused() && rows.stream().anyMatch(r -> r.state == BatchDownloads.State.WAITING))
            addAction(parent, "继续解析", app.batch::continueResolving);
        var items = new ArrayList<WorkItem>(rows.size() + singleTasks.size());
        for (var row : rows) items.add(new WorkItem(row.displayOrder, row, null));
        for (var task : singleTasks) items.add(new WorkItem(task.displayOrder, null, task));
        for (var item : newestFirst(items, WorkItem::order)) {
            if (item.row() != null) {
                var row = item.row();
                var card = addCard(parent, ink);
                card.setTransitionName(transitionName(row));
                addWorkHeader(card, row, ink);
                if (row.state == BatchDownloads.State.DONE && row.file != null) continue;
                boolean skipped = isSkipped(row);
                if (!skipped) Ui.gap(card,12);
                if (row.task != null) {
                    addTransfer(card, app, row.task, ink);
                    continue;
                }
                if (!skipped && (row.state != BatchDownloads.State.CHOOSE || row.media.isAlbum()))
                    card.addView(Ui.text(c, row.message, 12, MediaPicker.muted(ink)));
                switch (row.state) {
                    case CHOOSE -> addPicker(card, app, row, ink);
                    case FAILED -> {
                        addLogin(card, row, row.message);
                        var retry = Ui.button(c, "重新解析", true, () -> app.batch.retry(row));
                        retry.setGravity(android.view.Gravity.CENTER);
                        card.addView(retry);
                    }
                    default -> { }
                }
            } else {
                var task = item.task();
                var card = addCard(parent, ink);
                addWorkHeader(card, task.media, null, task.title(), task.media.platformName(), ink);
                Ui.gap(card, 12);
                addTransfer(card, app, task, ink);
            }
        }
        update(parent, app);
    }

    private static LinearLayout addCard(LinearLayout parent, int ink) {
        Context c = parent.getContext();
        var card = new UiMotion.Card(c);
        int horizontal = Ui.dp(c, c instanceof OverlayService ? 12 : 16), vertical = Ui.dp(c, 14);
        card.setPadding(horizontal, vertical, horizontal, vertical);
        card.setBackground(Ui.outline(Ui.cardColor(c), Ui.line(c), Ui.CARD_RADIUS, c));
        var layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = Ui.dp(c, parent.getChildCount()==0 ? 0 : 12);
        parent.addView(card, layout);
        return card;
    }

    private static boolean isSkipped(BatchDownloads.Row row) {
        return row.state == BatchDownloads.State.FAILED
                && (BatchDownloads.SELECTION_CANCELLED.equals(row.message)
                    || BatchDownloads.SELECTION_SKIPPED.equals(row.message));
    }

    private static void addWorkHeader(LinearLayout card, BatchDownloads.Row row, int ink) {
        String platform = row.input.platformName();
        if (isSkipped(row)) platform += " · " + row.message;
        addWorkHeader(card, row.media, row.file, row.title(), platform, ink);
    }

    private static void addWorkHeader(LinearLayout card, MediaInfo media, android.net.Uri file,
                                      String name, String platform, int ink) {
        Context c = card.getContext();
        var header = Ui.row(c);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        var cover = new ImageView(c);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setImageResource(R.drawable.pocket_icon);
        cover.setBackground(Ui.shape(Ui.cardColor(c), 12, c));
        cover.setClipToOutline(true);
        int side = Ui.dp(c, c instanceof OverlayService ? 56 : 68);
        var coverLayout = new LinearLayout.LayoutParams(side,side);
        coverLayout.setMarginEnd(Ui.dp(c, 12));
        var frame = new android.widget.FrameLayout(c);
        frame.addView(cover,-1,-1);
        header.addView(frame,coverLayout);
        if (media != null && file == null) {
            String url = media.isAlbum() ? media.images().get(0).previewUrl() : media.coverUrl();
            PreviewImages.loadCover(cover, url, media.referer());
        }
        if (file != null) {
            boolean video = media == null ? !file.toString().contains("/images/") : !media.isAlbum();
            frame.setContentDescription((video ? "播放 " : "查看 ")+name);
            UiMotion.press(frame);
            frame.setOnClickListener(v -> SavedMedia.open(c,file));
            ImageView play = null;
            if (video) {
                play = new ImageView(c);
                play.setBackground(Ui.shape(0x73000000,18,c));
                play.setImageResource(R.drawable.ic_play_file);
                frame.addView(play,new android.widget.FrameLayout.LayoutParams(
                        Ui.dp(c,34),Ui.dp(c,34),android.view.Gravity.CENTER));
            }
            SavedMedia.thumbnail(cover, file, !video, play);
        }
        var labels = Ui.column(c);
        header.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        var title = Ui.heading(c, name, 15);
        title.setTextColor(ink);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(title);
        Ui.gap(labels, 4);
        labels.addView(Ui.text(c, platform, 12, MediaPicker.muted(ink)));
        card.addView(header);
    }

    private static void addAction(LinearLayout parent, String label, Runnable action) {
        Context c = parent.getContext();
        var lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = Ui.dp(c, 8);
        parent.addView(Ui.action(c, label, false, action), lp);
    }

    private static void addPicker(LinearLayout parent, PocketApp app, BatchDownloads.Row row, int ink) {
        Context c = parent.getContext();
        if (row.media.isAlbum()) {
            Button save = Ui.button(c, "保存所选", true, () -> {});
            var picker = new MediaPicker.Album(c, row.media, 3, ink, row.selection, null);
            picker.onSelectionChanged(() -> {
                row.selection = picker.selection();
                UiMotion.enabled(save,row.selection.length > 0,.5f);
            });
            UiMotion.enabled(save,row.selection.length > 0,.5f);
            save.setOnClickListener(v -> {
                int[] selection = picker.selection();
                if (selection.length != 0) app.batch.save(row, 0, selection);
                else android.widget.Toast.makeText(c, "请至少选择一项", android.widget.Toast.LENGTH_SHORT).show();
            });
            parent.addView(picker);
            parent.addView(save);
        } else if (!row.media.variants().isEmpty()) {
            if (!row.media.qualityNotice().isEmpty())
                parent.addView(Ui.text(c, row.media.qualityNotice(), 12, ink));
            if (row.media.needsBiliLogin()) addLogin(parent, row, "登录");
            var picker = new MediaPicker.Video(c, row.media, row.variant < 0 ? app.closestVariant(row.media) : row.variant,
                    index -> app.batch.save(row,index,null));
            picker.onSelectionChanged(() -> row.variant = picker.selected());
            parent.addView(picker);
        }
        if (row.mode != BatchDownloads.Mode.MANUAL || app.batch.pending()>1)
            parent.addView(Ui.button(c, row.media.isAlbum() ? "取消" : "跳过", false, () -> app.batch.skip(row)));
    }

    private static void addLogin(LinearLayout parent, BatchDownloads.Row row, String reason) {
        if (!reason.contains("登录") && !reason.contains("验证") && !reason.contains("受限")) return;
        Context c = parent.getContext();
        String platform = row.input.platform();
        boolean overlay = c instanceof OverlayService;
        addAction(parent, "bili".equals(platform) ? "登录账号" : "登录 / 验证" + LoginSessions.name(platform), () ->
                c.startActivity(LoginActivity.intent(c, platform, overlay, row.input.url())
                        .putExtra(LoginActivity.RETRY_TASK, true)
                        .addFlags(overlay ? Intent.FLAG_ACTIVITY_NEW_TASK : 0)));
    }

    private static void addTransfer(LinearLayout parent, PocketApp app, DownloadTask task, int ink) {
        Context c = parent.getContext();
        parent.setTransitionName("transfer:" + task.id);
        parent.setTag(task.id + ":card");
        parent.setTag(R.id.transfer_task,task);
        parent.setClipChildren(false);
        parent.setClipToPadding(false);
        var row = Ui.row(c);
        row.setClipChildren(false);
        var status = Ui.column(c);
        var info = new LinearLayout.LayoutParams(0,-2,1);
        info.setMarginEnd(Ui.dp(c,12));
        row.addView(status,info);
        var line = Ui.text(c, "", 12, MediaPicker.muted(ink));
        line.setTag(task.id + ":text");
        status.addView(line);
        Ui.gap(status, 8);
        var progress = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setTag(task.id + ":bar");
        Ui.styleDownloadProgress(progress);
        status.addView(progress, new LinearLayout.LayoutParams(-1, Ui.dp(c, 4)));
        var cancel = Ui.iconAction(c, R.drawable.ic_close, "取消下载", () -> c.startService(
                new Intent(c, DownloadService.class).setAction("cancel").putExtra("task", task.id)));
        var pause = Ui.iconAction(c, 0, "暂停下载", () -> app.togglePause(task));
        pause.setImageDrawable(new TransferMotion.Glyph(c,task.paused));
        pause.setTag(task.id + ":pause");
        var controls = Ui.pairedActions(cancel,pause);
        controls.setTag(TransferMotion.tag(task.media));
        controls.setBackground(Ui.outline(Ui.cardColor(c),Ui.line(c),24,c));
        var slot = new android.widget.FrameLayout(c);
        slot.setClipChildren(false);
        slot.addView(controls,new android.widget.FrameLayout.LayoutParams(-1,-1,android.view.Gravity.RIGHT|android.view.Gravity.CENTER_VERTICAL));
        row.addView(slot,Ui.dp(c,88),Ui.dp(c,48));
        parent.addView(row,-1,-2);
    }

    static void update(View root, PocketApp app) {
        for (var task : app.downloads.values()) {
            TextView line = root.findViewWithTag(task.id + ":text");
            if (line == null) continue;
            String status = line.getContext() instanceof OverlayService ? task.overlayStatus()
                    : task.paused ? "已暂停" : (task.progress < 0 ? "" : task.progress + "% · ") + task.message;
            if (!status.contentEquals(line.getText())) line.setText(status);
            ProgressBar bar = root.findViewWithTag(task.id + ":bar");
            bar.setIndeterminate(!task.paused && task.progress < 0);
            UiMotion.progress(bar,task.progress);
            ImageView pause = root.findViewWithTag(task.id + ":pause");
            String action = task.paused ? "继续下载" : "暂停下载";
            if (!action.contentEquals(pause.getContentDescription())) {
                ((TransferMotion.Glyph)pause.getDrawable()).paused(task.paused);
                pause.setContentDescription(action);
                pause.setTooltipText(action);
            }
            UiMotion.enabled(pause,!task.writing,.4f);
        }
    }

    static String key(PocketApp app) {
        var result = new StringBuilder().append(app.batch.resolvingPaused());
        for (var row : app.batch.rows()) {
            result.append('|').append(row.input.key()).append(':').append(row.state)
                    .append(':').append(row.message)
                    .append(':').append(row.media == null ? "" : row.media.key())
                    .append(':').append(row.file == null ? "" : row.file);
        }
        for (var task : app.downloads.values()) if (!task.userCancelled) result.append('|').append(task.id);
        return result.toString();
    }

    static String rowKey(BatchDownloads.Row row) {
        return rowKey(row.input, row.state, row.message, row.media, row.file);
    }

    static String rowKey(ShareLink input, BatchDownloads.State state, String message, MediaInfo media, android.net.Uri file) {
        return input.key() + ':' + state + ':' + message + ':'
                + (media == null ? "" : media.key()) + ':' + (file == null ? "" : file);
    }
}
