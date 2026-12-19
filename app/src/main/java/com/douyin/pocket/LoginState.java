package com.douyin.pocket;

import org.json.JSONArray;
import org.json.JSONObject;

/** Profile fields are display-only. Only the status summary is persisted by LoginSessions. */
final class LoginState {
    enum Status { UNKNOWN, CHECKING, LOGGED_IN, LOGGED_OUT }
    record Profile(String username,String avatar) {
        static final Profile EMPTY = new Profile("","");
    }
    record Result(Status status,String message,long checkedAt,Profile profile) {
        Result(Status status,String message,long checkedAt) {
            this(status,message,checkedAt,Profile.EMPTY);
        }
        boolean loggedIn() { return status==Status.LOGGED_IN; }
    }

    static Result result(Status status,String message) {
        return new Result(status,message,System.currentTimeMillis());
    }

    private static String text(JSONObject obj,String... fields) {
        for (String field:fields) {
            if (!(obj.opt(field) instanceof String value)) continue;
            String s=value.strip();
            if (!s.isEmpty() && !s.equalsIgnoreCase("null")) return s;
        }
        return "";
    }

    private static String image(String platform,String raw) {
        if (raw.isBlank() || raw.length()>4096) return "";
        if (raw.startsWith("//")) raw="https:"+raw;
        if (raw.startsWith("http://")) raw="https://"+raw.substring(7);
        try { return NetworkTargets.media(raw,platform,false).toString(); }
        catch (Exception ignored) { return ""; }
    }

    private static String avatar(String platform, JSONObject data) {
        String[] keys = switch (platform) {
            case "bili" -> new String[]{"face"};
            case "douyin" -> new String[]{"avatar_thumb","avatar_medium","avatar_larger","avatar_url"};
            default -> new String[]{"images","imageb","avatar","avatarUrl","avatar_url","image"};
        };
        for (String key : keys) {
            String value=image(platform,text(data,key));
            if (!value.isEmpty()) return value;
            JSONObject group=data.optJSONObject(key);
            JSONArray urls=group==null ? null : group.optJSONArray("url_list");
            if (urls==null) continue;
            for (int i=0;i<urls.length();i++) {
                value=image(platform,urls.optString(i,""));
                if (!value.isEmpty()) return value;
            }
        }
        return "";
    }

    private static Result signedIn(String platform,JSONObject data) {
        String name=text(data,"uname","nickname","nickName","nick_name","username")
                .replaceAll("[\\p{Cntrl}\\u202a-\\u202e\\u2066-\\u2069]","").strip();
        if (name.codePointCount(0,name.length())>80) name=name.substring(0,name.offsetByCodePoints(0,80));
        return new Result(Status.LOGGED_IN,"已登录",System.currentTimeMillis(),
                new Profile(name,avatar(platform,data)));
    }

    static Result parse(String platform,String json)throws Exception {
        JSONObject root=new JSONObject(json);
        if (platform.equals("bili")) {
            JSONObject data=root.optJSONObject("data");
            int code=root.optInt("code",-999);
            if (code==0 && data!=null && data.optBoolean("isLogin")) return signedIn(platform,data);
            if (code==-101 || data!=null && data.has("isLogin") && !data.optBoolean("isLogin"))
                return result(Status.LOGGED_OUT,"未登录或登录已失效");
        } else if (platform.equals("douyin")) {
            JSONObject user=root.optJSONObject("user");
            if (root.optInt("status_code",-999)==0 && user!=null && user.optString("uid").matches("[1-9][0-9]*"))
                return signedIn(platform,user);
            String message=root.optString("status_msg");
            if (message.contains("未登录") || message.contains("请先登录") || root.optInt("status_code")==2483)
                return result(Status.LOGGED_OUT,"未登录或登录已失效");
        } else if (platform.equals("xhs")) {
            JSONObject data=root.optJSONObject("data");
            if (root.optBoolean("success") && data!=null && data.has("guest")) {
                if (data.optBoolean("guest",true)) return result(Status.LOGGED_OUT,"当前为访客，尚未登录");
                if (!text(data,"user_id","userId").isEmpty()) return signedIn(platform,data);
            }
            String message=root.optString("msg",root.optString("message"));
            if (root.optInt("code")==-100 || message.contains("未登录") || message.contains("登录已过期"))
                return result(Status.LOGGED_OUT,"未登录或登录已失效");
        }
        return result(Status.UNKNOWN,"暂时无法确认，请打开登录页完成验证后重试");
    }

    static Result page(String json)throws Exception {
        JSONObject data=new JSONObject(json);
        if (data.optBoolean("known") && data.optBoolean("guest"))
            return result(Status.LOGGED_OUT,"当前为访客，尚未登录");
        if (data.optBoolean("known") && !data.optBoolean("guest",true) && data.optBoolean("identified"))
            return signedIn("xhs",data);
        return result(Status.UNKNOWN,"暂时无法确认，请打开登录页完成验证后重试");
    }
}
