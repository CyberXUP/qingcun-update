package com.douyin.pocket;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public final class FavoritesTest {
    private static final String PROFILE = "{\"status_code\":0,\"user\":{\"uid\":\"100\"}}";
    private static final String NAV = "{\"code\":0,\"data\":{\"mid\":123,\"isLogin\":true}}";

    @Test public void douyinIncludesUnsortedAndNamedFoldersAndPreservesLongIds() throws Exception {
        var api = new Favorites("douyin",(url,form) -> {
            if (url.contains("/user/profile/self/")) return PROFILE;
            if (url.contains("collects/list/")) {
                if (url.endsWith("cursor=0")) return """
                    {"status_code":0,"collects_list":[{"collects_id":"8100000000000000102","collects_name":"旅行"}],
                     "has_more":1,"cursor":"511"}
                    """;
                assertTrue(url.endsWith("cursor=511"));
                return "{\"status_code\":0,\"collects_list\":null,\"has_more\":false}";
            }
            if (url.contains("listcollection")) {
                assertEquals("cursor=0&count=18",form);
                return """
                    {"status_code":"0","aweme_list":[{"aweme_id":"8100000000000000100","desc":"海边"},
                    {"aweme_id":"8100000000000000101","images":[{}]}],"has_more":0}
                    """;
            }
            assertNull(form);
            assertTrue(url.contains("collects_id=8100000000000000102"));
            return """
                {"status_code":0,"collects_video_list":[{"aweme_id":8100000000000000102,
                  "aweme_info":{"author":{"nickname":"Alice"},"desc":"路","video":{"cover":{"url_list":["https://p.douyinpic.com/1"]}}}}],
                 "has_more":"0"}
                """;
        });
        var folders = api.folders();
        assertEquals(2,folders.size());
        assertEquals("全部收藏",folders.get(0).name());
        var all = api.new Pages(folders.get(0)).load().videos();
        assertEquals(2,all.size());
        assertFalse(all.get(0).photo());
        assertTrue(all.get(1).photo());
        assertEquals("https://www.douyin.com/note/8100000000000000101",all.get(1).link().url());
        var work = api.new Pages(folders.get(1)).load().videos().get(0);
        assertEquals("https://www.douyin.com/video/8100000000000000102",work.link().url());
        assertTrue(work.matches("alice"));
        assertEquals("https://p.douyinpic.com/1",work.cover());
    }

    @Test public void biliResolvesOwnFolderThenPagesSkippingUnavailableAndDuplicateIds() throws Exception {
        var api = new Favorites("bili",(url,body) -> {
            assertNull(body);
            if (url.endsWith("/nav")) return NAV;
            if (url.contains("folder/created")) {
                assertTrue(url.endsWith("up_mid=123"));
                return """
                    {"code":0,"data":{"count":2,"list":[{"id":231,"title":"默认收藏夹"},{"id":891,"title":"音乐"}]}}
                    """;
            }
            assertTrue(url.contains("media_id=891"));
            if (url.contains("pn=1&")) return """
                {"code":0,"data":{"has_more":true,"medias":[{"type":12,"id":31},{"type":2,"id":42,"title":"已失效视频"}]}}
                """;
            if (url.contains("pn=2&")) return """
                {"code":0,"data":{"has_more":true,"medias":[{"type":2,"bvid":"BV1Test00001","cover":"http://p.hdslb.com/a.jpg"}]}}
                """;
            assertTrue(url.contains("pn=3&"));
            return """
                {"code":0,"data":{"has_more":false,"medias":[{"type":2,"bv_id":"BV1Test00001"},{"type":2,"id":98}]}}
                """;
        });
        var stream = api.new Pages(api.folders().get(1));
        var page = stream.load();
        assertEquals("3",page.next());
        assertEquals("bili:BV1Test00001:p1",page.videos().get(0).link().workKey());
        assertEquals("https://p.hdslb.com/a.jpg",page.videos().get(0).cover());
        var last = stream.load();
        assertNull(last.next());
        assertEquals(List.of("av98"),last.videos().stream().map(v -> v.link().videoId()).toList());
    }

    @Test public void loginFailureDoesNotMasqueradeAsEmpty() {
        for (String platform : List.of("bili","douyin")) {
            var api = new Favorites(platform, (url,body) -> platform.equals("bili")
                    ? "{\"code\":-101}" : "{\"status_code\":2483}");
            assertThrows(Favorites.LoginRequired.class,api::folders);
        }
    }

    @Test public void emptyPagesAdvanceButCursorCyclesAndTruncationFail() {
        var responses = new ArrayDeque<>(List.of(
                "{\"status_code\":0,\"has_more\":1,\"cursor\":\"20\",\"list\":null}",
                "{\"status_code\":0,\"has_more\":1,\"cursor\":\"0\",\"list\":[]}",
                "{\"status_code\":0,\"list\":[]}"));
        var api = new Favorites("douyin",(url,body) -> responses.remove());
        var pages = api.new Pages(new Favorites.Folder("","全部收藏"));
        assertThrows(IOException.class,pages::load);
        assertThrows(IOException.class,pages::load);
        assertTrue(responses.isEmpty());
    }
}
