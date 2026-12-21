package com.douyin.pocket;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Serializes feed checks without blocking the parser or retaining any UI. */
final class UpdateCoordinator {
    private final PocketApp app;
    final UpdateChecks updates = new UpdateChecks();
    private final ExecutorService updateWorker = Executors.newSingleThreadExecutor();

    UpdateCoordinator(PocketApp app) { this.app = app; }

    void checkUpdates(UpdateChecks.Entry entry) {
        if (!UpdateFeed.APP.equals(app.getPackageName())
                || !updates.begin(entry, app.prefs().getBoolean(AppUpdates.AUTO, true))) return;
        // A slow release mirror must never block share parsing or saving media.
        updateWorker.execute(() -> {
            UpdateFeed result = null;
            long installed = Long.MAX_VALUE;
            try {
                installed = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).getLongVersionCode();
                result = UpdateFeed.latest();
            } catch (Exception ignored) { }
            UpdateFeed feed = result;
            long version = installed;
            app.main.post(() -> {
                updates.finish(feed, version, app.prefs().getBoolean(AppUpdates.AUTO, true),
                        app.prefs().getInt(AppUpdates.SKIP, 0));
                app.changed();
            });
        });
    }

    void ignoreUpdate(int version) {
        app.prefs().edit().putInt(AppUpdates.SKIP, version).apply();
        updates.ignore(version);
        app.changed();
    }
}
