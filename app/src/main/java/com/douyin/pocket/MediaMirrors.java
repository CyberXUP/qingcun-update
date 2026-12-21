package com.douyin.pocket;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;

final class MediaMirrors {
    private MediaMirrors() {}

    interface Ready { void await() throws IOException; }
    interface Transfer { void run(String url) throws IOException; }

    static final class RateLimited extends IOException {
        RateLimited() { super("下载返回 HTTP 429，请稍后重试"); }
    }

    interface Retry { void before(int retry,FailureKind cause) throws IOException; }

    static void download(List<String> urls,String platform,boolean debug,Ready ready,Transfer transfer)
            throws IOException {
        download(urls,platform,debug,ready,(n,k) -> {},transfer);
    }

    // Exhaust distinct routes before spending the two extra requests for this file.
    static void download(List<String> urls,String platform,boolean debug,Ready ready,Retry retry,Transfer transfer)
            throws IOException {
        var valid = new LinkedHashSet<String>();
        IOException last = new IOException("媒体地址缺失");
        for (String url : urls) {
            if (url == null || url.isBlank()) continue;
            try { valid.add(NetworkTargets.media(url, platform, debug).toString()); }
            catch (IOException e) { last = e; }
            if (valid.size() == 4) break;
        }
        record Route(String url,FailureKind failure) {}
        var waiting = new java.util.ArrayDeque<Route>();
        for (var url : valid) waiting.add(new Route(url,null));
        int extra = 0;
        while (!waiting.isEmpty()) {
            Route route = waiting.removeFirst();
            ready.await();
            if (route.failure() != null) {
                if (extra >= 2) break;
                retry.before(++extra,route.failure());
                ready.await();
            }
            try {
                transfer.run(route.url());
                return;
            } catch (IOException e) {
                ready.await();
                var kind = FailureKind.classify(e);
                if (kind == FailureKind.CANCELLED || kind == FailureKind.LIMITED || kind == FailureKind.STORAGE
                        || kind == FailureKind.TLS) throw e;
                boolean reassign = e instanceof NetworkTargets.UnsupportedMedia && "douyin".equals(platform);
                if (kind.temporary() || reassign) waiting.addLast(new Route(route.url(),kind));
                last = e;
            }
        }
        throw last;
    }

    static void backoff(int attempt,Ready ready) throws IOException {
        // Poll at short intervals so a pause or cancellation owns the worker immediately.
        int wait = (attempt == 1 ? 450 : 1200) + java.util.concurrent.ThreadLocalRandom.current().nextInt(151);
        for (; wait > 0; wait -= 100) {
            ready.await();
            try { Thread.sleep(Math.min(100,wait)); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException("下载已取消");
            }
        }
    }
}
