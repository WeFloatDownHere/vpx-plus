package org.vpinball.app.plus;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.vpinball.app.plus.Ui.*;

/**
 * "Find tables": the Virtual Pinball Spreadsheet catalogue (every known table, with the files each one needs and
 * where the community publishes them). Download pages open in the browser; whatever is saved to Download is then
 * sorted into the library by the import banner on the Tables tab.
 */
public final class Catalog {
    static final String DB_URL = "https://virtualpinballspreadsheet.github.io/vps-db/db/vpsdb.json";
    static final long MAX_AGE = 3L * 24 * 3600 * 1000;

    public static final class Game {
        String id, name, manufacturer, type, mpu, img;
        int year;
        JSONObject json;
        boolean vpx;
        String search;
    }

    private static List<Game> games;
    private static final ExecutorService io = Executors.newFixedThreadPool(3);
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> thumbs = new LruCache<String, Bitmap>(16 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    static File dbFile(Context c) { return new File(c.getFilesDir(), "vpsdb.json"); }

    /** Loads the catalogue (downloading it when missing or older than a few days). Call off the main thread. */
    static synchronized List<Game> load(Context c, boolean refresh) throws Exception {
        File f = dbFile(c);
        boolean stale = !f.isFile() || System.currentTimeMillis() - f.lastModified() > MAX_AGE;
        if (refresh || stale) {
            try {
                byte[] b = fetch(DB_URL);
                File tmp = new File(f.getPath() + ".part");
                FileOutputStream o = new FileOutputStream(tmp);
                o.write(b);
                o.close();
                tmp.renameTo(f);
                games = null;
            } catch (Exception e) {
                if (!f.isFile()) throw e; // offline and nothing cached
            }
        }
        if (games != null) return games;
        byte[] raw = readAll(new java.io.FileInputStream(f));
        JSONArray arr = new JSONArray(new String(raw, "UTF-8"));
        List<Game> out = new ArrayList<Game>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Game g = new Game();
            g.json = o;
            g.id = o.optString("id");
            g.name = o.optString("name");
            g.manufacturer = o.optString("manufacturer");
            g.year = o.optInt("year");
            g.type = o.optString("type");
            g.mpu = o.optString("MPU");
            g.img = o.optString("imgUrl", null);
            JSONArray tf = o.optJSONArray("tableFiles");
            if (tf != null) for (int k = 0; k < tf.length(); k++)
                if ("VPX".equalsIgnoreCase(tf.optJSONObject(k).optString("tableFormat"))) { g.vpx = true; break; }
            g.search = (g.name + " " + g.manufacturer + " " + g.year + " " + g.mpu + " " + o.optJSONArray("theme")).toLowerCase(Locale.US);
            out.add(g);
        }
        Collections.sort(out, new Comparator<Game>() { public int compare(Game a, Game b) { return a.name.compareToIgnoreCase(b.name); } });
        games = out;
        return out;
    }

    static byte[] fetch(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "VPX-Plus");
        try {
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            return readAll(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        int k;
        while ((k = in.read(buf)) > 0) b.write(buf, 0, k);
        in.close();
        return b.toByteArray();
    }

    // ================================================================== preview pictures for the library
    /**
     * A picture of the table from the catalogue (a playfield shot when there is one, else the backglass), for tables
     * that have no image of their own. Call off the main thread; cached on disk.
     */
    public static Bitmap previewFor(Context c, String name, String manufacturer, int year, int targetW) {
        try {
            if (!dbFile(c).isFile() && !Vpx.prefs(c).getBoolean("catalogAuto", true)) return null;
            List<Game> all = load(c, false);
            String n = norm(name);
            Game best = null;
            for (Game g : all) {
                if (!norm(g.name).equals(n)) continue;
                if (best == null) best = g;
                boolean sameMaker = manufacturer != null && manufacturer.length() > 0 && g.manufacturer.equalsIgnoreCase(manufacturer);
                boolean sameYear = year > 0 && g.year == year;
                if (sameMaker && sameYear) { best = g; break; }
                if (sameMaker || sameYear) best = g;
            }
            if (best == null) return null;
            // Backglass pictures first: they are always the right way up. Playfield screenshots in the database are
            // often taken on cabinets (turned or upside down), so they are only used when there is nothing else.
            String url = null;
            JSONArray bf = best.json.optJSONArray("b2sFiles");
            if (bf != null) for (int i = 0; i < bf.length() && url == null; i++) {
                JSONObject f = bf.optJSONObject(i);
                if (f != null && f.optString("imgUrl", "").length() > 0) url = f.optString("imgUrl");
            }
            if (url == null && best.img != null && best.img.length() > 0) url = best.img;
            JSONArray tf = best.json.optJSONArray("tableFiles");
            if (tf != null) for (int i = 0; i < tf.length() && url == null; i++) {
                JSONObject f = tf.optJSONObject(i);
                if (f != null && "VPX".equalsIgnoreCase(f.optString("tableFormat")) && f.optString("imgUrl", "").length() > 0) url = f.optString("imgUrl");
            }
            if (url == null || url.length() == 0) return null;
            File cache = new File(c.getCacheDir(), "vps_" + Integer.toHexString(url.hashCode()));
            byte[] data = cache.isFile() ? readAll(new java.io.FileInputStream(cache)) : fetch(url);
            if (!cache.isFile()) { FileOutputStream o = new FileOutputStream(cache); o.write(data); o.close(); }
            BitmapFactory.Options op = new BitmapFactory.Options();
            op.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, op);
            op.inSampleSize = Meta.sample(op.outWidth, targetW);
            op.inJustDecodeBounds = false;
            return BitmapFactory.decodeByteArray(data, 0, data.length, op);
        } catch (Throwable t) {
            return null;
        }
    }

