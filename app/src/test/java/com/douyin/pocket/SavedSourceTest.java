package com.douyin.pocket;

import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class SavedSourceTest {
    @Test public void selectedAlbumSlotsSurviveRemovalAndNewerLinks() throws Exception {
        var image = new MediaInfo.Image(50,50,List.of("a"));
        var media = new MediaInfo("123456789","test","",List.of(),0,"douyin",
                List.of(image,image,image,image,image),"");
        var src = ShareLink.fromUrl("https://v.douyin.com/TestCode07/");
        var row = new JSONObject().put("platform","douyin").put("id",media.id())
                .put("uris",new JSONArray().put("content://photo/2").put("content://photo/5"));
        SavedSource.attach(row,src,new int[]{1,4},media);
        row.getJSONArray("uris").remove(0);
        var restored = SavedSource.read(new JSONObject(row.toString()),"content://photo/5",true,"https://v.douyin.com/TestCode08/");
        assertEquals(src,restored.link());
        assertArrayEquals(new int[]{4},restored.selection(media));
        var legacy = SavedSource.read(new JSONObject().put("id",media.id()),"content://photo/2",true,"");
        assertEquals("https://www.douyin.com/note/123456789",legacy.link().url());
        assertNull(legacy.selection(media));
    }

    @Test public void keepsBiliPageAndXhsQuery() throws Exception {
        var row = new JSONObject().put("platform","bili").put("id","BV0000000000:p4");
        assertEquals(4,SavedSource.read(row,"a",false,"").link().page());
        String share = "https://www.xiaohongshu.com/explore/0123456789abcdef01234567?xsec_token=example";
        row.put("platform","xhs").put("id","0123456789abcdef01234567").put("shareUrl",share);
        assertEquals(share,SavedSource.read(row,"b",true,"").link().url());
    }
}
