package com.douyin.pocket;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.function.ToIntFunction;

final class AppearanceSettings {
    private AppearanceSettings() {}

    static void add(Activity activity, SettingsUi ui) {
        var body = ui.group(null);
        var preview = new Preview(activity);
        var layout = new LinearLayout.LayoutParams(-1, Ui.dp(activity, 164));
        layout.setMargins(Ui.dp(activity,12), Ui.dp(activity,12), Ui.dp(activity,12), Ui.dp(activity,12));
        body.addView(preview, layout);
        slider(activity, body, preview, "悬浮窗宽度", OverlayAppearance.PANEL_WIDTH, 260, 360, " dp", OverlayAppearance::panelWidth);
        slider(activity, body, preview, "悬浮窗不透明度", OverlayAppearance.PANEL_OPACITY, 20, 85, "%", OverlayAppearance::panelOpacity);
        slider(activity, body, preview, "悬浮球大小", OverlayAppearance.BALL_SIZE,
                OverlayAppearance.MIN_BALL_DP, OverlayAppearance.MAX_BALL_DP, " dp", OverlayAppearance::ballSize);
        slider(activity, body, preview, "悬浮球不透明度", OverlayAppearance.BALL_OPACITY, 20, 100, "%", OverlayAppearance::ballOpacity);
    }

    private static void slider(Activity activity, LinearLayout body, Preview preview, String title,
                               String key, int min, int max, String suffix, ToIntFunction<OverlayAppearance> read) {
        int initial = read.applyAsInt(OverlayAppearance.get(activity));
        var line = Ui.row(activity);
        line.addView(Ui.text(activity,title,16,Ui.ink(activity)),new LinearLayout.LayoutParams(0,-2,1));
        var label = Ui.text(activity,initial+suffix,14,Ui.muted(activity));
        line.addView(label);
        var box = Ui.column(activity);
        box.setPadding(Ui.dp(activity,20),Ui.dp(activity,12),Ui.dp(activity,16),Ui.dp(activity,4));
        box.addView(line);
        // Retain native touch, keyboard and accessibility handling on a 44dp target.
        var seek = new SeekBar(activity) {
            final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private float thumbRadius = 6;
            private android.animation.ValueAnimator radiusAnimation;

            @Override public void setPressed(boolean pressed) {
                if (pressed == isPressed()) return;
                super.setPressed(pressed);
                if (radiusAnimation != null) radiusAnimation.cancel();
                float target = pressed ? 8 : 6;
                if (!UiMotion.canAnimate(this)) {
                    thumbRadius = target;
                    invalidate();
                    return;
                }
                radiusAnimation = android.animation.ValueAnimator.ofFloat(thumbRadius,target);
                radiusAnimation.setDuration(135);
                radiusAnimation.addUpdateListener(a -> {
                    thumbRadius = (float)a.getAnimatedValue();
                    invalidate();
                });
                radiusAnimation.start();
            }
            @Override protected synchronized void onDraw(Canvas canvas) {
                float inset = Ui.dp(activity,9), mid = getHeight()/2f;
                float t = (getProgress()-getMin())/(float)Math.max(1,getMax()-getMin());
                boolean rtl = getLayoutDirection()==View.LAYOUT_DIRECTION_RTL;
                float x = inset+(getWidth()-2*inset)*(rtl ? 1f-t : t);
                paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                paint.setStrokeWidth(Math.max(1,1.5f*getResources().getDisplayMetrics().density));
                paint.setColor(Ui.dark(activity) ? 0xff505053 : 0xffd8d8db);
                canvas.drawLine(inset,mid,getWidth()-inset,mid,paint);
                paint.setColor(Ui.ink(activity));
                canvas.drawLine(rtl ? getWidth()-inset : inset,mid,x,mid,paint);
                canvas.drawCircle(x,mid,thumbRadius*getResources().getDisplayMetrics().density,paint);
            }
        };
        seek.setPadding(Ui.dp(activity,9),0,Ui.dp(activity,9),0);
        seek.setBackground(null);
        seek.setMin(min);
        seek.setMax(max);
        seek.setProgress(initial);
        seek.setContentDescription(title);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean user) {
                label.setText(value+suffix);
                if (user) update(preview, key, value);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        box.addView(seek, new LinearLayout.LayoutParams(-1, Ui.dp(activity, 44)));
        body.addView(box);
    }

    private static void update(Preview preview, String key, int value) {
        OverlayAppearance.preferences(preview.getContext()).edit().putInt(key, value).apply();
        preview.refresh();
    }

    private static final class Preview extends FrameLayout {
        private final LinearLayout panel;
        private final TextView title;
        private final TextView handle;
        private final View ball;
        private OverlayAppearance appearance;

        Preview(Activity activity) {
            super(activity);
            setContentDescription("悬浮窗和悬浮球实时预览");
            var backdrop = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFFA6D4EE, 0xFF689AAB, 0xFF314D72});
            backdrop.setCornerRadius(Ui.dp(activity, 18));
            setBackground(backdrop);
            panel = Ui.column(activity);
            panel.setPadding(Ui.dp(activity, 12), Ui.dp(activity, 9), Ui.dp(activity, 12), Ui.dp(activity, 7));
            title = Ui.heading(activity, "正在保存 · 68%", 13);
            panel.addView(title);
            Ui.gap(panel, 5);
            var progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            Ui.styleDownloadProgress(progress);
            progress.setProgress(68);
            panel.addView(progress, new LinearLayout.LayoutParams(-1, Ui.dp(activity, 4)));
            handle = Ui.text(activity, "⌄", 16, Ui.ink(activity));
            handle.setGravity(Gravity.CENTER);
            panel.addView(handle);
            addView(panel, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            ball = new View(activity) {
                @Override protected void onDraw(Canvas canvas) {
                    appearance.drawBall(canvas, getWidth(), getHeight());
                }
            };
            addView(ball, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.BOTTOM));
            refresh();
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w != oldw) post(this::refresh);
        }

        void refresh() {
            var ctx = getContext();
            appearance = OverlayAppearance.get(ctx);
            appearance.applyPanel(panel);
            title.setTextColor(OverlayAppearance.INK);
            handle.setTextColor(OverlayAppearance.INK);
            var panelLayout = (FrameLayout.LayoutParams) panel.getLayoutParams();
            int sidePadding = Ui.dp(ctx, 18);
            float scale = getWidth() > sidePadding ? Math.min(1f, (getWidth() - sidePadding) / (float) Ui.dp(ctx, 360)) : 1f;
            panelLayout.width = Math.round(Ui.dp(ctx, appearance.panelWidth()) * scale);
            panel.setLayoutParams(panelLayout);
            var ballLayout = (FrameLayout.LayoutParams) ball.getLayoutParams();
            ballLayout.width = ballLayout.height = Math.round(Ui.dp(ctx, appearance.ballSize()) * scale);
            ballLayout.setMarginEnd(Ui.dp(ctx, 13));
            ballLayout.bottomMargin = Ui.dp(ctx, 8);
            ball.setLayoutParams(ballLayout);
            ball.setAlpha(appearance.ballOpacity() / 100f);
            ball.invalidate();
        }
    }
}
