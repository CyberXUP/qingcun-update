package com.cyberxup.qingcun.ui;

import android.view.View;

/** A stationary tray and a moving arrow become a checked tray after the file is saved. */
public final class DownloadSymbol extends android.graphics.drawable.Drawable {
    private final android.graphics.Paint pen = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path tray = new android.graphics.Path();
    private final android.graphics.Path head = new android.graphics.Path();
    private final android.graphics.Path tick = new android.graphics.Path();
    private boolean done;

    public DownloadSymbol(int side, int color) {
        setBounds(0,0,side,side);
        pen.setColor(color);
        pen.setStyle(android.graphics.Paint.Style.STROKE);
        pen.setStrokeWidth(2.2f);
        pen.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        pen.setStrokeJoin(android.graphics.Paint.Join.ROUND);
        tray.moveTo(3.5f,16.5f);
        tray.lineTo(3.5f,18.5f);
        tray.quadTo(3.5f,21,6,21);
        tray.lineTo(18,21);
        tray.quadTo(20.5f,21,20.5f,18.5f);
        tray.lineTo(20.5f,16.5f);
        head.moveTo(7.5f,9);
        head.lineTo(12,13.5f);
        head.lineTo(16.5f,9);
        tick.moveTo(5.8f,9.5f);
        tick.lineTo(10.1f,13.8f);
        tick.lineTo(18.4f,4.8f);
    }

    public void setDone(boolean done) {
        if (this.done == done) return;
        this.done = done;
        invalidateSelf();
    }

    @Override public void draw(android.graphics.Canvas canvas) {
        int save = canvas.save();
        var b = getBounds();
        canvas.translate(b.left,b.top);
        canvas.scale(b.width()/24f,b.height()/24f);
        canvas.drawPath(tray,pen);
        if (done) {
            canvas.drawPath(tick,pen);
        } else if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            // Crossfade two arrows one pitch apart to keep the motion downward across the loop.
            float phase = (android.os.SystemClock.uptimeMillis() % 950L) / 950f;
            float incoming = Math.min(1f, phase * 2f);
            int alpha = pen.getAlpha();
            canvas.clipRect(0,0,24,19);
            drawArrow(canvas,12f * phase - 9f,Math.round(alpha * incoming));
            if (incoming < 1f)
                drawArrow(canvas,12f * phase + 3f,Math.round(alpha * (1f - incoming)));
            pen.setAlpha(alpha);
            if (getCallback() instanceof View v && v.isShown() && v.getWindowVisibility()==View.VISIBLE)
                v.postInvalidateOnAnimation();
        } else {
            drawArrow(canvas,0,pen.getAlpha());
        }
        canvas.restoreToCount(save);
    }

    private void drawArrow(android.graphics.Canvas canvas, float offset, int alpha) {
        int save = canvas.save();
        canvas.translate(0,offset);
        pen.setAlpha(alpha);
        canvas.drawLine(12,2.7f,12,13.5f,pen);
        canvas.drawPath(head,pen);
        canvas.restoreToCount(save);
    }

    @Override public void setAlpha(int alpha) { pen.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(android.graphics.ColorFilter filter) { pen.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
}
