package com.douyin.pocket;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.PathInterpolator;

/** Covers the empty image and caption, below the independent selection and download controls. */
final class FavoriteSkeleton extends View implements FavoriteCovers.Loading {
    private static final int DELAY = 110, SWEEP = 1650, REVEAL = 360;
    private static final int MAX_WAIT = 12000;
    private static final PathInterpolator EASE = new PathInterpolator(1f/3f,0f,2f/3f,1f);
    private final Paint light = new Paint(Paint.DITHER_FLAG);
    private final Matrix position = new Matrix();
    private final int peak;
    private long started;
    private boolean waiting;
    private final Runnable timeout = () -> finish(true);

    FavoriteSkeleton(Context context) {
        super(context);
        boolean dark = Ui.dark(context);
        peak = dark ? 0x19ffffff : 0xc4ffffff;
        setBackgroundColor(dark ? 0xff29292b : 0xffebebed);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(INVISIBLE);
    }

    @Override public void begin(boolean sameWork) {
        if (sameWork && waiting) return;
        animate().cancel();
        started = SystemClock.uptimeMillis();
        waiting = true;
        setAlpha(1f);
        setVisibility(VISIBLE);
        if (isAttachedToWindow()) schedule();
    }

    private void schedule() {
        // Disk-only rows may have no usable URL until the next successful sync.
        removeCallbacks(timeout);
        postDelayed(timeout,Math.max(0,started + MAX_WAIT - SystemClock.uptimeMillis()));
        invalidate();
    }

    @Override public void finish(boolean reveal) {
        // A metadata refresh may bind the same image again during its reveal.
        if (reveal && !waiting) return;
        removeCallbacks(timeout);
        animate().cancel();
        boolean fade = reveal && SystemClock.uptimeMillis()-started >= DELAY && UiMotion.canAnimate(this);
        waiting = false;
        if (fade) {
            animate().alpha(0f).setDuration(REVEAL).setInterpolator(EASE)
                    .withEndAction(() -> setVisibility(INVISIBLE)).start();
        } else setVisibility(INVISIBLE);
    }

    @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight) {
        if (width<=0) return;
        light.setShader(new LinearGradient(0,0,width*.88f,width*.176f,
                new int[]{0x00ffffff,peak,0x00ffffff},null,Shader.TileMode.CLAMP));
    }

    @Override protected void onDraw(Canvas canvas) {
        // Keep the moving highlight underneath the same alpha fade as the gray surface.
        if (getVisibility()!=VISIBLE || !isShown() || !ValueAnimator.areAnimatorsEnabled()) return;
        long now = SystemClock.uptimeMillis();
        long delay = started + DELAY - now;
        if (delay>0) {
            postInvalidateDelayed(delay);
            return;
        }
        View tile = this;
        while (tile.getParent() instanceof View parent && !(parent instanceof LibraryGrid)) tile = parent;
        if (!(tile.getParent() instanceof LibraryGrid grid)) return;
        // All tiles use the same clock and grid coordinates. No repeating per-tile animators.
        float phase = (now % SWEEP)/(float)SWEEP;
        float span = grid.getNumColumns() == 1 ? getWidth() : grid.getWidth();
        float x = phase*(span+getWidth()*1.16f) - getWidth() - tile.getLeft();
        position.setTranslate(x,0);
        light.getShader().setLocalMatrix(position);
        canvas.drawRect(0,0,getWidth(),getHeight(),light);
        postInvalidateOnAnimation();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (waiting) schedule();
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(timeout);
        animate().cancel();
        if (!waiting) setVisibility(INVISIBLE);
        super.onDetachedFromWindow();
    }
}
