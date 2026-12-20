package com.douyin.pocket;

import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

public final class FavoriteImportTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private FavoriteStore store(String platform) { return new FavoriteStore(temp.getRoot(),platform,"a"); }

    private static final String ME = "{\"status_code\":0,\"user\":{\"uid\":\"123\"}}";
    private static final String GROUPS = """
            {"status_code":0,"collects_list":[{"collects_id":77,"collects_name":"first"},
            {"collects_id":88,"collects_name":"second"}],"has_more":0}
            """;
    private static final String NAV = "{\"code\":0,\"data\":{\"isLogin\":true,\"mid\":123}}";
    private static final String BILI = """
            {"code":0,"data":{"list":[{"id":123,"title":"A"},{"id":456,"title":"B"}],"count":2}}
            """;
    private static final String ITEM = """
            {"code":0,"data":{"medias":[{"type":2,"bvid":"BV1xx411c7mD",
            "cover":"http://p.hdslb.com/a.jpg"}],"has_more":false}}
            """;

    private static String list(int... ids) {
        var rows = new StringJoiner(",");
        for (int i : ids) rows.add("{\"aweme_id\":\"1000000"+i+"\"}");
        return "{\"status_code\":0,\"list\":["+rows+"],\"has_more\":0}";
    }

    @Test public void douyinWalksGroupsOnceIncludingWorkMissingFromGlobal() throws Exception {
        var store = store("douyin");
        var data = new ArrayDeque<>(List.of(ME,GROUPS,list(1,2),list(2,3),list(3,4)));
        var pages = new ArrayList<String>();
        var saved = new HashMap<String,FavoriteStore.Snapshot>();
        var reader = new Favorites("douyin",(url,body) -> data.remove(),
                page -> page.forEach(v -> pages.add(v.link().videoId())),s -> saved.put(s.id(),s));
        reader.synchronizeAll(store,"88",s -> {},s -> saved.put(s.id(),s));
        assertTrue(data.isEmpty());
        assertTrue(reader.completeAccount);
        assertEquals(6,pages.size());
        assertEquals(Set.of("","77","88"),saved.keySet());
        for (var entry : saved.values()) store.write(entry);
        assertEquals(4,store("douyin").read("").videos().size());
        assertEquals(2,store("douyin").read("77").videos().size());
        assertEquals("10000004",store("douyin").read("88").videos().get(1).link().videoId());
    }

    @Test public void failedGroupDoesNotPruneOthersOrPreventLaterGroups() {
        var store = store("douyin");
        var data = new ArrayDeque<>(List.of(ME,GROUPS,list(1),"{\"status_code\":1}",list(4)));
        var groups = new ArrayList<String>();
        var reader = new Favorites("douyin",(url,body) -> data.remove(),page -> {},s -> groups.add(s.id()));
        assertThrows(IOException.class,() -> reader.synchronizeAll(store,"",s -> {},s -> fail()));
        assertFalse(reader.completeAccount);
        assertEquals(List.of("88"),groups);
    }

    @Test public void biliRestoresFirstFolderAfterColdStartAndOnlyResizesBarePaths() throws Exception {
        var store = store("bili");
        var data = new ArrayDeque<>(List.of(NAV,BILI,ITEM,
                "{\"code\":0,\"data\":{\"medias\":[],\"has_more\":false}}"));
        var reader = new Favorites("bili",(url,body) -> data.remove());
        var pages = new ArrayList<FavoriteStore.Snapshot>();
        reader.synchronizeAll(store,"",s -> fail(),pages::add);
        assertEquals(2,pages.size());
        assertTrue(reader.completeAccount);
        for (var page : pages) store.write(page);
        assertEquals("123",store("bili").read("").id());
        assertTrue(store("bili").read("456").videos().isEmpty());
        var video = pages.get(0).videos().get(0);
        assertEquals("https://p.hdslb.com/a.jpg@240w_240h.webp",video.thumbnailUrl());
        var signed = video.cover()+"?expires=123";
        assertEquals(signed,new Favorites.Video(video.link(),"","",signed).thumbnailUrl());
    }

    @Test public void douyinChoosesSmallStaticVariantAndPreservesSignedUrl() throws Exception {
        var data = new ArrayDeque<>(List.of(ME,"{\"status_code\":0,\"collects_list\":[],\"has_more\":0}", """
            {"status_code":0,"list":[{"aweme_id":"12345678","video":{
                "cover":{"url_list":["https://a/1080x1920.jpeg","https://a/360x640.jpeg","https://a/180x240.jpeg?q=1"]}}},
                {"aweme_id":"23456789","images":[{"url_list":["https://a/main"],"thumb_url_list":["https://a/thumb"]}]},
                {"aweme_id":"34567890","video":{"origin_cover":{"url_list":["https://a/original"]}}}],"has_more":0}
            """));
        var result = new Favorites("douyin",(url,body) -> data.remove()).synchronize("",s -> fail());
        assertEquals("https://a/180x240.jpeg?q=1",result.videos().get(0).cover());
        assertEquals("https://a/thumb",result.videos().get(1).cover());
        assertEquals("",result.videos().get(2).cover());
    }

    @Test public void largeCacheSurvivesReopenAndReconcilesOnlyVerifiedRemovals() throws Exception {
        var store = store("douyin");
        var files = new HashSet<java.io.File>();
        for (int i=0;i<620;i++) {
            String id = String.valueOf(10000000+i);
            store.saveThumbnail(id,new byte[]{1});
            files.add(store.thumbnail(id));
        }
        var old = store.thumbnail("10000000").toPath().resolveSibling("thumb-10000000.jpg");
        Files.write(old,new byte[]{1});
        store.write(new FavoriteStore.Snapshot(List.of(new Favorites.Folder("","All")),0,List.of()));
        assertTrue(files.stream().allMatch(java.io.File::isFile));
        var fresh = store("douyin");
        fresh.reconcile(Set.of(),Set.of(),false,f -> fail());
        assertTrue(files.stream().allMatch(java.io.File::isFile));
        var removed = fresh.thumbnail("10000000");
        files.remove(removed);
        fresh.reconcile(files,Set.of("10000001"),true,f -> assertEquals(removed,f));
        assertFalse(removed.exists());
        assertFalse(Files.exists(old));
        assertTrue(files.stream().allMatch(java.io.File::isFile));
        fresh.saveThumbnail("10000000",new byte[]{2});
        assertFalse(removed.exists());
        fresh.observe(removed);
        fresh.saveThumbnail("10000000",new byte[]{3});
        assertTrue(removed.exists());
    }

    @Test public void finalDeletedItemDiffersFromUnexpectedEmptyResponse() throws Exception {
        var old = new FavoriteStore.Snapshot(List.of(new Favorites.Folder("","All")),0,
                List.of(new Favorites.Video(ShareLink.ofId("10000001"),"","","")));
        var data = new ArrayDeque<>(List.of(ME,"{\"status_code\":0,\"collects_list\":[],\"has_more\":0}", """
            {"status_code":0,"list":[{"aweme_id":"10000001","status":{"is_delete":1}}],"has_more":0}
            """));
        var reader = new Favorites("douyin",(url,body) -> data.remove());
        assertTrue(reader.synchronize("",old,true,s -> fail()).videos().isEmpty());
        assertEquals(Set.of("10000001"),reader.unavailable);
        assertTrue(reader.completeAccount);
    }

    @Test public void onlyConfirmedXhsBottomAllowsPruning() throws Exception {
        var card = new org.json.JSONObject().put("url","https://www.xiaohongshu.com/explore/abcdefabcdef0123456789ab")
                .put("cover","https://a.xhscdn.com/preview");
        var page = new org.json.JSONObject().put("state","list").put("bottomKey","same")
                .put("cards",new org.json.JSONArray().put(card));
        var covers = new ArrayList<Favorites.Video>();
        var old = XhsFavorites.read(() -> page,null,s -> {},covers::addAll,() -> fail("no confirmed end"));
        assertEquals(1,covers.size());
        var verified = new java.util.concurrent.atomic.AtomicBoolean();
        XhsFavorites.read(() -> page.put("total",1),old,s -> fail(),v -> {},() -> verified.set(true));
        assertTrue(verified.get());
    }
}
