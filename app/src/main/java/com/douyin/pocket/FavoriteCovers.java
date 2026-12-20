package com.douyin.pocket;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local reads never queue behind a slow CDN. File paths include platform and login generation. */
final class FavoriteCovers {
    private FavoriteCovers() {}

    private static final ExecutorService LOCAL = Executors.newFixedThreadPool(2);
    private static final ExecutorService VISIBLE = Executors.newFixedThreadPool(2);
    // Background imports never consume the slots reserved for visible tiles.
    private static final ExecutorService BULK = Executors.newFixedThreadPool(2);
    // Keep only a few recent batches if the user scrolls faster than the network.
    private static final ExecutorService AHEAD = new java.util.concurrent.ThreadPoolExecutor(
            1,1,0L,java.util.concurrent.TimeUnit.MILLISECONDS,new java.util.concurrent.ArrayBlockingQueue<>(6),
            new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
    private static final LruCache<File,Bitmap> MEMORY = new LruCache<>(16 * 1024 * 1024) {
        @Override protected int sizeOf(File key,Bitmap image) { return image.getByteCount(); }
    };
    private static final ConcurrentHashMap<File,CompletableFuture<Bitmap>> downloads = new ConcurrentHashMap<>();

    static void clearMemory() { MEMORY.evictAll(); }

    // Use the drawer animation to prepare the last folder, without any network traffic.
    static void prepareLastFolder(PocketApp app) {
        String platform = FavoriteLibrary.lastPlatform(app);
        if (app.sessions.clearing(platform)) return;
        String folder = app.prefs().getString("favorites_folder_"+platform,"");
        var store = app.sessions.favorites(platform);
        LOCAL.execute(() -> {
            var snapshot = store.read(folder);
            if (snapshot != null) warm(store,snapshot.videos(),24);
        });
    }

    // The folder reader calls this before posting a disk snapshot to the grid.
    static void warm(FavoriteStore store,List<Favorites.Video> videos,int count) {
        for (int i=0;i<Math.min(count,videos.size());i++) {
            if (Thread.currentThread().isInterrupted() || !store.active()) return;
            var file = store.thumbnail(videos.get(i).link().videoId());
            if (file != null) local(store,file);
        }
    }

    private static void remember(FavoriteStore store,File file,Bitmap image) {
        synchronized (store) {
            if (store.allows(file)) MEMORY.put(file,image);
        }
    }

    private static Bitmap local(FavoriteStore store,File file) {
        if (!store.allows(file)) return null;
        Bitmap hit = MEMORY.get(file);
        if (hit != null) return hit;
        var source = store.existing(file);
        if (!source.isFile()) return null;
        Bitmap image = BitmapFactory.decodeFile(source.getPath());
        if (image != null) remember(store,file,image);
        return image;
    }

    // One import carries only references to outstanding work. Two drainers handle any
    // collection size, with no per-image executor backlog and no discarded tail pages.
    static final class Batch {
        private final FavoriteStore store;
        private final LinkedHashMap<File,Favorites.Video> pending = new LinkedHashMap<>();
        private final Set<File> live = new HashSet<>(), requested = new HashSet<>();
        private final CompletableFuture<Boolean> drained = new CompletableFuture<>();
        private int workers;
        private boolean finished, failed;

        private final boolean initialImport;

        Batch(FavoriteStore store,boolean initialImport) {
            this.store = store;
            this.initialImport = initialImport;
        }

        void add(List<Favorites.Video> page) {
            for (var video : page) {
                if (!store.active() || Thread.currentThread().isInterrupted()) return;
                var file = store.thumbnail(video.link().videoId());
                if (file == null) continue;
                if (live.add(file)) store.observe(file);
                if (video.cover().isBlank() || !requested.add(file) || store.existing(file).length()>0) continue;
                synchronized (this) {
                    pending.put(file,video);
                    if (workers<2) {
                        workers++;
                        BULK.execute(this::drain);
                    }
                }
            }
        }

        private void drain() {
            while (true) {
                File file;
                Favorites.Video video;
                synchronized (this) {
                    if (!store.active()) pending.clear();
                    if (pending.isEmpty()) {
                        workers--;
                        checkDone();
                        return;
                    }
                    file = pending.keySet().iterator().next();
                    video = pending.remove(file);
                }
                if (!store.allows(file) || store.existing(file).length()>0) continue;
                try {
                    var request = fetch(store,file,video,this);
                    if (request == null) continue;
                    request.join();
                } catch (RuntimeException ignored) {
                    // One malformed cover must not strand the rest of the queue.
                }
                if (store.allows(file) && store.existing(file).length()==0) synchronized (this) { failed = true; }
            }
        }

        void reconcile(Set<String> invalid,boolean complete) {
            store.reconcile(live,invalid,complete,MEMORY::remove);
        }

        synchronized CompletableFuture<Boolean> finish() {
            finished = true;
            checkDone();
            return drained;
        }

        private void checkDone() {
            if (finished && workers==0) drained.complete(store.active() && !failed);
        }
    }

    // Limit speculative traffic to the leading rows and a small window ahead of scrolling.
    // Register a download only when the worker starts it so on-screen items can jump the queue.
    static final class Viewport {
        private volatile int revision;

        void cancel() { revision++; }

        void update(FavoriteStore store,List<Favorites.Video> videos,int first,int count,int columns) {
            int token = ++revision;
            var window = FavoriteCoverPolicy.window(first,count,columns,videos.size());
            if (window.end()==0) return;
            int after = Math.min(window.end(),first+count);
            var nearby = new java.util.ArrayList<>(videos.subList(after,window.end()));
            nearby.addAll(videos.subList(window.start(),first));
            prefetch(store,nearby,() -> token==revision);
        }
    }

    static void prefetch(FavoriteStore store,List<Favorites.Video> videos,java.util.function.BooleanSupplier current) {
        if (!store.active() || videos.stream().allMatch(v -> v.cover().isBlank())) return;
        var batch = List.copyOf(videos);
        AHEAD.execute(() -> {
            for (var video : batch) {
                if (!store.active() || !current.getAsBoolean()) return;
                if (video.cover().isBlank()) continue;
                File file = store.thumbnail(video.link().videoId());
                if (store.allows(file) && !store.existing(file).isFile() && MEMORY.get(file)==null) fetch(store,file,video);
            }
        });
    }

    private static final class Request {
        volatile boolean cancelled;
    }

    interface Loading {
        void begin(boolean sameWork);
        void finish(boolean reveal);
    }

    static void bind(ImageView cover,ImageView placeholder,Favorites.Video video,FavoriteStore store,
                     boolean keepImage,Loading loading) {
        if (cover.getTag() instanceof Request old) old.cancelled = true;
        var request = new Request();
        cover.setTag(request);
        placeholder.setImageDrawable(null);
        if (!keepImage) cover.setImageDrawable(null);
        File file = store.thumbnail(video.link().videoId());
        if (!store.allows(file)) {
            loading.finish(false);
            return;
        }
        var hit = MEMORY.get(file);
        if (hit != null) {
            cover.setImageBitmap(hit);
            loading.finish(keepImage);
            return;
        }
        if (keepImage && cover.getDrawable()!=null) {
            loading.finish(true);
            return;
        }
        loading.begin(keepImage);
        var overlay = new WeakReference<>(loading);
        var target = new WeakReference<>(cover);
        var fallback = new WeakReference<>(placeholder);
        LOCAL.execute(() -> {
            if (request.cancelled || !store.active()) return;
            var image = local(store,file);
            if (image != null) {
                deliver(store,request,target,fallback,overlay,video,image);
            } else if (!video.cover().isBlank()) {
                VISIBLE.execute(() -> {
                    if (request.cancelled || !store.active() || target.get()==null) return;
                    fetch(store,file,video).thenAccept(result ->
                            deliver(store,request,target,fallback,overlay,video,result));
                });
            }
            // A disk-only snapshot intentionally has no signed URLs. Wait for sync to supply
            // a source before deciding that a missing local preview is broken.
        });
    }

    private static void deliver(FavoriteStore store,Object request,WeakReference<ImageView> target,
                                WeakReference<ImageView> fallback,WeakReference<Loading> overlay,
                                Favorites.Video video,Bitmap image) {
        var view = target.get();
        if (view == null) return;
        view.post(() -> {
            if (view.getTag()!=request) return;
            var loading = overlay.get();
            if (!store.allows(store.thumbnail(video.link().videoId()))) {
                if (loading != null) loading.finish(false);
                return;
            }
            if (image == null) {
                var icon = fallback.get();
                if (icon != null && view.getDrawable()==null)
                    icon.setImageResource(video.photo() ? R.drawable.ic_broken_image : R.drawable.ic_broken_video);
            } else {
                view.setImageBitmap(image);
            }
            if (loading != null) loading.finish(true);
        });
    }

    private static CompletableFuture<Bitmap> fetch(FavoriteStore store,File file,Favorites.Video video) {
        return fetch(store,file,video,null);
    }

    private static CompletableFuture<Bitmap> fetch(FavoriteStore store,File file,Favorites.Video video,Batch background) {
        // Decide before registering a request. A skipped bulk request must never
        // deliver a broken icon to a concurrent, permitted on-screen request.
        var pending = new CompletableFuture<Bitmap>();
        var registered = downloads.computeIfAbsent(file,key -> {
            if (background != null && !store.policy.permit(background.initialImport)) return null;
            return pending;
        });
        if (registered != pending) return registered;
        Bitmap thumb = null;
        try {
            if (!store.allows(file)) return pending;
            thumb = local(store,file);
            if (thumb != null && store.existing(file).length()>0) return pending;
            var image = thumb != null ? thumb : PreviewImages.cover(video);
            if (image == null || !store.allows(file)) return pending;
            float scale = Math.min(1f,240f/Math.max(image.getWidth(),image.getHeight()));
            thumb = Bitmap.createScaledBitmap(image,Math.max(1,Math.round(image.getWidth()*scale)),
                    Math.max(1,Math.round(image.getHeight()*scale)),true);
            remember(store,file,thumb);
            var bytes = new ByteArrayOutputStream();
            // The lossless WebP quality parameter controls encoding effort, not fidelity.
            if (thumb.compress(Bitmap.CompressFormat.WEBP_LOSSLESS,65,bytes))
                store.saveThumbnail(video.link().videoId(),bytes.toByteArray());
        } catch (IOException | IllegalArgumentException ignored) {
            // A disk write failure should not hide an already decoded cover.
        } finally {
            pending.complete(store.allows(file) ? thumb : null);
            downloads.remove(file,pending);
        }
        return pending;
    }
}
