package org.vpinball.app.plus;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Storage, assets, table list and table launching. Uses plain file access (the app requires all-files access). */
public final class Vpx {
    static final String TAG = "VpxPlus";
    public static final String PREFS = "plus";

    public static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ permission + folder
    public static boolean hasAllFilesAccess() {
        try { return Environment.isExternalStorageManager(); } catch (Throwable t) { return false; }
    }

    /** Suggested library folder: Internal storage/VPX Plus (Tables and ROMs inside it). */
    public static File defaultRoot() { return new File(Environment.getExternalStorageDirectory(), "VPX Plus"); }

    /** Creates the simple layout: Tables and ROMs folders, plus a note on where things go. */
    public static void createLayout(File dir) {
        if (childCI(dir, "tables") == null) new File(dir, "Tables").mkdirs();
        boolean legacy = childCI(childCI(dir, "tables"), "pinmame") != null || childCI(dir, "pinmame") != null;
        if (!legacy && childCI(dir, "roms") == null) new File(dir, "ROMs").mkdirs();
        File note = new File(dir, "Put files here.txt");
        if (!note.exists()) {
            try {
                java.io.FileWriter w = new java.io.FileWriter(note);
                w.write("VPX Plus library\n\nDrop downloaded tables, ROMs, backglasses and color files straight into this folder\n"
                        + "(zipped or not). VPX Plus sorts them into the right place the next time you open it:\n\n"
                        + "  Tables  - .vpx tables, .directb2s backglasses, table images and settings\n"
                        + "  ROMs    - ROM .zip files (keep them zipped, e.g. afm_113b.zip)\n"
                        + "  altcolor, altsound - color DMD and sound packs (one folder per ROM)\n");
                w.close();
            } catch (Exception ignored) {}
        }
    }

    /** The VPX folder, or null if not chosen yet. Migrates the original app's saved folder. */
    public static File root(Context c) {
        SharedPreferences p = prefs(c);
        String s = p.getString("root", null);
        if (s == null) {
            String old = c.getSharedPreferences("vpx", Context.MODE_PRIVATE).getString("VPXMainDir", null);
            if (old != null) {
                File f = treeUriToFile(Uri.parse(old));
                if (f != null) { s = f.getAbsolutePath(); p.edit().putString("root", s).apply(); }
            }
        }
        return s == null ? null : new File(s);
    }

