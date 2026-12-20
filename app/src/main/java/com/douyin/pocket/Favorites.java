package com.douyin.pocket;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** Account-scoped, read-only favorites. Never persist account identifiers or cover URLs. */
final class Favorites {
    static final String BILI = "bili", DOUYIN = "douyin", XHS = "xhs";
    static final List<String> PLATFORMS = List.of(DOUYIN,BILI,XHS);
    static final String API = "https://api.bilibili.com/x/v3/fav/";
    static final String WEB = "/aweme/v1/web/";
    private static final String QUERY = "device_platform=webapp&aid=6383&channel=channel_pc_web"
            + "&update_version_code=170400&cookie_enabled=true&platform=PC";
    private static final String VERSION = "&version_code=290100&version_name=29.1.0";

    record Folder(String id, String name) {}
    record Video(ShareLink link, String title, String author, String cover,boolean photo) {
        Video(ShareLink link,String title,String author,String cover) { this(link,title,author,cover,false); }
        String thumbnailUrl() {
            // Apply Bilibili's resize only to bare CDN paths, never to signed or pre-sized URLs.
            if (BILI.equals(link.platform()) && cover.matches("(?i)https://[a-z0-9.-]+[.]hdslb[.]com/[^?@#]+[.](jpg|jpeg|png|webp)"))
                return cover+"@240w_240h.webp";
            return cover;
        }
        boolean matches(String q) {
            return q.isEmpty() || (title + " " + author).toLowerCase(java.util.Locale.ROOT).contains(q);
        }
    }
    record Page(List<Video> videos, String next) {}
    static final class LoginRequired extends IOException {
        LoginRequired() { super("登录后即可同步收藏夹"); }
    }
    interface Reader {
        // Null body denotes GET. The only POST is Douyin's read-only listcollection endpoint.
        String fetch(String url, String body) throws Exception;
    }

    private final boolean bili;
    private final Reader reader;
    private final Consumer<List<Video>> covers;
    private final Consumer<FavoriteStore.Snapshot> groupReady;
    final Set<String> unavailable = new LinkedHashSet<>();
    boolean completeAccount;

    Favorites(String platform, Reader reader) {
        this(platform,reader,page -> {},group -> {});
    }

    Favorites(String platform,Reader reader,Consumer<List<Video>> covers,
              Consumer<FavoriteStore.Snapshot> groupReady) {
        this.covers = covers;
        this.groupReady = groupReady;
        if (!BILI.equals(platform) && !DOUYIN.equals(platform)) throw new IllegalArgumentException();
        bili = BILI.equals(platform);
        this.reader = reader;
    }

    private static IOException invalid() { return new IOException("收藏列表不完整，请重新同步"); }

    private JSONObject read(String url, String body) throws Exception {
        JSONObject root = new JSONObject(reader.fetch(url, body));
        int code = root.optInt(bili ? "code" : "status_code", Integer.MIN_VALUE);
        String message = root.optString(bili ? "message" : "status_msg");
        if (code == -101 || code == 2483 || message.contains("未登录") || message.contains("请先登录"))
            throw new LoginRequired();
        if (code != 0) throw new IOException("平台暂时无法读取收藏，请稍后重试或登录验证");
        if (!bili) return root;
        JSONObject data = root.optJSONObject("data");
        if (data == null) throw invalid();
        return data;
    }

    private static String id(JSONObject item, String key) throws IOException {
        String value = item == null ? "" : item.optString(key, "");
        if (!value.matches("[1-9][0-9]{0,24}")) throw invalid();
        return value;
    }

    private static JSONArray list(JSONObject data, String... keys) throws IOException {
        boolean empty = false;
        for (String key : keys) {
            JSONArray rows = data.optJSONArray(key);
            if (rows != null) return rows;
            if (data.has(key) && data.isNull(key)) empty = true;
        }
        if (empty) return new JSONArray();
        throw invalid();
    }

