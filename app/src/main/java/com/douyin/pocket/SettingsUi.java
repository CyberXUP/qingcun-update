package com.douyin.pocket;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.function.IntConsumer;

import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Shared setting rows and an anchored, keyboard-accessible single-selection menu. */
final class SettingsUi {
    private final Context host;
    private final LinearLayout page;
    private PopupWindow menu;
    private final int ink, muted, border, surface;

    SettingsUi(Context host) { this(host,Ui.column(host)); }

    SettingsUi(Context host, LinearLayout page) {
        this.host = host;
        this.page = page;
        boolean dark = Ui.dark(host);
        ink = dark ? Ui.ink(host) : 0xff0d0d0d;
        muted = host instanceof OverlayService ? Ui.muted(host) : dark ? 0xffababaf : 0xff898989;
        border = dark ? Ui.line(host) : 0xffe3e3e3;
        surface = host instanceof OverlayService ? 0xfffafafa : Ui.cardColor(host);
    }

    int background() { return Ui.dark(host) ? Ui.bg(host) : 0xfffafafa; }
    private int dp(float v) { return Ui.dp(host, v); }
    private TextView text(String label, int color) {
        return Ui.text(host, label, 16, color);
    }

    private enum Mark { BACK, DOWN, NEXT, CHECK }

    private View mark(Mark mark, int color) {
        var paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        paint.setStrokeWidth(mark == Mark.DOWN || mark == Mark.NEXT ? 2 : 1.8f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        var path = new Path();
        switch (mark) {
            case BACK -> { path.moveTo(-1,-7); path.lineTo(-8,0); path.lineTo(-1,7);
                           path.moveTo(-8,0); path.lineTo(8,0); }
            case DOWN -> { path.moveTo(-4,-2); path.lineTo(0,2); path.lineTo(4,-2); }
            case NEXT -> { path.moveTo(-2,-4); path.lineTo(2,0); path.lineTo(-2,4); }
            case CHECK -> { path.moveTo(-8,1); path.lineTo(-2,7); path.lineTo(8,-7); }
        }
        return new View(host) {
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                canvas.save();
                canvas.translate(getWidth()/2f, getHeight()/2f);
                float scale = getResources().getDisplayMetrics().density;
                canvas.scale(scale, scale);
                canvas.drawPath(path, paint);
                canvas.restore();
            }
        };
    }

    View header(Runnable back) { return header("常规",back); }

    FrameLayout header(String name, Runnable back) {
        var bar = new FrameLayout(host);
        bar.setClipToPadding(false);
        bar.setClipChildren(false);
        var title = text(name, ink);
        title.setAccessibilityHeading(true);
        bar.addView(title, new FrameLayout.LayoutParams(-2,-2, Gravity.CENTER));
        addBackButton(bar, name.equals("常规") ? "返回下载" : "返回", back);
        return bar;
    }

    void addBackButton(FrameLayout bar, String description, Runnable back) {
        var arrow = mark(Mark.BACK, ink);
        arrow.setContentDescription(description);
        arrow.setFocusable(true);
        arrow.setOnClickListener(v -> back.run());
        addHeaderButton(bar,arrow,Gravity.START);
    }

    void addHeaderButton(FrameLayout bar, View button, int edge) {
        com.cyberxup.qingcun.ui.FloatingSurface.apply(button,surface,Ui.dark(host),true);
        UiMotion.press(button);
        bar.addView(button,new FrameLayout.LayoutParams(dp(44),dp(44),edge | Gravity.CENTER_VERTICAL));
    }

    LinearLayout group(String title) {
        if (page.getChildCount() > 0) Ui.gap(page, 32);
        if (title != null) {
            var heading = text(title, muted);
            heading.setAccessibilityHeading(true);
            heading.setPadding(dp(20),0,0,dp(6));
            page.addView(heading);
        }
        return addGroup(page);
    }

    LinearLayout addGroup(LinearLayout parent) {
        var group = Ui.column(host);
        group.setBackground(Ui.shape(surface,27,host));
        // Draw the continuous outline over pressed rows and divider ends.
        group.setForeground(Ui.outline(android.graphics.Color.TRANSPARENT,border,27,host));
        group.setClipToOutline(true);
        group.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        var rule = Ui.shape(border,0,host);
        rule.setSize(1, Math.max(1,dp(.8f)));
        group.setDividerDrawable(rule);
        parent.addView(group, new LinearLayout.LayoutParams(-1,-2));
        return group;
    }

    TextView note(String value) {
        var t = Ui.text(host, value, 14, muted);
        t.setPadding(dp(20),dp(10),dp(20),0);
        page.addView(t);
        return t;
    }

