package com.douyin.pocket;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;

/** A short-lived, touch-through surface so the wave can travel beyond the ball's hit box. */
final class LaunchRipple extends View {
    private static final int TRAVEL_MS = 1040, ECHO_MS = 260;
    private final WindowManager windows;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF source = new RectF();
    private final RectF crest = new RectF();
    private final float dp;
    private View anchor;
    private int ballDp;
    private float corner, travel, elapsed;
    private ValueAnimator animation;
    private final Runnable attachWave = this::attachWave;

    LaunchRipple(Context context, WindowManager windows) {
        super(context);
        this.windows = windows;
        dp = getResources().getDisplayMetrics().density;
        paint.setStyle(Paint.Style.STROKE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void play(View target, int ballDp, boolean restoring) {
        anchor = target;
        this.ballDp = ballDp;
        // Wait for layout and let a tucked handle regain its circular outline.
        target.postDelayed(attachWave, restoring ? 300 : 90);
    }

    private void attachWave() {
        if (anchor == null || !anchor.isShown() || !anchor.isLaidOut()) return;
        int[] pos = new int[2];
        anchor.getLocationOnScreen(pos);
        source.set(pos[0], pos[1], pos[0] + anchor.getWidth(), pos[1] + anchor.getHeight());
        if (ballDp > 0) {
            corner = ballDp * dp * .48f;
            source.inset(source.width() / 2f - corner, source.height() / 2f - corner);
            travel = 74 * dp;
        } else {
            corner = OverlayAppearance.CORNER * dp;
            travel = 40 * dp;
        }
        var bounds = windows.getCurrentWindowMetrics().getBounds();
        int pad = (int) Math.ceil(travel + 9 * dp);
        int x = Math.max(0, (int) source.left - pad);
        int y = Math.max(0, (int) source.top - pad);
        int width = Math.min(bounds.width(), (int) source.right + pad) - x;
        int height = Math.min(bounds.height(), (int) source.bottom + pad) - y;
        if (width <= 0 || height <= 0) return;
        source.offset(-x, -y);
        var lp = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        // source is relative to this clipped window. Place its origin at the same screen offset.
        lp.x = x;
        lp.y = y;
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.alpha = .78f;
        lp.setTitle("Qingcun Launch Ripple");
        try {
            windows.addView(this, lp);
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException | SecurityException e) {
            return;
        }
        animation = ValueAnimator.ofFloat(0, TRAVEL_MS + ECHO_MS);
        animation.setDuration(TRAVEL_MS + ECHO_MS);
        animation.setInterpolator(new LinearInterpolator());
        animation.addUpdateListener(a -> {
            elapsed = (float) a.getAnimatedValue();
            invalidate();
        });
        animation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) { stop(); }
        });
        animation.start();
    }

    void stop() {
        if (anchor != null) anchor.removeCallbacks(attachWave);
        anchor = null;
        if (animation != null) {
            animation.removeAllListeners();
            animation.cancel();
            animation = null;
        }
        if (getParent() != null) {
            try { windows.removeView(this); } catch (IllegalArgumentException ignored) { }
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        wave(canvas, elapsed / TRAVEL_MS, 1f);
        wave(canvas, (elapsed - ECHO_MS) / TRAVEL_MS, .72f);
    }

    private void wave(Canvas canvas, float t, float strength) {
        if (t <= 0 || t >= 1) return;
        float remaining = 1 - t;
        float distance = dp * 2 + travel * (1 - remaining * remaining);
        float fade = strength * Math.min(1, t / .09f) * remaining * (1 + .65f * t);
        // A narrow specular edge, shaded lip and soft trailing wash stay legible on light and dark.
        stroke(canvas, distance, 8f, 0xff18212c, fade * .09f);
        stroke(canvas, distance - 1.8f * dp, 4.6f, 0xffffffff, fade * .22f);
        stroke(canvas, distance + dp, 1.5f, 0xff18212c, fade * .46f);
        stroke(canvas, distance, 1.85f - t, 0xffffffff, fade);
    }

    private void stroke(Canvas canvas, float distance, float width, int color, float alpha) {
        crest.set(source);
        crest.inset(-distance, -distance);
        paint.setColor(color);
        paint.setAlpha(Math.round(255 * alpha));
        paint.setStrokeWidth(width * dp);
        canvas.drawRoundRect(crest, corner + distance, corner + distance, paint);
    }
}
