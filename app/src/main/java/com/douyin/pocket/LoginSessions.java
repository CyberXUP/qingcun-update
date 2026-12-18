package com.douyin.pocket;

import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import java.util.Map;
import java.util.HashMap;
import java.util.function.Consumer;

/** Stores only the last verification summary and throttles background requests per platform. */
final class LoginSessions {
    static final String[] PLATFORMS={"bili","douyin","xhs"};
    private static final long CHECK_INTERVAL_MS=60*60_000L;
    private final PocketApp app;
    private final Map<String,LoginState.Result> states=new HashMap<>();
    private final Map<String,Check> checks=new HashMap<>();
    private final java.util.concurrent.ExecutorService worker=java.util.concurrent.Executors.newFixedThreadPool(2);
    LoginSessions(PocketApp app){this.app=app;}
    static String valid(String p){return p!=null&&java.util.List.of(PLATFORMS).contains(p)?p:"douyin";}
    static String name(String p){return switch(p){case "bili"->"B站";case "xhs"->"小红书";default->"抖音";};}
    static String home(String p){return switch(p){case "bili"->"https://www.bilibili.com/";case "xhs"->"https://www.xiaohongshu.com/explore";default->"https://www.douyin.com/";};}
    static String loginUrl(String p){return p.equals("bili")?"https://passport.bilibili.com/login":home(p);}
    static boolean allowed(String p,String url){
        try{var uri=java.net.URI.create(url);String host=uri.getHost();String domain=switch(p){case "bili"->"bilibili.com";case "xhs"->"xiaohongshu.com";default->"douyin.com";};
            return NetworkTargets.secure(uri)&&NetworkTargets.within(host.toLowerCase(java.util.Locale.ROOT),domain);
        }catch(Exception e){return false;}
    }
    LoginState.Result state(String p){
        var live=states.get(p);
        if(live!=null)return live;
        var prefs=app.prefs();
        String key="login_result_"+p;
        try{
            return new LoginState.Result(LoginState.Status.valueOf(prefs.getString(key,"UNKNOWN")),
                    prefs.getString(key+"_message","尚未检验"),prefs.getLong(key+"_at",0));
        }catch(IllegalArgumentException ignored){
            return new LoginState.Result(LoginState.Status.UNKNOWN,"尚未检验",0);
        }
    }
    void store(String p,LoginState.Result result){
        states.remove(p);
        String key="login_result_"+p;
        app.prefs().edit().putString(key,result.status().name()).putString(key+"_message",result.message())
                .putLong(key+"_at",result.checkedAt()).apply();
        app.changed();
    }
    private boolean due(String p){
        long now=System.currentTimeMillis();
        long last=Math.max(state(p).checkedAt(),app.prefs().getLong("login_attempt_"+p,0));
        return last==0||now<last||now-last>=CHECK_INTERVAL_MS;
    }
    boolean canCheck(){for(String p:PLATFORMS)if(!checks.containsKey(p)&&due(p))return true;return false;}
    void checkAll(){for(String p:PLATFORMS)if(due(p))check(p,null,result->{});}
    boolean checking(){return !checks.isEmpty();}
    void cancelAll(){for(var check:new java.util.ArrayList<>(checks.values()))check.cancel();}
    void check(String platform,WebView visible,Consumer<LoginState.Result> callback){
        String p=valid(platform);if(checks.containsKey(p))return;
        Check check=new Check(p,visible,callback);checks.put(p,check);
        if(visible==null)app.prefs().edit().putLong("login_attempt_"+p,System.currentTimeMillis()).apply();
        if(state(p).checkedAt()==0)states.put(p,new LoginState.Result(LoginState.Status.CHECKING,"正在检验…",0));
        app.changed();check.start();
    }
    final class Check {
        final String platform;final WebView visible;final Consumer<LoginState.Result> callback;
        WebView owned;boolean finished;final Runnable timeout=()->finish(LoginState.result(LoginState.Status.UNKNOWN,"检验超时，请打开全屏登录页完成验证后重试"));
        Check(String p,WebView view,Consumer<LoginState.Result> callback){platform=p;visible=view;this.callback=callback;}
        void start(){
            app.main.postDelayed(timeout,18_000);
            if(platform.equals("xhs")){page();return;}
            worker.execute(()->{
                LoginState.Result result;
                try{result=LoginState.parse(platform,HttpAccess.session(platform).text());}
                catch(Exception e){result=LoginState.result(LoginState.Status.UNKNOWN,"网络或平台验证暂时阻止检验，请稍后重试");}
                var answer=result;app.main.post(()->finish(answer));
            });
        }
        @android.annotation.SuppressLint("SetJavaScriptEnabled")
        void page(){
            if(visible!=null){read(visible);return;}
            try{
                owned=new WebView(app);configure(owned);owned.setWebViewClient(new WebViewClient(){
                    @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return request.isForMainFrame()&&!allowed(platform,request.getUrl().toString());}
                    @Override public void onPageFinished(WebView view,String url){if(!finished)read(view);}
                });
                owned.loadUrl(home(platform));
            }catch(Exception e){finish(LoginState.result(LoginState.Status.UNKNOWN,"无法启动网页检验，请检查系统WebView"));}
        }
        void read(WebView view){
            if(finished)return;
            view.evaluateJavascript(XHS_STATUS,encoded->{
                if(finished)return;
                try{
                    Object decoded=new org.json.JSONTokener(encoded).nextValue();
                    if(decoded instanceof String json){
                        var answer=LoginState.page(json);if(answer.status()!=LoginState.Status.UNKNOWN){finish(answer);return;}
                    }
                }catch(Exception ignored){}
                if(owned!=null)app.main.postDelayed(()->{if(!finished&&owned!=null)read(owned);},1600);
                else finish(LoginState.result(LoginState.Status.UNKNOWN,"网页尚未确认登录，可继续登录后再次检验"));
            });
        }
        void finish(LoginState.Result result){
            if(finished)return;finished=true;app.main.removeCallbacks(timeout);checks.remove(platform);
            if(owned!=null){owned.stopLoading();owned.destroy();owned=null;}
            store(platform,result);callback.accept(result);
        }
        void cancel(){
            if(finished)return;
            finished=true;app.main.removeCallbacks(timeout);checks.remove(platform);states.remove(platform);
            if(owned!=null){owned.stopLoading();owned.destroy();owned=null;}
            app.changed();
        }
    }
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    static void configure(WebView web){
        trimWebCache(web);
        var settings=web.getSettings();settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);settings.setUserAgentString(HttpAccess.DESKTOP);
        settings.setUseWideViewPort(true);settings.setLoadWithOverviewMode(true);settings.setBuiltInZoomControls(true);settings.setDisplayZoomControls(false);
        settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);settings.setMediaPlaybackRequiresUserGesture(true);
        android.webkit.CookieManager.getInstance().setAcceptCookie(true);
    }
    static boolean webCacheCleanupDue(android.content.Context context){
        long previous=PocketApp.of(context).prefs().getLong("web_cache_cleanup",0);
        long now=System.currentTimeMillis();
        return previous<=0||now<previous||now-previous>=24*60*60_000L;
    }
    static void trimWebCache(WebView web){
        if(!webCacheCleanupDue(web.getContext()))return;
        web.clearCache(true);
        PocketApp.of(web.getContext()).prefs().edit().putLong("web_cache_cleanup",System.currentTimeMillis()).apply();
    }
    // Read only the current user's hydrated state, never profile data for the displayed post's author.
    private static final String XHS_STATUS="""
        (()=>{const user=window.__INITIAL_STATE__?.user;
        const unwrap=v=>v&&v.value!==undefined?v.value:v;
        const info=unwrap(user?.userInfo);
        const known=!!info&&typeof info.guest==='boolean';
        return JSON.stringify({known,guest:info?.guest!==false,
          identified:known&&!!(info.userId||info.user_id)});})()
        """;
}
