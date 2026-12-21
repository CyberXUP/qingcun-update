package com.douyin.pocket;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.Toast;

/** Separate permission state from the user's preference. System settings may change either way. */
final class NotificationSettings {
    private static final int REQUEST = 7, ENABLE = 44;
    private final Activity host;
    private final LinearLayout page;
    private final Switch toggle;
    private final View permission, hint;
    private boolean syncing;

    NotificationSettings(Activity host, SettingsUi ui, LinearLayout page) {
        this.host = host;
        this.page = page;
        var group = ui.group("通知");
        toggle = ui.switchRow(group,"消息通知",Notices.enabled(host),on -> {
            if (!syncing) change(on);
        });
        permission = ui.link(group,"通知权限",() -> systemSettings(false));
        hint = ui.note("请在您设备的“通知-设置”中，选择“轻存”进行修改。");
        sync();
    }

    void sync() {
        boolean granted = Notices.permitted(host);
        if (!granted && Notices.enabled(host)) Notices.setEnabled(host,false);
        boolean on = Notices.enabled(host);
        syncing = true;
        toggle.setChecked(on);
        syncing = false;
        int target = !on && granted ? View.VISIBLE : View.GONE;
        if (permission.getVisibility() == target) return;
        // Include following cards in the transition so the whole page moves together.
        UiMotion.change(page,null);
        permission.setVisibility(target);
        hint.setVisibility(target);
    }

    private void change(boolean on) {
        if (!on || Notices.permitted(host)) {
            Notices.setEnabled(host,on);
            sync();
            return;
        }
        var prefs = PocketApp.of(host).prefs();
        if (prefs.getBoolean("notification_requested",false)
                && !host.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            systemSettings(true);
        } else {
            prefs.edit().putBoolean("notification_requested",true).apply();
            host.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},REQUEST);
        }
    }

    private void systemSettings(boolean enable) {
        try {
            var intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE,host.getPackageName());
            if (enable) host.startActivityForResult(intent,ENABLE);
            else host.startActivity(intent);
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            Toast.makeText(host,"请在系统设置中管理轻存的通知权限",Toast.LENGTH_LONG).show();
            sync();
        }
    }

    boolean onReturn(int request) {
        if (request != ENABLE) return false;
        Notices.setEnabled(host,Notices.permitted(host));
        sync();
        return true;
    }

    void onPermission(int code,int[] grants) {
        if (code != REQUEST) return;
        Notices.setEnabled(host,grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED);
        sync();
    }
}