    LinearLayout row(LinearLayout group, String title) {
        var row = Ui.row(host);
        row.setMinimumHeight(dp(54));
        row.setPadding(dp(20),dp(7),dp(16),dp(7));
        row.setForeground(new RippleDrawable(ColorStateList.valueOf(0x1e808080),null,
                Ui.shape(0xffffffff,0,host)));
        row.setFocusable(true);
        UiMotion.press(row,.985f);
        var label = text(title, ink);
        row.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        group.addView(row, new LinearLayout.LayoutParams(-1,-2));
        return row;
    }

    android.widget.Switch switchRow(LinearLayout parent,String title,boolean value,java.util.function.Consumer<Boolean> changed) {
        var s = com.cyberxup.qingcun.ui.Controls.toggle(host,Ui.accent(host),Ui.dark(host),true);
        s.setChecked(value);
        s.setContentDescription(title);
        s.setPadding(0, 0, 0, 0);
        s.setOnCheckedChangeListener((b, on) -> { changed.accept(on); });
        var line = row(parent,title);
        line.setPaddingRelative(dp(20), dp(7), dp(12), dp(7));
        var switchLayout = new LinearLayout.LayoutParams(-2, -2);
        switchLayout.setMarginStart(dp(12));
        line.addView(s, switchLayout);
        line.setOnClickListener(v -> { if (s.isEnabled()) s.setChecked(!s.isChecked()); });
        return s;
    }

    LinearLayout navigationRow(LinearLayout group, String title) {
        var r = row(group,title);
        r.addView(mark(Mark.NEXT, muted),dp(16),dp(20));
        return r;
    }

    View link(LinearLayout group, String title, Runnable click) {
        var r = navigationRow(group,title);
        r.setOnClickListener(v -> click.run());
        return r;
    }

    private View dot(int color) {
        View circle = new View(host);
        circle.setBackground(Ui.shape(color,6,host));
        var p = new LinearLayout.LayoutParams(dp(12),dp(12));
        p.setMarginEnd(dp(8));
        circle.setLayoutParams(p);
        return circle;
    }

    enum Style { APPEARANCE, COLOR, QUALITY, CODEC }

