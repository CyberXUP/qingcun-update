package com.douyin.pocket;

import android.webkit.CookieManager;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;

final class HttpAccess {
    static final String MOBILE = "Mozilla/5.0 (Linux; Android 17) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.0.0 Mobile Safari/537.36";
    static final String DESKTOP = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.0.0 Safari/537.36";
    record Response(String url, String text) { }

    static Response page(String initial) throws IOException { return request(initial, false); }
    static Response api(String initial) throws IOException { return request(initial, true); }
    static Response session(String platform)throws IOException{
        return platform.equals("bili")?api("https://api.bilibili.com/x/web-interface/nav"):
            request("https://www.douyin.com/aweme/v1/web/user/profile/self/?device_platform=webapp&aid=6383&channel=channel_pc_web&version_code=290100&version_name=29.1.0",false);
    }
    private static Response request(String initial, boolean api) throws IOException {
        String current = initial;
        String platform = NetworkTargets.pagePlatform(URI.create(initial), api);
        if (platform.isEmpty()) throw new IOException("不支持的分享链接");
        for (int i = 0; i < 8; i++) {
            URI uri = URI.create(current);
            if (!platform.equals(NetworkTargets.pagePlatform(uri, api)))
                throw new IOException("分享链接跳转到不支持的域名或端口");
            // Both the original app and our resolver only need the video URL from this redirect.
            if (i > 0 && !api && platform.equals("bili")) {
                ShareLink video = ShareLink.fromUrl(current);
                if (video != null && !video.videoId().isEmpty()) return new Response(video.url(), "");
            }
            HttpURLConnection c = (HttpURLConnection)uri.toURL().openConnection();
            try {
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(10_000); c.setReadTimeout(10_000);
                c.setRequestProperty("User-Agent", api || uri.getPath().contains("/user/profile/self/") ? DESKTOP : MOBILE);
                c.setRequestProperty("Referer", api || platform.equals("bili") ? "https://www.bilibili.com/" : platform.equals("xhs") ? "https://www.xiaohongshu.com/" : "https://www.douyin.com/");
                String cookie = CookieManager.getInstance().getCookie(current);
                if (cookie != null) c.setRequestProperty("Cookie", cookie);
                int status = c.getResponseCode();
                if (status == 429) throw new IOException("平台请求频繁，请稍后重试");
                if (status >= 300 && status < 400) {
                    String location = c.getHeaderField("Location");
                    if (location == null) throw new IOException("短链接缺少跳转地址");
                    current = uri.resolve(location).toString();
                    continue;
                }
                if (status == 408 || status >= 500) throw new FailureKind.Http(status);
                if (status != 200) throw new IOException("平台页面返回 HTTP " + status);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try (var in = c.getInputStream()) {
                    byte[] b = new byte[16_384]; int n;
                    while ((n = in.read(b)) != -1) {
                        if (bytes.size() + n > 4_000_000) throw new IOException("分享页面内容过大");
                        bytes.write(b, 0, n);
                    }
                }
                return new Response(current, bytes.toString(StandardCharsets.UTF_8));
            } finally { c.disconnect(); }
        }
        throw new IOException("分享短链接跳转次数过多");
    }
}
