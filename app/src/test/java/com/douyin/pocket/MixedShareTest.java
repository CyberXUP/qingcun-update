package com.douyin.pocket;

import static org.junit.Assert.*;
import java.util.List;
import org.junit.Test;

public final class MixedShareTest {
    @Test public void adjacentAndPunctuatedLinksRetainOrderAndParts() {
        String links = "抖音：https://v.douyin.com/TestCode03/https://b23.tv/TestCode04;"
                + "https://xhslink.com/a/TestCode05,https://www.bilibili.com/video/BV0000000000?p=3"
                + "\u200Bhttps://b23.tv/TestCode04";
        var result = ShareLink.extractAll(links, 51);
        assertEquals(List.of("douyin","bili","xhs","bili"),result.stream().map(ShareLink::platform).toList());
        assertEquals(3,result.get(3).page());
        assertEquals(2,ShareLink.extractAll(links,2).size());
    }

    @Test public void mixedCopiedCaptionsKeepTheNoteQuery() {
        String note = "https://www.xiaohongshu.com/explore/0123456789abcdef01234567?xsec_token=example&xsec_source=pc_share";
        var result = ShareLink.extractAll("分享"+note+"复制打开\u00a0https://bili2233.cn/TestCode06\n"
                +"https://v.douyin.com/TestCode03/。https://b23.tv.bad.example/foo",51);
        assertEquals(3,result.size());
        assertEquals(note,result.get(0).url());
    }
}
