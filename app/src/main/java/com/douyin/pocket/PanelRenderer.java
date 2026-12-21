package com.douyin.pocket;

import android.content.Context;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Renders the panel controls. Task decisions and window ownership stay with the service. */
final class PanelRenderer {
    private final Context host;
    PanelRenderer(Context host) { this.host = host; }

    Button action(String label, boolean primary, Runnable run) {
        var button = new UiMotion.PanelAction(host);
        button.setText(label);
        Ui.pill(button,primary ? Ui.Tone.PRIMARY : Ui.Tone.NEUTRAL,44);
        button.setOnClickListener(v -> run.run());
        var layout = new LinearLayout.LayoutParams(-1,-2);
        layout.topMargin = Ui.dp(host,12);
        button.setLayoutParams(layout);
        button.setTransitionName("action:"+label);
        return button;
    }

    TextView line(String text, int size, int color) {
        var t = Ui.text(host, text, size, color); t.setPadding(0, Ui.dp(host, 6), 0, 0); return t;
    }

    private record FooterState(boolean clipboard, UpdateFeed feed) {}

    boolean bind(LinearLayout footer,boolean readClipboard,UpdateFeed update,boolean animate,
                 Runnable readLink,Runnable openUpdate,Runnable dismissUpdate) {
        if (footer.getTag() instanceof FooterState last && last.clipboard() == readClipboard
                && last.feed() == update) return false;
        footer.setTag(new FooterState(readClipboard, update));
        footer.removeAllViews();
        if (readClipboard) {
            var read = action("读取剪贴板并解析", false, readLink);
            Ui.transparentAction(read);
            footer.addView(read);
            if (update != null) addUpdateSection(footer,update,animate,openUpdate,dismissUpdate);
        }
        return true;
    }

    private void addUpdateSection(LinearLayout footer,UpdateFeed update,boolean animate,Runnable openUpdate,Runnable dismissUpdate) {
        var section = Ui.column(host);
        footer.addView(section, new LinearLayout.LayoutParams(-1, -2));
        var rule = Ui.divider(host);
        var params = new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(host, .5f)));
        params.topMargin = params.bottomMargin = Ui.dp(host, 16);
        section.addView(rule, params);

        var card = Ui.column(host);
        int inset = Ui.dp(host, 14);
        card.setPadding(inset, inset, inset, inset);
        card.setBackground(Ui.outline(Ui.cardColor(host), Ui.line(host), Ui.CARD_RADIUS, host));
        card.addView(Ui.heading(host, "轻存 " + AppUpdates.displayVersion(update.version()), 16));
        String notes = update.notes().trim();
        var summaryText = line(notes.isEmpty() ? "新版本可供下载。" : notes, 14, Ui.muted(host));
        summaryText.setMaxLines(5);
        summaryText.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(summaryText);
        section.addView(card, new LinearLayout.LayoutParams(-1, -2));
        section.addView(action("下载更新", true, openUpdate));
        var ignore = action("忽略并不再提示", false, dismissUpdate);
        Ui.transparentAction(ignore);
        section.addView(ignore);
        if (animate && UiMotion.canAnimate(footer)) UiMotion.enter(section, 5);
    }
}
