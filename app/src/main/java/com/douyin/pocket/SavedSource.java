package com.douyin.pocket;

import org.json.JSONObject;
import org.json.JSONArray;
import org.json.JSONException;

/** The share page survives signed media URLs. A slot is an index in the original work. */
record SavedSource(ShareLink link, String key, int slot, String uri) {
    static SavedSource read(JSONObject row, String uri, boolean image, String lastLink) {
        String platform = row.optString("platform","douyin");
        String id = row.optString("id");
        var slots = row.optJSONObject("slots");
        int slot = slots == null ? -1 : slots.optInt(uri,-1);
        ShareLink link = ShareLink.fromUrl(row.optString("shareUrl"));
        if (link == null) link = ShareLink.fromUrl(lastLink);
        if (link == null || !platform.equals(link.platform())) {
            // Legacy library records only stored a platform and work ID.
            String url = switch (platform) {
                case "douyin" -> "https://www.douyin.com/" + (image || slot >= 0 ? "note/" : "video/") + id;
                case "xhs" -> "https://www.xiaohongshu.com/explore/" + id;
                case "bili" -> "https://www.bilibili.com/video/" + id.replace(":p","?p=");
                default -> "";
            };
            link = ShareLink.fromUrl(url);
        }
        return new SavedSource(link,platform+":"+id,slot,uri);
    }

    static void attach(JSONObject record, ShareLink link, int[] album, MediaInfo media) throws JSONException {
        if (link != null) record.put("shareUrl",link.url());
        if (album == null) return;
        JSONObject slots = new JSONObject();
        JSONArray uris = record.getJSONArray("uris");
        JSONObject images = new JSONObject();
        for (int i=0; i<album.length; i++) {
            String uri = uris.getString(i);
            slots.put(uri,album[i]);
            images.put(uri,!media.images().get(album[i]).isMotion());
        }
        record.put("slots",slots).put("imageSlots",images);
    }

    String replacedUri(MediaInfo media, int[] album) {
        if (!key.equals(media.key())) return null;
        if (slot < 0) return uri;
        if (album != null) for (int index : album) if (index == slot) return uri;
        return null;
    }

    int[] selection(MediaInfo media) {
        if (!media.isAlbum()) return null;
        if (slot >= 0 && slot < media.images().size()) return new int[]{slot};
        if (slot < 0 && media.images().size()==1) return new int[]{0};
        return null;
    }
}
