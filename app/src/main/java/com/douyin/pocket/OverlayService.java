package com.douyin.pocket;

import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.IBinder;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Floating ball plus a top panel. During automatic resolve/download the panel is a narrow, non-focusable
 * progress strip with a small expand handle; it expands by itself only when the user must decide
 * (manual choice, preferred quality missing, login) and stays open until dismissed.
 * Clipboard is read only while the panel window holds focus. Login opens a full-screen Activity.
 */
public final class OverlayService extends Service {
    static final String LAUNCH = "com.douyin.pocket.LAUNCH_OVERLAY";
    private LaunchRipple ripple;
    static final String EXTRA_SHARED_URL = "shared_url";
    private PocketApp app;
    private WindowManager wm;
    private final Runnable updateBounds = this::updateOverlayBounds;
    private Ball bubble;
    private WindowManager.LayoutParams params;
    private FocusPanel panel;
    private android.app.Dialog glassWindow;
    private final java.util.function.Consumer<Boolean> blurChanged = enabled -> {
        if (panel != null) this.look.applyPanel(panel);
    };
    private WindowManager.LayoutParams panelParams;
    private Integer panelX, panelY;
    private OverlayAppearance look;
    private static final long BALL_IDLE_MS = 3 * 60_000L;
    private boolean tucked, dockRight, touchingBall;
    private android.animation.ValueAnimator dockAnimation, snapAnimation, dismissAnimation;
    private float dockProgress;
    private boolean missingClipboard;
    private ShareLink clipboardLink;
    private ShareLink pendingDouyinPrompt;
    private boolean expanded, focusable, readOnFocus;
    private DownloadSummary summary = new DownloadSummary(false, false, false, -1, "");
    private final Runnable hideClipboardHint = () -> {
        if (missingClipboard && !expanded && visibleUpdate() == null) dismiss();
    };
    private final Runnable tuckBall = () -> {
        if (bubble != null && !touchingBall && !summary.running() && !this.closingPanel) setTucked(true);
    };
    /** Last decision context that auto-expanded the panel; the user may collapse it without it reopening. */
    private String expandedFor = "";
    /** Keep dismissed work out of the way even when it moves from resolving to downloading or an error. */
    private int suppressedGeneration = -1;
    private long outsideTapDownTime = -1;
    // strip
    private TextView stripTitle, stripPercent, stripSummary, detailTitle, detailPercent;
    private LinearLayout compactHead, detailHead;
    private PanelViewport viewport;
    private float reveal;
    private boolean stripActionReady, sameHeading;
    private ProgressBar stripProgress;
    private Button stripOpen;
    private HomeAction homeAction;
    private LinearLayout footer;
    private boolean needsClipboardButton;
    private android.animation.ValueAnimator panelAnimation;
    private Button handle;
    // expanded body
    private ScrollView bodyScroll;
    private LinearLayout body;
    private String bodyKey = "";
    private MediaPicker.Album albumPicker;
    private Button saveButton;
    private final Runnable refresh = this::refresh;
    private String timedMessage = "";
    private final Runnable autoClose = () -> { if (panel != null && !expanded) dismiss(); };
    private final SharedPreferences.OnSharedPreferenceChangeListener appearanceListener = (prefs, key) -> {
        if (key == null || Ui.ACCENT.equals(key) || OverlayAppearance.isAppearanceKey(key)
                || PocketApp.OVERLAY_LAUNCH_MODE.equals(key)) restyle();
    };
    public static OverlayService current;

    @Override public IBinder onBind(Intent i) { return null; }
    @Override public void onCreate() {
        super.onCreate();
        app = PocketApp.of(this);
        current = this;
        look = OverlayAppearance.get(this);
        OverlayAppearance.preferences(this).registerOnSharedPreferenceChangeListener(appearanceListener);
    }
    @Override public int onStartCommand(Intent i, int flags, int startId) {
        if (i != null && "stop".equals(i.getAction())) {
            getSharedPreferences("pocket", MODE_PRIVATE).edit().putBoolean("overlay_wanted", false).apply(); stopSelf(); return START_NOT_STICKY;
        }
        var notice = Notices.control(this, "复制作品链接后点悬浮球");
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            startForeground(Notices.BUBBLE, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(Notices.BUBBLE, notice);
        }
        if (!app.overlayAllowed()) { stopSelf(); return START_NOT_STICKY; }
        app.exiting = false;
        if (bubble == null) show();
        if (app.loginActive) showLoginWindow(true);
        if (i != null && "share".equals(i.getAction())) acceptSharedLink(i.getStringExtra(EXTRA_SHARED_URL));
        else if (i != null && "panel".equals(i.getAction())) openPanel(false);
        else if (i != null && LAUNCH.equals(i.getAction())) signalLaunch();
        return START_NOT_STICKY;
    }

    private void signalLaunch() {
        if (bubble == null || app.loginActive || touchingBall || app.exiting) return;
        if (closingPanel) releasePanel();
        touchBall();
        boolean restoring = tucked;
        if (restoring) setTucked(false);
        stopRipple();
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        ripple = new LaunchRipple(this, wm);
        ripple.play(panel != null ? panel : bubble, panel == null ? size() : 0, restoring);
    }

    private void stopRipple() {
        if (ripple != null) ripple.stop();
        ripple = null;
    }

    private void acceptSharedLink(String value) {
        if (closingPanel) releasePanel();
        ShareLink link = ShareLink.extract(value);
        if (link == null) return;
        clipboardLink = link;
        missingClipboard = false;
        app.main.removeCallbacks(hideClipboardHint);
        if (panel == null) {
            expanded = false;
            focusable = false;
            readOnFocus = false;
            addPanel();
        } else if (expanded) expand(false);
        if (panel == null) return;
        if (!submitFromPanel(link, false)) {
            refresh();
            return;
        }
        expandedFor = "";
        readOnFocus = false;
        setFocusable(false);
        if (expanded) expand(false);
        refresh();
    }

    // ---------- ball ----------

