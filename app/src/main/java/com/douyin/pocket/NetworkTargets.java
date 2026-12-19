package com.douyin.pocket;

import java.io.IOException;
import java.net.URI;
import java.util.Locale;

final class NetworkTargets {
    private NetworkTargets() {}

    static boolean secure(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                && uri.getUserInfo() == null && (uri.getPort() == -1 || uri.getPort() == 443);
    }

    static String pagePlatform(URI uri, boolean api) {
        if (!secure(uri)) return "";
        if (api && "api.bilibili.com".equalsIgnoreCase(uri.getHost())) return "bili";
        return ShareLink.platformForHost(uri.getHost());
    }

    static final class UnsupportedMedia extends IOException {
        UnsupportedMedia() { super("下载遇到错误，请重试或更换分享链接"); }
    }

    static URI media(String url, String platform, boolean debug) throws IOException {
        URI uri;
        try { uri = URI.create(url); }
        catch (IllegalArgumentException e) { throw new IOException("媒体地址无效"); }
        // Some Douyin nodes advertise HTTP. Preserve the signed bytes and only connect over TLS.
        if ("douyin".equals(platform) && "http".equalsIgnoreCase(uri.getScheme())
                && uri.getHost() != null && uri.getRawUserInfo() == null
                && (uri.getPort() == -1 || uri.getPort() == 80)
                && mediaHost(uri.getHost().toLowerCase(Locale.ROOT), platform, false)) {
            String suffix = url.substring(7 + uri.getRawAuthority().length());
            uri = URI.create("https://" + uri.getHost() + suffix);
        }
        if (!secure(uri) || !mediaHost(uri.getHost().toLowerCase(Locale.ROOT), platform, debug)) {
            throw new UnsupportedMedia();
        }
        return uri;
    }

    private static boolean mediaHost(String host, String platform, boolean debug) {
        if (debug && host.equals("raw.githubusercontent.com")) return true;
        return switch (platform) {
            case "bili" -> within(host, "bilibili.com", "biliapi.net", "bilivideo.com", "bilivideo.cn",
                    "bilivideo.net", "hdslb.com", "bilicdn1.com", "bilicdn2.com");
            case "xhs" -> within(host, "xiaohongshu.com", "xhscdn.com", "xhscdn.cn");
            case "douyin" -> within(host, "douyin.com", "iesdouyin.com", "douyinvod.com", "douyinpic.com",
                    "douyinstatic.com", "douyinimg.com", "amemv.com", "bytecdn.cn", "bytecdn.com",
                    "byteimg.com", "byteimg.cn", "bytedance.com", "ibytedtos.com", "ibytedtos.com.cn",
                    "pstatp.com", "snssdk.com", "ixigua.com", "bytefcdnrd.com", "douyinliving.com", "bdurl.net");
            default -> false;
        };
    }

    static boolean within(String host, String... domains) {
        for (String domain : domains) {
            if (host.equals(domain) || host.endsWith("." + domain)) return true;
        }
        return false;
    }
}
