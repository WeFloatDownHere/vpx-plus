package org.vpinball.app.plus;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * High scores.
 *
 *  - The machine's own high score table is read from the ROM's saved memory (the .nv file PinMAME writes when a
 *    game ends), using the open pinmame-nvram-maps database (ODbL v1.0, Tom Collins and contributors). So a score
 *    is never typed in: it is what the machine recorded.
 *  - Before a game the table is remembered; after it, any new entry is offered to the player: keep it in "My
 *    scores" on this phone and/or post it to the world board everyone using VPX Plus sees.
 *  - The world board lives in a Firebase (Cloud Firestore) project; its keys are in assets/firebase.json. Without
 *    that file the world board is simply not offered.
 */
public final class HighScores {
    private HighScores() {}

    public static final class Entry {
        public String label = "", initials = "";
        public long score;
        String key() { return label + "|" + initials + "|" + score; }
    }

    public static final class Posted {
        public String initials = "", name = "", label = "";
        public long score, at;
    }

    // ================================================================== reading the machine's table
    private static JSONObject maps;

    static synchronized JSONObject maps(Context c) {
        if (maps != null) return maps;
        try { maps = new JSONObject(new String(RomCheck.readAll(c.getAssets().open("hiscore_maps.json")), "UTF-8")); }
        catch (Exception e) { maps = new JSONObject(); }
        return maps;
    }

    static JSONObject mapFor(Context c, String rom) {
        JSONObject m = maps(c);
        JSONObject roms = m.optJSONObject("roms");
        if (roms == null || rom == null || !roms.has(rom.toLowerCase(Locale.US))) return null;
        JSONArray all = m.optJSONArray("maps");
        return all == null ? null : all.optJSONObject(roms.optInt(rom.toLowerCase(Locale.US)));
    }

    /** True when VPX Plus knows where this ROM keeps its high scores. */
    public static boolean supported(Context c, String rom) { return mapFor(c, rom) != null; }

    static File nvFile(Context c, String rom) {
        for (File pm : Vpx.pinmameDirs(c)) {
            File nv = Vpx.childCI(Vpx.childCI(pm, "nvram"), rom + ".nv");
            if (nv != null && nv.isFile()) return nv;
        }
        return null;
    }

