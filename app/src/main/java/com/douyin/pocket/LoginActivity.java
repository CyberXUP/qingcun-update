package com.douyin.pocket;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Toast;

public final class LoginActivity extends Activity {
    static final String RETRY_TASK = "retry_download_task";
    private WebView web;
    private PocketApp app;
    private String platform,retryUrl;
    private boolean returned,returnToOverlay,resumed,retryAutomatically,firstDouyinParse;
    private SettingsUi controls;
    private FrameLayout bottom;
    private boolean menuHidden;
    private int scrollDistance;
    private boolean manualCheck;
    private Toast message;
    private boolean desktopMode=true;
    private final Runnable poll=this::check;
    static Intent intent(android.content.Context context,String platform,boolean overlay,String retryUrl){
        return new Intent(context,LoginActivity.class).putExtra("platform",LoginSessions.valid(platform)).putExtra("return_overlay",overlay).putExtra("retry_url",retryUrl==null?"":retryUrl);
    }
    static Intent forFirstDouyinParse(android.content.Context context, String url, boolean automatic, boolean overlay) {
        return intent(context, "douyin", overlay, url)
                .putExtra("first_douyin_parse", true).putExtra("retry_automatically", automatic);
    }
    @Override public void onCreate(Bundle b) {
        if (Ui.dark(this)) setTheme(R.style.PocketDark);
        super.onCreate(b);app=PocketApp.of(this);app.loginActive=true;
        Ui.edgeToEdge(getWindow());
        if (android.os.Build.VERSION.SDK_INT >= 34)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE,R.anim.page_still,R.anim.page_out);
        platform=LoginSessions.valid(getIntent().getStringExtra("platform"));returnToOverlay=getIntent().getBooleanExtra("return_overlay",false);
        if (app.sessions.clearing(platform)) {
            android.widget.Toast.makeText(this,"正在退出账号，请稍后再登录",android.widget.Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        retryUrl=getIntent().getStringExtra("retry_url");if(retryUrl==null)retryUrl="";
        firstDouyinParse=getIntent().getBooleanExtra("first_douyin_parse",false);
        retryAutomatically=b==null?getIntent().getBooleanExtra("retry_automatically",app.autoFlow):b.getBoolean("retry_automatically");
        if(b!=null)desktopMode=b.getBoolean("desktop",true);
        if(!firstDouyinParse&&!getIntent().getBooleanExtra(RETRY_TASK,false)&&app.resolving)app.cancelResolve();
        if(OverlayService.current!=null)OverlayService.current.showLoginWindow(true);
        var root=new FrameLayout(this);root.setBackgroundColor(Ui.bg(this));
        root.setOnApplyWindowInsetsListener((view,insets)->{
            var bars=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout()|android.view.WindowInsets.Type.ime());
            view.setPadding(bars.left,bars.top,bars.right,bars.bottom);return insets;
        });
        web=new WebView(this);web.setContentDescription(LoginSessions.name(platform)+"全屏登录网页");web.setBackgroundColor(android.graphics.Color.WHITE);LoginSessions.configure(web);
        applyPageMode();
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest request) {
                if(!request.isForMainFrame())return !"https".equals(request.getUrl().getScheme());
                return !LoginSessions.allowed(platform,request.getUrl().toString());
            }
            @Override public void onPageStarted(WebView view,String url,android.graphics.Bitmap icon) {
                scrollDistance = 0;
                slideMenu(false);
            }
            @Override public void onPageFinished(WebView view,String url){if(resumed){app.main.removeCallbacks(poll);app.main.postDelayed(poll,900);}}
            @Override public void onReceivedError(WebView view,WebResourceRequest request,WebResourceError error){
                if(request.isForMainFrame() && resumed && !isFinishing())
                    notifyUser("无法打开登录页，请检查网络后重试。");
            }
        });
        root.addView(web,new FrameLayout.LayoutParams(-1,-1));
        controls = new SettingsUi(this);
        var top = floatingControl(root,Gravity.TOP);
        controls.addBackButton(top,"返回",this::finish);
        bottom = floatingControl(root,Gravity.BOTTOM);
        var more = Ui.iconAction(this,R.drawable.ic_more,"更多操作",this::showActions);
        controls.addHeaderButton(bottom,more,Gravity.START);
        web.setOnScrollChangeListener((v,x,y,oldX,oldY) -> onPageScroll(y,oldY));
        setContentView(root);
        UiMotion.enter(top,6);
        UiMotion.enter(bottom,6);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if(b==null||web.restoreState(b.getBundle("login_web"))==null)web.loadUrl(LoginSessions.loginUrl(platform));
    }
    private void onPageScroll(int y,int oldY) {
        if (y == oldY || controls.menuShowing() || !resumed) return;
        if (y <= 0) {
            scrollDistance = 0;
            slideMenu(false);
            return;
        }
        int delta = y - Math.max(0,oldY);
        // Count only travel towards the next state, with a shorter return gesture.
        scrollDistance = Math.max(0,scrollDistance + (menuHidden ? -delta : delta));
        if (scrollDistance >= Ui.dp(this,menuHidden ? 10 : 20)) {
            scrollDistance = 0;
            slideMenu(!menuHidden);
        }
    }

    private void slideMenu(boolean hide) {
        if (menuHidden == hide || bottom.getHeight() == 0) return;
        menuHidden = hide;
        bottom.clearAnimation();
        bottom.animate().cancel();
        bottom.setVisibility(android.view.View.VISIBLE);
        float target = hide ? bottom.getHeight() + Ui.dp(this,8) : 0f;
        Runnable finish = () -> {
            if (menuHidden) bottom.setVisibility(android.view.View.INVISIBLE);
        };
        if (UiMotion.canAnimate(bottom)) {
            bottom.animate().translationY(target).setDuration(hide ? 190 : 235)
                    .setInterpolator(new android.view.animation.PathInterpolator(.22f,.72f,.18f,1f))
                    .withEndAction(finish).start();
        } else {
            bottom.setTranslationY(target);
            finish.run();
        }
    }

    private FrameLayout floatingControl(FrameLayout root,int edge) {
        // Keep a soft outline on white web pages even when system shadows are disabled.
        var holder = new FrameLayout(this);
        int pad = Ui.dp(this,14);
        int size = Ui.dp(this,44) + 2*pad;
        holder.setPadding(pad,pad,pad,pad);
        holder.setClipToPadding(false);
        var shadow = new android.graphics.drawable.GradientDrawable();
        shadow.setGradientType(android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT);
        shadow.setGradientCenter(.5f,.53f);
        shadow.setGradientRadius(size/2f);
        shadow.setColors(new int[]{0x36000000,0x30000000,0x13000000,0x00000000},
                new float[]{0,.57f,.72f,1});
        holder.setBackground(shadow);
        var bounds = new FrameLayout.LayoutParams(size,size,Gravity.START | edge);
        bounds.setMarginStart(Ui.dp(this,4));
        if (edge == Gravity.BOTTOM) bounds.bottomMargin = Ui.dp(this,6);
        root.addView(holder,bounds);
        return holder;
    }

    private void applyPageMode() {
        web.getSettings().setUserAgentString(desktopMode ? HttpAccess.DESKTOP : HttpAccess.MOBILE);
        // The Bilibili desktop login form uses a fixed-width layout even with a mobile viewport.
        int width = getWindowManager().getCurrentWindowMetrics().getBounds().width();
        web.setInitialScale(desktopMode && platform.equals("bili") ? Math.max(1,width*100/1200) : 0);
    }

    private void showActions(android.view.View more) {
        controls.bottomActions(more,
                new SettingsUi.Action(R.drawable.ic_select,"检查并返回",() -> {
                    manualCheck = true;
                    notifyUser("正在检查登录状态…");
                    check();
                }),
                new SettingsUi.Action(R.drawable.ic_refresh,"刷新网页",web::reload),
                new SettingsUi.Action(desktopMode ? R.drawable.ic_mobile : R.drawable.ic_display,
                        desktopMode ? "切换到手机版" : "切换到电脑版",() -> {
                    desktopMode = !desktopMode;
                    applyPageMode();
                    web.loadUrl(LoginSessions.loginUrl(platform));
                }));
    }

    private void notifyUser(String text) {
        if (message != null) message.cancel();
        message = Toast.makeText(this,text,Toast.LENGTH_SHORT);
        message.show();
    }

    private void check(){
        if(!resumed||returned||isFinishing())return;
        app.main.removeCallbacks(poll);app.main.postDelayed(poll,4000);
        app.sessions.check(platform,web,this::verified);
    }
    void verified(LoginState.Result result){
        if(!resumed||returned||isFinishing()||isDestroyed())return;
        if(result.loggedIn()){
            returned=true;CookieManager.getInstance().flush();
            if(firstDouyinParse)DouyinLoginPrompt.acknowledge(app);
            app.main.removeCallbacks(poll);if(returnToOverlay)finishAndRemoveTask();else finish();
            if(!retryUrl.isEmpty()){
                var link=ShareLink.extract(retryUrl);
                if(link!=null&&link.platform().equals(platform)&&!app.exiting)
                    app.main.postDelayed(()->{
                        if(app.exiting)return;
                        if(getIntent().getBooleanExtra(RETRY_TASK,false))app.batch.retryAfterLogin(link);
                        else if(firstDouyinParse&&returnToOverlay)app.batch.submitFloating(link,true);
                        else if(firstDouyinParse&&!retryAutomatically)app.parseManually(link,true);
                        else app.submit(link.url(),true,retryAutomatically);
                    },350);
            }
        } else if (manualCheck) {
            notifyUser(result.message() + "，登录成功后会自动返回");
        }
        manualCheck = false;
    }
    @Override protected void onResume(){super.onResume();resumed=true;app.main.postDelayed(poll,1200);}
    @Override protected void onPause(){resumed=false;app.main.removeCallbacks(poll);super.onPause();}
    @Override protected void onSaveInstanceState(Bundle out){
        out.putBoolean("desktop",desktopMode);
        out.putBoolean("retry_automatically",retryAutomatically);
        if(web!=null){var page=new Bundle();web.saveState(page);out.putBundle("login_web",page);}
        super.onSaveInstanceState(out);
    }
    @Override public void finish() {
        super.finish();
        if (android.os.Build.VERSION.SDK_INT < 34)
            overridePendingTransition(R.anim.page_still,R.anim.page_out);
    }

    @Override protected void onDestroy() {
        resumed=false;app.main.removeCallbacks(poll);
        if (controls != null) controls.close();
        if (bottom != null) bottom.animate().cancel();
        if (web != null) web.setOnScrollChangeListener(null);
        if (message != null) message.cancel();
        if(web!=null){
            app.sessions.detach(web);
            web.stopLoading();
            if(web.getParent() instanceof ViewGroup root)root.removeView(web);
            web.destroy();web=null;
        }
        CookieManager.getInstance().flush();
        if(!isChangingConfigurations()){
            app.loginActive=false;
            if(OverlayService.current!=null){OverlayService.current.showLoginWindow(false);if(returnToOverlay&&!firstDouyinParse&&!app.exiting)app.main.postDelayed(()->{if(OverlayService.current!=null&&!app.loginActive)OverlayService.current.openPanel(false);},150);}
        }
        super.onDestroy();
    }
}
