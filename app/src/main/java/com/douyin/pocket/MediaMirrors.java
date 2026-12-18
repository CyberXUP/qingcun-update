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

    static void download(List<String> urls, String platform, boolean debug, Ready ready, Transfer transfer)
            throws IOException {
        var valid = new LinkedHashSet<String>();
        IOException last = new IOException("媒体地址缺失");
        for (String url : urls) {
            try { valid.add(NetworkTargets.media(url, platform, debug).toString()); }
            catch (IOException e) { last = e; }
            if (valid.size() == 4) break;
        }
        String retry = null;
        for (String url : valid) {
            ready.await();
            try {
                transfer.run(url);
                return;
            } catch (RateLimited limit) {
                throw limit;
            } catch (IOException e) {
                ready.await();
                // The initial URL passed validation, so only a redirect could have been rejected.
                if (e instanceof NetworkTargets.UnsupportedMedia && "douyin".equals(platform) && retry == null)
                    retry = url;
                last = e;
            }
        }
        // Prefer distinct mirrors, then ask the original server for a fresh CDN assignment.
        for (int i = 0; retry != null && i < 2; i++) {
            ready.await();
            try {
                transfer.run(retry);
                return;
            } catch (NetworkTargets.UnsupportedMedia blocked) {
                last = blocked;
            }
        }
        throw last;
    }
}
