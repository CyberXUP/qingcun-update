package com.douyin.pocket;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;

final class Notices {
    static final int BUBBLE = 10, TRANSFER = 20, READY = 30, RESULT = 40;
    static final String PREF = "download_notifications";

    static boolean enabled(Context c) {
        return PocketApp.of(c).prefs().getBoolean(PREF,false);
    }

    static boolean permitted(Context c) {
        return c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                && c.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    static void setEnabled(Context c, boolean on) {
        boolean enable = on && permitted(c);
        PocketApp.of(c).prefs().edit().putBoolean(PREF,enable).apply();
        if (!enable) clearResults(c);
        // Refresh existing foreground IDs without starting a new service.
        if (OverlayService.current != null) OverlayService.current.refreshNotice();
        DownloadService.refreshNotice();
    }

    private static void clearResults(Context c) {
        var nm = c.getSystemService(NotificationManager.class);
        nm.cancel(READY);
        nm.cancel(RESULT);
    }

    static void channels(Context c) {
        var nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("control", "悬浮球控制", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("download", "下载进度", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("result", "解析与下载结果", NotificationManager.IMPORTANCE_DEFAULT));
        var quiet = new NotificationChannel("service", "后台服务", NotificationManager.IMPORTANCE_LOW);
        quiet.setShowBadge(false);
        quiet.setSound(null,null);
        nm.createNotificationChannel(quiet);
        if (!enabled(c)) clearResults(c);
    }

    // Android still requires a valid foreground notice even without POST_NOTIFICATIONS.
    private static Notification service(Context c) {
        return new Notification.Builder(c,"service").setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("轻存正在运行").setContentIntent(home(c))
                .setOnlyAlertOnce(true).setOngoing(true)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_DEFERRED).build();
    }

    static PendingIntent home(Context c) {
        return PendingIntent.getActivity(c, 1, new Intent(c, MainActivity.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    static PendingIntent sheet(Context c) {
        return PendingIntent.getForegroundService(c, 2, new Intent(c, OverlayService.class).setAction("panel"), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    static Notification control(Context c, String state) {
        if (!enabled(c)) return service(c);
        var stop = PendingIntent.getService(c, 3, new Intent(c, OverlayService.class).setAction("stop"), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(c, "control").setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("轻存 · 悬浮球已开启").setContentText(state)
                .setContentIntent(home(c)).setOngoing(true).addAction(new Notification.Action.Builder(null, "关闭悬浮球", stop).build()).build();
    }
    static Notification progress(Context c, String title, String message, int percent) {
        if (!enabled(c)) return service(c);
        var cancel = PendingIntent.getService(c, 4, new Intent(c, DownloadService.class).setAction("cancel"), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(c, "download").setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title).setContentText(message).setContentIntent(home(c)).setOnlyAlertOnce(true)
                .setOngoing(true).setProgress(100, Math.max(0, percent), percent < 0)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(new Notification.Action.Builder(null, "取消下载", cancel).build()).build();
    }
    static void ready(Context c, MediaInfo info) {
        if (!enabled(c)) return;
        String title = info.needsBiliLogin() ? "B站 · 等待选择"
                : info.qualityLimited() ? "请选择画质" : "作品已解析 · " + info.summary();
        String message = info.qualityNotice().isEmpty() ? info.title() : info.qualityNotice();
        notify(c, READY, new Notification.Builder(c, "result").setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title).setContentText(message).setStyle(new Notification.BigTextStyle().bigText(message))
                .setAutoCancel(true).setContentIntent(sheet(c)).build());
    }
    static void saved(Context context, String message) {
        clearResults(context);
        var overlay = OverlayService.current;
        // Android can suppress system toasts when the app is in the background.
        if (overlay != null && !PocketApp.of(context).hasResumedActivity()
                && overlay.showSavedHint()) return;
        android.widget.Toast.makeText(context.getApplicationContext(), message, android.widget.Toast.LENGTH_SHORT).show();
    }
    static void result(Context c, String title, String message, Uri uri) {
        if (!enabled(c)) return;
        PendingIntent open = uri == null ? home(c) : PendingIntent.getActivity(c, RESULT,
                new Intent(Intent.ACTION_VIEW).setDataAndType(uri, c.getContentResolver().getType(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        notify(c, RESULT, new Notification.Builder(c, "result").setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title).setContentText(message).setStyle(new Notification.BigTextStyle().bigText(message))
                .setAutoCancel(true).setContentIntent(open).build());
    }
    static void notify(Context c, int id, Notification n) {
        if (enabled(c) && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
            c.getSystemService(NotificationManager.class).notify(id, n);
    }
}
