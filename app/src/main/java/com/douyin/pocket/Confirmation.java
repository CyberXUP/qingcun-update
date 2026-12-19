package com.douyin.pocket;

import android.app.Activity;
import android.app.Dialog;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** Centered decisions, including the two floating entry activities. */
final class Confirmation extends Dialog {
    private final Activity host;
    final LinearLayout body;

    Confirmation(Activity host,String title,String message) {
        super(host,Ui.dark(host) ? R.style.PocketDarkSheet : R.style.SheetTheme);
        this.host = host;
        body = Ui.column(host);
        setContentView(surface(host,body));
        heading(body,title,message);
        getWindow().setWindowAnimations(android.R.style.Animation_Dialog);
        setCanceledOnTouchOutside(true);
    }

    @Override protected void onStart() {
        super.onStart();
        size(host,getWindow());
    }

    static void size(Activity host,Window window) {
        int width = host.getWindowManager().getCurrentWindowMetrics().getBounds().width();
        window.setLayout(Math.min(Math.round(width*.8f),Ui.dp(host,360)),-2);
        window.setDimAmount(.6f);
    }

    static ScrollView surface(Activity host,LinearLayout body) {
        var scroll = new ScrollView(host);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackground(Ui.shape(Ui.cardColor(host),40,host));
        scroll.setClipToOutline(true);
        int pad = Ui.dp(host,16);
        body.setPadding(pad,Ui.dp(host,24),pad,pad);
        scroll.addView(body,-1,-2);
        return scroll;
    }

    static void heading(LinearLayout body,String title,String message) {
        var c = body.getContext();
        int pad = Ui.dp(c,8);
        var label = Ui.heading(c,title,22);
        label.setTypeface(android.graphics.Typeface.create(label.getTypeface(),600,false));
        label.setAccessibilityHeading(true);
        label.setIncludeFontPadding(false);
        label.setPadding(pad,0,pad,0);
        body.addView(label,-1,-2);
        if (message == null) return;
        Ui.gap(body,12);
        var detail = Ui.text(c,message,16,Ui.dark(c) ? Ui.muted(c) : 0xff909090);
        detail.setPadding(pad,0,pad,0);
        detail.setIncludeFontPadding(false);
        detail.setLineHeight(Math.max(Ui.dp(c,24),detail.getPaint().getFontMetricsInt(null)));
        detail.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE);
        body.addView(detail,-1,-2);
    }

    static void add(LinearLayout body,String text,Ui.Tone tone,Runnable run) {
        boolean next = body.getChildAt(body.getChildCount()-1) instanceof Button;
        Ui.gap(body,next ? 12 : 24);
        body.addView(Ui.pill(body.getContext(),text,tone,44,run));
    }

    void action(String text,Ui.Tone tone,Runnable run) {
        add(body,text,tone,() -> {
            if (!isShowing()) return;
            dismiss();
            run.run();
        });
    }

    void cancelButton() {
        add(body,"取消",Ui.Tone.NEUTRAL,this::dismiss);
    }
}
