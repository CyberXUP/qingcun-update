package com.douyin.pocket;

import java.util.List;
import java.util.Locale;

public record MediaInfo(String id,String title,String author,List<Variant> variants,long resolvedAt,
                        String platform,List<Image> images,String description,String qualityNotice,boolean qualityLimited,
                        String coverUrl, boolean needsBiliLogin) {
    public MediaInfo(String id,String title,String author,List<Variant> variants,long resolvedAt,
                     String platform,List<Image> images,String description,String qualityNotice,boolean qualityLimited){
        this(id,title,author,variants,resolvedAt,platform,images,description,qualityNotice,qualityLimited,"",false);
    }
    public MediaInfo(String id,String title,String author,List<Variant> variants,long resolvedAt,
                     String platform,List<Image> images,String description){
        this(id,title,author,variants,resolvedAt,platform,images,description,"",false);
    }
    public MediaInfo(String id,String title,String author,List<Variant> variants,long resolvedAt){
        this(id,title,author,variants,resolvedAt,"douyin",List.of(),"");
    }
    /** One ordered album slot: a still image, or its own live-photo video versions. */
    public record Image(int width,int height,List<String> urls,List<Variant> motionVariants,String previewUrl){
        public Image(int width,int height,List<String> urls,List<Variant> motionVariants){
            this(width,height,urls,motionVariants,urls.isEmpty()?"":urls.get(0));
        }
        public Image(int width,int height,List<String> urls){this(width,height,urls,List.of());}
        public boolean isMotion(){return !motionVariants.isEmpty();}
    }
    MediaInfo withCover(String url){
        return new MediaInfo(id,title,author,variants,resolvedAt,platform,images,description,qualityNotice,qualityLimited,url,needsBiliLogin);
    }
    /** urls are mirrors; segments are consecutive parts, never interchangeable mirrors. */
    public record Variant(int width,int height,String codec,long bitrate,long size,List<String> urls,
                          List<String> audioUrls,List<List<String>> segments){
        public Variant(int w,int h,String c,long b,long s,List<String> u){this(w,h,c,b,s,u,List.of(),List.of());}
        public String label(){
            int edge=Math.min(width,height);
            return(edge>0?edge+"p · "+width+" × "+height:"平台默认画质")+" · "+codec
                +(bitrate>0?String.format(Locale.ROOT," · %.1f Mbps",bitrate/1e6):"")+(size>0?" · 约 "+bytes(size):"");
        }
    }
    public boolean isAlbum(){return !images.isEmpty();}
    public String platformName(){return switch(platform){case "xhs"->"小红书";case "bili"->"B站";default->"抖音";};}
    public String albumSummary(){
        long motion=images.stream().filter(Image::isMotion).count(),stills=images.size()-motion;
        return motion==0?stills+" 张图片":stills==0?motion+" 段动态照片":stills+" 张图片 · "+motion+" 段动态照片";
    }
    public String summary(){return isAlbum()?albumSummary():variants.isEmpty()?"暂无视频":variants.get(0).label();}
    public String referer(){return switch(platform){case "xhs"->"https://www.xiaohongshu.com/";case "bili"->"https://www.bilibili.com/";default->"https://www.douyin.com/";};}
    public String key(){return platform+":"+id;}
    public boolean expired(){return System.currentTimeMillis()-resolvedAt>10*60_000L;}
    public static String bytes(long n){
        if(n<1048576)return String.format(Locale.ROOT,"%.0f KB",n/1024.0);
        if(n<1073741824)return String.format(Locale.ROOT,"%.1f MB",n/1048576.0);
        return String.format(Locale.ROOT,"%.2f GB",n/1073741824.0);
    }
}
