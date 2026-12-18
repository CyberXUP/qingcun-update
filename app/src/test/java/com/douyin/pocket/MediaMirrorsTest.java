package com.douyin.pocket;

import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class MediaMirrorsTest {
    private static final String PLAY = "https://aweme.snssdk.com/aweme/v1/playwm/?id=1";
    private static final String CDN = "https://v5.douyinvod.com/a%2Fb?x=a+b%3D&x=%2F";
    private static final String BAD = "https://v5.douyinvod.com.example.org/file";

    @Test public void preservesSignedBytesAndOnlyUpgradesTrustedDouyinHosts() throws Exception {
        for (String port : List.of("", ":80")) {
            String url = CDN.replace("https://v5.douyinvod.com", "http://v5.douyinvod.com" + port);
            assertEquals(CDN, NetworkTargets.media(url, "douyin", false).toString());
        }
        for (String url : List.of(BAD, "http://user@v5.douyinvod.com/a", "http://v5.douyinvod.com:999/a",
                "http://127.0.0.1/a", "https://v5.douyinvod.com@untrusted.test/a"))
            assertThrows(NetworkTargets.UnsupportedMedia.class, () -> NetworkTargets.media(url, "douyin", false));
        assertThrows(NetworkTargets.UnsupportedMedia.class,
                () -> NetworkTargets.media("http://v.bilivideo.com/a", "bili", false));
    }

    @Test public void twoRejectedAssignmentsThenSuccess() throws Exception {
        var requests = new ArrayList<String>();
        MediaMirrors.download(List.of(PLAY), "douyin", false, () -> {}, url -> {
            requests.add(url);
            NetworkTargets.media(requests.size() < 3 ? BAD : CDN, "douyin", false);
        });
        assertEquals(List.of(PLAY, PLAY, PLAY), requests);
    }

    @Test public void skipsInvalidCandidatesAndUsesDistinctAlternativesFirst() throws Exception {
        var requests = new ArrayList<String>();
        MediaMirrors.download(List.of(BAD, BAD, BAD, BAD, PLAY, PLAY, CDN), "douyin", false, () -> {}, url -> {
            requests.add(url);
            if (url.equals(PLAY)) NetworkTargets.media(BAD, "douyin", false);
        });
        assertEquals(List.of(PLAY, CDN), requests);
    }

    @Test public void repeatedRejectionStopsAndOtherPlatformsDoNotRetry() {
        for (String platform : List.of("douyin", "bili")) {
            String origin = platform.equals("douyin") ? PLAY : "https://v.bilivideo.com/a";
            var requests = new ArrayList<String>();
            assertThrows(NetworkTargets.UnsupportedMedia.class, () ->
                MediaMirrors.download(List.of(origin), platform, false, () -> {}, url -> {
                    requests.add(url);
                    NetworkTargets.media(BAD, platform, false);
                }));
            assertEquals(platform.equals("douyin") ? 3 : 1, requests.size());
        }
    }

    @Test public void rateLimitsAndCancellationsStopFallback() {
        var requests = new ArrayList<String>();
        assertThrows(MediaMirrors.RateLimited.class, () ->
                MediaMirrors.download(List.of(PLAY, CDN), "douyin", false, () -> {}, url -> {
                    requests.add(url);
                    throw new MediaMirrors.RateLimited();
                }));
        assertEquals(List.of(PLAY), requests);
        requests.clear();
        assertThrows(InterruptedIOException.class, () ->
                MediaMirrors.download(List.of(PLAY, CDN), "douyin", false, () -> {
                    if (!requests.isEmpty()) throw new InterruptedIOException();
                }, url -> {
                    requests.add(url);
                    NetworkTargets.media(BAD, "douyin", false);
                }));
        assertEquals(List.of(PLAY), requests);
    }
}
