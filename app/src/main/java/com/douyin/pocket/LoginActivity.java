package com.douyin.pocket;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;

public final class LoginActivity extends Activity {
    static final String RETRY_TASK = "retry_download_task";
    private WebView web;
    private PocketApp app;
    private String platform,retryUrl;
    private boolean returned,returnToOverlay,resumed,retryAutomatically,firstDouyinParse;
    private android.widget.TextView status;
    private android.widget.Button desktop;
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
        var root=Ui.column(this);root.setBackgroundColor(Ui.bg(this));
        root.setOnApplyWindowInsetsListener((view,insets)->{
            var bars=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout()|android.view.WindowInsets.Type.ime());
            view.setPadding(bars.left,bars.top,bars.right,bars.bottom);return insets;
        });
        var toolbar=Ui.column(this);toolbar.setPadding(Ui.dp(this,12),Ui.dp(this,6),Ui.dp(this,12),Ui.dp(this,6));
        toolbar.addView(Ui.heading(this,LoginSessions.name(platform)+"登录 / 验证",17));
        status=Ui.text(this,"登录成功后自动返回 · 可双指缩放",12,Ui.muted(this));toolbar.addView(status);
        var actions=new LinearLayout(this);var back=Ui.button(this,"返回",false,this::finish);var check=Ui.button(this,"检查并返回",true,this::check);
        desktop=Ui.button(this,desktopMode?"切手机版":"切电脑版",false,()->{
            desktopMode=!desktopMode;desktop.setText(desktopMode?"切手机版":"切电脑版");
            web.getSettings().setUserAgentString(desktopMode?HttpAccess.DESKTOP:HttpAccess.MOBILE);web.loadUrl(LoginSessions.loginUrl(platform));
        });
        for(var button:new android.widget.Button[]{back,check,desktop}){
            button.setPadding(Ui.dp(this,4),Ui.dp(this,5),Ui.dp(this,4),Ui.dp(this,5));
            var lp = new LinearLayout.LayoutParams(0,-2,1);
            if(actions.getChildCount()>0) lp.setMarginStart(Ui.dp(this,8));
            actions.addView(button,lp);
        }
        toolbar.addView(actions);root.addView(toolbar);
        web=new WebView(this);web.setContentDescription(LoginSessions.name(platform)+"全屏登录网页");web.setBackgroundColor(android.graphics.Color.WHITE);LoginSessions.configure(web);
        web.getSettings().setUserAgentString(desktopMode?HttpAccess.DESKTOP:HttpAccess.MOBILE);
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest request) {
                if(!request.isForMainFrame())return !"https".equals(request.getUrl().getScheme());
                return !LoginSessions.allowed(platform,request.getUrl().toString());
            }
            @Override public void onPageFinished(WebView view,String url){if(resumed){app.main.removeCallbacks(poll);app.main.postDelayed(poll,900);}}
            @Override public void onReceivedError(WebView view,WebResourceRequest request,WebResourceError error){
                if(request.isForMainFrame()){
                    status.setText("无法打开登录页，请检查网络后重试。");
                    status.setTextColor(Ui.warning(LoginActivity.this));
                }
            }
        });
        root.addView(web,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);
        UiMotion.enter(toolbar,6);
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if(b==null||web.restoreState(b.getBundle("login_web"))==null)web.loadUrl(LoginSessions.loginUrl(platform));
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
        }else{status.setText(result.message()+" · 完成登录后会自动返回");status.setTextColor(result.status()==LoginState.Status.UNKNOWN?Ui.warning(this):Ui.muted(this));}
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
        if(web!=null){
            app.sessions.detach(web);
            web.stopLoading();
            if(web.getParent() instanceof LinearLayout root)root.removeView(web);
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
