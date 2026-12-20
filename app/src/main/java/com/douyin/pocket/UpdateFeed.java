package com.douyin.pocket;

import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.BiConsumer;

/** Dedicated public feed. Never use the shared media client or its WebView cookies. */
record UpdateFeed(int code, String version, int size, String sha256, String notes, Source source) {
    static final String APP = "com.douyin.pocket";
    static final String REPOSITORY = "https://github.com/CyberXUP/qingcun-update";
    static final String RELEASES = REPOSITORY + "/releases/";
    private static final String RELEASE_PATH = URI.create(RELEASES).getRawPath();
    private static final String GITEE_PATH = "/cyberxup/qingcun-update/";
    static final String GITEE_RELEASES = "https://gitee.com" + GITEE_PATH + "releases/";
    private static final String VERSION = "[0-9]{1,5}(\\.[0-9]{1,5}){2}";
    enum Source { Gitee, GitHub }
    static final int LIMIT = 64 * 1024 * 1024;

    static UpdateFeed parse(String json, Source source, String expectedVersion) throws Exception {
        JSONObject o = new JSONObject(json);
        String version = o.getString("versionName");
        long code = o.getLong("versionCode"), size = o.getLong("sizeBytes");
        String digest = o.getString("sha256").toLowerCase(Locale.ROOT);
        String notes = o.getString("updateLog").trim();
        if (!APP.equals(o.getString("applicationId")) || !version.matches(VERSION)
                || (expectedVersion != null && !version.equals(expectedVersion))
                || !fileName(version).equals(o.getString("apkFile"))
                || code <= 0 || code > Integer.MAX_VALUE || size <= 0 || size > LIMIT
                || !digest.matches("[a-f0-9]{64}") || notes.length() > 1600)
            throw new IOException("Invalid release metadata");
        return new UpdateFeed((int) code, version, (int) size, digest, notes, source);
    }

    static String fileName(String v) { return "DouyinPocket-" + v + "-release.apk"; }

    static boolean allowed(Source source, URI uri) {
        if (!"https".equals(uri.getScheme()) || uri.getRawUserInfo() != null
                || uri.getPort() != -1 && uri.getPort() != 443 || uri.getFragment() != null
                || uri.getHost() == null || uri.getRawPath().contains("..")) return false;
        if (source == Source.Gitee) {
            if ("foruda.gitee.com".equals(uri.getHost())) return true;
            if (!"gitee.com".equals(uri.getHost()) || !uri.getRawPath().startsWith(GITEE_PATH)) return false;
            String path = uri.getRawPath().substring(GITEE_PATH.length());
            return path.equals("releases/latest")
                    || path.matches("(releases/download/v" + VERSION + "|attach_files/[0-9]+/download)/"
                            + "(version\\.json|DouyinPocket-" + VERSION + "-release\\.apk)");
        }
        if ("github.com".equals(uri.getHost()))
            return uri.getRawPath().startsWith(RELEASE_PATH)
                    && !uri.getRawPath().contains("%");
        return "release-assets.githubusercontent.com".equals(uri.getHost())
                || "objects.githubusercontent.com".equals(uri.getHost());
    }

    private static HttpURLConnection connection(Source source, URI uri) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        if (!allowed(source, uri)) throw new IOException("Invalid release URL");
        var c = (HttpURLConnection) uri.toURL().openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(9000);
        c.setReadTimeout(18000);
        c.setUseCaches(false);
        c.setRequestProperty("User-Agent", "Qingcun-Updater");
        c.setRequestProperty("Accept-Encoding", "identity");
        return c;
    }

    private static URI redirect(URI uri, HttpURLConnection c) throws IOException {
        int status = c.getResponseCode();
        String location = c.getHeaderField("Location");
        if (status < 300 || status >= 400 || location == null) throw new IOException("HTTP " + status);
        return uri.resolve(location);
    }

    // Gitee redirects /latest to the tag page. Its attachments require an explicit tag.
    static String giteeVersion(URI tag) throws IOException {
        String prefix = GITEE_RELEASES + "tag/v";
        String url = tag.toString();
        if (!url.startsWith(prefix) || !url.substring(prefix.length()).matches(VERSION))
            throw new IOException("Unexpected Gitee release tag");
        return url.substring(prefix.length());
    }

    private static String latestGiteeVersion() throws IOException {
        URI uri = URI.create(GITEE_RELEASES + "latest");
        var c = connection(Source.Gitee, uri);
        try { return giteeVersion(redirect(uri, c)); }
        finally { c.disconnect(); }
    }

    private static HttpURLConnection open(Source source, String path) throws IOException {
        URI uri = URI.create((source == Source.Gitee ? GITEE_RELEASES : RELEASES) + path);
        for (int i = 0; i < 6; i++) {
            var c = connection(source, uri);
            try {
                if (c.getResponseCode() == 200) return c;
                uri = redirect(uri, c);
            } catch (IOException | RuntimeException e) {
                c.disconnect();
                throw e;
            }
            c.disconnect();
        }
        throw new IOException("Invalid redirect");
    }

    interface Attempt<T> { T run(Source source) throws Exception; }

    static <T> T withFallback(Attempt<T> attempt) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        try { return attempt.run(Source.Gitee); }
        catch (Exception e) {
            if (Thread.currentThread().isInterrupted() || e instanceof InterruptedException
                    || e instanceof java.util.concurrent.CancellationException
                    || (e instanceof InterruptedIOException && !(e instanceof SocketTimeoutException))) throw e;
            return attempt.run(Source.GitHub);
        }
    }

    static UpdateFeed latest() throws Exception { return withFallback(UpdateFeed::fetch); }

    static UpdateFeed fetch(Source source) throws Exception {
        String tag = source == Source.Gitee ? latestGiteeVersion() : null;
        var c = open(source, tag == null ? "latest/download/version.json" : "download/v" + tag + "/version.json");
        try (var stream = c.getInputStream(); var bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            for (int n; (n = stream.read(buffer)) != -1;) {
                if (bytes.size() + n > 16384) throw new IOException("Oversized metadata");
                bytes.write(buffer, 0, n);
            }
            return parse(bytes.toString(StandardCharsets.UTF_8.name()), source, tag);
        } finally { c.disconnect(); }
    }

    void download(File partial, BiConsumer<Source, Integer> progress) throws Exception {
        withFallback(mirror -> {
            progress.accept(mirror, 0);
            var c = open(mirror, "download/v" + version + "/" + fileName(version));
            try (var in = c.getInputStream(); var out = new FileOutputStream(partial)) {
                copyVerified(in, out, percent -> progress.accept(mirror, percent));
            } finally { c.disconnect(); }
            return null;
        });
    }

    void copyVerified(InputStream in, OutputStream out, IntConsumer progress) throws Exception {
        var hash = MessageDigest.getInstance("SHA-256");
        byte[] data = new byte[32768];
        int total = 0, last = -1;
        for (int n; (n = in.read(data)) != -1;) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            total += n;
            if (total > size) throw new SecurityException();
            hash.update(data, 0, n);
            out.write(data, 0, n);
            int percent = (int)(100L * total / size);
            if (last != percent) progress.accept(last = percent);
        }
        String digest = String.format(Locale.ROOT, "%064x", new java.math.BigInteger(1, hash.digest()));
        if (total != size || !sha256.equals(digest)) throw new SecurityException();
    }
}
