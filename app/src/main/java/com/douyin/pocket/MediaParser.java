package com.douyin.pocket;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ports video_download.py's ID check, real format extraction and quality ordering. */
public final class MediaParser {
    private MediaParser() { }
    static final class MotionUnavailableException extends IllegalArgumentException {
        MotionUnavailableException(){super("此图集包含动态照片，但平台未返回完整动态视频，请登录 / 验证后重新解析");}
    }
    public static MediaInfo parseJson(String json, String expectedId) throws Exception {
        Object root = new org.json.JSONTokener(json).nextValue();
        JSONObject detail = find(root, expectedId, 0);
        return detail == null ? null : fromDetail(detail, expectedId);
    }

    private static JSONObject find(Object node, String id, int depth) {
        if (depth > 24) return null;
        if (node instanceof JSONObject o) {
            String actual = o.optString("aweme_id", o.optString("item_id", ""));
            if (id.equals(actual) && (o.has("video") || o.has("images") || o.has("image_post_info") || o.has("video_list"))) return o;
            var keys = o.keys();
            while (keys.hasNext()) {
                JSONObject found = find(o.opt(keys.next()), id, depth + 1);
                if (found != null) return found;
            }
        } else if (node instanceof JSONArray a) {
            for (int i = 0; i < a.length(); i++) {
                JSONObject found = find(a.opt(i), id, depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    public static MediaInfo parseHtml(String html, String id) throws Exception {
        Matcher scripts = Pattern.compile("(?is)<script[^>]*>(.*?)</script>").matcher(html);
        while (scripts.find()) {
            String s = scripts.group(1).trim();
            String json = null;
            if (s.startsWith("{")) json = s;
            else if (s.contains("_ROUTER_DATA") || s.contains("__INITIAL_STATE__")) {
                int start = s.indexOf('{');
                if (start >= 0) json = balancedObject(s, start);
            } else if (scripts.group().contains("RENDER_DATA")) {
                json = URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8);
            }
            if (json == null) continue;
            MediaInfo info;
            try { info = parseJson(json, id); }
            catch (org.json.JSONException ignored) { continue; }
            if (info != null) return info;
        }
        return null;
    }

    static String balancedObject(String s, int start) {
        boolean quoted = false, escape = false;
        int depth = 0;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quoted) {
                if (escape) escape = false;
                else if (c == '\\') escape = true;
                else if (c == '"') quoted = false;
            } else if (c == '"') quoted = true;
            else if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return s.substring(start, i + 1);
        }
        return null;
    }

    public static MediaInfo fromDetail(JSONObject detail, String id) throws Exception {
        if (!id.equals(detail.optString("aweme_id", detail.optString("item_id", ""))))
            throw new IllegalArgumentException("返回作品与分享链接不符");
        JSONArray images = albumImages(detail);
        if (images != null && images.length() > 0) {
            List<MediaInfo.Image> photos = new ArrayList<>();
            for(int i=0;i<images.length();i++){
                JSONObject image=images.optJSONObject(i);
                if(image==null)throw new IllegalArgumentException("图文中有无法读取的图片");
                var motion=videoFormats(image.optJSONObject("video"));
                boolean requiresMotion=image.optInt("live_photo_type")>0||image.optInt("clip_type")==5||image.optBoolean("is_live_photo")||image.optJSONObject("video")!=null;
                if(requiresMotion&&motion.isEmpty())throw new MotionUnavailableException();
                var urls=PlatformParser.urls(image.optJSONArray("url_list"));
                if(urls.isEmpty()&&motion.isEmpty())throw new IllegalArgumentException("图文图片地址缺失，请登录后重试");
                String preview=firstImage(image,"thumbnail","display_image","cover");
                photos.add(new MediaInfo.Image(image.optInt("width"),image.optInt("height"),urls,motion,
                        preview.isEmpty()&&!urls.isEmpty()?urls.get(0):preview));
            }
            JSONObject user=detail.optJSONObject("author");
            return new MediaInfo(id,detail.optString("desc","抖音图文"),user==null?"":user.optString("nickname"),List.of(),
                System.currentTimeMillis(),"douyin",List.copyOf(photos),detail.optString("desc"));
        }
        JSONArray videos = detail.optJSONArray("video_list");
        if (videos != null && videos.length() > 0) {
            if (videos.length() == 1) {
                JSONObject entry = videos.optJSONObject(0);
                JSONObject single = entry == null ? null : entry.optJSONObject("video");
                if (single == null) single = entry;
                if (single == null) throw new IllegalArgumentException("视频数据不完整，请重新解析");
                List<MediaInfo.Variant> formats = videoFormats(single);
                if (formats.isEmpty()) throw new IllegalArgumentException("视频地址缺失，请重新解析");
                JSONObject author = detail.optJSONObject("author");
                return new MediaInfo(id, detail.optString("desc", "抖音视频"),
                        author == null ? "" : author.optString("nickname"), formats, System.currentTimeMillis())
                        .withCover(firstImage(single, "cover", "origin_cover", "dynamic_cover"));
            }
            var entries = new ArrayList<MediaInfo.Image>();
            for (int i = 0; i < videos.length(); i++) {
                var entry = videos.getJSONObject(i);
                var video = entry.optJSONObject("video");
                if (video == null) video = entry;
                var formats = videoFormats(video);
                if (formats.isEmpty()) throw new IllegalArgumentException("视频地址缺失，请重新解析");
                var first = formats.get(0);
                entries.add(new MediaInfo.Image(first.width(), first.height(), List.of(), formats,
                        firstImage(video, "cover", "origin_cover")));
            }
            var author = detail.optJSONObject("author");
            return new MediaInfo(id, detail.optString("desc", "抖音作品"), author == null ? "" : author.optString("nickname"),
                    List.of(), System.currentTimeMillis(), "douyin", List.copyOf(entries), detail.optString("desc"));
        }
        JSONObject video = detail.optJSONObject("video");
        if (video == null) return null;
        List<MediaInfo.Variant> formats=videoFormats(video);
        if(formats.isEmpty())return null;
        JSONObject author=detail.optJSONObject("author");
        return new MediaInfo(id,detail.optString("desc","抖音视频"),author==null?"":author.optString("nickname"),formats,System.currentTimeMillis())
                .withCover(firstImage(video,"cover","origin_cover","dynamic_cover"));
    }

    private static String firstImage(JSONObject parent,String... keys){
        for(String key:keys){
            JSONObject image=parent.optJSONObject(key);
            if(image==null)continue;
            var urls=PlatformParser.urls(image.optJSONArray("url_list"));
            if(!urls.isEmpty())return urls.get(0);
        }
        return "";
    }

    static JSONArray albumImages(JSONObject detail){
        JSONObject post=detail.optJSONObject("image_post_info");
        if(post!=null)for(String key:new String[]{"images","image_list"}){
            JSONArray list=post.optJSONArray(key);if(list!=null&&list.length()>0)return list;
        }
        for(String key:new String[]{"images","image_list","image_infos","original_images"}){
            JSONArray list=detail.optJSONArray(key);if(list!=null&&list.length()>0)return list;
        }
        return null;
    }

    private static List<MediaInfo.Variant> videoFormats(JSONObject video){
        if(video==null)return List.of();
        List<MediaInfo.Variant> formats = new ArrayList<>();
        JSONArray rates = video.optJSONArray("bit_rate");
        if (rates != null) for (int i = 0; i < rates.length(); i++) {
            JSONObject rate = rates.optJSONObject(i);
            if (rate != null) add(formats, rate.optJSONObject("play_addr"), video,
                    rate.optInt("is_h265") == 1, rate.optLong("bit_rate"));
        }
        add(formats, video.optJSONObject("play_addr_h264"), video, false, 0);
        add(formats, video.optJSONObject("play_addr"), video, video.optInt("is_h265") == 1, 0);
        add(formats, video.optJSONObject("play_addr_265"), video, true, 0);
        formats.sort(Comparator.<MediaInfo.Variant>comparingLong(v -> (long)v.width() * v.height()).reversed()
                .thenComparing(v -> !v.codec().equals("H.264"))
                .thenComparing(Comparator.comparingLong(MediaInfo.Variant::bitrate).reversed()));
        var merged = new LinkedHashMap<String, MediaInfo.Variant>();
        var seen = new LinkedHashSet<String>();
        for (var v : formats) {
            List<String> urls = new ArrayList<>();
            for (String u : v.urls()) if (seen.add(u)) urls.add(u);
            if (urls.isEmpty()) continue;
            String key = v.width() + ":" + v.height() + ":" + v.codec() + ":" + v.bitrate();
            var previous = merged.get(key);
            if (previous != null) { var all = new ArrayList<>(previous.urls()); all.addAll(urls); urls = all; }
            merged.put(key, new MediaInfo.Variant(v.width(), v.height(), v.codec(), v.bitrate(), v.size(), List.copyOf(urls)));
        }
        return List.copyOf(merged.values());
    }

    // Only the unsigned public share endpoint has this alternate representation.
    // Leave ordinary media URLs, signed queries and unknown parameters untouched.
    static String sharePlayback(java.net.URI source) {
        if (!"aweme.snssdk.com".equalsIgnoreCase(source.getHost())
                || !"/aweme/v1/playwm/".equals(source.getRawPath())
                || source.getRawFragment() != null || source.getRawQuery() == null) return null;
        var params = new ArrayList<String>();
        boolean hasVideo = false;
        for (String part : source.getRawQuery().split("&")) {
            if (part.matches("video_id=[a-zA-Z0-9_-]+") && !hasVideo) hasVideo = true;
            else if (part.matches("logo_name=[a-zA-Z0-9_-]*")) continue;
            else if (!part.matches("line=[0-9]+|ratio=[0-9]+p")) return null;
            params.add(part);
        }
        return hasVideo ? "https://aweme.snssdk.com/aweme/v1/play/?" + String.join("&", params) : null;
    }

    private static void add(List<MediaInfo.Variant> out, JSONObject addr, JSONObject video, boolean hevc, long rate) {
        if (addr == null) return;
        JSONArray list = addr.optJSONArray("url_list");
        if (list == null) return;
        var urls = new LinkedHashSet<String>();
        for (int i = 0; i < list.length(); i++) {
            String url = list.optString(i, "");
            if (url.startsWith("//")) url = "https:" + url;
            try {
                var source = NetworkTargets.media(url, "douyin", false);
                String playback = sharePlayback(source);
                if (playback != null) urls.add(playback);
                urls.add(source.toString());
            }
            catch (java.io.IOException ignored) { }
        }
        if (!urls.isEmpty()) out.add(new MediaInfo.Variant(addr.optInt("width", video.optInt("width")),
                addr.optInt("height", video.optInt("height")), hevc ? "HEVC" : "H.264", rate,
                addr.optLong("data_size"), List.copyOf(urls)));
    }
}