    // ================================================================== list
    /** Famous machines, for the Classics list (matched by name against the catalogue). */
    static final String[] CLASSICS = {
        "Attack from Mars", "Medieval Madness", "Twilight Zone", "The Addams Family", "Monster Bash", "Theatre of Magic",
        "Indiana Jones The Pinball Adventure", "Star Trek The Next Generation", "Cirqus Voltaire", "Scared Stiff",
        "Tales of the Arabian Nights", "FunHouse", "White Water", "Black Knight", "Fire!", "Junk Yard",
        "Creature from the Black Lagoon", "Terminator 2 Judgment Day", "The Getaway High Speed II", "High Speed",
        "Pin-Bot", "Taxi", "Whirlwind", "Earthshaker", "Cyclone", "Elvira and the Party Monsters", "Haunted House",
        "Eight Ball Deluxe", "Xenon", "Centaur", "Paragon", "Flash Gordon", "Fathom", "Gorgar", "Firepower", "Doctor Who",
        "Bram Stoker's Dracula", "Lord of the Rings", "The Simpsons Pinball Party", "The Champion Pub", "Revenge from Mars",
        "Safe Cracker", "Congo", "Who Dunnit", "Demolition Man", "Judge Dredd", "Star Wars", "Jurassic Park", "Fish Tales",
        "Hurricane", "The Shadow", "Space Station", "Swords of Fury", "Bride of Pin-Bot", "Comet", "Space Shuttle",
        "Flash", "Seawitch", "Captain Fantastic and the Brown Dirt Cowboy", "Gold Wings"};

    static final String[] MODES = {"Browse", "A–Z", "Classics", "For you", "Most played", "Makers & eras"};
    static final String[] MAKERS = {"Williams", "Bally", "Stern", "Gottlieb", "Data East", "Sega", "Midway", "Capcom", "Premier", "Zaccaria", "Original"};
    static final String[] ERAS = {"Electro-mechanical", "Solid state (1977–1990)", "DMD era (1991–2000)", "Modern (2001 on)"};

    /**
     * The Find tab. Lists fill in as you scroll (no pages, no "show more"); several ways in: search and filters,
     * A–Z, famous classics, picks based on what you play, what's played most in VPX Plus, makers and eras.
     */
    public static View build(final Activity a) {
        final LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(title(a, "Find tables"));
        col.addView(text(a, "Every known table and what it needs. Tap a download link, save the files, and VPX Plus sets them up when you come back.", 15, MUTE, false));

        final EditText search = new EditText(a);
        search.setHint("Search by name, maker, year");
        search.setHintTextColor(FAINT);
        search.setTextColor(INK);
        search.setSingleLine(true);
        search.setBackground(round(SURFACE, EDGE, px(a, 12), px(a, 1)));
        search.setPadding(px(a, 14), 0, px(a, 14), 0);
        search.setMinHeight(px(a, 48));
        col.addView(search, fullWidth(a, 12));

        final Ui.Flow modes = new Ui.Flow(a);
        col.addView(modes, fullWidth(a, 8));
        final Ui.Flow sub = new Ui.Flow(a);
        sub.setPadding(px(a, 10), px(a, 10), px(a, 10), px(a, 10));
        sub.setBackground(round(SURFACE, EDGE, px(a, 12), px(a, 1)));
        col.addView(sub, fullWidth(a, 6));
        final TextView about = text(a, "", 13, FAINT, false);
        col.addView(about, fullWidth(a, 4));
        final LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list, fullWidth(a, 8));
        final TextView status = text(a, "Loading the catalog…", 14, MUTE, false);
        list.addView(status);
        final android.widget.FrameLayout elsewhere = new android.widget.FrameLayout(a);
        col.addView(elsewhere, 3, fullWidth(a, 4));

