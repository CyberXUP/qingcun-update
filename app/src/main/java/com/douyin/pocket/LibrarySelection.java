package com.douyin.pocket;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;

/** The two libraries share the same selection, stagger and toolbar motion. */
final class LibrarySelection {
    private LibrarySelection() {}
    private static final PathInterpolator EASE = new PathInterpolator(.2f,.8f,.2f,1f);

    static int delay(int position) { return Math.min(position,7)*19; }

    static void swapBar(View view,boolean show) {
        view.setImportantForAccessibility(show ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO :
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        view.animate().cancel();
        if (!UiMotion.canAnimate((View)view.getParent())) {
            view.setVisibility(show ? View.VISIBLE : View.GONE);
            view.setTranslationY(0);
            view.setAlpha(1);
            return;
        }
        if (show && view.getVisibility() != View.VISIBLE) {
            view.setTranslationY(Ui.dp(view.getContext(),16));
            view.setAlpha(0f);
            view.setVisibility(View.VISIBLE);
        }
        view.animate().alpha(show ? 1f : 0f).translationY(show ? 0 : Ui.dp(view.getContext(),14))
                .setDuration(show ? 245 : 145).setInterpolator(EASE)
                .withEndAction(() -> { if (!show) view.setVisibility(View.GONE); }).start();
    }

    /** Draw the four missing edges in the vector's viewport, keeping the check stationary. */
    static final class SelectAllButton extends ImageButton {
        private final android.graphics.Paint edge = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.animation.ValueAnimator motion = android.animation.ValueAnimator.ofFloat(0f,1f);
        private float progress;
        private final boolean standalone;

        SelectAllButton(Context host,Runnable toggle) {
            this(host,toggle,true);
        }

        SelectAllButton(Context host,Runnable toggle,boolean standalone) {
            super(host);
            this.standalone = standalone;
            setImageResource(R.drawable.ic_select_all);
            setScaleType(ImageView.ScaleType.CENTER);
            setPadding(0,0,0,0);
            if (standalone) Ui.floatingSurface(this);
            else setBackground(null);
            UiMotion.press(this);
            edge.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            edge.setStrokeWidth(1.85f);
            setInk(Ui.ink(host));
            motion.setDuration(260);
            motion.setInterpolator(new android.view.animation.PathInterpolator(.35f,0f,.2f,1f));
            motion.addUpdateListener(a -> {
                progress = (float)a.getAnimatedValue();
                invalidate();
            });
            setOnClickListener(v -> toggle.run());
        }

        private void setInk(int color) {
            edge.setColor(color);
            setImageTintList(android.content.res.ColorStateList.valueOf(color));
        }

        void showFull(boolean full) {
            if (isSelected() == full) return;
            setSelected(full);
            Context host = getContext();
            if (standalone) {
                setBackground(Ui.floatingShape(host,full ? Ui.accent(host) : Ui.cardColor(host)));
                setInk(full ? Ui.onAccent(Ui.accent(host)) : Ui.ink(host));
            } else {
                setInk(full ? Ui.accent(host) : Ui.ink(host));
            }
            motion.cancel();
            if (!UiMotion.canAnimate(this)) {
                settle();
            } else {
                motion.setFloatValues(progress,full ? 1f : 0f);
                motion.start();
            }
        }

        private void settle() {
            motion.cancel();
            progress = isSelected() ? 1f : 0f;
            invalidate();
        }

        @Override protected void onDetachedFromWindow() {
            settle();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            if (progress <= 0f || getDrawable() == null) return;
            int save = canvas.save();
            canvas.concat(getImageMatrix());
            var bounds = getDrawable().getBounds();
            canvas.scale(bounds.width()/24f,bounds.height()/24f);
            // Each 7-unit gap closes from both ends. Overlap the existing round caps slightly.
            float reach = 3.5f * progress;
            for (int i=0;i<4;i++) {
                canvas.drawLine(8.25f,3.25f,8.5f+reach,3.25f,edge);
                canvas.drawLine(15.75f,3.25f,15.5f-reach,3.25f,edge);
                canvas.rotate(90,12,12);
            }
            canvas.restoreToCount(save);
        }
    }

    /** The mark remains laid out throughout both directions of the transition. */
    private static final class ChoiceMark extends View {
        final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Path tick = new android.graphics.Path();
        final int accent;
        float fraction;

        ChoiceMark(Context host) {
            super(host);
            accent = Ui.accent(host);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            canvas.scale(getWidth()/24f,getHeight()/24f);
            paint.setStyle(android.graphics.Paint.Style.FILL);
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
            paint.setColor(Ui.onAccent(accent));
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

    static class Tile extends FrameLayout {
        private final ChoiceMark mark;
        private final android.graphics.drawable.GradientDrawable border;
        private final android.animation.ValueAnimator reveal = new android.animation.ValueAnimator();
        private final android.animation.ValueAnimator check = new android.animation.ValueAnimator();
        boolean showingMark, checked;
        private float exposure;

        Tile(Context host,boolean mosaic) {
            super(host);
            mark = new ChoiceMark(host);
            border = Ui.shape(0,24,host);
            border.setStroke(Ui.dp(host,2),Ui.accent(host));
            border.setAlpha(0);
            if (mosaic) setForeground(border);
            reveal.setInterpolator(EASE);
            reveal.addUpdateListener(a -> showMark((float)a.getAnimatedValue()));
            check.setInterpolator(new android.view.animation.PathInterpolator(.3f,0f,.22f,1f));
            check.addUpdateListener(a -> showCheck((float)a.getAnimatedValue()));
            var lp = new LayoutParams(Ui.dp(host,24),Ui.dp(host,24),
                    Gravity.END | (mosaic ? Gravity.TOP : Gravity.CENTER_VERTICAL));
            lp.setMarginEnd(Ui.dp(host,14));
            lp.topMargin = mosaic ? Ui.dp(host,14) : 0;
            addView(mark,lp);
            showMark(0);
        }

        // Content goes below the check even when the cell is recycled.
        final void finishContent() { mark.bringToFront(); }

        private void showMark(float value) {
            exposure = value;
            mark.setAlpha(value);
            mark.setTranslationY(-Ui.dp(getContext(),6)*(1-value));
            float scale = .48f + .52f*value;
            mark.setScaleX(scale);
            mark.setScaleY(scale);
        }

        private void showCheck(float value) {
            mark.fraction = value;
            mark.invalidate();
            border.setAlpha(Math.round(value*255));
            float scale = 1f - .036f*value;
            setScaleX(scale);
            setScaleY(scale);
        }

        final boolean setChoice(boolean selectable,boolean chosen,boolean animate,int delay) {
            if (animate && showingMark == selectable && checked == chosen) return false;
            boolean run = animate && UiMotion.canAnimate(this);
            if (!run || showingMark != selectable) {
                reveal.cancel();
                showingMark = selectable;
                float target = selectable ? 1f : 0f;
                if (run) {
                    reveal.setFloatValues(exposure,target);
                    reveal.setStartDelay(selectable ? delay : 0);
                    reveal.setDuration(selectable ? 240 : 170);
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
}
