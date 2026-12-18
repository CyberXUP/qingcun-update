package com.douyin.pocket;

import static org.junit.Assert.*;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

public class DownloadUpgradeTest {
    @Test public void parsesMixedPlatformsAndDeduplicates() {
        var links = ShareLink.extractAll("抖音 https://v.douyin.com/TestCode03/。B站 https://bili2233.cn/TestCode01\n"
                + "小红书 https://www.xiaohongshu.com/explore/0123456789abcdef01234567?xsec_token=example "
                + "https://bili2233.cn/TestCode01", 10);
        assertEquals(List.of("douyin", "bili", "xhs"), links.stream().map(ShareLink::platform).toList());
        assertTrue(links.get(2).url().contains("xsec_token=example"));
    }

    @Test public void xhsSeparatesOriginalsFromWebPreviewsAndKeepsLiveClips() throws Exception {
        var note = new JSONObject("""
                {"imageList":[{"fileId":"notes/1040g00831e1s1234567",
                "urlDefault":"https://sns-webpic-qc.xhscdn.com/preview!nd_dft_wgth_webp_3"},
                {"infoList":[{"imageScene":"WB_DFT","url":"https://sns-webpic-qc.xhscdn.com/spectrum/r1/r2/1040g00831e1s7654321!nd_dft_wgth_webp_3?sign=test"}]},
                {"urlDefault":"https://sns-webpic-qc.xhscdn.com/preview!nd_dft_wgth_webp_3"},
                {"stream":{"h264":[{"masterUrl":"https://sns-video-bd.xhscdn.com/live.mp4"}]}}]}
                """);
        var entries = PlatformParser.xhs(note, "note").images();
        assertEquals(List.of("https://sns-img-bd.xhscdn.com/notes/1040g00831e1s1234567",
                "https://ci.xiaohongshu.com/notes/1040g00831e1s1234567?imageView2/format/png"),
                entries.get(0).urls());
        assertTrue(entries.get(0).previewUrl().contains("!nd_dft"));
        assertEquals("https://sns-img-bd.xhscdn.com/1040g00831e1s7654321", entries.get(1).urls().get(0));
        assertTrue(entries.get(2).urls().isEmpty());
        assertTrue(entries.get(3).isMotion());
    }

    @Test public void treatsSingleEntryVideoListsAsVideosInsteadOfEmptyResults() throws Exception {
        var douyin = MediaParser.parseJson("""
                {"aweme_id":"1000000000000000002","desc":"单视频",
                 "video_list":[{"video":{"width":720,"height":1280,
                   "play_addr":{"url_list":["https://v3.douyinvod.com/video.mp4"]},
                   "cover":{"url_list":["https://p3-pc-sign.douyinpic.com/cover.jpeg"]}}}]}
                """, "1000000000000000002");
        assertNotNull(douyin);
        assertFalse(douyin.isAlbum());
        assertEquals(1, douyin.variants().size());
        assertEquals(1280, douyin.variants().get(0).height());

        var xhs = PlatformParser.xhs(new JSONObject("""
                {"type":"video","title":"单条小红书视频","videoList":[
                  {"width":1080,"height":1920,"url":"https://sns-video-bd.xhscdn.com/video.mp4",
                   "coverUrl":"https://sns-img-bd.xhscdn.com/cover.jpeg"}]}
                """), "note-id");
        assertNotNull(xhs);
        assertFalse(xhs.isAlbum());
        assertEquals("xhs", xhs.platform());
        assertEquals(1, xhs.variants().size());
        assertEquals(1920, xhs.variants().get(0).height());
        assertTrue(xhs.coverUrl().contains("cover.jpeg"));
    }

    @Test public void downloadCardSignatureChangesWhenResolutionMessageChanges() {
        var link = ShareLink.ofId("1000000000000000002");
        var before = DownloadRows.rowKey(link, BatchDownloads.State.WAITING, "正在解析", null, null);
        var after = DownloadRows.rowKey(link, BatchDownloads.State.FAILED, "已暂停，等待继续", null, null);
        assertNotEquals(before, after);
    }

    @Test public void latestParsedRowAppearsFirstInTheDownloadList() {
        var first = new BatchDownloads.Row(ShareLink.ofId("1000000000000000002"), BatchDownloads.Mode.MANUAL, true);
        var middle = new BatchDownloads.Row(ShareLink.ofId("1000000000000000000"), BatchDownloads.Mode.MANUAL, true);
        var latest = new BatchDownloads.Row(ShareLink.ofId("1000000000000000001"), BatchDownloads.Mode.MANUAL, true);
        first.displayOrder = DownloadOrder.next();
        middle.displayOrder = DownloadOrder.next();
        latest.displayOrder = DownloadOrder.next();

        assertEquals(List.of(latest, middle, first), DownloadRows.newestFirst(
                List.of(first, latest, middle), row -> row.displayOrder));
    }

    @Test public void estimatesRemainingFromBytesTransferredInCurrentAttempt() {
        assertEquals("约剩 10 秒", DownloadService.remaining(1_000_000, 100_000, 1000));
        assertEquals("约剩 1 分 5 秒", DownloadService.remaining(65_000, 1_000, 1000));
        assertEquals("传输完成", DownloadService.remaining(0, 1000, 500));
    }
}