    private static String next(JSONObject data, boolean bili, String page) throws IOException {
        String more = data.optString("has_more", "");
        if (more.equals("false") || more.equals("0")) return null;
        if (!more.equals("true") && !more.equals("1")) throw invalid();
        String value = bili ? Integer.toString(Integer.parseInt(page) + 1) : data.optString("cursor", "");
        if (!value.matches("[0-9]{1,25}") || value.equals(page)) throw invalid();
        return value;
    }

    List<Folder> folders() throws Exception {
        var result = new LinkedHashMap<String, Folder>();
        if (bili) {
            JSONObject account = read("https://api.bilibili.com/x/web-interface/nav", null);
            if (!account.optBoolean("isLogin")) throw new LoginRequired();
            String uid = id(account, "mid");
            JSONObject data = read(API + "folder/created/list-all?up_mid=" + uid, null);
            JSONArray rows = list(data, "list");
            if (data.optInt("count", 0) > rows.length()) throw invalid();
            addFolders(result, rows, "id", "title");
        } else {
            JSONObject me = read(WEB + "user/profile/self/?" + QUERY + VERSION, null);
            JSONObject user = me.optJSONObject("user");
            if (user == null || !user.optString("uid").matches("[1-9][0-9]*")) throw new LoginRequired();
            result.put("", new Folder("", "全部收藏"));
            String cursor = "0";
            Set<String> seen = new LinkedHashSet<>();
            do {
                if (!seen.add(cursor) || seen.size() > 50) throw invalid();
                JSONObject data = read(WEB + "collects/list/?" + QUERY
                        + "&version_code=170400&version_name=17.4.0&count=20&cursor=" + cursor, null);
                addFolders(result, list(data, "collects_list"), "collects_id", "collects_name");
                cursor = next(data, false, cursor);
            } while (cursor != null);
        }
        return List.copyOf(result.values());
    }

