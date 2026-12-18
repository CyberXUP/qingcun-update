package com.douyin.pocket;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

/** Reads only platform-supplied media for the requested post. No third-party parser. */
final class PlatformParser {
    static final String BILI_LOGIN_NOTICE = "由于B站策略限制，未登录账号时仅可下载480P视频，登录后获取高清视频";
    static List<String> urls(JSONArray array) {
        var out=new LinkedHashSet<String>();
        if(array!=null)for(int i=0;i<array.length();i++)addUrl(out,array.optString(i));
        return List.copyOf(out);
    }
    static void addUrl(java.util.Set<String> out,String value) {
        try {
            if(value.startsWith("//"))value="https:"+value;
            if(value.startsWith("http://"))value="https://"+value.substring(7);
            URI u=URI.create(value);
            if("https".equals(u.getScheme())&&u.getHost()!=null&&u.getUserInfo()==null)out.add(value);
        }catch(Exception ignored){}
    }
    private static String imageUrl(String... candidates){
        var urls=new LinkedHashSet<String>();
        for(String candidate:candidates)addUrl(urls,candidate);
        return urls.isEmpty()?"":urls.iterator().next();
    }
    static List<String> mirrors(JSONObject o,String first,String backup) {
        var out=new LinkedHashSet<String>();addUrl(out,o.optString(first));out.addAll(urls(o.optJSONArray(backup)));return List.copyOf(out);
    }
    static List<MediaInfo.Variant> sorted(List<MediaInfo.Variant> formats) {
        formats.sort(Comparator.<MediaInfo.Variant>comparingLong(v->(long)v.width()*v.height()).reversed()
            .thenComparing(v->!v.codec().equals("H.264"))
            .thenComparing(Comparator.comparingLong(MediaInfo.Variant::bitrate).reversed()));
        return List.copyOf(formats);
    }
    static MediaInfo parseJson(String text,ShareLink link)throws Exception {
        if(link.platform().equals("douyin"))return MediaParser.parseJson(text,link.videoId());
        Object root=new org.json.JSONTokener(cleanUndefined(text)).nextValue();
        if(link.platform().equals("xhs")){
            JSONObject note=findNote(root,link.videoId(),0);
            return note==null?null:xhs(note,link.videoId());
        }
        if(root instanceof JSONObject o&&o.optJSONObject("meta")!=null&&o.optJSONObject("play")!=null)
            return bili(o.getJSONObject("meta"),o.getJSONObject("play"),link);
        return null;
    }
    static MediaInfo parseHtml(String html,ShareLink link)throws Exception {
        if(link.platform().equals("douyin"))return MediaParser.parseHtml(html,link.videoId());
        var scripts=Pattern.compile("(?is)<script[^>]*>(.*?)</script>").matcher(html);
        JSONObject state=null,play=null;
        while(scripts.find()) {
            String s=scripts.group(1).trim();
            boolean initial=s.contains("__INITIAL_STATE__"),isPlay=s.contains("__playinfo__");
            if(!initial&&!isPlay)continue;
            int start=s.indexOf('{');if(start<0)continue;
            String json=MediaParser.balancedObject(s,start);if(json==null)continue;
            try {
                if(link.platform().equals("xhs")){MediaInfo found=parseJson(json,link);if(found!=null)return found;}
                else if(initial)state=new JSONObject(cleanUndefined(json));else play=new JSONObject(cleanUndefined(json));
            }catch(org.json.JSONException ignored){}
        }
        if(state!=null&&play!=null){
            JSONObject meta=state.optJSONObject("videoData");if(meta!=null)return bili(meta,play.optJSONObject("data")==null?play:play.getJSONObject("data"),link);
        }
        return null;
    }
    private static JSONObject findNote(Object node,String id,int depth) {
        if(depth>24)return null;
        if(node instanceof JSONObject o){
            if(id.equals(o.optString("noteId",o.optString("note_id")))&&(o.has("video")||o.has("imageList")||o.has("videoList")))return o;
            JSONObject keyed=o.optJSONObject(id);
            if(keyed!=null&&keyed.optJSONObject("note")!=null){
                JSONObject note=keyed.optJSONObject("note");
                if(!note.has("noteId")||id.equals(note.optString("noteId")))return note;
            }
            var keys=o.keys();while(keys.hasNext()){var found=findNote(o.opt(keys.next()),id,depth+1);if(found!=null)return found;}
        }else if(node instanceof JSONArray a)for(int i=0;i<a.length();i++){var found=findNote(a.opt(i),id,depth+1);if(found!=null)return found;}
        return null;
    }
    static MediaInfo xhs(JSONObject note,String id)throws Exception {
        String title=note.optString("title","");if(title.isBlank())title=note.optString("desc","小红书作品");
        JSONObject user=note.optJSONObject("user");String author=user==null?"":user.optString("nickname");
        JSONArray videos = note.optJSONArray("videoList");
        if (videos != null && videos.length() > 0) {
            if (videos.length() == 1) {
                JSONObject only = videos.optJSONObject(0);
                if (only == null) throw new IllegalArgumentException("小红书视频数据不完整，请重新解析");
                var formats = xhsVideo(only);
                if (formats.isEmpty()) throw new IllegalArgumentException("小红书视频地址缺失");
                JSONObject coverImage = note.optJSONArray("imageList") == null ? null
                        : note.optJSONArray("imageList").optJSONObject(0);
                String cover = coverImage == null ? imageUrl(only.optString("coverUrl"))
                        : imageUrl(coverImage.optString("urlPre"), coverImage.optString("urlDefault"),
                                coverImage.optString("url"), only.optString("coverUrl"));
                return new MediaInfo(id, title, author, formats, System.currentTimeMillis(), "xhs",
                        List.of(), note.optString("desc")).withCover(cover);
            }
            var items = new ArrayList<MediaInfo.Image>();
            for (int i = 0; i < videos.length(); i++) {
                var item = videos.getJSONObject(i);
                var formats = xhsVideo(item);
                if (formats.isEmpty()) throw new IllegalArgumentException("小红书视频地址缺失");
                var first = formats.get(0);
                items.add(new MediaInfo.Image(first.width(), first.height(), List.of(), formats, imageUrl(item.optString("coverUrl"))));
            }
            return new MediaInfo(id, title, author, List.of(), System.currentTimeMillis(), "xhs", List.copyOf(items), note.optString("desc"));
        }
        JSONObject video=note.optJSONObject("video");
        if(video!=null){
            JSONArray postImages=note.optJSONArray("imageList");
            JSONObject first=postImages==null?null:postImages.optJSONObject(0);
            String cover=first==null?imageUrl(video.optString("coverUrl")):
                    imageUrl(first.optString("urlPre"),first.optString("urlDefault"),first.optString("url"),video.optString("coverUrl"));
            var formats = xhsVideo(video);
            if(!formats.isEmpty())return new MediaInfo(id,title,author,formats,System.currentTimeMillis(),"xhs",List.of(),note.optString("desc")).withCover(cover);
            if("video".equals(note.optString("type")))return null;
        }
        JSONArray list=note.optJSONArray("imageList");var images=new ArrayList<MediaInfo.Image>();
        if(list!=null)for(int i=0;i<list.length();i++){
            JSONObject image=list.optJSONObject(i);if(image==null)throw new IllegalArgumentException("小红书图片数据不完整");
            var previews = new LinkedHashSet<String>();
            addUrl(previews, image.optString("urlPre"));
            addUrl(previews, image.optString("urlDefault"));
            addUrl(previews, image.optString("url"));
            JSONArray info = image.optJSONArray("infoList");
            if (info != null) for (int j = 0; j < info.length(); j++) {
                var rendition = info.optJSONObject(j);
                if (rendition != null) addUrl(previews, rendition.optString("url"));
            }
            var originals = xhsOriginals(image, previews);
            var motion = xhsStreams(image.optJSONObject("stream"));
            if (originals.isEmpty() && motion.isEmpty() && previews.isEmpty())
                throw new IllegalArgumentException("小红书图片地址缺失");
            String preview = !previews.isEmpty() ? previews.iterator().next()
                    : originals.isEmpty() ? "" : originals.get(0);
            images.add(new MediaInfo.Image(image.optInt("width"), image.optInt("height"), originals, motion, preview));
        }
        return images.isEmpty()?null:new MediaInfo(id,title,author,List.of(),System.currentTimeMillis(),"xhs",List.copyOf(images),note.optString("desc"));
    }