    View choice(LinearLayout group, String title, String[] options, int initial, Style style, IntConsumer apply) {
        var anchor = row(group,title);
        var value = text("",muted);
        value.setMaxWidth(dp(148));
        var selectedDot = style == Style.COLOR ? dot(0) : null;
        if (selectedDot != null) anchor.addView(selectedDot);
        anchor.addView(value);
        var arrow = mark(Mark.DOWN, muted);
        var lp = new LinearLayout.LayoutParams(dp(16),dp(20));
        lp.setMarginStart(dp(8));
        anchor.addView(arrow,lp);
        int[] current = {Math.max(0,Math.min(initial,options.length-1))};
        Runnable display = () -> {
            value.setText(options[current[0]]);
            if (selectedDot != null) selectedDot.setBackground(Ui.shape(Ui.COLORS[current[0]],6,host));
            anchor.setContentDescription(title + "，" + options[current[0]]);
        };
        display.run();
        anchor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View view) {}
            public void onViewDetachedFromWindow(View view) { close(); }
        });
        anchor.setOnClickListener(v -> open(anchor,arrow,options,current[0],index -> switch (style) {
            case APPEARANCE -> glyph(switch (index) {
                case 1 -> R.drawable.ic_sun;
                case 2 -> R.drawable.ic_moon;
                default -> R.drawable.ic_display;
            });
            case COLOR -> dot(Ui.COLORS[index]);
            case QUALITY -> glyph(R.drawable.ic_display);
            case CODEC -> glyph(R.drawable.ic_code);
        },i -> {
            if (current[0] == i) return;
            current[0] = i;
            display.run();
            UiMotion.enter(value,4);
            if (selectedDot != null) UiMotion.pop(selectedDot);
            apply.accept(i);
        },Math.max(dp(168),Math.min(anchor.getWidth(),dp(200))),false));
        return anchor;
    }

    void close() { if (menu != null) menu.dismiss(); }

    View folderArrow() { return mark(Mark.DOWN,ink); }

    private View glyph(int icon) {
        var image = new android.widget.ImageView(host);
        image.setImageResource(icon);
        image.setColorFilter(ink);
        var size = new LinearLayout.LayoutParams(dp(22),dp(22));
        size.setMarginEnd(dp(14));
        image.setLayoutParams(size);
        return image;
    }

    record Action(int icon,String title,Runnable callback) {}

    void accountActions(View anchor,Action... actions) {
        actions(anchor,false,actions);
    }

    boolean menuShowing() { return menu != null && menu.isShowing(); }

    void bottomActions(View anchor,Action... actions) {
        actions(anchor,true,actions);
    }

    private void actions(View anchor,boolean fromBottom,Action[] actions) {
        var labels = java.util.Arrays.stream(actions).map(Action::title).toArray(String[]::new);
        open(anchor,null,labels,-1,i -> glyph(actions[i].icon()),i -> actions[i].callback().run(),
                dp(fromBottom ? 196 : 180),fromBottom);
    }

    void folders(View anchor, View arrow, String[] names, int current, IntConsumer apply) {
        if (names.length > 0) open(anchor,arrow,names,current,i -> glyph(R.drawable.ic_folder),apply,dp(216),false);
    }

    private void open(View anchor, View arrow, String[] options, int selected,
                      java.util.function.IntFunction<View> leading, IntConsumer apply, int width, boolean fromBottom) {
        close();
        var list = Ui.column(host);
        list.setPadding(0,dp(8),0,dp(8));
        var scroll = new ScrollView(host);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(list);

        var popup = new PopupWindow(scroll, width, WRAP_CONTENT, true);
        popup.setIsClippedToScreen(true);
        for (int i=0; i<options.length; i++) {
            int index = i;
            var item = Ui.row(host);
            item.setPaddingRelative(dp(18),dp(6),dp(16),dp(6));
            item.setMinimumHeight(dp(48));
            item.setFocusable(true);
            UiMotion.press(item,.975f);
            item.setSelected(i == selected);
            item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888),null,
                    Ui.shape(0xffffffff,0,host)));
            item.addView(leading.apply(i));
            item.addView(text(options[i],ink),new LinearLayout.LayoutParams(0,-2,1));
            if (i == selected) item.addView(mark(Mark.CHECK,Ui.accent(host)),dp(24),dp(24));
            item.setOnClickListener(v -> { popup.dismiss(); apply.accept(index); });
            list.addView(item,new LinearLayout.LayoutParams(-1,-2));
        }
        popup.setInputMethodMode(fromBottom ? PopupWindow.INPUT_METHOD_NEEDED : PopupWindow.INPUT_METHOD_NOT_NEEDED);
        popup.setOutsideTouchable(true);
        popup.setBackgroundDrawable(Ui.shape(surface,22,host));
        popup.setElevation(dp(22));
        popup.setOverlapAnchor(false);
        popup.setAnimationStyle(0);
        scroll.setBackground(Ui.shape(surface,22,host));
        scroll.setClipToOutline(true);
        list.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.UNSPECIFIED);
        int height = Math.min(list.getMeasuredHeight(), popup.getMaxAvailableHeight(anchor,0,!fromBottom) - dp(8));
        popup.setHeight(Math.max(dp(48),height));
        boolean animate = ValueAnimator.areAnimatorsEnabled();
        if (animate) {
            var enter = new android.transition.Fade();
            enter.setDuration(200);
            enter.setInterpolator(new PathInterpolator(.2f,.8f,.2f,1f));
            popup.setEnterTransition(enter);
            popup.setExitTransition(new android.transition.Fade().setDuration(115));
        } else {
            popup.setEnterTransition(null);
            popup.setExitTransition(null);
        }
        popup.setOnDismissListener(() -> {
            if (menu == popup) menu = null;
            if (arrow != null) arrow.animate().rotation(0).setDuration(animate ? 145 : 0).start();
            anchor.setStateDescription("已收起");
        });
        menu = popup;
        anchor.setStateDescription("已展开");
        if (arrow != null) arrow.animate().rotation(180).setDuration(animate ? 180 : 0).start();
        try {
            popup.showAsDropDown(anchor,0,fromBottom ? -dp(8) : 0,fromBottom ? Gravity.START : Gravity.END);
        }
        catch (android.view.WindowManager.BadTokenException e) {
            menu = null;
            if (arrow != null) {
                arrow.animate().cancel();
                arrow.setRotation(0);
            }
            anchor.setStateDescription("已收起");
            return;
        }
        if (animate) {
            View panel = scroll.getRootView();
            panel.setPivotX(fromBottom ? 0 : width);
            panel.setPivotY(popup.isAboveAnchor() ? height : 0);
            panel.setScaleX(.92f);
            panel.setScaleY(.74f);
            panel.animate().scaleX(1).scaleY(1).setDuration(210)
                    .setInterpolator(new PathInterpolator(.2f,.85f,.25f,1f)).start();
        }
        if (selected < 0) return;
        // Position the selected row before the first drawing pass.
        scroll.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v,int l,int t,int r,int b,int ol,int ot,int or,int ob) {
                v.removeOnLayoutChangeListener(this);
                View active = list.getChildAt(selected);
                if (active.getBottom() > v.getHeight())
                    v.scrollTo(0,active.getBottom()-v.getHeight()+dp(8));
            }
        });
    }
}
