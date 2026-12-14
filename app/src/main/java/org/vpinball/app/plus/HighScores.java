package org.vpinball.app.plus;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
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
 * A score can only be submitted for a game the player just finished in VPX Plus: while a table runs, the machine's
 * memory is watched (score and game-over locations from the open pinmame-nvram-maps database, ODbL v1.0, Tom Collins
 * and contributors). When a game ends, each player's final score is read straight from the machine, together with
 * the DMD pictures around that moment. The player confirms the score against the DMD picture, enters three
 * initials and submits: the number can't be typed or changed, and old or default scores can't be picked.
 *
 * Scores go to "My scores" on the phone and, if chosen, to the world board (Cloud Firestore, keys in
 * assets/firebase.json), each with the DMD picture it was confirmed on.
 */
public final class HighScores {
    private HighScores() {}

    /** A finished game: final scores per player and the DMD pictures around its end. */
    public static final class Game {
        public final String rom, title;
        public final long[] scores;
        public final List<int[]> frames = new ArrayList<int[]>();
        public int fw, fh, autoFrame;
        public final boolean[] submitted;
        public long endedAt;          // uptime when it ended (this session only)
        public long at = System.currentTimeMillis(); // wall clock time it ended
        public String id = java.util.UUID.randomUUID().toString();
        Game(String rom, String title, long[] scores) { this.rom = rom; this.title = title; this.scores = scores; submitted = new boolean[scores.length]; }
        public boolean open() { for (boolean s : submitted) if (!s) return true; return false; }
    }

    public static final class Posted {
        public String initials = "", game = "", rom = "", dmd = "", cc = "";
        public long score, at;
        public int player;
    }

    // ================================================================== maps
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

    /** True when VPX Plus can read this ROM's scores at the end of a game. */
    public static boolean supported(Context c, String rom) {
        JSONObject m = mapFor(c, rom);
        return m != null && m.has("gs");
    }

    /** The running machine's memory. */
    static final class Cpu {
        final int[][] regions; // address, size, nibble (0 both, 1 low, 2 high)
        final boolean little;

        Cpu(JSONObject plat) {
            little = plat != null && "little".equals(plat.optString("e"));
            JSONArray r = plat == null ? null : plat.optJSONArray("r");
            regions = new int[r == null ? 0 : r.length()][];
            for (int i = 0; i < regions.length; i++) {
                JSONArray a = r.optJSONArray(i);
                String n = a.optString(2);
                regions[i] = new int[]{a.optInt(0), a.optInt(1), "low".equals(n) ? 1 : "high".equals(n) ? 2 : 0};
            }
        }

        int nibbleAt(int addr, String forced) {
            if (forced.equals("low")) return 1;
            if (forced.equals("high")) return 2;
            if (forced.equals("both")) return 0;
            for (int[] r : regions) if (addr >= r[0] && addr < r[0] + r[1]) return r[2];
            return 0;
        }

        /** Values at a descriptor's addresses (bytes, or nibbles on 4-bit memory); null if unreadable. */
        int[] values(JSONObject d, int[] nibbleOut) {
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
            int mask = d.optInt("m", 0xFF);
            String forced = d.optString("n", "");
            int nib = nibbleAt(addr[0], forced);
            nibbleOut[0] = nib;
            int[] out = new int[addr.length];
            byte[] block = null;
            boolean contiguous = o == null;
            if (contiguous) {
                try { block = org.vpinball.app.jni.VPlusJNI.ReadCpu(addr[0], addr.length); } catch (Throwable t) { return null; }
                if (block == null) return null;
            }
            for (int i = 0; i < addr.length; i++) {
                int v;
                if (contiguous) v = block[i] & 0xFF;
                else {
                    byte[] one;
                    try { one = org.vpinball.app.jni.VPlusJNI.ReadCpu(addr[i], 1); } catch (Throwable t) { return null; }
                    if (one == null) return null;
                    v = one[0] & 0xFF;
                }
                v &= mask;
                out[i] = nib == 1 ? v & 0xF : nib == 2 ? (v >> 4) & 0xF : v;
            }
            return out;
        }

        Long number(JSONObject d) {
            if (d == null) return null;
            int[] nb = new int[1];
            int[] v = values(d, nb);
            if (v == null) return null;
            boolean nibbles = nb[0] != 0;
            boolean le = d.has("e") ? "little".equals(d.optString("e")) : little;
            if (le) for (int i = 0, j = v.length - 1; i < j; i++, j--) { int t = v[i]; v[i] = v[j]; v[j] = t; }
            String enc = d.optString("enc");
            long n = 0;
            if (enc.equals("bcd")) {
                for (int x : v) {
                    if (nibbles) n = n * 10 + (x > 9 ? 0 : x);
                    else { int hi = (x >> 4) & 0xF, lo = x & 0xF; n = n * 100 + (hi > 9 ? 0 : hi) * 10 + (lo > 9 ? 0 : lo); }
                }
            } else if (enc.equals("int") || enc.equals("bool")) {
                for (int x : v) n = n * (nibbles ? 16 : 256) + x;
                if (enc.equals("bool")) { boolean b = n != 0; if (d.optBoolean("inv", false)) b = !b; return b ? 1L : 0L; }
            } else return null;
            if (d.has("x")) n = Math.round(n * d.optDouble("x", 1));
            return n;
        }
    }