    /** The machine's current high score table, or null (no map for this ROM, or it has never been played). */
    public static List<Entry> read(Context c, String rom) {
        try {
            JSONObject map = mapFor(c, rom);
            File f = map == null ? null : nvFile(c, rom);
            if (f == null) return null;
            byte[] nv = RomCheck.readAll(new java.io.FileInputStream(f));
            JSONObject plat = maps(c).optJSONObject("platforms").optJSONObject(map.optString("p"));
            if (plat == null) return null;
            Layout lay = new Layout(plat);
            String charMap = map.optString("cm", null);
            JSONArray hs = map.optJSONArray("hs");
            List<Entry> out = new ArrayList<Entry>();
            for (int i = 0; i < hs.length(); i++) {
                JSONObject h = hs.optJSONObject(i);
                Entry e = new Entry();
                e.label = h.optString("lb");
                Long s = lay.number(nv, h.optJSONObject("sc"));
                if (s == null || s <= 0) continue;
                e.score = s;
                JSONObject in = h.optJSONObject("in");
                if (in != null) {
                    String ini = lay.text(nv, in, charMap);
                    String def = in.optString("d", null);
                    if (ini == null || (def != null && ini.equals(def.trim()))) ini = "";
                    e.initials = ini;
                }
                out.add(e);
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** The machine's memory layout: CPU addresses to positions in the .nv file. */
    static final class Layout {
        final int[][] regions; // address, size, nibble (0 both, 1 low, 2 high), file offset
        final boolean little;

        Layout(JSONObject plat) {
            little = "little".equals(plat.optString("e"));
            JSONArray r = plat.optJSONArray("r");
            regions = new int[r.length()][];
            int off = 0;
            for (int i = 0; i < r.length(); i++) {
                JSONArray a = r.optJSONArray(i);
                String n = a.optString(2);
                regions[i] = new int[]{a.optInt(0), a.optInt(1), "low".equals(n) ? 1 : "high".equals(n) ? 2 : 0, off};
                off += a.optInt(1);
            }
        }

        /** The values (bytes, or nibbles on 4-bit memory) a descriptor covers. */
        int[] values(byte[] nv, JSONObject d) {
            int[] addr;
            JSONArray o = d.optJSONArray("o");
            if (o != null) {
                addr = new int[o.length()];
                for (int i = 0; i < addr.length; i++) addr[i] = o.optInt(i);
            } else {
                int s = d.optInt("s", -1), l = d.optInt("l", 1);
                if (s < 0) return null;
                addr = new int[l];
                for (int i = 0; i < l; i++) addr[i] = s + i;
            }
            String forced = d.optString("n", "");
            int mask = d.optInt("m", 0xFF);
            int[] out = new int[addr.length];
            for (int i = 0; i < addr.length; i++) {
                int[] reg = null;
                for (int[] r : regions) if (addr[i] >= r[0] && addr[i] < r[0] + r[1]) { reg = r; break; }
                if (reg == null) return null;
                int pos = reg[3] + addr[i] - reg[0];
                if (pos >= nv.length) return null;
                int v = nv[pos] & 0xFF & mask;
                int nib = forced.equals("low") ? 1 : forced.equals("high") ? 2 : forced.equals("both") ? 0 : reg[2];
                out[i] = nib == 1 ? v & 0xF : nib == 2 ? (v >> 4) & 0xF : v;
                if (i == 0) out = withNibbleFlag(out, nib);
            }
            return out;
        }

        private int nibbleOfLast;
        private int[] withNibbleFlag(int[] a, int nib) { nibbleOfLast = nib; return a; }

        Long number(byte[] nv, JSONObject d) {
            if (d == null) return null;
            int[] v = values(nv, d);
            if (v == null) return null;
            boolean nibbles = nibbleOfLast != 0;
            boolean le = d.has("e") ? "little".equals(d.optString("e")) : little;
            if (le) { for (int i = 0, j = v.length - 1; i < j; i++, j--) { int t = v[i]; v[i] = v[j]; v[j] = t; } }
            long n = 0;
            String enc = d.optString("enc");
            if (enc.equals("bcd")) {
                for (int x : v) {
                    if (nibbles) n = n * 10 + (x > 9 ? 0 : x);
                    else {
                        int hi = (x >> 4) & 0xF, lo = x & 0xF;
                        n = n * 100 + (hi > 9 ? 0 : hi) * 10 + (lo > 9 ? 0 : lo);
                    }
                }
            } else if (enc.equals("int")) {
                for (int x : v) n = n * (nibbles ? 16 : 256) + x;
            } else return null;
            if (d.has("x")) n = Math.round(n * d.optDouble("x", 1));
            return n;
        }

        String text(byte[] nv, JSONObject d, String charMap) {
            int[] v = values(nv, d);
            if (v == null) return null;
            List<Integer> chars = new ArrayList<Integer>();
            if (nibbleOfLast != 0) { for (int i = 0; i + 1 < v.length; i += 2) chars.add((v[i] << 4) | v[i + 1]); }
            else for (int x : v) chars.add(x);
            String nul = d.optString("z", "ignore");
            StringBuilder sb = new StringBuilder();
            for (int ch : chars) {
                if (charMap != null && charMap.length() > 0) {
                    if (ch < charMap.length()) sb.append(charMap.charAt(ch));
                    continue;
                }
                if (ch == 0) { if (nul.equals("ignore")) continue; else break; }
                if (ch >= 32 && ch < 127) sb.append((char) ch);
            }
            return sb.toString().trim();
        }
    }

    // ================================================================== before and after a game
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("hiscores", Context.MODE_PRIVATE); }

    /** Remembers the machine's table before a game, to spot new entries afterwards. */
    public static void beforePlay(Context c, String rom) {
        if (rom == null || rom.length() == 0 || !supported(c, rom)) return;
        List<Entry> now = read(c, rom);
        SharedPreferences.Editor e = prefs(c).edit();
        if (now == null) e.remove("before:" + rom); else e.putString("before:" + rom, keys(now));
        e.apply();
    }

    static String keys(List<Entry> l) {
        StringBuilder sb = new StringBuilder();
        for (Entry e : l) sb.append(e.key()).append('\n');
        return sb.toString();
    }

    /** Entries that weren't in the table before the game. Empty when nothing new (or no table to compare with). */
    static List<Entry> newSince(Context c, String rom) {
        List<Entry> out = new ArrayList<Entry>();
        String before = prefs(c).getString("before:" + rom, null);
        prefs(c).edit().remove("before:" + rom).apply();
        if (before == null) return out;
        List<String> old = new ArrayList<String>(java.util.Arrays.asList(before.split("\n")));
        List<Entry> now = read(c, rom);
        if (now == null) return out;
        for (Entry e : now) {
            if (!old.remove(e.key())) out.add(e);
        }
        return out;
    }

    /** After a game: offers any new high score. Call from the screen the player comes back to. */
    public static void afterPlay(final Activity a, final String rom, final String table) {
        if (rom == null || rom.length() == 0 || !supported(a, rom)) return;
        final Handler ui = new Handler(Looper.getMainLooper());
        ui.postDelayed(new Runnable() { public void run() {
            new Thread(new Runnable() { public void run() {
                final List<Entry> fresh = newSince(a, rom);
                if (fresh.isEmpty()) return;
                ui.post(new Runnable() { public void run() {
                    if (!a.isFinishing()) offer(a, rom, table, fresh, true);
                } });
            } }, "HighScores").start();
        } }, 1500); // the machine's memory is written as the game closes
    }

    // ================================================================== the player's own board
    public static void addLocal(Context c, String rom, Entry e, String initials) {
        try {
            JSONArray a = new JSONArray(prefs(c).getString("local:" + rom, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && o.optLong("score") == e.score && o.optString("initials").equals(initials)) return; // already there
            }
            JSONObject o = new JSONObject();
            o.put("initials", initials).put("score", e.score).put("label", e.label).put("at", System.currentTimeMillis());
            a.put(o);
            prefs(c).edit().putString("local:" + rom, a.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static List<Posted> local(Context c, String rom) {
        List<Posted> out = new ArrayList<Posted>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("local:" + rom, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                Posted p = new Posted();
                p.initials = o.optString("initials");
                p.score = o.optLong("score");
                p.label = o.optString("label");
                p.at = o.optLong("at");
                out.add(p);
            }
        } catch (Exception ignored) {}
        sort(out);
        return out;
    }

    static void sort(List<Posted> l) {
        Collections.sort(l, new Comparator<Posted>() { public int compare(Posted x, Posted y) { return Long.compare(y.score, x.score); } });
    }

    // ================================================================== the world board (Cloud Firestore)
    private static JSONObject fb;
    private static boolean fbLoaded;

    static synchronized JSONObject firebase(Context c) {
        if (fbLoaded) return fb;
        fbLoaded = true;
        try {
            JSONObject o = new JSONObject(new String(RomCheck.readAll(c.getAssets().open("firebase.json")), "UTF-8"));
            if (o.optString("apiKey").length() > 0 && o.optString("projectId").length() > 0) fb = o;
        } catch (Exception ignored) {}
        return fb;
    }

    /** True when this build has a world board. */
    public static boolean worldReady(Context c) { return firebase(c) != null; }

    static String base(Context c) {
        return "https://firestore.googleapis.com/v1/projects/" + firebase(c).optString("projectId") + "/databases/(default)/documents";
    }

    static String device(Context c) {
        String d = prefs(c).getString("device", null);
        if (d == null) { d = UUID.randomUUID().toString(); prefs(c).edit().putString("device", d).apply(); }
        return d;
    }

    /** Posts a score to the world board. Returns null when done, else a message. Call off the main thread. */
    public static String post(Context c, String rom, String game, Entry e, String initials, String name) {
        if (!worldReady(c)) return "The world board isn't set up in this version.";
        try {
            String id = UUID.randomUUID().toString().replace("-", "");
            String docName = "projects/" + firebase(c).optString("projectId") + "/databases/(default)/documents/scores/" + id;
            JSONObject f = new JSONObject();
            f.put("rom", sv(rom.toLowerCase(Locale.US)));
            f.put("game", sv(game.length() > 60 ? game.substring(0, 60) : game));
            f.put("initials", sv(initials));
            f.put("name", sv(name));
            f.put("label", sv(e.label.length() > 24 ? e.label.substring(0, 24) : e.label));
            f.put("score", new JSONObject().put("integerValue", String.valueOf(e.score)));
            f.put("device", sv(device(c)));
            JSONObject write = new JSONObject();
            write.put("update", new JSONObject().put("name", docName).put("fields", f));
            write.put("updateTransforms", new JSONArray().put(new JSONObject().put("fieldPath", "at").put("setToServerValue", "REQUEST_TIME")));
            write.put("currentDocument", new JSONObject().put("exists", false));
            JSONObject body = new JSONObject().put("writes", new JSONArray().put(write));
            http("POST", base(c) + ":commit?key=" + firebase(c).optString("apiKey"), body.toString());
            return null;
        } catch (Exception ex) {
            return "Couldn't post the score: " + ex.getMessage();
        }
    }

    static JSONObject sv(String s) throws Exception { return new JSONObject().put("stringValue", s); }

    /** The world board for a ROM, best first. Call off the main thread. Throws when offline. */
    public static List<Posted> world(Context c, String rom) throws Exception {
        List<Posted> out = new ArrayList<Posted>();
        if (!worldReady(c)) return out;
        JSONObject q = new JSONObject().put("structuredQuery", new JSONObject()
                .put("from", new JSONArray().put(new JSONObject().put("collectionId", "scores")))
                .put("where", new JSONObject().put("fieldFilter", new JSONObject()
                        .put("field", new JSONObject().put("fieldPath", "rom"))
                        .put("op", "EQUAL")
                        .put("value", sv(rom.toLowerCase(Locale.US)))))
                .put("limit", 500));
        String r = http("POST", base(c) + ":runQuery?key=" + firebase(c).optString("apiKey"), q.toString());
        JSONArray a = new JSONArray(r);
        for (int i = 0; i < a.length(); i++) {
            JSONObject doc = a.optJSONObject(i).optJSONObject("document");
            if (doc == null) continue;
            JSONObject f = doc.optJSONObject("fields");
            Posted p = new Posted();
            p.initials = str(f, "initials");
            p.name = str(f, "name");
            p.label = str(f, "label");
            try { p.score = Long.parseLong(f.optJSONObject("score").optString("integerValue", "0")); } catch (Exception ignored) {}
            out.add(p);
        }
        sort(out);
        return out;
    }

    static String str(JSONObject f, String k) {
        JSONObject o = f == null ? null : f.optJSONObject(k);
        return o == null ? "" : o.optString("stringValue", "");
    }

    static String http(String method, String url, String body) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(15000);
        h.setRequestMethod(method);
        h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        if (body != null) {
            h.setDoOutput(true);
            OutputStream o = h.getOutputStream();
            o.write(body.getBytes("UTF-8"));
            o.close();
        }
        int code = h.getResponseCode();
        InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream();
        String r = in == null ? "" : new String(RomCheck.readAll(in), "UTF-8");
        if (code >= 400) {
            String msg = r;
            try { msg = new JSONObject(r).optJSONObject("error").optString("message", r); } catch (Exception ignored) {}
            throw new Exception(code == 403 ? "the board refused it" : msg.length() > 120 ? msg.substring(0, 120) : msg);
        }
        return r;
    }

    // ================================================================== screens
    static String fmt(long v) { return NumberFormat.getIntegerInstance(Locale.US).format(v); }

    /** "New high score!" (or, from the table page, "Post a score"): choose initials and where it goes. */
    public static void offer(final Activity a, final String rom, final String game, final List<Entry> entries, boolean fresh) {
        if (entries.isEmpty()) return;
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        final Entry[] chosen = {entries.get(0)};
        final List<TextView> rows = new ArrayList<TextView>();
        for (final Entry e : entries) {
            final TextView t = Ui.text(a, (e.label.length() > 0 ? e.label + "   " : "") + fmt(e.score) + (e.initials.length() > 0 ? "   " + e.initials : ""), 17, Ui.INK, true);
            t.setPadding(Ui.px(a, 12), Ui.px(a, 10), Ui.px(a, 12), Ui.px(a, 10));
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                chosen[0] = e;
                for (TextView r : rows) r.setBackground(Ui.round(Ui.SURFACE2, r == t ? Ui.ACCENT : Ui.EDGE, Ui.px(a, 12), Ui.px(a, r == t ? 2 : 1)));
            } });
            t.setBackground(Ui.round(Ui.SURFACE2, e == chosen[0] ? Ui.ACCENT : Ui.EDGE, Ui.px(a, 12), Ui.px(a, e == chosen[0] ? 2 : 1)));
            rows.add(t);
            body.addView(t, Ui.fullWidth(a, 6));
        }
        body.addView(Ui.text(a, "Your initials or name", 14, Ui.MUTE, false), Ui.fullWidth(a, 12));
        final EditText name = new EditText(a);
        name.setSingleLine(true);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(16)});
        name.setTextColor(Ui.INK);
        name.setHintTextColor(Ui.FAINT);
        String last = prefs(a).getString("lastName", "");
        name.setText(last.length() > 0 ? last : entries.get(0).initials);
        name.setHint("e.g. ACE");
        body.addView(name, Ui.fullWidth(a, 2));
        final boolean world = worldReady(a);
        final boolean[] toWorld = {world && prefs(a).getBoolean("postWorld", true)};
        final boolean[] toLocal = {prefs(a).getBoolean("postLocal", true)};
        body.addView(Ui.toggleRow(a, "Save to My scores", "Kept on this phone", toLocal[0], new Ui.ToggleListener() { public void set(boolean on) { toLocal[0] = on; } }));
        if (world) body.addView(Ui.toggleRow(a, "Post to the world board", "Everyone using VPX Plus can see it", toWorld[0], new Ui.ToggleListener() { public void set(boolean on) { toWorld[0] = on; } }));
        Ui.popup(a, fresh ? "New high score!" : "Post a score", fresh ? "The machine recorded a new high score in that game." : "Pick one of the machine's high scores.", body,
                "Save", new Runnable() { public void run() {
                    final String n = name.getText().toString().trim();
                    final Entry e = chosen[0];
                    final String ini = n.length() > 0 ? n : e.initials.length() > 0 ? e.initials : "???";
                    prefs(a).edit().putString("lastName", n).putBoolean("postWorld", toWorld[0]).putBoolean("postLocal", toLocal[0]).apply();
                    if (toLocal[0]) addLocal(a, rom, e, ini);
                    if (toWorld[0]) new Thread(new Runnable() { public void run() {
                        final String err = post(a, rom, game, e, ini.length() > 10 ? ini.substring(0, 10) : ini, n);
                        a.runOnUiThread(new Runnable() { public void run() { Ui.toast(a, err == null ? "Posted to the world board" : err); } });
                    } }).start();
                    else if (toLocal[0]) Ui.toast(a, "Saved to My scores");
                } },
                "Not now", null);
    }

    /** The "High scores" part of a table's page: the machine's table, My scores and the world board. */
    public static View section(final Activity a, final String rom, final String game) {
        final LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        if (rom == null || rom.length() == 0) return col;
        final boolean sup = supported(a, rom);
        final List<Entry> machine = sup ? read(a, rom) : null;
        col.addView(Ui.text(a, "On the machine", 15, Ui.INK, true));
        if (!sup) col.addView(Ui.text(a, "VPX Plus can't read this machine's high scores yet.", 13, Ui.MUTE, false));
        else if (machine == null || machine.isEmpty()) col.addView(Ui.text(a, "Play a game first: the machine's table appears here.", 13, Ui.MUTE, false));
        else for (Entry e : machine) col.addView(row(a, e.label, e.initials, e.score));
        if (machine != null && !machine.isEmpty())
            col.addView(Ui.button(a, "Post one of these", false, new Runnable() { public void run() { offer(a, rom, game, machine, false); } }),
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.px(a, 44)) {{ topMargin = Ui.px(a, 8); }});

        col.addView(Ui.text(a, "My scores", 15, Ui.INK, true), Ui.fullWidth(a, 14));
        List<Posted> mine = local(a, rom);
        if (mine.isEmpty()) col.addView(Ui.text(a, "None yet.", 13, Ui.MUTE, false));
        for (int i = 0; i < Math.min(10, mine.size()); i++) col.addView(row(a, "#" + (i + 1), mine.get(i).initials, mine.get(i).score));

        if (worldReady(a)) {
            col.addView(Ui.text(a, "World board", 15, Ui.INK, true), Ui.fullWidth(a, 14));
            final LinearLayout w = new LinearLayout(a);
            w.setOrientation(LinearLayout.VERTICAL);
            w.addView(Ui.text(a, "Loading…", 13, Ui.MUTE, false));
            col.addView(w);
            new Thread(new Runnable() { public void run() {
                List<Posted> l = null;
                String err = null;
                try { l = world(a, rom); } catch (Exception e) { err = e.getMessage(); }
                final List<Posted> fl = l;
                final String fe = err;
                a.runOnUiThread(new Runnable() { public void run() {
                    w.removeAllViews();
                    if (fl == null) { w.addView(Ui.text(a, "Can't reach the world board" + (fe != null ? " (" + fe + ")" : "") + ".", 13, Ui.MUTE, false)); return; }
                    if (fl.isEmpty()) { w.addView(Ui.text(a, "No scores posted yet. Be the first!", 13, Ui.MUTE, false)); return; }
                    for (int i = 0; i < Math.min(20, fl.size()); i++) {
                        Posted p = fl.get(i);
                        w.addView(row(a, "#" + (i + 1), p.name.length() > 0 ? p.name : p.initials, p.score));
                    }
                } });
            } }, "WorldBoard").start();
        }
        return col;
    }

    static View row(Context c, String left, String who, long score) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.px(c, 4), 0, Ui.px(c, 4));
        TextView l = Ui.text(c, left, 14, Ui.MUTE, false);
        r.addView(l, new LinearLayout.LayoutParams(Ui.px(c, 64), ViewGroup.LayoutParams.WRAP_CONTENT));
        r.addView(Ui.text(c, who, 15, Ui.INK, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        r.addView(Ui.text(c, fmt(score), 15, Ui.INK, true));
        return r;
    }
}
