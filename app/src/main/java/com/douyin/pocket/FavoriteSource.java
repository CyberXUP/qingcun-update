package com.douyin.pocket;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import org.json.JSONTokener;

/** Created on the UI thread for one open account. Reads are serialized on a separate worker. */
final class FavoriteSource implements Favorites.Reader, AutoCloseable {
    private static final String ORIGIN = "https://www.douyin.com";
    private static final String HOME = ORIGIN + "/user/self?showTab=favorite_collection";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CompletableFuture<Void> ready = new CompletableFuture<>();
    private final boolean bili;
    private WebView web;
    private volatile boolean closed;

    FavoriteSource(Activity host, String platform) {
        bili = Favorites.BILI.equals(platform);
        if (bili) return;
        web = new WebView(host);
        LoginSessions.configure(web);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                return request.isForMainFrame() && !trusted(request.getUrl().toString());
            }
            @Override public void onPageFinished(WebView v, String url) {
                if (closed || ready.isDone() || !trusted(url)) return;
                // As on desktop, open the two profile tabs before requesting the folder list.
                v.evaluateJavascript("""
                    (() => {
                      if (location.origin !== 'https://www.douyin.com') return;
                      const tab = name => [...document.querySelectorAll('span,li,[role=tab]')]
                        .find(n => n.textContent.trim() === name && n.getClientRects().length)?.click();
                      tab('收藏');
                      setTimeout(() => tab('收藏夹'), 700);
                    })()
                    """, ignored -> main.postDelayed(() -> ready.complete(null), 1450));
            }
        });
        web.loadUrl(HOME);
    }

    private static boolean trusted(String url) {
        return url != null && url.startsWith(ORIGIN + "/");
    }

    @Override public String fetch(String url, String body) throws Exception {
        if (closed || Thread.currentThread().isInterrupted()) throw new InterruptedException();
        if (bili) {
            if (body != null || !(url.startsWith(Favorites.API)
                    || url.equals("https://api.bilibili.com/x/web-interface/nav"))) throw new IOException();
            return HttpAccess.api(url).text();
        }
        if (!url.startsWith(Favorites.WEB)) throw new IOException();
        if (url.startsWith(Favorites.WEB + "user/profile/self/")) return HttpAccess.session("douyin").text();
        ready.get(22, TimeUnit.SECONDS);
        var answer = new CompletableFuture<String>();
        // Return raw text, not JS numbers. A Douyin work ID can exceed Number.MAX_SAFE_INTEGER.
        String script = String.format(java.util.Locale.ROOT, """
            (() => {
              if (location.origin !== 'https://www.douyin.com') return false;
              const path = %s, form = %s;
              const options = {mode:'same-origin', credentials:'same-origin', redirect:'error',
                               cache:'no-store', signal:AbortSignal.timeout(15000)};
              if (form !== null) {
                options.method = 'POST';
                options.body = new URLSearchParams(form);
              }
              window.__qcFavorites = null;
              fetch(path, options).then(r => r.ok ? r.text() : '')
                 .then(t => window.__qcFavorites = t.length <= 8000000 ? t : '')
                 .catch(() => window.__qcFavorites = '');
              return true;
            })()
            """, JSONObject.quote(url), body == null ? "null" : JSONObject.quote(body));
        main.post(() -> {
            if (closed || web == null || !trusted(web.getUrl())) { answer.cancel(false); return; }
            web.evaluateJavascript(script, ok -> {
                if ("true".equals(ok)) poll(answer);
                else answer.completeExceptionally(new IOException());
            });
        });
        try {
            Object decoded = new JSONTokener(answer.get(20, TimeUnit.SECONDS)).nextValue();
            if (decoded instanceof String raw && !raw.isBlank()) return raw;
            throw new IOException("抖音暂时未返回收藏，请重新登录验证");
        } finally {
            answer.cancel(false);
        }
    }

    private void poll(CompletableFuture<String> answer) {
        if (closed || web == null || answer.isDone() || !trusted(web.getUrl())) {
            answer.cancel(false);
            return;
        }
        web.evaluateJavascript("""
            (() => {
              const reply = window.__qcFavorites;
              window.__qcFavorites = null;
              return reply;
            })()
            """, json -> {
            if (closed || answer.isDone()) return;
            if (json == null || "null".equals(json)) {
                main.postDelayed(() -> poll(answer), 130);
                return;
            }
            answer.complete(json);
        });
    }

    @Override public void close() {
        closed = true;
        ready.cancel(false);
        main.removeCallbacksAndMessages(null);
        if (web != null) {
            web.stopLoading();
            web.destroy();
            web = null;
        }
    }
}