    private static final Pattern XHS_IMAGE_ID = Pattern.compile("(?:[a-z0-9-]{1,32}/){0,3}[a-z0-9_-]{12,128}", Pattern.CASE_INSENSITIVE);

    private static List<String> xhsOriginals(JSONObject image, java.util.Set<String> previews) {
        var tokens = new LinkedHashSet<String>();
        for (String field : List.of("fileId", "file_id")) {
            String token = image.optString(field);
            if (XHS_IMAGE_ID.matcher(token).matches()) tokens.add(token);
        }
        for (String preview : previews) {
            try {
                URI uri = NetworkTargets.media(preview, "xhs", false);
                String path = uri.getRawPath();
                if (path == null || !path.startsWith("/")) continue;
                int rendition = path.indexOf('!');
                String token = path.substring(1, rendition < 0 ? path.length() : rendition);
                if (token.startsWith("spectrum/")) {
                    // Web renditions may add routing segments before the actual image token.
                    token = token.substring(token.lastIndexOf('/') + 1);
                }
                if (XHS_IMAGE_ID.matcher(token).matches()) tokens.add(token);
            } catch (java.io.IOException ignored) { }
        }
        var originals = new ArrayList<String>();
        for (String token : tokens) {
            originals.add("https://sns-img-bd.xhscdn.com/" + token);
            originals.add("https://ci.xiaohongshu.com/" + token + "?imageView2/format/png");
        }
        return List.copyOf(originals);
    }

