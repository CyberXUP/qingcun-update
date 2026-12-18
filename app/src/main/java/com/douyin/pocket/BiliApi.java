package com.douyin.pocket;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.TreeMap;
import org.json.JSONObject;

/** Standard web playback request signed with the current public navigation keys. */
final class BiliApi {
    private static final int[] MIX={46,47,18,2,53,8,23,32,15,50,10,31,58,3,45,35,27,43,5,49,33,9,42,19,29,28,14,39,12,38,41,13,37,48,7,16,24,55,40,61,26,17,0,1,60,51,30,4,22,25,54,21,56,59,6,63,57,62,11,36,20,34,44,52};
    record Session(boolean loggedIn,String imageKey,String subKey){}
    static Session session()throws Exception{
        JSONObject nav=new JSONObject(HttpAccess.api("https://api.bilibili.com/x/web-interface/nav").text());
        if(nav.optInt("code")!=0&&nav.optInt("code")!=-101)throw new IllegalArgumentException("B站暂时无法检查登录状态，请稍后重试");
        JSONObject data=nav.optJSONObject("data");JSONObject keys=data==null?null:data.optJSONObject("wbi_img");
        return new Session(data!=null&&data.optBoolean("isLogin"),keys==null?"":key(keys.optString("img_url")),keys==null?"":key(keys.optString("sub_url")));
    }
    private static String key(String url){
        try{String path=URI.create(url).getPath();String name=path.substring(path.lastIndexOf('/')+1);return name.substring(0,name.indexOf('.'));}catch(Exception e){return "";}
    }
    static String signedQuery(Map<String,String> params,String imageKey,String subKey,long epochSeconds)throws Exception{
        String source=imageKey+subKey;if(!source.matches("[a-fA-F0-9]{64}"))throw new IllegalArgumentException("B站播放校验信息暂不可用，请稍后重试");
        var mix=new StringBuilder();for(int i=0;i<32;i++)mix.append(source.charAt(MIX[i]));
        var sorted=new TreeMap<String,String>(params);sorted.put("wts",Long.toString(epochSeconds));var query=new StringBuilder();
        for(var entry:sorted.entrySet()){
            if(query.length()>0)query.append('&');query.append(encode(entry.getKey())).append('=').append(encode(entry.getValue().replaceAll("[!'()*]","")));
        }
        byte[] digest=MessageDigest.getInstance("MD5").digest((query.toString()+mix).getBytes(StandardCharsets.UTF_8));
        var hex=new StringBuilder();for(byte value:digest)hex.append(String.format(java.util.Locale.ROOT,"%02x",value&255));
        return query+"&w_rid="+hex;
    }
    private static String encode(String value){return URLEncoder.encode(value,StandardCharsets.UTF_8).replace("+","%20");}
    static JSONObject play(ShareLink link,long cid,Session session)throws Exception{
        var params=new TreeMap<String,String>();params.put(link.videoId().toLowerCase(java.util.Locale.ROOT).startsWith("av")?"avid":"bvid",link.videoId().toLowerCase(java.util.Locale.ROOT).startsWith("av")?link.videoId().substring(2):link.videoId());
        params.put("cid",Long.toString(cid));params.put("qn","127");params.put("fnval","4048");params.put("fourk","1");params.put("fnver","0");
        return new JSONObject(HttpAccess.api("https://api.bilibili.com/x/player/wbi/playurl?"+signedQuery(params,session.imageKey(),session.subKey(),System.currentTimeMillis()/1000)).text());
    }
}
