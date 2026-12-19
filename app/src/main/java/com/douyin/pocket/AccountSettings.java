package com.douyin.pocket;

import android.app.Activity;
import android.app.Dialog;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;

/** The account page owns views only. Session changes can finish even after the page closes. */
final class AccountSettings {
    private final Activity host;
    private final LoginSessions sessions;
    private final SettingsUi page;
    private final List<Row> rows = new ArrayList<>();
    private final ImageButton refresh;
    private final android.animation.ObjectAnimator spin;
    private Dialog confirm;
    private boolean closed;

    AccountSettings(Activity host, PocketApp app, SettingsUi page, FrameLayout header) {
        this.host = host;
        this.sessions = app.sessions;
        this.page = page;
        var group = page.group(null);
        for (String platform : List.of("douyin","bili","xhs")) rows.add(new Row(platform,group));
        page.note("登录后可同步抖音、B站收藏夹。可用画质取决于平台和账号权限。");
        refresh = Ui.iconAction(host,R.drawable.ic_refresh,"刷新登录状态",() -> sessions.profiles(true));
        page.addHeaderButton(header,refresh,Gravity.END);
        spin = android.animation.ObjectAnimator.ofFloat(refresh,View.ROTATION,0f,360f);
        spin.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        spin.setInterpolator(new android.view.animation.LinearInterpolator());
        spin.setDuration(1100);
        page.note("账号仅在轻存内使用。退出或切换账号不会删除已下载的文件。");
    }

    private int dp(int n) { return Ui.dp(host,n); }

    void render() {
        if (closed) return;
        for (Row row : rows) row.update();
        boolean busy = sessions.checking();
        UiMotion.enabled(refresh,!busy,.6f);
        refresh.setStateDescription(busy ? "正在刷新" : null);
        if (busy && !spin.isStarted() && android.animation.ValueAnimator.areAnimatorsEnabled()) spin.start();
        if (!busy && spin.isStarted()) {
            spin.cancel();
            refresh.setRotation(0);
        }
    }

    void close() {
        closed = true;
        page.close();
        spin.cancel();
        if (confirm != null) confirm.dismiss();
        for (var row : rows) row.clearAvatar();
    }

    private boolean rowVisible() { return refresh.isAttachedToWindow() && refresh.getWindowVisibility()==View.VISIBLE; }

    private void login(String platform) {
        if (!closed && !host.isFinishing() && !host.isDestroyed())
            host.startActivity(LoginActivity.intent(host,platform,false,""));
    }

    private void confirmChange(String platform,boolean switching) {
        if (closed || confirm != null) return;
        String name = LoginSessions.name(platform);
        String who = sessions.state(platform).profile().username();
        String target = who.isBlank() ? "当前账号" : "「" + who + "」";
        var dialog = new Dialog(host,Ui.dark(host) ? R.style.PocketDarkSheet : R.style.SheetTheme);
        confirm = dialog;
        dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        dialog.getWindow().setDimAmount(.32f);
        var content = Ui.column(host);
        content.setPadding(dp(22),dp(24),dp(22),dp(16));
        content.setBackground(Ui.shape(Ui.cardColor(host),27,host));
        String action = switching ? "切换账号" : "退出账号";
        content.addView(Ui.heading(host,(switching ? "切换" : "退出") + name + "账号？",19));
        Ui.gap(content,10);
        String copy = switching ? "将先退出" + target + "，再打开" + name + "登录页。取消登录后将保持退出状态。"
                : "仅退出轻存里的" + name + "账号" + (who.isBlank() ? "" : target) + "。其他平台和已下载的文件不受影响。";
        content.addView(Ui.text(host,copy,15,Ui.muted(host)));
        Ui.gap(content,18);
        content.addView(Ui.pageButton(host,action,true,() -> {
            dialog.dismiss();
            sessions.signOut(platform,error -> {
                if (closed || host.isDestroyed() || host.isFinishing()) return;
                if (!error.isEmpty()) Toast.makeText(host,error,Toast.LENGTH_LONG).show();
                else if (switching && rowVisible())
                    login(platform);
                else Toast.makeText(host,"已退出" + name + "账号",Toast.LENGTH_SHORT).show();
            });
        }));
        content.addView(Ui.pageButton(host,"取消",false,dialog::dismiss));
        var scroll = new ScrollView(host);
        scroll.addView(content);
        dialog.setContentView(scroll);
        dialog.setOnDismissListener(d -> { if (confirm == dialog) confirm = null; });
        dialog.show();
        int width = host.getWindowManager().getCurrentWindowMetrics().getBounds().width();
        dialog.getWindow().setLayout(Math.min(dp(380),width-dp(36)),-2);
        UiMotion.enter(content,8);
    }

    private final class Row {
        final String platform;
        final LinearLayout row;
        final TextView monogram, subtitle, title;
        final ImageView portrait, verified, person;
        final Button loginButton;
        final ImageButton more;
        LoginState.Result last;
        boolean wasClearing, wasChecking;

