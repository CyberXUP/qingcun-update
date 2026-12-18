package com.douyin.pocket;

import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class SavedHistory {
    private SavedHistory() {}

    static JSONArray files(JSONObject row) {
        var uris = row.optJSONArray("uris");
        return uris == null || uris.length()==0 ? new JSONArray().put(row.optString("uri")) : uris;
    }

    // Edit a fresh history snapshot so a replacement and its removal share one preferences write.
    static JSONArray without(JSONArray history, Set<String> targets) throws JSONException {
        var out = new JSONArray();
        for (int i=0; i<history.length(); i++) {
            var row = history.optJSONObject(i);
            if (row == null) continue;
            var all = files(row);
            var keep = new JSONArray();
            for (int k=0; k<all.length(); k++) {
                String uri = all.optString(k);
                if (!targets.contains(uri)) keep.put(uri);
                else for (String key : List.of("slots","imageSlots")) {
                    var metadata = row.optJSONObject(key);
                    if (metadata != null) metadata.remove(uri);
                }
            }
            if (keep.length()==0) continue;
            if (targets.contains(row.optString("uri"))) {
                String first = keep.getString(0);
                row.put("uri",first).remove("mime");
                var images = row.optJSONObject("imageSlots");
                if (images != null && images.has(first))
                    row.put("mime",images.optBoolean(first) ? "image/*" : "video/mp4");
            }
            out.put(row.put("uris",keep));
        }
        return out;
    }
}
