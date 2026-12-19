package com.douyin.pocket;

import android.app.Activity;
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
import android.widget.TextView;

/** Shared colors and controls. */
final class Ui {
    static final int BG = Color.WHITE, CARD = Color.WHITE, TEXT = Color.rgb(22,22,23),
            MUTED = Color.rgb(109,109,113),
            ORANGE = Color.rgb(214,110,24), LINE = Color.rgb(229,229,232), SOFT = Color.rgb(245,245,246),
            RED = Color.rgb(205,58,58), GREEN = Color.rgb(28,150,96);
    static final String ACCENT = "accent_index";
    static final String[] COLOR_NAMES = {"蓝色","青色","绿色","青柠绿","黄色","橙色","粉色","洋红色","紫色","黑色"};
    static final int[] COLORS = {0xff365fe5,0xff00aeef,0xff00b99b,0xffb9d800,0xffffcc38,
            0xffff895e,0xffef6caa,0xffda65cf,0xff9c5cf7,0xff0d0d0d};
    private static final int BLACK_ACCENT = 9;
    static int platformIcon(String platform) {
        return switch (platform) {
            case "douyin" -> R.drawable.ic_douyin;
            case "bili" -> R.drawable.ic_bili;
            case "xhs" -> R.drawable.ic_xhs;
            default -> R.drawable.ic_globe;
        };
    }

    static int accentIndex(Context c) {
        int index = c.getSharedPreferences("pocket", Context.MODE_PRIVATE).getInt(ACCENT, BLACK_ACCENT);
        return index >= 0 && index < COLORS.length ? index : BLACK_ACCENT;
    }
    static int accent(Context c) {
        int color = COLORS[accentIndex(c)];
        return color == COLORS[BLACK_ACCENT] && dark(c) ? 0xfff5f5f5 : color;
    }

    static int onAccent(int color) {
        return Color.luminance(color) > .179f ? Color.BLACK : Color.WHITE;
    }

