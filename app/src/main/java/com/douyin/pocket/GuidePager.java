package com.douyin.pocket;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.PathInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Horizontal paging owns the phone's screen, captions and progress, not the phone frame. */
final class GuidePager extends FrameLayout {
    private static final String[] TITLES = {"粘贴链接下载","边看边下载","批量下载收藏夹","设置轻存"};
    private static final String[] DETAILS = {
            "复制分享链接，粘贴到轻存输入框。点上箭头解析，再点下载按钮保存。",
            "开启悬浮球和自动下载后，复制视频链接，轻点悬浮球就能自动保存。",
            "登录抖音、B 站或小红书，从侧边栏进入收藏夹。点右上角的三点菜单，多选后下载。",
            "账号和悬浮球都可以稍后在设置中调整。"};
    private static final int LAST = TITLES.length-1;
    private final IntConsumer changed;
    private final GuideIllustration phone;
    private final View back, skip;
    private final View[] captions = new View[LAST];
    private final ScrollView demo, options;
    private final LinearLayout dots;
    private final Button primary;
    private final boolean replay;
    private final int slop;
    private ValueAnimator settle;
    private VelocityTracker velocity;
    private boolean dragging, vertical, stopped;
    private int selected, pointer;
    private float position, start, downX, downY;

    GuidePager(Activity host, SettingsUi settings, int initial, boolean replay, IntConsumer changed,
               Consumer<LinearLayout> addOptions, Runnable finish, Runnable close) {
        super(host);
        this.changed = changed;
        this.replay = replay;
        slop = ViewConfiguration.get(host).getScaledTouchSlop();
        selected = Math.max(0,Math.min(initial,LAST));
        position = selected;
        setClickable(true);
        setBackgroundColor(settings.background());
        boolean compact = Ui.shortWindow(host);
        boolean sideBySide = Ui.wide(host) && getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        Ui.insets(host,this,12,sideBySide ? 800 : 620);
        setClipToPadding(false);
        var page = Ui.column(host);
        page.setClipChildren(false);
        page.setClipToPadding(false);
        page.setPadding(0,0,0,dp(compact ? 0 : 8));
        addView(page,-1,-1);
        var header = new FrameLayout(host);
        header.setClipChildren(false);
        header.setClipToPadding(false);
        header.setMinimumHeight(dp(48));
        settings.addBackButton(header,"上一步",this::previous);
        back = header.getChildAt(0);
        dots = Ui.row(host);
        dots.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        for (int i=0;i<=LAST;i++) {
            var dot = new View(host);
            var lp = new LinearLayout.LayoutParams(dp(6),dp(6));
            if (i>0) lp.setMarginStart(dp(5));
            dot.setBackground(Ui.shape(Ui.accent(host),4,host));
            dots.addView(dot,lp);
        }
        header.addView(dots,new LayoutParams(-2,-2,Gravity.CENTER));
        if (replay) {
            skip = null;
            settings.addHeaderButton(header,Ui.iconAction(host,R.drawable.ic_close,"关闭使用引导",close),Gravity.END);
        } else {
            var label = Ui.text(host,"跳过",14,Ui.ink(host));
            label.setMinWidth(dp(44));
            label.setMinHeight(dp(44));
            label.setGravity(Gravity.CENTER);
            label.setFocusable(true);
            label.setOnClickListener(v -> go(LAST));
            UiMotion.press(label);
            header.addView(label,new LayoutParams(-2,-2,Gravity.END|Gravity.CENTER_VERTICAL));
            skip = label;
        }
        page.addView(header,-1,-2);
        var body = new FrameLayout(host);
        var pane = new LinearLayout.LayoutParams(-1,0,1);
        pane.topMargin = pane.bottomMargin = dp(compact ? 4 : 8);
        page.addView(body,pane);

        demo = scroll(body);
        var content = sideBySide ? Ui.row(host) : Ui.column(host);
        if (!compact) content.setPadding(0,dp(8),0,dp(12));
        demo.addView(content,-1,-2);
        phone = new GuideIllustration(host);
        if (sideBySide) {
            phone.setMinimumHeight(dp(140));
            content.addView(phone,new LinearLayout.LayoutParams(0,-1,1));
        } else {
            content.addView(phone,new LinearLayout.LayoutParams(-1,dp(214),1));
            Ui.gap(content,14);
        }
        var labels = new FrameLayout(host);
        for(int i=0;i<LAST;i++) {
            var caption = Ui.column(host);
            describe(caption,i);
            captions[i] = caption;
            labels.addView(caption,-1,-2);
        }
        content.addView(labels,sideBySide ? new LinearLayout.LayoutParams(0,-2,1.25f)
                : new LinearLayout.LayoutParams(-1,-2));

        options = scroll(body);
        var setup = Ui.column(host);
        setup.setGravity(Gravity.CENTER_VERTICAL);
        setup.setPadding(0,dp(12),0,dp(20));
        options.addView(setup,-1,-2);
        var mark = new ImageView(host);
        mark.setImageResource(R.drawable.pocket_mark);
        mark.setColorFilter(Ui.ink(host));
        setup.addView(mark,-1,dp(getResources().getConfiguration().screenHeightDp<700 ? 68 : 88));
        describe(setup,LAST);
        addOptions.accept(setup);

        primary = Ui.pageButton(host,"下一步",true,() -> {
            if (selected == LAST) {
                if (settle == null) finish.run();
            } else go(selected+1);
        });
        if (Ui.wide(host)) {
            var button = new LinearLayout.LayoutParams(dp(336),-2);
            button.gravity = Gravity.CENTER_HORIZONTAL;
            page.addView(primary,button);
        } else page.addView(primary);
        commit(selected);
        display(position);
        phone.play(selected);
    }

