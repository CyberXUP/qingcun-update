package com.douyin.pocket;

import org.junit.Test;
import static org.junit.Assert.*;

public class LoginStateTest {
    @Test public void douyinUsesSelfAndTriesOtherCovers() throws Exception {
        var result=LoginState.parse("douyin","""
                {"status_code":0,"user":{"uid":"1234","nickname":"小北",
                  "avatar_thumb":{"url_list":["https://other.example/face","https://p3.douyinpic.com/a"]}},
                 "author":{"nickname":"作者"}}
                """);
        assertTrue(result.loggedIn());
        assertEquals("小北",result.profile().username());
        assertEquals("https://p3.douyinpic.com/a",result.profile().avatar());
    }

    @Test public void biliUsesNavigationAccountAndHttpsFace() throws Exception {
        var result=LoginState.parse("bili","""
                {"code":0,"data":{"isLogin":true,"uname":"晚风","face":"http://i0.hdslb.com/face.jpg"}}
                """);
        assertTrue(result.loggedIn());
        assertEquals("晚风",result.profile().username());
        assertEquals("https://i0.hdslb.com/face.jpg",result.profile().avatar());
    }

    @Test public void xhsGuestNeverGetsProfileEvenIfOtherFieldsArePresent() throws Exception {
        var result=LoginState.page("""
                {"known":true,"guest":true,"identified":true,"nickname":"旧账号","avatar":"https://sns-avatar.xhscdn.com/p"}
                """);
        assertEquals(LoginState.Status.LOGGED_OUT,result.status());
        assertEquals(LoginState.Profile.EMPTY,result.profile());
        var unknown=LoginState.page("{\"guest\":false,\"known\":true,\"nickname\":\"作者\"}");
        assertEquals(LoginState.Status.UNKNOWN,unknown.status());
        assertEquals(LoginState.Profile.EMPTY,unknown.profile());
    }

    @Test public void xhsPageAndApiHaveDifferentNamesForAvatar() throws Exception {
        var result=LoginState.page("""
                {"known":true,"guest":false,"identified":true,"nickname":"海风","avatar":"//sns-avatar.xhscdn.com/p"}
                """);
        var api=LoginState.parse("xhs","""
                {"success":true,"data":{"user_id":"abc","guest":false,"nickName":"海风","images":"https://sns-avatar.xhscdn.com/p"}}
                """);
        assertTrue(result.loggedIn());
        assertEquals(new LoginState.Profile("海风","https://sns-avatar.xhscdn.com/p"),result.profile());
        assertEquals(api.profile(),result.profile());
    }

    @Test public void missingFieldsAndExternalAvatarsAreOptional() throws Exception {
        var result=LoginState.parse("bili","""
                {"code":0,"data":{"isLogin":true,"uname":null,"face":"https://i0.hdslb.com.example.org/avatar.png"}}
                """);
        assertTrue(result.loggedIn());
        assertEquals(LoginState.Profile.EMPTY,result.profile());
        var missing=LoginState.parse("douyin","{\"status_code\":0,\"user\":{\"uid\":\"7\"}}");
        assertTrue(missing.loggedIn());
        assertEquals(LoginState.Profile.EMPTY,missing.profile());
    }

    @Test public void staleFieldsOnLoginFailureAreIgnored() throws Exception {
        var result=LoginState.parse("bili","""
                {"code":-101,"data":{"isLogin":false,"uname":"旧资料","face":"https://a.hdslb.com/old.jpg"}}
                """);
        assertEquals(LoginState.Status.LOGGED_OUT,result.status());
        assertEquals(LoginState.Profile.EMPTY,result.profile());
        assertEquals(LoginState.Profile.EMPTY,LoginState.parse("douyin",
                "{\"status_code\":2483,\"user\":{\"uid\":\"5\",\"nickname\":\"旧名字\"}}").profile());
    }
}
