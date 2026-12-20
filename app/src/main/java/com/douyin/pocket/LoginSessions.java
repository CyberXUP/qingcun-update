package com.douyin.pocket;

import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import java.util.Map;
import java.util.HashMap;
import java.util.function.Consumer;

/** Main-thread state. Keep names and pictures in memory and throttle automatic checks only. */
final class LoginSessions {
    static final String[] PLATFORMS={"bili","douyin","xhs"};
    private static final long CHECK_INTERVAL_MS=60*60_000L;
    private final PocketApp app;
    private final Map<String,LoginState.Result> states=new HashMap<>();
    private final Map<String,Check> checks=new HashMap<>();
    private final Map<String,Integer> revisions=new HashMap<>();
    private final java.util.Set<String> clearing=new java.util.HashSet<>();
    private final java.util.Set<String> hydrated=new java.util.HashSet<>();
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
    private void store(String p,LoginState.Result result){
        var old=state(p);
        if (old.status()!=LoginState.Status.LOGGED_OUT && result.status()==LoginState.Status.LOGGED_OUT) invalidate(p);
        states.put(p,result);
        hydrated.add(p);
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
    boolean clearing(String p) { return clearing.contains(p); }
    boolean checking(String p) { return checks.containsKey(p); }
    boolean checking() { return !checks.isEmpty() || !clearing.isEmpty(); }
    int revision(String p) { return revisions.getOrDefault(p,0); }
    private final Map<String,FavoriteStore> stores = new HashMap<>();
    private final Map<String,FavoriteImport> imports = new HashMap<>();
    private final java.util.Set<String> attempted = new java.util.HashSet<>();

    FavoriteImport importing(String platform) { return imports.get(platform); }

    void attachFavorites(android.app.Activity activity) {
        var job = imports.get(Favorites.XHS);
        if (job != null) job.attach(activity);
    }

    // The previous release's completion bit did not distinguish list and image imports.
    static String importedKey(String platform) { return "favorites_imported_314_"+platform; }

    private boolean limitedNetwork() {
        try {
            var manager = app.getSystemService(android.net.ConnectivityManager.class);
            if (manager == null) return true;
            var network = manager.getActiveNetwork();
            var caps = network == null ? null : manager.getNetworkCapabilities(network);
            return caps == null || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
                    || !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        } catch (SecurityException ignored) { return true; }
    }

    private void preload(String p) {
        if (app.exiting || clearing(p) || imports.containsKey(p) || !state(p).loggedIn()
                || app.prefs().getBoolean(importedKey(p),false) || !attempted.add(p)) return;
        try {
            imports.put(p,new FavoriteImport(app,p,favorites(p),() -> imports.remove(p)));
        } catch (RuntimeException ignored) {
            // Foreground sync remains available if WebView is temporarily unavailable.
            attempted.remove(p);
        }
    }

    FavoriteStore favorites(String p) {
        return stores.computeIfAbsent(p,k -> {
            var prefs = app.prefs();
            String generation = prefs.getString("favorites_generation_"+k,"initial");
            String key = "favorite_mobile_"+k+"_"+generation;
            var policy = new FavoriteCoverPolicy(this::limitedNetwork,prefs.getInt(key,0),
                    n -> prefs.edit().putInt(key,n).commit());
            return new FavoriteStore(app.getNoBackupFilesDir(),k,generation,policy);
        });
    }
    private FavoriteStore detachFavorites(String p,boolean resetFolder) {
        var old = favorites(p);
        old.retire();
        var job = imports.remove(p);
        if (job != null) job.cancel();
        attempted.remove(p);
        stores.remove(p);
        var edit = app.prefs().edit().putString("favorites_generation_"+p,java.util.UUID.randomUUID().toString());
        edit.remove("favorite_mobile_"+p+"_"+app.prefs().getString("favorites_generation_"+p,"initial"));
        if (resetFolder) edit.remove("favorites_folder_"+p).remove(importedKey(p));
        else edit.putBoolean(importedKey(p),true); // Respect an explicit clear until the next login.
        edit.apply();
        return old;
    }

    void forgetFavorites(String p) {
        if (!Favorites.PLATFORMS.contains(p)) return;
        var old = detachFavorites(p,true);
        worker.execute(old::erase);
    }

    private final java.util.List<Consumer<Boolean>> cacheCallbacks = new java.util.ArrayList<>();
    void clearCache(Consumer<Boolean> done) {
        cacheCallbacks.add(done);
        if (cacheCallbacks.size()>1) return;
        // Switch generations first. An old sync or image request cannot refill the new cache.
        var old = new java.util.ArrayList<FavoriteStore>();
        for (var p : PLATFORMS) old.add(detachFavorites(p,false));
        PreviewImages.clearMemory();
        SavedMedia.clearMemory();
        boolean webCleared = clearWebResources();
        worker.execute(() -> {
            boolean success = webCleared;
            for (var store : old) success &= store.erase();
            boolean result = success;
            app.main.post(() -> {
                var callbacks = java.util.List.copyOf(cacheCallbacks);
                cacheCallbacks.clear();
                for (var callback : callbacks) callback.accept(result);
            });
        });
    }

    private boolean clearWebResources() {
        try {
            var web = new WebView(app);
            try { clearWebCache(web); }
            finally { web.destroy(); }
            return true;
        } catch (RuntimeException e) { return false; }
    }
    private void invalidate(String p) {
        revisions.put(p,revision(p)+1);
        forgetFavorites(p);
    }

    void checkAll() {
        for (String p:PLATFORMS) {
            if (due(p)) check(p,null,r -> {});
            else if (!checking(p)) preload(p);
        }
    }

    void profiles(boolean manual) {
        for (String p:PLATFORMS) {
            if (manual || !hydrated.contains(p) && state(p).loggedIn()) check(p,null,r -> {});
        }
    }

    void detach(WebView web) {
        for (var item:new java.util.ArrayList<>(checks.values()))
            if (item.visible==web) item.cancel();
    }

    /** Clear this app's copy of one provider's site data, including its sign-in subdomains. */
    void signOut(String platform,Consumer<String> completed) {
        String site=switch (platform) {
            case "douyin" -> "douyin.com";
            case "bili" -> "bilibili.com";
            case "xhs" -> "xiaohongshu.com";
            default -> throw new IllegalArgumentException("未知平台");
        };
        if (clearing(platform) || app.loginActive) {
            completed.accept("请先完成当前登录操作");
            return;
        }
        try {
            if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DELETE_BROWSING_DATA)) {
                completed.accept("请更新 Android 系统 WebView 后再单独退出此平台");
                return;
            }
            clearing.add(platform);
            invalidate(platform);
            Check old=checks.get(platform);
            if (old!=null) old.cancel();
            app.changed();
            androidx.webkit.WebStorageCompat.deleteBrowsingDataForSite(
                    android.webkit.WebStorage.getInstance(),site,() -> {
                        clearing.remove(platform);
                        app.prefs().edit().remove("login_attempt_"+platform).apply();
                        store(platform,LoginState.result(LoginState.Status.LOGGED_OUT,"未登录"));
                        completed.accept("");
                    });
        } catch (RuntimeException e) {
            clearing.remove(platform);
            app.changed();
            completed.accept("未能清除当前平台的登录信息，请重试");
        }
    }
    void cancelAll(){
        for(var check:new java.util.ArrayList<>(checks.values()))check.cancel();
        for (var job : imports.values()) job.cancel();
        imports.clear();
        attempted.clear();
    }
    void check(String platform,WebView visible,Consumer<LoginState.Result> callback){
        String p=valid(platform);
        if (clearing(p)) return;
        var current=checks.get(p);
        if (current!=null) {
            if (visible==null || visible==current.visible) return;
            current.cancel();
        }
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
                owned=new WebView(app);configure(owned);owned.getSettings().setBlockNetworkImage(true);
                owned.setWebViewClient(new WebViewClient(){
                    @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return request.isForMainFrame()&&!allowed(platform,request.getUrl().toString());}
                    @Override public void onPageFinished(WebView view,String url){if(!finished)read(view);}
                });
                owned.loadUrl(home(platform));
            }catch(Exception e){finish(LoginState.result(LoginState.Status.UNKNOWN,"无法启动网页检验，请检查系统WebView"));}
        }
        void read(WebView view){
            if (finished) return;
            if (!allowed("xhs",view.getUrl())) {
                if (visible!=null) finish(LoginState.result(LoginState.Status.UNKNOWN,"正在等待登录页"));
                return;
            }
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
            if (visible!=null && result.loggedIn()) invalidate(platform);
            store(platform,result);
            callback.accept(result);
            if (result.loggedIn()) preload(platform);
        }
        void cancel(){
            if(finished)return;
            finished=true;app.main.removeCallbacks(timeout);checks.remove(platform);
            if (state(platform).status()==LoginState.Status.CHECKING) states.remove(platform);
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
        if(webCacheCleanupDue(web.getContext())) clearWebCache(web);
    }
    private static void clearWebCache(WebView web) {
        web.clearCache(true);
        PocketApp.of(web.getContext()).prefs().edit().putLong("web_cache_cleanup",System.currentTimeMillis()).apply();
    }
    // Read only the current user's hydrated state, never profile data for the displayed post's author.
    private static final String XHS_STATUS="""
        (() => {
          if (location.protocol !== 'https:' || !['www.xiaohongshu.com','xiaohongshu.com'].includes(location.hostname)) return null;
          const unwrap = v => v && v.value !== undefined ? v.value : v;
          const info = unwrap(unwrap(window.__INITIAL_STATE__?.user)?.userInfo);
          const known = !!info && typeof info.guest === 'boolean';
          const identified = known && !info.guest && !!(info.userId || info.user_id);
          const value = (...keys) => identified ? keys.map(k => info[k]).find(v => typeof v === 'string' && v.trim()) || '' : '';
          return JSON.stringify({known,guest:!identified && info?.guest !== false,identified,
            nickname:value('nickname','nickName','nick_name','username').slice(0,200),
            avatar:value('images','imageb','avatar','avatarUrl','avatar_url','image').slice(0,4096)});
        })()
        """;
}
