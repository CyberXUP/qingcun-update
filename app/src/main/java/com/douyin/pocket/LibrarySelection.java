package com.douyin.pocket;

import android.content.Context;
import android.view.View;
import android.view.animation.PathInterpolator;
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

    static class Tile extends com.cyberxup.qingcun.ui.SelectionTile {
        Tile(Context host,boolean mosaic) { super(host,mosaic,Ui.accent(host)); }
    }
}
