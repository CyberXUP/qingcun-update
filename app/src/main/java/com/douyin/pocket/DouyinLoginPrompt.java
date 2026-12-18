package com.douyin.pocket;

import android.app.Activity;
import android.app.AlertDialog;

final class DouyinLoginPrompt {
    static final String ACKNOWLEDGED = "douyin_parse_login_acknowledged";
    static final String TITLE = "建议先登录抖音";
    static final String MESSAGE = "登录后再解析抖音作品，可减少遇到验证或解析失败的情况。";
    static final String LOGIN = "登录 / 验证";
    static final String CONTINUE = "继续解析";

    private DouyinLoginPrompt() {}

    static boolean shouldShow(PocketApp app, ShareLink link) {
        return link != null && "douyin".equals(link.platform())
                && !app.prefs().getBoolean(ACKNOWLEDGED, false)
                && !app.sessions.state("douyin").loggedIn();
    }

    static void acknowledge(PocketApp app) {
        app.prefs().edit().putBoolean(ACKNOWLEDGED, true).apply();
    }

    static AlertDialog show(Activity activity, ShareLink link, boolean automatic, Runnable proceed) {
        var prompt = new AlertDialog.Builder(activity)
                .setTitle(TITLE)
                .setMessage(MESSAGE)
                .setPositiveButton(LOGIN, (dialog, button) ->
                        activity.startActivity(LoginActivity.forFirstDouyinParse(activity, link.url(), automatic, false)))
                .setNegativeButton(CONTINUE, (dialog, button) -> {
                    acknowledge(PocketApp.of(activity));
                    proceed.run();
                })
                .create();
        Ui.showDialog(prompt);
        return prompt;
    }
}
