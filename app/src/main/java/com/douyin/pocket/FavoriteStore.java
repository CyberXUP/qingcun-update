package com.douyin.pocket;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** One cache directory per local login generation, outside Android backup. No profile or signed URLs on disk. */
final class FavoriteStore {
    // Only the ordered prefix came from the global feed. Folder-only works cannot date a favorite.
    record Snapshot(List<Favorites.Folder> folders,int index,List<Favorites.Video> videos,String next,String anchor,
                    int ordered,Set<String> past,String resume) {
        // null = verified snapshot, "" = feed loaded, group reconciliation pending.
        boolean pending() { return resume != null; }
        Snapshot(List<Favorites.Folder> folders,int index,List<Favorites.Video> videos,String next,String anchor,
                 int ordered,Set<String> past) {
            this(folders,index,videos,next,anchor,ordered,past,null);
        }
        Snapshot(List<Favorites.Folder> folders,int index,List<Favorites.Video> videos) {
            this(folders,index,videos,null,"",videos.size(),Set.of());
        }
        List<Favorites.Video> feed() { return videos.subList(0,ordered); }
        String id() { return folders.isEmpty() ? "" : folders.get(index).id(); }
    }

    private final File dir;
    private final String platform;
    final FavoriteCoverPolicy policy;
    private final Map<String,Snapshot> recent = new LinkedHashMap<>(4,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Snapshot> entry) { return size()>3; }
    };
    private volatile boolean retired;
    // Only a fully verified account scan can exclude an ID by absence.
    private Set<File> members;
    private final Set<File> unavailable = new HashSet<>();
    final java.util.concurrent.locks.ReentrantLock scan = new java.util.concurrent.locks.ReentrantLock();

    FavoriteStore(File root,String platform,String generation) {
        this(root,platform,generation,new FavoriteCoverPolicy(() -> false,0,n -> true));
    }

    FavoriteStore(File root,String platform,String generation,FavoriteCoverPolicy policy) {
        this.policy = policy;
        this.platform = platform;
        dir = new File(root,"favorites-"+platform+"-"+generation);
    }

    private File file(String id) {
        if (!id.matches("[0-9]{0,25}")) throw new IllegalArgumentException();
        return new File(dir,"list-"+id+".json");
    }

    // Bilibili's first actual folder has a numeric ID, even on the very first visit.
    private String preferred(String id) {
        if (!id.isEmpty() || !Favorites.BILI.equals(platform)) return id;
        for (var snapshot : recent.values()) {
            if (!snapshot.folders().isEmpty()) return snapshot.folders().get(0).id();
        }
        return id;
    }

    synchronized Snapshot cached(String id) { return retired ? null : recent.get(preferred(id)); }

    Snapshot read(String id) {
        var hit = cached(id);
        if (hit != null || retired) return hit;
        try {
            if (id.isEmpty() && Favorites.BILI.equals(platform)) {
                File pointer = new File(dir,"first");
                if (pointer.isFile()) {
                    String first = new String(Files.readAllBytes(pointer.toPath()),java.nio.charset.StandardCharsets.US_ASCII);
                    if (first.matches("[0-9]{1,25}")) return read(first);
                }
            }
            var data = new JSONObject(new String(Files.readAllBytes(file(id).toPath()),java.nio.charset.StandardCharsets.UTF_8));
            var folders = new ArrayList<Favorites.Folder>();
            var names = data.getJSONArray("folders");
            for (int i=0;i<names.length();i++) {
                var f = names.getJSONArray(i);
                folders.add(new Favorites.Folder(f.getString(0),f.getString(1)));
            }
            var videos = new ArrayList<Favorites.Video>();
            var rows = data.getJSONArray("videos");
            for (int i=0;i<rows.length();i++) {
                var row = rows.getJSONArray(i);
                String vid = row.getString(0);
                var link = switch (platform) {
                    case Favorites.XHS -> ShareLink.fromUrl("https://www.xiaohongshu.com/explore/"+vid);
                    case Favorites.BILI -> ShareLink.fromUrl("https://www.bilibili.com/video/"+vid);
                    default -> Favorites.douyinLink(vid,row.optBoolean(3,false));
                };
                if (link == null || !vid.equals(link.videoId())) return null;
                videos.add(new Favorites.Video(link,row.getString(1),row.getString(2),"",row.optBoolean(3,false)));
            }
            String cursor = data.optString("cursor","");
            if (!cursor.isEmpty() && !cursor.matches("[0-9]{1,25}")) return null;
            int ordered = data.optInt("ordered",videos.size());
            if (ordered < 0 || ordered > videos.size()) return null;
            var past = new HashSet<String>();
            var prior = data.optJSONArray("past");
            if (prior != null) for (int i=0;i<prior.length();i++) past.add(prior.getString(i));
            String resume = data.has("resume") ? data.getString("resume") : null;
            // Older Douyin snapshots filtered out albums. Keep displaying the old rows but
            // force one complete scan before allowing the two-page check or cursor resume.
            if (Favorites.DOUYIN.equals(platform) && !data.optBoolean("includesPhotos")) {
                resume = "0";
                ordered = 0;
            }
            if (resume != null && !resume.matches("[0-9]{0,25}")) return null;
            var snapshot = new Snapshot(List.copyOf(folders),data.getInt("index"),List.copyOf(videos),
                    cursor.isEmpty() ? null : cursor,data.optString("anchor",""),ordered,Set.copyOf(past),resume);
            if (!id.equals(snapshot.id())) return null;
            synchronized (this) {
                if (retired) return null;
                return recent.computeIfAbsent(id,k -> snapshot);
            }
        } catch (Exception ignored) { return null; }
    }

    // A partial import may grow, but may never replace a verified collection.
    private boolean accepts(Snapshot snapshot) {
        var current = recent.get(snapshot.id());
        return !retired && (!snapshot.pending() || current == null
                || current.pending() && current.videos().size() <= snapshot.videos().size());
    }

    synchronized void checkpoint(Snapshot snapshot) {
        if (!snapshot.pending()) throw new IllegalArgumentException();
        if (accepts(snapshot)) recent.put(snapshot.id(),snapshot);
    }

    void write(Snapshot snapshot) throws IOException {
        if (retired) return;
        String id = snapshot.id();
        var folders = new JSONArray();
        for (var f : snapshot.folders()) folders.put(new JSONArray().put(f.id()).put(f.name()));
        var videos = new JSONArray();
        for (var v : snapshot.videos()) {
            var row = new JSONArray().put(v.link().videoId()).put(v.title()).put(v.author());
            if (v.photo()) row.put(true);
            videos.put(row);
        }
        String json;
        try {
            json = new JSONObject().put("folders",folders).put("index",snapshot.index()).put("videos",videos).put("includesPhotos",true)
                    .put("ordered",snapshot.ordered()).put("past",new JSONArray(snapshot.past()))
                    .put("resume",snapshot.resume()).put("cursor",snapshot.next()).put("anchor",snapshot.anchor()).toString();
        } catch (org.json.JSONException e) { throw new IOException(e); }
        if (retired || Thread.currentThread().isInterrupted()) return;
        Files.createDirectories(dir.toPath());
        var temp = Files.createTempFile(dir.toPath(),"pending-", ".tmp");
        try {
            Files.write(temp,json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            synchronized (this) {
                if (!accepts(snapshot) || Thread.currentThread().isInterrupted()) return;
                Files.move(temp,file(id).toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                recent.put(id,snapshot);
            }
            if (Favorites.BILI.equals(platform) && snapshot.index()==0) {
                Files.write(new File(dir,"first").toPath(),id.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            }
            if (snapshot.pending()) return;
            Set<String> keep = new HashSet<>();
            for (var f : snapshot.folders()) keep.add(f.id());
            keep.add(id);
            synchronized (this) { recent.keySet().retainAll(keep); }
            var files = dir.listFiles((parent,name) -> name.startsWith("list-"));
            if (files != null) for (var f : files) {
                String name = f.getName();
                if (name.matches("list-[0-9]*\\.json") && !keep.contains(name.substring(5,name.length()-5))) f.delete();
            }
        } finally { Files.deleteIfExists(temp); }
    }

    boolean active() { return !retired; }

    // Disk snapshots deliberately omit short-lived platform URLs. A two-page probe
    // cannot restore URLs for uncached works deeper in the selected folder.
    boolean needsCoverSources(Snapshot snapshot) {
        if (snapshot == null) return false;
        for (var v : snapshot.videos()) {
            if (retired || Thread.currentThread().isInterrupted()) return false;
            if (!v.cover().isBlank()) continue;
            var file = thumbnail(v.link().videoId());
            if (allows(file) && existing(file).length()==0) return true;
        }
        return false;
    }

    // Keep small previews for cold starts, never the signed source URL.
    File thumbnail(String videoId) {
        if (retired || !videoId.matches("[a-zA-Z0-9]{1,25}")) return null;
        return new File(dir,"thumb-"+videoId+".webp");
    }

    // Only called by workers. Existing JPEG previews remain readable without a redownload.
    private File legacy(File file) {
        return new File(dir,file.getName().replace(".webp",".jpg"));
    }

    File existing(File file) {
        return file.length()>0 ? file : legacy(file);
    }

    void saveThumbnail(String videoId,byte[] bytes) throws IOException {
        var target = thumbnail(videoId);
        if (!allows(target) || bytes.length == 0 || bytes.length > 256*1024) return;
        Files.createDirectories(dir.toPath());
        var temp = Files.createTempFile(dir.toPath(),"thumb-", ".tmp");
        try {
            Files.write(temp,bytes);
            synchronized (this) {
                if (allows(target)) Files.move(temp,target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temp); }
    }

    synchronized boolean allows(File file) {
        return !retired && file != null && !unavailable.contains(file) && (members == null || members.contains(file));
    }

    // Only fresh platform data may bring a removed work back, never a cached view binding.
    synchronized void observe(File file) {
        if (retired || file == null) return;
        unavailable.remove(file);
        if (members != null) members.add(file);
    }

    // Also gates queued, decoded and in-flight images. Never infer deletion from an
    // incomplete folder, an expired URL, a failed request or an incremental probe.
    void reconcile(Set<File> live,Set<String> invalid,boolean complete,java.util.function.Consumer<File> evict) {
        if (retired || Thread.currentThread().isInterrupted()) return;
        Set<File> gone = new HashSet<>();
        synchronized (this) {
            if (retired || Thread.currentThread().isInterrupted()) return;
            if (complete) {
                members = new HashSet<>(live);
                unavailable.clear();
            }
            for (String id : invalid) {
                File file = thumbnail(id);
                if (file != null && !live.contains(file)) {
                    unavailable.add(file);
                    gone.add(file);
                }
            }
        }
        // Set the admission rule before listing files so late writes cannot slip through.
        if (complete) {
            File[] files = dir.listFiles((d,n) -> n.startsWith("thumb-") && (n.endsWith(".jpg") || n.endsWith(".webp")));
            if (files != null) for (var file : files) {
                var key = new File(dir,file.getName().replace(".jpg",".webp"));
                if (!live.contains(key)) gone.add(key);
            }
        }
        for (var file : gone) {
            if (retired) return;
            evict.accept(file);
            file.delete();
            legacy(file).delete();
        }
    }

    synchronized void retire() { retired = true; recent.clear(); }
    boolean erase() {
        File[] files = dir.listFiles();
        if (files != null) for (File file : files) file.delete();
        return dir.delete() || !dir.exists();
    }
}
