package com.douyin.pocket;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

public final class FavoriteCoverPolicyTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void concurrentWorkersShareOneBudgetAcrossFoldersAndProcessRestarts() {
        var saved = new AtomicInteger();
        var policy = new FavoriteCoverPolicy(() -> true,0,n -> { saved.set(n); return true; });
        for (int i=0;i<31;i++) assertTrue(policy.permit(true));
        var resumed = new FavoriteCoverPolicy(() -> true,saved.get(),n -> true);
        assertEquals(19,IntStream.range(0,600).parallel().filter(i -> resumed.permit(true)).count());
        assertTrue(new FavoriteCoverPolicy(() -> true,0,n -> true).permit(true));
    }

    @Test public void queuedWorkChecksNetworkAtDispatchAndRegularSyncNeverBulkLoadsOnMobile() {
        var mobile = new AtomicBoolean();
        var policy = new FavoriteCoverPolicy(mobile::get,49,n -> n==50);
        for (int i=0;i<120;i++) assertTrue(policy.permit(true));
        mobile.set(true);
        assertFalse(policy.permit(false));
        assertTrue(policy.permit(true));
        assertFalse(policy.permit(true));
        mobile.set(false);
        assertTrue(policy.permit(false));
        assertTrue(policy.permit(true));
        mobile.set(true);
        assertFalse(policy.permit(true));
    }

    @Test public void foregroundCoversFollowViewportAtStartMiddleAndEnd() {
        assertEquals(new FavoriteCoverPolicy.Window(0,12),FavoriteCoverPolicy.window(0,8,2,634));
        assertEquals(new FavoriteCoverPolicy.Window(58,72),FavoriteCoverPolicy.window(60,8,2,634));
        assertEquals(new FavoriteCoverPolicy.Window(114,144),FavoriteCoverPolicy.window(120,12,6,634));
        assertEquals(new FavoriteCoverPolicy.Window(624,634),FavoriteCoverPolicy.window(626,8,2,634));
        assertEquals(new FavoriteCoverPolicy.Window(0,0),FavoriteCoverPolicy.window(5,8,2,3));
    }

    @Test public void coldStartNeedsUrlsOnlyForUncachedWorks() throws Exception {
        var store = new FavoriteStore(temp.getRoot(),"douyin","test");
        var rows = IntStream.range(0,70).mapToObj(i -> new Favorites.Video(
                ShareLink.ofId(String.valueOf(10000000+i)),"","","https://example.invalid/preview")).toList();
        var list = new FavoriteStore.Snapshot(List.of(new Favorites.Folder("","All")),0,rows);
        store.write(list);
        assertFalse(store.needsCoverSources(list));
        var cold = new FavoriteStore(temp.getRoot(),"douyin","test");
        for (int i=0;i<50;i++) cold.saveThumbnail(rows.get(i).link().videoId(),new byte[]{1});
        assertTrue(cold.needsCoverSources(cold.read("")));
        for (int i=50;i<70;i++) cold.saveThumbnail(rows.get(i).link().videoId(),new byte[]{1});
        assertFalse(cold.needsCoverSources(cold.read("")));
    }
}
