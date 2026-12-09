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

        final Ui.Flow chips = new Ui.Flow(a);
        col.addView(chips, fullWidth(a, 8));
        final LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list, fullWidth(a, 8));
        final TextView status = text(a, "Loading the catalog…", 14, MUTE, false);
        list.addView(status);

        final String[] filter = {Vpx.prefs(a).getString("catFilter", "VPX tables")};
        final List<Game>[] all = new List[]{null};
        final Runnable[] apply = new Runnable[1];
        final Runnable buildChips = new Runnable() { public void run() {
            chips.removeAllViews();
            for (final String f : new String[]{"VPX tables", "Not in my library", "Solid state", "Electro-mechanical", "Everything"}) {
                chips.addView(chip(a, f, f.equals(filter[0]), new Runnable() { public void run() {
                    filter[0] = f;
                    Vpx.prefs(a).edit().putString("catFilter", f).apply();
                    run2(apply[0]);
                } }));
            }
        } };
        apply[0] = new Runnable() { public void run() {
            buildChips.run();
            if (all[0] == null) return;
            String q = search.getText().toString().trim().toLowerCase(Locale.US);
            Set<String> mine = libraryNames(a);
            List<Game> shown = new ArrayList<Game>();
            for (Game g : all[0]) {
                if (q.length() > 0 && !g.search.contains(q)) continue;
                String f = filter[0];
                if (f.equals("VPX tables") && !g.vpx) continue;
                if (f.equals("Not in my library") && (!g.vpx || owned(mine, g))) continue;
                if (f.equals("Solid state") && !(g.vpx && "SS".equals(g.type))) continue;
                if (f.equals("Electro-mechanical") && !(g.vpx && "EM".equals(g.type))) continue;
                shown.add(g);
            }
            list.removeAllViews();
            list.addView(text(a, shown.size() + (shown.size() == 1 ? " table" : " tables"), 13, FAINT, false));
            int limit = Math.min(shown.size(), 150);
            for (int i = 0; i < limit; i++) list.addView(row(a, shown.get(i), owned(mine, shown.get(i))), fullWidth(a, 8));
            if (shown.size() > limit) list.addView(text(a, "Showing the first " + limit + ". Search to narrow it down.", 13, MUTE, false), fullWidth(a, 10));
        } };
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int x, int y, int z) {}
            public void onTextChanged(CharSequence s, int x, int y, int z) {}
            public void afterTextChanged(Editable e) { apply[0].run(); }
        });
        buildChips.run();
        io.execute(new Runnable() { public void run() {
            try {
                final List<Game> g = load(a, false);
                ui.post(new Runnable() { public void run() { all[0] = g; apply[0].run(); } });
            } catch (final Exception e) {
                ui.post(new Runnable() { public void run() {
                    status.setText("Couldn't load the catalog. Check your internet connection and open this tab again.");
                } });
            }
        } });
        return col;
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
        thumb(img, g.img);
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
        thumb(img, g.img);
        col.addView(text(a, g.name, 20, INK, true), fullWidth(a, 10));
        col.addView(text(a, g.manufacturer + (g.year > 0 ? " · " + g.year : "") + (g.mpu.length() > 0 ? " · " + g.mpu : ""), 14, MUTE, false));

        col.addView(text(a, "How to add it: open a table download below and save the file. Do the same for its ROM if it needs one. Come back to VPX Plus and tap Add to library.", 13, MUTE, false), fullWidth(a, 10));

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
        Ui.popup(a, null, null, col, "Close", null);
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
