package com.douyin.pocket;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** One login import per account generation. UI listeners can come and go independently. */
final class FavoriteImport {
    private static final ExecutorService READERS = Executors.newFixedThreadPool(2);
    private final PocketApp app;
    private final FavoriteStore store;
    private final FavoriteSource source;
    private final List<Consumer<FavoriteStore.Snapshot>> listeners = new ArrayList<>();
    private final Set<String> ready = new HashSet<>();
    private final Future<?> task;
    private boolean closed;

    FavoriteImport(PocketApp app,String platform,FavoriteStore store,Runnable ended) {
        this.app = app;
        this.store = store;
        String wanted = app.prefs().getString("favorites_folder_"+platform,"");
        source = new FavoriteSource(app,platform);
        attach(app.favoriteHost());
        task = READERS.submit(() -> {
            try {
                var drained = source.importAll(store,wanted,page -> app.main.post(() -> publish(page)));
                if (source.persisted) drained.thenAccept(ok -> {
                    if (ok) app.main.post(() -> {
                        if (store.active()) app.prefs().edit().putBoolean(LoginSessions.importedKey(platform),true).apply();
                    });
                });
            } catch (Exception ignored) {
                // Keep verified snapshots. An unfinished import is retried on a later launch.
            } finally {
                app.main.post(() -> {
                    if (closed) return;
                    ended.run();
                    source.close();
                    closed = true;
                    for (var listener : List.copyOf(listeners)) listener.accept(null);
                    listeners.clear();
                });
            }
        });
    }

    void attach(android.app.Activity host) {
        if (!closed) source.attach(host);
    }

    private void publish(FavoriteStore.Snapshot page) {
        if (closed || !store.active()) return;
        if (!page.pending()) ready.add(page.id());
        for (var listener : List.copyOf(listeners)) listener.accept(page);
    }

    // The grid can open midway through a scan. Replay the cached result if its folder
    // was already completed, or stream newly published pages until that folder is ready.
    Runnable listen(String wanted,Consumer<FavoriteStore.Snapshot> listener) {
        var cached = store.cached(wanted);
        if (cached != null && ready.contains(cached.id())) {
            listener.accept(cached);
            return () -> {};
        }
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    void cancel() {
        if (closed) return;
        closed = true;
        task.cancel(true);
        source.close();
        listeners.clear();
    }
}