    public static void setRoot(Context c, File dir) {
        prefs(c).edit().putString("root", dir.getAbsolutePath()).remove("assetsStamp").apply();
        // keep the original app's key in sync so both launchers agree
        try {
            c.getSharedPreferences("vpx", Context.MODE_PRIVATE).edit().putString("VPXMainDir",
                    DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", fileToDocId(dir)).toString()).apply();
        } catch (Throwable ignored) {}
    }

    static String fileToDocId(File f) {
        String ext = Environment.getExternalStorageDirectory().getAbsolutePath();
        String p = f.getAbsolutePath();
        if (p.startsWith(ext)) return "primary:" + p.substring(ext.length()).replaceFirst("^/", "");
        if (p.startsWith("/storage/")) {
            String rest = p.substring(9);
            int s = rest.indexOf('/');
            return s < 0 ? rest + ":" : rest.substring(0, s) + ":" + rest.substring(s + 1);
        }
        return "primary:" + p;
    }

    /** content://com.android.externalstorage.documents/tree/primary%3Avpx -> /storage/emulated/0/vpx */
    public static File treeUriToFile(Uri tree) {
        try {
            String id = DocumentsContract.getTreeDocumentId(tree);
            int colon = id.indexOf(':');
            String vol = colon < 0 ? id : id.substring(0, colon);
            String rel = colon < 0 ? "" : id.substring(colon + 1);
            File base = "primary".equalsIgnoreCase(vol) ? Environment.getExternalStorageDirectory() : new File("/storage/" + vol);
            return rel.length() == 0 ? base : new File(base, rel);
        } catch (Throwable t) {
            return null;
        }
    }

    public static File tablesDir(Context c) {
        File r = root(c);
        if (r == null) return null;
        File t = childCI(r, "tables");
        return t != null ? t : new File(r, "Tables");
    }

    /** Case-insensitive child lookup (VPX itself matches folder names case-insensitively). */
    public static File childCI(File dir, String name) {
        if (dir == null) return null;
        File exact = new File(dir, name);
        if (exact.exists()) return exact;
        String[] list = dir.list();
        if (list == null) return null;
        for (String n : list) if (n.equalsIgnoreCase(name)) return new File(dir, n);
        return null;
    }

    /**
     * PinMAME folders in the order the engine uses them: Tables/pinmame (older layout), <root>/pinmame (older layout),
     * then the library folder itself (simple layout: ROMs, altcolor, nvram... directly inside it).
     */
    public static List<File> pinmameDirs(Context c) {
        List<File> out = new ArrayList<File>();
        File a = childCI(tablesDir(c), "pinmame");
        File b = childCI(root(c), "pinmame");
        if (a != null && a.isDirectory() && childCI(a, "roms") != null) out.add(a);
        if (b != null && b.isDirectory()) out.add(b);
        File r = root(c);
        if (r != null && childCI(r, "roms") != null) out.add(r);
        return out;
    }

    /** Folder the engine will use for ROMs and machine data (the library folder itself for new libraries). */
    public static File activePinmame(Context c) {
        List<File> d = pinmameDirs(c);
        if (!d.isEmpty()) return d.get(0);
        return root(c);
    }

    /** Path of f inside the library folder, for showing to people ("" for the library itself, else "Tables" etc.). */
    public static String relative(Context c, File f) {
        File r = root(c);
        if (f == null || r == null) return "";
        String rp = r.getAbsolutePath(), fp = f.getAbsolutePath();
        if (fp.equals(rp)) return "";
        if (fp.startsWith(rp + "/")) return fp.substring(rp.length() + 1) + (fp.endsWith("/") ? "" : "");
        return fp;
    }

    /** True when the machine for this ROM has run here before (its memory was saved). */
    public static boolean hasNvram(Context c, String rom) {
        for (File pm : pinmameDirs(c)) {
            File nv = childCI(childCI(pm, "nvram"), rom + ".nv");
            if (nv != null && nv.isFile()) return true;
        }
        return false;
    }

    public static File romZip(Context c, String rom) {
        if (rom == null) return null;
        for (File pm : pinmameDirs(c)) {
            File f = childCI(childCI(pm, "roms"), rom + ".zip");
            if (f != null && f.isFile()) return f;
        }
        return null;
    }

    /** The engine's log (in the engine's own preferences folder). */
    public static File engineLog(Context c) {
        String p = Engine.prefsPath();
        if (p == null || p.length() == 0) return null;
        File f = new File(p, "vpinball.log");
        return f.isFile() ? f : null;
    }

    /** Last bytes of the engine log as text, or null. */
    public static String logTail(Context c, int bytes) {
        File f = engineLog(c);
        if (f == null || !f.isFile()) return null;
        try {
            java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r");
            long len = raf.length(), from = Math.max(0, len - bytes);
            byte[] b = new byte[(int) (len - from)];
            raf.seek(from);
            raf.readFully(b);
            raf.close();
            return new String(b, "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    public static File tableIni(Context c, String base) {
        File t = tablesDir(c);
        return t == null ? null : new File(t, base + ".ini");
    }

    // ------------------------------------------------------------------ tables
    public static final class Table {
        public final File vpx;
        public final String base;
        public Table(File f) { vpx = f; String n = f.getName(); base = n.substring(0, n.length() - 4); }
        public String fileName() { return vpx.getName(); }
    }

    /** The .vpx for a table name, or null. */
    public static File tableFile(Context c, String base) {
        File d = tablesDir(c);
        File f = d == null ? null : childCI(d, base + ".vpx");
        return f != null && f.isFile() ? f : null;
    }

    public static List<Table> listTables(Context c) {
        List<Table> out = new ArrayList<Table>();
        File t = tablesDir(c);
        File[] files = t == null ? null : t.listFiles();
        if (files == null) return out;
        for (File f : files) {
            String n = f.getName();
            if (f.isFile() && n.toLowerCase(Locale.US).endsWith(".vpx") && !n.startsWith(".") && !isHidden(c, f)) out.add(new Table(f));
        }
        Collections.sort(out, new java.util.Comparator<Table>() {
            public int compare(Table a, Table b) { return a.base.compareToIgnoreCase(b.base); }
        });
        return out;
    }

    // ------------------------------------------------------------------ tables removed from the list (files kept)
    /** Hidden until the file changes (a new download of it shows up again). */
    static boolean isHidden(Context c, File f) {
        long at = prefs(c).getLong("hidden:" + f.getName(), 0);
        return at > 0 && f.lastModified() <= at;
    }

    public static void hide(Context c, File f) { prefs(c).edit().putLong("hidden:" + f.getName(), Math.max(System.currentTimeMillis(), f.lastModified())).apply(); }

    public static List<String> hiddenNames(Context c) {
        List<String> l = new ArrayList<String>();
        for (String k : prefs(c).getAll().keySet()) if (k.startsWith("hidden:")) l.add(k.substring(7));
        Collections.sort(l);
        return l;
    }

    public static void unhideAll(Context c) {
        SharedPreferences.Editor e = prefs(c).edit();
        for (String k : prefs(c).getAll().keySet()) if (k.startsWith("hidden:")) e.remove(k);
        e.apply();
    }

    // ------------------------------------------------------------------ favourites + stats
    public static Set<String> favorites(Context c) {
        return new HashSet<String>(prefs(c).getStringSet("favs", new HashSet<String>()));
    }

    public static void setFavorite(Context c, String base, boolean on) {
        Set<String> s = favorites(c);
        if (on) s.add(base); else s.remove(base);
        prefs(c).edit().putStringSet("favs", s).apply();
    }

    public static int plays(Context c, String base) { return prefs(c).getInt("plays:" + base, 0); }
    public static long lastPlayed(Context c, String base) { return prefs(c).getLong("last:" + base, 0); }
    public static long playSeconds(Context c, String base) { return prefs(c).getLong("secs:" + base, 0); }

    /** Called when we come back from a game. */
    public static void finishSession(Context c) {
        SharedPreferences p = prefs(c);
        String base = p.getString("session", null);
        long start = p.getLong("sessionStart", 0);
        if (base == null || start == 0) return;
        long secs = Math.max(0, (System.currentTimeMillis() - start) / 1000);
        if (secs > 12 * 3600) secs = 0; // ignore nonsense (phone slept with game open, clock change)
        String rom = p.getString("sessionRom", ""), game = p.getString("sessionGame", base);
        p.edit().putLong("secs:" + base, p.getLong("secs:" + base, 0) + secs).remove("session").remove("sessionStart").remove("sessionRom").remove("sessionGame").apply();
    }

    /** "Restart table" from the game menu: once the player has fully closed, start the same table again. */
    public static void relaunchIfAsked(final Activity a) {
        final String base = prefs(a).getString("relaunch", null);
        if (base == null) return;
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.postDelayed(new Runnable() {
            int tries;
            public void run() {
                if (a.isFinishing() || prefs(a).getString("relaunch", null) == null) return;
                if (PlayActivity.running != null && tries++ < 10) { h.postDelayed(this, 500); return; }
                prefs(a).edit().remove("relaunch").apply();
                File td = tablesDir(a);
                File f = td == null ? null : new File(td, base + ".vpx");
                if (f == null || !f.isFile()) return;
                String err = launch(a, new Table(f));
                if (err != null) android.widget.Toast.makeText(a, err, android.widget.Toast.LENGTH_LONG).show();
            }
        }, 700);
    }

    // ------------------------------------------------------------------ launch
    /** Starts a table. Returns an error message, or null. */
    public static String launch(Activity a, Table t) {
        Context c = a.getApplicationContext();
        if (root(c) == null) return "Choose your tables folder first.";
        if (!hasAllFilesAccess()) return "Allow all-files access first (Settings, Library).";
        if (!t.vpx.isFile()) return "The table file is missing: " + t.vpx.getName();
        Activity live = PlayActivity.running;
        if (live != null && !live.isFinishing()) {
            a.startActivity(new Intent(a, PlayActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            return "A table is still open. Exit it first to start another.";
        }
        if (!Engine.isReady()) return "The engine is still starting. Try again in a moment.";
        String rom = Meta.cachedRom(c, t.vpx);
        if (rom != null && rom.length() > 0 && romZip(c, rom) == null)
            return "This table needs the ROM " + rom + ".zip, which isn't in your ROMs folder. Open the table to add it.";
        prefs(c).edit().putInt("plays:" + t.base, plays(c, t.base) + 1).putLong("last:" + t.base, System.currentTimeMillis())
          .putString("session", t.base).putLong("sessionStart", System.currentTimeMillis())
          .putString("sessionRom", rom == null ? "" : rom).putString("sessionGame", Meta.info(c, t.base).name).apply();
        PlayCounts.record(c, Meta.info(c, t.base).name);
        Engine.prepareTable(c, t);
        Intent i = new Intent(a, PlayActivity.class);
        i.putExtra("path", t.vpx.getAbsolutePath());
        i.putExtra("table", t.base);
        a.startActivity(i);
        a.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        return null;
    }
}
