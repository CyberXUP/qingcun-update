package com.douyin.pocket;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.view.View;

/** Shared rendering and settings for the live overlay and its in-app preview. */
record OverlayAppearance(int panelWidth, int panelOpacity, int ballSize, int ballOpacity) {
    static final String PANEL_WIDTH = "panel_width", PANEL_OPACITY = "panel_opacity";
    static final String BALL_SIZE = "ball_size", BALL_OPACITY = "ball_opacity";
    static final int MIN_BALL_DP = 15, DEFAULT_BALL_DP = 40, MAX_BALL_DP = 88;
    static final int CORNER = 30;
    static final int DEFAULT_WIDTH = 285;
    static final int HANDLE_LENGTH = 48, HANDLE_TOUCH_WIDTH = 32, HANDLE_TOUCH_HEIGHT = 72;
    private static final String WIDTH_MIGRATED = "panel_width_285_applied";

    static void migrateWidth(SharedPreferences prefs) {
        if (!prefs.getBoolean(WIDTH_MIGRATED,false)) {
            prefs.edit().putInt(PANEL_WIDTH,DEFAULT_WIDTH).putBoolean(WIDTH_MIGRATED,true).apply();
        }
    }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("pocket", Context.MODE_PRIVATE);
    }

    static OverlayAppearance get(Context context) {
        var prefs = preferences(context);
        return new OverlayAppearance(value(prefs, PANEL_WIDTH, DEFAULT_WIDTH, 260, 360),
                value(prefs, PANEL_OPACITY, 38, 20, 85),
                value(prefs, BALL_SIZE, DEFAULT_BALL_DP, MIN_BALL_DP, MAX_BALL_DP),
                value(prefs, BALL_OPACITY, 90, 20, 100));
    }

    private static int value(SharedPreferences prefs, String key, int fallback, int min, int max) {
        return Math.max(min, Math.min(max, prefs.getInt(key, fallback)));
    }

    static boolean isAppearanceKey(String key) {
        return PANEL_WIDTH.equals(key) || PANEL_OPACITY.equals(key)
                || BALL_SIZE.equals(key) || BALL_OPACITY.equals(key);
    }

    static final int INK = 0xff101010;

    void applyPanel(View panel) {
        var c = panel.getContext();
        boolean fallback = c instanceof OverlayService && !c.getSystemService(android.view.WindowManager.class)
                .isCrossWindowBlurEnabled();
        // Let the underlying app supply the hue. Keep the frosted layer achromatic.
        // Keep a luminance floor behind dark labels even over black video frames.
        int alpha = fallback ? Math.round(192 + (panelOpacity - 20) * .75f)
                : Math.round(126 + (panelOpacity - 20) * 1.12f);
        int[] colors = {tint(0xffffff,alpha+9), tint(0xfafafa,alpha), tint(0xf1f1f1,alpha+6)};
        var surface = new GradientDrawable(GradientDrawable.Orientation.TL_BR,colors);
        surface.setStroke(Ui.dp(c,1),0x28000000);
        surface.setCornerRadius(Ui.dp(c,CORNER));
        panel.setBackground(surface);
        panel.setClipToOutline(true);
    }

    private static int tint(int rgb, int alpha) { return (alpha << 24) | rgb; }

    void drawBall(Canvas canvas,int width,int height) {
        drawBall(canvas,width,height,0f,1f);
    }

    void drawBall(Canvas canvas,int width,int height,float tuck,float density) {
        float size = Math.min(width,height);
        if (size <= 0) return;
        float x = width/2f, y = height/2f;
        var paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        float rx = size*.48f*(1f-tuck)+1.5f*density*tuck;
        float ry = size*.48f*(1f-tuck)+HANDLE_LENGTH*.5f*density*tuck;
        int start = android.graphics.Color.argb(Math.round(100+155*tuck),153,153,153);
        int gray = 119+Math.round(31*tuck);
        int end = android.graphics.Color.argb(Math.round(133+122*tuck),gray,gray,gray);
        paint.setShader(new LinearGradient(0,0,width,height,start,end,Shader.TileMode.CLAMP));
        canvas.drawRoundRect(x-rx,y-ry,x+rx,y+ry,rx,rx,paint);
        if (tuck>=1f) return;
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        float stroke = size*.018f*(1f-tuck);
        paint.setStrokeWidth(stroke);
        paint.setColor(0x44ffffff);
        paint.setAlpha(Math.round(68*(1f-tuck)));
        canvas.drawRoundRect(x-rx+stroke/2,y-ry+stroke/2,x+rx-stroke/2,y+ry-stroke/2,rx,rx,paint);
        if (tuck>=.52f) return;
        paint.setColor(0xffffffff);
        paint.setAlpha(Math.round(255*(1f-tuck/.52f)));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(size*.041f);
        var arrow = new Path();
        arrow.moveTo(x,y-size*.23f);
        arrow.lineTo(x,y+size*.06f);
        arrow.moveTo(x-size*.115f,y-size*.04f);
        arrow.lineTo(x,y+size*.075f);
        arrow.lineTo(x+size*.115f,y-size*.04f);
        arrow.moveTo(x-size*.18f,y+size*.11f);
        arrow.quadTo(x-size*.18f,y+size*.2f,x-size*.12f,y+size*.2f);
        arrow.lineTo(x+size*.12f,y+size*.2f);
        arrow.quadTo(x+size*.18f,y+size*.2f,x+size*.18f,y+size*.11f);
        canvas.save();
        canvas.scale(1f-tuck,1f-tuck,x,y);
        canvas.drawPath(arrow,paint);
        canvas.restore();
    }
}
