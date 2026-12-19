package com.douyin.pocket;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Two tabs: 下载 (paste, parse, pick, save) and 设置 (overlay, defaults, quality, logins, appearance). */
public final class MainActivity extends Activity {
    public static final String EXTRA_SHARED_TEXT = "shared_text";
    static final String EXTRA_SHARE_DRAFT_ONLY = "shared_draft_only";
    static final String EXTRA_OPEN_MAIN_FROM_OVERLAY = "open_main_from_overlay";
    private static final String INTRODUCED = "introduced";
    static final String TUTORIAL_REVISION_KEY = "tutorial_revision";
    static final int TUTORIAL_REVISION = 3;
    private static final String[] GUIDE_TITLES = {
            "打开分享菜单", "复制链接", "轻点悬浮球", "添加快捷开关", "准备好了"};
    private static final String[] GUIDE_DETAILS = {
            "在抖音作品页，点右侧的分享按钮。",
            "点「复制链接」。也可以从「更多」直接分享给轻存。",
            "复制后点悬浮球开始解析，也可以在下载页粘贴链接。",
            "下拉通知栏，展开快捷开关并点编辑，把「轻存」加入常用开关。",
            "登录常用平台，减少解析时遇到的限制。也可以稍后在设置里登录。"};
    private static final int[] GUIDE_IMAGES = {
            R.drawable.guide_share, R.drawable.guide_copy, R.drawable.guide_ball, R.drawable.guide_tile, R.drawable.guide_login};

    private PocketApp app;
    private FrameLayout stage;
    private View mainContent;
    private ScrollView downloadScroll, settingsScroll;
    private LinearLayout parseResults, results, settings;
    private View downloadHeader;
    private View clearFinishedTasks;
    private TextView downloadCount;
    private View emptyState;
    private boolean openingOverlayPermission;
    private boolean pendingNotificationRequest;
    private SavedLibrary library;
    private HomeDrawer drawer;
    private FavoriteLibrary favorites;
    private SettingsUi preferences;
    private View homeBar, settingsBar;
    private boolean handlesSettingsBack;
    private final android.window.OnBackInvokedCallback settingsBack = () -> showTab(false, true);
    private View qualityControls;
    private EditText input;
    private android.app.Dialog homeDialog;
    private boolean onSettings, onboarding;
    private AppUpdates updates;

    boolean updateWindowReady() {
        return !onboarding && !isFinishing() && hasWindowFocus() && pendingDouyinPrompt == null
                && (douyinDialog == null || !douyinDialog.isShowing());
    }
    private int tutorialStep;
    private boolean tutorialOverlay = true, tutorialLaunch = true;
    private boolean permissionAfterTutorial;
    private View onboardingView;
    private final android.window.OnBackInvokedCallback tutorialBack = this::onTutorialBack;
    /** Identity of what the result area currently shows, so pickers keep the user's selection across refreshes. */
    private String shownKey = "";
    private String shownDownloadKey = "";
    private MediaPicker.Album albumPicker;
    private Button saveButton;
    private TextView savePathText;
    private View restoreSavePath;
    private boolean hideResult;
    private ShareLink pendingDouyinPrompt;
    private android.app.AlertDialog douyinDialog;
    private boolean pendingDouyinForce;
    private boolean syncing;
    private AccountSettings accounts;
    private final java.util.Map<String, Button> tutorialLogins = new java.util.HashMap<>();
    private Switch autoDownloadSwitch, highestSwitch, launchSwitch, launchModeSwitch, overlaySwitch;
    private TextView downloadModeHint;
    private static final int PICK_FOLDER = 42;
    private static final int MANAGE_OVERLAY = 43;
    private final Runnable refresh = this::render;

    public static boolean needsTutorial(Context c) {
        return c.getSharedPreferences("pocket", MODE_PRIVATE).getInt(TUTORIAL_REVISION_KEY, 0) < TUTORIAL_REVISION;
    }

    @Override public void onCreate(Bundle saved) {
        if (Ui.dark(this)) setTheme(R.style.PocketDark);
        super.onCreate(saved);
        app = PocketApp.of(this); app.exiting = false;
        Ui.edgeToEdge(getWindow());
        getIntent().removeExtra(EXTRA_OPEN_MAIN_FROM_OVERLAY);
        if (app.prefs().getBoolean(INTRODUCED, false)) {
            tutorialLaunch = app.overlayOnLaunch();
            tutorialOverlay = app.overlayRunning || tutorialLaunch && app.overlayAllowed();
        }
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        stage = new FrameLayout(this); stage.setBackgroundColor(Ui.dark(this) ? Ui.bg(this) : 0xfffafafa);
        var root = Ui.column(this); Ui.insets(this, root);
        mainContent = root;
        stage.addView(root, new FrameLayout.LayoutParams(-1, -1));
        setContentView(stage);

        settings = Ui.column(this);
        settings.setPadding(0, 0, 0, Ui.dp(this, 32));
        preferences = new SettingsUi(this, settings);
        root.setClipToPadding(false);
        root.setClipChildren(false);
        homeBar = topBar();
        root.addView(homeBar);
        settingsBar = preferences.header(() -> showTab(false, true));
        var headerParams = new LinearLayout.LayoutParams(-1, Ui.dp(this, 44));
        headerParams.bottomMargin = Ui.dp(this, 10);
        settingsBar.setVisibility(View.GONE);
        headerParams.setMarginStart(-Ui.dp(this,4));
        headerParams.setMarginEnd(-Ui.dp(this,4));
        root.addView(settingsBar, headerParams);
        var content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        content.addView(downloadPage(), new FrameLayout.LayoutParams(-1, -1));
        settingsScroll = new ScrollView(this);
        settingsScroll.setId(R.id.settings_scroll);
        settingsScroll.setVisibility(View.GONE);
        settingsScroll.setClipToPadding(true);
        settingsScroll.setVerticalScrollBarEnabled(false);
        settingsScroll.addView(settings);
        var settingsParams = new FrameLayout.LayoutParams(-1, -1);
        settingsScroll.setBackgroundColor(preferences.background());
        // Keep the stroke inside the viewport and reserve a little top spacing.
        settingsScroll.setPadding(0,Ui.dp(this,4),0,0);
        content.setClipChildren(true);
        content.addView(settingsScroll, settingsParams);
        buildSettings();
        if (saved != null) {
            hideResult = saved.getBoolean("hide_result");
            openingOverlayPermission = saved.getBoolean("overlay_permission_pending");
            pendingNotificationRequest = saved.getBoolean("notification_permission_pending");
            input.setText(saved.getString("draft", ""));
            tutorialStep = saved.getInt("tutorial_step");
            tutorialOverlay = saved.getBoolean("tutorial_overlay", true);
            tutorialLaunch = saved.getBoolean("tutorial_launch", true);
            permissionAfterTutorial = saved.getBoolean("tutorial_enable_overlay");
            String pending = saved.getString("pending_share");
            if (pending != null) getIntent().putExtra(EXTRA_SHARED_TEXT, pending)
                    .putExtra(EXTRA_SHARE_DRAFT_ONLY, saved.getBoolean("pending_share_draft_only"));
            showTab(saved.getBoolean("settings_tab", false));
        }

        if (needsTutorial(this) || saved != null && saved.getBoolean("tutorial_open")) showOnboarding();
        else {
            acceptShared(getIntent());
            if (app.overlayOnLaunch() && app.overlayAllowed() && !app.overlayRunning) startOverlay(false);
        }
        handleOverlayIntent(getIntent());
        if (saved != null && !onboarding && pendingDouyinPrompt == null) {
            String url = saved.getString("pending_douyin_parse");
            if (url != null) submitFromDownload(url, saved.getBoolean("pending_douyin_force"));
        }
        render();
    }

