package com.douyin.pocket;

import android.app.AlertDialog;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.provider.Settings;
import android.widget.*;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.VelocityTracker;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

final class AppUpdates {
    static final String AUTO = "auto_updates";
    private static final String LAST = "update_last_success", SKIP = "update_skip";
    private static final long DAY = TimeUnit.DAYS.toMillis(1);
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final MainActivity host;
    private final SharedPreferences prefs;
    private final PackageInfo installed;
    private android.app.Dialog dialog;
    private boolean active, checking, manual, closed;
    private Future<?> transfer;
    private UpdateFeed ready, pending;
    private long attempted;

    AppUpdates(MainActivity host) {
        this.host = host;
        prefs = host.getSharedPreferences("pocket", Context.MODE_PRIVATE);
        try {
            installed = host.getPackageManager().getPackageInfo(host.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
        } catch (PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }
        UpdateProvider.file(host, installed.versionName).delete();
    }

    // The update feed and package verifier use three components, including the patch zero.
    static String displayVersion(String name) {
        return name.endsWith(".0") && name.chars().filter(c -> c == '.').count()==2
                ? name.substring(0,name.length()-2) : name;
    }

    String version() { return displayVersion(installed.versionName); }
    boolean enabled() { return prefs.getBoolean(AUTO, true); }
    void setEnabled(boolean value) {
        prefs.edit().putBoolean(AUTO, value).apply();
        if (value) automatic();
        else if (!manual) pending = null;
    }

    void resume() {
        active = true;
        if (ready != null) {
            UpdateFeed update = ready;
            ready = null;
            if (host.getPackageManager().canRequestPackageInstalls()) install(update);
            else message("未允许安装，已取消本次更新");
        } else automatic();
    }

    void automatic() {
        if (!active || closed || !host.updateWindowReady() || dialog != null) return;
        if (pending != null) {
            UpdateFeed update = pending;
            pending = null;
            offer(update);
            return;
        }
        long now = System.currentTimeMillis();
        long elapsed = now - prefs.getLong(LAST, 0);
        if (enabled() && (elapsed < 0 || elapsed >= DAY) && (now - attempted >= 900000 || now < attempted))
            check(false);
    }

    void check(boolean user) {
        if (closed || dialog != null) return;
        if (user) {
            manual = true;
            message("正在检查更新…");
        }
        if (checking) return;
        checking = true;
        attempted = System.currentTimeMillis();
        worker.execute(() -> {
            try {
                var update = UpdateFeed.latest();
                host.runOnUiThread(() -> checked(update));
            } catch (Exception e) { host.runOnUiThread(() -> checked(null)); }
        });
    }

    private void checked(UpdateFeed update) {
        checking = false;
        boolean requested = manual;
        manual = false;
        if (closed || host.isFinishing() || (!requested && !enabled())) return;
        if (update == null) {
            if (requested && active) failure("未能连接更新服务，请检查网络或稍后重试。", () -> check(true));
            return;
        }
        prefs.edit().putLong(LAST, System.currentTimeMillis()).apply();
        if (update.code() <= installed.getLongVersionCode()) {
            if (requested && active) message("已是最新版本 " + version());
        } else if (requested || prefs.getInt(SKIP, 0) != update.code()) {
            if (active && host.updateWindowReady()) offer(update);
            else pending = update;
        }
    }

    private void show(AlertDialog.Builder builder) {
        var next = builder.create();
        dialog = next;
        next.setOnDismissListener(d -> { if (dialog == next) dialog = null; });
        Ui.showDialog(next);
    }

    private void offer(UpdateFeed update) {
        if (dialog != null) return;
        class UpdateSheet extends android.app.Dialog {
            UpdateDrag drag;
            UpdateSheet() { super(AppUpdates.this.host); }
            @Override public void cancel() {
                if (drag != null && isShowing()) drag.settle(true);
                else super.cancel();
            }
        }
        var sheet = new UpdateSheet();
        dialog = sheet;
        sheet.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        var window = sheet.getWindow();
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setGravity(android.view.Gravity.BOTTOM);
        window.setDimAmount(.4f);
        window.setWindowAnimations(0);
        var panel = Ui.column(host);
        var scroll = new ScrollView(host);
        var surface = Ui.shape(Ui.cardColor(host),0,host);
        float r = Ui.dp(host,28);
        surface.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});
        panel.setBackground(surface);
        panel.setClipToOutline(true);
        var content = Ui.column(host);
        int pad = Ui.dp(host,20);
        content.setPadding(pad,0,pad,pad);
        var grip = new FrameLayout(host);
        var handle = new View(host);
        handle.setBackground(Ui.shape(Ui.line(host),2,host));
        grip.addView(handle,new FrameLayout.LayoutParams(Ui.dp(host,34),Ui.dp(host,4),android.view.Gravity.CENTER));
        panel.addView(grip,-1,Ui.dp(host,48));
        grip.setContentDescription("下拉关闭更新提醒");
        var drag = new UpdateDrag(panel,sheet);
        sheet.drag = drag;
        grip.setOnTouchListener(drag);
        grip.setOnClickListener(v -> drag.settle(true));
        content.addView(Ui.heading(host,"发现新版本 " + displayVersion(update.version()),22));
        Ui.gap(content,4);
        String summary = String.format(Locale.CHINA,"当前版本 %s  ·  %.1f MB",version(),update.size()/1000000.0);
        content.addView(Ui.text(host,summary,13,Ui.muted(host)));
        Ui.gap(content,20);
        content.addView(Ui.text(host,update.notes(),15,Ui.ink(host)));
        Ui.gap(content,12);
        content.addView(Ui.text(host,"下载完成后，请按系统提示确认安装。",13,Ui.muted(host)));
        Ui.gap(content,14);
        content.addView(Ui.pageButton(host,"立即更新",true,() -> {
            if (dialog != sheet || closed) return;
            drag.settle(true,() -> {
                if (closed || host.isFinishing() || host.isDestroyed()) return;
                if (dialog == sheet) dialog = null;
                if (active) download(update);
                else pending = update;
            });
        }));
        content.addView(Ui.pageButton(host,"稍后提醒",false,() -> drag.settle(true)));
        var skip = Ui.button(host,"忽略此版本",false,() -> {
            prefs.edit().putInt(SKIP,update.code()).apply();
            drag.settle(true);
        });
        skip.setBackground(null);
        skip.setTextSize(14);
        skip.setMinimumHeight(Ui.dp(host,48));
        skip.setTextColor(Ui.muted(host));
        content.addView(skip);
        scroll.addView(content);
        panel.addView(scroll,new LinearLayout.LayoutParams(-1,-2));
        sheet.setContentView(panel);
        sheet.setCanceledOnTouchOutside(true);
        sheet.setOnDismissListener(d -> {
            drag.clear();
            if (dialog == sheet) dialog = null;
        });
        sheet.show();
        window.setLayout(-1,-2);
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            panel.setTranslationY(host.getResources().getDisplayMetrics().heightPixels);
            panel.addOnLayoutChangeListener(new android.view.View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(android.view.View v,int l,int t,int right,int bottom,
                        int oldL,int oldT,int oldR,int oldB) {
                    v.removeOnLayoutChangeListener(this);
                    v.setTranslationY(v.getHeight());
                    v.animate().translationY(0).setDuration(300)
                            .setInterpolator(new android.view.animation.PathInterpolator(.18f,.78f,.22f,1f)).start();
                }
            });
        }
    }

    /** The handle stays fixed above the scrollable release notes. */
    private static final class UpdateDrag implements View.OnTouchListener {
        private final View panel;
        private final android.app.Dialog sheet;
        private final int slop, fling;
        private VelocityTracker tracker;
        private float downY, start;
        private boolean moved, closing;

        UpdateDrag(View panel, android.app.Dialog sheet) {
            this.panel = panel;
            this.sheet = sheet;
            var config = ViewConfiguration.get(panel.getContext());
            slop = config.getScaledTouchSlop();
            fling = Math.max(config.getScaledMinimumFlingVelocity(),Ui.dp(panel.getContext(),850));
        }

        void clear() {
            panel.animate().cancel();
            if (tracker != null) {
                tracker.recycle();
                tracker = null;
            }
        }

        @Override public boolean onTouch(View grip, MotionEvent event) {
            if (closing) return true;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                clear();
                downY = event.getRawY();
                start = panel.getTranslationY();
                moved = false;
                tracker = VelocityTracker.obtain();
            }
            if (tracker == null) return true;
            if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
                settle(false);
                return true;
            }
            // Track screen coordinates because the handle moves with the finger.
            MotionEvent sample = MotionEvent.obtain(event);
            sample.offsetLocation(0,event.getRawY()-event.getY());
            tracker.addMovement(sample);
            sample.recycle();
            float delta = event.getRawY()-downY;
            moved |= Math.abs(delta)>slop;
            if (moved) panel.setTranslationY(Math.max(0f,Math.min(panel.getHeight(),start+delta)));
            if (action == MotionEvent.ACTION_UP) {
                tracker.computeCurrentVelocity(1000);
                float speed = tracker.getYVelocity();
                float distance = panel.getTranslationY();
                boolean far = distance >= panel.getHeight()*.30f && speed > -fling;
                boolean fast = delta > slop && speed >= fling;
                settle(moved && (far || fast));
            }
            return true;
        }

        void settle(boolean dismiss) { settle(dismiss,null); }

        void settle(boolean dismiss, Runnable afterClose) {
            if (closing) return;
            clear();
            closing = dismiss;
            Runnable finish = () -> {
                if (!dismiss || !sheet.isShowing()) return;
                sheet.dismiss();
                if (afterClose != null) afterClose.run();
            };
            if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
                if (dismiss) finish.run();
                else panel.setTranslationY(0);
                return;
            }
            panel.animate().translationY(dismiss ? panel.getHeight() : 0)
                    .setDuration(dismiss ? 210 : 260)
                    .setInterpolator(new android.view.animation.PathInterpolator(.2f,.82f,.25f,1f))
                    .withEndAction(finish)
                    .start();
        }
    }

    private void download(UpdateFeed update) {
        var layout = Ui.column(host);
        int pad = Ui.dp(host, 24);
        layout.setPadding(pad, pad, pad, 0);
        var bar = new ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        Ui.styleDownloadProgress(bar);
        var label = Ui.text(host, "正在连接 GitHub…", 14, Ui.muted(host));
        layout.addView(bar,-1,Ui.dp(host,4));
        layout.addView(label);
        show(new AlertDialog.Builder(host).setTitle("正在下载 " + displayVersion(update.version())).setView(layout)
                .setCancelable(false).setNegativeButton("取消", null));
        var progress = (AlertDialog)dialog;
        progress.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            if (dialog != progress) return;
            v.setEnabled(false);
            if (transfer != null) transfer.cancel(true);
            transfer = null;
            progress.getWindow().setWindowAnimations(0);
            var decor = progress.getWindow().getDecorView();
            if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
                progress.dismiss();
                return;
            }
            decor.animate().alpha(0f).scaleX(.96f).scaleY(.96f).translationY(Ui.dp(host,12))
                    .setDuration(260).setInterpolator(new android.view.animation.PathInterpolator(.33f,0,.3f,1))
                    .withEndAction(() -> { if (progress.isShowing()) progress.dismiss(); }).start();
        });
        transfer = worker.submit(() -> {
            File partial = null;
            try {
                partial = File.createTempFile("upgrade-", ".apk", host.getCacheDir());
                update.download(partial, percent -> host.runOnUiThread(() -> {
                    if (dialog != progress || closed || transfer == null) return;
                    UiMotion.progress(bar,percent);
                    label.setText(percent == 100 ? "正在核验安装包…" : percent + "%");
                }));
                PackageInfo incoming = host.getPackageManager().getPackageArchiveInfo(
                        partial.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
                if (incoming == null || !installed.packageName.equals(incoming.packageName)
                        || incoming.getLongVersionCode() != update.code() || !update.version().equals(incoming.versionName)
                        || incoming.getLongVersionCode() <= installed.getLongVersionCode()
                        || incoming.signingInfo == null || installed.signingInfo == null
                        || !Arrays.equals(incoming.signingInfo.getApkContentsSigners(), installed.signingInfo.getApkContentsSigners()))
                    throw new SecurityException();
                if (Thread.currentThread().isInterrupted()) return;
                if (!partial.renameTo(UpdateProvider.file(host, update.version()))) throw new IOException();
                host.runOnUiThread(() -> complete(progress, update, null));
            } catch (Exception e) {
                host.runOnUiThread(() -> complete(progress, update, e));
            } finally { if (partial != null) partial.delete(); }
        });
    }

    private void complete(android.app.Dialog progress, UpdateFeed update, Exception error) {
        if (closed || host.isFinishing() || dialog != progress || transfer == null) return;
        transfer = null;
        progress.dismiss();
        dialog = null;
        if (!active) { pending = update; return; }
        if (error != null) {
            failure(error instanceof SecurityException ? "安装包校验失败，已阻止安装。" : "下载失败，请检查网络和剩余存储空间。",
                    () -> download(update));
        } else if (host.getPackageManager().canRequestPackageInstalls()) install(update);
        else show(new AlertDialog.Builder(host).setTitle("允许轻存安装更新")
                .setMessage("安装包已通过校验。请在系统设置中允许此来源，然后返回轻存确认安装。")
                .setNegativeButton("取消", null).setPositiveButton("去设置", (d,w) -> {
                    ready = update;
                    try {
                        host.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + host.getPackageName())));
                    } catch (RuntimeException e) { ready = null; message("请在系统设置中允许轻存安装应用"); }
                }));
    }

    private void install(UpdateFeed update) {
        try {
            host.startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(UpdateProvider.uri(host, update.version()), UpdateProvider.APK)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (RuntimeException e) { failure("无法打开系统安装程序，可前往发布页手动下载。", () -> download(update)); }
    }

    private void failure(String reason, Runnable retry) {
        show(new AlertDialog.Builder(host).setTitle("轻存更新").setMessage(reason)
                .setNegativeButton("取消", null).setPositiveButton("重试", (d,w) -> {
                    dialog = null;
                    retry.run();
                }).setNeutralButton("发布页", (d,w) -> {
                    try { host.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(UpdateFeed.RELEASES + "latest"))); }
                    catch (RuntimeException e) { message("未找到可用浏览器"); }
                }));
    }

    private void message(String text) { Toast.makeText(host, text, Toast.LENGTH_SHORT).show(); }
    void pause() { active = false; }
    void close() {
        closed = true;
        worker.shutdownNow();
        if (dialog != null) dialog.dismiss();
    }
}