    private static void addFolders(LinkedHashMap<String, Folder> out, JSONArray rows,
                                   String idKey, String titleKey) throws IOException {
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            String key = id(row, idKey);
            String title = row.optString(titleKey, "").strip();
            if (title.isEmpty()) throw invalid();
            out.putIfAbsent(key, new Folder(key, title));
        }
    }

    private Page page(Folder folder, String cursor) throws Exception {
        if (!folder.id.isEmpty() && !folder.id.matches("[1-9][0-9]{0,24}")) throw invalid();
        JSONObject data;
        JSONArray items;
        if (bili) {
            data = read(API + "resource/list?media_id=" + folder.id + "&pn=" + cursor
                    + "&ps=20&order=mtime&type=0&tid=0&platform=web", null);
            items = list(data, "medias");
        } else if (folder.id.isEmpty()) {
            data = read(WEB + "aweme/listcollection/?" + QUERY + VERSION, "cursor=" + cursor + "&count=18");
            items = list(data, "aweme_list", "list");
        } else {
            data = read(WEB + "collects/video/list/?" + QUERY + VERSION
                    + "&collects_id=" + folder.id + "&count=20&cursor=" + cursor, null);
            items = list(data, "aweme_list", "collects_video_list", "list");
        }
        var videos = new ArrayList<Video>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject row = items.optJSONObject(i);
            if (row == null) throw invalid();
            Video video = bili ? biliVideo(row) : douyinVideo(row);
            if (video != null) videos.add(video);
        }
        String following = next(data,bili,cursor);
        covers.accept(videos);
        return new Page(videos,following);
    }

    private static String name(JSONObject row, String key) {
        return row == null ? "" : row.optString(key, "").strip();
    }

    private Video biliVideo(JSONObject item) {
        if (item.optInt("type") != 2) return null;
        String vid = name(item, "bvid");
        if (vid.isEmpty()) vid = name(item, "bv_id");
        if (vid.isEmpty() && name(item, "id").matches("[1-9][0-9]*")) vid = "av" + name(item, "id");
        if (!vid.matches("BV[0-9A-Za-z]{10}|av[0-9]{1,20}")) return null;
        String title = name(item, "title");
        if ((item.optInt("attr") & 1) != 0 || title.equals("已失效视频")) {
            unavailable.add(vid);
            return null;
        }
        String cover = name(item, "cover").replaceFirst("^http://", "https://");
        if (cover.startsWith("//")) cover = "https:" + cover;
        return new Video(ShareLink.fromUrl("https://www.bilibili.com/video/" + vid),
                title.isEmpty() ? vid : title, name(item.optJSONObject("upper"), "name"), cover);
    }

    static ShareLink douyinLink(String id,boolean photo) {
        return photo ? ShareLink.fromUrl("https://www.douyin.com/note/" + id) : ShareLink.ofId(id);
    }

    // Choose only supplied static previews. Never rewrite a signed URL or fall back to
    // a dynamic cover, original video frame or the full-size photo download endpoint.
    private static String preview(JSONObject asset) {
        if (asset == null) return "";
        String thumb = previewUrls(asset.optJSONArray("thumb_url_list"));
        if (!thumb.isEmpty()) return thumb;
        return previewUrls(asset.optJSONArray("url_list"));
    }

    private static String previewUrls(JSONArray urls) {
        if (urls == null) return "";
        String best = "";
        int rank = Integer.MAX_VALUE;
        for (int i=0;i<urls.length();i++) {
            String url = urls.optString(i,"");
            if (!url.startsWith("https://") && !url.startsWith("http://")) continue;
            String path = url.split("[?]",2)[0];
            var size = DIMENSIONS.matcher(path);
            int score = 1000;
            if (size.find()) {
                int edge = Math.max(Integer.parseInt(size.group(1)),Integer.parseInt(size.group(2)));
                if (edge > 640) continue;
                score = Math.abs(edge-240);
            }
            if (score < rank) { rank = score; best = url; }
        }
        return best;
    }

    private static final java.util.regex.Pattern DIMENSIONS = java.util.regex.Pattern.compile(
            "(?<![0-9])([0-9]{2,4})[xX:]([0-9]{2,4})(?![0-9])");

    private Video douyinVideo(JSONObject row) throws IOException {
        JSONObject item = row.optJSONObject("aweme_info");
        if (row.has("aweme_info") && row.isNull("aweme_info")) return null;
        if (item == null) item = row;
        String aid = name(item, "aweme_id");
        if (aid.isEmpty()) aid = name(row, "aweme_id");
        if (!aid.matches("[1-9][0-9]{7,24}")) throw invalid();
        if (item.optJSONObject("article_info") != null) return null;
        JSONArray images = MediaParser.albumImages(item);
        boolean photo = images != null || item.optInt("aweme_type") == 68;
        JSONObject status = item.optJSONObject("status");
        if (status != null && (status.optBoolean("is_delete") || status.optInt("is_delete") == 1
                || status.optBoolean("is_prohibited") || status.optInt("is_prohibited") == 1)) {
            unavailable.add(aid);
            return null;
        }
        String cover = "";
        JSONObject video = item.optJSONObject("video");
        if (video != null) {
            for (String key : List.of("thumbnail","small_cover","cover")) {
                cover = preview(video.optJSONObject(key));
                if (!cover.isEmpty()) break;
            }
        }
        if (images != null) {
            var first = images.optJSONObject(0);
            String small = first == null ? "" : preview(first.optJSONObject("thumbnail"));
            if (small.isEmpty() && first != null) small = previewUrls(first.optJSONArray("thumb_url_list"));
            if (!small.isEmpty()) cover = small;
            else if (cover.isEmpty()) cover = preview(first);
        }
        String title = name(item, "desc");
        return new Video(douyinLink(aid,photo), title.isEmpty() ? (photo ? "抖音图文" : "抖音视频 " + aid) : title,
                name(item.optJSONObject("author"), "nickname"), cover,photo);
    }

    FavoriteStore.Snapshot synchronize(String wanted,java.util.function.Consumer<FavoriteStore.Snapshot> first)
            throws Exception {
        return synchronize(wanted,null,first);
    }

    FavoriteStore.Snapshot synchronize(String wanted,FavoriteStore.Snapshot cached,
                                       java.util.function.Consumer<FavoriteStore.Snapshot> first) throws Exception {
        return synchronize(wanted,cached,false,first);
    }

    // Translate manager.split_discoveries: an unknown work can be recent only before
    // the first common global ID. Reappearing and folder-only works are historical.
    static List<Video> additions(FavoriteStore.Snapshot previous,List<Video> head) {
        if (previous == null || previous.ordered()==0) return List.of();
        var anchors = new LinkedHashSet<String>();
        for (var v : previous.feed()) anchors.add(idOf(v));
        var known = new LinkedHashSet<>(previous.past());
        for (var v : previous.videos()) known.add(idOf(v));
        var added = new ArrayList<Video>();
        for (var video : head) {
            if (anchors.contains(idOf(video))) return List.copyOf(added);
            if (known.add(idOf(video))) added.add(video);
        }
        return List.of();
    }

    private static Set<String> missing(List<Video> before,List<Video> after) {
        var ids = new LinkedHashSet<String>();
        for (var v : before) ids.add(idOf(v));
        for (var v : after) ids.remove(idOf(v));
        return ids;
    }

    private static List<Video> finish(Pages pages,Page page) throws Exception {
        var videos = new ArrayList<Video>(page.videos());
        while (page.next()!=null) {
            page = pages.load();
            videos.addAll(page.videos());
        }
        return List.copyOf(videos);
    }

    FavoriteStore.Snapshot synchronize(String wanted,FavoriteStore.Snapshot cached,boolean manual,
                                       java.util.function.Consumer<FavoriteStore.Snapshot> first) throws Exception {
        return synchronize(folders(),wanted,cached,manual,first);
    }

    // Fetch the directory just once. Douyin reconciles its named groups inside the global
    // scan. Bilibili has no equivalent global list, so walk each folder independently.
    void synchronizeAll(FavoriteStore store,String wanted,Consumer<FavoriteStore.Snapshot> first,
                        Consumer<FavoriteStore.Snapshot> done) throws Exception {
        var available = folders();
        if (!bili || available.isEmpty()) {
            done.accept(synchronize(available,"",store.read(""),true,first));
            completeAccount = true;
            return;
        }
        var order = new ArrayList<>(available);
        order.sort(java.util.Comparator.comparing(f -> !f.id().equals(wanted)));
        Exception failed = null;
        for (var folder : order) {
            if (!store.active() || Thread.currentThread().isInterrupted()) throw new InterruptedException();
            try {
                done.accept(synchronize(available,folder.id(),store.read(folder.id()),true,first));
            } catch (LoginRequired | InterruptedException e) {
                throw e;
            } catch (Exception e) {
                // A broken folder must not prevent later folders from being cached.
                failed = e;
            }
        }
        if (failed != null) throw failed;
        completeAccount = true;
    }

    private FavoriteStore.Snapshot synchronize(List<Folder> available,String wanted,FavoriteStore.Snapshot cached,
                                       boolean manual,Consumer<FavoriteStore.Snapshot> first) throws Exception {
        if (cached != null && cached.folders().size() > (bili ? 0 : 1) && available.size() == (bili ? 0 : 1))
            throw invalid();
        if (available.isEmpty()) return new FavoriteStore.Snapshot(available,0,List.of());
        int index = 0;
        for (int i=0;i<available.size();i++) if (available.get(i).id().equals(wanted)) index=i;
        var folder = available.get(index);
        if (cached != null && !cached.id().equals(folder.id())) cached = null;
        boolean global = !bili && folder.id().isEmpty();
        var stream = new Pages(folder);
        Page head = stream.load();
        // A checkpoint is not a baseline for the two-page incremental check.
        boolean verified = cached != null && !cached.pending();
        if (verified && head.next()!=null) {
            var early = additions(cached,head.videos());
            if (!early.isEmpty()) first.accept(new FavoriteStore.Snapshot(available,index,early));
            if (!manual && cached.ordered()>0 && cached.folders().equals(available)) {
                var partial = probe(folder,head,cached);
                if (partial != null) return partial;
            }
        }
        var combined = new LinkedHashMap<String,Video>();
        for (var v : head.videos()) combined.put(idOf(v),v);
        String cursor = head.next();
        if (!manual && cached != null && cached.pending() && cursor != null && sameHead(cached,head)) {
            for (var v : cached.feed()) combined.putIfAbsent(idOf(v),v);
            cursor = cached.resume().isEmpty() ? null : cached.resume();
            stream.cursor = cursor;
            for (var v : combined.values()) stream.ids.add(v.link().workKey());
        }
        boolean resuming = combined.size()>head.videos().size();
        boolean resumingFromCheckpoint = resuming;
        while (cursor != null) {
            if (!verified && (cached == null || combined.size() >= cached.ordered()))
                first.accept(checkpoint(available,index,combined,cursor,combined.size()));
            Page page;
            try {
                page = stream.load();
            } catch (IOException error) {
                if (error instanceof LoginRequired || !resuming || Thread.currentThread().isInterrupted()) throw error;
                // A saved cursor may have expired. Rebuild once without dropping the visible list.
                stream = new Pages(folder);
                page = stream.load();
                combined.clear();
            }
            resuming = false;
            for (var v : page.videos()) combined.putIfAbsent(idOf(v),v);
            cursor = page.next();
        }
        int ordered = combined.size();
        if (global && ordered==0 && cached != null && !cached.videos().isEmpty()
                && !cached.videos().stream().allMatch(v -> unavailable.contains(idOf(v)))) throw invalid();
        if (global && available.size()>1) {
            // Publish the feed before checking groups. A failed group must not hide the feed.
            if (!verified && ordered>0) {
                var visible = new LinkedHashMap<>(combined);
                if (cached != null) for (var v : cached.videos()) visible.putIfAbsent(idOf(v),v);
                first.accept(checkpoint(available,index,visible,"",ordered));
            }
            Exception failed = null;
            for (int i=1;i<available.size();i++) {
                var pages = new Pages(available.get(i));
                int before = combined.size();
                List<Video> members;
                try {
                    members = finish(pages,pages.load());
                } catch (LoginRequired | InterruptedException e) {
                    throw e;
                } catch (Exception e) {
                    failed = e;
                    continue;
                }
                groupReady.accept(new FavoriteStore.Snapshot(available,i,members));
                for (var v : members) combined.putIfAbsent(idOf(v),v);
                if (!verified && combined.size()>before)
                    first.accept(checkpoint(available,index,combined,"",ordered));
            }
            if (failed != null) throw failed;
        }
        completeAccount = !resumingFromCheckpoint && (global || bili && available.size()==1);
        var result = List.copyOf(combined.values());
        var past = new LinkedHashSet<String>();
        if (cached != null) {
            past.addAll(cached.past());
            past.addAll(missing(cached.videos(),result));
            past.removeAll(combined.keySet());
        }
        return new FavoriteStore.Snapshot(available,index,result,null,"",ordered,Set.copyOf(past));
    }

    private static FavoriteStore.Snapshot checkpoint(List<Folder> folders,int index,
            LinkedHashMap<String,Video> videos,String cursor,int ordered) {
        return new FavoriteStore.Snapshot(folders,index,List.copyOf(videos.values()),null,"",ordered,Set.of(),cursor);
    }

    private static boolean sameHead(FavoriteStore.Snapshot cached,Page head) {
        if (head.videos().isEmpty() || head.videos().size()>cached.ordered()) return false;
        for (int i=0;i<head.videos().size();i++)
            if (!idOf(head.videos().get(i)).equals(idOf(cached.videos().get(i)))) return false;
        return true;
    }

    private FavoriteStore.Snapshot probe(Folder folder,Page head,FavoriteStore.Snapshot cached) throws Exception {
        var merged = splice(cached.feed(),0,head);
        if (merged == null || !missing(cached.feed(),merged).isEmpty()) return null;
        String cursor = cached.next();
        String anchor = cached.anchor();
        if (cursor == null || cursor.equals(head.next()) || anchor.isEmpty()) {
            cursor = head.next();
            anchor = lastId(head);
        }
        int start = position(merged,anchor,0);
        if (start < 0) return null;
        var older = new Pages(folder);
        older.cursor = cursor;
        var check = older.load();
        if (!cursor.equals(head.next()) && (check.videos().isEmpty() || start+1 >= merged.size()
                || !idOf(merged.get(start+1)).equals(idOf(check.videos().get(0))))) return null;
        var next = splice(merged,start+1,check);
        if (next == null || !missing(merged,next).isEmpty()) return null;
        // Revalidate folder-only records at the end of each rotation.
        if (check.next()==null && cached.ordered()!=cached.videos().size()) return null;
        var result = mergeFirst(cached.videos().subList(cached.ordered(),cached.videos().size()),next);
        return new FavoriteStore.Snapshot(cached.folders(),cached.index(),result,check.next(),lastId(check),
                next.size(),cached.past());
    }

    private static String idOf(Video video) { return video.link().videoId(); }
    private static String lastId(Page page) {
        return page.videos().isEmpty() ? "" : idOf(page.videos().get(page.videos().size()-1));
    }
    private static int position(List<Video> videos,String id,int start) {
        for (int i=start;i<videos.size();i++) if (idOf(videos.get(i)).equals(id)) return i;
        return -1;
    }

    private static List<Video> splice(List<Video> old,int from,Page page) {
        int end = page.next()==null ? old.size() : position(old,lastId(page),from)+1;
        if (end <= from && page.next()!=null) return null;
        var merged = new LinkedHashMap<String,Video>();
        for (int i=0;i<from;i++) merged.put(idOf(old.get(i)),old.get(i));
        for (var v : page.videos()) merged.put(idOf(v),v);
        for (int i=end;i<old.size();i++) merged.putIfAbsent(idOf(old.get(i)),old.get(i));
        return List.copyOf(merged.values());
    }

    static List<Video> mergeFirst(List<Video> previous,List<Video> front) {
        var result = new LinkedHashMap<String,Video>();
        for (var video : front) result.put(video.link().videoId(),video);
        for (var video : previous) result.putIfAbsent(video.link().videoId(),video);
        return List.copyOf(result.values());
    }

    /** One cursor per selected folder. Commit a page only after it was validated. */
    final class Pages {
        final Folder folder;
        private final Set<String> visited = new LinkedHashSet<>();
        private final Set<String> ids = new LinkedHashSet<>();
        private String cursor = bili ? "1" : "0";
        Pages(Folder folder) { this.folder = folder; }

        Page load() throws Exception {
            while (cursor != null) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                if (visited.size() >= (bili ? 1000 : 400)) throw invalid();
                var batch = page(folder, cursor);
                if (batch.next != null && visited.contains(batch.next)) throw invalid();
                visited.add(cursor);
                cursor = batch.next;
                var fresh = batch.videos.stream().filter(v -> ids.add(v.link.workKey())).collect(java.util.stream.Collectors.toList());
                if (!fresh.isEmpty()) return new Page(fresh, cursor);
                // Entire pages may contain unavailable works or only non-video entries.
            }
            return new Page(List.of(), null);
        }
    }
}
