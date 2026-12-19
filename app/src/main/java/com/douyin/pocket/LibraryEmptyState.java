package com.douyin.pocket;

import android.content.Context;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared content between the library tabs and the floating search/selection bar. */
final class LibraryEmptyState extends LinearLayout {
    private final ImageView tile;
    private final TextView title, detail;
    private int icon;

    LibraryEmptyState(Context c) {
        super(c);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        int side = Ui.dp(c,16);
        setPadding(side,0,side,Ui.dp(c,Ui.wide(c) ? 0 : 80));
        tile = new ImageView(c);
        tile.setBackground(Ui.shape(Ui.dark(c) ? 0xff2b2b2d : 0xffe9e9e9,10,c));
        tile.setColorFilter(Ui.ink(c));
        tile.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        int inset = Ui.dp(c,8);
        tile.setPadding(inset,inset,inset,inset);
        var size = new LayoutParams(Ui.dp(c,40),Ui.dp(c,40));
        size.bottomMargin = Ui.dp(c,16);
        addView(tile,size);
        title = Ui.heading(c,"",16);
        title.setAccessibilityHeading(true);
        title.setGravity(Gravity.CENTER);
        var label = new LayoutParams(-1,-2);
        label.bottomMargin = Ui.dp(c,6);
        addView(title,label);
        detail = Ui.text(c,"",14,Ui.muted(c));
        detail.setGravity(Gravity.CENTER);
        addView(detail,-1,-2);
    }

    void setSearchSpace(boolean visible) {
        int bottom = Ui.dp(getContext(),visible && !Ui.wide(getContext()) ? 80 : 0);
        if (getPaddingBottom()!=bottom) setPadding(getPaddingLeft(),0,getPaddingRight(),bottom);
    }

    void loading(String text) {
        icon = 0;
        tile.setVisibility(GONE);
        title.setVisibility(GONE);
        detail.setText(text);
    }

    void noMatches(boolean searching,String type) {
        if (searching) show(R.drawable.ic_search,"没有找到匹配的"+type,"换个关键词试试。");
        else show(R.drawable.ic_filter,"没有符合条件的"+type,"试试其他筛选条件。");
    }

    void show(int image,String heading,String description) {
        if (icon == image && heading.contentEquals(title.getText()) && description.contentEquals(detail.getText())) return;
        icon = image;
        tile.setImageResource(image);
        tile.setVisibility(VISIBLE);
        title.setText(heading);
        title.setVisibility(VISIBLE);
        detail.setText(description);
        if (isShown() && UiMotion.canAnimate(this)) UiMotion.enter(this,4);
    }
}
