package com.douyin.pocket;

import android.content.Context;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.GridView;

/** A stationary long press opens the item menu on release. A moving one owns the stroke. */
final class LibraryGrid extends GridView {
    interface Selection extends DragRange.Target {
        boolean enabled(int position);
        void begin();
        void changed();
        void longPress(View cell,int position);
    }

    private final Selection selection;
    private final int slop;
    private boolean touching, consumed;
    private int anchor = INVALID_POSITION, last;
    private float x, y, heldX, heldY;
    private long frame;
    private DragRange range;
    private Runnable deferred;
    private final Runnable scroll = this::scrollFrame;

    LibraryGrid(Context context,Selection selection) {
        super(context);
        this.selection = selection;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setOnItemLongClickListener((parent,cell,i,id) -> {
            if (i < 0 || i >= getCount()) return false;
            if (touching && !consumed && selection.enabled(i)) {
                anchor = i;
                heldX = x;
                heldY = y;
                getParent().requestDisallowInterceptTouchEvent(true);
            } else selection.longPress(cell,i);
            return true;
        });
    }

    private boolean mosaic = true;

    void mosaic(boolean enabled) {
        if (mosaic == enabled) return;
        mosaic = enabled;
        requestLayout();
    }

    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec)-getPaddingLeft()-getPaddingRight();
        // Use the actual viewport after cutouts, system bars and page margins.
        int columns = Math.max(2,Math.round((width+getHorizontalSpacing())/(float)Ui.dp(getContext(),164)));
        setNumColumns(mosaic ? columns : 1);
        super.onMeasure(widthSpec,heightSpec);
    }

    boolean holding() { return anchor != INVALID_POSITION; }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            finish(false);
            touching = true;
            consumed = false;
        }
        x = event.getX();
        y = event.getY();
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            touching = false;
            cancelNative(event);
            finish(true);
        }
        if (holding()) {
            cancelNative(event);
            if (action == MotionEvent.ACTION_CANCEL || anchor >= getCount()) {
                finish(action == MotionEvent.ACTION_CANCEL && anchor < getCount());
            } else if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
                if (range == null && Math.hypot(x-heldX,y-heldY) > slop) {
                    selection.begin();
                    range = new DragRange(selection,anchor);
                    last = INVALID_POSITION;
                }
                if (range != null) {
                    extend();
                    if (action == MotionEvent.ACTION_MOVE && frame == 0) {
                        frame = SystemClock.uptimeMillis();
                        postOnAnimation(scroll);
                    }
                }
                if (action == MotionEvent.ACTION_UP) {
                    int pos = anchor;
                    View cell = getChildAt(pos-getFirstVisiblePosition());
                    // Resolve the item before releasing any queued snapshot.
                    if (range == null && cell != null) selection.longPress(cell,pos);
                    finish(false);
                }
            }
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) touching = false;
        if (consumed) return true;
        return super.onTouchEvent(event);
    }

    private void cancelNative(MotionEvent event) {
        if (consumed) return;
        consumed = true;
        var cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.onTouchEvent(cancel);
        cancel.recycle();
    }

    // Called before list mutations. Positions from an older snapshot must never be reused.
    void endStroke() {
        deferred = null;
        finish(false);
    }

    boolean deferWhileHeld(Runnable update) {
        if (!holding()) return false;
        deferred = update;
        return true;
    }

    private void finish(boolean rollback) {
        if (!holding()) return;
        consumed = true;
        removeCallbacks(scroll);
        frame = 0;
        anchor = INVALID_POSITION;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        if (rollback && range != null) {
            range.cancel();
            selection.changed();
        }
        range = null;
        if (deferred != null) {
            Runnable update = deferred;
            deferred = null;
            update.run();
        }
    }

    private void extend() {
        // Snap across gutters and at the two ends, including a final row with one item.
        int closest = INVALID_POSITION;
        float row = Float.MAX_VALUE, column = Float.MAX_VALUE;
        for (int i=0; i<getChildCount(); i++) {
            View child = getChildAt(i);
            float dx = Math.max(0,Math.max(child.getLeft()-x,x-child.getRight()));
            float dy = Math.max(0,Math.max(child.getTop()-y,y-child.getBottom()));
            if (dy < row || dy == row && dx < column) {
                closest = getFirstVisiblePosition()+i;
                row = dy;
                column = dx;
            }
        }
        if (closest == last || closest < 0 || closest >= getCount()) return;
        last = closest;
        range.move(closest);
        selection.changed();
    }

    private void scrollFrame() {
        if (range == null || getHeight() == 0) { frame = 0; return; }
        long now = SystemClock.uptimeMillis();
        float density = getResources().getDisplayMetrics().density;
        float edge = Math.min(64*density,getHeight()*.2f);
        float bottom = getHeight()-Math.min(64*density,getHeight()*.18f);
        float speed = y < edge ? (y-edge)/edge : y > bottom-edge ? (y-bottom+edge)/edge : 0;
        speed = Math.max(-1,Math.min(1,speed));
        if (speed == 0 || !canScrollVertically(speed < 0 ? -1 : 1)) {
            frame = 0;
            return;
        }
        float distance = density * Math.min(32,now-frame) * (.10f + .85f*speed*speed);
        scrollListBy((speed < 0 ? -1 : 1)*Math.max(1,Math.round(distance)));
        frame = now;
        extend();
        postOnAnimation(scroll);
    }

    @Override protected void onDetachedFromWindow() {
        endStroke();
        super.onDetachedFromWindow();
    }
}
