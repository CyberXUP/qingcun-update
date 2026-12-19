package com.douyin.pocket;

import android.app.Activity;
import android.app.Dialog;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

/** Shared menu placement, icon spacing and transition for both libraries. */
final class LibraryMenu {
    private final Activity host;
    private final Dialog owner;
    private final LinearLayout header;
    private PopupWindow popup;

    LibraryMenu(Activity host,Dialog owner,LinearLayout header) {
        this.host = host;
        this.owner = owner;
        this.header = header;
    }

    private int dp(int value) { return Ui.dp(host,value); }
    void close() { if (popup != null) popup.dismiss(); }

    LinearLayout menu() {
        var box = Ui.column(host);
        box.setPadding(0,dp(8),0,dp(8));
        return box;
    }

    TextView option(LinearLayout box,String title,Runnable action) {
        var row = Ui.text(host,title,15,Ui.ink(host));
        row.setPadding(dp(20),dp(12),dp(18),dp(12));
        int icon = title.startsWith("以列表") ? R.drawable.ic_rows : title.startsWith("以网格") ? R.drawable.ic_tiles :
                title.startsWith("筛选") ? R.drawable.ic_filter : title.equals("选择") ? R.drawable.ic_select :
                title.equals("分享") ? R.drawable.ic_share_out : title.startsWith("从最近") ? R.drawable.ic_clear_link :
                (title.equals("重新下载") || title.equals("刷新")) ? R.drawable.ic_refresh :
                title.equals("保存副本") ? R.drawable.ic_export_copy : 0;
        if (icon != 0) {
            var glyph = host.getDrawable(icon).mutate();
            glyph.setTint(title.startsWith("从最近") ? 0xffd43d39 : Ui.ink(host));
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(glyph,null,null,null);
            row.setCompoundDrawablePadding(dp(16));
        }
        UiMotion.press(row,.975f);
        row.setOnClickListener(v -> { popup.dismiss(); action.run(); });
        box.addView(row,-1,-2);
        return row;
    }

    void showMenu(View anchor,LinearLayout box) {

        if (popup != null && popup.isShowing()) popup.dismiss();
        View decor = owner.getWindow().getDecorView();
        var frame = new android.graphics.Rect();
        decor.getWindowVisibleDisplayFrame(frame);
        int[] origin = new int[2], location = new int[2];
        decor.getLocationOnScreen(origin);
        anchor.getLocationOnScreen(location);
        if (!frame.intersect(origin[0],origin[1],origin[0]+decor.getWidth(),origin[1]+decor.getHeight())) return;
        frame.inset(dp(10),dp(10));
        if (frame.isEmpty()) return;
        int width = Math.min(dp(206),frame.width());
        box.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.UNSPECIFIED);
        int height = Math.min(box.getMeasuredHeight(),frame.height());
        int below = location[1] + (anchor.getParent()==header ? 0 : anchor.getHeight()+dp(6));
        int above = location[1] - dp(6) - height;
        boolean up = below + height > frame.bottom && location[1] - frame.top > frame.bottom - below;
        int top = Math.max(frame.top,Math.min(up ? above : below,frame.bottom-height));
        int left = Math.max(frame.left,Math.min(location[0]+anchor.getWidth()-width,frame.right-width));
        var scroll = new ScrollView(host);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(box,-1,-2);
        popup = new PopupWindow(scroll,width,height,true);
        popup.setBackgroundDrawable(Ui.shape(Ui.cardColor(host),22,host));
        popup.setElevation(dp(14));
        popup.setOutsideTouchable(true);
        popup.setAnimationStyle(0);
        popup.setEnterTransition(null);
        popup.setExitTransition(android.animation.ValueAnimator.areAnimatorsEnabled()
                ? new android.transition.Fade().setDuration(120) : null);
        decor.getLocationInWindow(location);
        popup.showAtLocation(decor,Gravity.TOP|Gravity.LEFT,left-origin[0]+location[0],top-origin[1]+location[1]);
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        scroll.setPivotY(up ? height : 0);
        scroll.setScaleY(.85f);
        scroll.setAlpha(0);
        scroll.animate().alpha(1).scaleY(1).setDuration(175).start();
    }

}