        Row(String platform,LinearLayout group) {
            this.platform = platform;
            row = Ui.row(host);
            row.setPadding(dp(17),dp(14),dp(13),dp(14));
            row.setMinimumHeight(dp(80));
            group.addView(row,-1,-2);
            var avatar = new FrameLayout(host);
            avatar.setBackground(Ui.shape(Ui.soft(host),24,host));
            avatar.setClipToOutline(true);
            avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            monogram = Ui.heading(host,"",17);
            monogram.setGravity(Gravity.CENTER);
            avatar.addView(monogram,-1,-1);
            person = new ImageView(host);
            person.setImageResource(Ui.platformIcon(platform));
            person.setColorFilter(Ui.ink(host));
            avatar.addView(person,new FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER));
            portrait = new ImageView(host);
            portrait.setScaleType(ImageView.ScaleType.CENTER_CROP);
            avatar.addView(portrait,-1,-1);
            row.addView(avatar,dp(46),dp(46));
            var details = Ui.column(host);
            details.setPadding(dp(13),0,dp(6),0);
            var line = Ui.row(host);
            title = Ui.heading(host,LoginSessions.name(platform),16);
            line.addView(title);
            verified = new ImageView(host);
            verified.setImageResource(R.drawable.ic_select);
            verified.setColorFilter(Ui.ink(host));
            verified.setContentDescription("已登录");
            var lp = new LinearLayout.LayoutParams(dp(16),dp(16));
            lp.setMarginStart(dp(6));
            line.addView(verified,lp);
            details.addView(line);
            Ui.gap(details,2);
            subtitle = Ui.text(host,"",14,Ui.muted(host));
            subtitle.setSingleLine();
            subtitle.setEllipsize(TextUtils.TruncateAt.END);
            details.addView(subtitle);
            row.addView(details,new LinearLayout.LayoutParams(0,-2,1));
            loginButton = Ui.action(host,"登录",true,() -> login(platform));
            loginButton.setTextSize(14);
            loginButton.setMinimumWidth(dp(66));
            loginButton.setContentDescription("登录" + LoginSessions.name(platform));
            row.addView(loginButton,-2,-2);
            more = Ui.iconAction(host,R.drawable.ic_more,"管理" + LoginSessions.name(platform) + "账号",this::actions);
            row.addView(more);
            row.setFocusable(true);
            UiMotion.press(row,.985f);
            row.setOnClickListener(v -> {
                if (more.getVisibility()==View.VISIBLE) actions();
                else if (loginButton.isShown()) login(platform);
            });
        }

        void actions() {
            if (sessions.clearing(platform)) return;
            var change = new SettingsUi.Action(R.drawable.ic_switch,"切换账号",() -> confirmChange(platform,true));
            var logout = new SettingsUi.Action(R.drawable.ic_logout,"退出账号",() -> confirmChange(platform,false));
            if (sessions.state(platform).loggedIn()) page.accountActions(more,change,logout);
            else page.accountActions(more,new SettingsUi.Action(R.drawable.ic_account,"登录 / 验证",() -> login(platform)),
                    change,logout);
        }

        void clearAvatar() {
            portrait.setTag(null);
            portrait.setImageDrawable(null);
        }

        void update() {
            var result = sessions.state(platform);
            boolean removing = sessions.clearing(platform);
            boolean checking = sessions.checking(platform);
            if (result.equals(last) && removing==wasClearing && checking==wasChecking) return;
            boolean animate = last!=null && last.status()!=result.status();
            if (last==null || !last.profile().equals(result.profile()) || removing!=wasClearing) {
                clearAvatar();
                if (!removing && result.loggedIn() && !result.profile().avatar().isBlank())
                    PreviewImages.avatar(portrait,result.profile().avatar(),LoginSessions.home(platform));
            }
            last = result;
            wasChecking = checking;
            wasClearing = removing;
            boolean signed = result.loggedIn() && !removing;
            String nickname = signed ? result.profile().username() : "";
            String initial = nickname.isBlank() ? LoginSessions.name(platform) : nickname;
            monogram.setText(signed ? initial.substring(0,initial.offsetByCodePoints(0,1)) : "");
            person.setVisibility(signed ? View.GONE : View.VISIBLE);
            verified.setVisibility(signed ? View.VISIBLE : View.GONE);
            boolean unknown = result.status()==LoginState.Status.UNKNOWN;
            boolean waiting = removing || checking && !signed;
            String caption = removing ? "正在退出…" : waiting ? "正在检查…" :
                    signed ? nickname.isBlank() ? "已登录" : nickname : unknown ? "暂时无法确认登录状态" : "未登录";
            subtitle.setText(caption);
            row.setEnabled(!waiting);
            loginButton.setVisibility(waiting || signed || unknown ? View.GONE : View.VISIBLE);
            more.setVisibility(!waiting && (signed || unknown) ? View.VISIBLE : View.GONE);
            if (animate) UiMotion.enter(row,3);
        }
    }
}
