package com.douyin.pocket;

import java.io.IOException;
import java.util.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class FavoriteStoreTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static final String ME = "{\"status_code\":0,\"user\":{\"uid\":\"123\"}}";
    private static final String DIR = "{\"status_code\":0,\"collects_list\":[],\"has_more\":0}";
    private static final String HEAD = """
        {"status_code":0,"aweme_list":[{"aweme_id":"12345678","desc":"new"}],"cursor":"15","has_more":1}
        """;
    private static final String TAIL = """
        {"status_code":0,"aweme_list":[{"aweme_id":"12345678"},{"aweme_id":"23456789","status":{"is_delete":1}},
        {"aweme_id":"34567890","desc":"kept"}],"has_more":0}
        """;
    private final FavoriteStore.Snapshot prior = new FavoriteStore.Snapshot(
        List.of(new Favorites.Folder("","all")),0,List.of(
        new Favorites.Video(ShareLink.ofId("23456789"),"gone","A","https://example.test/temporary"),
        new Favorites.Video(ShareLink.ofId("34567890"),"kept","B",""),
        new Favorites.Video(ShareLink.ofId("45678901"),"removed","C","")));

    private FavoriteStore store() { return new FavoriteStore(temp.getRoot(),"douyin","a"); }
    private static Favorites api(String... pages) {
        var replies = new ArrayDeque<>(List.of(ME,DIR));
        replies.addAll(List.of(pages));
        return new Favorites("douyin",(url,body) -> replies.remove());
    }

    @Test public void olderVideoOnlyCacheIsRecheckedForAlbums() throws Exception {
        store().write(prior);
        var path=temp.getRoot().toPath().resolve("favorites-douyin-a/list-.json");
        var data=new org.json.JSONObject(java.nio.file.Files.readString(path));
        data.remove("includesPhotos");
        java.nio.file.Files.writeString(path,data.toString());
        var legacy=store().read("");
        assertTrue(legacy.pending());
        assertEquals(3,legacy.videos().size());
        var result=api("""
            {"status_code":0,"aweme_list":[{"aweme_id":"12345678","aweme_type":68,
             "image_post_info":{"images":[{"url_list":["https://p.douyinpic.com/1"]}]}},
             {"aweme_id":"22345678","aweme_type":68,"status":{"is_delete":1}},
             {"aweme_id":"33345678","article_info":{}}],"has_more":0}
            """).synchronize("",legacy,false,s -> {});
        assertEquals(1,result.videos().size());
        assertEquals("https://p.douyinpic.com/1",result.videos().get(0).cover());
        store().write(result);
        var restored=store().read("");
        assertFalse(restored.pending());
        assertTrue(restored.videos().get(0).photo());
        assertEquals("https://www.douyin.com/note/12345678",restored.videos().get(0).link().url());
    }

    @Test public void coldReadAndLogoutIsolation() throws Exception {
        var cache=store();
        cache.write(prior);
        assertEquals(3,store().read("").videos().size());
        assertEquals("",store().read("").videos().get(0).cover());
        assertNull(new FavoriteStore(temp.getRoot(),"douyin","b").read(""));
        assertNull(new FavoriteStore(temp.getRoot(),"bili","a").read(""));
        cache.saveThumbnail("12345678",new byte[]{1,2,3});
        assertEquals(3,store().thumbnail("12345678").length());
        cache.retire();
        cache.erase();
        cache.write(prior);
        assertNull(store().read(""));
        assertFalse(store().thumbnail("12345678").exists());
    }
    @Test public void clearingCacheIsolatesLateImagesAndKeepsNewGenerationAndDownloads() throws Exception {
        var old = store();
        old.write(prior);
        old.saveThumbnail("23456789",new byte[]{1});
        var root = temp.getRoot();
        var download = temp.newFile("saved.mp4");
        var next = new FavoriteStore(root,"douyin","next");
        old.retire();
        assertFalse(old.active());
        next.saveThumbnail("23456789",new byte[]{2});
        assertTrue(old.erase());
        old.saveThumbnail("23456789",new byte[]{3});
        old.write(prior);
        assertNull(store().read(""));
        assertFalse(store().thumbnail("23456789").exists());
        assertArrayEquals(new byte[]{2},java.nio.file.Files.readAllBytes(next.thumbnail("23456789").toPath()));
        assertTrue(download.exists());
    }

    @Test public void preserveTailUntilValidatedAndDropUnfavoritedAndUnavailable() throws Exception {
        var cache=store();
        cache.write(prior);
        var result=api(HEAD,TAIL).synchronize("",front -> {
            var interim=Favorites.mergeFirst(prior.videos(),front.videos());
            assertEquals(4,interim.size());
            assertEquals("new",interim.get(0).title());
        });
        cache.write(result);
        assertEquals(List.of("new","kept"),store().read("").videos().stream().map(Favorites.Video::title).toList());
    }
    @Test public void interruptedRefreshPreservesLastCompleteResultAndValidEmptyClearsIt() throws Exception {
        var cache=store();
        cache.write(prior);
        assertThrows(IOException.class,() -> cache.write(api(HEAD,"{\"status_code\":1}").synchronize("",front -> {})));
        assertEquals(3,store().read("").videos().size());
        cache.write(api("{\"status_code\":0,\"has_more\":0,\"list\":[]}").synchronize("",front -> {}));
        assertTrue(store().read("").videos().isEmpty());
    }

    private static String page(int cursor,int... ids) {
        StringJoiner rows = new StringJoiner(",");
        for (int id : ids) rows.add("{\"aweme_id\":\"1000000"+id+"\"}");
        return "{\"status_code\":0,\"list\":["+rows+"],\"has_more\":"+(cursor==0?0:1)+",\"cursor\":"+cursor+"}";
    }

    @Test public void cachedOpenChecksHeadAndOneOlderPageThenResumesAfterRestart() throws Exception {
        var cache = store();
        var first = api(page(2,1,2),page(3,3,4),page(4,5,6),page(0,7,8)).synchronize("",f -> {});
        cache.write(first);
        var next = api(page(2,9,1),page(3,2,3)).synchronize("",cache.read(""),f -> {});
        cache.write(next);
        assertEquals("3",store().read("").next());
        assertEquals(List.of("10000009","10000001","10000002","10000003","10000004","10000005","10000006","10000007","10000008"),
                next.videos().stream().map(v -> v.link().videoId()).toList());
        var resumed = api(page(2,9,1),page(0,4,5,6,7,8)).synchronize("",store().read(""),f -> {});
        assertEquals(9,resumed.videos().size());
        assertNull(resumed.next());
    }

    private static Favorites.Video video(int n) {
        return new Favorites.Video(ShareLink.ofId("1000000"+n),"item "+n,"","");
    }
    private static Favorites grouped(String... pages) {
        var replies = new ArrayDeque<>(List.of(ME,
            "{\"status_code\":0,\"collects_list\":[{\"collects_id\":77,\"collects_name\":\"group\"}],\"has_more\":0}"));
        replies.addAll(List.of(pages));
        return new Favorites("douyin",(url,body) -> replies.remove());
    }

    @Test public void onlyUnknownPrefixAheadOfFirstGlobalMatchIsRecent() {
        var old = new FavoriteStore.Snapshot(prior.folders(),0,List.of(video(2),video(4)),null,"",1,Set.of("10000001"));
        assertEquals(List.of(video(5)),Favorites.additions(old,List.of(video(1),video(4),video(5),video(2),video(3))));
        assertTrue(Favorites.additions(null,List.of(video(5))).isEmpty());
        assertTrue(Favorites.additions(old,List.of(video(5),video(4))).isEmpty());
    }

    @Test public void globalOmissionConfirmedByFolderAndReturnAfterRestart() throws Exception {
        var original=grouped(page(0,1,2,3),page(0,2)).synchronize("",f -> {});
        var current=grouped(page(0,1),page(0,2,4)).synchronize("",original,f -> {});
        assertEquals(List.of("10000001","10000002","10000004"),current.videos().stream().map(v -> v.link().videoId()).toList());
        store().write(current);
        var restored=store().read("");
        assertEquals(1,restored.ordered());
        assertEquals(Set.of("10000003"),restored.past());
        assertEquals(List.of(video(5)),Favorites.additions(restored,List.of(video(3),video(5),video(1))));
    }

    @Test public void unexpectedEmptyAndBrokenFolderDoNotReplaceArchive() throws Exception {
        var cache = store();
        var old=grouped(page(0,1,2),page(0,2)).synchronize("",f -> {});
        cache.write(old);
        assertThrows(IOException.class,() -> cache.write(grouped(page(0)).synchronize("",old,f -> {})));
        assertThrows(IOException.class,() -> cache.write(api(page(0,1)).synchronize("",old,f -> {})));
        assertThrows(IOException.class,() -> cache.write(grouped(page(0,1),"{\"status_code\":1}").synchronize("",old,f -> {})));
        assertThrows(IOException.class,() -> cache.write(grouped("{\"status_code\":0,\"list\":[{}],\"has_more\":0}").synchronize("",old,f -> {})));
        assertEquals(2,store().read("").videos().size());
    }

    @Test public void missingFromProbeNeedsCompleteReadBeforeRemoval() throws Exception {
        var old=api(page(0,1,2,3,4)).synchronize("",f -> {});
        var result=api(page(2,1,2),page(0,4),page(0,3,4)).synchronize("",old,f -> {});
        assertEquals(4,result.videos().size());
        assertTrue(result.past().isEmpty());
    }

    private static String batch(int offset,int total) {
        int end = Math.min(total,offset+18);
        return page(end==total ? 0 : end,java.util.stream.IntStream.range(offset,end).toArray());
    }

    private static void checkpoint(FavoriteStore store,FavoriteStore.Snapshot snapshot) {
        assertTrue(snapshot.pending());
        store.checkpoint(snapshot);
        try { store.write(snapshot); }
        catch (IOException error) { throw new AssertionError(error); }
    }

    @Test public void interruptedLargeImportResumesFromDiskAndPublishesBeforeFolderFailure() throws Exception {
        var store = store();
        List<Integer> sizes = new ArrayList<>();
        assertThrows(IOException.class,() -> grouped(batch(0,634),batch(18,634),batch(36,634),"{\"status_code\":1}")
                .synchronize("",s -> {
                    checkpoint(store,s);
                    sizes.add(s.videos().size());
                }));
        assertEquals(List.of(18,36,54),sizes);
        var boot=store();
        var saved=boot.read("");
        assertEquals("54",saved.resume());
        assertEquals(54,saved.videos().size());
        var offsets = new ArrayList<Integer>();
        var reader = new Favorites("douyin",(url,body) -> {
            if(url.contains("profile/self")) return ME;
            if(url.contains("collects/list")) return "{\"status_code\":0,\"collects_list\":[{\"collects_id\":77,\"collects_name\":\"group\"}],\"has_more\":0}";
            if(url.contains("collects/video")) throw new IOException("group unavailable");
            int offset=Integer.parseInt(body.split("&")[0].substring(7));
            offsets.add(offset);
            return batch(offset,634);
        });
        assertThrows(IOException.class,() -> reader.synchronize("",saved,s -> checkpoint(boot,s)));
        assertEquals(List.of(0,54,72),offsets.subList(0,3));
        var restored=store().read("");
        assertEquals(634,restored.videos().size());
        assertEquals("",restored.resume());
        var finished=grouped(batch(0,634),page(0,7)).synchronize("",restored,s -> {});
        assertFalse(finished.pending());
        assertEquals(634,finished.videos().size());
        assertEquals(634,finished.videos().stream().map(v -> v.link().videoId()).distinct().count());
    }

    @Test public void changedHeadDiscardsOldCursorAndDoesNotOverwriteVerifiedSnapshot() throws Exception {
        var cache=store();
        var earlier=new FavoriteStore.Snapshot(prior.folders(),0,List.of(video(1),video(2),video(3),video(4)),
                null,"",4,Set.of(),"4");
        checkpoint(cache,earlier);
        var result=api(page(2,9,1),page(4,2,3),page(0,4,5)).synchronize("",earlier,s -> checkpoint(cache,s));
        cache.write(result);
        checkpoint(cache,earlier);
        assertEquals(List.of("10000009","10000001","10000002","10000003","10000004","10000005"),
                store().read("").videos().stream().map(v -> v.link().videoId()).toList());
    }

    @Test public void expiredResumeCursorRestartsOnceAndKeepsAllRows() throws Exception {
        var pending=new FavoriteStore.Snapshot(prior.folders(),0,List.of(video(1),video(2),video(3),video(4)),
                null,"",4,Set.of(),"4");
        var result=api(page(2,1,2),"{\"status_code\":1}",page(2,1,2),page(4,3,4),page(0,5))
                .synchronize("",pending,s -> {});
        assertEquals(5,result.videos().size());
        assertFalse(result.pending());
    }
}
