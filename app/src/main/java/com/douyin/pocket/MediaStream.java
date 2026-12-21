package com.douyin.pocket;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.function.BooleanSupplier;

/** One validated HTTP route. A partial file belongs to a single final URL and validator. */
final class MediaStream {
    interface Connection { HttpURLConnection connect(URI uri) throws IOException; }
    interface Progress { void update(String message,int percent,long eta,long bytes); }

    private final boolean debug;
    private final BooleanSupplier paused;
    private final MediaMirrors.Ready cancel;
    private final Progress progress;
    private final Connection open;
    private volatile HttpURLConnection connection;

    MediaStream(boolean debug, BooleanSupplier paused, MediaMirrors.Ready cancel, Progress progress, Connection open) {
        this.debug = debug;
        this.paused = paused;
        this.cancel = cancel;
        this.progress = progress;
        this.open = open;
    }

    void disconnect() {
        var current = connection;
        if (current != null) java.util.concurrent.CompletableFuture.runAsync(current::disconnect);
    }

    static final class Partial {
        long offset;
        String validator;
        String source;
        long expected = -1;

        void reset() {
            offset = 0;
            validator = source = null;
            expected = -1;
        }
    }

    boolean stream(String url, File file, MediaInfo item, String stage, int base, int span, Partial partial) throws IOException {
        String current = url;
        URI previous = null;
        for (int redirects = 0; redirects < 8; redirects++) {
            cancel.await();
            if (paused.getAsBoolean()) return false;
            URI uri = NetworkTargets.mediaHop(current, item.platform(), debug, previous);
            HttpURLConnection c = open.connect(uri);
            connection = c;
            try {
                cancel.await();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(15000);
                c.setReadTimeout(25000);
                c.setRequestProperty("User-Agent", HttpAccess.DESKTOP);
                c.setRequestProperty("Referer", item.referer());
                c.setRequestProperty("Accept-Encoding", "identity");
                boolean resume = partial.offset > 0 && partial.validator != null && current.equals(partial.source)
                        && file.length() == partial.offset;
                if (resume) {
                    c.setRequestProperty("Range", "bytes=" + partial.offset + "-");
                    c.setRequestProperty("If-Range", partial.validator);
                }
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String next = c.getHeaderField("Location");
                    if (next == null) throw new IOException("媒体缺少跳转地址");
                    previous = uri;
                    try { current = uri.resolve(next).toString(); }
                    catch (IllegalArgumentException badLocation) { throw new IOException("媒体跳转地址无效"); }
                    continue;
                }
                if (code == 429) throw new MediaMirrors.RateLimited();
                if (code == 416 && resume) {
                    partial.reset();
                    throw new FailureKind.Problem(FailureKind.RANGE,"断点已失效，请重试");
                }
                if (code != 200 && !(code == 206 && resume)) throw new FailureKind.Http(code);
                String type = c.getContentType();
                if (type != null && (type.contains("text/") || type.contains("json")))
                    throw new FailureKind.Problem(FailureKind.ACCESS,"返回内容不是媒体，请登录 / 验证后重试");
                long offset = 0;
                long total = c.getContentLengthLong();
                if (code == 206) {
                    String validator = c.getHeaderField(partial.validator.startsWith("\"") ? "ETag" : "Last-Modified");
                    var range = java.util.regex.Pattern.compile("bytes ([0-9]{1,18})-([0-9]{1,18})/([0-9]{1,18})")
                            .matcher(java.util.Objects.toString(c.getHeaderField("Content-Range"), ""));
                    if (!range.matches() || Long.parseLong(range.group(1)) != partial.offset
                            || Long.parseLong(range.group(3)) <= partial.offset
                            || Long.parseLong(range.group(2)) != Long.parseLong(range.group(3))-1
                            || partial.expected >= 0 && partial.expected != Long.parseLong(range.group(3))
                            || total >= 0 && total != Long.parseLong(range.group(3))-partial.offset
                            || !partial.validator.equals(validator)) {
                        partial.reset();
                        throw new FailureKind.Problem(FailureKind.RANGE,"服务器返回的断点范围无效");
                    }
                    offset = partial.offset;
                    total = Long.parseLong(range.group(3));
                }
                if (total > DownloadService.MAX_BYTES) throw new IOException("单文件超过 2 GB，暂不支持");
                if (offset == 0) {
                    String etag = c.getHeaderField("ETag");
                    partial.validator = etag != null && etag.startsWith("\"") ? etag : c.getHeaderField("Last-Modified");
                    partial.source = current;
                    partial.expected = total;
                    partial.offset = 0;
                }
                long started = System.nanoTime() / 1_000_000L;
                long lastUpdate = 0;
                try (var in = c.getInputStream(); var out = new FileOutputStream(file, offset > 0)) {
                    byte[] buffer = new byte[65536];
                    while (!paused.getAsBoolean()) {
                        int n;
                        try { n = in.read(buffer); }
                        catch (IOException readError) {
                            // Android's HTTP stack may signal a truncated body as a plain IOException.
                            if (FailureKind.classify(readError) != FailureKind.OTHER) throw readError;
                            throw new FailureKind.Problem(FailureKind.INCOMPLETE,"传输中断，请重试");
                        }
                        if (n < 0) break;
                        cancel.await();
                        if (paused.getAsBoolean()) break;
                        if (total >= 0 && partial.offset + n > total) {
                            partial.reset();
                            throw new FailureKind.Problem(FailureKind.INCOMPLETE,"文件长度不符，请重试");
                        }
                        out.write(buffer, 0, n);
                        partial.offset += n;
                        if (partial.offset > DownloadService.MAX_BYTES) throw new IOException("单文件超过 2 GB");
                        long now = System.nanoTime() / 1_000_000L;
                        if (now - lastUpdate >= 500) {
                            lastUpdate = now;
                            String size = MediaInfo.bytes(partial.offset);
                            long elapsed = now - started;
                            long seconds = total > 0 && elapsed >= 500
                                    ? DownloadService.remainingSeconds(total - partial.offset, partial.offset - offset, elapsed) : -1;
                            String eta = DownloadService.remainingLabel(seconds);
                            if (total < 0) eta = "剩余时间未知";
                            if (total > 0) size += " / " + MediaInfo.bytes(total);
                            int percent = total > 0 ? base + (int) Math.min(span, partial.offset * span / total) : -1;
                            // The current response may be one track or one item of a larger work.
                            long workSeconds = seconds <= 0 || percent >= 90 ? seconds
                                    : Math.round(seconds * (90d - percent) / Math.max(1, base + span - percent));
                            progress.update(stage + " · " + size + " · " + eta, percent, workSeconds,
                                    base == 0 && total > 0 ? total : -1);
                        }
                    }
                    out.getFD().sync();
                }
                if (paused.getAsBoolean() && (total < 0 || partial.offset != total)) return false;
                if (partial.offset == 0 || total >= 0 && partial.offset != total)
                    throw new FailureKind.Problem(FailureKind.INCOMPLETE,"媒体下载不完整，请重新下载");
                return true;
            } catch (IOException e) {
                cancel.await();
                if (paused.getAsBoolean() && FailureKind.classify(e).temporary()) return false;
                throw e;
            } finally {
                c.disconnect();
                connection = null;
            }
        }
        throw new IOException("媒体跳转次数过多");
    }

}
