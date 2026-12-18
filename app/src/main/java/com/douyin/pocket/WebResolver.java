package com.douyin.pocket;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.function.BiConsumer;

/** Uses Douyin's own page runtime and the phone's own WebView cookies. No parsing server. */
final class WebResolver {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebView view;
    private String id;
    private ShareLink link;
    private BiConsumer<MediaInfo, String> callback;
    private long started;
    private int requests;
    private String hint = "";
    private final Runnable tick = this::poll;
    private static final String HOOK = """
        (()=>{if(window.__pocketInstalled)return;window.__pocketInstalled=true;window.__pocket=[];
        const save=(u,t)=>{if(window.__pocket.length<6&&/aweme\\/detail|aweme\\/iteminfo|aweme\\/slidesinfo|sns\\/web\\/v1\\/feed/.test(String(u))&&t.length<2000000){try{window.__pocket.push(JSON.parse(t));}catch(e){}}};
        const original=window.fetch;window.fetch=function(...args){return original.apply(this,args).then(r=>{try{r.clone().text().then(t=>save(r.url,t)).catch(()=>{});}catch(e){}return r;});};
        const open=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(...args){this.__pocketUrl=args[1];return open.apply(this,args);};
        const send=XMLHttpRequest.prototype.send;XMLHttpRequest.prototype.send=function(...args){this.addEventListener('load',()=>{try{save(this.__pocketUrl,this.responseText);}catch(e){}});return send.apply(this,args);};
        })();
        """;

    @SuppressLint("SetJavaScriptEnabled")
    void start(Context context, String target, BiConsumer<MediaInfo, String> done) { start(context, ShareLink.ofId(target), done); }
    void start(Context context, ShareLink target, BiConsumer<MediaInfo, String> done) {
        cancel(); link = target; id = target.videoId(); callback = done; requests = 0; hint = "";
        started = android.os.SystemClock.elapsedRealtime();
        try {
            view = new WebView(context);
            LoginSessions.trimWebCache(view);
            view.getSettings().setJavaScriptEnabled(true);
            view.getSettings().setDomStorageEnabled(true);
            view.getSettings().setUserAgentString(HttpAccess.DESKTOP);
            view.getSettings().setAllowFileAccess(false);
            view.getSettings().setAllowContentAccess(false);
            view.getSettings().setMediaPlaybackRequiresUserGesture(true);
            CookieManager.getInstance().setAcceptCookie(true);
            view.setWebViewClient(new WebViewClient() {
                @Override public void onPageStarted(WebView w, String url, android.graphics.Bitmap icon) { w.evaluateJavascript(HOOK, null); }
                @Override public void onPageFinished(WebView w, String url) { w.evaluateJavascript(HOOK, null); }
                @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest r) {
                    if (!r.isForMainFrame()) return !"https".equals(r.getUrl().getScheme());
                    return !target.platform().equals(NetworkTargets.pagePlatform(java.net.URI.create(r.getUrl().toString()), false));
                }
            });
            view.loadUrl(target.url());
            handler.postDelayed(tick, 1200);
        } catch (Exception e) { finish(null, "无法启动网页解析，请检查 Android System WebView 是否已启用"); }
    }

    private void poll() {
        if (view == null) return;
        long elapsed = android.os.SystemClock.elapsedRealtime() - started;
        if (elapsed > 40_000) { finish(null, hint.isEmpty() ? "未能读取作品，请在悬浮面板打开「登录 / 验证」后重试" : hint); return; }
        WebView current = view;
        // Consume only JSON. Remote pages never receive a native JavascriptInterface.
        current.evaluateJavascript("""
            (()=>{let a=(window.__pocket||[]).splice(0,6);
            for(const k of ['_ROUTER_DATA','__INITIAL_STATE__'])if(window[k])a.push(window[k]);
            const r=document.getElementById('RENDER_DATA');if(r){try{a.push(JSON.parse(decodeURIComponent(r.textContent)));}catch(e){}}
            if(window.__playinfo__&&window.__INITIAL_STATE__?.videoData)a.push({meta:window.__INITIAL_STATE__.videoData,play:window.__playinfo__.data||window.__playinfo__});
            const data=[];let budget=3000000;
            for(const item of a){try{const s=JSON.stringify(item);if(s&&s.length<=budget){data.push(s);budget-=s.length;}}catch(e){}}
            return JSON.stringify({data,text:(document.body?.innerText||'').slice(0,1000),
            limited:!!window.__pocketLimited,
            verify:!!document.querySelector('iframe[src*="captcha"],iframe[src*="verify"],#captcha_container,.captcha_verify_container')});})()
            """, encoded -> {
            if (view != current) return;
            if (encoded != null && encoded.length() > 16_000_000) {
                finish(null, "分享页面内容过大");
                return;
            }
            try {
                Object decoded = new org.json.JSONTokener(encoded).nextValue();
                if (decoded instanceof String text) {
                    JSONObject payload = new JSONObject(text);
                    if (payload.optBoolean("limited")) { finish(null, "抖音请求频繁，请稍后重试"); return; }
                    JSONArray data = payload.optJSONArray("data");
                    if (data != null) for (int i = 0; i < data.length(); i++) {
                        try{
                            MediaInfo info = PlatformParser.parseJson(data.getString(i), link);
                            if (info != null) { finish(info, null); return; }
                        }catch(MediaParser.MotionUnavailableException e){hint=e.getMessage();}
                    }
                    String body = payload.optString("text");
                    if (body.contains("验证码") || body.contains("安全验证") || body.contains("验证后") || body.contains("访问过于频繁"))
                        hint = "平台要求验证，请在悬浮面板打开「登录 / 验证」后重试";
                    if (payload.optBoolean("verify")) hint = "平台要求验证，请在悬浮面板打开「登录 / 验证」后重试";
                }
            } catch (IllegalArgumentException e) { finish(null, e.getMessage()); return; }
            catch (Exception ignored) { }
            if (link.platform().equals("douyin") && ((elapsed > 4000 && requests == 0) || (elapsed > 16000 && requests == 1))) {
                requests++;
                String fetch = """
                    (()=>{const p=new URLSearchParams({device_platform:'webapp',aid:'6383',channel:'channel_pc_web',
                    version_code:'290100',version_name:'29.1.0',update_version_code:'170400',cookie_enabled:'true',platform:'PC',aweme_id:TARGET});
                    const ctrl=new AbortController();const t=setTimeout(()=>ctrl.abort(),12000);
                    fetch('/aweme/v1/web/aweme/detail/?'+p,{credentials:'include',cache:'no-store',signal:ctrl.signal})
                    .then(async r=>{if(r.status===429){window.__pocketLimited=true;return;}const s=await r.text();if(s.length<2000000){try{window.__pocket.push(JSON.parse(s));}catch(e){}}})
                    .catch(()=>{}).finally(()=>clearTimeout(t));})()
                    """.replace("TARGET", JSONObject.quote(id));
                current.evaluateJavascript(HOOK + fetch, null);
            }
            handler.postDelayed(tick, 900);
        });
    }

    private void finish(MediaInfo result, String error) {
        var done = callback;
        cancel();
        if (done != null) done.accept(result, error);
    }

    void cancel() {
        handler.removeCallbacks(tick); callback = null;
        if (view != null) { view.stopLoading(); view.destroy(); view = null; }
    }
}
