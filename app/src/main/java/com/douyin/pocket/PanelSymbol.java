package com.douyin.pocket;

import com.cyberxup.qingcun.ui.DownloadSymbol;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

/** Rounded monochrome marks on the same 24-unit grid as the library download symbol. */
final class PanelSymbol extends Drawable {
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final boolean parsing;

    static Drawable create(PanelStatus status, int side, int color) {
        if (status == PanelStatus.DOWNLOADING || status == PanelStatus.SAVED) {
            var download = new DownloadSymbol(side, color);
            download.setDone(status == PanelStatus.SAVED);
            return download;
        }
        return new PanelSymbol(status, side, color);
    }

    private PanelSymbol(PanelStatus status, int side, int color) {
        setBounds(0, 0, side, side);
        pen.setColor(color);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(2f);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        parsing = status == PanelStatus.PARSING;
        switch (status) {
            case FAILED, CANCELLED, PAUSED, WAITING -> {
                path.addCircle(12, 12, 9.25f, Path.Direction.CW);
                if (status == PanelStatus.FAILED) {
                    line(12, 7.4f, 12, 12.4f);
                    line(12, 16.3f, 12, 16.4f);
                } else if (status == PanelStatus.CANCELLED) {
                    line(9, 9, 15, 15);
                    line(9, 15, 15, 9);
                } else if (status == PanelStatus.PAUSED) {
                    line(9.6f, 8.6f, 9.6f, 15.4f);
                    line(14.4f, 8.6f, 14.4f, 15.4f);
                } else {
                    line(12, 6.8f, 12, 12);
                    path.lineTo(15.5f, 14.2f);
                }
            }
            case LOGIN -> {
                path.addCircle(12, 7.5f, 4.25f, Path.Direction.CW);
                path.moveTo(4, 20.5f);
                path.cubicTo(4, 13, 20, 13, 20, 20.5f);
            }
            case CHOOSING -> {
                line(3, 7.5f, 6, 7.5f);
                path.addCircle(8.5f, 7.5f, 2.5f, Path.Direction.CW);
                line(11, 7.5f, 21, 7.5f);
                line(3, 16.5f, 13, 16.5f);
                path.addCircle(15.5f, 16.5f, 2.5f, Path.Direction.CW);
                line(18, 16.5f, 21, 16.5f);
            }
            case LINK, READING, EMPTY -> {
                // Two opposing open links and a short connector.
                line(9.4f, 6.1f, 11.1f, 4.4f);
                path.cubicTo(16.9f, -1.4f, 25.4f, 7.1f, 19.6f, 12.9f);
                path.lineTo(17.9f, 14.6f);
                line(14.6f, 17.9f, 12.9f, 19.6f);
                path.cubicTo(7.1f, 25.4f, -1.4f, 16.9f, 4.4f, 11.1f);
                path.lineTo(6.1f, 9.4f);
                line(8.6f, 15.4f, 15.4f, 8.6f);
            }
            case PARSING -> path.addArc(3, 3, 21, 21, -90, 268);
            default -> throw new IllegalArgumentException(status.name());
        }
    }

    private void line(float x, float y, float endX, float endY) {
        path.moveTo(x, y);
        path.lineTo(endX, endY);
    }

    @Override public void draw(Canvas canvas) {
        int save = canvas.save();
        var b = getBounds();
        canvas.translate(b.left, b.top);
        canvas.scale(b.width()/24f, b.height()/24f);
        if (parsing && ValueAnimator.areAnimatorsEnabled()) {
            canvas.rotate((SystemClock.uptimeMillis() % 900L) * .4f, 12, 12);
            if (getCallback() instanceof View v && v.isShown() && v.getWindowVisibility() == View.VISIBLE)
                v.postInvalidateOnAnimation();
        }
        canvas.drawPath(path, pen);
        canvas.restoreToCount(save);
    }

    @Override public void setAlpha(int alpha) { pen.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { pen.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
