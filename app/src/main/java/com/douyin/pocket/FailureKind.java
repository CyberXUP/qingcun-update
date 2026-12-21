package com.douyin.pocket;

import java.io.*;
import java.net.*;

/** Stable categories for retry decisions and local, content-free diagnostics. */
enum FailureKind {
    TIMEOUT, NETWORK, SERVER, INCOMPLETE, RANGE, LIMITED, ACCESS, EXPIRED, INVALID,
    STORAGE, CANCELLED, TLS, OTHER;

    static final class Http extends IOException {
        final int code;
        Http(int code) {
            super("下载返回 HTTP " + code + "，请重新解析后重试");
            this.code = code;
        }
    }

    static final class Problem extends IOException {
        final FailureKind kind;
        Problem(FailureKind kind,String message) { super(message); this.kind = kind; }
    }

    boolean temporary() {
        return this == TIMEOUT || this == NETWORK || this == SERVER || this == INCOMPLETE || this == RANGE;
    }

    static FailureKind classify(Throwable error) {
        for (Throwable e = error; e != null; e = e.getCause()) {
            if (e instanceof Problem p) return p.kind;
            if (e instanceof MediaMirrors.RateLimited) return LIMITED;
            if (e instanceof Http h) return switch (h.code) {
                case 408,504 -> TIMEOUT;
                case 500,502,503 -> SERVER;
                case 401,403 -> ACCESS;
                case 404,410 -> EXPIRED;
                case 429 -> LIMITED;
                default -> INVALID;
            };
            if (e instanceof SocketTimeoutException) return TIMEOUT;
            if (e instanceof InterruptedIOException || e instanceof InterruptedException) return CANCELLED;
            if (e instanceof javax.net.ssl.SSLException) return TLS;
            if (e instanceof UnknownHostException || e instanceof SocketException) return NETWORK;
            if (e instanceof EOFException) return INCOMPLETE;
            if (e instanceof NetworkTargets.UnsupportedMedia) return INVALID;
            if (e instanceof FileNotFoundException || e instanceof SecurityException) return STORAGE;
        }
        return message(error.getMessage());
    }

    static FailureKind message(String text) {
        if (text == null) return OTHER;
        if (text.contains("超时")) return TIMEOUT;
        if (text.contains("平台暂时无法响应")) return SERVER;
        if (text.contains("安全连接")) return TLS;
        if (text.contains("频繁") || text.contains("受限") || text.contains("HTTP 429")) return LIMITED;
        if (text.contains("目录") || text.contains("文件夹") || text.contains("空间")
                || text.contains("ENOSPC") || text.contains("EACCES") || text.contains("写入")) return STORAGE;
        if (text.contains("登录") || text.contains("验证")) return ACCESS;
        if (text.contains("失效") || text.contains("过期")) return EXPIRED;
        if (text.contains("取消")) return CANCELLED;
        if (text.contains("网络")) return NETWORK;
        if (text.contains("不完整") || text.contains("无效") || text.contains("解析失败")) return INVALID;
        return OTHER;
    }

    static String display(Exception e) {
        return switch (classify(e)) {
            case ACCESS -> e instanceof Http ? "访问受限，请检查登录状态后重试" : PocketApp.safeError(e);
            case EXPIRED -> e instanceof Http ? "媒体地址已失效，请重新解析" : PocketApp.safeError(e);
            case NETWORK -> "网络连接中断，请检查网络后重试";
            case TIMEOUT -> "连接超时，请稍后重试";
            case SERVER -> "平台暂时无法响应，请稍后重试";
            case STORAGE -> "保存失败，请检查保存位置的权限和剩余空间";
            case LIMITED -> "平台请求频繁，请稍后重试";
            case TLS -> "无法建立安全连接，请检查设备时间和网络";
            default -> PocketApp.safeError(e);
        };
    }
}
