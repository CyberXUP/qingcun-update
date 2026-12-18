package com.douyin.pocket;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.io.IOException;
import java.net.URI;
import java.util.concurrent.CompletableFuture;

/** Expands an explicitly submitted short link, then lets the original installation handle the video. */
public final class BiliForwardActivity extends Activity {
    private static final String ORIGINAL = "com.douyin.pocket";
    private record Result(String url, String error) { }
    private record Lookup(String source, CompletableFuture<Result> result) { }

    private LinearLayout body;
    private Lookup lookup;
    private boolean resumed;

    private static Intent shareIntent() {
        return new Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(ORIGINAL);
    }

    static boolean available(Context context, ShareLink link) {
        return (ORIGINAL + ".coexist").equals(context.getPackageName())
                && link != null && "bili2233.cn".equals(URI.create(link.url()).getHost())
                && shareIntent().resolveActivity(context.getPackageManager()) != null;
    }

    static boolean openIfAvailable(Context context, ShareLink link) {
        if (!available(context, link)) return false;
        var intent = new Intent(context, BiliForwardActivity.class).putExtra(Intent.EXTRA_TEXT, link.url());
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
        return true;
    }

    @Override public void onCreate(Bundle saved) {
        if (Ui.dark(this)) setTheme(R.style.PocketDarkSheet);
        super.onCreate(saved);
        body = Ui.card(this);
        setContentView(body);
        if (getLastNonConfigurationInstance() instanceof Lookup retained) lookup = retained;
        accept(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        accept(intent);
    }

    private void accept(Intent intent) {
        var link = ShareLink.fromUrl(intent.getStringExtra(Intent.EXTRA_TEXT));
        if (link == null || !"bili2233.cn".equals(URI.create(link.url()).getHost())) {
            finish();
            return;
        }
        if (lookup == null || !lookup.source().equals(link.url())) {
            lookup = new Lookup(link.url(), CompletableFuture.supplyAsync(() -> expand(link), PocketApp.of(this).io));
        }
        show("正在展开 B 站分享链接…", false);
        lookup.result().thenRunAsync(this::forwardWhenReady, getMainExecutor());
    }

    private static Result expand(ShareLink link) {
        try {
            var video = ShareLink.fromUrl(HttpAccess.page(link.url()).url());
            if (video != null && "bili".equals(video.platform()) && !video.videoId().isEmpty()) {
                return new Result(video.url(), null);
            }
            return new Result(null, "这条短链接没有跳转到 B 站视频。");
        } catch (IOException | RuntimeException e) {
            return new Result(null, "B 站链接解析失败，请重试。");
        }
    }

    @Override public Object onRetainNonConfigurationInstance() { return lookup; }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        forwardWhenReady();
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    private void forwardWhenReady() {
        if (!resumed || isFinishing() || isDestroyed() || lookup == null) return;
        Result result = lookup.result().getNow(null);
        if (result == null) return;
        if (result.error() != null) {
            show(result.error(), true);
            return;
        }
        Intent share = shareIntent().putExtra(Intent.EXTRA_TEXT, result.url());
        // The original app may have been removed while the request was in flight.
        if (share.resolveActivity(getPackageManager()) == null) share.setClass(this, ClipActivity.class).setPackage(getPackageName());
        try {
            startActivity(share);
            finish();
        } catch (ActivityNotFoundException | SecurityException e) {
            show("暂时无法打开轻存，请重试。", true);
        }
    }

    private void show(String status, boolean retry) {
        if (UiMotion.canAnimate(body))
            android.transition.TransitionManager.beginDelayedTransition(body,new android.transition.Fade().setDuration(165));
        body.removeAllViews();
        body.addView(Ui.heading(this, "在原版轻存中继续", 20));
        body.addView(Ui.text(this, status, 15, retry ? Ui.warning(this) : Ui.muted(this)));
        if (retry) body.addView(Ui.button(this, "重试", true, () -> {
            lookup = null;
            accept(getIntent());
        }));
        body.addView(Ui.button(this, "取消", false, this::finish));
    }
}
