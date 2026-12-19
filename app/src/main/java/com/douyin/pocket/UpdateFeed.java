package com.douyin.pocket;

import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.function.IntConsumer;

/** Dedicated public feed. Never use the shared media client or its WebView cookies. */
record UpdateFeed(int code, String version, int size, String sha256, String notes) {
    static final String APP = "com.douyin.pocket";
    static final String REPOSITORY = "https://github.com/CyberXUP/qingcun-update";
    static final String RELEASES = REPOSITORY + "/releases/";
    private static final String RELEASE_PATH = URI.create(RELEASES).getRawPath();
    static final int LIMIT = 64 * 1024 * 1024;

    static UpdateFeed parse(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        String version = o.getString("versionName");
        long code = o.getLong("versionCode"), size = o.getLong("sizeBytes");
        String digest = o.getString("sha256").toLowerCase(Locale.ROOT);
        String notes = o.getString("updateLog").trim();
        if (!APP.equals(o.getString("applicationId")) || !version.matches("[0-9]{1,5}(\\.[0-9]{1,5}){2}")
                || !fileName(version).equals(o.getString("apkFile"))
                || code <= 0 || code > Integer.MAX_VALUE || size <= 0 || size > LIMIT
                || !digest.matches("[a-f0-9]{64}") || notes.length() > 1600)
            throw new IOException("Invalid release metadata");
        return new UpdateFeed((int) code, version, (int) size, digest, notes);
    }

    static String fileName(String v) { return "DouyinPocket-" + v + "-release.apk"; }

    static boolean allowed(URI uri) {
        if (!"https".equals(uri.getScheme()) || uri.getRawUserInfo() != null
                || uri.getPort() != -1 && uri.getPort() != 443 || uri.getFragment() != null) return false;
        if ("github.com".equals(uri.getHost()))
            return uri.getRawPath().startsWith(RELEASE_PATH)
                    && !uri.getRawPath().contains("..") && !uri.getRawPath().contains("%");
        return "release-assets.githubusercontent.com".equals(uri.getHost())
                || "objects.githubusercontent.com".equals(uri.getHost());
    }

    private static HttpURLConnection open(String path) throws IOException {
        URI uri = URI.create(RELEASES + path);
        for (int i = 0; i < 6 && allowed(uri); i++) {
            var c = (HttpURLConnection) uri.toURL().openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(9000);
            c.setReadTimeout(18000);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", "Qingcun-Updater");
            c.setRequestProperty("Accept-Encoding", "identity");
            try {
                int status = c.getResponseCode();
                if (status == 200) return c;
                String location = c.getHeaderField("Location");
                if (status < 300 || status >= 400 || location == null) throw new IOException("HTTP " + status);
                uri = uri.resolve(location);
            } catch (IOException | RuntimeException e) {
                c.disconnect();
                throw e;
            }
            c.disconnect();
        }
        throw new IOException("Invalid redirect");
    }

    static UpdateFeed latest() throws Exception {
        var c = open("latest/download/version.json");
        try (var stream = c.getInputStream(); var bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            for (int n; (n = stream.read(buffer)) != -1;) {
                if (bytes.size() + n > 16384) throw new IOException("Oversized metadata");
                bytes.write(buffer, 0, n);
            }
            return parse(bytes.toString(StandardCharsets.UTF_8.name()));
        } finally { c.disconnect(); }
    }

    void download(File partial, IntConsumer progress) throws Exception {
        var c = open("download/v" + version + "/" + fileName(version));
        try (var in = c.getInputStream(); var out = new FileOutputStream(partial)) {
            copyVerified(in, out, progress);
        } finally { c.disconnect(); }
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
