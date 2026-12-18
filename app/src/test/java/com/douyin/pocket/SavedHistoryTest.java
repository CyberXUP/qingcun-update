package com.douyin.pocket;

import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class SavedHistoryTest {
    @Test public void restoringOneAlbumFilePreservesOtherSlotsAndIndependentCopies() throws Exception {
        var photo = new MediaInfo.Image(80,90,List.of("image"));
        var album = new MediaInfo("123456789","test","",List.of(),0,"douyin",List.of(photo,photo,photo),"");
        var row = new JSONObject().put("id",album.id()).put("uri","old")
                .put("uris",new JSONArray().put("old").put("other"));
        SavedSource.attach(row,null,new int[]{0,2},album);
        var target = SavedSource.read(row,"old",true,"");
        assertNull(target.replacedUri(album,new int[]{2}));
        String old = target.replacedUri(album,new int[]{0});
        var duplicate = new JSONObject().put("id",album.id()).put("uri","separate");
        var result = SavedHistory.without(new JSONArray().put(row).put(duplicate),Set.of(old));
        assertEquals(2,result.length());
        var kept = result.getJSONObject(0);
        assertEquals("other",kept.getString("uri"));
        assertEquals(1,kept.getJSONArray("uris").length());
        assertEquals(2,kept.getJSONObject("slots").getInt("other"));
        assertFalse(kept.getJSONObject("imageSlots").has("old"));
        assertEquals("separate",result.getJSONObject(1).getString("uri"));
    }
}
