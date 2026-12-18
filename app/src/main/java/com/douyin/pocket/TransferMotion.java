package com.douyin.pocket;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;

/** Motion between the quality picker, live transfer controls and removal. */
final class TransferMotion {
    private static final PathInterpolator EASE = new PathInterpolator(.25f,.1f,.22f,1f);
    private TransferMotion() {}
    static String tag(MediaInfo media) { return "controls:" + media.key(); }

    static void start(View source, MediaInfo media, Runnable save) {
        if (!source.isLaidOut() || !ValueAnimator.areAnimatorsEnabled()) { save.run(); return; }
        View root = source.getRootView();
        int[] origin = new int[2];
        source.getLocationInWindow(origin);
        save.run();
        // Saving synchronously replaces the picker with a new task row in this window.
        LinearLayout pair = root.findViewWithTag(tag(media));
        if (pair == null || pair.isLaidOut()) return;
        View slot = (View)pair.getParent();
        pair.getLayoutParams().width = pair.getLayoutParams().height = Ui.dp(pair.getContext(),44);
        pair.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
        slot.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v,int l,int t,int r,int b,int ol,int ot,int or,int ob) {
                slot.removeOnLayoutChangeListener(this);
                expand(pair,origin);
            }
        });
    }

    private static void expand(LinearLayout pair, int[] origin) {
        Context c = pair.getContext();
        int[] end = new int[2];
        pair.getLocationInWindow(end);
        int size = Ui.dp(c,44);
        int dx = origin[0] - end[0];
        int dy = origin[1] - end[1];
        var cancel = (ImageView)pair.getChildAt(0);
        var pause = (ImageView)pair.getChildAt(1);
        var glyph = (Glyph)pause.getDrawable();
        int accent = Ui.accent(c), inverse = Ui.onAccent(accent), ink = Ui.ink(c);
        var surface = Ui.shape(accent,24,c);
        pair.setBackground(surface);
        pair.setClipToOutline(true);
        var colors = new android.animation.ArgbEvaluator();
        int fill = Ui.cardColor(c), border = Ui.line(c);
        var anim = ValueAnimator.ofFloat(0,1);
        anim.setDuration(360);
        anim.setInterpolator(EASE);
        anim.addUpdateListener(a -> {
            float f = a.getAnimatedFraction();
            var lp = pair.getLayoutParams();
            lp.width = size + Math.round(size*f);
            lp.height = size + Math.round(Ui.dp(c,4)*f);
            pair.setLayoutParams(lp);
            pair.setTranslationX(dx*(1-f));
            pair.setTranslationY(dy*(1-f));
            cancel.setTranslationX((size-lp.width/2f)*.9f);
            float blend = Math.max(0,(f-.35f)/.65f);
            surface.setColor((int)colors.evaluate(blend,accent,fill));
            surface.setStroke(Ui.dp(c,1),(int)colors.evaluate(blend,accent,border));
            var tint = ColorStateList.valueOf(blend < .28f ? inverse : ink);
            pause.setImageTintList(tint);
            cancel.setImageTintList(tint);
            cancel.setAlpha(Math.max(0,(f-.46f)/.54f));
            cancel.setScaleX(.65f+.35f*f);
            cancel.setScaleY(.65f+.35f*f);
            glyph.open(f);
        });
        anim.start();
    }

    // Keep the outgoing views alive while the service removes the task from its model.
    static boolean removing(LinearLayout list, View heading, boolean keepHeading, Runnable refresh) {
        if (!ValueAnimator.areAnimatorsEnabled() || !list.isShown()) return false;
        boolean busy = false;
        for (int i=0;i<list.getChildCount();i++) {
            View card = list.getChildAt(i);
            if (!(card.getTag(R.id.transfer_task) instanceof DownloadTask task) || !task.userCancelled
                    || !card.isShown() || !card.isLaidOut()) continue;
            busy = true;
            if (card.getTag(R.id.transfer_exit)!=null) continue;
            card.setTag(R.id.transfer_exit,true);
            disable(card);
            View title = keepHeading ? null : heading;
            int drift = Ui.dp(card.getContext(),10);
            var lp = (LinearLayout.LayoutParams)card.getLayoutParams();
            View next = i+1 < list.getChildCount() ? list.getChildAt(i+1) : null;
            int gap = next == null ? 0 : ((LinearLayout.LayoutParams)next.getLayoutParams()).topMargin;
            int space = card.getHeight() + gap;
            var anim = ValueAnimator.ofFloat(0,1);
            anim.setDuration(420);
            anim.setInterpolator(new PathInterpolator(.33f,0,.28f,1));
            anim.addUpdateListener(a -> {
                float t = a.getAnimatedFraction();
                float alpha = 1-t;
                card.setAlpha(alpha);
                card.setTranslationY(-drift*t);
                if (title != null) {
                    title.setAlpha(alpha);
                    title.setTranslationY(-drift*t);
                } else if (next != null) {
                    // Move subsequent rows into the gap without resizing the outgoing card.
                    float move = Math.max(0,(t-.52f)/.48f);
                    lp.bottomMargin = -Math.round(space*move*move*(3-2*move));
                    card.setLayoutParams(lp);
                }
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) {
                    card.setVisibility(View.GONE);
                    if (title != null) {
                        title.setVisibility(View.GONE);
                        title.setAlpha(1f);
                        title.setTranslationY(0);
                    }
                    if (list.isAttachedToWindow()) refresh.run();
                }
            });
            anim.start();
        }
        return busy;
    }

    private static void disable(View v) {
        v.setEnabled(false);
        if (v instanceof ViewGroup g) for (int i=0;i<g.getChildCount();i++) disable(g.getChildAt(i));
    }

    /** Two bars meet along the centre seam of a 15 by 18 dp play triangle. */
    static final class Glyph extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final int size;
        private float open = 1, play;
        private ValueAnimator change;
        Glyph(Context c,boolean paused) {
            size = Ui.dp(c,24);
            play = paused ? 1 : 0;
            paint.setColor(Color.WHITE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }
        void open(float t) { open=t; invalidateSelf(); }
        void paused(boolean paused) {
            if (change != null) change.cancel();
            float target = paused ? 1 : 0;
            if (!ValueAnimator.areAnimatorsEnabled()) { play=target; invalidateSelf(); return; }
            change = ValueAnimator.ofFloat(play,target);
            change.setDuration(235);
            change.setInterpolator(EASE);
            change.addUpdateListener(a -> { play=(float)a.getAnimatedValue(); invalidateSelf(); });
            change.start();
        }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public void setTintList(ColorStateList tint) {
            paint.setColor(tint==null ? Color.WHITE : tint.getDefaultColor());
            invalidateSelf();
        }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public void draw(Canvas canvas) {
            canvas.save();
            var b=getBounds();
            canvas.translate(b.exactCenterX(),b.exactCenterY());
            canvas.scale(b.width()/24f,b.height()/24f);
            int alpha=paint.getAlpha();
            float mix=Math.min(1,open*1.55f);
            if (mix<1) {
                canvas.save();
                canvas.scale(1-.34f*mix,1-.34f*mix);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.75f);
                paint.setAlpha(Math.round(alpha*(1-mix)));
                path.rewind();
                path.moveTo(0,-8.25f); path.lineTo(0,2.75f);
                path.moveTo(-5.5f,-2.75f); path.lineTo(0,2.75f); path.lineTo(5.5f,-2.75f);
                path.moveTo(-7.33f,7.33f); path.lineTo(7.33f,7.33f);
                canvas.drawPath(path,paint);
                canvas.restore();
            }
            paint.setAlpha(Math.round(alpha*mix));
            paint.setStyle(Paint.Style.FILL_AND_STROKE);
            paint.setStrokeWidth(1.55f);
            float scale=.6f+.4f*mix;
            canvas.scale(scale,scale);
            float t=play;
            path.rewind();
            float mid=-.1f;
            path.moveTo(-4-t*2,-5.7f-2.4f*t);
            path.lineTo(-2.5f+(2.5f+mid)*t,-5.7f+.95f*t);
            path.lineTo(-2.5f+(2.5f+mid)*t,5.7f-.95f*t);
            path.lineTo(-4-t*2,5.7f+2.4f*t);
            path.close();
            path.moveTo(2.5f-(2.5f-mid)*t,-5.7f+.95f*t);
            path.lineTo(4+4.3f*t,-5.7f*(1-t));
            path.lineTo(4+4.3f*t,5.7f*(1-t));
            path.lineTo(2.5f-(2.5f-mid)*t,5.7f-.95f*t);
            path.close();
            canvas.drawPath(path,paint);
            paint.setAlpha(alpha);
            canvas.restore();
        }
    }
}
