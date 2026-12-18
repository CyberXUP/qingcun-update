package com.douyin.pocket;

import static org.junit.Assert.*;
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
        assertEquals(32, UpdateFeed.parse(sample().toString()).code());
        for (Object[] pair : new Object[][]{{"apkFile","../untrusted.apk"}, {"versionName","2.2/0"},
                {"sizeBytes",0}, {"sizeBytes",Long.MAX_VALUE}, {"applicationId","com.douyin.pocket.coexist"},
                {"sha256","1234"}, {"versionCode", -1}})
            assertThrows(Exception.class, () -> UpdateFeed.parse(sample().put((String)pair[0],pair[1]).toString()));
    }

    @Test public void redirectsStayOnReleaseHosts() {
        assertTrue(UpdateFeed.allowed(URI.create("https://github.com/CyberXUP/qingcun/releases/latest/download/version.json")));
        assertTrue(UpdateFeed.allowed(URI.create("https://release-assets.githubusercontent.com/asset?sig=abc")));
        for (String url : new String[]{"http://github.com/CyberXUP/qingcun/releases/latest",
                "https://github.com/other/repo/releases/x","https://github.com@localhost/path",
                "https://objects.githubusercontent.com:8443/x","https://release-assets.githubusercontent.com.example.org/x",
                UpdateFeed.RELEASES+"../foo", UpdateFeed.RELEASES+"%2e%2e/other"})
            assertFalse(UpdateFeed.allowed(URI.create(url)));
    }

    @Test public void rejectsShortLongAndTamperedBodies() throws Exception {
        var feed = UpdateFeed.parse(sample().toString());
        for (String data : new String[]{"ab","abcd","abd"})
            assertThrows(SecurityException.class, () -> feed.copyVerified(new ByteArrayInputStream(data.getBytes()),
                    new ByteArrayOutputStream(), p -> {}));
        var dest = new ByteArrayOutputStream();
        feed.copyVerified(new ByteArrayInputStream("abc".getBytes()), dest, p -> assertEquals(100,p));
        assertEquals("abc",dest.toString());
    }
}
