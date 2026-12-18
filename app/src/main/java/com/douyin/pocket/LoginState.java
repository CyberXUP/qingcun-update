package com.douyin.pocket;

import org.json.JSONObject;

/** Account status only. No account names, identifiers or cookies are retained. */
final class LoginState {
    enum Status { UNKNOWN, CHECKING, LOGGED_IN, LOGGED_OUT }
    record Result(Status status,String message,long checkedAt){
        boolean loggedIn(){return status==Status.LOGGED_IN;}
    }
    static Result result(Status status,String message){return new Result(status,message,System.currentTimeMillis());}
    static Result parse(String platform,String json)throws Exception{
        JSONObject root=new JSONObject(json);
        if(platform.equals("bili")){
            JSONObject data=root.optJSONObject("data");
            if(root.optInt("code",-999)==0&&data!=null&&data.optBoolean("isLogin"))return result(Status.LOGGED_IN,"已登录");
            if(root.optInt("code",-999)==-101||data!=null&&data.has("isLogin")&&!data.optBoolean("isLogin"))return result(Status.LOGGED_OUT,"未登录或登录已失效");
        }else if(platform.equals("douyin")){
            JSONObject user=root.optJSONObject("user");
            if(root.optInt("status_code",-999)==0&&user!=null&&user.optString("uid").matches("[1-9][0-9]*"))return result(Status.LOGGED_IN,"已登录");
            String message=root.optString("status_msg");
            if(message.contains("未登录")||message.contains("请先登录")||root.optInt("status_code")==2483)return result(Status.LOGGED_OUT,"未登录或登录已失效");
        }else if(platform.equals("xhs")){
            JSONObject data=root.optJSONObject("data");
            if(root.optBoolean("success")&&data!=null&&data.has("guest")){
                if(data.optBoolean("guest",true))return result(Status.LOGGED_OUT,"当前为访客，尚未登录");
                if(!data.optString("user_id",data.optString("userId")).isBlank())return result(Status.LOGGED_IN,"已登录");
            }
            String message=root.optString("msg",root.optString("message"));
            if(root.optInt("code")==-100||message.contains("未登录")||message.contains("登录已过期"))return result(Status.LOGGED_OUT,"未登录或登录已失效");
        }
        return result(Status.UNKNOWN,"暂时无法确认，请打开登录页完成验证后重试");
    }
    static Result page(String json)throws Exception{
        JSONObject data=new JSONObject(json);
        if(data.optBoolean("known")&&data.optBoolean("guest"))return result(Status.LOGGED_OUT,"当前为访客，尚未登录");
        if(data.optBoolean("known")&&!data.optBoolean("guest",true)&&data.optBoolean("identified"))return result(Status.LOGGED_IN,"已登录");
        return result(Status.UNKNOWN,"暂时无法确认，请打开登录页完成验证后重试");
    }
}