        final android.content.SharedPreferences prefs = Vpx.prefs(a);
        final String[] mode = {prefs.getString("findMode", "Browse")};
        final String[] filter = {prefs.getString("catFilter", "VPX tables")};
        final String[] letter = {prefs.getString("findLetter", "A")};
        final String[] maker = {prefs.getString("findMaker", "Williams")};
        final List<Game>[] all = new List[]{null};
        final List<Game> shown = new ArrayList<Game>();
        final int[] added = {0};
        final Set<String>[] mine = new Set[]{new HashSet<String>()};
        final Runnable[] apply = new Runnable[1];

        // adds the next rows; called again as the list nears the bottom of the screen
        // a few rows per frame, well ahead of the visible part, so scrolling never stops or jumps back
        final boolean[] adding = {false};
        final int[] gen = {0};
        final Runnable more = new Runnable() { public void run() {
            if (adding[0] || added[0] >= shown.size()) return;
            adding[0] = true;
            final int myGen = gen[0];
            final int target = Math.min(shown.size(), added[0] + 30);
            new Runnable() { public void run() {
                if (myGen != gen[0]) { adding[0] = false; return; }
                int to = Math.min(target, added[0] + 6);
                for (int i = added[0]; i < to; i++) {
                    View r = row(a, shown.get(i), owned(mine[0], shown.get(i)));
                    list.addView(r, fullWidth(a, 8));
                    if (Pad.usingPad) Pad.prepare((ViewGroup) r);
                }
                added[0] = to;
                if (added[0] < target) list.post(this); else adding[0] = false;
            } }.run();
        } };
        col.getViewTreeObserver().addOnScrollChangedListener(new android.view.ViewTreeObserver.OnScrollChangedListener() {
            public void onScrollChanged() {
                if (!col.isAttachedToWindow() || added[0] >= shown.size() || list.getChildCount() == 0) return;
                int[] xy = new int[2];
                list.getChildAt(list.getChildCount() - 1).getLocationOnScreen(xy);
                if (xy[1] < a.getResources().getDisplayMetrics().heightPixels * 4) more.run();
            }
        });

        final Runnable buildChips = new Runnable() { public void run() {
            modes.removeAllViews();
            for (final String m : MODES) modes.addView(mainChip(a, m, m.equals(mode[0]), new Runnable() { public void run() {
                mode[0] = m; prefs.edit().putString("findMode", m).apply(); apply[0].run();
            } }));
            sub.removeAllViews();
            if (mode[0].equals("Browse")) {
                for (final String f : new String[]{"VPX tables", "Not in my library", "Solid state", "Electro-mechanical", "Everything"})
                    sub.addView(subChip(a, f, f.equals(filter[0]), new Runnable() { public void run() {
                        filter[0] = f; prefs.edit().putString("catFilter", f).apply(); apply[0].run(); } }));
            } else if (mode[0].equals("A–Z")) {
                for (char ch = 'A'; ch <= 'Z'; ch++) {
                    final String l = String.valueOf(ch);
                    sub.addView(subChip(a, l, l.equals(letter[0]), new Runnable() { public void run() {
                        letter[0] = l; prefs.edit().putString("findLetter", l).apply(); apply[0].run(); } }));
                }
                sub.addView(subChip(a, "#", "#".equals(letter[0]), new Runnable() { public void run() {
                    letter[0] = "#"; prefs.edit().putString("findLetter", "#").apply(); apply[0].run(); } }));
            } else if (mode[0].equals("Makers & eras")) {
                for (final String m : MAKERS) sub.addView(subChip(a, m, m.equals(maker[0]), new Runnable() { public void run() {
                    maker[0] = m; prefs.edit().putString("findMaker", m).apply(); apply[0].run(); } }));
                for (final String m : ERAS) sub.addView(subChip(a, m, m.equals(maker[0]), new Runnable() { public void run() {
                    maker[0] = m; prefs.edit().putString("findMaker", m).apply(); apply[0].run(); } }));
            }
            Pad.prepare(modes);
            Pad.prepare(sub);
        } };