    // ================================================================== watching a game
    /**
     * Follows the running machine: when a game ends, its final scores and the DMD pictures around that moment are
     * kept as the "last game", which the player can then submit. One per table session.
     */
    public static final class Watch {
        private final Context c;
        private final Handler h = new Handler(Looper.getMainLooper());
        private String rom = "", title = "";
        private JSONObject gs;
        private Cpu cpu;
        private Boolean wasOver;
        private long lastScoreSum = -1;
        public volatile Game last;
        public Runnable onGameEnded;
        /** Whose turn it is (1..), or 0 when unknown or no game is running. Read from the machine's memory. */
        public volatile int currentPlayer;
        /** Whether the machine can tell whose turn it is. */
        public boolean playerKnown() { return gs != null && gs.optJSONObject("cp") != null; }
        // DMD pictures, about 5 a second, the last 75 seconds (so the end of a game and what follows can be picked)
        private final int[][] ring = new int[375][];
        private final long[] ringAt = new long[375];
        private int ringPos, rw, rh;
        private long lastFrameAt;
        private boolean running;

        public Watch(Context c) { this.c = c.getApplicationContext(); }

        public void start(String rom) {
            stop();
            this.rom = rom == null ? "" : rom;
            JSONObject m = mapFor(c, this.rom);
            gs = m == null ? null : m.optJSONObject("gs");
            vol = m == null ? null : m.optJSONObject("vol");
            if (gs == null && vol == null) return;
            JSONObject platforms = maps(c).optJSONObject("platforms");
            cpu = new Cpu(platforms == null ? null : platforms.optJSONObject(m.optString("p")));
            if (gs == null) return;
            running = true;
            h.postDelayed(poll, 3000);
        }

        public void setTitle(String t) { title = t == null ? "" : t; }

        public void stop() { running = false; h.removeCallbacks(poll); }

        public boolean supported() { return gs != null; }

        private JSONObject vol;

        /** The machine's own volume setting can be read on this ROM. */
        public boolean volumeKnown() { return vol != null && cpu != null; }
        public int volumeMax() { return vol == null ? 31 : vol.optInt("max", 31); }
        public int volumeMin() { return vol == null ? 0 : vol.optInt("min", 0); }

        /** The machine's volume setting now, or -1. Reads memory: call off the main thread. */
        public int machineVolume() {
            if (!volumeKnown()) return -1;
            Long v = cpu.number(vol);
            if (v == null || v < volumeMin() || v > volumeMax()) return -1;
            return v.intValue();
        }

        /** Every DMD picture as shown (called from the frame thread). */
        public void frame(int w, int hh, int[] argb) {
            if (gs == null) return;
            long now = SystemClock.uptimeMillis();
            if (now - lastFrameAt < 200) return;
            lastFrameAt = now;
            synchronized (ring) {
                if (w != rw || hh != rh) { for (int i = 0; i < ring.length; i++) ring[i] = null; rw = w; rh = hh; }
                int[] copy = ring[ringPos];
                if (copy == null || copy.length != w * hh) copy = new int[w * hh];
                System.arraycopy(argb, 0, copy, 0, w * hh);
                ring[ringPos] = copy;
                ringAt[ringPos] = now;
                ringPos = (ringPos + 1) % ring.length;
            }
        }

        private final Runnable poll = new Runnable() {
            public void run() {
                if (!running) return;
                new Thread(new Runnable() { public void run() { check(); } }, "ScoreWatch").start();
                h.postDelayed(this, 500);
            }
        };

        private synchronized void check() {
            Long over = cpu.number(gs.optJSONObject("go"));
            if (over == null) return;
            boolean isOver = over != 0;
            int cpNow = 0;
            JSONObject cpm = gs.optJSONObject("cp");
            if (!isOver && cpm != null) {
                Long v = cpu.number(cpm);
                if (v != null) {
                    long n = v + cpm.optInt("off", 0);
                    if (n >= 1 && n <= 6) cpNow = (int) n;
                }
            }
            currentPlayer = cpNow;
            if (!isOver) {
                // remember the scores while playing, so a reset that clears them at game over can't hide them
                long[] s = scoresNow();
                if (s != null) {
                    long sum = 0;
                    for (long v : s) sum += v;
                    // a game only counts once its score has actually moved during play (not memory from before)
                    if (lastScoreSum > 0 && sum != lastScoreSum && sum > 0) played = true;
                    lastScoreSum = sum;
                    if (sum > 0) lastScores = s;
                }
            }
            if (wasOver != null && !wasOver && isOver && played) gameEnded();
            if (isOver) { played = false; lastScoreSum = -1; }
            wasOver = isOver;
        }

        private long[] lastScores;
        private boolean played;

        private long[] scoresNow() {
            JSONArray sc = gs.optJSONArray("sc");
            if (sc == null) return null;
            long[] s = new long[sc.length()];
            for (int i = 0; i < s.length; i++) {
                Long v = cpu.number(sc.optJSONObject(i));
                if (v == null) return null;
                s[i] = v;
            }
            return s;
        }

        private void gameEnded() {
            final long endedAt = SystemClock.uptimeMillis();
            long[] s = scoresNow();
            long sum = 0;
            if (s != null) for (long v : s) sum += v;
            if (sum == 0 && lastScores != null) s = lastScores;
            if (s == null) return;
            int players = s.length;
            JSONObject pc = gs.optJSONObject("pc");
            Long n = pc == null ? null : cpu.number(pc);
            if (n != null && n >= 1 && n <= s.length) players = n.intValue();
            else { players = 0; for (int i = 0; i < s.length; i++) if (s[i] > 0) players = i + 1; }
            if (players == 0) return;
            long[] mine = new long[players];
            System.arraycopy(s, 0, mine, 0, players);
            boolean any = false;
            for (long v : mine) any |= v > 0;
            if (!any) return;
            final Game g = new Game(rom, title, mine);
            g.endedAt = endedAt;
            lastScores = null;
            final Game prev = last;
            last = g;
            h.post(new Runnable() { public void run() {
                // the game before it, if not submitted, is kept for later
                if (prev != null && prev.open()) { snapshot(prev); saveGame(c, prev); }
                if (onGameEnded != null) onGameEnded.run();
            } });
        }

