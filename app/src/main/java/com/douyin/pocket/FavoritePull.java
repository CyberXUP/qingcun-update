package com.douyin.pocket;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import java.util.function.BooleanSupplier;

/** A clipped refresh header. Only the content below it moves, never the tabs or search bar. */
final class FavoritePull extends FrameLayout {
    private final LibraryGrid grid;
    private final View message;
    private final BooleanSupplier enabled;
    private final Runnable refresh;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int slop;
    private final float density;
    private final ValueAnimator settle = new ValueAnimator();
    private boolean tracking, dragging, refreshing;
    private float x, y, offset, progress, startOffset, rotation;
    private long started;

    FavoritePull(LibraryGrid grid,View message,BooleanSupplier enabled,Runnable refresh) {
        super(grid.getContext());
        this.grid = grid;
        this.message = message;
        this.enabled = enabled;
        this.refresh = refresh;
        addView(grid,-1,-1);
        addView(message,-1,-1);
        slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        density = getResources().getDisplayMetrics().density;
        ink.setColor(Ui.ink(getContext()));
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeWidth(2.3f*density);
        setWillNotDraw(false);
        settle.addUpdateListener(a -> shift((float)a.getAnimatedValue()));
    }

    private void shift(float distance) {
        offset = Math.max(0,distance);
        grid.setTranslationY(offset);
        message.setTranslationY(offset);
        if (!refreshing) progress = Math.min(1,offset/(56*density));
        if (offset == 0) rotation = 0;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (offset <= 0) return;
        float visibility = Math.min(1,offset/(36*density));
        float r = 10*density*visibility;
        float cx = getWidth()*.5f, cy = offset*.5f;
        if (refreshing && ValueAnimator.areAnimatorsEnabled()) {
            rotation = (SystemClock.uptimeMillis()-started)%820 * (360f/820);
            postInvalidateOnAnimation();
        }
        float angle = -90 + progress*140 + rotation;
        ink.setAlpha(Math.round(255*visibility));
        int saved = canvas.save();
        canvas.clipRect(0,0,getWidth(),offset);
        canvas.drawArc(cx-r,cy-r,cx+r,cy+r,angle,22+268*progress,false,ink);
        canvas.restoreToCount(saved);
    }

    private void settle(float target) {
        settle.cancel();
        if (!UiMotion.canAnimate(this) || offset == target) { shift(target); return; }
        settle.setFloatValues(offset,target);
        settle.setDuration(target == 0 ? 270 : 330);
        settle.setInterpolator(new PathInterpolator(.22f,.78f,.26f,target == 0 ? 1 : 1.12f));
        settle.start();
    }

    boolean refreshing() { return refreshing; }

    void start() {
        if (refreshing) return;
        refreshing = true;
        progress = 1;
        started = SystemClock.uptimeMillis();
        settle(48*density);
    }

    void finish() {
        if (!refreshing) return;
        // Keep the last drawn angle during collapse, even halfway through a turn.
        rotation += (progress - Math.min(1,offset/(56*density)))*140;
        refreshing = false;
        settle(0);
    }

    void reset() {
        settle.cancel();
        if (dragging && getParent()!=null) getParent().requestDisallowInterceptTouchEvent(false);
        tracking = dragging = refreshing = false;
        shift(0);
    }

    // AbsListView disallows interception once it starts scrolling. Observe the whole
    // stream so reaching the top mid-drag still works. Hand off with exactly one cancel.
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            tracking = !refreshing && enabled.getAsBoolean();
            dragging = false;
            x = event.getX();
            y = event.getY();
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN || grid.holding() || !enabled.getAsBoolean()
                || refreshing) tracking = false;
        if (tracking && (action == MotionEvent.ACTION_MOVE || dragging && action == MotionEvent.ACTION_UP)) {
            float dx = event.getX()-x, dy = event.getY()-y;
            if (!dragging) {
                if (grid.canScrollVertically(-1) || dy < 0) {
                    x = event.getX();
                    y = event.getY();
                } else if (Math.abs(dx) > Math.max(slop,dy)) tracking = false;
                else if (dy > slop) {
                    var cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                    dragging = true;
                    settle.cancel();
                    startOffset = offset;
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
            }
            if (dragging) {
                float travel = (dy-slop)/density;
                shift((float)(96*density - (96*density-startOffset)*Math.exp(-travel/134)));
            }
        }
        if (dragging) {
            if (!tracking || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                boolean commit = tracking && action == MotionEvent.ACTION_UP && progress >= 1;
                dragging = tracking = false;
                if (getParent()!=null) getParent().requestDisallowInterceptTouchEvent(false);
                if (commit) refresh.run();
                else if (!refreshing) settle(0);
            }
            return true;
        }
        boolean handled = super.dispatchTouchEvent(event);
        return handled || tracking;
    }
}