        apply[0] = new Runnable() { public void run() {
            buildChips.run();
            if (all[0] == null) return;
            final String q = search.getText().toString().trim().toLowerCase(Locale.US);
            mine[0] = libraryNames(a);
            String m = mode[0];
            if (m.equals("Most played")) { mostPlayed(a, all[0], q, list, shown, added, about, more); return; }
            List<Game> base = new ArrayList<Game>();
            String note = "";
            if (m.equals("Classics")) {
                note = "Famous machines everyone should play.";
                for (String n : CLASSICS) { Game x = byName(all[0], n); if (x != null && !base.contains(x)) base.add(x); }
            } else if (m.equals("For you")) {
                base = forYou(a, all[0], mine[0]);
                note = base.isEmpty() ? "Play a few tables first: picks here follow the makers and years you play most." : "Picked from the makers and years you play most.";
            } else {
                for (Game x : all[0]) {
                    if (!x.vpx && !(m.equals("Browse") && filter[0].equals("Everything"))) continue;
                    if (m.equals("Browse")) {
                        String f = filter[0];
                        if (f.equals("Not in my library") && owned(mine[0], x)) continue;
                        if (f.equals("Solid state") && !"SS".equals(x.type)) continue;
                        if (f.equals("Electro-mechanical") && !"EM".equals(x.type)) continue;
                    } else if (m.equals("A–Z")) {
                        char c0 = x.name.length() == 0 ? '#' : Character.toUpperCase(sortName(x.name).charAt(0));
                        boolean isLetter = c0 >= 'A' && c0 <= 'Z';
                        if (letter[0].equals("#") ? isLetter : (!isLetter || c0 != letter[0].charAt(0))) continue;
                    } else if (m.equals("Makers & eras")) {
                        if (!inGroup(x, maker[0])) continue;
                    }
                    base.add(x);
                }
                if (m.equals("A–Z")) Collections.sort(base, new Comparator<Game>() { public int compare(Game p, Game q2) { return sortName(p.name).compareToIgnoreCase(sortName(q2.name)); } });
            }
            shown.clear();
            for (Game x : base) if (q.length() == 0 || x.search.contains(q)) shown.add(x);
            elsewhere.removeAllViews();
            if (q.length() > 1) elsewhere.addView(searchElsewhere(a, search.getText().toString().trim()));
            about.setText(note);
            list.removeAllViews();
            list.addView(text(a, shown.size() + (shown.size() == 1 ? " table" : " tables"), 13, FAINT, false));
            added[0] = 0;
            gen[0]++;
            adding[0] = false;
            more.run();
        } };
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int x, int y, int z) {}
            public void onTextChanged(CharSequence s, int x, int y, int z) {}
            public void afterTextChanged(Editable e) { apply[0].run(); }
        });
        buildChips.run();
        io.execute(new Runnable() { public void run() {
            try {
                final List<Game> gl = load(a, false);
                ui.post(new Runnable() { public void run() { all[0] = gl; apply[0].run(); } });
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    status.setText("Couldn't load the catalog. Check your internet connection and open this tab again.");
                } });
            }
        } });
        return col;
    }

    /** The big choices (Browse, A–Z…): bold, filled when picked. */
    static TextView mainChip(Activity a, String label, boolean on, Runnable click) {
        TextView t = chip(a, label, on, click);
        t.setTextSize(15);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setMinHeight(px(a, 44));
        return t;
    }

    /** The finer choices inside one of them: smaller, plain, accent outline when picked. */
    static TextView subChip(Activity a, String label, boolean on, Runnable click) {
        TextView t = chip(a, label, false, click);
        t.setTextSize(13);
        t.setMinHeight(px(a, 34));
        t.setTextColor(on ? ACCENT : MUTE);
        t.setBackground(round(on ? Ui.withAlpha(ACCENT, 18) : 0x00000000, on ? ACCENT : EDGE, px(a, 17), px(a, on ? 2 : 1)));
        return t;
    }

    /** Search links on the big table sites, for anything the catalog doesn't list. */
    static View searchElsewhere(final Activity a, String query) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(text(a, "Search the table sites", 15, INK, true), fullWidth(a, 14));
        String q;
        try { q = java.net.URLEncoder.encode(query, "UTF-8"); } catch (Exception e) { q = query; }
        String[][] sites = {
                {"VPUniverse", "https://vpuniverse.com/search/?q=" + q + "&type=downloads_file"},
                {"VPForums", "https://www.vpforums.org/index.php?app=core&module=search&do=search&fromMainBar=1&search_app=downloads&search_term=" + q},
                {"Pinball Nirvana", "https://pinballnirvana.com/forums/search/?q=" + q + "&t=resource"},
                {"Virtual Pinball Spreadsheet", "https://virtualpinballspreadsheet.github.io/"},
                {"Internet Archive", "https://archive.org/search?query=" + q + "+visual+pinball"}};
        Ui.Flow f = new Ui.Flow(a);
        for (final String[] s : sites) f.addView(chip(a, s[0] + " ↗", false, new Runnable() { public void run() { open(a, s[1]); } }));
        box.addView(f, fullWidth(a, 4));
        return box;
    }

    static void open(Activity a, String url) {
        try { a.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))); }
        catch (Exception e) { Ui.toast(a, "No browser found"); }
    }

    /** Name for A–Z: without a leading "The ". */
    static String sortName(String n) { return n.regionMatches(true, 0, "The ", 0, 4) ? n.substring(4) : n; }

    static Game byName(List<Game> all, String name) {
        String n = norm(name);
        Game starts = null;
        for (Game x : all) {
            if (!x.vpx) continue;
            String xn = norm(x.name);
            if (xn.equals(n) || norm(sortName(x.name)).equals(norm(sortName(name)))) return x;
            if (starts == null && xn.startsWith(n)) starts = x;
        }
        return starts;
    }

    static boolean inGroup(Game x, String group) {
        if (group.equals("Original")) return x.manufacturer.toLowerCase(Locale.US).contains("original");
        if (group.equals("Electro-mechanical")) return "EM".equals(x.type);
        if (group.startsWith("Solid state")) return "SS".equals(x.type) && x.year >= 1977 && x.year <= 1990;
        if (group.startsWith("DMD era")) return x.year >= 1991 && x.year <= 2000 && !x.manufacturer.toLowerCase(Locale.US).contains("original");
        if (group.startsWith("Modern")) return x.year >= 2001 && !x.manufacturer.toLowerCase(Locale.US).contains("original");
        return x.manufacturer.toLowerCase(Locale.US).startsWith(group.toLowerCase(Locale.US));
    }

    /** Tables like the ones played most: same makers and decades, not already in the library. */
    static List<Game> forYou(Context c, List<Game> all, Set<String> mine) {
        java.util.Map<String, Integer> makers = new java.util.HashMap<String, Integer>();
        java.util.Map<Integer, Integer> decades = new java.util.HashMap<Integer, Integer>();
        int total = 0;
        for (Vpx.Table t : Vpx.listTables(c)) {
            int plays = Vpx.plays(c, t.base);
            if (plays == 0) continue;
            Meta.Info i = Meta.info(c, t.base);
            Game g = byName(all, i.name);
            if (g == null) continue;
            makers.put(g.manufacturer, (makers.containsKey(g.manufacturer) ? makers.get(g.manufacturer) : 0) + plays);
            if (g.year > 0) decades.put(g.year / 10, (decades.containsKey(g.year / 10) ? decades.get(g.year / 10) : 0) + plays);
            total += plays;
        }
        List<Game> out = new ArrayList<Game>();
        if (total == 0) return out;
        final java.util.Map<Game, Integer> score = new java.util.HashMap<Game, Integer>();
        for (Game g : all) {
            if (!g.vpx || owned(mine, g)) continue;
            int s = (makers.containsKey(g.manufacturer) ? makers.get(g.manufacturer) * 2 : 0) + (g.year > 0 && decades.containsKey(g.year / 10) ? decades.get(g.year / 10) : 0);
            if (s > 0) { score.put(g, s); out.add(g); }
        }
        Collections.sort(out, new Comparator<Game>() { public int compare(Game p, Game q) { return score.get(q) - score.get(p); } });
        return out.size() > 60 ? new ArrayList<Game>(out.subList(0, 60)) : out;
    }

    /** "Most played on VPX Plus": the anonymous play counts in the world board's database. */
    static void mostPlayed(final Activity a, final List<Game> all, final String q, final LinearLayout list, final List<Game> shown, final int[] added, final TextView about, final Runnable more) {
        list.removeAllViews();
        list.addView(text(a, "Loading…", 13, FAINT, false));
        about.setText("What VPX Plus players play the most.");
        io.execute(new Runnable() { public void run() {
            List<String> names = null;
            try { names = PlayCounts.top(a, 60); } catch (Exception ignored) {}
            final List<String> fn = names;
            ui.post(new Runnable() { public void run() {
                list.removeAllViews();
                if (fn == null) { list.addView(text(a, "Can't load this right now (no internet?).", 13, MUTE, false)); return; }
                shown.clear();
                for (String n : fn) { Game x = byName(all, n); if (x != null && !shown.contains(x) && (q.length() == 0 || x.search.contains(q))) shown.add(x); }
                if (shown.isEmpty()) list.addView(text(a, "Nothing yet: it fills up as people play.", 13, MUTE, false));
                added[0] = 0;
                more.run();
            } });
        } });
    }

    static void run2(Runnable r) { r.run(); }

    static Set<String> libraryNames(Context c) {
        Set<String> s = new HashSet<String>();
        for (Vpx.Table t : Vpx.listTables(c)) s.add(norm(Meta.info(c, t.base).name));
        return s;
    }
    static boolean owned(Set<String> mine, Game g) { return mine.contains(norm(g.name)); }
    static String norm(String s) { return s == null ? "" : s.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", ""); }

    static View row(final Activity a, final Game g, boolean owned) {
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(a, 10), px(a, 10), px(a, 12), px(a, 10));
        r.setBackground(round(SURFACE, EDGE, px(a, 14), px(a, 1)));
        ImageView img = new ImageView(a);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setBackground(round(0xFF0D0A08, 0, px(a, 10), 0));
        img.setClipToOutline(true);
        r.addView(img, new LinearLayout.LayoutParams(px(a, 96), px(a, 64)));
        thumbFor(img, g);
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(px(a, 12), 0, 0, 0);
        t.addView(text(a, g.name, 16, INK, true));
        t.addView(text(a, (g.manufacturer + (g.year > 0 ? " · " + g.year : "") + (g.mpu.length() > 0 ? " · " + g.mpu : "")).trim(), 13, MUTE, false));
        if (owned) t.addView(text(a, "In your library", 12, GOOD, true));
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showGame(a, g); } });
        return r;
    }

    /** Every picture the catalogue has for a table, best first. */
    static List<String> pictures(Game g) {
        List<String> l = new ArrayList<String>();
        if (g.img != null && g.img.length() > 0) l.add(g.img);
        for (String key : new String[]{"b2sFiles", "tableFiles", "wheelArtFiles", "mediaPackFiles", "topperFiles"}) {
            JSONArray arr = g.json.optJSONArray(key);
            if (arr != null) for (int i = 0; i < arr.length(); i++) {
                JSONObject f = arr.optJSONObject(i);
                String u = f == null ? "" : f.optString("imgUrl", "");
                if (u.length() > 0 && !l.contains(u)) l.add(u);
            }
        }
        return l;
    }

    /** A table's thumbnail: the first picture that loads, else a title card (never a black box). */
    static void thumbFor(final ImageView v, final Game g) {
        final List<String> urls = pictures(g);
        v.setTag(g.id);
        v.setImageDrawable(titleCard(v.getContext(), g));
        for (String u : urls) { Bitmap b = thumbs.get(u); if (b != null) { v.setImageBitmap(b); return; } }
        if (urls.isEmpty()) return;
        io.execute(new Runnable() { public void run() {
            for (final String url : urls) {
                try {
                    File cache = new File(v.getContext().getCacheDir(), "vps_" + Integer.toHexString(url.hashCode()));
                    byte[] data = cache.isFile() ? readAll(new java.io.FileInputStream(cache)) : fetch(url);
                    BitmapFactory.Options op = new BitmapFactory.Options();
                    op.inSampleSize = 2;
                    final Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length, op);
                    if (bm == null) continue;
                    if (!cache.isFile()) { FileOutputStream o = new FileOutputStream(cache); o.write(data); o.close(); }
                    thumbs.put(url, bm);
                    ui.post(new Runnable() { public void run() { if (g.id.equals(v.getTag())) v.setImageBitmap(bm); } });
                    return;
                } catch (Exception ignored) {}
            }
        } });
    }

    static android.graphics.drawable.Drawable titleCard(final Context c, final Game g) {
        return new android.graphics.drawable.Drawable() {
            final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(android.graphics.Canvas cv) {
                android.graphics.Rect b = getBounds();
                int hue = Math.abs(g.name.hashCode()) % 360;
                p.setShader(new android.graphics.LinearGradient(b.left, b.top, b.right, b.bottom,
                        android.graphics.Color.HSVToColor(new float[]{hue, 0.55f, 0.45f}), android.graphics.Color.HSVToColor(new float[]{(hue + 40) % 360, 0.6f, 0.18f}),
                        android.graphics.Shader.TileMode.CLAMP));
                cv.drawRect(b, p);
                p.setShader(null);
                p.setColor(0xFFFFFFFF);
                p.setTextAlign(android.graphics.Paint.Align.CENTER);
                p.setFakeBoldText(true);
                String t = sortName(g.name);
                p.setTextSize(b.height() * 0.22f);
                while (p.measureText(t) > b.width() * 0.9f && p.getTextSize() > b.height() * 0.12f) p.setTextSize(p.getTextSize() - 1);
                if (p.measureText(t) > b.width() * 0.9f) t = t.substring(0, Math.max(1, (int) (t.length() * b.width() * 0.85f / p.measureText(t)))) + "…";
                cv.drawText(t, b.centerX(), b.centerY(), p);
                p.setFakeBoldText(false);
                p.setTextSize(b.height() * 0.14f);
                p.setColor(0xCCFFFFFF);
                cv.drawText((g.manufacturer + (g.year > 0 ? " " + g.year : "")).trim(), b.centerX(), b.centerY() + b.height() * 0.22f, p);
            }
            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter f) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
        };
    }

    static void thumb(final ImageView v, final String url) {
        if (url == null || url.length() == 0) return;
        v.setTag(url);
        Bitmap b = thumbs.get(url);
        if (b != null) { v.setImageBitmap(b); return; }
        io.execute(new Runnable() { public void run() {
            try {
                File cache = new File(v.getContext().getCacheDir(), "vps_" + Integer.toHexString(url.hashCode()));
                byte[] data = cache.isFile() ? readAll(new java.io.FileInputStream(cache)) : fetch(url);
                if (!cache.isFile()) { FileOutputStream o = new FileOutputStream(cache); o.write(data); o.close(); }
                BitmapFactory.Options op = new BitmapFactory.Options();
                op.inSampleSize = 2;
                final Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length, op);
                if (bm == null) return;
                thumbs.put(url, bm);
                ui.post(new Runnable() { public void run() { if (url.equals(v.getTag())) v.setImageBitmap(bm); } });
            } catch (Exception ignored) {}
        } });
    }

    // ================================================================== one table
    static void showGame(final Activity a, final Game g) {
        ScrollView sv = new ScrollView(a);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(a, 18), px(a, 12), px(a, 18), px(a, 18));
        ImageView img = new ImageView(a);
        img.setAdjustViewBounds(true);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        col.addView(img, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(a, 180)));
        thumbFor(img, g);
        col.addView(text(a, g.name, 20, INK, true), fullWidth(a, 10));
        col.addView(text(a, g.manufacturer + (g.year > 0 ? " · " + g.year : "") + (g.mpu.length() > 0 ? " · " + g.mpu : ""), 14, MUTE, false));

        col.addView(text(a, "How to add it: open a table download below and save the file. Do the same for its ROM if it needs one. Come back to VPX Plus and tap Add to library.", 13, MUTE, false), fullWidth(a, 10));
        col.addView(text(a, "Heads-up: most download sites ask you to sign in with a free account first. If a site shows an error or \"not authorized\", sign in (or create an account) on that site, then tap the link again. That's the website, not VPX Plus.", 12, FAINT, false), fullWidth(a, 6));

        JSONObject o = g.json;
        section(a, col, "Table", o.optJSONArray("tableFiles"), true);
        JSONArray roms = o.optJSONArray("romFiles");
        if (roms != null && roms.length() > 0) {
            section(a, col, "ROM (the game's original program)", roms, false);
            boolean have = false;
            for (int i = 0; i < roms.length(); i++) if (Vpx.romZip(a, roms.optJSONObject(i).optString("version")) != null) have = true;
            col.addView(text(a, have ? "You already have this ROM." : "Only download a ROM from a source that has the rights to share it.", 12, have ? GOOD : FAINT, false));
        }
        section(a, col, "Backglass", o.optJSONArray("b2sFiles"), false);
        section(a, col, "Color DMD", o.optJSONArray("altColorFiles"), false);
        section(a, col, "Instruction card", o.optJSONArray("ruleFiles"), false);
        section(a, col, "Video", o.optJSONArray("tutorialFiles"), false);
        String ipdb = o.optString("ipdbUrl", "");
        if (ipdb.length() > 0) col.addView(link(a, "About the real machine (IPDB)", ipdb), fullWidth(a, 12));
        col.addView(searchElsewhere(a, g.name));
        Ui.popup(a, null, null, col, "Close", null);
    }

    /** The catalogue entry for a table (by name, preferring the same maker and year), or null. Off the main thread. */
    static Game match(Context c, String name, String manufacturer, int year) throws Exception {
        List<Game> all = load(c, false);
        String n = norm(name);
        Game best = null;
        for (Game g : all) {
            if (!norm(g.name).equals(n) && !norm(sortName(g.name)).equals(norm(sortName(name)))) continue;
            if (best == null) best = g;
            boolean sameMaker = manufacturer != null && manufacturer.length() > 0 && g.manufacturer.equalsIgnoreCase(manufacturer);
            boolean sameYear = year > 0 && g.year == year;
            if (sameMaker && sameYear) { best = g; break; }
            if (sameMaker || sameYear) best = g;
        }
        if (best == null) best = byName(all, name);
        return best;
    }

    /**
     * Table page: the backglasses, colour DMDs or AltSounds known for this table, to download one (VPX Plus sets it
     * up when you come back, like any other download). kind: "b2sFiles", "altColorFiles" or "altSoundFiles".
     */
    public static void pickExtra(final Activity a, final String name, final String maker, final int year, final String kind, final String title, final String tableBase, final String rom) {
        Ui.toast(a, "Looking up " + title.toLowerCase(Locale.US) + "s…");
        Importer.expectFor(a, tableBase, rom);
        io.execute(new Runnable() { public void run() {
            Game g = null;
            try { g = match(a, name, maker, year); } catch (Exception ignored) {}
            final Game fg = g;
            ui.post(new Runnable() { public void run() {
                if (a.isFinishing()) return;
                LinearLayout col = new LinearLayout(a);
                col.setOrientation(LinearLayout.VERTICAL);
                JSONArray files = fg == null ? null : fg.json.optJSONArray(kind);
                if (files == null || files.length() == 0) {
                    col.addView(text(a, fg == null ? "This table isn't in the catalogue (or it couldn't be loaded). Try the table sites below." : "None listed for this table yet. Try the table sites below.", 14, MUTE, false));
                } else {
                    col.addView(text(a, "Open one, save the file, then come back: VPX Plus puts it in the right place for this table.", 13, MUTE, false));
                    section(a, col, title, files, false);
                }
                col.addView(searchElsewhere(a, name + " " + (kind.equals("b2sFiles") ? "backglass" : kind.equals("altColorFiles") ? "serum" : "altsound")));
                Ui.popup(a, title + " for " + name, null, col, "Close", null);
            } });
        } });
    }

    static void section(Activity a, LinearLayout col, String title, JSONArray files, boolean vpxOnly) {
        if (files == null || files.length() == 0) return;
        List<JSONObject> list = new ArrayList<JSONObject>();
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.optJSONObject(i);
            if (f == null) continue;
            if (vpxOnly && !"VPX".equalsIgnoreCase(f.optString("tableFormat"))) continue;
            list.add(f);
        }
        if (list.isEmpty()) return;
        Collections.sort(list, new Comparator<JSONObject>() {
            public int compare(JSONObject x, JSONObject y) { return Long.compare(y.optLong("updatedAt"), x.optLong("updatedAt")); }
        });
        TextView h = text(a, title, 16, INK, true);
        h.setPadding(0, px(a, 16), 0, px(a, 4));
        col.addView(h);
        int shown = 0;
        for (JSONObject f : list) {
            if (shown++ >= 6) break;
            JSONArray urls = f.optJSONArray("urls");
            String url = null;
            if (urls != null) for (int i = 0; i < urls.length(); i++) {
                JSONObject u = urls.optJSONObject(i);
                if (u != null && !u.optBoolean("broken", false)) { url = u.optString("url"); break; }
            }
            if (url == null) continue;
            StringBuilder label = new StringBuilder();
            String name = f.optString("title", "");
            if (name.length() == 0) name = f.optString("version", "");
            JSONArray authors = f.optJSONArray("authors");
            if (authors != null && authors.length() > 0) {
                label.append(authors.optString(0));
                if (authors.length() > 1) label.append(" +").append(authors.length() - 1);
            }
            if (name.length() > 0) label.append(label.length() > 0 ? " · " : "").append(name.startsWith("v") || !Character.isDigit(name.charAt(0)) ? name : "v" + name);
            String comment = f.optString("comment", "");
            if (comment.length() > 0) label.append(" · ").append(comment);
            col.addView(link(a, label.length() > 0 ? label.toString() : "Download", url), fullWidth(a, 6));
        }
    }

    static View link(final Activity a, String label, final String url) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(px(a, 12), px(a, 10), px(a, 12), px(a, 10));
        r.setBackground(round(SURFACE2, EDGE, px(a, 12), px(a, 1)));
        r.addView(text(a, label, 14, INK, false));
        String host = Uri.parse(url).getHost();
        r.addView(text(a, (host == null ? url : host.replaceFirst("^www\\.", "")) + "  ↗", 12, ACCENT, true));
        r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
            catch (Exception e) { toast(a, "No browser to open the link"); }
        } });
        return r;
    }
}
