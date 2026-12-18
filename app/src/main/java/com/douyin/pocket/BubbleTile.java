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
    private void toggle(){
        PocketApp app=PocketApp.of(this);
        if(app.overlayRunning){getSharedPreferences("pocket",MODE_PRIVATE).edit().putBoolean("overlay_wanted",false).apply();stopService(new Intent(this,OverlayService.class));}
        else if(app.overlayAllowed()){
            getSharedPreferences("pocket",MODE_PRIVATE).edit().putBoolean("overlay_wanted",true).apply();
            startForegroundService(new Intent(this,OverlayService.class));
        }else{
            startActivityAndCollapse(PendingIntent.getActivity(this,51,new Intent(this,MainActivity.class).putExtra("enable_overlay",true),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
        }
        onStartListening();
    }
}
