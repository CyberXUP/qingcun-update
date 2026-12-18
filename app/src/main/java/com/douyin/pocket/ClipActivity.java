package com.douyin.pocket;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** Receives Android shares and shows their progress when the floating control is off. */
public final class ClipActivity extends Activity {
    private PocketApp app;
    private LinearLayout body;
    private String sharedUrl;
    private boolean waitingForShareConfirmation;
    private boolean waitingForDouyinChoice;
    private android.app.AlertDialog douyinDialog;
    private MediaInfo shownMedia;
    private String shownState;
    private int selectedQuality;
    private final Runnable refresh = this::render;

    @Override public void onCreate(Bundle saved) {
        if (Ui.dark(this)) setTheme(R.style.PocketDarkSheet);
        super.onCreate(saved);
        app = PocketApp.of(this);
        if (saved == null && acceptShare(getIntent())) return;
        if (saved != null) {
            sharedUrl = saved.getString("shared_url");
            selectedQuality = saved.getInt("selected_quality");
            shownMedia = app.media;
            waitingForShareConfirmation = saved.getBoolean("waiting_share_confirmation");
            waitingForDouyinChoice = saved.getBoolean("waiting_douyin_choice");
        }
        var scroll = new ScrollView(this);
        body = Ui.column(this);
        body.setBackground(Ui.shape(Ui.cardColor(this), Ui.CARD_RADIUS, this));
        int padding = Ui.dp(this, 16);
        body.setPadding(padding, padding, padding, padding);
        scroll.addView(body);
        setContentView(scroll);
        render();
        if (waitingForDouyinChoice) {
            var link = ShareLink.extract(sharedUrl);
            if (DouyinLoginPrompt.shouldShow(app, link)) promptForDouyin(link);
            else {
                waitingForDouyinChoice = false;
                submitShare();
            }
        }
    }

