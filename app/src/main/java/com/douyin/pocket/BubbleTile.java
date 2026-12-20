package com.douyin.pocket;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public final class BubbleTile extends TileService {
    static void refresh(Context c){requestListeningState(c,new ComponentName(c,BubbleTile.class));}
    @Override public void onStartListening(){
        super.onStartListening();Tile tile=getQsTile();if(tile==null)return;
        boolean active=PocketApp.of(this).overlayRunning;
        tile.setState(active?Tile.STATE_ACTIVE:Tile.STATE_INACTIVE);tile.setLabel("轻存");
        tile.setSubtitle(null);
        tile.setContentDescription(active?"关闭轻存悬浮球，长按打开应用":"开启轻存悬浮球，长按打开应用");
        tile.updateTile();
    }
    @Override public void onClick(){super.onClick();if(isLocked())unlockAndRun(this::toggle);else toggle();}
    // Android 13 has no PendingIntent overload. Android 14+ never takes this branch.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @SuppressWarnings("deprecation")
    private void openOnAndroid13(Intent intent) {
        startActivityAndCollapse(intent);
    }

    private void toggle(){
        PocketApp app=PocketApp.of(this);
        if(app.overlayRunning){getSharedPreferences("pocket",MODE_PRIVATE).edit().putBoolean("overlay_wanted",false).apply();stopService(new Intent(this,OverlayService.class));}
        else if(app.overlayAllowed()){
            if (app.startOverlay()) app.checkUpdates(UpdateChecks.Entry.OVERLAY);
            else {
                android.widget.Toast.makeText(this,"无法启动悬浮球，请检查系统后台运行设置",
                        android.widget.Toast.LENGTH_LONG).show();
            }
        }else{
            // Deliver the permission request even if the home task is already in the background.
            var intent = new Intent(this, MainActivity.class).putExtra("enable_overlay",true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this,51,intent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            } else {
                openOnAndroid13(intent);
            }
        }
        onStartListening();
    }
}
