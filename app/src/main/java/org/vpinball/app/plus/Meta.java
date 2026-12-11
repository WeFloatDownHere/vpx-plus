package org.vpinball.app.plus;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Table metadata: name/manufacturer/year, era, ROM name detection, artwork. */
public final class Meta {
    static final String TAG = "VpxPlusMeta";

    // ------------------------------------------------------------------ database (from the public Virtual Pinball Spreadsheet)
    /** row = manufacturer, year, board, game name, type(EM/SS/PM/...) */
    private static Map<String, String[]> romExact, romPrefix;
    private static Map<String, List<String[]>> byName;

    static synchronized void load(Context c) {
        if (romExact != null) return;
        romExact = new HashMap<String, String[]>();
        romPrefix = new HashMap<String, String[]>();
        byName = new HashMap<String, List<String[]>>();
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getAssets().open("dmdmod/roms.tsv"), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.length() < 3) continue;
                String[] f = line.substring(1).split("\t", -1);
                if (f.length < 5) continue;
                String[] row = {f[1], f[2], f[3], f[4], f.length > 5 ? f[5] : "SS"};
                char k = line.charAt(0);
                if (k == '=') romExact.put(f[0], row);
                else if (k == '~') romPrefix.put(f[0], row);
                else if (k == '#') {
                    List<String[]> l = byName.get(f[0]);
                    if (l == null) { l = new ArrayList<String[]>(); byName.put(f[0], l); }
                    l.add(row);
                }
            }
            r.close();
        } catch (Exception e) {
            Log.w(TAG, "db", e);
        }
    }

    public static String[] lookupRom(Context c, String rom) {
        if (rom == null || rom.length() == 0) return null;
        load(c);
        rom = rom.toLowerCase(Locale.US);
        String[] e = romExact.get(rom);
        int u = rom.indexOf('_');
        String[] p = romPrefix.get(u > 0 ? rom.substring(0, u) : rom);
        if (p == null && u > 0) p = romExact.get(rom.substring(0, u));
        if (e != null && !"Original".equals(e[0])) return e;
        if (p != null && !"Original".equals(p[0])) return p;
        return e != null ? e : p;
    }

    static String norm(String s) {
        return s.toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static final Pattern FILE_NAME = Pattern.compile("^(.*?)\\s*\\((.+?)\\s+((?:19|20)\\d\\d)\\)(.*)$");

    /** What we know about a table. */
    public static final class Info {
        public String name, manufacturer = "", board = "", type = "";
        public int year;
        public String era() {
            if ("EM".equals(type)) return "EM";
            if (manufacturer.toLowerCase(Locale.US).contains("original")) return "Original";
            if (year == 0) return "Other";
            if (year < 1978 && !"SS".equals(type)) return "EM";
            if (year < 1991) return "Solid state";
            if (year < 2013) return "DMD";
            return "Modern";
        }
        public String subtitle() {
            StringBuilder sb = new StringBuilder();
            if (manufacturer.length() > 0) sb.append(manufacturer);
            if (year > 0) sb.append(sb.length() > 0 ? " · " : "").append(year);
            return sb.toString();
        }
    }

    private static final Map<String, Info> infoCache = new HashMap<String, Info>();

    /** Parses "Name (Manufacturer Year) extra" and enriches from the database. */
    public static synchronized Info info(Context c, String base) {
        Info cached = infoCache.get(base);
        if (cached != null) return cached;
        load(c);
        Info i = new Info();
        Matcher m = FILE_NAME.matcher(base.replace('_', ' '));
        if (m.matches()) {
            i.name = m.group(1).trim();
            i.manufacturer = m.group(2).trim();
            try { i.year = Integer.parseInt(m.group(3)); } catch (Exception ignored) {}
        } else {
            i.name = base.replace('_', ' ').trim();
        }
        List<String[]> rows = byName.get(norm(i.name));
        if (rows != null && !rows.isEmpty()) {
            String[] best = null;
            for (String[] r : rows) {
                int y = parseInt(r[1]);
                boolean sameYear = i.year == 0 || y == i.year;
                boolean sameMan = i.manufacturer.length() == 0 || norm(r[0]).equals(norm(i.manufacturer));
                if (sameYear && sameMan) { best = r; break; }
                if (best == null && sameYear) best = r;
            }
            if (best == null && i.year == 0) best = rows.get(0);
            if (best != null) {
                if (i.manufacturer.length() == 0) i.manufacturer = best[0];
                if (i.year == 0) i.year = parseInt(best[1]);
                i.board = best[2];
                i.type = best[4];
            }
        }
        infoCache.put(base, i);
        return i;
    }

    static int parseInt(String s) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; } }

    // ------------------------------------------------------------------ ROM name from the table script
    private static final Pattern GAME_NAME = Pattern.compile("(?i)\\bc?GameName\\s*=\\s*\"([A-Za-z0-9_\\-]{2,32})\"");

    /** Cached ROM name for a table: "" = table doesn't use a ROM, null = not scanned yet. */
    public static String cachedRom(Context c, File vpx) {
        List<String> l = cachedRoms(c, vpx);
        return l == null ? null : l.isEmpty() ? "" : l.get(0);
    }

    private static String key(File f) { return f.getName() + "|" + f.length() + "|" + f.lastModified(); }

    /** Scans the .vpx for the ROM the script asks for. Slow (reads the file): call off the main thread. */
    public static String scanRom(Context c, File vpx) {
        List<String> all = scanRoms(c, vpx);
        return all == null ? null : all.isEmpty() ? "" : all.get(0);
    }

    /**
     * Every ROM name the table's script can load (lower case), in the order found; commented-out lines are
     * ignored. A table that picks between versions (e.g. tz_92 / tz_94h) lists them all, so all can be checked.
     * Empty = no ROM; null = can't read the file.
     */
    public static List<String> scanRoms(Context c, File vpx) {
        String k = key(vpx);
        SharedPreferences p = c.getSharedPreferences("romcache2", Context.MODE_PRIVATE);
        String hit = p.getString(k, null);
        if (hit != null) return split(hit);
        java.util.LinkedHashSet<String> found = new java.util.LinkedHashSet<String>();
        InputStream in = null;
        try {
            in = new BufferedInputStream(new FileInputStream(vpx), 1 << 16);
            byte[] buf = new byte[1 << 20];
            String carry = "";
            int n;
            while ((n = readFully(in, buf)) > 0) {
                String chunk = carry + new String(buf, 0, n, "ISO-8859-1");
                int from = carry.length() > 0 ? Math.max(0, carry.length() - 80) : 0;
                Matcher m = GAME_NAME.matcher(chunk);
                while (m.find()) {
                    if (m.start() < from) continue; // already seen in the previous chunk
                    int ls = Math.max(chunk.lastIndexOf('\n', m.start()), chunk.lastIndexOf('\r', m.start())) + 1;
                    String before = chunk.substring(ls, m.start()).trim().toLowerCase(Locale.US);
                    if (before.startsWith("'") || before.startsWith("rem ") || before.contains("'")) continue;
                    found.add(m.group(1).toLowerCase(Locale.US));
                }
                carry = chunk.length() > 400 ? chunk.substring(chunk.length() - 400) : chunk;
            }
        } catch (Exception e) {
            Log.w(TAG, "scan " + vpx, e);
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
        }
        StringBuilder sb = new StringBuilder();
        for (String s : found) sb.append(sb.length() == 0 ? "" : "|").append(s);
        p.edit().putString(k, sb.toString()).apply();
        c.getSharedPreferences("romcache", Context.MODE_PRIVATE).edit().putString(k, found.isEmpty() ? "" : found.iterator().next()).apply();
        return new ArrayList<String>(found);
    }

    /** Cached list of every ROM a table can load, or null when not scanned yet. */
    public static List<String> cachedRoms(Context c, File vpx) {
        String hit = c.getSharedPreferences("romcache2", Context.MODE_PRIVATE).getString(key(vpx), null);
        return hit == null ? null : split(hit);
    }

    /** Adds a ROM the table turned out to need (seen when it was played) to its list. */
    public static void addRom(Context c, File vpx, String rom) {
        if (vpx == null) return;
        List<String> l = cachedRoms(c, vpx);
        if (l == null) l = new ArrayList<String>();
        if (l.contains(rom)) return;
        l.add(rom);
        StringBuilder sb = new StringBuilder();
        for (String s : l) sb.append(sb.length() == 0 ? "" : "|").append(s);
        c.getSharedPreferences("romcache2", Context.MODE_PRIVATE).edit().putString(key(vpx), sb.toString()).apply();
    }

    static List<String> split(String s) {
        List<String> l = new ArrayList<String>();
        for (String x : s.split("\\|")) if (x.length() > 0) l.add(x);
        return l;
    }

    private static int readFully(InputStream in, byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int k = in.read(b, off, b.length - off);
            if (k < 0) break;
            off += k;
        }
        return off;
    }

    // ------------------------------------------------------------------ artwork
    private static final String[] IMG_EXT = {".png", ".jpg", ".jpeg", ".webp"};
    private static final String[] IMG_DIRS = {"", "covers", "media", "images", "wheels", "backglasses"};

    public static File findImage(Context c, String base) {
        File t = Vpx.tablesDir(c);
        if (t == null) return null;
        for (String d : IMG_DIRS) {
            File dir = d.length() == 0 ? t : Vpx.childCI(t, d);
            if (dir == null) continue;
            for (String e : IMG_EXT) {
                File f = Vpx.childCI(dir, base + e);
                if (f != null && f.isFile()) return f;
            }
        }
        return null;
    }

    public static File findB2s(Context c, String base) {
        File f = Vpx.childCI(Vpx.tablesDir(c), base + ".directb2s");
        return f != null && f.isFile() ? f : null;
    }

    /** Cover bitmap (loaded off the main thread), max ~targetW wide. Uses a disk cache for backglass extracts. */
    public static Bitmap loadArt(Context c, String base, int targetW) {
        try {
            File img = findImage(c, base);
            if (img != null) return decodeFile(img, targetW);
            File b2s = findB2s(c, base);
            if (b2s == null) {
                Info in = info(c, base);
                return Catalog.previewFor(c, in.name, in.manufacturer, in.year, targetW);
            }
            File cacheDir = new File(c.getCacheDir(), "art");
            cacheDir.mkdirs();
            File cached = new File(cacheDir, Integer.toHexString((b2s.getName() + b2s.length() + b2s.lastModified()).hashCode()) + ".jpg");
            if (cached.isFile()) return decodeFile(cached, targetW);
            byte[] png = extractBackglass(b2s);
            if (png == null) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(png, 0, png.length, o);
            o.inSampleSize = sample(o.outWidth, 900);
            o.inJustDecodeBounds = false;
            Bitmap bm = BitmapFactory.decodeByteArray(png, 0, png.length, o);
            if (bm == null) return null;
            FileOutputStream out = new FileOutputStream(cached);
            bm.compress(Bitmap.CompressFormat.JPEG, 85, out);
            out.close();
            return bm;
        } catch (Throwable t) {
            Log.w(TAG, "art " + base, t);
            return null;
        }
    }

    static Bitmap decodeFile(File f, int targetW) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        o.inSampleSize = sample(o.outWidth, targetW);
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
    }

    static int sample(int w, int target) {
        int s = 1;
        while (w / (s * 2) >= target) s *= 2;
        return s;
    }

    /** Pulls the base64 BackglassImage out of a .directb2s (XML) without loading the whole file as text. */
    static byte[] extractBackglass(File b2s) throws IOException {
        InputStream in = new BufferedInputStream(new FileInputStream(b2s), 1 << 16);
        try {
            if (!skipTo(in, "<BackglassImage")) return null;
            if (!skipTo(in, "Value=\"")) return null;
            InputStream b64 = new Base64Until(in);
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 20);
            InputStream dec = java.util.Base64.getMimeDecoder().wrap(b64);
            byte[] buf = new byte[1 << 15];
            int k;
            while ((k = dec.read(buf)) > 0) {
                out.write(buf, 0, k);
                if (out.size() > 40 << 20) return null; // absurd size guard
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    static boolean skipTo(InputStream in, String marker) throws IOException {
        byte[] m = marker.getBytes("US-ASCII");
        int matched = 0, b;
        while ((b = in.read()) >= 0) {
            if (b == m[matched]) { if (++matched == m.length) return true; }
            else matched = b == m[0] ? 1 : 0;
        }
        return false;
    }

    /** Reads base64 characters until the closing quote, dropping XML entities such as &#xD;&#xA;. */
    static final class Base64Until extends FilterInputStream {
        boolean done;
        Base64Until(InputStream in) { super(in); }
        @Override public int read() throws IOException {
            while (!done) {
                int b = in.read();
                if (b < 0 || b == '"') { done = true; return -1; }
                if (b == '&') { while (b >= 0 && b != ';') b = in.read(); continue; }
                if ((b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9') || b == '+' || b == '/' || b == '=') return b;
            }
            return -1;
        }
        @Override public int read(byte[] buf, int off, int len) throws IOException {
            int n = 0;
            while (n < len) {
                int b = read();
                if (b < 0) break;
                buf[off + n++] = (byte) b;
            }
            return n == 0 && done ? -1 : n;
        }
    }
}
