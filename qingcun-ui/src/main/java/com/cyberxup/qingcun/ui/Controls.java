package com.cyberxup.qingcun.ui;

import android.animation.*;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;

/** Android Views. All colors are supplied by the host at binding time. */
public final class Controls {
    private Controls() {}
    public enum Tone { PRIMARY, NEUTRAL, DESTRUCTIVE }
    public static final int ACTION_RADIUS = 100;
    static final android.view.animation.PathInterpolator EASE =
            new android.view.animation.PathInterpolator(.2f,.8f,.2f,1f);

    public static int dp(Context c, float n) { return Math.round(c.getResources().getDisplayMetrics().density * n); }
    public static GradientDrawable shape(int color, float radius, Context c) {
        var d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(c, radius)); return d;
    }
    public static GradientDrawable outline(int fill, int stroke, float radius, Context c) {
        var d = shape(fill, radius, c); d.setStroke(dp(c, 1), stroke); return d;
    }
    public static LinearLayout column(Context c) { var l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }
    public static LinearLayout row(Context c) {
        var l = new LinearLayout(c); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l;
    }
    public static void press(View v, float scale) {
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

    public static void pill(Button b, Tone tone, int height, int accent, int ink, boolean dark) {
        Context c = b.getContext();
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setMinimumWidth(dp(c,44));
        press(b,.97f);
        int fill = switch (tone) {
            case PRIMARY -> accent;
            case DESTRUCTIVE -> 0xffba2624;
            case NEUTRAL -> dark ? 0xff333335 : 0xfff3f3f3;
        };
        int ripple = Color.luminance(fill) > .5 ? 0x18000000 : 0x30ffffff;
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple),shape(fill,ACTION_RADIUS,c),null));
        b.setTextColor(tone == Tone.NEUTRAL ? ink : onAccent(fill));
        b.setMinimumHeight(dp(c,height));
        b.setTextSize(16);
        b.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c,12),dp(c,4),dp(c,12),dp(c,4));
    }

    public static android.widget.ImageButton iconAction(Context c, int icon, String description, int ink, View.OnClickListener listener) {
        var b = new android.widget.ImageButton(c);
        int size = dp(c, 44);
        b.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        b.setContentDescription(description);
        b.setTooltipText(description);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(ink));
        b.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888), null,
                shape(Color.WHITE, ACTION_RADIUS, c)));
        b.setPadding(0, 0, 0, 0);
        b.setOnClickListener(listener);
        press(b,.95f);
        return b;
    }

    public static android.widget.Switch toggle(Context c,int accent,boolean dark,boolean large) {
        var control = new android.widget.Switch(c);
        control.setShowText(false);
        control.setSplitTrack(false);
        styleSwitch(control,accent,dark,large);
        control.setBackground(null);
        press(control, .96f);
        return control;
    }

    public static void styleSwitch(android.widget.Switch control,int active,boolean dark,boolean large) {
        Context c = control.getContext();
        int width = dp(c,large ? 52 : 42), height = dp(c,large ? 32 : 22);
        int edge = dp(c,large ? 4 : 2), side = dp(c,large ? 24 : 18);
        control.setSwitchMinWidth(width);
        control.setThumbTextPadding(0);
        var thumb = shape(Color.WHITE,100,c);
        thumb.setSize(side,side);
        control.setThumbDrawable(new android.graphics.drawable.InsetDrawable(thumb,0,edge,0,edge));
        // GradientDrawable.setPadding is API 29+. Switch reads these insets via getPadding.
        var track = new GradientDrawable() {
            @Override public boolean getPadding(android.graphics.Rect padding) {
                padding.set(edge,edge,edge,edge);
                return true;
            }
        };
        track.setColor(0xffc8c8cc);
        track.setCornerRadius(dp(c,100));
        track.setSize(width,height);
        control.setTrackDrawable(track);
        int[][] states = {{android.R.attr.state_checked}, {}};
        control.setThumbTintList(new ColorStateList(states,
                new int[]{onAccent(active), dark ? 0xff141414 : Color.WHITE}));
        control.setTrackTintList(new ColorStateList(states,
                new int[]{active, dark ? 0xff636366 : 0xffc9c9cd}));
    }


    public static int onAccent(int color) {
        return Color.luminance(color) > .179f ? Color.BLACK : Color.WHITE;
    }

}