    private int dp(float n) { return Ui.dp(getContext(),n); }

    private ScrollView scroll(FrameLayout parent) {
        var scroller = new ScrollView(getContext());
        scroller.setFillViewport(true);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setOverScrollMode(OVER_SCROLL_NEVER);
        parent.addView(scroller,-1,-1);
        return scroller;
    }

    private void describe(LinearLayout box,int i) {
        var title = Ui.heading(getContext(),TITLES[i],26);
        title.setGravity(Gravity.CENTER);
        title.setAccessibilityHeading(true);
        box.addView(title,-1,-2);
        Ui.gap(box,8);
        var detail = Ui.text(getContext(),DETAILS[i],15,Ui.muted(getContext()));
        detail.setGravity(Gravity.CENTER_HORIZONTAL);
        detail.setLineSpacing(dp(4),1);
        detail.setPadding(dp(8),0,dp(8),0);
        detail.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_BALANCED);
        box.addView(detail,-1,-2);
    }

    private void commit(int index) {
        selected = index;
        changed.accept(index);
        dots.setContentDescription("使用引导，第 " + (index+1) + " 步，共 " + TITLES.length + " 步");
        primary.setText(index == LAST ? replay ? "完成" : "开始使用" : "下一步");
        for(int i=0;i<LAST;i++)
            captions[i].setImportantForAccessibility(index==i ? IMPORTANT_FOR_ACCESSIBILITY_AUTO :
                    IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        options.setImportantForAccessibility(index==LAST ? IMPORTANT_FOR_ACCESSIBILITY_AUTO :
                IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    private void display(float p) {
        position = p;
        float setup = Math.max(0,p-(LAST-1));
        demo.setVisibility(setup==1 ? INVISIBLE : VISIBLE);
        options.setVisibility(setup==0 ? INVISIBLE : VISIBLE);
        demo.setTranslationX(-getWidth()*setup);
        options.setTranslationX(getWidth()*(1-setup));
        phone.screen(Math.min(p,LAST-1));
        for (int i=0;i<=LAST;i++) {
            float distance = Math.min(1,Math.abs(p-i));
            View dot = dots.getChildAt(i);
            var lp = dot.getLayoutParams();
            int width = dp(20-14*distance);
            if (lp.width!=width) { lp.width=width; dot.setLayoutParams(lp); }
            dot.setAlpha(1-.87f*distance);
            if (i==LAST) break;
            View caption = captions[i];
            float offset = i - Math.min(p,LAST-1);
            caption.setTranslationX(offset*getWidth());
            caption.setAlpha(1-Math.min(1,Math.abs(offset)));
            caption.setVisibility(Math.abs(offset)>=1 ? INVISIBLE : VISIBLE);
        }
        back.setVisibility(p==0 ? INVISIBLE : VISIBLE);
        back.setAlpha(Math.min(1,p));
        if (skip!=null) {
            skip.setVisibility(setup==1 ? INVISIBLE : VISIBLE);
            skip.setAlpha(1-setup);
        }
    }

    void previous() { go(Math.max(0,selected-1)); }

    private void interrupt() {
        if (settle != null) {
            settle.removeAllListeners();
            settle.cancel();
            settle = null;
        }
        phone.hold();
    }

    private void go(int target) {
        if (stopped) return;
        interrupt();
        int old = selected;
        commit(target);
        if (old!=target && target<LAST) demo.scrollTo(0,0);
        if (old!=target && target==LAST) options.scrollTo(0,0);
        if (target==position || !UiMotion.canAnimate(this)) {
            display(target);
            phone.play(target);
            return;
        }
        // A skip moves straight to setup without previewing the intermediate tutorials.
        float from = position;
        boolean skipAhead = target==LAST && from<LAST-1;
        settle = ValueAnimator.ofFloat(0,1);
        settle.setDuration((long)(165 + 185*Math.min(1,Math.abs(target-from))));
        settle.setInterpolator(new PathInterpolator(.22f,.78f,.2f,1));
        settle.addUpdateListener(a -> {
            float q = (float)a.getAnimatedValue();
            if (skipAhead) {
                demo.setTranslationX(-getWidth()*q);
                options.setVisibility(VISIBLE);
                options.setTranslationX(getWidth()*(1-q));
            } else display(from+(target-from)*q);
        });
        settle.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                settle = null;
                display(target);
                phone.play(target);
            }
        });
        settle.start();
    }

    // Observe the sequence before ScrollView locks interception. Vertical movement and taps
    // still belong to the normal controls. A horizontal drag sends exactly one cancel.
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (stopped) return true;
        int action = event.getActionMasked();
        if (action==MotionEvent.ACTION_DOWN) {
            releaseTracker();
            pointer = event.getPointerId(0);
            downX = event.getX();
            downY = event.getY();
            dragging = vertical = false;
            velocity = VelocityTracker.obtain();
        }
        if (velocity==null) return super.dispatchTouchEvent(event);
        velocity.addMovement(event);
        int index = event.findPointerIndex(pointer);
        if (action==MotionEvent.ACTION_POINTER_DOWN || index<0) {
            vertical = true;
            if (dragging) {
                go(selected);
                dragging = false;
                releaseTracker();
                return true;
            }
        }
        if (action==MotionEvent.ACTION_MOVE && !vertical) {
            float dx = event.getX(index)-downX, dy = event.getY(index)-downY;
            if (!dragging && Math.max(Math.abs(dx),Math.abs(dy))>slop) {
                if (Math.abs(dx)<=Math.abs(dy)*1.25f) vertical = true;
                else {
                    dragging = true;
                    interrupt();
                    start = position;
                    var cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                }
            }
            if (dragging) {
                float p = start-(dx-Math.copySign(Math.min(Math.abs(dx),slop),dx))/Math.max(1,getWidth());
                display(Math.max(0,Math.min(LAST,p)));
            }
        }
        boolean consumed = dragging;
        if (action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL) {
            if (dragging) {
                velocity.computeCurrentVelocity(1000);
                float speed = velocity.getXVelocity(pointer);
                int target = selected;
                if (action==MotionEvent.ACTION_UP) {
                    if (Math.abs(speed)>dp(480) && Math.abs(position-start)>.035f)
                        target = speed<0 ? (int)Math.ceil(position) : (int)Math.floor(position);
                    else if (Math.abs(position-start)>.23f)
                        target = position>start ? (int)Math.ceil(position) : (int)Math.floor(position);
                    else target = Math.round(start);
                }
                go(target);
            }
            dragging = false;
            releaseTracker();
        }
        return consumed || super.dispatchTouchEvent(event);
    }

    private void releaseTracker() {
        if (velocity!=null) velocity.recycle();
        velocity = null;
    }

    void stop() {
        stopped = true;
        interrupt();
        releaseTracker();
    }

    @Override protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }
}
