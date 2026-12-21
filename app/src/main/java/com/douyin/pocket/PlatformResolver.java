package com.douyin.pocket;

import org.json.JSONObject;

final class PlatformResolver {
    record Result(ShareLink link,MediaInfo media){}
    static Result resolve(ShareLink input)throws Exception {
        return resolve(input, ignored -> false);
    }

    static Result resolve(ShareLink input, java.util.function.Predicate<ShareLink> alreadySaved)throws Exception {
        return resolve(input,alreadySaved,() -> true);
    }

    static Result resolve(ShareLink input, java.util.function.Predicate<ShareLink> alreadySaved,
                          java.util.function.BooleanSupplier current) throws Exception {
        return retryRead(() -> resolveOnce(input,alreadySaved),current);
    }

    static <T> T retryRead(java.util.concurrent.Callable<T> read,
                           java.util.function.BooleanSupplier current) throws Exception {
        MediaMirrors.Ready check = () -> {
            if (!current.getAsBoolean() || Thread.currentThread().isInterrupted())
                throw new java.io.InterruptedIOException("解析已取消");
        };
        check.await();
        try { return read.call(); }
        catch (java.io.IOException e) {
            if (!FailureKind.classify(e).temporary()) throw e;
            MediaMirrors.backoff(1,check);
            check.await();
            return read.call();
        }
    }

    static boolean needsWeb(ShareLink target,String problem) {
        return !target.videoId().isEmpty() && FailureKind.message(problem) != FailureKind.LIMITED
                && !problem.contains("B站暂未提供可用的下载线路") && !problem.contains("加密播放")
                && FailureKind.message(problem) != FailureKind.TLS;
    }

    private static Result resolveOnce(ShareLink input, java.util.function.Predicate<ShareLink> alreadySaved)throws Exception {
        ShareLink link=input;HttpAccess.Response response=null;
        if(input.videoId().isEmpty()){
            response=HttpAccess.page(input.url());link=ShareLink.fromUrl(response.url());
            if(link==null||link.videoId().isEmpty()){
                if(input.platform().equals("douyin")){
                    var id=java.util.regex.Pattern.compile("\"itemId\"\\s*:\\s*\"(\\d{8,25})\"").matcher(response.text());
                    if(id.find())link=ShareLink.ofId(id.group(1));
                }
                if(link==null||link.videoId().isEmpty())throw new IllegalArgumentException("分享链接没有指向可访问的作品，可能需要登录或链接已失效");
            }
        }
        if(!link.platform().equals(input.platform()))throw new IllegalArgumentException("分享链接跳转的平台不一致，请重新复制");
        if (alreadySaved.test(link)) return new Result(link, null);
        if(link.platform().equals("bili"))return new Result(link,bili(link));
        if(response==null)response=HttpAccess.page(link.platform().equals("douyin")?
            "https://www.iesdouyin.com/share/video/"+link.videoId()+"/":link.url());
        try{return new Result(link,PlatformParser.parseHtml(response.text(),link));}
        catch(MediaParser.MotionUnavailableException e){return new Result(link,null);}
    }
    private static MediaInfo bili(ShareLink link)throws Exception {
        String key=link.videoId().toLowerCase().startsWith("av")?"aid="+link.videoId().substring(2):"bvid="+link.videoId();
        JSONObject response=new JSONObject(HttpAccess.api("https://api.bilibili.com/x/web-interface/view?"+key).text());
        check(response);
        JSONObject meta=response.getJSONObject("data");long cid=meta.optLong("cid");
        var pages=meta.optJSONArray("pages");
        if(pages!=null){
            if(link.page()>pages.length())throw new IllegalArgumentException("此B站视频没有这个分P");
            cid=pages.getJSONObject(link.page()-1).getLong("cid");
        }
        BiliApi.Session session=BiliApi.session();
        JSONObject play=BiliApi.play(link,cid,session);
        check(play);
        return PlatformParser.bili(meta,play.getJSONObject("data"),link,session.loggedIn());
    }
    private static void check(JSONObject response)throws Exception {
        int code=response.optInt("code");
        if(code!=0)throw new IllegalArgumentException(code==-104||code==-101?"B站需要登录，请在悬浮面板完成登录后重试":
                code==-412?"B站请求受限，请稍后重试":"B站返回："+response.optString("message","作品不可访问"));
    }
}
