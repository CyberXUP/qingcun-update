package com.douyin.pocket;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/** Platform detection never trusts domain substrings or drops XHS security tokens. */
public record ShareLink(String url, String videoId) {
    private static final Pattern URL = Pattern.compile("(?i)(?:https?://|(?<![a-z0-9_.@/-])(?=(?:(?:v|www|m)\\.)?(?:douyin|iesdouyin|xiaohongshu|bilibili)\\.com|(?:www\\.)?xhslink\\.(?:com|cn)|b23\\.tv|bili2233\\.cn))"
            + "[^\\s\\p{Z}\\p{Cf}\u3400-\u9fff<>\\\"'，。！？；、：（）【】「」《》…‘’“”|]+");
    // A second scheme can follow a short code without a space. Do not split an embedded query value.
    private static final Pattern NEXT_LINK = Pattern.compile("(?i)(?<=[a-z0-9_./;,!?)\\]-])(?=https?://)");
    public String platform() { return platformForHost(URI.create(url).getHost()); }
    public String platformName() { return switch(platform()) { case "xhs" -> "小红书"; case "bili" -> "B站"; default -> "抖音"; }; }
    public String key() { return platform()+":"+(videoId.isEmpty()?url:videoId+(platform().equals("bili")?":"+page():"")); }
    String workKey() {
        if (videoId.isEmpty()) return key().replaceFirst("/$", "");
        return platform().equals("bili") ? "bili:" + videoId + ":p" + page() : key();
    }
    public int page() {
        try { return Math.max(1,Math.min(1000,Integer.parseInt(query(URI.create(url),"p")))); } catch(Exception e) {return 1;}
    }
    public String referer() { return switch(platform()) { case "xhs" -> "https://www.xiaohongshu.com/"; case "bili" -> "https://www.bilibili.com/"; default -> "https://www.douyin.com/"; }; }
    public static String platformForHost(String host) {
        String h=host==null?"":host.toLowerCase(Locale.ROOT);
        return switch(h) {
            case "douyin.com","www.douyin.com","m.douyin.com","v.douyin.com","iesdouyin.com","www.iesdouyin.com" -> "douyin";
            case "xiaohongshu.com","www.xiaohongshu.com","xhslink.com","www.xhslink.com","xhslink.cn","www.xhslink.cn" -> "xhs";
            case "bilibili.com","www.bilibili.com","m.bilibili.com","b23.tv","bili2233.cn" -> "bili";
            default -> "";
        };
    }
    public static boolean allowedHost(String host) {return !platformForHost(host).isEmpty();}
    static String query(URI u,String key) {
        if(u.getRawQuery()!=null)for(String part:u.getRawQuery().split("&")){
            String[] pair=part.split("=",2);
            if(pair.length==2&&pair[0].equals(key))return URLDecoder.decode(pair[1],StandardCharsets.UTF_8);
        }
        return "";
    }
    public static ShareLink extract(String text) {
        var links = extractAll(text, 1);
        return links.isEmpty() ? null : links.get(0);
    }
    static java.util.List<ShareLink> extractAll(String text, int limit) {
        if(text==null||text.length()>100_000)return java.util.List.of();
        var links = new java.util.LinkedHashMap<String, ShareLink>();
        var m=URL.matcher(NEXT_LINK.matcher(text).replaceAll(" "));
        while(links.size() < limit && m.find()){
            String candidate=m.group().replaceAll("[).,;!?\\]}]+$", "");
            if(!candidate.matches("(?i)^https?://.*"))candidate="https://"+candidate;
            var link=fromUrl(candidate);if(link!=null)links.putIfAbsent(link.workKey(), link);
        }
        return java.util.List.copyOf(links.values());
    }
    public static ShareLink fromUrl(String value) {
        try {
            URI u=new URI(value);String host=u.getHost();String platform=platformForHost(host);
            if(platform.isEmpty()||u.getUserInfo()!=null||(u.getPort()!=-1&&u.getPort()!=443&&u.getPort()!=80)||!("https".equalsIgnoreCase(u.getScheme())||"http".equalsIgnoreCase(u.getScheme())))return null;
            String path=u.getPath();String h=host.toLowerCase(Locale.ROOT);
            if(h.equals("v.douyin.com")||h.equals("b23.tv")||h.equals("bili2233.cn")||h.equals("xhslink.com")||h.equals("www.xhslink.com")||h.equals("xhslink.cn")||h.equals("www.xhslink.cn")){
                if(!path.matches("/(?:[A-Za-z0-9_-]{1,20}/)?[A-Za-z0-9_-]{3,100}/?"))return null;
                return new ShareLink("https://"+h+path+(h.equals("v.douyin.com")&&!path.endsWith("/")?"/":""),"");
            }
            if(platform.equals("douyin")){
                var id=Pattern.compile("^/(?:share/)?(video|note|slides)/(\\d{8,25})(?:/|$)").matcher(path);
                if(id.find())return new ShareLink("https://www.douyin.com/"+(id.group(1).equals("video")?"video/":"note/")+id.group(2),id.group(2));
                for(String k:new String[]{"modal_id","aweme_id"})if(query(u,k).matches("\\d{8,25}"))return ofId(query(u,k));
            }else if(platform.equals("xhs")){
                var id=Pattern.compile("^/(?:explore|discovery/item)/([0-9a-fA-F]{24})(?:/|$)").matcher(path);
                if(id.find())return new ShareLink("https://www.xiaohongshu.com"+path+(u.getRawQuery()==null?"":"?"+u.getRawQuery()),id.group(1));
            }else{
                var id=Pattern.compile("^/video/(BV[0-9A-Za-z]{10}|av\\d+)(?:/|$)",Pattern.CASE_INSENSITIVE).matcher(path);
                if(id.find())return new ShareLink("https://www.bilibili.com/video/"+id.group(1)+("1".equals(query(u,"p"))||query(u,"p").isEmpty()?"":"?p="+Integer.parseInt(query(u,"p"))),id.group(1));
            }
        }catch(Exception ignored){}
        return null;
    }
    public static ShareLink ofId(String id){return new ShareLink("https://www.douyin.com/video/"+id,id);}
}
