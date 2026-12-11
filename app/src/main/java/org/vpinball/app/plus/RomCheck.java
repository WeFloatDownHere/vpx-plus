package org.vpinball.app.plus;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * ROM dependency checks for a table, before it is played.
 *
 *  - Which ROM: from the table script (Meta.scanRom), cached per table file.
 *  - Is it there: the ROMs folder(s) the engine reads.
 *  - Dependencies: a "clone" ROM set (e.g. afm_113b) in split form only holds the files that differ from its
 *    parent (afm_113); the parent zip is then needed too. Parents come from PinMAME's own game list.
 *  - Is it the right one: every file in a zip carries a checksum (CRC-32). Each file is read back and checked
 *    against it (a damaged download fails), and the set is compared with the checksums PinMAME expects for that
 *    exact ROM version, so a different version is never silently used in its place.
 *  - Results are cached per zip (size and date), so a ROM is only verified again when it changes.
 *
 * Where ROMs come from is kept separate (see {@link Source}); today that is the player's own files.
 */
public final class RomCheck {
    private RomCheck() {}

    public static final int OK = 0, NOT_NEEDED = 1, MISSING = 2, PARENT_MISSING = 3, MISMATCH = 4, DAMAGED = 5, UNVERIFIED = 6;

    public static final class Result {
        public int status;
        public String rom = "", parent = "";
        public File zip;
        public final List<String> otherVersions = new ArrayList<String>();
        public String title = "", detail = "";
        /** Play is allowed (OK, not needed, or a check we can't do). */
        public boolean playable() { return status == OK || status == NOT_NEEDED || status == UNVERIFIED || status == MISMATCH; }
        /** A problem the player should hear about before playing. */
        public boolean warn() { return status != OK && status != NOT_NEEDED && status != UNVERIFIED; }
    }

    /** A place ROMs can come from. Kept as a list so more (licensed) sources can be added later. */
    public interface Source {
        String label();
        String explain(String rom);
    }

    public static final Source OWN_FILES = new Source() {
        public String label() { return "Your own file"; }
        public String explain(String rom) { return "Choose " + rom + ".zip on this device. It is checked, then put in the ROMs folder."; }
    };

    public static final Source[] SOURCES = {OWN_FILES};

    // ------------------------------------------------------------------ PinMAME's list of ROM sets
    private static JSONObject db;

    static synchronized JSONObject db(Context c) {
        if (db != null) return db;
        try {
            InputStream in = c.getAssets().open("pinmame_roms.json");
            byte[] b = readAll(in);
            db = new JSONObject(new String(b, "UTF-8"));
        } catch (Exception e) {
            db = new JSONObject();
        }
        return db;
    }

    static String parentOf(Context c, String rom) {
        JSONObject e = db(c).optJSONObject(rom.toLowerCase(Locale.US));
        return e == null ? "" : e.optString("p", "");
    }

    /** name -> CRC for the files PinMAME expects in this set, or null when unknown. */
    static Map<String, Long> expected(Context c, String rom) {
        JSONObject e = db(c).optJSONObject(rom.toLowerCase(Locale.US));
        if (e == null) return null;
        JSONArray f = e.optJSONArray("f");
        if (f == null) return null;
        Map<String, Long> m = new HashMap<String, Long>();
        for (int i = 0; i < f.length(); i++) {
            JSONArray p = f.optJSONArray(i);
            if (p != null) m.put(p.optString(0).toLowerCase(Locale.US), Long.parseLong(p.optString(1), 16));
        }
        return m;
    }

    /** True when PinMAME knows a set by this name. */
    public static boolean known(Context c, String rom) { return db(c).has(rom.toLowerCase(Locale.US)); }