    static final String THEME = "theme_mode";
    static int themeMode(Context c) {
        return c.getSharedPreferences("pocket", Context.MODE_PRIVATE).getInt(THEME, 0);
    }
    static boolean dark(Context c) {
        if (c instanceof OverlayService) return false;
        return switch (themeMode(c)) {
            case 1 -> false;
            case 2 -> true;
            default -> (c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        };
    }
    static int bg(Context c) { return dark(c) ? 0xFF101010 : BG; }
    static int cardColor(Context c) { return c instanceof OverlayService ? 0x21ffffff : dark(c) ? 0xFF1D1D1E : CARD; }
    static int ink(Context c) { return dark(c) ? 0xFFF5F5F5 : TEXT; }
    static int muted(Context c) { return c instanceof OverlayService ? 0xff242424 : dark(c) ? 0xFFABABAE : MUTED; }
    static int line(Context c) { return c instanceof OverlayService ? 0x24000000 : dark(c) ? 0xFF38383A : LINE; }
    static int soft(Context c) { return dark(c) ? 0xFF29292B : SOFT; }
    static int warning(Context c) { return ink(c); }
    static int success(Context c) { return ink(c); }
    static void styleDownloadProgress(android.widget.ProgressBar bar) {
        Context c = bar.getContext();
        int track = dark(c) ? 0xffa5a5a5 : 0x26000000;
        // Scale the whole rounded shape. Clipping it at the current level leaves a square tip.
        var level = new android.graphics.drawable.ScaleDrawable(shape(Color.BLACK,8,c),Gravity.START,1f,-1f);
        var layers = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{shape(track,8,c),level});
        layers.setId(0,android.R.id.background);
        layers.setId(1,android.R.id.progress);
        bar.setProgressDrawable(layers);
        bar.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v,android.graphics.Outline outline) {
                outline.setRoundRect(0,0,v.getWidth(),v.getHeight(),v.getHeight()/2f);
            }
        });
        bar.setClipToOutline(true);
        var fill = ColorStateList.valueOf(Color.BLACK);
        bar.setProgressTintList(fill);
        bar.setIndeterminateTintList(fill);
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(track));
    }
    static int dp(Context c, float n) { return Math.round(c.getResources().getDisplayMetrics().density * n); }
    static GradientDrawable shape(int color, float radius, Context c) {
        var d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(c, radius)); return d;
    }
    static GradientDrawable outline(int fill, int stroke, float radius, Context c) {
        var d = shape(fill, radius, c); d.setStroke(dp(c, 1), stroke); return d;
    }
    static LinearLayout column(Context c) { var l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }
    static LinearLayout row(Context c) {
        var l = new LinearLayout(c); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l;
    }
    static LinearLayout card(Context c) {
        var l = new UiMotion.Card(c); l.setPadding(dp(c,16),dp(c,14),dp(c,16),dp(c,14)); l.setBackground(outline(cardColor(c), line(c), CARD_RADIUS, c));
        var p = new LinearLayout.LayoutParams(-1,-2); p.bottomMargin = dp(c,12); l.setLayoutParams(p); return l;
    }
    static TextView text(Context c, String value, int size, int color) {
        var t = new TextView(c); t.setText(value); t.setTextColor(color); t.setTextSize(size); t.setLineSpacing(dp(c,3),1);
        return t;
    }
    static TextView heading(Context c, String value, int size) {
        var t = text(c,value,size,ink(c)); t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL)); return t;
    }
    static TextView label(Context c, String value) {
        var t = text(c,value,12,muted(c)); t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL)); return t;
    }
    static void gap(LinearLayout l, int n) { var v = new View(l.getContext()); l.addView(v, new LinearLayout.LayoutParams(1,dp(l.getContext(),n))); }
    static View divider(Context c) {
        var v = new View(c); v.setBackgroundColor(line(c));
        var p = new LinearLayout.LayoutParams(-1, Math.max(1, dp(c,1)/2 + 1)); p.topMargin = dp(c,10); p.bottomMargin = dp(c,10); v.setLayoutParams(p); return v;
    }
    static final int CARD_RADIUS = 20;
    static final int ACTION_RADIUS = 100;

    static Button action(Context c, String label, boolean primary, Runnable run) {
        return action(new Button(c),label,primary,run);
    }

    static Button action(Button b, String label, boolean primary, Runnable run) {
        b.setText(label);
        styleAction(b, primary);
        b.setOnClickListener(v -> run.run());
        return b;
    }

    private static void styleAction(Button b, boolean primary) {
        Context c = b.getContext();
        b.setAllCaps(false);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextSize(13);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setMinimumWidth(dp(c, 44));
        b.setMinimumHeight(dp(c, 44));
        int pad = dp(c, c instanceof OverlayService ? 9 : 14);
        int color = accent(c);
        b.setTextColor(primary ? onAccent(color) : ink(c));
        b.setShadowLayer(0,0,0,0);
        actionBackground(b, primary, primary ? color : cardColor(c));
        b.setPadding(pad, dp(c, 5), pad, dp(c, 5));
        UiMotion.press(b, .97f);
    }

    static void transparentAction(Button b) {
        actionBackground(b, false, Color.TRANSPARENT);
    }

    private static void actionBackground(Button b, boolean primary, int color) {
        actionBackground(b, primary, color, dp(b.getContext(), 5));
    }

    private static void actionBackground(Button b, boolean primary, int color, int inset) {
        Context c = b.getContext();
        var fill = primary ? shape(color, ACTION_RADIUS, c) : outline(color, line(c), ACTION_RADIUS, c);
        // Inset just the surface. Keep the entire row available for touch and keyboard focus.
        var surface = new android.graphics.drawable.InsetDrawable(fill, 0, inset, 0, inset);
        var mask = color == Color.TRANSPARENT ? new android.graphics.drawable.InsetDrawable(
                shape(Color.WHITE,ACTION_RADIUS,c),0,inset,0,inset) : null;
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(primary ? 0x33ffffff : 0x17000000), surface, mask));
    }

    static Button pageButton(Context c, String label, boolean primary, Runnable run) {
        var b = action(c, label, primary, run);
        // A 40dp pill inside a 48dp touch target, with room for larger system fonts.
        actionBackground(b, primary, primary ? accent(c) : cardColor(c), dp(c, 4));
        b.setMinimumHeight(dp(c, 48));
        b.setTextSize(15);
        b.setPadding(dp(c,16),dp(c,10),dp(c,16),dp(c,10));
        var layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(c, 2);
        b.setLayoutParams(layout);
        return b;
    }

    static android.widget.ImageButton iconAction(Context c, int icon, String description, Runnable run) {
        return iconAction(c,icon,description,v -> run.run());
    }

    static android.widget.ImageButton iconAction(Context c, int icon, String description, View.OnClickListener listener) {
        var b = new android.widget.ImageButton(c);
        int size = dp(c, 44);
        b.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        b.setContentDescription(description);
        b.setTooltipText(description);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(ink(c)));
        b.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22888888), null,
                shape(Color.WHITE, ACTION_RADIUS, c)));
        b.setPadding(0, 0, 0, 0);
        b.setOnClickListener(listener);
        UiMotion.press(b);
        return b;
    }

    // An inset hairline remains visible even when a parent clips an elevation shadow.
    static GradientDrawable floatingShape(Context c,int fill) {
        var surface = shape(fill,32,c);
        int edge = dark(c) ? 0x26ffffff : 0x13000000;
        surface.setStroke(Math.max(1,dp(c,.6f)),edge);
        return surface;
    }

    static void floatingSurface(View v) {
        Context c = v.getContext();
        v.setBackground(floatingShape(c,cardColor(c)));
        v.setElevation(dp(c,6));
        v.setOutlineSpotShadowColor(0x39000000);
        v.setOutlineAmbientShadowColor(0x24000000);
    }

    static LinearLayout pairedActions(View left, View right) {
        Context c = left.getContext();
        var pair = row(c);
        pair.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        floatingSurface(pair);
        pair.addView(left,dp(c,44),dp(c,48));
        pair.addView(right,dp(c,44),dp(c,48));
        return pair;
    }

    static Button chip(Context c, String label, Runnable run) {
        return action(c, label, false, run);
    }

    static void select(Button b, boolean selected) {
        if (b.isSelected() == selected) return;
        b.setSelected(selected);
        styleAction(b, selected);
        if (UiMotion.canAnimate(b)) UiMotion.enter(b,0);
    }

    static Button button(Context c, String label, boolean primary, Runnable run) {
        var b = action(c, label, primary, run);
        var p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(c, 6);
        b.setLayoutParams(p);
        return b;
    }

    static void showDialog(android.app.AlertDialog dialog) {
        if (dialog.getWindow() != null)
            dialog.getWindow().setWindowAnimations(android.R.style.Animation_Dialog);
        dialog.show();
        Context c = dialog.getContext();
        if (dialog.getWindow() != null)
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.InsetDrawable(
                    shape(cardColor(c), CARD_RADIUS, c), dp(c, 12)));
        for (int id : new int[]{-1, -2, -3}) {
            var b = dialog.getButton(id);
            if (b == null || b.getVisibility() != View.VISIBLE) continue;
            styleAction(b, id == android.content.DialogInterface.BUTTON_POSITIVE);
            b.setPadding(dp(c, 9), dp(c, 5), dp(c, 9), dp(c, 5));
            if (b.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams p) {
                p.setMarginStart(dp(c, 4));
                p.height = -2;
                b.setLayoutParams(p);
            }
        }
    }

    static android.widget.Switch toggle(Context c) {
        var control = new android.widget.Switch(c);
        control.setShowText(false);
        control.setSplitTrack(false);
        control.setSwitchMinWidth(dp(c, 42));
        control.setThumbTextPadding(0);
        var thumb = shape(Color.WHITE, 100, c);
        thumb.setSize(dp(c, 18), dp(c, 18));
        control.setThumbDrawable(new android.graphics.drawable.InsetDrawable(thumb, 0, dp(c, 2), 0, dp(c, 2)));
        var track = shape(0xffc8c8cc, 100, c);
        track.setSize(dp(c, 42), dp(c, 22));
        int edge = dp(c, 2);
        track.setPadding(edge, edge, edge, edge);
        control.setTrackDrawable(track);
        tintSwitch(control,c);
        control.setBackground(null);
        UiMotion.press(control, .96f);
        return control;
    }

    static void tintSwitch(android.widget.Switch control, Context c) {
        int active = accent(c);
        int[][] states = {{android.R.attr.state_checked}, {}};
        control.setThumbTintList(new ColorStateList(states,
                new int[]{onAccent(active), dark(c) ? 0xff141414 : Color.WHITE}));
        control.setTrackTintList(new ColorStateList(states,
                new int[]{active, dark(c) ? 0xff636366 : 0xffc9c9cd}));
    }


    // Full-page content handles bar, cutout and IME insets itself on every OS version.
    static void edgeToEdge(android.view.Window window) {
        if (android.os.Build.VERSION.SDK_INT < 35) window.setDecorFitsSystemWindows(false);
    }

    static void insets(Activity activity, View root) {
        root.setOnApplyWindowInsetsListener((v,w) -> {
            var bars=w.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
            v.setPadding(bars.left+dp(activity,18), bars.top+dp(activity,14), bars.right+dp(activity,18),bars.bottom+dp(activity,12));
            return w;
        });
    }
}