        /** Copies the DMD pictures from shortly before the game ended up to now (at most a minute after). */
        public void snapshot(Game g) {
            if (g.endedAt == 0) return;
            synchronized (ring) {
                g.frames.clear();
                g.fw = rw; g.fh = rh;
                long until = g.endedAt + 60000;
                for (int k = 0; k < ring.length; k++) {
                    int i = (ringPos + k) % ring.length;
                    if (ring[i] == null || ringAt[i] < g.endedAt - 10000 || ringAt[i] > until) continue;
                    g.frames.add(ring[i].clone());
                }
                // what's on the DMD now (or a minute after the end) is the starting picture
                g.autoFrame = Math.max(0, g.frames.size() - 1);
            }
        }

        /** At the end of the session: the last game is kept for later if it wasn't submitted. */
        public void keepLast() {
            Game g = last;
            if (g != null && g.open()) { snapshot(g); saveGame(c, g); }
        }
    }

    // ================================================================== one submission per score
    static String sig(String rom, long score) { return "sub:" + rom.toLowerCase(Locale.US) + ":" + score; }
    static boolean alreadySubmitted(Context c, String rom, long score) { return prefs(c).getBoolean(sig(rom, score), false); }
    static void rememberSubmitted(Context c, String rom, long score) { prefs(c).edit().putBoolean(sig(rom, score), true).apply(); }

    // ================================================================== games kept for later submission
    static File gamesFile(Context c, String rom) { return new File(new File(c.getFilesDir(), "games"), rom.toLowerCase(Locale.US) + ".json"); }

    /** Keeps a finished game (scores and about 60 DMD pictures) so it can be submitted later; the last 5 per table. */
    static synchronized void saveGame(Context c, Game g) {
        try {
            if (g.frames.isEmpty()) return;
            JSONArray list = readGames(c, g.rom);
            JSONArray out = new JSONArray();
            JSONObject o = new JSONObject();
            o.put("id", g.id).put("title", g.title).put("at", g.at).put("fw", g.fw).put("fh", g.fh).put("auto", 0);
            JSONArray sc = new JSONArray(), sub = new JSONArray(), fr = new JSONArray();
            for (int i = 0; i < g.scores.length; i++) { sc.put(g.scores[i]); sub.put(g.submitted[i]); }
            int step = Math.max(1, g.frames.size() / 60);
            int autoIdx = 0;
            for (int i = 0; i < g.frames.size(); i += step) { if (i <= g.autoFrame) autoIdx = fr.length(); fr.put(png(g.frames.get(i), g.fw, g.fh)); }
            o.put("scores", sc).put("submitted", sub).put("frames", fr).put("auto", autoIdx);
            out.put(o);
            for (int i = 0; i < list.length() && out.length() < 5; i++) {
                JSONObject x = list.optJSONObject(i);
                if (x == null || x.optString("id").equals(g.id) || x.optJSONArray("scores").toString().equals(sc.toString())) continue; // one entry per game
                out.put(x);
            }
            File f = gamesFile(c, g.rom);
            f.getParentFile().mkdirs();
            java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
            fo.write(out.toString().getBytes("UTF-8"));
            fo.close();
        } catch (Exception ignored) {}
    }

    static JSONArray readGames(Context c, String rom) {
        try {
            File f = gamesFile(c, rom);
            if (!f.isFile()) return new JSONArray();
            return new JSONArray(new String(RomCheck.readAll(new java.io.FileInputStream(f)), "UTF-8"));
        } catch (Exception e) { return new JSONArray(); }
    }

