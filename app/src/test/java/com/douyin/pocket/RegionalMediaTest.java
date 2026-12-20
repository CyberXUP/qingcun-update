package com.douyin.pocket;

import java.net.URI;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class RegionalMediaTest {
    private static final String OBJECT = "/video/tos/cn/tos-cn-ve-15/same-work/";
    private static final URI VOD = URI.create("https://n98-v-ncdncold.douyinvod.com/abc/def" + OBJECT);
    private static final String EDGE = "https://7abdffff.ydycdn.cn:58001/abc/def" + OBJECT + "?a=%2B&x=1";

    @Test public void onlyAcceptSameObjectAfterTrustedVodRedirect() throws Exception {
        for (String url : List.of(EDGE, EDGE.replace("7abdffff.ydycdn.cn:58001",
                "a".repeat(43) + ".wmzfylgdsz.com:8889"))) {
            assertEquals(url, NetworkTargets.mediaHop(url,"douyin",false,VOD).toString());
            assertThrows(NetworkTargets.UnsupportedMedia.class, () -> NetworkTargets.media(url,"douyin",false));
            assertThrows(NetworkTargets.UnsupportedMedia.class, () -> NetworkTargets.mediaHop(url,"douyin",false,null));
            assertThrows(NetworkTargets.UnsupportedMedia.class, () -> NetworkTargets.mediaHop(url,"bili",false,VOD));
            assertThrows(NetworkTargets.UnsupportedMedia.class, () -> NetworkTargets.mediaHop(url,"douyin",false,
                    URI.create("https://douyinvod.com.example" + OBJECT)));
        }
    }

    @Test public void rejectsOtherPathsHostsAndPorts() {
        for (String url : List.of(EDGE.replace("same-work","other"), EDGE.replace("58001","8889"),
                EDGE.replace("https:", "http:"), EDGE.replace("7abd", "user@7abd"),
                EDGE.replace(".cn:",".cn.invalid:"), EDGE.replace("/abc/", "/../"),
                EDGE.replace("ydycdn","different"),EDGE + "#fragment")) {
            assertThrows(NetworkTargets.UnsupportedMedia.class, () -> NetworkTargets.mediaHop(url,"douyin",false,VOD));
        }
    }
    @Test public void shareAlternativeKeepsIdentityAndLeavesOtherUrlsAlone() {
        String url = "https://aweme.snssdk.com/aweme/v1/playwm/?line=0&logo_name=aweme_diversion_search&ratio=720p&video_id=v1_ab";
        assertEquals("https://aweme.snssdk.com/aweme/v1/play/?line=0&ratio=720p&video_id=v1_ab",
                MediaParser.sharePlayback(URI.create(url)));
        for (String other : List.of(url + "&sig=123", url + "&video_id=b", url.replace("video_id","id"),
                url.replace("snssdk.com","snssdk.com.example"), url.replace("/playwm/","/play/")))
            assertNull(MediaParser.sharePlayback(URI.create(other)));
    }
}