    private static List<MediaInfo.Variant> xhsVideo(JSONObject video) {
        JSONObject media = video.optJSONObject("media");
        var formats = xhsStreams(media == null ? video.optJSONObject("stream") : media.optJSONObject("stream"));
        if (!formats.isEmpty()) return formats;
        var urls = mirrors(video, "url", "backupUrls");
        return urls.isEmpty() ? List.of() : List.of(new MediaInfo.Variant(
                video.optInt("width"), video.optInt("height"), "H.264", 0, 0, urls));
    }

    private static List<MediaInfo.Variant> xhsStreams(JSONObject stream) {
        var formats = new ArrayList<MediaInfo.Variant>();
        if (stream == null) return formats;
        var keys = stream.keys();
        while (keys.hasNext()) {
            String codec = keys.next();
            JSONArray list = stream.optJSONArray(codec);
            if (list == null) continue;
            for (int i = 0; i < list.length(); i++) {
                JSONObject rate = list.optJSONObject(i);
                if (rate == null) continue;
                var links = mirrors(rate, "masterUrl", "backupUrls");
                if (!links.isEmpty()) formats.add(new MediaInfo.Variant(rate.optInt("width"), rate.optInt("height"),
                        codec.contains("265") ? "HEVC" : "H.264", rate.optLong("avgBitrate", rate.optLong("videoBitrate")),
                        rate.optLong("size"), links));
            }
        }
        return sorted(formats);
    }
    static MediaInfo bili(JSONObject meta,JSONObject play,ShareLink link)throws Exception {
        return bili(meta,play,link,null);
    }
    static MediaInfo bili(JSONObject meta,JSONObject play,ShareLink link,Boolean loggedIn)throws Exception {
        String wanted=link.videoId(),bvid=meta.optString("bvid");
        if(!(wanted.equalsIgnoreCase(bvid)||wanted.equalsIgnoreCase("av"+meta.optString("aid"))))return null;
        if(play.optInt("drm_tech_type")!=0)throw new IllegalArgumentException("此B站视频使用加密播放，无法下载");
        String title=meta.optString("title","B站视频");JSONArray pages=meta.optJSONArray("pages");
        if(link.page()>1){
            if(pages==null||pages.length()<link.page())throw new IllegalArgumentException("B站分P不存在");
            title+=" · P"+link.page()+" "+pages.getJSONObject(link.page()-1).optString("part");
        }
        var formats=new ArrayList<MediaInfo.Variant>();JSONObject dash=play.optJSONObject("dash");
        int highestReturned=0;
        if(dash!=null){
            JSONArray audio=dash.optJSONArray("audio");
            List<String> audioUrls=List.of();
            long audioBandwidth=0;
            if(audio!=null)for(int i=0;i<audio.length();i++){
                JSONObject a=audio.optJSONObject(i);if(a==null)continue;
                if(!a.optString("codecs").startsWith("mp4a"))continue;
                long bandwidth=a.optLong("bandwidth");
                if(!audioUrls.isEmpty()&&bandwidth<=audioBandwidth)continue;
                var urls=biliUrls(a);
                if(urls.isEmpty())continue;
                audioUrls=urls;
                audioBandwidth=bandwidth;
            }
            JSONArray vids=dash.optJSONArray("video");
            if(vids!=null&&!audioUrls.isEmpty())for(int i=0;i<vids.length();i++){
                JSONObject v=vids.optJSONObject(i);if(v==null||v.optInt("drm_tech_type")!=0)continue;
                var urls=biliUrls(v);if(urls.isEmpty())continue;
                String codec=v.optString("codecs");
                formats.add(new MediaInfo.Variant(v.optInt("width"),v.optInt("height"),codec.startsWith("avc")?"H.264":codec.startsWith("hev")||codec.startsWith("hvc")?"HEVC":"AV1",
                    v.optLong("bandwidth"),0,urls,audioUrls,List.of()));
                highestReturned=Math.max(highestReturned,v.optInt("id"));
            }
        }
        if(formats.isEmpty()){
            JSONArray durl=play.optJSONArray("durl");var parts=new ArrayList<List<String>>();long size=0;
            if(durl!=null)for(int i=0;i<durl.length();i++){
                JSONObject d=durl.getJSONObject(i);
                var urls=biliUrls(d);
                if(urls.isEmpty())throw new IllegalArgumentException("B站暂未提供可用的下载线路，请稍后重新解析");
                parts.add(urls);
                size+=d.optLong("size");
            }
            if(!parts.isEmpty()){
                formats.add(new MediaInfo.Variant(0,0,"H.264",0,size,parts.get(0),List.of(),parts.size()>1?List.copyOf(parts):List.of()));
                highestReturned=play.optInt("quality");
            }
        }
        JSONObject owner=meta.optJSONObject("owner");
        if(formats.isEmpty()){
            if(dash!=null)throw new IllegalArgumentException("B站暂未提供可用的下载线路，请稍后重新解析");
            return null;
        }
        var ordered=sorted(formats);var best=ordered.get(0);
        JSONObject dimension=meta.optJSONObject("dimension");
        if(pages!=null&&pages.length()>=link.page()){
            JSONObject pageDimension=pages.getJSONObject(link.page()-1).optJSONObject("dimension");if(pageDimension!=null)dimension=pageDimension;
        }
        long sourcePixels=dimension==null?0:(long)dimension.optInt("width")*dimension.optInt("height");
        long actualPixels=(long)best.width()*best.height();
        int highestListed=0;JSONArray accepted=play.optJSONArray("accept_quality");if(accepted!=null)for(int i=0;i<accepted.length();i++)highestListed=Math.max(highestListed,accepted.optInt(i));
        int expectedQuality=Math.min(highestListed,80);
        boolean missingTier=highestReturned>0 && highestReturned<expectedQuality;
        boolean smallerThanSource=actualPixels>0 && actualPixels<sourcePixels;
        // Portrait renditions can carry the expected quality tier at a smaller pixel size than the upload.
        boolean comparableTiers=Boolean.TRUE.equals(loggedIn) && highestReturned>0
                && (expectedQuality>0 || highestReturned>=80);
        boolean limited=missingTier || !comparableTiers && smallerThanSource;
        boolean guest=Boolean.FALSE.equals(loggedIn);
        String notice=guest ? BILI_LOGIN_NOTICE : "";
        if(limited && !guest){
            int shortEdge=Math.min(best.width(),best.height());
            notice=shortEdge>0 ? "当前可下载的最高画质为 "+shortEdge+"p，请选择画质。" : "请手动选择当前可用的画质。";
        }
        return new MediaInfo(bvid+":p"+link.page(),title,owner==null?"":owner.optString("name"),ordered,System.currentTimeMillis(),
                "bili",List.of(),meta.optString("desc"),notice,limited,imageUrl(meta.optString("pic")),guest);
    }
    private static List<String> biliUrls(JSONObject o){
        var candidates=new LinkedHashSet<String>();
        addUrl(candidates,o.optString("baseUrl"));
        addUrl(candidates,o.optString("base_url"));
        addUrl(candidates,o.optString("url"));
        candidates.addAll(urls(o.optJSONArray("backupUrl")));
        candidates.addAll(urls(o.optJSONArray("backup_url")));
        var accepted=new LinkedHashSet<String>();
        var alternate=new LinkedHashSet<String>();
        for(String url:candidates){
            try{
                URI uri=NetworkTargets.media(url,"bili",false);
                accepted.add(url);
                // These UPOS mirrors may redirect outside the B站 CDN. The COS mirror
                // can serve the same object with its original path and signed query.
                String host=uri.getHost().toLowerCase(java.util.Locale.ROOT);
                if(host.equals("upos-sz-mirrorhwo1.bilivideo.com")||host.equals("upos-sz-mirrorhw.bilivideo.com")){
                    int pathStart="https://".length()+uri.getRawAuthority().length();
                    alternate.add("https://upos-sz-mirrorcoso1.bilivideo.com"+url.substring(pathStart));
                }
            }catch(java.io.IOException ignored){
                // An edge route can be unusable even when the same track has an HTTPS mirror.
            }
        }
        accepted.addAll(alternate);
        return List.copyOf(accepted);
    }
    /** XHS embeds JS undefined; only replace bare tokens outside quoted strings. */
    static String cleanUndefined(String value){
        var out=new StringBuilder();boolean quoted=false,escaped=false;
        for(int i=0;i<value.length();i++){
            char c=value.charAt(i);
            if(quoted){out.append(c);if(escaped)escaped=false;else if(c=='\\')escaped=true;else if(c=='"')quoted=false;continue;}
            if(c=='"'){quoted=true;out.append(c);continue;}
            if(value.startsWith("undefined",i)&&(i==0||!Character.isJavaIdentifierPart(value.charAt(i-1)))&&(i+9==value.length()||!Character.isJavaIdentifierPart(value.charAt(i+9)))){out.append("null");i+=8;}
            else out.append(c);
        }
        return out.toString();
    }
}