    // ------------------------------------------------------------------ zip checks
    /**
     * Checksums of the files in a zip. With verify, every file is read and its data checked against its
     * checksum (catches damaged or partial downloads). Returns null when the zip can't be read or is damaged.
     */
    static Set<Long> crcs(File zip, boolean verify) {
        ZipFile z = null;
        try {
            z = new ZipFile(zip);
            Set<Long> out = new HashSet<Long>();
            byte[] buf = new byte[1 << 16];
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                if (verify) {
                    CRC32 crc = new CRC32();
                    InputStream in = z.getInputStream(e);
                    int n;
                    while ((n = in.read(buf)) > 0) crc.update(buf, 0, n);
                    in.close();
                    if (e.getCrc() != -1 && crc.getValue() != e.getCrc()) return null;
                    out.add(crc.getValue());
                } else out.add(e.getCrc());
            }
            return out;
        } catch (Exception e) {
            return null;
        } finally {
            try { if (z != null) z.close(); } catch (Exception ignored) {}
        }
    }

    private static String stamp(File f) { return f == null ? "-" : f.getAbsolutePath() + "|" + f.length() + "|" + f.lastModified(); }

    private static SharedPreferences cache(Context c) { return c.getSharedPreferences("romcheck", Context.MODE_PRIVATE); }

    /** Other versions of the same game in the ROMs folders (e.g. afm_113 when the table asks for afm_113b). */
    static List<String> otherVersions(Context c, String rom) {
        List<String> out = new ArrayList<String>();
        String r = rom.toLowerCase(Locale.US);
        int u = r.indexOf('_');
        String prefix = u > 0 ? r.substring(0, u + 1) : r;
        for (File pm : Vpx.pinmameDirs(c)) {
            File dir = Vpx.childCI(pm, "roms");
            String[] l = dir == null ? null : dir.list();
            if (l == null) continue;
            for (String n : l) {
                String s = n.toLowerCase(Locale.US);
                if (!s.endsWith(".zip")) continue;
                String b = s.substring(0, s.length() - 4);
                if (!b.equals(r) && (b.startsWith(prefix) || (u < 0 && b.startsWith(r + "_"))) && !out.contains(b)) out.add(b);
            }
        }
        return out;
    }

    /** Full check of a table's ROM. Reads files: call off the main thread. rom "" = the table needs none. */
    public static Result check(Context c, String rom) {
        Result r = new Result();
        if (rom == null || rom.length() == 0) { r.status = NOT_NEEDED; r.title = "No ROM needed"; return r; }
        r.rom = rom;
        r.zip = Vpx.romZip(c, rom);
        r.parent = parentOf(c, rom);
        if (r.zip == null) {
            r.status = MISSING;
            r.otherVersions.addAll(otherVersions(c, rom));
            r.title = "ROM " + rom + " is missing";
            r.detail = "This table needs " + rom + ".zip in the ROMs folder.";
            if (!r.otherVersions.isEmpty())
                r.detail += " You have " + join(r.otherVersions) + ", which is a different version: tables are made for one version, so it isn't used in its place.";
            return r;
        }
        File parentZip = r.parent.length() > 0 ? Vpx.romZip(c, r.parent) : null;
        String key = stamp(r.zip) + "#" + stamp(parentZip);
        String hit = cache(c).getString(key, null);
        if (hit != null) {
            try {
                r.status = Integer.parseInt(hit.substring(0, hit.indexOf('|')));
                r.detail = hit.substring(hit.indexOf('|') + 1);
                r.title = titleFor(r);
                return r;
            } catch (Exception ignored) {}
        }
        Set<Long> have = crcs(r.zip, true);
        if (have == null) {
            r.status = DAMAGED;
            r.detail = rom + ".zip can't be read or is damaged (a file inside fails its checksum). Download it again.";
        } else {
            Map<String, Long> exp = expected(c, rom);
            if (exp == null) {
                r.status = UNVERIFIED;
                r.detail = "Found " + rom + ".zip. Its files are intact; this ROM isn't in VPX Plus's list, so its version can't be confirmed.";
            } else {
                Set<Long> all = new HashSet<Long>(have);
                Set<Long> parentHave = parentZip != null ? crcs(parentZip, true) : null;
                if (parentHave != null) all.addAll(parentHave);
                int missing = 0;
                for (Long v : exp.values()) if (!all.contains(v)) missing++;
                if (missing == 0) {
                    r.status = OK;
                    r.detail = "Found and checked: " + rom + ".zip" + (parentZip != null ? " (with " + r.parent + ".zip)" : "") + ".";
                } else if (r.parent.length() > 0 && parentZip == null) {
                    // a split clone set without its parent
                    r.status = PARENT_MISSING;
                    r.detail = rom + " is a version of " + r.parent + " and also needs " + r.parent + ".zip, which is missing.";
                } else {
                    r.status = MISMATCH;
                    r.detail = rom + ".zip doesn't match the " + rom + " ROM PinMAME expects (" + missing + " of " + exp.size()
                            + " files differ or are missing). It may be another version under this name, so the game may not start.";
                }
            }
        }
        r.title = titleFor(r);
        cache(c).edit().putString(key, r.status + "|" + r.detail).apply();
        return r;
    }

    static String titleFor(Result r) {
        switch (r.status) {
            case OK: return "ROM " + r.rom + " is ready";
            case MISSING: return "ROM " + r.rom + " is missing";
            case PARENT_MISSING: return "ROM " + r.rom + " needs " + r.parent;
            case MISMATCH: return "ROM " + r.rom + " may be the wrong version";
            case DAMAGED: return "ROM " + r.rom + " is damaged";
            case UNVERIFIED: return "ROM " + r.rom + " found";
            default: return "No ROM needed";
        }
    }

    static String join(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size(); i++) sb.append(i == 0 ? "" : i == l.size() - 1 ? " and " : ", ").append(l.get(i)).append(".zip");
        return sb.toString();
    }

    // ------------------------------------------------------------------ adding a ROM the player chose
    /**
     * Copies a zip the player picked into the ROMs folder after checking it. If its contents match the ROM the
     * table needs (or its parent), it is stored under that exact name, whatever the downloaded file was called.
     * Returns a message for the player. Call off the main thread.
     */
    /** importZip's answer when the ROM is already installed as a different file: ask, then call again with overwrite. */
    public static final String EXISTS = "EXISTS:";

    public static String importZip(Context c, Uri uri, String wantedRom) { return importZip(c, uri, wantedRom, false); }

    /**
     * Copies a zip the player picked into the ROMs folder after checking it. The ROM it holds is recognised from its
     * contents (PinMAME's list) and stored under that exact name, whatever the file was called. wantedRom (may be
     * null) is the ROM a table asked for. Returns a message, or EXISTS + name when a different file already has
     * that name (nothing is replaced without asking). Call off the main thread.
     */
    public static String importZip(Context c, Uri uri, String wantedRom, boolean overwrite) {
        File tmp = new File(c.getCacheDir(), "rom-import.zip");
        try {
            InputStream in = c.getContentResolver().openInputStream(uri);
            if (in == null) return "That file can't be opened.";
            OutputStream out = new FileOutputStream(tmp);
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            out.close();
            in.close();
            Set<Long> have = crcs(tmp, true);
            if (have == null || have.isEmpty()) return "That file isn't a working zip (or it is damaged). ROMs are .zip files.";
            String shown = displayName(c, uri);
            String base = shown.toLowerCase(Locale.US).replaceAll("\\.zip$", "").replaceAll("\\s*\\(\\d+\\)$", "").trim();
            String name = null;
            if (wantedRom != null && wantedRom.length() > 0) name = identify(c, have, wantedRom);
            if (name == null && known(c, base)) name = identify(c, have, base);
            if (name == null) name = recognise(c, have);
            String note = "";
            if (name == null) {
                if (wantedRom != null && wantedRom.length() > 0 && known(c, wantedRom))
                    return "That zip doesn't contain the " + wantedRom + " ROM (its files don't match). Nothing was added.";
                if (!base.matches("[a-z0-9_\\-]{2,24}")) return "That zip isn't a ROM VPX Plus recognises, and its name isn't a ROM name. Nothing was added.";
                name = base;
                note = " (its contents couldn't be confirmed against PinMAME's list)";
            }
            File romsDir = Inbox.dest(c).roms;
            if (!romsDir.isDirectory() && !romsDir.mkdirs()) return "Can't create the ROMs folder.";
            File dst = Vpx.childCI(romsDir, name + ".zip");
            if (dst == null) dst = new File(romsDir, name + ".zip");
            if (dst.isFile()) {
                Set<Long> old = crcs(dst, false);
                if (old != null && old.equals(have)) return name + ".zip is already installed (the same file).";
                if (old != null && !overwrite) return EXISTS + name;
            }
            Importer.copy(new java.io.FileInputStream(tmp), dst);
            RomFetch.log(c, name, true, "Imported from " + shown + note + ".");
            return "Added " + name + ".zip to the ROMs folder" + note + ".";
        } catch (Exception e) {
            return "Couldn't add the ROM: " + e.getMessage();
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private static Map<Long, List<String>> byFirst;

    /** The ROM set a zip holds, recognised from its files alone (any ROM in PinMAME's list), or null. */
    static synchronized String recognise(Context c, Set<Long> have) {
        if (byFirst == null) {
            byFirst = new HashMap<Long, List<String>>();
            JSONObject d = db(c);
            java.util.Iterator<String> it = d.keys();
            while (it.hasNext()) {
                String k = it.next();
                Long f = firstCrc(c, k);
                if (f == null) continue;
                List<String> l = byFirst.get(f);
                if (l == null) byFirst.put(f, l = new ArrayList<String>());
                l.add(k);
            }
        }
        String best = null;
        int bestHits = -1;
        for (Long crc : have) {
            List<String> l = byFirst.get(crc);
            if (l == null) continue;
            for (String n : l) {
                Map<String, Long> exp = expected(c, n);
                if (exp == null) continue;
                int hits = 0;
                for (Long v : exp.values()) if (have.contains(v)) hits++;
                boolean complete = hits == exp.size() || parentOf(c, n).length() > 0;
                if (complete && hits > bestHits) { best = n; bestHits = hits; }
            }
        }
        return best;
    }

    /** The ROM name whose expected files are all in have: the wanted one, its parent, or null. */
    static String identify(Context c, Set<Long> have, String wantedRom) {
        String w = wantedRom.toLowerCase(Locale.US);
        String[] cands = {w, parentOf(c, w)};
        for (String n : cands) {
            if (n.length() == 0) continue;
            Map<String, Long> exp = expected(c, n);
            if (exp == null || exp.isEmpty()) continue;
            boolean all = true;
            for (Long v : exp.values()) if (!have.contains(v)) { all = false; break; }
            // a split clone zip only holds its own files: its first (program) ROM decides
            if (!all && n.equals(w) && parentOf(c, w).length() > 0) {
                Long first = firstCrc(c, w);
                all = first != null && have.contains(first);
            }
            if (all) return n;
        }
        return null;
    }

    static Long firstCrc(Context c, String rom) {
        JSONObject e = db(c).optJSONObject(rom);
        JSONArray f = e == null ? null : e.optJSONArray("f");
        JSONArray p = f == null || f.length() == 0 ? null : f.optJSONArray(0);
        return p == null ? null : Long.parseLong(p.optString(1), 16);
    }

    static String displayName(Context c, Uri uri) {
        try (android.database.Cursor cur = c.getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (Exception ignored) {}
        String p = uri.getLastPathSegment();
        return p == null ? "" : p.substring(p.lastIndexOf('/') + 1);
    }

    static byte[] readAll(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[1 << 16];
        int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        in.close();
        return o.toByteArray();
    }
}
