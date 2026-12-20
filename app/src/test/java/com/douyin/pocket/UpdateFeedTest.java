package com.douyin.pocket;

import static org.junit.Assert.*;
import static com.douyin.pocket.UpdateFeed.Source.*;
import java.io.*;
import java.net.URI;
import org.json.JSONObject;
import org.junit.Test;

public class UpdateFeedTest {
    private static final String HASH = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private JSONObject sample() throws Exception {
        return new JSONObject().put("applicationId","com.douyin.pocket").put("versionCode",32)
                .put("versionName","2.2.0").put("sizeBytes",3).put("sha256",HASH)
                .put("apkFile","DouyinPocket-2.2.0-release.apk").put("updateLog","更新");
    }

    @Test public void metadataBoundToPackageAndVersion() throws Exception {
        assertEquals(32, UpdateFeed.parse(sample().toString(), GitHub, null).code());
        for (Object[] pair : new Object[][]{{"apkFile","../untrusted.apk"}, {"versionName","2.2/0"},
                {"sizeBytes",0}, {"sizeBytes",Long.MAX_VALUE}, {"applicationId","com.douyin.pocket.coexist"},
                {"sha256","1234"}, {"versionCode", -1}})
            assertThrows(Exception.class, () -> UpdateFeed.parse(sample().put((String)pair[0],pair[1]).toString(), GitHub, null));
    }

    @Test public void redirectsStayOnReleaseHosts() {
        assertTrue(UpdateFeed.allowed(GitHub, URI.create("https://github.com/CyberXUP/qingcun-update/releases/latest/download/version.json")));
        assertTrue(UpdateFeed.allowed(GitHub, URI.create("https://release-assets.githubusercontent.com/asset?sig=abc")));
        for (String url : new String[]{"http://github.com/CyberXUP/qingcun-update/releases/latest",
                "https://github.com/other/repo/releases/x","https://github.com@localhost/path",
                "https://objects.githubusercontent.com:8443/x","https://release-assets.githubusercontent.com.example.org/x",
                UpdateFeed.RELEASES+"../foo", UpdateFeed.RELEASES+"%2e%2e/other"})
            assertFalse(UpdateFeed.allowed(GitHub, URI.create(url)));
    }

    @Test public void giteeTagMustMatchManifest() throws Exception {
        String prefix = UpdateFeed.GITEE_RELEASES + "tag/";
        assertEquals("2.2.0", UpdateFeed.giteeVersion(URI.create(prefix + "v2.2.0")));
        for (String tag : new String[]{"v2.0", "v2.2.0#foo", "v2.2.0-beta", "../v2.2.0"})
            assertThrows(IOException.class, () -> UpdateFeed.giteeVersion(URI.create(prefix + tag)));
        assertThrows(IOException.class, () -> UpdateFeed.parse(sample().toString(), Gitee, "2.2.1"));
    }

    @Test public void giteeAttachmentsStayOnTrustedHosts() {
        assertTrue(UpdateFeed.allowed(Gitee, URI.create("https://gitee.com/cyberxup/qingcun-update/attach_files/123/download/version.json")));
        assertTrue(UpdateFeed.allowed(Gitee, URI.create("https://foruda.gitee.com/a?sig=example")));
        for (String url : new String[]{UpdateFeed.RELEASES + "latest", "https://foruda.gitee.com.example.org/foo",
                "https://gitee.com/other/repo/releases/latest", UpdateFeed.GITEE_RELEASES + "%2e%2e/latest",
                "http://foruda.gitee.com/a", "https://foruda.gitee.com:8080/a", "https://a@foruda.gitee.com/a"})
            assertFalse(UpdateFeed.allowed(Gitee, URI.create(url)));
    }

    @Test public void fallbackOnTimeoutOrBadDataButNotCancellation() throws Exception {
        assertEquals(Gitee, UpdateFeed.withFallback(source -> source));
        for (Exception problem : new Exception[]{new java.net.SocketTimeoutException(), new SecurityException(), new IOException()}) {
            var attempts = new java.util.ArrayList<UpdateFeed.Source>();
            assertEquals(GitHub, UpdateFeed.withFallback(source -> {
                attempts.add(source);
                if (source == Gitee) throw problem;
                return source;
            }));
            assertEquals(java.util.Arrays.asList(Gitee, GitHub), attempts);
        }
        assertThrows(InterruptedIOException.class, () -> UpdateFeed.withFallback(source -> {
            assertEquals(Gitee, source);
            throw new InterruptedIOException();
        }));
    }

    @Test public void rejectsShortLongAndTamperedBodies() throws Exception {
        var feed = UpdateFeed.parse(sample().toString(), Gitee, "2.2.0");
        for (String data : new String[]{"ab","abcd","abd"})
            assertThrows(SecurityException.class, () -> feed.copyVerified(new ByteArrayInputStream(data.getBytes()),
                    new ByteArrayOutputStream(), p -> {}));
        var dest = new ByteArrayOutputStream();
        feed.copyVerified(new ByteArrayInputStream("abc".getBytes()), dest, p -> assertEquals(100,p));
        assertEquals("abc",dest.toString());
    }
}
