package com.douyin.pocket;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.ProgressBar;

/** Short feedback shared by controls, cards and transient content. */
final class UiMotion {
    private static final PathInterpolator EASE = new PathInterpolator(.2f,.8f,.2f,1f);
    private UiMotion() {}

    // Track Android's pressed state, including keyboard input and scroll cancellation.
    static void press(View v) { press(v, .95f); }

    static void press(View v, float scale) {
        var states = new StateListAnimator();
        states.addState(new int[]{android.R.attr.state_enabled, android.R.attr.state_pressed}, scale(scale,85));
        states.addState(new int[0], scale(1f,155));
        v.setStateListAnimator(states);
    }

    private static ObjectAnimator scale(float target,int duration) {
        var animator = ObjectAnimator.ofPropertyValuesHolder((Object)null,
                PropertyValuesHolder.ofFloat(View.SCALE_X,target),
                PropertyValuesHolder.ofFloat(View.SCALE_Y,target));
        animator.setDuration(duration);
        animator.setInterpolator(EASE);
        return animator;
    }

    static void enabled(View v, boolean enabled, float dim) {
        float alpha = enabled ? 1f : dim;
        if (v.isEnabled() == enabled && (v.getAlpha() == alpha || canAnimate(v))) return;
        v.setEnabled(enabled);
        v.animate().cancel();
        if (canAnimate(v)) v.animate().alpha(alpha).setDuration(155).setInterpolator(EASE).start();
        else v.setAlpha(alpha);
    }

    static boolean canAnimate(View v) {
        return v.isLaidOut() && v.isShown() && ValueAnimator.areAnimatorsEnabled();
    }

    /** A transition boundary. Recreated rows with the same name move without fading. */
    static final class Card extends android.widget.LinearLayout {
        Card(android.content.Context context) {
            super(context);
            setOrientation(VERTICAL);
            setTransitionGroup(true);
        }
    }

    static final class PanelAction extends android.widget.Button {
        PanelAction(android.content.Context context) { super(context); }
    }

    static void change(ViewGroup root, Class<? extends View> rows, View... controls) {
        if (!canAnimate(root)) return;
        var motion = new TransitionSet();
        motion.addTransition(new Fade(Fade.OUT).setDuration(135));
        motion.addTransition(new Fade(Fade.IN).setDuration(195));
        motion.addTransition(new ChangeBounds().setDuration(215));
        if (rows != null) motion.addTarget(rows);
        if (root.getContext() instanceof OverlayService && rows == Card.class)
            motion.addTarget(PanelAction.class);
        for (View v : controls) motion.addTarget(v);
        motion.setInterpolator(EASE);
        TransitionManager.beginDelayedTransition(root,motion);
    }

    /** Let WindowManager composite each complete frame. The opaque decor stays at (0,0). */
    static class PageDialog extends android.app.Dialog {
        PageDialog(android.app.Activity host) {
            super(host,Ui.dark(host) ? R.style.PocketDark : R.style.AppTheme);
            Ui.edgeToEdge(getWindow());
            getWindow().setWindowAnimations(R.style.PageSlide);
        }

        @Override public void show() {
            super.show();
            getWindow().setLayout(-1,-1);
        }

        final void closePage() { dismiss(); }
    }

    static void visible(View v, boolean show) {
        if ((v.getVisibility() == View.VISIBLE) == show) return;
        if (v.getParent() instanceof ViewGroup group && canAnimate(group)) {
            // Keep the actual visibility and hit area in sync even on rapid edits.
            if (group instanceof android.widget.LinearLayout) {
                View[] children = new View[group.getChildCount()];
                for (int i=0;i<children.length;i++) children[i] = group.getChildAt(i);
                change(group,null,children);
            } else change(group,null,v);
        }
        v.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    // Draw-only entrance. Leave property transforms to the transfer and panel animators.
    static void enter(View v, int offsetDp) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        var motion = new android.view.animation.AnimationSet(true);
        motion.addAnimation(new android.view.animation.AlphaAnimation(.25f,1f));
        if (offsetDp != 0) motion.addAnimation(new android.view.animation.TranslateAnimation(
                0,0,Ui.dp(v.getContext(),offsetDp),0));
        motion.setInterpolator(EASE);
        motion.setDuration(offsetDp == 0 ? 155 : 215);
        v.startAnimation(motion);
    }

    static void pop(View v) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        var pulse = new android.view.animation.ScaleAnimation(.81f,1f,.81f,1f,
                android.view.animation.Animation.RELATIVE_TO_SELF,.5f,
                android.view.animation.Animation.RELATIVE_TO_SELF,.5f);
        pulse.setDuration(175);
        pulse.setInterpolator(EASE);
        v.startAnimation(pulse);
    }

    static void progress(ProgressBar bar,int value) {
        int next = Math.max(0,value);
        if (next != bar.getProgress()) bar.setProgress(next, next > bar.getProgress() && canAnimate(bar));
    }
}