    /** Earlier games of this table that still have a score to submit, newest first. */
    public static List<Game> savedGames(Context c, String rom) {
        List<Game> out = new ArrayList<Game>();
        JSONArray a = readGames(c, rom);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            JSONArray sc = o.optJSONArray("scores"), sub = o.optJSONArray("submitted"), fr = o.optJSONArray("frames");
            if (sc == null || fr == null) continue;
            long[] s = new long[sc.length()];
            for (int k = 0; k < s.length; k++) s[k] = sc.optLong(k);
            Game g = new Game(rom, o.optString("title"), s);
            g.id = o.optString("id");
            g.at = o.optLong("at");
            for (int k = 0; k < s.length; k++) g.submitted[k] = (sub != null && sub.optBoolean(k)) || alreadySubmitted(c, rom, s[k]) || s[k] <= 0;
            if (!g.open()) continue;
            boolean dup = false;
            for (Game x : out) dup |= java.util.Arrays.equals(x.scores, g.scores);
            if (dup) continue;
            g.fw = o.optInt("fw"); g.fh = o.optInt("fh");
            for (int k = 0; k < fr.length(); k++) {
                Bitmap b = fromPng(fr.optString(k));
                if (b == null) continue;
                int[] px = new int[b.getWidth() * b.getHeight()];
                b.getPixels(px, 0, b.getWidth(), 0, 0, b.getWidth(), b.getHeight());
                g.fw = b.getWidth(); g.fh = b.getHeight();
                g.frames.add(px);
            }
            g.autoFrame = Math.min(Math.max(0, o.optInt("auto")), Math.max(0, g.frames.size() - 1));
            out.add(g);
        }
        return out;
    }

    /** Marks a player's score of a kept game as submitted. */
    static synchronized void markSubmitted(Context c, Game g, int player) {
        try {
            JSONArray a = readGames(c, g.rom);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && o.optString("id").equals(g.id)) { o.optJSONArray("submitted").put(player, true); }
            }
            File f = gamesFile(c, g.rom);
            if (!f.isFile()) return;
            java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
            fo.write(a.toString().getBytes("UTF-8"));
            fo.close();
        } catch (Exception ignored) {}
    }

    // ================================================================== storage
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("hiscores", Context.MODE_PRIVATE); }

    static String device(Context c) {
        String d = prefs(c).getString("device", null);
        if (d == null) { d = UUID.randomUUID().toString(); prefs(c).edit().putString("device", d).apply(); }
        return d;
    }

    /** A DMD picture as a small PNG (base64), as stored with a score. */
    static String png(int[] argb, int w, int h) {
        if (argb == null || w <= 0 || h <= 0) return "";
        Bitmap b = Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, o);
        return Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
    }

    static Bitmap fromPng(String b64) {
        try {
            byte[] b = Base64.decode(b64, Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(b, 0, b.length);
        } catch (Exception e) { return null; }
    }

    static void addLocal(Context c, Posted p) {
        try {
            JSONArray a = new JSONArray(prefs(c).getString("local:" + p.rom, "[]"));
            JSONObject o = new JSONObject();
            o.put("initials", p.initials).put("score", p.score).put("game", p.game).put("at", p.at).put("dmd", p.dmd).put("player", p.player).put("cc", p.cc);
            a.put(o);
            JSONObject games = new JSONObject(prefs(c).getString("localGames", "{}"));
            games.put(p.rom, p.game);
            prefs(c).edit().putString("local:" + p.rom, a.toString()).putString("localGames", games.toString()).commit();
            ScoreBackup.changed(c);
        } catch (Exception ignored) {}
    }

    public static List<Posted> local(Context c, String rom) {
        List<Posted> out = new ArrayList<Posted>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("local:" + rom, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || !o.has("dmd")) continue; // only scores earned and confirmed in VPX Plus
                Posted p = new Posted();
                p.rom = rom;
                p.initials = o.optString("initials");
                p.score = o.optLong("score");
                p.game = o.optString("game");
                p.at = o.optLong("at");
                p.dmd = o.optString("dmd");
                p.player = o.optInt("player");
                p.cc = o.optString("cc");
                out.add(p);
            }
        } catch (Exception ignored) {}
        sort(out);
        return out;
    }

    /** Every table with My scores: rom -> table name. */
    public static JSONObject localGames(Context c) {
        try { return new JSONObject(prefs(c).getString("localGames", "{}")); } catch (Exception e) { return new JSONObject(); }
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

    public static boolean worldReady(Context c) { return firebase(c) != null; }

    static String base(Context c) {
        return "https://firestore.googleapis.com/v1/projects/" + firebase(c).optString("projectId") + "/databases/(default)/documents";
    }

    /** Posts a confirmed score. Returns null when done, else a message. Call off the main thread. */
    static String post(Context c, Posted p) {
        if (!worldReady(c)) return "The world board isn't available in this version.";
        try {
            String id = UUID.randomUUID().toString().replace("-", "");
            String docName = "projects/" + firebase(c).optString("projectId") + "/databases/(default)/documents/scores/" + id;
            JSONObject f = new JSONObject();
            f.put("rom", sv(p.rom.toLowerCase(Locale.US)));
            f.put("game", sv(p.game.length() > 60 ? p.game.substring(0, 60) : p.game));
            f.put("initials", sv(p.initials));
            f.put("score", new JSONObject().put("integerValue", String.valueOf(p.score)));
            f.put("player", new JSONObject().put("integerValue", String.valueOf(p.player)));
            f.put("dmd", sv(p.dmd));
            if (p.cc.length() == 2) f.put("cc", sv(p.cc));
            f.put("device", sv(device(c)));
            JSONObject write = new JSONObject();
            write.put("update", new JSONObject().put("name", docName).put("fields", f));
            write.put("updateTransforms", new JSONArray().put(new JSONObject().put("fieldPath", "at").put("setToServerValue", "REQUEST_TIME")));
            write.put("currentDocument", new JSONObject().put("exists", false));
            http("POST", base(c) + ":commit?key=" + firebase(c).optString("apiKey"), new JSONObject().put("writes", new JSONArray().put(write)).toString());
            return null;
        } catch (Exception ex) {
            return "Couldn't post the score: " + ex.getMessage();
        }
    }

    static JSONObject sv(String s) throws Exception { return new JSONObject().put("stringValue", s); }

    /** The world board for a ROM, best first; only scores sent with their DMD picture. Throws when offline. */
    public static List<Posted> world(Context c, String rom) throws Exception {
        List<Posted> out = new ArrayList<Posted>();
        if (!worldReady(c)) return out;
        JSONObject q = new JSONObject().put("structuredQuery", new JSONObject()
                .put("from", new JSONArray().put(new JSONObject().put("collectionId", "scores")))
                .put("where", new JSONObject().put("fieldFilter", new JSONObject()
                        .put("field", new JSONObject().put("fieldPath", "rom"))
                        .put("op", "EQUAL")
                        .put("value", sv(rom.toLowerCase(Locale.US)))))
                .put("limit", 1000));
        JSONArray a = new JSONArray(http("POST", base(c) + ":runQuery?key=" + firebase(c).optString("apiKey"), q.toString()));
        for (int i = 0; i < a.length(); i++) {
            JSONObject doc = a.optJSONObject(i).optJSONObject("document");
            if (doc == null) continue;
            JSONObject f = doc.optJSONObject("fields");
            Posted p = new Posted();
            p.rom = rom;
            p.initials = str(f, "initials");
            p.game = str(f, "game");
            p.dmd = str(f, "dmd");
            p.cc = str(f, "cc");
            if (p.dmd.length() == 0) continue;
            try { p.score = Long.parseLong(f.optJSONObject("score").optString("integerValue", "0")); } catch (Exception ignored) {}
            JSONObject at = f.optJSONObject("at");
            if (at != null) {
                try {
                    java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
                    iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                    p.at = iso.parse(at.optString("timestampValue").substring(0, 19)).getTime();
                } catch (Exception ignored) {}
            }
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
    public static String fmt(long v) { return NumberFormat.getIntegerInstance(Locale.US).format(v); }

    /** A DMD picture, sharp pixels, at a given width. */
    static View dmdImage(Context c, Bitmap b, int widthPx) {
        ImageView iv = new ImageView(c);
        if (b != null) {
            android.graphics.drawable.BitmapDrawable d = new android.graphics.drawable.BitmapDrawable(c.getResources(), b);
            d.setFilterBitmap(false);
            iv.setImageDrawable(d);
        }
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setAdjustViewBounds(true);
        iv.setBackgroundColor(0xFF000000);
        iv.setLayoutParams(new LinearLayout.LayoutParams(widthPx, b == null ? widthPx / 4 : widthPx * b.getHeight() / Math.max(1, b.getWidth())));
        return iv;
    }

    /**
     * The submit card for the last game: DMD picture (swipe or ◀ ▶ for a nearby one), which player, three initials,
     * the score read from the machine to confirm, and where it goes.
     */
    public static View submitCard(final Activity a, final Game g, final Runnable done) { return submitCard(a, g, done, -1); }

    /** The players (0-based) whose score in g beats their best saved score on this table (any score when none is saved). */
    public static List<Integer> newBests(Context c, Game g) {
        List<Integer> out = new ArrayList<Integer>();
        long best = 0;
        for (Posted p : local(c, g.rom)) best = Math.max(best, p.score);
        for (int i = 0; i < g.scores.length; i++) if (g.scores[i] > 0 && g.scores[i] > best && !g.submitted[i]) out.add(i);
        return out;
    }

    /** bestPlayer >= 0: opened for a new personal best of that player (0-based), with a congratulation. */
    public static View submitCard(final Activity a, final Game g, final Runnable done, final int bestPlayer) {
        final LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        if (bestPlayer >= 0) {
            col.addView(Ui.text(a, "🏆 New personal best!", 22, Ui.ACCENT, true));
            col.addView(Ui.text(a, (g.scores.length > 1 ? "Player " + (bestPlayer + 1) + ": " : "") + fmt(g.scores[bestPlayer]) + " beats your best score on this table. Save it?", 14, Ui.INK, false), Ui.fullWidth(a, 4));
        } else
        col.addView(Ui.text(a, "Submit your score", 19, Ui.INK, true));
        col.addView(Ui.text(a, "Check that the score below is the one on the DMD" + (g.endedAt == 0 ? " (game of " + when(g.at) + ")." : "."), 13, Ui.MUTE, false), Ui.fullWidth(a, 2));

        final int[] frame = {g.autoFrame};
        final FrameLayout imgBox = new FrameLayout(a);
        final int imgW = Math.min(Ui.px(a, 440), a.getResources().getDisplayMetrics().widthPixels - Ui.px(a, 120));
        final Runnable showFrame = new Runnable() { public void run() {
            imgBox.removeAllViews();
            Bitmap b = g.frames.isEmpty() ? null : Bitmap.createBitmap(g.frames.get(frame[0]), g.fw, g.fh, Bitmap.Config.ARGB_8888);
            View iv = dmdImage(a, b, imgW);
            imgBox.addView(iv, new FrameLayout.LayoutParams(imgW, iv.getLayoutParams().height, Gravity.CENTER));
        } };
        showFrame.run();
        col.addView(imgBox, Ui.fullWidth(a, 10));
        if (g.frames.size() > 1) {
            // scrub through the end of the game: drag the bar, or step with ◀ ▶
            final android.widget.SeekBar scrub = new android.widget.SeekBar(a);
            scrub.setMax(g.frames.size() - 1);
            scrub.setProgress(frame[0]);
            scrub.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
            scrub.setThumbTintList(android.content.res.ColorStateList.valueOf(Ui.INK));
            final TextView when = Ui.text(a, "", 12, Ui.FAINT, false);
            final Runnable label = new Runnable() { public void run() {
                int back = (g.frames.size() - 1 - frame[0]) / 5;
                when.setText(frame[0] == g.frames.size() - 1 ? "Latest picture. Drag left to go back through the end of the game." : "About " + back + " s earlier");
            } };
            label.run();
            scrub.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(android.widget.SeekBar s, int p, boolean u) { frame[0] = p; showFrame.run(); label.run(); }
                public void onStartTrackingTouch(android.widget.SeekBar s) {}
                public void onStopTrackingTouch(android.widget.SeekBar s) {}
            });
            LinearLayout sr = new LinearLayout(a);
            sr.setGravity(Gravity.CENTER_VERTICAL);
            sr.addView(Ui.chip(a, "◀", false, new Runnable() { public void run() { if (frame[0] > 0) scrub.setProgress(frame[0] - 1); } }));
            sr.addView(scrub, new LinearLayout.LayoutParams(0, Ui.px(a, 44), 1));
            sr.addView(Ui.chip(a, "▶", false, new Runnable() { public void run() { if (frame[0] < g.frames.size() - 1) scrub.setProgress(frame[0] + 1); } }));
            col.addView(sr, Ui.fullWidth(a, 6));
            col.addView(when);
        }

        // player
        final int[] player = {bestPlayer >= 0 && bestPlayer < g.scores.length ? bestPlayer : 0};
        final Runnable[] rankUpdate = new Runnable[1];
        if (bestPlayer < 0) for (int i = 0; i < g.scores.length; i++) if (!g.submitted[i]) { player[0] = i; break; }
        final TextView scoreText = Ui.text(a, "", 26, Ui.INK, true);
        scoreText.setGravity(Gravity.CENTER);
        final LinearLayout players = new LinearLayout(a);
        final Runnable showPlayers = new Runnable() { public void run() {
            players.removeAllViews();
            if (g.scores.length > 1) for (int i = 0; i < g.scores.length; i++) {
                final int k = i;
                players.addView(Ui.chip(a, "Player " + (i + 1) + (g.submitted[i] ? " ✓" : ""), player[0] == i, new Runnable() { public void run() { player[0] = k; run2(); if (rankUpdate[0] != null) rankUpdate[0].run(); } }));
            }
            scoreText.setText(fmt(g.scores[player[0]]));
        }
            void run2() { run(); }
        };
        showPlayers.run();
        if (g.scores.length > 1) col.addView(players, Ui.fullWidth(a, 10));
        col.addView(scoreText, Ui.fullWidth(a, 10));

        // where it ranks (filled in when the boards have loaded)
        final TextView rank = Ui.text(a, "", 13, Ui.ACCENT, true);
        rank.setGravity(Gravity.CENTER);
        col.addView(rank, Ui.fullWidth(a, 2));
        final Runnable showRank = new Runnable() { public void run() {
            final long mine = g.scores[player[0]];
            new Thread(new Runnable() { public void run() {
                List<Posted> mineList = local(a, g.rom);
                int localRank = 1;
                for (Posted p : mineList) if (p.score > mine) localRank++;
                final boolean best = mineList.isEmpty() || mine > mineList.get(0).score;
                int worldRank = -1;
                if (worldReady(a)) {
                    try { List<Posted> w = world(a, g.rom); worldRank = 1; for (Posted p : w) if (p.score > mine) worldRank++; } catch (Exception ignored) {}
                }
                final int lr = localRank, wr = worldRank;
                a.runOnUiThread(new Runnable() { public void run() {
                    rank.setText((best ? "Your personal best! " : "") + (wr > 0 ? "#" + wr + " in the world · " : "") + "#" + lr + " of your scores");
                } });
            } }, "Rank").start();
        } };
        showRank.run();
        rankUpdate[0] = showRank;

        // three initials on an on-screen keyboard (touch or controller), with backspace
        String lastIni = prefs(a).getString("initials", "").toUpperCase(Locale.US).replaceAll("[^A-Z]", "");
        final StringBuilder ini = new StringBuilder(lastIni.length() > 3 ? lastIni.substring(0, 3) : lastIni);
        final TextView[] slots = new TextView[3];
        LinearLayout slotRow = new LinearLayout(a);
        slotRow.setGravity(Gravity.CENTER);
        for (int i = 0; i < 3; i++) {
            slots[i] = Ui.text(a, "", 30, Ui.INK, true);
            slots[i].setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(Ui.px(a, 54), Ui.px(a, 60));
            sl.leftMargin = sl.rightMargin = Ui.px(a, 5);
            slotRow.addView(slots[i], sl);
        }
        final Runnable showSlots = new Runnable() { public void run() {
            for (int i = 0; i < 3; i++) {
                boolean cur = i == Math.min(ini.length(), 2) && ini.length() < 3;
                slots[i].setText(i < ini.length() ? String.valueOf(ini.charAt(i)) : "_");
                slots[i].setBackground(Ui.round(Ui.SURFACE2, cur ? Ui.ACCENT : Ui.EDGE, Ui.px(a, 10), Ui.px(a, cur ? 2 : 1)));
            }
        } };
        showSlots.run();
        col.addView(Ui.text(a, "Your initials", 14, Ui.MUTE, false), Ui.fullWidth(a, 12));
        col.addView(slotRow, Ui.fullWidth(a, 4));
        Ui.Flow keys = new Ui.Flow(a);
        String abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        for (int i = 0; i < abc.length(); i++) {
            final char ch = abc.charAt(i);
            TextView k = Ui.chip(a, String.valueOf(ch), false, new Runnable() { public void run() {
                if (ini.length() < 3) { ini.append(ch); showSlots.run(); }
            } });
            k.setMinWidth(Ui.px(a, 40));
            k.setGravity(Gravity.CENTER);
            keys.addView(k);
        }
        keys.addView(Ui.chip(a, "⌫ Back", false, new Runnable() { public void run() {
            if (ini.length() > 0) { ini.setLength(ini.length() - 1); showSlots.run(); }
        } }));
        col.addView(keys, Ui.fullWidth(a, 6));

        final boolean world = worldReady(a);
        final boolean[] toWorld = {world && prefs(a).getBoolean("postWorld", true)};
        if (world) col.addView(Ui.toggleRow(a, "Also post to the world board", "Everyone using VPX Plus can see it. Always saved to My scores.", toWorld[0],
                new Ui.ToggleListener() { public void set(boolean on) { toWorld[0] = on; } }), Ui.fullWidth(a, 8));

        LinearLayout buttons = new LinearLayout(a);
        buttons.addView(Ui.button(a, "Yes, submit this score", true, new Runnable() { public void run() {
            if (ini.length() < 3) { Ui.toast(a, "Enter 3 initials first"); return; }
            final String initials = ini.toString();
            final int pl = player[0];
            if (g.submitted[pl] || alreadySubmitted(a, g.rom, g.scores[pl])) {
                g.submitted[pl] = true;
                markSubmitted(a, g, pl);
                Ui.toast(a, "That score is already submitted.");
                return;
            }
            rememberSubmitted(a, g.rom, g.scores[pl]);
            g.submitted[pl] = true;
            markSubmitted(a, g, pl);
            prefs(a).edit().putString("initials", initials).putBoolean("postWorld", toWorld[0]).apply();
            final Posted p = new Posted();
            p.rom = g.rom; p.game = g.title; p.initials = initials; p.score = g.scores[pl]; p.player = pl + 1; p.cc = country(a);
            p.at = System.currentTimeMillis();
            p.dmd = g.frames.isEmpty() ? "" : png(g.frames.get(frame[0]), g.fw, g.fh);
            addLocal(a, p);
            if (toWorld[0]) new Thread(new Runnable() { public void run() {
                final String err = post(a, p);
                a.runOnUiThread(new Runnable() { public void run() { Ui.toast(a, err == null ? "Submitted to the world board" : err); } });
            } }).start();
            else Ui.toast(a, "Saved to My scores");
            if (done != null) done.run();
            ScoreBackup.offerOnce(a);
        } }), new LinearLayout.LayoutParams(0, Ui.px(a, 52), 1));
        buttons.addView(new View(a), new LinearLayout.LayoutParams(Ui.px(a, 8), 1));
        buttons.addView(Ui.button(a, "Not now", false, done), new LinearLayout.LayoutParams(0, Ui.px(a, 52), 1));
        col.addView(buttons, Ui.fullWidth(a, 14));
        return col;
    }

    /** A short Top 5 for a table (world board, or My scores when there is no world board), with "See all". */
    public static View top(final Activity a, final String rom, final String game, final int n) {
        final LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list);
        final boolean world = worldReady(a);
        list.addView(Ui.text(a, world ? "Loading the world board…" : "", 13, Ui.MUTE, false));
        Runnable fill = new Runnable() { public void run() {
            List<Posted> l = null;
            String err = null;
            if (world) { try { l = world(a, rom); } catch (Exception e) { err = e.getMessage(); } }
            final List<Posted> mine = local(a, rom);
            final List<Posted> fl = l;
            final String fe = err;
            a.runOnUiThread(new Runnable() { public void run() {
                list.removeAllViews();
                List<Posted> show = fl != null ? fl : mine;
                if (fl == null && world) list.addView(Ui.text(a, "Can't reach the world board" + (fe != null ? " (" + fe + ")" : "") + ". Your own scores:", 12, Ui.MUTE, false));
                if (show.isEmpty()) list.addView(Ui.text(a, "No scores yet. Finish a game, then use Menu ▸ Submit score.", 13, Ui.MUTE, false));
                for (int i = 0; i < Math.min(n, show.size()); i++) list.addView(row(a, show.get(i), i + 1));
            } });
        } };
        if (world) new Thread(fill, "Top").start(); else fill.run();
        col.addView(Ui.button(a, "See all scores", false, new Runnable() { public void run() { showBoard(a, rom, game); } }),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.px(a, 44)) {{ topMargin = Ui.px(a, 8); }});
        return col;
    }

    /** The player's country (two letters), from the mobile network or SIM, else the device's region; "" if unknown. */
    static String country(Context c) {
        try {
            android.telephony.TelephonyManager tm = (android.telephony.TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
            String cc = tm == null ? null : tm.getNetworkCountryIso();
            if (cc == null || cc.length() != 2) cc = tm == null ? null : tm.getSimCountryIso();
            if (cc == null || cc.length() != 2) cc = Locale.getDefault().getCountry();
            return cc != null && cc.length() == 2 ? cc.toUpperCase(Locale.US) : "";
        } catch (Exception e) { return ""; }
    }

    /** A country's flag (as emoji) from its two-letter code. */
    static String flag(String cc) {
        if (cc == null || cc.length() != 2 || !Character.isLetter(cc.charAt(0)) || !Character.isLetter(cc.charAt(1))) return "";
        String u = cc.toUpperCase(Locale.US);
        return new String(Character.toChars(0x1F1E6 + u.charAt(0) - 'A')) + new String(Character.toChars(0x1F1E6 + u.charAt(1) - 'A'));
    }

    static String when(long at) {
        if (at <= 0) return "";
        return java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(new java.util.Date(at));
    }

    static View row(final Activity a, final Posted p, int rank) {
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.px(a, 5), 0, Ui.px(a, 5));
        r.addView(Ui.text(a, "#" + rank, 14, Ui.MUTE, false), new LinearLayout.LayoutParams(Ui.px(a, 40), ViewGroup.LayoutParams.WRAP_CONTENT));
        // a small picture of the DMD the score was confirmed on
        Bitmap thumb = p.dmd.length() > 0 ? fromPng(p.dmd) : null;
        View tv = dmdImage(a, thumb, Ui.px(a, 72));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(Ui.px(a, 72), Ui.px(a, 18));
        tlp.rightMargin = Ui.px(a, 10);
        r.addView(tv, tlp);
        LinearLayout who = new LinearLayout(a);
        who.setOrientation(LinearLayout.VERTICAL);
        who.addView(Ui.text(a, (flag(p.cc).length() > 0 ? flag(p.cc) + "  " : "") + p.initials, 15, Ui.INK, true));
        if (p.at > 0) who.addView(Ui.text(a, when(p.at), 11, Ui.FAINT, false));
        r.addView(who, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        r.addView(Ui.text(a, fmt(p.score), 15, Ui.INK, true));
        if (p.dmd.length() > 0) {
            r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                LinearLayout b = new LinearLayout(a);
                b.setOrientation(LinearLayout.VERTICAL);
                b.addView(dmdImage(a, fromPng(p.dmd), Math.min(Ui.px(a, 480), a.getResources().getDisplayMetrics().widthPixels - Ui.px(a, 80))));
                Ui.popup(a, (flag(p.cc).length() > 0 ? flag(p.cc) + "  " : "") + p.initials + "  " + fmt(p.score), null, b, "Close", null);
            } });
        }
        return r;
    }

    /** The whole board for one table: World and Mine. */
    public static void showBoard(final Activity a, final String rom, final String game) {
        final Dialog d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        final LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(Ui.BG);
        int p = Ui.px(a, 16);
        col.setPadding(p, p, p, p);
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(a, game, 20, Ui.INK, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(Ui.button(a, "Close", false, new Runnable() { public void run() { d.dismiss(); } }));
        col.addView(head);
        final LinearLayout seg = new LinearLayout(a);
        col.addView(seg, Ui.fullWidth(a, 10));
        final LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(a);
        sv.addView(list);
        col.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        final boolean world = worldReady(a);
        final int[] which = {world ? 0 : 1};
        final Runnable[] render = new Runnable[1];
        render[0] = new Runnable() { public void run() {
            seg.removeAllViews();
            if (world) seg.addView(Ui.chip(a, "World", which[0] == 0, new Runnable() { public void run() { which[0] = 0; render[0].run(); } }));
            seg.addView(Ui.chip(a, "My scores", which[0] == 1, new Runnable() { public void run() { which[0] = 1; render[0].run(); } }));
            list.removeAllViews();
            if (which[0] == 1) {
                List<Posted> mine = local(a, rom);
                if (mine.isEmpty()) list.addView(Ui.text(a, "None yet.", 14, Ui.MUTE, false));
                for (int i = 0; i < mine.size(); i++) list.addView(row(a, mine.get(i), i + 1));
                Pad.prepare(list);
                return;
            }
            list.addView(Ui.text(a, "Loading…", 14, Ui.MUTE, false));
            new Thread(new Runnable() { public void run() {
                List<Posted> l = null;
                String err = null;
                try { l = world(a, rom); } catch (Exception e) { err = e.getMessage(); }
                final List<Posted> fl = l;
                final String fe = err;
                a.runOnUiThread(new Runnable() { public void run() {
                    if (which[0] != 0) return;
                    list.removeAllViews();
                    if (fl == null) { list.addView(Ui.text(a, "Can't reach the world board (" + fe + ").", 14, Ui.MUTE, false)); return; }
                    if (fl.isEmpty()) list.addView(Ui.text(a, "No scores posted yet. Be the first!", 14, Ui.MUTE, false));
                    for (int i = 0; i < fl.size(); i++) list.addView(row(a, fl.get(i), i + 1));
                    Pad.prepare(list);
                } });
            } }, "Board").start();
        } };
        render[0].run();
        d.setContentView(col);
        Pad.prepare(col);
        d.show();
    }

    /** The main screen's Scores tab: every table with My scores, best first; tap for its board. */
    public static View scoresTab(final Activity a) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.px(a, 16);
        col.setPadding(p, p, p, p);
        col.addView(Ui.title(a, "Scores"));
        col.addView(Ui.text(a, "Your best score on each table. Tap a table for its full board" + (worldReady(a) ? ", including the world board." : "."), 13, Ui.MUTE, false), Ui.fullWidth(a, 4));
        // Google account: see whether it's connected, or connect it now
        LinearLayout acct = Ui.card(a);
        acct.setPadding(Ui.px(a, 14), Ui.px(a, 4), Ui.px(a, 14), Ui.px(a, 8));
        acct.addView(ScoreBackup.settingsRow(a, 5));
        col.addView(acct, Ui.fullWidth(a, 10));
        JSONObject games = localGames(a);
        List<Posted> best = new ArrayList<Posted>();
        java.util.Iterator<String> it = games.keys();
        while (it.hasNext()) {
            String rom = it.next();
            List<Posted> l = local(a, rom);
            if (!l.isEmpty()) best.add(l.get(0));
        }
        sort(best);
        if (best.isEmpty()) col.addView(Ui.text(a, "No scores yet. After a game, open the in-game menu and choose Submit score.", 14, Ui.MUTE, false), Ui.fullWidth(a, 16));
        for (final Posted b : best) {
            LinearLayout card = Ui.card(a);
            card.setPadding(Ui.px(a, 14), Ui.px(a, 10), Ui.px(a, 14), Ui.px(a, 10));
            LinearLayout r = new LinearLayout(a);
            r.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(Ui.px(a, 88), Ui.px(a, 22));
            tlp.rightMargin = Ui.px(a, 12);
            r.addView(dmdImage(a, b.dmd.length() > 0 ? fromPng(b.dmd) : null, Ui.px(a, 88)), tlp);
            LinearLayout names = new LinearLayout(a);
            names.setOrientation(LinearLayout.VERTICAL);
            names.addView(Ui.text(a, b.game.length() > 0 ? b.game : b.rom, 15, Ui.INK, true));
            names.addView(Ui.text(a, b.initials + " · " + when(b.at), 12, Ui.MUTE, false));
            r.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            r.addView(Ui.text(a, fmt(b.score), 16, Ui.INK, true));
            card.addView(r);
            card.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showBoard(a, b.rom, b.game.length() > 0 ? b.game : b.rom); } });
            col.addView(card, Ui.fullWidth(a, 10));
        }
        return col;
    }
}