    private boolean acceptShare(Intent intent) {
        if (!Intent.ACTION_SEND.equals(intent.getAction())) return false;
        CharSequence extra = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (extra == null || extra.length() > 100_000) return false;
        String text = extra.toString();
        var shared = ShareLink.extract(text);
        if (shared == null) return false;
        if (MainActivity.needsTutorial(this) && !BiliForwardActivity.available(this, shared)) {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.EXTRA_SHARE_DRAFT_ONLY, true)
                    .putExtra(MainActivity.EXTRA_SHARED_TEXT, text));
            finish();
            return true;
        }
        if (BiliForwardActivity.openIfAvailable(this, shared)) {
            finish();
            return true;
        }
        sharedUrl = shared.url();
        if (app.overlayAllowed()) {
            try {
                startForegroundService(new Intent(this, OverlayService.class)
                        .setAction("share")
                        .putExtra(OverlayService.EXTRA_SHARED_URL, sharedUrl));
                finish();
                return true;
            } catch (RuntimeException ignored) { }
        }
        startActivity(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_SHARED_TEXT, text));
        finish();
        return true;
    }

    private void confirmShare() {
        if (!waitingForShareConfirmation) return;
        waitingForShareConfirmation = false;
        var link = ShareLink.extract(sharedUrl);
        if (BiliForwardActivity.openIfAvailable(this, link)) {
            finish();
        } else if (DouyinLoginPrompt.shouldShow(app, link)) {
            waitingForDouyinChoice = true;
            render();
            promptForDouyin(link);
        } else if (!submitShare()) render();
    }

    private void promptForDouyin(ShareLink link) {
        douyinDialog = DouyinLoginPrompt.show(this, link, true, this::submitShare);
        douyinDialog.setOnDismissListener(dialog -> {
            douyinDialog = null;
            waitingForDouyinChoice = false;
            if (!isDestroyed() && !isFinishing()) render();
        });
    }

    private boolean submitShare() {
        waitingForDouyinChoice = false;
        app.submit(sharedUrl, false);
        var overlay = OverlayService.current;
        if (overlay != null && app.overlayRunning && app.overlayAllowed() && !app.loginActive) {
            overlay.openPanel(false);
            if (overlay.hasPanel()) {
                finish();
                return true;
            }
        }
        return false;
    }

    @Override protected void onResume() {
        super.onResume();
        if (body != null) {
            app.watch(refresh);
            render();
        }
    }

    @Override protected void onPause() {
        app.unwatch(refresh);
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (douyinDialog != null) {
            douyinDialog.setOnDismissListener(null);
            douyinDialog.dismiss();
        }
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString("shared_url", sharedUrl);
        out.putBoolean("waiting_share_confirmation", waitingForShareConfirmation);
        out.putInt("selected_quality", selectedQuality);
        out.putBoolean("waiting_douyin_choice", waitingForDouyinChoice);
        super.onSaveInstanceState(out);
    }

    private void render() {
        if (waitingForShareConfirmation) {
            body.removeAllViews();
            var link = ShareLink.extract(sharedUrl);
            body.addView(Ui.heading(this, "解析分享链接", 20));
            if (link != null) {
                String destination = BiliForwardActivity.available(this, link) ? " · 在原版轻存中继续" : "";
                body.addView(Ui.text(this, link.platformName() + destination, 14, Ui.muted(this)));
            }
            body.addView(Ui.button(this, "解析", true, this::confirmShare));
            body.addView(Ui.button(this, "取消", false, this::finish));
            return;
        }
        boolean active = !waitingForDouyinChoice && sharedUrl != null && sharedUrl.equals(app.inputUrl);
        MediaInfo media = active ? app.media : null;
        boolean busy = active && (app.resolving || app.downloading);
        String error = active ? app.error : "";
        boolean biliLogin = media != null && media.needsBiliLogin();
        boolean savedVideo = media != null && !media.isAlbum() && app.wasSaved(media);
        String status;
        if (sharedUrl == null) status = "请分享有效的抖音、小红书或 B站作品链接。";
        else if (waitingForDouyinChoice) status = "等待选择";
        else if (!active) status = "请到轻存查看任务进度。";
        else if (app.resolving) status = "正在解析作品，可关闭此窗口继续等待。";
        else if (!error.isEmpty()) status = error;
        else if (!app.downloadMessage.isEmpty()) status = app.downloadMessage;
        else status = media == null ? "等待解析" : "解析完成";
        boolean manual = media != null && (media.isAlbum() || media.qualityLimited() || !app.attention.isEmpty() || biliLogin || savedVideo);
        String state = status + '\n' + busy + '\n' + manual + '\n' + app.attention + '\n' + (media != null && media.expired());

        if (media == shownMedia && state.equals(shownState)) return;
        if (media != shownMedia) selectedQuality = 0;
        shownMedia = media;
        shownState = state;
        body.removeAllViews();
        body.addView(Ui.heading(this, "保存分享作品", 20));
        if (media != null) {
            Ui.gap(body, 12);
            body.addView(Ui.heading(this, media.title(), 16));
            body.addView(Ui.text(this, media.platformName() + " · " + media.summary(), 13, Ui.muted(this)));
        }
        Ui.gap(body, 8);
        var progress = Ui.text(this, status, 14, error.isEmpty() ? Ui.muted(this) : Ui.warning(this));
        progress.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(progress);
        if (active && !biliLogin && !app.attention.isEmpty() && !app.attention.equals(status) && (media == null || !app.attention.equals(media.qualityNotice()))) {
            body.addView(Ui.text(this, app.attention, 13, Ui.warning(this)));
        }
        if (!busy && media != null && media.expired()) {
            body.addView(Ui.button(this, "重新解析", true, () -> app.submit(sharedUrl, true)));
        } else if (!busy && error.isEmpty() && manual) {
            showQualityOptions(media);
        }
        if (!busy && !error.isEmpty()) {
            body.addView(Ui.button(this, "打开应用", false, () -> {
                startActivity(new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                finish();
            }));
        }
        body.addView(Ui.button(this, "关闭", false, this::finish));
    }

    private void showQualityOptions(MediaInfo media) {
        if (!media.qualityNotice().isEmpty()) {
            body.addView(Ui.text(this, media.qualityNotice(), 13, Ui.warning(this)));
        }
        if (media.needsBiliLogin()) {
            body.addView(Ui.button(this, "登录账号", true,
                    () -> startActivity(LoginActivity.intent(this, media.platform(), false, sharedUrl))));
        }
        if (media.isAlbum()) {
            var picker = new MediaPicker.Album(this, media, 3, Ui.ink(this),
                    media.images().size() > 1 ? new int[0] : null, null);
            body.addView(picker);
            body.addView(Ui.button(this, "保存所选", true, () -> app.startDownload(0, picker.selection())));
            return;
        }
        if (media.variants().isEmpty()) return;
        body.addView(new MediaPicker.Video(this,media,selectedQuality,index -> {
            selectedQuality = index;
            app.startDownload(index);
        }));
    }
}
