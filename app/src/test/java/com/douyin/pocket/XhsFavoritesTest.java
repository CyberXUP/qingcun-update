package com.douyin.pocket;

import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import org.json.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class XhsFavoritesTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static final String A = "abcdefabcdef0123456789ab";
    private static final String B = "0123456789abcdef12345678";
    private static final String ROOT = "https://www.xiaohongshu.com/explore/";

    private JSONObject card(String id,boolean video) throws JSONException {
        return new JSONObject().put("url",ROOT+id+"?source=temporary").put("title","周末旅行")
                .put("author","小明").put("video",video).put("cover","https://a.xhscdn.com/preview");
    }
    private JSONObject page(boolean end,JSONObject... cards) throws JSONException {
        return new JSONObject().put("state","list").put("cards",new JSONArray(List.of(cards))).put("end",end);
    }
    private FavoriteStore store(String generation) { return new FavoriteStore(temp.getRoot(),"xhs",generation); }

    @Test public void multiPageCachePreservesTypeAndDropsLinkParameters() throws Exception {
        var pages = new ArrayDeque<>(List.of(page(false,card(A,false)),page(true,card(A,false),card(B,true))));
        var result = XhsFavorites.read(pages::remove,null,first -> assertTrue(first.pending()));
        assertEquals(2,result.videos().size());
        assertTrue(result.videos().get(0).link().url().contains("?source="));
        store("a").write(result);
        var restored = store("a").read("").videos();
        assertEquals(ROOT+A,restored.get(0).link().url());
        assertEquals("xhs:"+A,restored.get(0).link().workKey());
        assertTrue(restored.get(0).photo());
        assertFalse(restored.get(1).photo());
        assertTrue(restored.get(1).matches("小明"));
        String saved = Files.readString(temp.getRoot().toPath().resolve("favorites-xhs-a/list-.json"));
        assertFalse(saved.contains("temporary"));
        assertFalse(saved.contains("xhscdn"));
        assertNull(store("b").read(""));
    }

    @Test public void interruptedRefreshDoesNotRemovePreviousItems() throws Exception {
        var cached = XhsFavorites.read(() -> page(true,card(A,false)),null,s -> fail());
        var cache = store("a");
        cache.write(cached);
        var pages = new ArrayDeque<>(List.of(page(false,card(B,true)),new JSONObject().put("state","error")));
        var displayed = new ArrayList<FavoriteStore.Snapshot>();
        assertThrows(IOException.class,() -> XhsFavorites.read(pages::remove,cached,displayed::add));
        assertEquals(2,displayed.get(0).videos().size());
        cache.write(displayed.get(0));
        assertEquals(A,store("a").read("").videos().get(0).link().videoId());
        var verified = XhsFavorites.read(() -> page(true,card(B,true)),cached,s -> fail());
        assertEquals(1,verified.videos().size());
        assertEquals(B,verified.videos().get(0).link().videoId());
    }

    @Test public void distinguishesEmptyGuestAndIncomplete() throws Exception {
        assertThrows(Favorites.LoginRequired.class,() -> XhsFavorites.read(
                () -> new JSONObject().put("state","guest"),null,s -> fail()));
        assertThrows(IOException.class,() -> XhsFavorites.read(() -> page(true),null,s -> fail()));
        assertTrue(XhsFavorites.read(() -> new JSONObject().put("state","empty"),null,s -> fail()).videos().isEmpty());
        for (var url : List.of("https://www.xiaohongshu.com.other.example/explore/"+A,
                ROOT+"bad","https://www.douyin.com/video/123456789","https://www.xiaohongshu.com/user/profile/"+A))
            assertThrows(IOException.class,() -> XhsFavorites.parse(new JSONObject().put("url",url)));
        assertEquals("",XhsFavorites.parse(card(A,true).put("cover","https://unrelated.example/a")).cover());
    }

    @Test public void countClosesWithoutFooterOnlyAfterLastUniqueCard() throws Exception {
        var pages = new ArrayDeque<>(List.of(
                page(false,card(A,false),card(A,false)).put("total",2).put("bottomKey","first"),
                page(false,card(B,true)).put("total",2)));
        var result = XhsFavorites.read(pages::remove,null,s -> assertTrue(s.pending()));
        assertEquals(2,result.videos().size());
        assertFalse(result.pending());
    }

    @Test public void missingPageDoesNotClearCacheEvenWithAnEarlyFooter() throws Exception {
        var previous = XhsFavorites.read(() -> page(true,card(A,false),card(B,true)),null,s -> fail());
        var pages = new ArrayDeque<>(List.of(page(true,card(A,false)).put("total",2),
                new JSONObject().put("state","error")));
        assertThrows(IOException.class,() -> XhsFavorites.read(pages::remove,previous,s -> {
            assertTrue(s.pending());
            assertEquals(2,s.videos().size());
        }));
    }

    @Test public void onlyFavoriteNotesAutomaticallyIncludeAllPhotos() {
        assertFalse(BatchDownloads.needsAlbumPicker(BatchDownloads.Mode.FAVORITE,4));
        assertArrayEquals(new int[]{0,1,2,3},DownloadService.albumIndexes(null,4));
        for (var m : List.of(BatchDownloads.Mode.MANUAL,BatchDownloads.Mode.BATCH,BatchDownloads.Mode.FLOATING))
            assertTrue(BatchDownloads.needsAlbumPicker(m,4));
    }
}