    private int size() { return look.ballSize(); }
    private void show() {
        // A service can keep the launch activity's portrait metrics while a different app
        // is in landscape. Use a window context bound to the overlay's display area.
        var display = getSystemService(android.hardware.display.DisplayManager.class)
                .getDisplay(android.view.Display.DEFAULT_DISPLAY);
        var overlayContext = createWindowContext(display,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,null);
        wm = overlayContext.getSystemService(WindowManager.class);
        bubble = new Ball(overlayContext); bubble.setAlpha(look.ballOpacity() / 100f); bubble.setElevation(Ui.dp(this, 5));
        bubble.setContentDescription("悬浮球：读取分享链接并下载，拖动移动，点按展开面板");
        params = new WindowManager.LayoutParams(ballWidth(), ballHeight(), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
        params.setFitInsetsTypes(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        var prefs = app.prefs();
        int width = ballBounds().width();
        dockRight = prefs.getBoolean("bubble_right",
                prefs.getInt("bubble_x",width) + params.width / 2 >= width / 2);
        snapBall();
        restoreHeight();
        bubble.setOnClickListener(v -> {
            touchBall();
            if (tucked) setTucked(false);
            else openPanel(true);
        });
        bubble.setOnLongClickListener(v -> { app.exitApp(); return true; });
        try { wm.addView(bubble, params); touchBall(); app.overlayRunning = true; app.watch(refresh); app.changed(); BubbleTile.refresh(this); }
        catch (Exception e) { bubble = null; stopSelf(); }
    }
    // Keep a single surface for the ball, the handle and every frame between them.
    private int ballWidth() {
        return Math.max(Ui.dp(this, OverlayAppearance.HANDLE_TOUCH_WIDTH), Ui.dp(this,size()) + 2*Ui.dp(this,6));
    }
    private int ballHeight() { return Ui.dp(this, Math.max(OverlayAppearance.HANDLE_TOUCH_HEIGHT,size())); }
    private int ballPaddingY() { return (params.height - Ui.dp(this,size())) / 2; }

    private void resizeBall() {
        if (bubble == null || (params.width == ballWidth() && params.height == ballHeight())) return;
        cancelSnap();
        int center = params.y + params.height / 2;
        params.width = ballWidth();
        params.height = ballHeight();
        params.y = center - params.height / 2;
        if (!touchingBall) snapBall();
        clamp();
        try { wm.updateViewLayout(bubble, params); } catch (Exception ignored) { }
    }
    private void restyle() {
        stopRipple();
        cancelPanelAnimation();
        look = OverlayAppearance.get(this);
        if (bubble != null) { resizeBall(); drawDockFrame(dockProgress); }
        if (panel != null && !closingPanel) { buildPanel(); layoutPanel(); refresh(); }
    }
    private Rect ballBounds() {
        var metrics = wm.getCurrentWindowMetrics();
        var bounds = new Rect(metrics.getBounds());
        bounds.inset(metrics.getWindowInsets().getInsets(params.getFitInsetsTypes()));
        return bounds;
    }

    private void restoreHeight() {
        // Do not persist a temporary landscape clamp over the user's portrait position.
        params.y = app.prefs().getInt("bubble_y",Ui.dp(this,240)) - ballPaddingY();
        clamp();
    }

    private void clamp() {
        var r = ballBounds();
        params.x = Math.max(0,Math.min(params.x,r.width()-params.width));
        int available = Math.max(0,r.height()-params.height);
        int margin = Math.min(available/2,Ui.dp(this,28));
        params.y = Math.max(margin,Math.min(params.y,available-margin));
    }

    private void touchBall() {
        app.main.removeCallbacks(tuckBall);
        if (!touchingBall) app.main.postDelayed(tuckBall, BALL_IDLE_MS);
    }

    @android.annotation.SuppressLint("RtlHardcoded") // Dock to the physical edge chosen by the drag.
    private void snapBall() {
        // A zero offset stays docked even before the app receives the new display bounds.
        params.gravity = Gravity.TOP | (dockRight ? Gravity.RIGHT : Gravity.LEFT);
        params.x = 0;
    }

    private float ballCenterX() {
        var bounds = ballBounds();
        int left = dockRight ? bounds.right - params.width - params.x : bounds.left + params.x;
        return left + bubble.centerX();
    }

    private float ballCenterY() {
        return ballBounds().top + params.y + params.height*.5f;
    }

    private void cancelSnap() {
        if (snapAnimation != null) snapAnimation.cancel();
        snapAnimation = null;
    }

    private void settleBall() {
        cancelSnap();
        if (params.x == 0 || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            params.x = 0;
            wm.updateViewLayout(bubble,params);
            return;
        }
        snapAnimation = android.animation.ValueAnimator.ofInt(params.x,0);
        snapAnimation.setDuration(245);
        snapAnimation.setInterpolator(new android.view.animation.PathInterpolator(.2f,.8f,.2f,1f));
        snapAnimation.addUpdateListener(a -> {
            params.x = (int)a.getAnimatedValue();
            if (bubble != null && bubble.isAttachedToWindow()) wm.updateViewLayout(bubble,params);
        });
        snapAnimation.start();
    }

    private float ballAlpha() {
        float opacity = look.ballOpacity()/100f;
        return opacity+(1f-opacity)*dockProgress;
    }

    private void drawDockFrame(float progress) {
        dockProgress = progress;
        if (bubble == null) return;
        bubble.setAlpha(ballAlpha());
        bubble.updateTarget();
        bubble.invalidate();
    }

    private void cancelDockAnimation() {
        if (dockAnimation == null) return;
        dockAnimation.removeAllListeners();
        dockAnimation.cancel();
        dockAnimation = null;
    }

    private void setTucked(boolean tuck) {
        if (bubble == null || tucked == tuck) return;
        cancelDockAnimation();
        tucked = tuck;
        bubble.setContentDescription(tuck ? "点按恢复悬浮球" : "悬浮球：读取分享链接并下载，拖动移动，点按展开面板");
        float target = tuck ? 1f : 0f;
        if (!bubble.isShown() || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            drawDockFrame(target);
            return;
        }
        dockAnimation = android.animation.ValueAnimator.ofFloat(dockProgress,target);
        dockAnimation.setDuration(Math.max(90, Math.round((tuck ? 300 : 340)*Math.abs(target-dockProgress))));
        dockAnimation.setInterpolator(new android.view.animation.PathInterpolator(.32f,0f,.16f,1f));
        dockAnimation.addUpdateListener(a -> drawDockFrame((float)a.getAnimatedValue()));
        dockAnimation.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animator) {
                dockAnimation = null;
                drawDockFrame(target);
            }
        });
        dockAnimation.start();
    }

    // ---------- panel window ----------

    boolean hasPanel() { return panel != null; }
    public boolean panelFocused() { return panel != null && panel.hasWindowFocus(); }

    /** A ball tap prefers pending details before reading a new link. */
    public void openPanel(boolean readClipboard) {
        if (bubble == null || app.loginActive || app.exiting) return;
        if (closingPanel) releasePanel();
        removeCallbacks();
        if (!readClipboard && missingClipboard) {
            missingClipboard = false;
            app.main.removeCallbacks(hideClipboardHint);
        }
        if (panel != null) {
            if (readClipboard) { setFocusable(true); requestClipboardRead(); }
            else if (!expanded) expand(true);
            else { setFocusable(true); refresh(); }
            return;
        }
        expanded = !readClipboard;
        if (expanded && needsDecision()) expandedFor = decisionKey();
        focusable = true;
        readOnFocus = readClipboard;
        addPanel();
    }

    /** Shows the compact strip without taking focus (automatic work started from the floating entry). */
    private void showStrip() {
        if (panel != null || bubble == null || app.loginActive || app.exiting) return;
        expanded = false; focusable = false;
        addPanel();
    }

    private void addPanel() {
        stopRipple();
        if (snapAnimation != null && snapAnimation.isRunning()) snapAnimation.end();
        if (dockAnimation != null) dockAnimation.end();
        bubble.animate().cancel();
        bubble.setScaleX(1f);
        bubble.setScaleY(1f);
        bubble.setAlpha(ballAlpha());
        panel = new FocusPanel();
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setFocusableInTouchMode(true);
        panel.setElevation(0);
        buildPanel();
        panelParams = new WindowManager.LayoutParams(panelWidth(), WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags(), PixelFormat.TRANSLUCENT);
        panelParams.gravity = Gravity.TOP | Gravity.LEFT;
        panelParams.setFitInsetsTypes(0);
        panelParams.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        Rect bounds = panelBounds();
        panelParams.x = panelX == null ? bounds.left + (bounds.width() - panelParams.width) / 2 : panelX;
        panelParams.y = panelY == null ? bounds.top + Ui.dp(this, 10) : panelY;
        clampPanel();
        panel.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (view == panel && b - t != oldB - oldT && clampPanel()) updatePanelPosition();
        });
        panelParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        try {
            // A translucent Window limits backdrop blur to its own rounded bounds.
            glassWindow = new android.app.Dialog(createWindowContext(wm.getDefaultDisplay(), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null), R.style.GlassPanel) {
                @Override public boolean dispatchTouchEvent(MotionEvent event) {
                    if (closingPanel) return true;
                    if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE && panel != null)
                        return panel.dispatchTouchEvent(event);
                    return super.dispatchTouchEvent(event);
                }
            };
            var window = glassWindow.getWindow();
            window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            window.setBackgroundDrawable(Ui.shape(0x01000000, OverlayAppearance.CORNER, this));
            glassWindow.setCancelable(false);
            glassWindow.setContentView(panel);
            // PhoneWindow needs the DecorView installed by setContentView before applying blur.
            window.setBackgroundBlurRadius(Ui.dp(this, 32));
            window.setAttributes(panelParams);
            glassWindow.show();
            panelParams = window.getAttributes();
            wm.addCrossWindowBlurEnabledListener(blurChanged);
            glassWindow.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> {
                        if (expanded && !idle()) expand(false); else OverlayService.this.dismiss();
                    });
            bubble.setVisibility(View.INVISIBLE);
            if (focusable) panel.requestFocus();
            refresh();
            var opened = panel;
            if (opened != null && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                opened.setAlpha(0f);
                opened.post(() -> {
                    if (opened != panel || closingPanel) return;
                    float x = ballCenterX()-panelParams.x;
                    float y = ballCenterY()-panelParams.y;
                    opened.setPivotX(Math.max(0,Math.min(opened.getWidth(),x)));
                    opened.setPivotY(Math.max(0,Math.min(opened.getHeight(),y)));
                    opened.setScaleX(.76f);
                    opened.setScaleY(.66f);
                    opened.animate().alpha(1).scaleX(1).scaleY(1).setDuration(350)
                            .setInterpolator(new android.view.animation.PathInterpolator(.16f,1f,.3f,1f))
                            .withLayer().start();
                });
            }
        }
        catch (IllegalArgumentException | IllegalStateException | WindowManager.BadTokenException | SecurityException e) { releasePanel(); }
    }

    private int flags() {
        int f = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (!focusable) f |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        return f;
    }

    private void setFocusable(boolean on) {
        if (focusable == on) return;
        focusable = on;
        if (panel == null || panelParams == null) return;
        panelParams.flags = (panelParams.flags & ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) | flags();
        updatePanelPosition();
        if (on) panel.requestFocus();
    }

    private int panelWidth() {
        int screen = Math.max(1, panelBounds().width() - Ui.dp(this, 24));
        int wanted = Ui.dp(this, look.panelWidth());
        return Math.min(wanted, screen);
    }

    private Rect panelBounds() {
        var metrics = wm.getCurrentWindowMetrics();
        var bounds = metrics.getBounds();
        var insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        return new Rect(insets.left, insets.top, bounds.width() - insets.right, bounds.height() - insets.bottom);
    }

    boolean showSavedHint() {
        if (bubble == null || !app.overlayAllowed()) return false;
        if (panel == null && app.requestGeneration() != suppressedGeneration) showStrip();
        return panel != null;
    }

    private boolean clampPanel() {
        if (panelParams == null) return false;
        Rect bounds = panelBounds();
        int maxX = Math.max(bounds.left, bounds.right - panelParams.width);
        int maxY = Math.max(bounds.top, bounds.bottom - panel.getHeight());
        int x = Math.max(bounds.left, Math.min(panelParams.x, maxX));
        int y = Math.max(bounds.top, Math.min(panelParams.y, maxY));
        boolean moved = x != panelParams.x || y != panelParams.y;
        panelParams.x = x;
        panelParams.y = y;
        return moved;
    }

    private void updatePanelPosition() {
        if (glassWindow != null && glassWindow.isShowing())
            glassWindow.getWindow().setAttributes(panelParams);
    }

    private void layoutPanel() {
        if (panel == null || panelParams == null) return;
        panelParams.width = panelWidth();
        layoutPanelViews();
        clampPanel();
        updatePanelPosition();
    }

    private void cancelPanelAnimation() {
        if (panelAnimation == null) return;
        panelAnimation.removeAllListeners();
        panelAnimation.cancel();
        panelAnimation = null;
    }

    private void expand(boolean on) {
        if (panel == null || closingPanel || expanded == on) return;
        cancelPanelAnimation();
        expanded = on;
        if (on) {
            expandedFor = decisionKey();
            removeCallbacks();
            setFocusable(true);
        }
        else if (!readOnFocus) setFocusable(false);
        float target = on ? 1f : 0f;
        if (!UiMotion.canAnimate(panel) || reveal == target) {
            layoutPanelViews();
            refresh();
            return;
        }
        // Reverse from the displayed frame, including the header and the handle.
        panelAnimation = android.animation.ValueAnimator.ofFloat(reveal,target);
        panelAnimation.setDuration(Math.max(85,Math.round((on ? 335 : 275)*Math.abs(target-reveal))));
        panelAnimation.setInterpolator(new android.view.animation.PathInterpolator(.25f,.08f,.22f,1f));
        if (on && reveal == 0f) { renderBody(); syncFooter(); }
        viewport.prepare();
        if (reveal == 0f || reveal == 1f) updateHeader();
        layoutPanelViews();
        panelAnimation.addUpdateListener(a -> showFrame((float)a.getAnimatedValue()));
        panelAnimation.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                panelAnimation = null;
                showFrame(target);
                viewport.requestLayout();
                refresh();
            }
        });
        panelAnimation.start();
    }

    private void showFrame(float fraction) {
        reveal = fraction;
        boolean moving = panelAnimation != null;
        boolean showBody = moving || expanded;
        compactHead.setVisibility(!sameHeading && fraction == 1f ? View.INVISIBLE : View.VISIBLE);
        detailHead.setVisibility(sameHeading || fraction == 0f ? View.INVISIBLE : View.VISIBLE);
        compactHead.setAlpha(sameHeading ? 1f : 1f-fraction);
        detailHead.setAlpha(sameHeading ? 0f : fraction);
        stripOpen.setClickable(stripActionReady && !expanded && fraction < .15f);
        float action = Math.max(0f,1f-fraction*1.55f);
        stripOpen.setAlpha(action);
        stripOpen.setScaleX(.3f+.7f*action);
        stripOpen.setScaleY(.3f+.7f*action);
        handle.setRotation(180f*fraction);
        bodyScroll.setVisibility(showBody ? View.VISIBLE : View.GONE);
        bodyScroll.setAlpha(fraction*fraction);
        stripSummary.setAlpha(Math.max(0f,1f-2.5f*fraction));
        stripSummary.setVisibility(stripSummary.length() == 0 ? View.GONE : fraction == 1f ? View.INVISIBLE : View.VISIBLE);
        if (moving) viewport.requestLayout();
    }

    // Only the outer clip changes height. ScrollView always sees the final viewport,
    // so folding a long album cannot move its scroll offset or reflow its children.
    private final class PanelViewport extends FrameLayout {
        private int limit;
        private int resizeHeight = -1;
        private int startHeight = -1;
        private float startFraction;

        PanelViewport() {
            super(OverlayService.this);
            prepare();
            setClipChildren(true);
        }

        void prepare() {
            limit = Math.max(1,(int)(panelBounds().height()*.62f));
            startHeight = isLaidOut() ? getHeight() : -1;
            startFraction = reveal;
            resizeHeight = -1;
        }

        @Override protected void onMeasure(int w,int h) {
            int cap = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? limit : Math.min(limit,MeasureSpec.getSize(h));
            super.onMeasure(w,MeasureSpec.makeMeasureSpec(cap,MeasureSpec.AT_MOST));
            int small = stripSummary.getVisibility() == GONE ? 0 : stripSummary.getMeasuredHeight();
            int large = bodyScroll.getVisibility() == GONE ? 0 : bodyScroll.getMeasuredHeight();
            int height = expanded ? large : small;
            if (resizeHeight >= 0) height = resizeHeight;
            else if (panelAnimation != null && startHeight >= 0) {
                float remaining = expanded ? 1f-startFraction : startFraction;
                float t = remaining == 0 ? 1f : Math.min(1f,Math.abs(reveal-startFraction)/remaining);
                height = Math.round(startHeight+(height-startHeight)*t);
            }
            setMeasuredDimension(getMeasuredWidth(),Math.min(cap,height));
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            return (panelAnimation != null && event.getActionMasked() != MotionEvent.ACTION_CANCEL)
                    || super.dispatchTouchEvent(event);
        }
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        restyle();
        scheduleBoundsUpdate();
    }

    private void updateOverlayBounds() {
        if (bubble == null || !bubble.isAttachedToWindow()) return;
        cancelSnap();
        bubble.cancelDrag();
        snapBall();
        restoreHeight();
        wm.updateViewLayout(bubble,params);
        if (panel != null && !closingPanel) layoutPanel();
    }

    private void scheduleBoundsUpdate() {
        if (bubble == null) return;
        app.main.removeCallbacks(updateBounds);
        app.main.post(updateBounds);
    }

    public void closePanel() { dismiss(); }

    private void releasePanel() {
        stopRipple();
        if (dismissAnimation != null) {
            dismissAnimation.removeAllListeners();
            dismissAnimation.cancel();
            dismissAnimation = null;
        }
        closingPanel = false;
        cancelPanelAnimation();
        readOnFocus = false;
        missingClipboard = false;
        clipboardLink = null;
        pendingDouyinPrompt = null;
        app.main.removeCallbacks(hideClipboardHint);
        removeCallbacks();
        if (panel != null) {
            panel.animate().cancel();
            if (glassWindow != null) {
                wm.removeCrossWindowBlurEnabledListener(blurChanged);
                glassWindow.dismiss();
                glassWindow = null;
            }
            panel = null;
        }
        if (bubble != null && !app.loginActive) {
            bubble.setAlpha(ballAlpha());
            bubble.setScaleX(1f);
            bubble.setScaleY(1f);
            bubble.setVisibility(View.VISIBLE);
        }
        homeAction = null;
        footer = null;
        viewport = null; compactHead = null; detailHead = null; detailTitle = null; detailPercent = null;
        stripTitle = null; stripPercent = null; stripSummary = null; stripProgress = null; stripOpen = null; handle = null; bodyScroll = null; body = null;
        bodyKey = ""; albumPicker = null; saveButton = null; panelParams = null;
    }

    private boolean closingPanel;

    private void dismiss() {
        if (panel == null || closingPanel) return;
        stopRipple();
        suppressedGeneration = app.requestGeneration();
        if (!android.animation.ValueAnimator.areAnimatorsEnabled() || !panel.isLaidOut()) {
            releasePanel();
            return;
        }
        closingPanel = true;
        readOnFocus = false;
        removeCallbacks();
        app.main.removeCallbacks(hideClipboardHint);
        var closing = panel;
        closing.animate().cancel();
        cancelPanelAnimation();
        // Preserve the current transform even if closing interrupts the entrance.
        float sx = closing.getScaleX(), sy = closing.getScaleY(), alpha = closing.getAlpha();
        float dx = ballCenterX()-panelParams.x;
        float dy = ballCenterY()-panelParams.y;
        float pivotX = Math.max(0,Math.min(closing.getWidth(),dx));
        float pivotY = Math.max(0,Math.min(closing.getHeight(),dy));
        float tx = closing.getTranslationX()+(closing.getPivotX()-pivotX)*(1f-sx);
        float ty = closing.getTranslationY()+(closing.getPivotY()-pivotY)*(1f-sy);
        closing.setPivotX(pivotX);
        closing.setPivotY(pivotY);
        var window = glassWindow.getWindow();
        int blur = Ui.dp(this,32);
        dismissAnimation = android.animation.ValueAnimator.ofFloat(0f,1f);
        dismissAnimation.setDuration(300);
        dismissAnimation.setInterpolator(new android.view.animation.PathInterpolator(.35f,0f,.25f,1f));
        dismissAnimation.addUpdateListener(a -> {
            float t = (float)a.getAnimatedValue();
            closing.setScaleX(sx*(1f-.32f*t));
            closing.setScaleY(sy*(1f-.42f*t));
            closing.setTranslationX(tx+(dx-pivotX)*.08f*t);
            closing.setTranslationY(ty+(dy-pivotY)*.08f*t);
            closing.setAlpha(alpha*(1f-t*t));
            window.setBackgroundBlurRadius(Math.round(blur*(1f-t)));
            if (bubble != null && !app.loginActive) {
                float reveal = Math.max(0f,(t-.45f)/.55f);
                bubble.setAlpha(ballAlpha()*reveal);
                bubble.setScaleX(.72f+.28f*reveal);
                bubble.setScaleY(.72f+.28f*reveal);
                if (reveal>0f) bubble.setVisibility(View.VISIBLE);
            }
        });
        dismissAnimation.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                dismissAnimation = null;
                releasePanel();
            }
        });
        dismissAnimation.start();
    }

    private void removeCallbacks() { app.main.removeCallbacks(autoClose); timedMessage = ""; }
    private void scheduleAutoClose() {
        String message = expanded || failedLink() || visibleUpdate() != null || clipboardDownloadCancelled() || app.resolving || app.downloading
                || (app.batch.panelPending()>0) || missingClipboard ? "" : title(false);
        if (message.equals(timedMessage)) return;
        removeCallbacks();
        if (message.isEmpty()) return;
        timedMessage = message;
        app.main.postDelayed(autoClose, app.lastSavedUri == null ? 3000 : 12000);
    }
    private boolean idle() { return !failedLink() && !summary.busy() && (!app.singleInPanel || app.error.isEmpty() && app.attention.isEmpty()); }

    // ---------- panel content ----------

    private int ink() { return OverlayAppearance.INK; }
    private int muted() { return Ui.muted(this); }

    private void buildPanel() {
        panel.removeAllViews();
        look.applyPanel(panel);
        panel.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 5));
        var top = Ui.row(this);
        var titles = new FrameLayout(this);
        top.addView(titles,new LinearLayout.LayoutParams(0,-2,1));
        // Measure both line wraps before the first frame. Invisible titles keep their space.
        compactHead = Ui.row(this);
        detailHead = Ui.row(this);
        titles.addView(compactHead,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_VERTICAL));
        titles.addView(detailHead,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_VERTICAL));
        detailTitle = Ui.text(this,"",15,ink());
        detailTitle.setMaxLines(2);
        detailTitle.setEllipsize(TextUtils.TruncateAt.END);
        detailHead.addView(detailTitle,new LinearLayout.LayoutParams(0,-2,1));
        detailPercent = Ui.text(this,"",12,muted());
        detailHead.addView(detailPercent);
        stripTitle = Ui.text(this, "", 15, ink());
        stripTitle.setMaxLines(2); stripTitle.setEllipsize(TextUtils.TruncateAt.END);
        stripTitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        compactHead.addView(stripTitle, new LinearLayout.LayoutParams(0, -2, 1));
        stripPercent = Ui.text(this, "", 12, muted());
        compactHead.addView(stripPercent);
        stripOpen = Ui.action(this,"打开",true,() -> {
            if (expanded) return;
            if (failedLink()) {
                var failed = floatingFailure();
                if (failed != null) app.batch.retry(failed);
                else submitFromPanel(ShareLink.extract(app.inputUrl), true);
            } else if (clipboardDownloadCancelled()) {
                if (clipboardDownload()==null) submitFromPanel(clipboardLink,true);
            } else if (canOpenSaved()) SavedMedia.open(this,app.lastSavedUri);
        });
        // The reveal fraction owns scale here. Keep the button's ripple for presses.
        stripOpen.setStateListAnimator(null);
        stripOpen.setSingleLine(true);
        homeAction = new HomeAction();
        int buttonSize = homeAction.size;
        stripOpen.setMinimumHeight(buttonSize);
        stripOpen.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        stripOpen.setLetterSpacing(0);
        stripOpen.setAutoSizeTextTypeUniformWithConfiguration(12,14,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        stripOpen.setVisibility(View.GONE);
        var openParams = new LinearLayout.LayoutParams(homeAction.pillWidth(), buttonSize);
        openParams.setMarginStart(Ui.dp(this, 6));
        compactHead.addView(stripOpen, openParams);
        var expandParams = new LinearLayout.LayoutParams(buttonSize, buttonSize);
        expandParams.setMarginStart(Ui.dp(this, 5));
        top.addView(homeAction, expandParams);
        homeAction.sync();
        top.setMinimumHeight(Ui.dp(this, 28));
        top.setOnTouchListener(new View.OnTouchListener() {
            private float startX, startY;
            private int originX, originY;
            private boolean dragging;

            @Override public boolean onTouch(View view, MotionEvent event) {
                if (panelParams == null) return false;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN -> {
                        startX = event.getRawX(); startY = event.getRawY();
                        originX = panelParams.x; originY = panelParams.y;
                        dragging = false;
                    }
                    case MotionEvent.ACTION_MOVE -> {
                        float dx = event.getRawX() - startX;
                        float dy = event.getRawY() - startY;
                        if (!dragging && Math.hypot(dx, dy) <= ViewConfiguration.get(OverlayService.this).getScaledTouchSlop()) return true;
                        dragging = true;
                        panelParams.x = originX + Math.round(dx);
                        panelParams.y = originY + Math.round(dy);
                        clampPanel();
                        panelX = panelParams.x; panelY = panelParams.y;
                        updatePanelPosition();
                    }
                    case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { dragging = false; }
                }
                return true;
            }
        });
        panel.addView(top);
        stripSummary = Ui.text(this, "", 12, muted());
        stripProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        stripProgress.setMax(100);
        Ui.styleDownloadProgress(stripProgress);
        var pp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 3)); pp.topMargin = Ui.dp(this, 6);
        panel.addView(stripProgress, pp);

        viewport = new PanelViewport();
        bodyScroll = new ScrollView(this);
        body = Ui.column(this);
        var stack = Ui.column(this);
        footer = Ui.column(this);
        stack.addView(body);
        stack.addView(footer);
        bodyScroll.addView(stack);
        viewport.addView(stripSummary,-1,-2);
        viewport.addView(bodyScroll,-1,-2);
        panel.addView(viewport,new LinearLayout.LayoutParams(-1,-2));
        bodyKey = "";

        handle = new Button(this);
        handle.setAllCaps(false); handle.setTextSize(12); handle.setTextColor(muted()); handle.setBackground(null); handle.setStateListAnimator(null);
        handle.setMinWidth(0); handle.setMinimumWidth(0); handle.setMinHeight(0); handle.setMinimumHeight(0);
        handle.setPadding(Ui.dp(this, 24), 0, Ui.dp(this, 24), 0);
        UiMotion.press(handle,.95f);
        handle.setOnClickListener(v -> expand(!expanded));
        var hp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 32)); hp.gravity = Gravity.CENTER_HORIZONTAL;
        panel.addView(handle, hp);
        layoutPanelViews();
    }

    private void openMainActivity(boolean download) {
        var update = visibleUpdate();
        if (download && update == null) return;
        closePanel();
        Intent intent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_MAIN_FROM_OVERLAY, true);
        if (update != null) intent.putExtra(MainActivity.EXTRA_UPDATE_VERSION, update.code())
                .putExtra(MainActivity.EXTRA_DOWNLOAD_UPDATE, download);
        startActivity(intent);
    }

    private final class HomeAction extends FrameLayout {
        private final TextView label;
        private final ExpandGlyph arrows;
        private android.animation.ValueAnimator animation;
        private Boolean showing;
        private final int size = Ui.dp(OverlayService.this, 32);

        HomeAction() {
            super(OverlayService.this);
            var c = OverlayService.this;
            label = Ui.text(c, "更新", 14, ink());
            label.setSingleLine(true);
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.min(label.getTextSize(), Ui.dp(c, 16)));
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            var lp = new LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL);
            lp.setMarginStart(Ui.dp(c, 11));
            addView(label, lp);
            arrows = new ExpandGlyph(c);
            int side = Ui.dp(c, 17);
            var icon = new LayoutParams(side, side, Gravity.END | Gravity.CENTER_VERTICAL);
            icon.setMarginEnd((size-side)/2);
            addView(arrows, icon);
            setFocusable(true);
            UiMotion.press(this);
            setOnClickListener(v -> openMainActivity(false));
        }

        int pillWidth() {
            return size + (int)Math.ceil(label.getPaint().measureText("更新")) + Ui.dp(getContext(), 11);
        }

        void sync() {
            boolean update = visibleUpdate() != null;
            if (showing != null && showing == update) return;
            boolean animate = showing != null && UiMotion.canAnimate(this);
            showing = update;
            var c = OverlayService.this;
            int color = update ? Ui.accent(c) : Ui.cardColor(c);
            arrows.color = update ? Ui.onAccent(color) : ink();
            arrows.invalidate();
            label.setTextColor(arrows.color);
            setContentDescription(update ? "更新，打开轻存" : "打开轻存");
            setBackground(Ui.outline(color,update ? color : Ui.line(c),Ui.ACTION_RADIUS,c));
            if (animation != null) animation.cancel();
            int extra = pillWidth() - size;
            if (!animate) { frame(update ? extra : 0, extra); return; }
            animation = android.animation.ValueAnimator.ofInt(getLayoutParams().width-size, update ? extra : 0);
            animation.setDuration(260);
            animation.setInterpolator(new android.view.animation.PathInterpolator(.2f,0f,.2f,1f));
            animation.addUpdateListener(a -> frame((int)a.getAnimatedValue(), extra));
            animation.start();
        }

        private void frame(int width, int extra) {
            getLayoutParams().width = size + width;
            label.setAlpha(Math.max(0f, Math.min(1f, (width - extra * .8f) / (.2f * extra))));
            requestLayout();
        }

        @Override protected void onDetachedFromWindow() {
            if (animation != null) animation.cancel();
            super.onDetachedFromWindow();
        }
    }

    private final class ExpandGlyph extends View {
        private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int color = ink();
        ExpandGlyph(android.content.Context context) { super(context); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float size = Math.min(getWidth(), getHeight());
            float centerX = getWidth() / 2f, centerY = getHeight() / 2f;
            float reach = size * .31f;
            glyph.setColor(color);
            glyph.setStyle(Paint.Style.STROKE);
            glyph.setStrokeWidth(Math.max(Ui.dp(OverlayService.this, 1.8f), size * .075f));
            glyph.setStrokeCap(Paint.Cap.ROUND);
            glyph.setStrokeJoin(Paint.Join.ROUND);
            drawArrow(canvas, centerX, centerY, centerX + reach, centerY - reach);
            drawArrow(canvas, centerX, centerY, centerX - reach, centerY + reach);
        }
        private void drawArrow(Canvas canvas, float x1, float y1, float x2, float y2) {
            canvas.drawLine(x1, y1, x2, y2, glyph);
            float dx = x2 - x1, dy = y2 - y1;
            float length = Math.max(1f, (float) Math.hypot(dx, dy));
            float ux = dx / length, uy = dy / length;
            float head = Ui.dp(OverlayService.this, 3);
            canvas.drawLine(x2, y2, x2 - ux * head - uy * head * .7f,
                    y2 - uy * head + ux * head * .7f, glyph);
            canvas.drawLine(x2, y2, x2 - ux * head + uy * head * .7f,
                    y2 - uy * head - ux * head * .7f, glyph);
        }
    }

    private boolean canOpenSaved() {
        return app.lastSavedUri != null && !summary.busy() && !missingClipboard
                && !readOnFocus && !needsDecision() && pendingDouyinPrompt == null;
    }

    private static void setLabel(TextView view,String value) {
        if (!TextUtils.equals(view.getText(),value)) view.setText(value);
    }

    private void setPanelTitle(TextView label, boolean detail, PanelStatus status) {
        // Keep the link hint on one line as the home button grows on narrow panels.
        setLabel(label, status == PanelStatus.LINK && app.downloadMessage.isEmpty() && Boolean.TRUE.equals(homeAction.showing)
                ? "复制链接后点悬浮球" : title(detail));
        if (label.getTag() == status) return;
        label.setTag(status);
        var icon = PanelSymbol.create(status, Ui.dp(this, 20), ink());
        label.setCompoundDrawablePadding(Ui.dp(this, 7));
        label.setCompoundDrawablesRelative(icon, null, null, null);
    }

    private BatchDownloads.Row floatingFailure() {
        var row = app.batch.floatingRow(clipboardLink);
        return row != null && row.state == BatchDownloads.State.FAILED ? row : null;
    }

    private boolean singleFailure() {
        if (!app.singleInPanel || app.resolving || app.downloading || app.error.isEmpty()) return false;
        ShareLink last = ShareLink.extract(app.inputUrl);
        return last != null && (clipboardLink == null || app.resolvedKey(last).equals(app.resolvedKey(clipboardLink)));
    }

    private boolean failedLink() {
        return !missingClipboard && !readOnFocus && pendingDouyinPrompt == null
                && clipboardDownload() == null && (floatingFailure() != null || singleFailure());
    }

    private PanelStatus panelStatus() {
        if (pendingDouyinPrompt != null) return PanelStatus.LOGIN;
        if (readOnFocus) return PanelStatus.READING;
        if (missingClipboard) return PanelStatus.EMPTY;
        var row = app.batch.floatingRow(clipboardLink);
        if (failedLink()) return row != null && row.skipped() ? PanelStatus.CANCELLED : PanelStatus.FAILED;
        if (clipboardDownloadCancelled()) return PanelStatus.CANCELLED;
        var task = clipboardDownload();
        if (task == null && row != null) task = row.task;
        if (task != null) return PanelStatus.transfer(task.paused, task.userCancelled);
        if (row != null) {
            switch (row.state) {
                case WAITING -> { return PanelStatus.WAITING; }
                case RESOLVING -> { return PanelStatus.PARSING; }
                case CHOOSE -> { return PanelStatus.CHOOSING; }
                default -> { }
            }
        }
        if (app.singleInPanel && app.resolving || app.batch.resolving()) return PanelStatus.PARSING;
        if (app.batch.panelChoice()) return PanelStatus.CHOOSING;
        if (!app.downloads.isEmpty())
            return app.downloads.values().stream().allMatch(d -> d.paused) ? PanelStatus.PAUSED : PanelStatus.DOWNLOADING;
        if (summary.busy()) return PanelStatus.WAITING;
        if (app.singleInPanel && !app.error.isEmpty()) return PanelStatus.FAILED;
        if (app.lastSavedUri != null) return PanelStatus.SAVED;
        if (app.singleInPanel && (app.media != null || !app.attention.isEmpty())) return PanelStatus.CHOOSING;
        if (app.singleInPanel && "下载已取消".equals(app.downloadMessage)) return PanelStatus.CANCELLED;
        return PanelStatus.LINK;
    }

    // Defer the offer without consuming it. Recheck on tap as well as on each rebind.
    private UpdateFeed visibleUpdate() {
        var feed = app.updates.badge();
        if (feed == null || readOnFocus || pendingDouyinPrompt != null) return null;
        boolean work = app.resolving || app.downloading || app.queued() > 0 || !app.downloads.isEmpty()
                || app.batch.hasWork();
        boolean card = app.batch.hasPanelCards()
                || app.singleInPanel && (app.media != null || !app.error.isEmpty() || !app.attention.isEmpty());
        boolean action = clipboardDownloadCancelled() || canOpenSaved();
        return panelStatus().allowsUpdate(work, card, action) ? feed : null;
    }

    private void updateHeader() {
        homeAction.sync();
        var status = panelStatus();
        setPanelTitle(stripTitle, false, status);
        setPanelTitle(detailTitle, true, status);
        boolean failed = failedLink();
        boolean retry = failed || clipboardDownloadCancelled();
        boolean showAction = retry || canOpenSaved();
        if (panelAnimation == null && !expanded && (stripOpen.getVisibility() == View.VISIBLE) != showAction)
            UiMotion.change(compactHead,null,stripTitle,stripPercent,stripOpen);
        stripOpen.setVisibility(showAction ? View.VISIBLE : View.GONE);
        setLabel(stripOpen,failed ? "重新解析" : retry ? "重新下载" : "打开");
        stripProgress.setVisibility(summary.busy() ? View.VISIBLE : View.GONE);
        setLabel(stripSummary,summary.batch() ? summary.label() : "");
        String percent = !retry && summary.percent() >= 0 ? summary.percent()+"%" : "";
        String queued = !retry && app.queued() > 0 ? "  +" + app.queued() : "";
        setLabel(stripPercent,(summary.batch() ? "" : percent)+queued);
        setLabel(detailPercent,percent+queued);
        stripActionReady = stripOpen.getVisibility() == View.VISIBLE && clipboardDownload() == null;
        sameHeading = stripOpen.getVisibility() == View.GONE
                && TextUtils.equals(stripTitle.getText(),detailTitle.getText())
                && TextUtils.equals(stripPercent.getText(),detailPercent.getText());
    }

    private void layoutPanelViews() {
        if (handle == null) return;
        String state = expanded ? "收起" : "展开";
        if (!state.contentEquals(handle.getContentDescription()==null ? "" : handle.getContentDescription())) {
            handle.setText("﹀");
            handle.setContentDescription(state);
        }
        showFrame(panelAnimation == null ? (expanded ? 1f : 0f) : reveal);
    }

    private Button action(String label, boolean primary, Runnable run) {
        var button = new UiMotion.PanelAction(this);
        button.setText(label);
        Ui.pill(button,primary ? Ui.Tone.PRIMARY : Ui.Tone.NEUTRAL,44);
        button.setOnClickListener(v -> run.run());
        var layout = new LinearLayout.LayoutParams(-1,-2);
        layout.topMargin = Ui.dp(this,12);
        button.setLayoutParams(layout);
        button.setTransitionName("action:"+label);
        return button;
    }

    private TextView line(String text, int size, int color) {
        var t = Ui.text(this, text, size, color); t.setPadding(0, Ui.dp(this, 6), 0, 0); return t;
    }

    private String decisionKey() {
        // Home selections must not change the identity of a collapsed floating decision.
        StringBuilder key = new StringBuilder();
        if (app.singleInPanel && !app.downloading && !app.resolving
                && (!app.error.isEmpty() || !app.attention.isEmpty())) {
            key.append(app.inputUrl).append('|').append(app.attention).append('|').append(app.error);
            if (app.media != null) key.append(app.media.key()).append(app.media.resolvedAt());
        }
        for (var row : app.batch.rows()) {
            if (row.mode == BatchDownloads.Mode.FLOATING && (row.state == BatchDownloads.State.CHOOSE
                    || row.state == BatchDownloads.State.FAILED))
                key.append('|').append(row.displayOrder).append(':').append(row.state);
        }
        return key.toString();
    }
    private boolean needsDecision() {
        return app.batch.panelChoice()
                || app.batch.rows().stream().anyMatch(row -> row.visibleInPanel() && row.state == BatchDownloads.State.FAILED)
                || app.singleInPanel && !app.resolving && !app.downloading && (!app.attention.isEmpty() || !app.error.isEmpty());
    }

    private DownloadTask clipboardDownload() {
        return clipboardLink == null ? null : app.activeDownload(app.resolvedKey(clipboardLink));
    }

    private boolean clipboardDownloadCancelled() {
        return clipboardLink != null && app.downloadCancelled(app.resolvedKey(clipboardLink))
                && !app.batch.retryingFloating(clipboardLink);
    }

    private String title(boolean expanded) {
        if (pendingDouyinPrompt != null) return DouyinLoginPrompt.TITLE;
        if (missingClipboard) return "剪贴板没有作品链接";
        if (readOnFocus) return "复制作品链接后点悬浮球";
        var row = app.batch.floatingRow(clipboardLink);
        if (failedLink()) {
            if (row != null && row.skipped()) return row.message;
            return (row != null ? row.transferStarted : app.media != null) ? "下载失败" : "解析失败";
        }
        if (clipboardDownloadCancelled()) return "已取消";
        if (clipboardDownload() != null) return clipboardDownload().paused ? "已暂停" : "正在下载";
        if (row != null) {
            switch (row.state) {
                case WAITING, RESOLVING, CHOOSE -> { return row.message; }
                case TRANSFER -> { return row.task != null && row.task.paused ? "已暂停" : "正在下载"; }
                default -> { }
            }
        }
        if (!expanded && app.lastSavedUri != null && !summary.busy()) return "下载完成";
        boolean expired = app.singleInPanel && app.media != null && app.media.expired();
        if (app.singleInPanel && app.resolving) return "正在解析 · " + (app.link == null ? "" : app.link.platformName());
        if (app.downloading) return app.media == null ? "正在保存" : "正在保存 · " + app.media.title();
        if (app.batch.panelPending() > 0) return "批量下载 · " + app.batch.panelPending() + " 项";
        if (app.singleInPanel && !app.error.isEmpty()) return expanded ? "未完成" : app.error;
        if (app.singleInPanel && !app.attention.isEmpty()) return expanded ? "需要处理" : app.attention;
        if (expired) return "下载地址已过期";
        if (app.lastSavedUri != null && !summary.busy()) return "下载完成";
        if (app.singleInPanel && !app.downloadMessage.isEmpty()) return app.downloadMessage;
        if (app.singleInPanel && app.media != null) return expanded ? "已解析 · " + app.media.platformName() : "已解析 · " + app.media.title();
        return "复制作品链接后点悬浮球";
    }

    private void refresh() {
        if (bubble == null || closingPanel) return;
        boolean wasRunning = summary.running();
        summary = DownloadSummary.from(app,true);
        if (wasRunning && !summary.running()) touchBall();
        if (missingClipboard && (app.resolving || app.downloading || summary.busy())) {
            missingClipboard = false;
            app.main.removeCallbacks(hideClipboardHint);
        }
        bubble.invalidate();
        // Only a decision from the floating/share flow should open the panel automatically.
        String decision = decisionKey();
        boolean autoDecision = !decision.isEmpty() && !decision.equals(expandedFor);
        if (panel != null && (expanded || failedLink()) && !readOnFocus) expandedFor = decision;
        if (panel == null && (app.singleInPanel && (app.resolving || app.downloading) || autoDecision
                || summary.batch() && !app.batch.homeWorkOnly() || app.lastSavedUri != null && !app.hasResumedActivity()) && !app.loginActive
                && app.requestGeneration() != suppressedGeneration) showStrip();
        if (panel != null) {
            if (!readOnFocus && !missingClipboard && !clipboardDownloadCancelled() && clipboardDownload() == null
                    && autoDecision && !failedLink() && !expanded) {
                expandedFor = decision;
                expand(true);
            }
            if (panelAnimation != null) {
                // Progress is size-neutral. Defer text reflow, row removal and picker replacement.
                UiMotion.progress(stripProgress,summary.percent());
                return;
            }
            // Keep the old header and measured window until the outgoing card has faded.
            if (expanded && TransferMotion.removing(body,body.findViewById(R.id.transfer_heading),
                    DownloadRows.hasRows(app),this::refresh)) return;
            updateHeader();
            stripProgress.setIndeterminate(summary.percent() < 0
                    && (summary.running() || app.resolving || app.batch.resolving()));
            UiMotion.progress(stripProgress,summary.percent());

            if (expanded) {
                String oldKey = bodyKey;
                renderBody();
                if (syncFooter() || !oldKey.equals(bodyKey)) resizeContent();
            }
            layoutPanelViews();
            scheduleAutoClose();
        }
    }

    private void resizeContent() {
        if (panelAnimation != null || !UiMotion.canAnimate(viewport)) return;
        var clip = viewport;
        int from = clip.getHeight();
        if (from == 0) return;
        clip.measure(View.MeasureSpec.makeMeasureSpec(clip.getWidth(),View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        int to = clip.getMeasuredHeight();
        if (Math.abs(from-to) < 2) return;
        panelAnimation = android.animation.ValueAnimator.ofInt(from,to);
        panelAnimation.setDuration(260);
        panelAnimation.setInterpolator(new android.view.animation.PathInterpolator(.25f,.05f,.2f,1f));
        panelAnimation.addUpdateListener(a -> {
            clip.resizeHeight = (int)a.getAnimatedValue();
            clip.requestLayout();
        });
        panelAnimation.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animator) {
                panelAnimation = null;
                clip.resizeHeight = -1;
                clip.requestLayout();
                refresh();
            }
        });
        panelAnimation.start();
    }

    /** Rebuilt only when the decision context changes so slider/checkbox state survives progress updates. */
    private void renderBody() {
        if (body == null) return;
        ShareLink prompt = pendingDouyinPrompt;
        if (prompt != null) {
            if ("douyin-login-prompt".equals(bodyKey)) return;
            bodyKey = "douyin-login-prompt";
            needsClipboardButton = false;
            if (panelAnimation == null) UiMotion.change(body,UiMotion.Card.class);
            body.removeAllViews();
            body.addView(line(DouyinLoginPrompt.MESSAGE, 13, ink()));
            body.addView(action(DouyinLoginPrompt.LOGIN, true, () -> {
                closePanel();
                startActivity(LoginActivity.forFirstDouyinParse(this, prompt.url(), true, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }));
            body.addView(action(DouyinLoginPrompt.CONTINUE, false, () -> {
                pendingDouyinPrompt = null;
                DouyinLoginPrompt.acknowledge(app);
                submitFromPanel(prompt, true);
                expand(false);
            }));
            return;
        }
        MediaInfo media = app.singleInPanel ? app.media : null;
        String key = app.singleInPanel + "|" + app.resolving + "|" + app.downloading + "|" + app.error + "|" + app.attention + "|" + app.queued() + "|" + app.wasSaved(media) + "|" + app.saveTree() + "|"
                + (media == null ? "" : media.key() + media.resolvedAt() + media.expired()) + "|" + app.downloadMessage.isEmpty();
        key += "|" + clipboardDownloadCancelled() + "|" + app.inputUrl.isEmpty() + "|" + DownloadRows.key(app);
        if (key.equals(bodyKey)) { DownloadRows.update(body, app); return; }
        bodyKey = key;
        if (panelAnimation == null) UiMotion.change(body,UiMotion.Card.class);
        body.removeAllViews(); albumPicker = null; saveButton = null;
        Ui.gap(body, 4);
        DownloadRows.addAll(body, app, ink());
        if (media != null && !app.downloading && !app.resolving && app.error.isEmpty() && app.batch.panelPending()==0) {
            var header = Ui.row(this);
            var cover = new android.widget.ImageView(this);
            cover.setBackground(Ui.shape(0x33ffffff,14,this));
            cover.setClipToOutline(true);
            cover.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            var size = Ui.dp(this,58);
            var lp = new LinearLayout.LayoutParams(size,size);
            lp.setMarginEnd(Ui.dp(this,12));
            header.addView(cover,lp);
            String url = media.isAlbum() && !media.images().isEmpty() ? media.images().get(0).previewUrl() : media.coverUrl();
            PreviewImages.loadCover(cover,url,media.referer());
            var labels = Ui.column(this);
            var t = Ui.text(this,media.title(),15,ink());
            t.setMaxLines(2);
            t.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(t);
            labels.addView(Ui.text(this,media.platformName(),12,muted()));
            header.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
            body.addView(header);
            if (panelAnimation == null && UiMotion.canAnimate(body)) UiMotion.enter(header,6);
            Ui.gap(body,8);
        }
        boolean readClipboard = (app.batch.panelPending()>0) || needsDecision() && !app.inputUrl.isEmpty();
        if (!failedLink() && clipboardDownloadCancelled()) {
            body.addView(line("此链接已取消下载", 13, Ui.warning(this)));
            body.addView(action("重新下载", true, () -> submitFromPanel(clipboardLink, true)));
        } else if (app.singleInPanel && app.resolving) {
            body.addView(action("取消", false, app::cancelResolve));
        } else if (app.batch.panelPending()==0 && app.singleInPanel && !app.downloading && !app.error.isEmpty()) {
            body.addView(line(app.error, 13, Ui.warning(this)));
            if (app.inputUrl.isEmpty()) readClipboard = true;
            else body.addView(action("重新解析", true,
                    () -> submitFromPanel(ShareLink.extract(app.inputUrl), true)));
            loginHelp(app.link == null ? null : app.link.platform(), app.error);
        } else if (app.batch.panelPending()==0 && !app.downloading && media != null && media.expired()) {
            body.addView(action("重新解析", true, () -> app.submit(app.inputUrl, true, true)));
        } else if (app.batch.panelPending()==0 && !app.downloading && media != null) {
            String notice = media.needsBiliLogin() ? media.qualityNotice() : app.attention;
            if (!notice.isEmpty()) body.addView(line(notice, 13, Ui.warning(this)));
            if (media.needsBiliLogin()) loginHelp(media.platform(), "登录");
            Ui.gap(body, 8);
            if (media.isAlbum()) {
                int[] selection = app.submittedAlbumIndexes();
                if (selection == null && media.images().size() > 1) selection = new int[0];
                albumPicker = new MediaPicker.Album(this, media, 3, ink(), selection, this::updateSave);
                body.addView(albumPicker);
                saveButton = action("", true, () -> { if (albumPicker != null) app.startDownload(0, albumPicker.selection()); });
            } else if (!media.variants().isEmpty()) {
                body.addView(new MediaPicker.Video(this,media,app.suggestedVariant,app::startDownload));
            }
            if (saveButton != null) body.addView(saveButton);
            if (app.queued() > 0) body.addView(action("跳过，处理下一项（" + app.queued() + "）", false, app::skipCurrent));
            updateSave();
        } else if (!app.downloading) {
            if (!failedLink() && app.batch.panelPending()==0 && app.lastSavedUri == null && app.downloadMessage.isEmpty())
                body.addView(line("在抖音、小红书或 B站复制分享链接，再点一下悬浮球。", 13, muted()));
            readClipboard = true;
        }
        needsClipboardButton = readClipboard;
    }

    private record FooterState(boolean clipboard, UpdateFeed feed) {}

    private boolean syncFooter() {
        var update = visibleUpdate();
        boolean readClipboard = pendingDouyinPrompt == null && (needsClipboardButton || update != null);
        if (footer.getTag() instanceof FooterState last && last.clipboard() == readClipboard
                && last.feed() == update) return false;
        footer.setTag(new FooterState(readClipboard, update));
        footer.removeAllViews();
        if (readClipboard) {
            var read = action("读取剪贴板并解析", false, () -> { setFocusable(true); requestClipboardRead(); });
            Ui.transparentAction(read);
            footer.addView(read);
            if (update != null) addUpdateSection(update);
        }
        return true;
    }

    private void addUpdateSection(UpdateFeed update) {
        var section = Ui.column(this);
        footer.addView(section, new LinearLayout.LayoutParams(-1, -2));
        var rule = Ui.divider(this);
        var params = new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(this, .5f)));
        params.topMargin = params.bottomMargin = Ui.dp(this, 16);
        section.addView(rule, params);

        var card = Ui.column(this);
        int inset = Ui.dp(this, 14);
        card.setPadding(inset, inset, inset, inset);
        card.setBackground(Ui.outline(Ui.cardColor(this), Ui.line(this), Ui.CARD_RADIUS, this));
        card.addView(Ui.heading(this, "轻存 " + AppUpdates.displayVersion(update.version()), 16));
        String notes = update.notes().trim();
        var summaryText = line(notes.isEmpty() ? "新版本可供下载。" : notes, 14, muted());
        summaryText.setMaxLines(5);
        summaryText.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(summaryText);
        section.addView(card, new LinearLayout.LayoutParams(-1, -2));
        section.addView(action("下载更新", true, () -> openMainActivity(true)));
        var ignore = action("忽略并不再提示", false, () -> {
            if (visibleUpdate() == update) app.ignoreUpdate(update.code());
        });
        Ui.transparentAction(ignore);
        section.addView(ignore);
        if (panelAnimation == null && UiMotion.canAnimate(footer)) UiMotion.enter(section, 5);
    }

    private void updateSave() {
        if (saveButton == null || albumPicker == null) return;
        int[] selection = albumPicker.selection();
        int n = selection.length;
        String label = n == albumPicker.total() ? "保存全部 " + n + " 项" : "保存所选 " + n + " 项";
        saveButton.setText(app.albumSelectionWasSaved(app.media, selection) ? "再次保存" : label);
        UiMotion.enabled(saveButton,n > 0,.5f);
    }

    /** Login/verification appears only when the current item needs it. */
    private void loginHelp(String platform, String reason) {
        if (platform == null) return;
        boolean needs = reason != null && (reason.contains("登录") || reason.contains("验证") || reason.contains("受限"));
        if (!needs) return;
        boolean bili = platform.equals("bili");
        body.addView(action(bili ? "登录账号" : "登录 / 验证" + LoginSessions.name(platform), bili, this::openLogin));
    }

    // ---------- clipboard & login ----------

    private void requestClipboardRead() {
        if (panel == null) return;
        if (panel.hasWindowFocus()) readClip();
        else readOnFocus = true;
    }
    private void readClip() {
        if (panel == null || !panel.hasWindowFocus()) return;
        if (getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) return;
        ShareLink link = ShareLink.extract(PocketApp.clipboard(this));
        clipboardLink = link;
        if (link == null && failedLink()) {
            expandedFor = decisionKey();
            if (!expanded) setFocusable(false);
            refresh();
            return;
        }
        if (needsDecision() && link == null) {
            if (!expanded) { expandedFor = decisionKey(); expand(true); }
            return;
        }
        if (link != null) {
            missingClipboard = false;
            app.main.removeCallbacks(hideClipboardHint);
            if (failedLink() || clipboardDownloadCancelled() || clipboardDownload() != null) {
                if (!expanded) setFocusable(false);
                refresh();
                return;
            }
            if (!submitFromPanel(link, false)) return;
        } else if (!app.resolving && !app.downloading && app.batch.panelPending()==0) {
            missingClipboard = true;
            if (!expanded) setFocusable(false);
            refresh();
            app.main.removeCallbacks(hideClipboardHint);
            if (!expanded) app.main.postDelayed(hideClipboardHint, 3000);
            return;
        }
        if (panel == null) return;
        // New link: give focus back to the app underneath and show the strip, unless the user has to decide.
        if (link != null && !needsDecision() && !expanded) { setFocusable(false); layoutPanel(); refresh(); }
        else if (!expanded) { expandedFor = decisionKey(); expand(true); }
    }
    private boolean submitFromPanel(ShareLink link, boolean force) {
        if (link == null) return false;
        clipboardLink = link;
        if (!force && (singleFailure() || app.batch.showFailed(link))) {
            expandedFor = decisionKey();
            if (!expanded) setFocusable(false);
            refresh();
            return false;
        }
        if (BiliForwardActivity.openIfAvailable(this, link)) {
            dismiss();
            return false;
        }
        if (!force && DouyinLoginPrompt.shouldShow(app, link)) {
            pendingDouyinPrompt = link;
            expand(true);
            return false;
        }
        if (!app.batch.submitFloating(link, force)) {
            Toast.makeText(this, "下载列表已满", Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }
    private void openLogin() {
        String platform = app.link != null ? app.link.platform() : app.media != null ? app.media.platform() : "douyin";
        closePanel(); startActivity(LoginActivity.intent(this, platform, true, app.inputUrl).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
    void showLoginWindow(boolean visible) {
        if (visible && !closingPanel) closePanel();
        if (bubble != null) bubble.setVisibility(visible || panel != null ? View.INVISIBLE : View.VISIBLE);
    }

    private final class FocusPanel extends LinearLayout {
        FocusPanel() { super(OverlayService.this); }
        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) stopRipple();
            if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                outsideTapDownTime = event.getDownTime();
                dismiss();
                return true;
            }
            return super.dispatchTouchEvent(event);
        }
        @Override public void onWindowFocusChanged(boolean focus) {
            super.onWindowFocusChanged(focus);
            if (focus && readOnFocus) post(() -> {
                if (panel != this || !hasWindowFocus() || !readOnFocus) return;
                readOnFocus = false;
                readClip();
            });
        }
        @Override public boolean dispatchKeyEvent(KeyEvent e) {
            if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && e.getAction() == KeyEvent.ACTION_UP) {
                if (expanded && !idle()) expand(false); else dismiss();
                return true;
            }
            return super.dispatchKeyEvent(e);
        }
    }

    private final class Ball extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG); float x, y; int px, py; boolean moved;
        private final android.view.GestureDetector taps;
        Ball(android.content.Context overlayContext) {
            super(overlayContext);
            setClickable(true);
            taps = new android.view.GestureDetector(getContext(), new android.view.GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent event) { return true; }
                @Override public boolean onSingleTapConfirmed(MotionEvent event) {
                    if (panel == null && getVisibility() == View.VISIBLE && event.getDownTime() != outsideTapDownTime)
                        performClick();
                    return true;
                }
                @Override public boolean onDoubleTap(MotionEvent event) {
                    if (panel == null) setTucked(true);
                    return true;
                }
                @Override public void onLongPress(MotionEvent event) {
                    if (!moved && panel == null) performLongClick();
                }
            });
        }
        @Override protected void onConfigurationChanged(Configuration config) {
            super.onConfigurationChanged(config);
            scheduleBoundsUpdate();
        }

        void cancelDrag() {
            if (!touchingBall) return;
            long now = android.os.SystemClock.uptimeMillis();
            MotionEvent cancel = MotionEvent.obtain(now,now,MotionEvent.ACTION_CANCEL,0,0,0);
            taps.onTouchEvent(cancel);
            cancel.recycle();
            moved = false;
            touchingBall = false;
            touchBall();
        }

        private float centerX() {
            float distance = getWidth()*.5f;
            distance += (Ui.dp(getContext(),3)-distance)*dockProgress;
            return dockRight ? getWidth()-distance : distance;
        }

        private final Rect target = new Rect();
        private void updateTarget() {
            var surface = getRootSurfaceControl();
            if (surface == null || getWidth() == 0) return;
            int sizePx = Ui.dp(getContext(),size());
            int handle = Ui.dp(getContext(),OverlayAppearance.HANDLE_TOUCH_WIDTH);
            int width = Math.round(sizePx + (handle-sizePx)*dockProgress);
            int height = Math.round(sizePx + (getHeight()-sizePx)*dockProgress);
            int left = Math.max(0,Math.min(getWidth()-width,Math.round(centerX()-width*.5f)));
            int top = (getHeight()-height)/2;
            if (target.left == left && target.top == top && target.width() == width && target.height() == height) return;
            target.set(left,top,left+width,top+height);
            surface.setTouchableRegion(new android.graphics.Region(target));
        }

        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
            updateTarget();
        }

        @Override protected void onDraw(Canvas c) {
            float s = Ui.dp(OverlayService.this,size());
            c.translate(centerX()-s*.5f,(getHeight()-s)*.5f);
            look.drawBall(c,(int)s,(int)s,dockProgress,getResources().getDisplayMetrics().density);
            if (dockProgress>=.42f) return;
            if (dockProgress>0) c.saveLayerAlpha(0,0,s,s,Math.round(255*(1-dockProgress/.42f)));
            boolean warn = app.singleInPanel && (!app.error.isEmpty() || !app.attention.isEmpty());
            if (summary.running() || summary.percent() >= 0 && summary.busy()) {
                paint.setStyle(Paint.Style.STROKE); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeWidth(s * .06f);
                paint.setColor(0x40000000);
                c.drawArc(s * .05f, s * .05f, s * .95f, s * .95f, 0, 360, false, paint);
                paint.setColor(0xFFFFFFFF);
                float sweep = summary.percent() >= 0 ? 3.6f * summary.percent() : 70;
                float start = summary.percent() >= 0 ? -90 : (android.os.SystemClock.uptimeMillis() / 4f) % 360;
                c.drawArc(s * .05f, s * .05f, s * .95f, s * .95f, start, sweep, false, paint);
                if (summary.percent() < 0) postInvalidateDelayed(120);
            }
            if (app.resolving || app.batch.resolving() || warn || summary.running()) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xFFFFFFFF); c.drawCircle(s * .80f, s * .20f, s * .10f, paint);
                paint.setColor(summary.running() ? Ui.success(OverlayService.this) : warn ? Ui.warning(OverlayService.this) : Ui.accent(OverlayService.this)); c.drawCircle(s * .80f, s * .20f, s * .07f, paint);
            }
            if (dockProgress>0) c.restore();
        }
        @Override public boolean performClick() { super.performClick(); return true; }
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (closingPanel) return true;
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) stopRipple();
            else if (!touchingBall) return true;
            taps.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> { cancelSnap(); touchingBall = true; touchBall(); x = e.getRawX(); y = e.getRawY(); px = params.x; py = params.y; moved = false; return true; }
                case MotionEvent.ACTION_MOVE -> {
                    float dx = e.getRawX() - x, dy = e.getRawY() - y;
                    if (Math.hypot(dx, dy) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) moved = true;
                    if (moved && !tucked) {
                        // Move the window by the finger's delta without forcing the morph to finish.
                        params.x = px + Math.round(dockRight ? -dx : dx);
                        params.y = py+(int)dy;
                        clamp();
                        wm.updateViewLayout(this,params);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touchingBall = false;
                    touchBall();
                    if (moved && !tucked && e.getActionMasked() == MotionEvent.ACTION_UP) {
                        // x is the inward distance from the current edge. Mirror that
                        // distance when crossing the midpoint to keep the same first frame.
                        int travel = Math.max(0,ballBounds().width()-params.width);
                        if (params.x > travel/2) {
                            int remaining = Math.max(0,travel-params.x);
                            dockRight = !dockRight;
                            snapBall();
                            params.x = remaining;
                        }
                        app.prefs().edit().putBoolean("bubble_right",dockRight)
                                .putInt("bubble_y",params.y+ballPaddingY()).apply();
                    }
                    settleBall();
                    return true;
                }
            }
            return super.onTouchEvent(e);
        }
    }

    @Override public void onDestroy() {
        stopRipple();
        app.main.removeCallbacks(tuckBall);
        app.main.removeCallbacks(updateBounds);
        OverlayAppearance.preferences(this).unregisterOnSharedPreferenceChangeListener(appearanceListener);
        cancelSnap();
        cancelDockAnimation();
        app.unwatch(refresh); releasePanel();
        if (bubble != null) { try { wm.removeView(bubble); } catch (Exception ignored) { } bubble = null; }
        app.overlayRunning = false; app.changed(); current = null; BubbleTile.refresh(this);
        stopForeground(STOP_FOREGROUND_REMOVE); super.onDestroy();
    }
}
