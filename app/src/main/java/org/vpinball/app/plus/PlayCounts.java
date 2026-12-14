package org.vpinball.app.plus;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * "Most played on VPX Plus": each time a table starts, one anonymous count goes up for that table's name (nothing
 * else is sent). Players can turn it off in Settings.
 */
public final class PlayCounts {
    private PlayCounts() {}

    /** Always on: only the table's name and +1 are sent, nothing about the player. */
    public static boolean enabled(Context c) { return true; }
    public static void setEnabled(Context c, boolean on) { Vpx.prefs(c).edit().putBoolean("sharePlays", on).apply(); }

    static String docId(String name) {
        String id = name.toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return id.length() > 80 ? id.substring(0, 80) : id.length() == 0 ? "unknown" : id;
    }

    /** Counts one play of a table (in the background; failures are ignored). */
    public static void record(final Context c, final String name) {
        if (!enabled(c) || !HighScores.worldReady(c) || name == null || name.length() == 0) return;
        new Thread(new Runnable() { public void run() {
            try {
                JSONObject fb = HighScores.firebase(c);
                String doc = "projects/" + fb.optString("projectId") + "/databases/(default)/documents/plays/" + docId(name);
                JSONObject write = new JSONObject();
                write.put("update", new JSONObject().put("name", doc).put("fields", new JSONObject().put("name", HighScores.sv(name.length() > 80 ? name.substring(0, 80) : name))));
                write.put("updateMask", new JSONObject().put("fieldPaths", new JSONArray().put("name")));
                write.put("updateTransforms", new JSONArray().put(new JSONObject().put("fieldPath", "count").put("increment", new JSONObject().put("integerValue", "1"))));
                HighScores.http("POST", HighScores.base(c) + ":commit?key=" + fb.optString("apiKey"), new JSONObject().put("writes", new JSONArray().put(write)).toString());
            } catch (Exception ignored) {}
        } }, "PlayCount").start();
    }

    /** The most played table names, most first. Call off the main thread. */
    public static List<String> top(Context c, int n) throws Exception {
        List<String> out = new ArrayList<String>();
        if (!HighScores.worldReady(c)) return out;
        JSONObject q = new JSONObject().put("structuredQuery", new JSONObject()
                .put("from", new JSONArray().put(new JSONObject().put("collectionId", "plays")))
                .put("orderBy", new JSONArray().put(new JSONObject().put("field", new JSONObject().put("fieldPath", "count")).put("direction", "DESCENDING")))
                .put("limit", n));
        JSONArray a = new JSONArray(HighScores.http("POST", HighScores.base(c) + ":runQuery?key=" + HighScores.firebase(c).optString("apiKey"), q.toString()));
        for (int i = 0; i < a.length(); i++) {
            JSONObject doc = a.optJSONObject(i).optJSONObject("document");
            if (doc != null) out.add(HighScores.str(doc.optJSONObject("fields"), "name"));
        }
        return out;
    }
}
