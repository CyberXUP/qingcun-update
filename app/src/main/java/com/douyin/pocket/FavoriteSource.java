package com.douyin.pocket;

import android.app.Activity;
import android.content.Context;
import java.util.function.Consumer;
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
    private final String platform;
    private WebView web;
    private volatile boolean closed;

    FavoriteSource(Context host, String platform) {
        this.platform = platform;
        bili = Favorites.BILI.equals(platform);
        if (bili) return;
        if (Favorites.XHS.equals(platform)) {
            openXhs(host);
            return;
        }
        if (!Favorites.DOUYIN.equals(platform)) throw new IllegalArgumentException();
        web = new WebView(host);
        LoginSessions.configure(web);
        // The hidden reader needs metadata only. Let the thumbnail queue own image traffic.
        web.getSettings().setBlockNetworkImage(true);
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

    private void checkActive(FavoriteStore store) {
        if (closed || !store.active() || Thread.currentThread().isInterrupted())
            throw new java.util.concurrent.CancellationException();
    }

    private boolean verifiedEnd;

    private FavoriteStore.Snapshot readXhs(FavoriteStore store,FavoriteStore.Snapshot cached,
            Consumer<FavoriteStore.Snapshot> first,FavoriteCovers.Batch batch) throws Exception {
        var result = XhsFavorites.read(this::xhsStep,cached,first,batch::add,() -> verifiedEnd = true);
        checkActive(store);
        // A quiet bottom can be a stalled page. Only an explicit count/end authorizes pruning.
        batch.reconcile(java.util.Set.of(),verifiedEnd);
        return result;
    }

    // Serialize commits per login, including when a screen sync was already under way.
    FavoriteStore.Snapshot synchronize(FavoriteStore store,String wanted,boolean manual,
            Consumer<FavoriteStore.Snapshot> first) throws Exception {
        store.scan.lockInterruptibly();
        try {
            checkActive(store);
            var batch = new FavoriteCovers.Batch(store,false);
            var cached = store.read(wanted);
            FavoriteStore.Snapshot result;
            if (Favorites.XHS.equals(platform)) {
                result = readXhs(store,cached,first,batch);
            } else {
                var reader = new Favorites(platform,this,batch::add,group -> saveGroup(store,group));
                result = reader.synchronize(wanted,cached,manual || store.needsCoverSources(cached),first);
                checkActive(store);
                batch.reconcile(reader.unavailable,reader.completeAccount);
            }
            try { store.write(result); }
            catch (IOException e) { persisted = false; }
            return result;
        } finally { store.scan.unlock(); }
    }

    boolean persisted = true;

    private void saveGroup(FavoriteStore store,FavoriteStore.Snapshot group) {
        checkActive(store);
        try { store.write(group); }
        catch (IOException e) { persisted = false; }
    }

    CompletableFuture<Boolean> importAll(FavoriteStore store,String wanted,
                                          Consumer<FavoriteStore.Snapshot> publish) throws Exception {
        store.scan.lockInterruptibly();
        try {
            checkActive(store);
            var batch = new FavoriteCovers.Batch(store,true);
            Consumer<FavoriteStore.Snapshot> done = snapshot -> {
                saveGroup(store,snapshot);
                publish.accept(snapshot);
            };
            Consumer<FavoriteStore.Snapshot> first = snapshot -> {
                checkActive(store);
                if (!snapshot.pending()) return;
                var previous = store.read(snapshot.id());
                if (previous != null && !previous.pending()) return;
                store.checkpoint(snapshot);
                done.accept(snapshot);
            };
            if (Favorites.XHS.equals(platform)) {
                done.accept(readXhs(store,store.read(""),first,batch));
            } else {
                var reader = new Favorites(platform,this,batch::add,done);
                reader.synchronizeAll(store,wanted,first,done);
                checkActive(store);
                batch.reconcile(reader.unavailable,reader.completeAccount);
            }
            return batch.finish();
        } finally { store.scan.unlock(); }
    }

    private void openXhs(Context host) {
        web = new WebView(host);
        LoginSessions.configure(web);
        web.getSettings().setBlockNetworkImage(true);
        // The site's card grid uses viewport dimensions and lazy loading. Give it a real
        // viewport underneath the dialog, without exposing a second interactive surface.
        web.setAlpha(0f);
        web.setFocusable(false);
        web.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest request) {
                return request.isForMainFrame() && !XhsFavorites.trusted(request.getUrl().toString());
            }
            @Override public void onPageFinished(WebView v,String url) {
                if (XhsFavorites.trusted(url)) ready.complete(null);
                else ready.completeExceptionally(new IOException());
            }
            @Override public void onReceivedError(WebView v,WebResourceRequest request,android.webkit.WebResourceError e) {
                if (request.isForMainFrame()) ready.completeExceptionally(new IOException());
            }
        });
        if (host instanceof Activity activity) {
            attach(activity);
        } else {
            // Login may return directly to the overlay. Never retain the finishing login page.
            var size = host.getResources().getDisplayMetrics();
            web.measure(android.view.View.MeasureSpec.makeMeasureSpec(size.widthPixels,android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(size.heightPixels,android.view.View.MeasureSpec.EXACTLY));
            web.layout(0,0,size.widthPixels,size.heightPixels);
        }
        web.loadUrl(LoginSessions.home(platform));
    }

    void attach(Activity host) {
        if (web == null || !Favorites.XHS.equals(platform)) return;
        android.view.ViewGroup content = host == null ? null : host.findViewById(android.R.id.content);
        if (web.getParent()==content) return;
        if (web.getParent() instanceof android.view.ViewGroup old) old.removeView(web);
        if (content != null) content.addView(web,0,new android.view.ViewGroup.LayoutParams(-1,-1));
    }

    private JSONObject xhsStep() throws Exception {
        ready.get(22,TimeUnit.SECONDS);
        if (closed || Thread.currentThread().isInterrupted()) throw new InterruptedException();
        var reply = new CompletableFuture<String>();
        main.post(() -> {
            if (closed || web == null || !XhsFavorites.trusted(web.getUrl())) {
                reply.cancel(false);
                return;
            }
            web.evaluateJavascript(XhsFavorites.STEP,reply::complete);
        });
        String value = reply.get(8,TimeUnit.SECONDS);
        if (value == null || value.length() > 2_000_000) throw new IOException();
        return new JSONObject(value);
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
            if (web.getParent() instanceof android.view.ViewGroup parent) parent.removeView(web);
            web.destroy();
            web = null;
        }
    }
}
