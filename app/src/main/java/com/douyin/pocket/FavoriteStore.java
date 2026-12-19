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
    private final Map<String,Snapshot> recent = new LinkedHashMap<>(4,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Snapshot> entry) { return size()>3; }
    };
    private volatile boolean retired;

    FavoriteStore(File root,String platform,String generation) {
        this.platform = platform;
        dir = new File(root,"favorites-"+platform+"-"+generation);
    }

    private File file(String id) {
        if (!id.matches("[0-9]{0,25}")) throw new IllegalArgumentException();
        return new File(dir,"list-"+id+".json");
    }

    synchronized Snapshot cached(String id) { return retired ? null : recent.get(id); }

    Snapshot read(String id) {
        var hit = cached(id);
        if (hit != null || retired) return hit;
        try {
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
            if (snapshot.pending()) return;
            trimThumbnails();
            Set<String> keep = new HashSet<>();
            for (var f : snapshot.folders()) keep.add(f.id());
            keep.add(id);
            synchronized (this) { recent.keySet().retainAll(keep); }
            var files = dir.listFiles();
            if (files != null) for (var f : files) {
                String name = f.getName();
                if (name.matches("list-[0-9]*\\.json") && !keep.contains(name.substring(5,name.length()-5))) f.delete();
            }
        } finally { Files.deleteIfExists(temp); }
    }

    // Keep small previews for cold starts, never the signed source URL.
    File thumbnail(String videoId) {
        if (retired || !videoId.matches("[a-zA-Z0-9]{1,25}")) return null;
        return new File(dir,"thumb-"+videoId+".jpg");
    }

    void saveThumbnail(String videoId,byte[] bytes) throws IOException {
        var target = thumbnail(videoId);
        if (target == null || bytes.length == 0 || bytes.length > 96*1024) return;
        Files.createDirectories(dir.toPath());
        var temp = Files.createTempFile(dir.toPath(),"thumb-", ".tmp");
        try {
            Files.write(temp,bytes);
            if (!retired) Files.move(temp,target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }

    private void trimThumbnails() {
        File[] thumbnails = dir.listFiles((parent,name) -> name.startsWith("thumb-") && name.endsWith(".jpg"));
        if (thumbnails == null || thumbnails.length<=480) return;
        Arrays.sort(thumbnails,Comparator.comparingLong(File::lastModified));
        for (int i=0;i<thumbnails.length-400;i++) thumbnails[i].delete();
    }

    synchronized void retire() { retired = true; recent.clear(); }
    void erase() {
        File[] files = dir.listFiles();
        if (files != null) for (File file : files) file.delete();
        dir.delete();
    }
}
