package com.douyin.pocket;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Keep the launcher out of the main task so a warm launch can't expose its last frame. */
public final class LauncherActivity extends Activity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        PocketApp app = PocketApp.of(this);
        app.exiting = false;
        try {
            if (!android.service.quicksettings.TileService.ACTION_QS_TILE_PREFERENCES.equals(getIntent().getAction())
                    && app.overlayOnLaunch() && app.overlayLaunchMode()
                    && !MainActivity.needsTutorial(this) && app.overlayAllowed()) {
                if (app.startOverlay(true)) {
                    app.checkUpdates(UpdateChecks.Entry.OVERLAY);
                    app.main.post(app.sessions::checkAll);
                    return;
                }
            }
            // Never forward extras from the exported launcher as a trusted internal intent.
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } finally {
            finish();
        }
    }
}
