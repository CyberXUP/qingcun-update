package com.douyin.pocket;

import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/** On wide windows, search and selection share a slot beside the tabs, outside the grid. */
final class LibraryControls {
    private final FrameLayout slot;
    private final boolean inline;

    LibraryControls(LinearLayout root, LinearLayout tabs, FrameLayout area, int tabHeight) {
        var c = root.getContext();
        inline = Ui.wide(c);
        if (!inline) {
            root.addView(tabs,-1,Ui.dp(c,tabHeight));
            // Floating controls may cast beyond their bounds. Keep the grid in a clipped sibling.
            slot = new FrameLayout(c);
            slot.setClipChildren(false);
            slot.setClickable(false);
            area.addView(slot,-1,-1);
            return;
        }
        slot = new FrameLayout(c);
        slot.setClipChildren(false);
        var row = new LinearLayout(c) {
            @Override protected void onMeasure(int width,int height) {
                int available = MeasureSpec.getSize(width);
                // Leave space for the platform names and the folder picker, even in split screen.
                slot.getLayoutParams().width = Math.max(Ui.dp(c,172),Math.min(Ui.dp(c,320),
                        Math.min(available-Ui.dp(c,304),Math.round(available*.38f))));
                super.onMeasure(width,height);
            }
        };
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        row.addView(tabs,new LinearLayout.LayoutParams(0,-1,1));
        var controls = new LinearLayout.LayoutParams(0,Ui.dp(c,48));
        controls.setMarginStart(Ui.dp(c,16));
        row.addView(slot,controls);
        root.addView(row,-1,Ui.dp(c,Ui.shortWindow(c) ? 66 : 78));
    }

    void add(View view, int side) {
        var c = view.getContext();
        var lp = new FrameLayout.LayoutParams(-1,Ui.dp(c,48),Gravity.BOTTOM);
        if (!inline) lp.setMargins(Ui.dp(c,side),0,Ui.dp(c,side),Ui.dp(c,28));
        if (!inline) slot.bringToFront();
        slot.addView(view,lp);
    }
}
