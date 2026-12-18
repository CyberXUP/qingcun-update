package com.douyin.pocket;

import static org.junit.Assert.*;

import java.net.URI;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

public class BiliShareLinkTest {
    @Test public void copiedShareTextIsRecognizedAndCanBeRequested() {
        ShareLink link = ShareLink.extract("【示例作品-哔哩哔哩】 https://bili2233.cn/TestCode01。");
        assertNotNull(link);
        assertEquals("bili", link.platform());
        assertEquals("https://bili2233.cn/TestCode01", link.url());
        assertEquals("", link.videoId());
        assertEquals("bili", NetworkTargets.pagePlatform(URI.create(link.url()), false));
    }

    @Test public void acceptsBareAndLegacyShortLinks() {
        assertEquals("https://bili2233.cn/TestCode02",
                ShareLink.extract("分享 BILI2233.CN/TestCode02").url());
        assertEquals("https://b23.tv/TestCode01", ShareLink.extract("b23.tv/TestCode01").url());
    }

    @Test public void resolvesVideoPageAndKeepsSelectedPart() {
        ShareLink link = ShareLink.fromUrl("https://www.bilibili.com/video/BV0000000000/?p=2&share_source=COPY");
        assertEquals("BV0000000000", link.videoId());
        assertEquals(2, link.page());
    }

    @Test public void requiresTheExactShareHostAndAValidShortCode() {
        assertNull(ShareLink.extract("https://bili2233.cn.example.org/TestCode01"));
        assertNull(ShareLink.extract("https://bili2233.cn/"));
        assertEquals("", NetworkTargets.pagePlatform(URI.create("https://other.bili2233.cn/TestCode01"), false));
    }

    @Test public void keepsStandardHttpsMirrorsForVideoAndAudio() throws Exception {
        var link = ShareLink.fromUrl("https://www.bilibili.com/video/BV0000000000");
        var meta = new JSONObject().put("bvid", link.videoId());
        var play = new JSONObject("""
            {"dash":{
              "video":[{"id":32,"width":854,"height":480,"codecs":"avc1",
                "base_url":"https://edge.mcdn.bilivideo.cn:8082/v.m4s",
                "backup_url":["https://sample.edge.mountaintoys.cn:4483/v.m4s",
                  "https://upos-sz-mirrorcoso1.bilivideo.com/v.m4s"]}],
              "audio":[{"bandwidth":200,"codecs":"mp4a",
                "baseUrl":"https://edge.mcdn.bilivideo.cn:8082/a.m4s"},
                {"bandwidth":100,"codecs":"mp4a",
                 "baseUrl":"https://edge.mcdn.bilivideo.cn:8082/a.m4s",
                 "backupUrl":["https://upos-sz-estgoss.bilivideo.com/a.m4s"]}]}}
            """);
        var variant = PlatformParser.bili(meta, play, link).variants().get(0);
        assertEquals(List.of("https://upos-sz-mirrorcoso1.bilivideo.com/v.m4s"), variant.urls());
        assertEquals(List.of("https://upos-sz-estgoss.bilivideo.com/a.m4s"), variant.audioUrls());
    }

    @Test public void keepsAnOfficialMirrorForEachProgressiveSegment() throws Exception {
        var link = ShareLink.fromUrl("https://www.bilibili.com/video/BV0000000000");
        var meta = new JSONObject().put("bvid", link.videoId());
        var play = new JSONObject("""
            {"durl":[
              {"url":"https://sample.edge.mountaintoys.cn:4483/first.mp4",
               "backup_url":["https://upos-sz-mirrorhwo1.bilivideo.com/first.mp4"]},
              {"url":"https://upos-sz-mirrorhw.bilivideo.com/second.mp4","backup_url":[]}]}
            """);
        var variant = PlatformParser.bili(meta, play, link).variants().get(0);
        assertEquals(List.of(List.of("https://upos-sz-mirrorhwo1.bilivideo.com/first.mp4",
                        "https://upos-sz-mirrorcoso1.bilivideo.com/first.mp4"),
                List.of("https://upos-sz-mirrorhw.bilivideo.com/second.mp4",
                        "https://upos-sz-mirrorcoso1.bilivideo.com/second.mp4")), variant.segments());
        play.getJSONArray("durl").getJSONObject(0).remove("backup_url");
        var error = assertThrows(IllegalArgumentException.class, () -> PlatformParser.bili(meta, play, link));
        assertTrue(error.getMessage().contains("B站暂未提供可用的下载线路"));
    }
}
