package com.cyberxup.qingcun.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import static com.cyberxup.qingcun.ui.Controls.EASE;

/** Add row or grid content, then call finishContent() so the mark draws above it. */
public class SelectionTile extends FrameLayout {
    private final boolean mosaic;
    /** The mark remains laid out throughout both directions of the transition. */
    private static final class ChoiceMark extends View {
        final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Path tick = new android.graphics.Path();
        final int accent;
        float fraction;

        ChoiceMark(Context host,int accent) {
            super(host);
            this.accent = accent;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            canvas.scale(getWidth()/24f,getHeight()/24f);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            if (!isEnabled()) {
                paint.setColor(0xffb4b4b8);
                canvas.drawCircle(12,12,11.5f,paint);
                paint.setColor(0xffffffff);
                paint.setStrokeWidth(1.8f);
                canvas.drawLine(8,12,16,12,paint);
                return;
            }
            paint.setColor(0xffeeeeee);
            canvas.drawCircle(12,12,11.5f,paint);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(1);
            paint.setColor(0xffbcbcbc);
            canvas.drawCircle(12,12,11.5f,paint);
            if (fraction <= 0) return;
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(accent);
            canvas.drawCircle(12,12,12f*Math.min(1,fraction*2f),paint);
            float t = Math.max(0,(fraction-.28f)/.72f);
            if (t == 0) return;
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setColor(Controls.onAccent(accent));
            paint.setStrokeWidth(1.7f);
            tick.rewind();
            tick.moveTo(6.8f,12.7f);
            float first = Math.min(1,t*3);
            tick.lineTo(6.8f+4*first,12.7f+4.1f*first);
            if (t > 1f/3) {
                float second = (3*t-1)/2;
                tick.lineTo(10.8f+6.7f*second,16.8f-9.6f*second);
            }
            canvas.drawPath(tick,paint);
        }
    }

    private final ChoiceMark mark;
    private final android.graphics.drawable.GradientDrawable border;
    private final android.animation.ValueAnimator reveal = new android.animation.ValueAnimator();
    private final android.animation.ValueAnimator check = new android.animation.ValueAnimator();
    protected boolean showingMark, checked;
    public final boolean isChecked() { return checked; }
    private float exposure;

    public SelectionTile(Context host) { this(host,false,0xff0d0d0d); }

    public SelectionTile(Context host,boolean mosaic,int accent) {
        super(host);
        this.mosaic = mosaic;
        mark = new ChoiceMark(host,accent);
        border = Controls.shape(0,24,host);
        border.setStroke(Controls.dp(host,2),accent);
        border.setAlpha(0);
        if (mosaic) setForeground(border);
        reveal.setInterpolator(EASE);
        reveal.addUpdateListener(a -> showMark((float)a.getAnimatedValue()));
        check.setInterpolator(new android.view.animation.PathInterpolator(.3f,0f,.22f,1f));
        check.addUpdateListener(a -> showCheck((float)a.getAnimatedValue()));
        var lp = new LayoutParams(Controls.dp(host,24),Controls.dp(host,24),
                Gravity.END | (mosaic ? Gravity.TOP : Gravity.CENTER_VERTICAL));
        lp.setMarginEnd(Controls.dp(host,14));
        lp.topMargin = mosaic ? Controls.dp(host,14) : 0;
        addView(mark,lp);
        showMark(0);
    }

    // Content goes below the check even when the cell is recycled.
    public final void finishContent() { mark.bringToFront(); }

    private void showMark(float value) {
        exposure = value;
        mark.setAlpha(value);
        mark.setTranslationY(-Controls.dp(getContext(),6)*(1-value));
        float scale = .48f + .52f*value;
        mark.setScaleX(scale);
        mark.setScaleY(scale);
    }

    private void showCheck(float value) {
        mark.fraction = value;
        mark.invalidate();
        border.setAlpha(Math.round(value*255));
        float scale = mosaic ? 1f - .036f*value : 1f;
        setScaleX(scale);
        setScaleY(scale);
    }

    public final boolean setChoice(boolean visible,boolean chosen,boolean animate,int delay) {
        return setChoice(visible,chosen,true,animate,delay);
    }

    public final boolean setChoice(boolean visible,boolean chosen,boolean enabled,boolean animate,int delay) {
        chosen = visible && enabled && chosen;
        boolean changed = mark.isEnabled() != enabled;
        if (changed) {
            mark.setEnabled(enabled);
            mark.invalidate();
        }
        if (animate && showingMark == visible && checked == chosen) return changed;
        boolean run = animate && isLaidOut() && isShown() && android.animation.ValueAnimator.areAnimatorsEnabled();
        if (!run || showingMark != visible) {
            reveal.cancel();
            showingMark = visible;
            float target = visible ? 1f : 0f;
            if (run) {
                reveal.setFloatValues(exposure,target);
                reveal.setStartDelay(visible ? delay : 0);
                reveal.setDuration(visible ? 240 : 170);
                reveal.start();
            } else showMark(target);
        }
        if (!run || checked != chosen) {
            check.cancel();
            checked = chosen;
            float target = chosen ? 1f : 0f;
            if (run) {
                check.setFloatValues(mark.fraction,target);
                check.setStartDelay(delay);
                check.setDuration(chosen ? 250 : 190);
                check.start();
            } else showCheck(target);
        }
        return true;
    }

    @Override protected void onDetachedFromWindow() {
        reveal.cancel();
        check.cancel();
        showMark(showingMark ? 1f : 0f);
        showCheck(checked ? 1f : 0f);
        super.onDetachedFromWindow();
    }
    }
