package com.douyin.pocket;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.window.OnBackInvokedCallback;

/** A lightweight drawer above the home surface. The current download list stays in place. */
final class HomeDrawer extends FrameLayout {
    private final Activity host;
    private final LinearLayout panel;
    private final View shade;
    private final OnBackInvokedCallback back = () -> close(null);
    private final PathInterpolator ease = new PathInterpolator(.2f,.8f,.2f,1f);
    private boolean closing, registered;

    HomeDrawer(Activity host, Runnable recent, Runnable favorites, Runnable settings) {
        super(host);
        this.host = host;
        shade = new View(host);
        shade.setBackgroundColor(0x44000000);
        shade.setAlpha(0);
        shade.setContentDescription("收起侧边栏");
        shade.setOnClickListener(v -> close(null));
        addView(shade,-1,-1);
        panel = Ui.column(host);
        panel.setClickable(true);
        panel.setBackgroundColor(Ui.bg(host));
        panel.setElevation(dp(12));
        Ui.insets(host,panel,12,0);
        panel.setAccessibilityPaneTitle("侧边栏");
        var header = Ui.row(host);
        header.addView(Ui.heading(host,"轻存",21),new LinearLayout.LayoutParams(0,-2,1));
        header.setPadding(dp(12),0,0,0);
        header.addView(Ui.iconAction(host,R.drawable.ic_close,"关闭",() -> close(null)));
        panel.addView(header,-1,dp(48));
        Ui.gap(panel,18);
        item(R.drawable.ic_download,"下载任务",null);
        item(R.drawable.ic_history,"最近保存",recent);
        item(R.drawable.ic_bookmark,"收藏夹",favorites);
        panel.addView(new View(host),new LinearLayout.LayoutParams(-1,0,1));
        item(R.drawable.ic_settings,"设置",settings);
    }

    private int dp(int n) { return Ui.dp(host,n); }

    private void item(int icon,String text,Runnable action) {
        var row = Ui.row(host);
        row.setPadding(dp(14),0,dp(12),0);
        var glyph = new ImageView(host);
        glyph.setImageResource(icon);
        glyph.setColorFilter(Ui.ink(host));
        row.addView(glyph,dp(22),dp(22));
        var label = Ui.heading(host,text,16);
        label.setPadding(dp(15),0,0,0);
        row.addView(label);
        row.setFocusable(true);
        row.setOnClickListener(v -> close(action));
        row.setBackground(Ui.shape(action == null ? Ui.soft(host) : 0,25,host));
        UiMotion.press(row,.97f);
        panel.addView(row,-1,dp(50));
        Ui.gap(panel,4);
    }

    void open(FrameLayout stage) {
        int width = Math.min(dp(328),Math.round(stage.getWidth()*.82f));
        panel.setTranslationX(-width);
        addView(panel,new LayoutParams(width,-1,Gravity.LEFT));
        stage.addView(this,-1,-1);
        requestApplyInsets();
        registered = true;
        host.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY,back);
        shade.animate().alpha(1).setDuration(210).start();
        panel.animate().translationX(0).setDuration(275).setInterpolator(ease).start();
    }

    private void close(Runnable after) {
        if (closing) return;
        closing = true;
        shade.animate().alpha(0).setDuration(180).start();
        panel.animate().translationX(-panel.getWidth()).setDuration(210).setInterpolator(ease)
                .withEndAction(() -> {
                    if (getParent() == null) return;
                    dismiss();
                    if (after != null && !host.isFinishing() && !host.isDestroyed()) after.run();
                }).start();
    }

    void dismiss() {
        panel.animate().cancel();
        shade.animate().cancel();
        if (registered) host.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
        registered = false;
        if (getParent() instanceof FrameLayout stage) stage.removeView(this);
    }
}