    // Only internal senders can address this activity. LauncherActivity creates a clean intent.
    @Override public void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // A launcher relaunch must preserve a share waiting for the tutorial to finish.
        String pending = onboarding ? getIntent().getStringExtra(EXTRA_SHARED_TEXT) : null;
        if (pending != null && !intent.hasExtra(EXTRA_SHARED_TEXT)) {
            intent.putExtra(EXTRA_SHARED_TEXT, pending)
                    .putExtra(EXTRA_SHARE_DRAFT_ONLY, getIntent().getBooleanExtra(EXTRA_SHARE_DRAFT_ONLY, false));
        }
        setIntent(intent);
        boolean explicitlyOpenMain = intent.getBooleanExtra(EXTRA_OPEN_MAIN_FROM_OVERLAY, false);
        intent.removeExtra(EXTRA_OPEN_MAIN_FROM_OVERLAY);
        if (explicitlyOpenMain) { showTab(false); return; }
        if (!onboarding) acceptShared(intent);
        handleOverlayIntent(intent);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("hide_result", hideResult);
        out.putBoolean("tutorial_open", onboarding);
        out.putBoolean("overlay_permission_pending", openingOverlayPermission);
        out.putBoolean("notification_permission_pending", pendingNotificationRequest);
        out.putBoolean("settings_tab", onSettings);
        out.putString("draft", input.getText().toString());
        out.putInt("tutorial_step", tutorialStep);
        out.putBoolean("tutorial_overlay", tutorialOverlay);
        out.putBoolean("tutorial_launch", tutorialLaunch);
        out.putBoolean("tutorial_enable_overlay", permissionAfterTutorial);
        out.putString("pending_share", getIntent().getStringExtra(EXTRA_SHARED_TEXT));
        out.putBoolean("pending_share_draft_only", getIntent().getBooleanExtra(EXTRA_SHARE_DRAFT_ONLY, false));
        if (pendingDouyinPrompt != null) {
            out.putString("pending_douyin_parse", pendingDouyinPrompt.url());
            out.putBoolean("pending_douyin_force", pendingDouyinForce);
        }
        super.onSaveInstanceState(out);
    }

    private void handleOverlayIntent(Intent intent) {
        if (!intent.getBooleanExtra("enable_overlay", false)) return;
        intent.removeExtra("enable_overlay");
        if (onboarding) permissionAfterTutorial = true;
        else enableOverlay();
    }

    private void acceptShared(Intent intent) {
        String text = intent == null ? null : intent.getStringExtra(EXTRA_SHARED_TEXT);
        if (text == null || text.isEmpty()) return;
        boolean draftOnly = intent.getBooleanExtra(EXTRA_SHARE_DRAFT_ONLY, false);
        intent.removeExtra(EXTRA_SHARED_TEXT);
        intent.removeExtra(EXTRA_SHARE_DRAFT_ONLY);
        hideResult = false;
        showTab(false);
        input.setText(text);
        if (!draftOnly) parseComposer(false);
    }

    // ---------- layout ----------

    private void openLibrary() {
        hideKeyboard();
        if (library == null) library = new SavedLibrary(this,app);
        library.show();
    }

    private void openDrawer() {
        hideKeyboard();
        if (drawer != null && drawer.getParent() != null) return;
        drawer = new HomeDrawer(this,this::openLibrary,() -> {
            favorites = new FavoriteLibrary(this,app);
            favorites.setOnDismissListener(dialog -> {
                if (favorites == dialog) favorites = null;
            });
            favorites.show();
        },() -> showTab(true,true));
        drawer.open(stage);
    }

    private void closeNavigation() {
        if (drawer != null) drawer.dismiss();
        if (favorites != null) favorites.dismiss();
    }

    private View topBar() {
        var bar = Ui.row(this);
        bar.setClipChildren(false);
        bar.setClipToPadding(false);
        bar.setPadding(0, 0, 0, Ui.dp(this, 10));
        var menu = Ui.iconAction(this, R.drawable.ic_menu, "打开侧边栏", this::openDrawer);
        bar.addView(menu);
        bar.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
        var gear = Ui.iconAction(this,R.drawable.ic_settings,"设置",() -> showTab(true,true));
        bar.addView(gear);
        Ui.floatingSurface(menu);
        Ui.floatingSurface(gear);
        return bar;
    }

    private void styleTabs() {
        if (settingsBar != null) {
            homeBar.setVisibility(onSettings ? View.GONE : View.VISIBLE);
            settingsBar.setVisibility(onSettings ? View.VISIBLE : View.GONE);
            stage.setBackgroundColor(preferences.background());
            if (onSettings != handlesSettingsBack) {
                handlesSettingsBack = onSettings;
                if (onSettings) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                        android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, settingsBack);
                else {
                    preferences.close();
                    getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(settingsBack);
                }
            }
        }
    }

    private void showTab(boolean settingsTab) {
        showTab(settingsTab, false);
    }

    private android.animation.ValueAnimator tabMotion;

    private void showTab(boolean settingsTab, boolean animate) {
        closeNavigation();
        if (library != null) library.dismiss();
        boolean changed = onSettings != settingsTab;
        onSettings = settingsTab;
        if (downloadScroll == null || settingsScroll == null) return;
        View download = (View) downloadScroll.getParent();
        int width = ((View)download.getParent()).getWidth();
        boolean reversing = tabMotion != null;
        if (reversing) {
            tabMotion.removeAllListeners();
            tabMotion.cancel();
            tabMotion = null;
        }
        styleTabs();
        if (settingsTab) { hideKeyboard(); render(); }
        if (!changed || !animate || width <= 0 || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            settingsScroll.setTranslationX(0);
            settingsScroll.setVisibility(settingsTab ? View.VISIBLE : View.GONE);
            download.setVisibility(settingsTab ? View.INVISIBLE : View.VISIBLE);
            return;
        }
        // Slide only the opaque settings surface over a stationary home page.
        int start = reversing ? Math.round(settingsScroll.getTranslationX()) : settingsTab ? width : 0;
        int end = settingsTab ? 0 : width;
        download.setVisibility(View.VISIBLE);
        settingsScroll.setTranslationX(start);
        settingsScroll.setVisibility(View.VISIBLE);
        tabMotion = android.animation.ValueAnimator.ofInt(start,end);
        tabMotion.setDuration(Math.max(75,Math.round(230f*Math.abs(end-start)/width)));
        tabMotion.setInterpolator(new android.view.animation.PathInterpolator(.2f,.8f,.2f,1f));
        tabMotion.addUpdateListener(a -> settingsScroll.setTranslationX((int)a.getAnimatedValue()));
        tabMotion.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animator) {
                tabMotion = null;
                if (onSettings) download.setVisibility(View.INVISIBLE);
                else settingsScroll.setVisibility(View.GONE);
                settingsScroll.setTranslationX(0);
            }
        });
        tabMotion.start();
    }

    private View downloadPage() {
        var page = Ui.column(this);
        page.setFocusableInTouchMode(true);
        downloadScroll = new ScrollView(this); downloadScroll.setFillViewport(true);
        downloadScroll.setClipToPadding(false);
        var content = Ui.column(this);
        content.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), Ui.dp(this, 24));
        downloadScroll.addView(content);
        page.addView(downloadScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        content.setGravity(Gravity.BOTTOM);
        page.setClipChildren(false);
        page.setClipToPadding(false);
        var composer = Ui.row(this);
        composer.setBackground(Ui.floatingShape(this,Ui.cardColor(this)));
        composer.setElevation(Ui.dp(this,12));
        composer.setOutlineSpotShadowColor(0x55000000);
        composer.setPadding(Ui.dp(this,3),Ui.dp(this,4),Ui.dp(this,3),Ui.dp(this,4));
        composer.addView(Ui.iconAction(this, R.drawable.ic_paste_link, "从剪贴板粘贴", this::pasteClipboard));
        input = new EditText(this);
        input.setBackground(null); input.setTextSize(15); input.setTextColor(Ui.ink(this)); input.setHintTextColor(Ui.muted(this));
        input.setHint("粘贴分享链接");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setMinLines(1); input.setMaxLines(4);
        input.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        input.setContentDescription("分享链接输入框");
        var trash = Ui.iconAction(this, R.drawable.ic_clear_link, "清空分享链接", this::clearInput);
        trash.setVisibility(View.GONE);
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                UiMotion.visible(trash,s.length() > 0);
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        composer.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        composer.addView(trash);
        var send = Ui.iconAction(this,R.drawable.ic_parse,"读取链接并解析",this::parseInput);
        int color = Ui.accent(this);
        send.setImageTintList(ColorStateList.valueOf(Ui.onAccent(color)));
        int inset = Ui.dp(this,5);
        send.setBackground(new android.graphics.drawable.InsetDrawable(Ui.shape(color,22,this),inset));
        send.setPadding(0,0,0,0);
        composer.addView(send);
        var bar = new LinearLayout.LayoutParams(-1,-2);
        bar.setMargins(Ui.dp(this,7),0,Ui.dp(this,7),Ui.dp(this,16));
        page.addView(composer,bar);
        emptyState = emptyState();
        content.addView(emptyState,new LinearLayout.LayoutParams(-1,-2));
        parseResults = Ui.column(this);
        var downloadActions = Ui.row(this);
        downloadCount = Ui.text(this, "", 12, Ui.muted(this));
        downloadActions.addView(downloadCount);
        clearFinishedTasks = Ui.iconAction(this,R.drawable.ic_clear_link,"清理下载任务",app.batch::clearFinished);
        var clearLayout = new LinearLayout.LayoutParams(-2, -2);
        clearLayout.setMarginStart(Ui.dp(this, 8));
        clearLayout.width = clearLayout.height = Ui.dp(this,44);
        downloadActions.addView(clearFinishedTasks, clearLayout);
        downloadHeader = sectionHeader("下载任务", downloadActions);
        downloadHeader.setVisibility(View.GONE);
        content.addView(downloadHeader);
        content.addView(parseResults, new LinearLayout.LayoutParams(-1, -2));
        results = Ui.column(this);
        var resultsLayout = new LinearLayout.LayoutParams(-1, -2);
        resultsLayout.bottomMargin = Ui.dp(this, 20);
        content.addView(results, resultsLayout);
        return page;
    }

    private View sectionHeader(String title, View action) {
        var header = Ui.row(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        var label = Ui.heading(this, title, 22);
        header.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        if (action != null) header.addView(action);
        var lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 4);
        lp.bottomMargin = Ui.dp(this, 8);
        header.setLayoutParams(lp);
        return header;
    }

    private void pasteClipboard() {
        String text = PocketApp.clipboard(this);
        if (text.isEmpty()) { Toast.makeText(this, "剪贴板为空", Toast.LENGTH_SHORT).show(); return; }
        input.setText(text); input.setSelection(input.getText().length());
    }

    private void parseInput() { parseComposer(true); }

    private void parseComposer(boolean force) {
        hideResult = false;
        String text = input.getText().toString().trim();
        if (text.isEmpty()) { text = PocketApp.clipboard(this); if (!text.isEmpty()) input.setText(text); }
        var links = ShareLink.extractAll(text, BatchDownloads.LIMIT + 1);
        if (links.isEmpty()) { app.error = "未找到抖音、小红书或B站作品链接"; app.changed(); return; }
        hideKeyboard();
        shownKey = "";
        if (links.size() > 1) {
            hideResult = true;
            if (links.size() > BatchDownloads.LIMIT || !app.batch.startManual(links)) {
                hideResult = false;
                Toast.makeText(this, links.size() > BatchDownloads.LIMIT ? "一次最多提交 50 条链接" : "链接已在任务列表中，或列表已满",
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }
        // Explicit parse in the app: always show the result for selection, never auto-download.
        app.batch.clearFinished();
        submitFromDownload(links.get(0).url(), force);
    }

    private void submitFromDownload(String text, boolean force) {
        ShareLink link = ShareLink.extract(text);
        if (BiliForwardActivity.openIfAvailable(this, link)) return;
        if (!DouyinLoginPrompt.shouldShow(app, link)) {
            parseSingle(link, force);
            return;
        }
        if (pendingDouyinPrompt != null) return;
        pendingDouyinPrompt = link;
        pendingDouyinForce = force;
        showPendingDouyinPrompt();
    }

    private void parseSingle(ShareLink link, boolean force) {
        if (link != null) {
            if (!app.parseManually(link, force))
                Toast.makeText(this, "下载列表已满", Toast.LENGTH_SHORT).show();
        }
    }

    private void showPendingDouyinPrompt() {
        ShareLink link = pendingDouyinPrompt;
        if (link == null || douyinDialog != null || !hasWindowFocus() || isFinishing()) return;
        boolean force = pendingDouyinForce;
        douyinDialog = DouyinLoginPrompt.show(this, link, false, () -> parseSingle(link, force));
        douyinDialog.setOnDismissListener(dialog -> {
            pendingDouyinPrompt = null;
            douyinDialog = null;
        });
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) showPendingDouyinPrompt();
        if (hasFocus && updates != null) updates.automatic();
    }

    private void clearInput() {
        input.setText("");
        hideResult = true;
        shownKey = "";
        hideKeyboard();
        input.clearFocus();
        render();
    }

    private void hideKeyboard() {
        var im = getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (im != null && input != null) im.hideSoftInputFromWindow(input.getWindowToken(), 0);
    }

    // ---------- settings ----------

    private void settingsDetail(boolean appearance) {
        preferences.close();
        var dialog = new UiMotion.PageDialog(this);
        homeDialog = dialog;
        var root = Ui.column(this);
        Ui.insets(this,root);
        // Let the elevated back button draw into the top and side insets.
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.setBackgroundColor(preferences.background());
        var list = Ui.column(this);
        var page = new SettingsUi(this,list);
        var header = page.header(appearance ? "悬浮外观" : "平台登录",dialog::closePage);
        root.addView(header,-1,Ui.dp(this,44));
        Ui.gap(root,24);
        var scroll = new ScrollView(this);
        scroll.addView(list);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if (appearance) AppearanceSettings.add(this,page);
        else {
            accounts = new AccountSettings(this,app,page,header);
            accounts.render();
        }
        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            if (homeDialog != dialog) return;
            homeDialog = null;
            if (accounts != null) { accounts.close(); accounts = null; }
        });
        dialog.show();
        if (!appearance) app.sessions.profiles(false);
    }

    private void buildSettings() {
        settings.removeAllViews();
        var display = preferences.group(null);
        preferences.choice(display, "外观", new String[]{"系统", "浅色", "深色"},
                Ui.themeMode(this), SettingsUi.Style.APPEARANCE, mode -> {
                    app.prefs().edit().putInt(Ui.THEME, mode).apply();
                    recreate();
                });
        preferences.choice(display, "主题色", Ui.COLOR_NAMES, Ui.accentIndex(this), SettingsUi.Style.COLOR, index -> {
            app.prefs().edit().putInt(Ui.ACCENT, index).apply();
            recreate();
        });
        var overlay = preferences.group("悬浮球");
        overlaySwitch = toggle(overlay, "悬浮球", null, app.overlayRunning, on -> {
            if (on) enableOverlay();
            else disableOverlay();
        });
        launchSwitch = toggle(overlay, "应用启动时自动开启悬浮球", null, app.overlayOnLaunch(),
                on -> {
                    app.prefs().edit().putBoolean(PocketApp.OVERLAY_ON_LAUNCH, on).apply();
                    app.changed();
                    if (launchModeSwitch != null) {
                        UiMotion.enabled(launchModeSwitch,on,.45f);
                        if (launchModeSwitch.getParent() instanceof View row) {
                            row.setEnabled(on);
                            row.setClickable(on);
                        }
                    }
                });
        launchModeSwitch = toggle(overlay, "以悬浮窗模式启动", null, app.overlayLaunchMode(),
                on -> {
                    app.prefs().edit().putBoolean(PocketApp.OVERLAY_LAUNCH_MODE, on).apply();
                    app.changed();
                });
        preferences.link(overlay, "快捷手势", this::showGestureGuide);
        preferences.note("无操作三分钟后自动贴边隐藏。");
        var save = preferences.group("下载");
        autoDownloadSwitch = toggle(save, "点击悬浮球自动下载", null, app.autoDownload(), app::setAutoDownload);
        highestSwitch = toggle(save, "自动下载最高画质", null, app.autoHighest(),
                on -> { app.prefs().edit().putBoolean(PocketApp.AUTO_HIGHEST, on).apply(); render(); });
        int[] steps = PocketApp.RESOLUTIONS;
        String[] labels = java.util.Arrays.stream(steps).mapToObj(PocketApp::resolutionName).toArray(String[]::new);
        qualityControls = preferences.choice(save, "默认画质", labels,
                java.util.Arrays.binarySearch(steps, app.preferredResolution()), SettingsUi.Style.QUALITY,
                index -> app.prefs().edit().putInt(PocketApp.PREF_RESOLUTION, steps[index]).apply());
        preferences.choice(save, "默认编码", PocketApp.CODECS,
                java.util.Arrays.asList(PocketApp.CODECS).indexOf(app.preferredCodec()), SettingsUi.Style.CODEC,
                index -> app.prefs().edit().putString(PocketApp.PREF_CODEC, PocketApp.CODECS[index]).apply());
        downloadModeHint = preferences.note("");

        var path = preferences.group("保存位置");
        preferences.link(path, "选择保存文件夹", this::pickFolder);
        restoreSavePath = preferences.link(path, "恢复默认", () -> {
            app.prefs().edit().remove(PocketApp.SAVE_TREE).remove(PocketApp.SAVE_TREE_NAME)
                    .remove(PocketApp.SAVE_ALBUM).remove(PocketApp.SAVE_ROOT).apply();
            render();
        });
        savePathText = preferences.note("");
        var links = preferences.group(null);
        preferences.link(links,"悬浮外观",() -> settingsDetail(true));
        preferences.link(links,"平台登录",() -> settingsDetail(false));

        if (UpdateFeed.APP.equals(getPackageName())) {
            updates = new AppUpdates(this);
            var updateCard = preferences.group("应用更新");
            toggle(updateCard, "自动检查更新", null, updates.enabled(), updates::setEnabled);
            var check = preferences.row(updateCard, "检查更新");
            check.setPaddingRelative(Ui.dp(this,20),0,Ui.dp(this,12),0);
            var refresh = Ui.iconAction(this,R.drawable.ic_refresh,"检查更新",v -> check.performClick());
            refresh.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            check.addView(refresh);
            check.setOnClickListener(v -> {
                if (UiMotion.canAnimate(refresh)) refresh.animate().rotationBy(360f).setDuration(480).start();
                updates.check(true);
            });
        }
        String version;
        try { version = getPackageManager().getPackageInfo(getPackageName(),0).versionName; }
        catch (PackageManager.NameNotFoundException ignored) { version = ""; }
        var source = preferences.note("");
        String prefix = "轻存 " + AppUpdates.displayVersion(version) + "   ·   ";
        var caption = new android.text.SpannableString(prefix + "GitHub   ·   使用引导");
        caption.setSpan(new android.text.style.URLSpan(UpdateFeed.REPOSITORY) {
            @Override public void onClick(View widget) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getURL()))); }
                catch (android.content.ActivityNotFoundException e) {
                    Toast.makeText(MainActivity.this, "没有可打开链接的浏览器", Toast.LENGTH_SHORT).show();
                }
            }
        }, prefix.length(), prefix.length()+6, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        caption.setSpan(new android.text.style.ClickableSpan() {
            @Override public void onClick(View widget) {
                tutorialOverlay = app.overlayRunning;
                tutorialLaunch = app.overlayOnLaunch();
                showOnboarding();
            }
        }, caption.length()-4,caption.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        source.setLinkTextColor(Ui.dark(this) ? 0xFF85B8FF : 0xFF155BC7);
        source.setGravity(Gravity.CENTER);
        source.setPadding(0,Ui.dp(this,24),0,Ui.dp(this,16));
        source.setText(caption);
        source.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
    }

    private void addChoice(LinearLayout row, Button chip) {
        chip.setTextSize(14);
        chip.setPadding(Ui.dp(this, 4), Ui.dp(this,6), Ui.dp(this, 4), Ui.dp(this,6));
        var params = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() > 0) params.setMarginStart(Ui.dp(this, 8));
        row.addView(chip, params);
    }

    private TextView small(String text) {
        var t = Ui.text(this, text, 12, Ui.muted(this));
        t.setPadding(0, Ui.dp(this, 6), 0, 0);
        return t;
    }

    private interface Toggle { void set(boolean on); }

    private Switch toggle(LinearLayout parent, String title, String hint, boolean value, Toggle changed) {
        boolean setting = parent.getParent() == settings;
        var s = Ui.toggle(this);
        if (setting) preferences.styleSwitch(s);
        s.setChecked(value);
        s.setContentDescription(title);
        s.setPadding(0, 0, 0, 0);
        s.setOnCheckedChangeListener((b, on) -> { if (!syncing) changed.set(on); });
        var line = setting ? preferences.row(parent,title) : Ui.row(this);
        if (setting) line.setPaddingRelative(Ui.dp(this,20), Ui.dp(this,7), Ui.dp(this,12), Ui.dp(this,7));
        else {
            line.setMinimumHeight(Ui.dp(this,48));
            UiMotion.press(line,.985f);
            line.addView(Ui.text(this,title,14,Ui.ink(this)),new LinearLayout.LayoutParams(0,-2,1));
            parent.addView(line, new LinearLayout.LayoutParams(-1,-2));
        }
        var switchLayout = new LinearLayout.LayoutParams(-2, -2);
        switchLayout.setMarginStart(Ui.dp(this, 12));
        line.addView(s, switchLayout);
        line.setOnClickListener(v -> { if (s.isEnabled()) s.setChecked(!s.isChecked()); });
        if (hint != null) parent.addView(small(hint));
        return s;
    }

    // ---------- onboarding ----------

    private void showOnboarding() {
        if (onboardingView != null) return;
        onboarding = true;
        mainContent.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        var shade = new FrameLayout(this);
        shade.setBackgroundColor(preferences.background());
        shade.setClickable(true);
        Ui.insets(this, shade);
        var page = Ui.column(this);
        page.setPadding(Ui.dp(this, 2),0,Ui.dp(this,2),Ui.dp(this,14));
        var panelLayout = new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER);
        shade.addView(page, panelLayout);
        onboardingView = shade;
        stage.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        shade.requestApplyInsets();
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, tutorialBack);
        onboardingStep(page, tutorialStep);
    }

    private void onboardingStep(LinearLayout page, int step) {
        boolean back = step < tutorialStep;
        tutorialStep = step;
        if (UiMotion.canAnimate(page)) {
            android.transition.TransitionManager.endTransitions(page);
            var swap = new android.transition.Slide(Gravity.RIGHT);
            swap.setMode(back ? android.transition.Visibility.MODE_OUT : android.transition.Visibility.MODE_IN);
            swap.addTarget(android.widget.ScrollView.class);
            android.transition.TransitionManager.beginDelayedTransition(page,swap.setDuration(205));
        }
        page.removeAllViews();
        tutorialLogins.clear();
        boolean replay = !needsTutorial(this);
        boolean last = step == GUIDE_TITLES.length - 1;
        var header = Ui.row(this);
        header.setMinimumHeight(Ui.dp(this, 48));
        if (step > 0) header.addView(Ui.iconAction(this, R.drawable.ic_back, "上一步", () -> onboardingStep(page, step-1)));
        else header.addView(new View(this),Ui.dp(this,44),1);
        var dots = Ui.row(this);
        dots.setGravity(Gravity.CENTER);
        dots.setContentDescription("使用引导，第 " + (step+1) + " 步，共 " + GUIDE_TITLES.length + " 步");
        dots.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        for (int i=0; i<GUIDE_TITLES.length; i++) {
            var dot = new View(this);
            dot.setBackground(Ui.shape(i == step ? Ui.accent(this) : Ui.line(this),4,this));
            var params = new LinearLayout.LayoutParams(Ui.dp(this,i==step ? 20 : 6),Ui.dp(this,6));
            params.setMarginStart(Ui.dp(this,5));
            dots.addView(dot,params);
        }
        UiMotion.enter(dots,0);
        header.addView(dots,new LinearLayout.LayoutParams(0,-2,1));
        if (replay) header.addView(Ui.iconAction(this,R.drawable.ic_close,"关闭使用引导",this::closeOnboarding));
        else if (!last) {
            var skip = Ui.text(this,"跳过",14,Ui.muted(this));
            skip.setGravity(Gravity.CENTER);
            UiMotion.press(skip);
            skip.setOnClickListener(v -> onboardingStep(page, GUIDE_TITLES.length-1));
            header.addView(skip,Ui.dp(this,44),Ui.dp(this,44));
        } else header.addView(new View(this),Ui.dp(this,44),1);
        page.addView(header);

        var scroll = new ScrollView(this);
        var content = Ui.column(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(preferences.background());
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(0,Ui.dp(this,18),0,Ui.dp(this,24));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        {
            var illustration = new ImageView(this);
            illustration.setImageResource(GUIDE_IMAGES[step]);
            illustration.setAdjustViewBounds(true);
            boolean compact = getResources().getConfiguration().screenHeightDp < 700;
            int imageHeight = last ? 126 : compact ? 196 : 252;
            illustration.setMaxHeight(Ui.dp(this, imageHeight));
            illustration.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (Ui.dark(this)) illustration.setBackground(Ui.shape(0xfff8f8f8,28,this));
            illustration.setClipToOutline(true);
            content.addView(illustration, new LinearLayout.LayoutParams(-1, -2));
            Ui.gap(content,last ? 18 : 36);
        }
        var title = Ui.heading(this, GUIDE_TITLES[step], 26);
        title.setGravity(Gravity.CENTER);
        title.setAccessibilityHeading(true);
        content.addView(title);
        Ui.gap(content, 10);
        var detail = Ui.text(this, GUIDE_DETAILS[step], 15, Ui.muted(this));
        detail.setGravity(Gravity.CENTER);
        detail.setLineSpacing(Ui.dp(this,4),1);
        detail.setPadding(Ui.dp(this,12),0,Ui.dp(this,12),0);
        content.addView(detail);
        if (!page.isLaidOut()) UiMotion.enter(content,10);
        if (last) {
            Ui.gap(content, 14);
            var platforms = Ui.row(this);
            platforms.setBaselineAligned(false);
            for (String platform : LoginSessions.PLATFORMS) {
                var login = Ui.pageButton(this, "", false,
                        () -> startActivity(LoginActivity.intent(this, platform, false, "")));
                tutorialLogins.put(platform, login);
                addChoice(platforms, login);
            }
            content.addView(platforms, new LinearLayout.LayoutParams(-1, -2));
            renderTutorialLogins();
            Ui.gap(content, 10);
            content.addView(Ui.divider(this));
            toggle(content, "开启悬浮球", "需要允许显示在其他应用上层", tutorialOverlay, on -> tutorialOverlay = on);
            toggle(content, "应用启动时自动开启悬浮球", null, tutorialLaunch, on -> tutorialLaunch = on);
        }

        page.addView(Ui.pageButton(this, last ? replay ? "完成" : "开始使用" : "下一步", true, () -> {
            if (last) finishOnboarding();
            else onboardingStep(page, step + 1);
        }));
    }

    private void onTutorialBack() {
        if (!needsTutorial(this)) closeOnboarding();
        else if (tutorialStep == 0) finish();
        else if (onboardingView instanceof FrameLayout shade && shade.getChildAt(0) instanceof LinearLayout page)
            onboardingStep(page, tutorialStep - 1);
    }

    private void closeOnboarding() {
        getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(tutorialBack);
        View exiting = onboardingView;
        if (UiMotion.canAnimate(exiting)) {
            exiting.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            exiting.animate().translationX(stage.getWidth()).setDuration(230)
                    .setInterpolator(new android.view.animation.PathInterpolator(.2f,.8f,.2f,1f))
                    .withEndAction(() -> stage.removeView(exiting)).start();
        } else stage.removeView(exiting);
        onboardingView = null;
        onboarding = false;
        tutorialLogins.clear();
        mainContent.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        tutorialStep = 0;
        acceptShared(getIntent());
        if (permissionAfterTutorial) {
            permissionAfterTutorial = false;
            enableOverlay();
        }
        render();
    }

    private void finishOnboarding() {
        boolean firstRun = !app.prefs().getBoolean(INTRODUCED, false);
        app.prefs().edit().putBoolean(INTRODUCED, true)
                .putInt(TUTORIAL_REVISION_KEY, TUTORIAL_REVISION)
                .putBoolean(PocketApp.OVERLAY_ON_LAUNCH, (!firstRun || tutorialOverlay) && tutorialLaunch).apply();
        boolean enable = tutorialOverlay || permissionAfterTutorial;
        permissionAfterTutorial = false;
        closeOnboarding();
        if (updates != null) updates.automatic();
        pendingNotificationRequest = firstRun;
        if (enable && !app.overlayRunning) enableOverlay();
        else if (!enable && app.overlayRunning) disableOverlay();
        requestFirstRunNotifications();
    }

    private void requestFirstRunNotifications() {
        // Wait for the overlay settings screen to close before showing another system prompt.
        if (!pendingNotificationRequest || openingOverlayPermission || isFinishing()) return;
        pendingNotificationRequest = false;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
    }

    // ---------- overlay & tile ----------

    private void pickFolder() {
        try {
            var picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            if (app.saveTree() != null) picker.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, app.saveTree());
            startActivityForResult(picker, PICK_FOLDER);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, "系统文件管理器不可用", Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == MANAGE_OVERLAY) {
            // A tile launch can resume this activity before Settings even opens.
            // Settings returns no grant result, so check the permission when it closes.
            boolean requested = openingOverlayPermission;
            openingOverlayPermission = false;
            if (requested && app.overlayAllowed() && !app.overlayRunning) startOverlay(true);
            render();
            return;
        }
        if (request != PICK_FOLDER || result != RESULT_OK || data == null || data.getData() == null) return;
        try {
            Uri tree = data.getData();
            var documents = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree,
                    android.provider.DocumentsContract.getTreeDocumentId(tree));
            String name;
            try (var cursor = getContentResolver().query(documents, new String[]{"_display_name", "flags"}, null, null, null)) {
                if (cursor == null || !cursor.moveToFirst()
                        || (cursor.getInt(1) & android.provider.DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE) == 0)
                    throw new IllegalArgumentException("Read-only folder");
                name = cursor.getString(0);
            }
            int access = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
            if ((data.getFlags() & access) != access) throw new SecurityException("Missing folder access");
            getContentResolver().takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            app.prefs().edit().putString(PocketApp.SAVE_TREE, tree.toString())
                    .putString(PocketApp.SAVE_TREE_NAME, name == null ? "所选文件夹" : name).apply();
            render();
        } catch (RuntimeException e) {
            Toast.makeText(this, "无法写入此文件夹，请重新选择", Toast.LENGTH_LONG).show();
        }
    }

    private void enableOverlay() {
        if (!app.overlayAllowed()) {
            if (openingOverlayPermission) return;
            openingOverlayPermission = true;
            try {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())), MANAGE_OVERLAY);
            } catch (android.content.ActivityNotFoundException | SecurityException e) {
                openingOverlayPermission = false;
                Toast.makeText(this, "请在系统设置中允许悬浮窗", Toast.LENGTH_LONG).show();
                render();
            }
        } else {
            startOverlay(true);
        }
    }

    private void startOverlay(boolean report) {
        if (!app.startOverlay() && report)
            Toast.makeText(this, "无法启动悬浮球，请检查系统后台运行设置", Toast.LENGTH_LONG).show();
    }

    private void disableOverlay() {
        openingOverlayPermission = false;
        app.prefs().edit().putBoolean("overlay_wanted", false).apply();
        stopService(new Intent(this, OverlayService.class));
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants); render();
    }

    @Override protected void onResume() {
        super.onResume(); app.watch(refresh);
        requestFirstRunNotifications();
        if (favorites != null) favorites.onHostResume();
        app.sessions.checkAll();
        if (updates != null) updates.resume();
        render();
    }

    @Override protected void onPause() {
        preferences.close();
        if (updates != null) updates.pause();
        app.unwatch(refresh);
        super.onPause();
    }

    @Override protected void onDestroy() {
        closeNavigation();
        if (tabMotion != null) { tabMotion.removeAllListeners(); tabMotion.cancel(); }
        if (library != null) library.dismiss();
        if (accounts != null) accounts.close();
        if (homeDialog != null) homeDialog.dismiss();
        if (updates != null) updates.close();
        if (douyinDialog != null) {
            douyinDialog.setOnDismissListener(null);
            douyinDialog.dismiss();
        }
        super.onDestroy();
    }

    // ---------- rendering ----------

    private void render() {
        if (results == null) return;
        renderSettingsState();
        renderTutorialLogins();
        boolean keepHeading = parseResults.getVisibility() == View.VISIBLE || app.queued() > 0
                || app.resolving || DownloadRows.hasRows(app);
        if (TransferMotion.removing(results,downloadHeader,keepHeading,this::render)) return;
        String parseKey = parseKey();
        String taskKey = DownloadRows.key(app) + "|" + app.queued();
        if (!parseKey.equals(shownKey) || !taskKey.equals(shownDownloadKey)) {
            var content = (android.view.ViewGroup)results.getParent();
            UiMotion.change(content,UiMotion.Card.class,emptyState,downloadHeader,downloadCount,clearFinishedTasks);
        }
        renderParseSection(parseKey);
        renderDownloadSection(taskKey);
        updateEmptyState();
        if (library != null) library.refresh();
    }

    private void updateEmptyState() {
        if (emptyState == null || input == null) return;
        boolean show = downloadHeader.getVisibility() == View.GONE;
        emptyState.setVisibility(show ? View.VISIBLE : View.GONE);
        ((LinearLayout)emptyState.getParent()).setGravity(show ? Gravity.BOTTOM : Gravity.TOP);
        downloadScroll.setVerticalScrollBarEnabled(!show);
    }

    private void renderTutorialLogins() {
        tutorialLogins.forEach((platform, button) -> {
            boolean loggedIn = app.sessions.state(platform).loggedIn();
            String name = LoginSessions.name(platform);
            button.setText(loggedIn ? name + " · 已登录" : "登录" + name);
            button.setTextColor(loggedIn ? Ui.success(this) : Ui.ink(this));
        });
    }

    private void renderSettingsState() {
        boolean auto = app.autoDownload();
        boolean highest = app.autoHighest();
        syncing = true;
        autoDownloadSwitch.setChecked(auto);
        highestSwitch.setChecked(highest);
        UiMotion.enabled(highestSwitch,auto,.45f);
        downloadModeHint.setText(!auto ? "解析完成后手动选择并保存。"
                : highest ? "同一最高画质有多种编码时，优先使用默认编码。"
                : "默认画质或编码不可用时，悬浮窗会展开供你选择。");
        if (launchSwitch != null && launchSwitch.isChecked() != app.overlayOnLaunch()) launchSwitch.setChecked(app.overlayOnLaunch());
        if (launchModeSwitch != null) {
            if (launchModeSwitch.isChecked() != app.overlayLaunchMode()) launchModeSwitch.setChecked(app.overlayLaunchMode());
            UiMotion.enabled(launchModeSwitch,app.overlayOnLaunch(),.45f);
            if (launchModeSwitch.getParent() instanceof View row) {
                row.setEnabled(app.overlayOnLaunch());
                row.setClickable(app.overlayOnLaunch());
            }
        }
        if (overlaySwitch != null) overlaySwitch.setChecked(app.overlayRunning || openingOverlayPermission);
        syncing = false;
        UiMotion.enabled(qualityControls,!highest,.45f);
        if (savePathText != null) savePathText.setText(app.saveTree() == null
                ? "视频 " + app.relativeSavePath(android.os.Environment.DIRECTORY_MOVIES)
                    + "\n图片 " + app.relativeSavePath(android.os.Environment.DIRECTORY_PICTURES)
                : app.prefs().getString(PocketApp.SAVE_TREE_NAME, "所选文件夹"));
        if (restoreSavePath != null) UiMotion.visible(restoreSavePath,app.customSavePath());
        if (accounts != null) accounts.render();
    }

    /** Parse selection and transfer progress live in separate sections. */
    private String parseKey() {
        MediaInfo media = app.media;
        String phase = app.resolving ? "resolving" : app.downloading ? "downloading" : !app.error.isEmpty() ? "error:" + app.error
                : media != null ? (media.expired() ? "expired:" : "media:") + media.key() + ":" + media.resolvedAt() : "empty";
        return phase + "|" + hideResult + "|" + app.inputUrl + "|" + app.autoFlow + "|" + app.queued()
                + "|" + app.wasSaved(media) + "|" + app.saveTree();
    }

    private void renderParseSection(String key) {
        if (key.equals(shownKey)) return;
        MediaInfo media = app.media;
        shownKey = key;
        parseResults.removeAllViews(); albumPicker = null; saveButton = null;
        parseResults.setVisibility(View.GONE);
        if (hideResult) return;
        if (app.resolving) {
            var card = Ui.card(this);
            var status = Ui.row(this);
            status.addView(Ui.heading(this, "正在解析" + (app.link == null ? "" : " · " + app.link.platformName()), 16),
                    new LinearLayout.LayoutParams(0,-2,1));
            status.addView(Ui.action(this, "取消", false, app::cancelResolve));
            card.addView(status);
            card.addView(bar(true));
            parseResults.addView(card);
        } else if (!app.downloading && !app.error.isEmpty()) {
            var card = Ui.card(this);
            card.addView(Ui.heading(this, "未能完成", 17));
            Ui.gap(card, 6);
            card.addView(Ui.text(this, app.error, 14, Ui.warning(this)));
            if (!app.inputUrl.isEmpty()) card.addView(Ui.button(this, "重新解析", true, () -> submitFromDownload(app.inputUrl, true)));
            loginHelp(card, app.link == null ? null : app.link.platform(), app.error);
            parseResults.addView(card);
        } else if (!app.downloading && media != null) {
            parseResults.addView(mediaCard(media));
        }
        if (parseResults.getChildCount() > 0)
            parseResults.getChildAt(0).setTransitionName("parse:"+key.hashCode());
        parseResults.setVisibility(parseResults.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private void renderDownloadSection(String key) {
        if (key.equals(shownDownloadKey)) { DownloadRows.update(results, app); updateDownloadSectionVisibility(); return; }
        shownDownloadKey = key;
        results.removeAllViews();
        if (DownloadRows.hasRows(app)) {
            DownloadRows.addAll(results, app, Ui.ink(this), false);
        }
        if (app.queued() > 0) {
            var queued = Ui.card(this);
            queued.addView(Ui.text(this, "另有 " + app.queued() + " 项等待处理", 13, Ui.muted(this)));
            queued.setTransitionName("queued");
            results.addView(queued);
        }
        updateDownloadSectionVisibility();
    }

    private void updateDownloadSectionVisibility() {
        int pending = app.batch.pending() + (int) app.downloads.values().stream().filter(task -> task.single).count();
        downloadCount.setText(pending + " 项待完成");
        downloadCount.setVisibility(pending > 0 ? View.VISIBLE : View.GONE);
        boolean hasFinished = DownloadRows.hasFinishedRows(app);
        clearFinishedTasks.setVisibility(hasFinished ? View.VISIBLE : View.GONE);
        boolean visible = results.getChildCount() > 0;
        boolean show = visible || parseResults.getChildCount() > 0;
        downloadHeader.setVisibility(show ? View.VISIBLE : View.GONE);
        results.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private View mediaCard(MediaInfo media) {
        var card = Ui.card(this);
        if (media.expired()) {
            card.addView(Ui.heading(this, media.title(), 16));
            card.addView(small("下载地址已过期，请重新解析"));
            card.addView(Ui.button(this, "重新解析", true, () -> submitFromDownload(app.inputUrl, true)));
            return card;
        }
        var header = Ui.row(this);
        var cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(Ui.shape(Ui.soft(this), 12, this)); cover.setClipToOutline(true);
        cover.setContentDescription(media.isAlbum() ? "作品预览" : "视频封面");
        var coverLayout = new LinearLayout.LayoutParams(Ui.dp(this, 84), Ui.dp(this, 84));
        coverLayout.setMarginEnd(Ui.dp(this, 12));
        header.addView(cover, coverLayout);
        if (media.isAlbum() && !media.images().isEmpty())
            PreviewImages.loadCover(cover, media.images().get(0).previewUrl(), media.referer());
        else PreviewImages.loadCover(cover, media.coverUrl(), media.referer());
        var labels = Ui.column(this);
        header.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        var title = Ui.heading(this, media.title(), 15);
        title.setMaxLines(2); title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(title);
        Ui.gap(labels, 4);
        String creator = media.author() == null || media.author().isEmpty() ? "" : " · " + media.author();
        labels.addView(Ui.text(this, media.platformName() + creator, 12, Ui.muted(this)));
        card.addView(header);
        if (!media.qualityNotice().isEmpty()) { Ui.gap(card, 6); card.addView(Ui.text(this, media.qualityNotice(), 13, Ui.warning(this))); }
        if (media.needsBiliLogin()) loginHelp(card, media.platform(), "登录");
        Ui.gap(card, 14);
        if (media.isAlbum()) {
            int[] selection = app.submittedAlbumIndexes();
            if (selection == null && media.images().size() > 1) selection = new int[0];
            albumPicker = new MediaPicker.Album(this, media, 3, Ui.ink(this), selection, this::updateSave);
            card.addView(albumPicker);
            saveButton = Ui.button(this, "", true, () -> { if (albumPicker != null) app.startDownload(0, albumPicker.selection()); });
        } else if (media.variants().isEmpty()) {
            card.addView(small("暂无可下载版本"));
        } else {
            card.addView(new MediaPicker.Video(this,media,app.suggestedVariant,app::startDownload));
        }
        if (saveButton != null) card.addView(saveButton);
        if (app.queued() > 0) card.addView(Ui.button(this, "跳过，处理下一项", false, app::skipCurrent));
        updateSave();
        return card;
    }

    private void updateSave() {
        if (saveButton == null) return;
        if (albumPicker != null) {
            int n = albumPicker.count();
            saveButton.setText(n == albumPicker.total() ? "保存全部 " + n + " 项" : "保存所选 " + n + " 项");
            UiMotion.enabled(saveButton,n > 0,.5f);
        }
    }

    /** Contextual login entry: only when the platform/result actually needs it. */
    private void loginHelp(LinearLayout card, String platform, String reason) {
        if (platform == null) return;
        boolean bili = platform.equals("bili");
        boolean needs = reason != null && (reason.contains("登录") || reason.contains("验证") || reason.contains("受限"));
        if (!needs) return;
        card.addView(Ui.button(this, bili ? "登录账号" : "登录 / 验证" + LoginSessions.name(platform), bili,
                () -> startActivity(LoginActivity.intent(this, platform, false, app.inputUrl))));
    }

    private ProgressBar bar(boolean indeterminate) {
        var p = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(100); p.setIndeterminate(indeterminate);
        Ui.styleDownloadProgress(p);
        var lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 6)); lp.topMargin = Ui.dp(this, 12);
        p.setLayoutParams(lp);
        return p;
    }

    private View shortcut(int icon, String title, Runnable click) {
        var label = Ui.text(this,title,16,Ui.muted(this));
        var glyph = getDrawable(icon).mutate();
        glyph.setTint(Ui.muted(this));
        label.setCompoundDrawablesRelativeWithIntrinsicBounds(glyph,null,null,null);
        label.setCompoundDrawablePadding(Ui.dp(this,14));
        label.setGravity(Gravity.CENTER_VERTICAL);
        label.setMinHeight(Ui.dp(this,48));
        UiMotion.press(label,.97f);
        label.setOnClickListener(v -> click.run());
        label.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x18888888),
                Ui.shape(0x00000000,16,this),null));
        return label;
    }

    private View emptyState() {
        var box = Ui.column(this);
        box.addView(Ui.text(this,"想下载什么内容？",22,Ui.ink(this)));
        Ui.gap(box,14);
        box.addView(shortcut(R.drawable.ic_history,"最近保存",this::openLibrary));
        box.addView(shortcut(R.drawable.ic_paste_link,"粘贴分享链接",this::pasteClipboard));
        return box;
    }

    private void showGestureGuide() {
        var guide = new UiMotion.PageDialog(this);
        homeDialog = guide;
        var root = Ui.column(this);
        root.setBackgroundColor(preferences.background());
        Ui.insets(this,root);
        root.addView(preferences.header("快捷手势",guide::closePage),new LinearLayout.LayoutParams(-1,Ui.dp(this,44)));
        var scroll = new ScrollView(this);
        var box = Ui.column(this);
        var heading = Ui.heading(this,"用好悬浮球的\n四种手势",26);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0,Ui.dp(this,38),0,Ui.dp(this,30));
        box.addView(heading);
        int[] icons = {R.drawable.gesture_0,R.drawable.gesture_1,R.drawable.gesture_2,R.drawable.gesture_3};
        String[] titles = {"单击","双击","拖动","长按"};
        String[] hints = {"复制分享链接后，轻点悬浮球读取链接并开始解析。","连续轻点两次，悬浮球收进屏幕边缘。点边缘短条恢复。","按住悬浮球拖到想放的位置，松手后它会自动贴边。","按住悬浮球不松手，暂停下载并退出轻存。"};
        for (int i=0; i<icons.length; i++) {
            var card = Ui.row(this);
            int pad = Ui.dp(this,14);
            card.setPadding(pad,Ui.dp(this,18),pad,Ui.dp(this,18));
            card.setMinimumHeight(Ui.dp(this,100));
            card.setBackground(Ui.outline(Ui.cardColor(this),Ui.line(this),22,this));
            var picture = new ImageView(this);
            picture.setImageResource(icons[i]);
            if (Ui.dark(this)) picture.setBackground(Ui.shape(0xfff5f5f5,14,this));
            card.addView(picture,Ui.dp(this,76),Ui.dp(this,54));
            var text = Ui.column(this);
            text.setPadding(pad,0,0,0);
            text.addView(Ui.heading(this,titles[i],16));
            Ui.gap(text,5);
            text.addView(Ui.text(this,hints[i],13,Ui.muted(this)));
            card.addView(text,new LinearLayout.LayoutParams(0,-2,1));
            box.addView(card);
            Ui.gap(box,14);
        }
        scroll.addView(box);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        guide.setContentView(root);
        guide.show();
    }

}
