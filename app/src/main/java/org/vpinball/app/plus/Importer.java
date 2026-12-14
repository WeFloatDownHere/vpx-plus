package org.vpinball.app.plus;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Puts downloaded files where the engine expects them, so nobody has to unpack and sort folders by hand.
 *  - .vpx, .directb2s, table .ini/.vbs/images go to tables/
 *  - ROM zips go to pinmame/roms/ (kept zipped, as PinMAME wants)
 *  - colour files (.cRZ, .cROM, .pal, .vni) go to pinmame/altcolor/<rom>/
 *  - altsound, nvram, music go to their folders
 *  - a pack (a zip holding a table, possibly with its ROM and extras inside) is unpacked and each part routed.
 * Plain Java (no Android), so it can be tested on a PC.
 */
public final class Importer {

    public static final class Dest {
        public final File tables, roms, altcolor, altsound, nvram, music;
        public Dest(File tables, File pinmame, File music) {
            this.tables = tables;
            roms = ci(pinmame, "roms", "ROMs");
            altcolor = new File(pinmame, "altcolor");
            altsound = new File(pinmame, "altsound");
            nvram = new File(pinmame, "nvram");
            this.music = music;
        }
    }

    /** Existing child whatever its letter case, else a new one named nice. */
    static File ci(File dir, String name, String nice) {
        String[] l = dir.list();
        if (l != null) for (String n : l) if (n.equalsIgnoreCase(name)) return new File(dir, n);
        return new File(dir, nice);
    }

    public static final class Result {
        public final List<String> placed = new ArrayList<String>();
        public final List<String> skipped = new ArrayList<String>();
        public int tables, roms, extras;
        public String summary() {
            List<String> p = new ArrayList<String>();
            if (tables > 0) p.add(tables + (tables == 1 ? " table" : " tables"));
            if (roms > 0) p.add(roms + (roms == 1 ? " ROM" : " ROMs"));
            if (extras > 0) p.add(extras + (extras == 1 ? " extra file" : " extra files"));
            if (p.isEmpty()) return skipped.isEmpty() ? "Nothing to add" : "Nothing usable in " + skipped.get(0);
            StringBuilder sb = new StringBuilder("Added ");
            for (int i = 0; i < p.size(); i++) sb.append(i == 0 ? "" : i == p.size() - 1 ? " and " : ", ").append(p.get(i));
            return sb.toString();
        }
    }

    /** Set from a table page ("Backglass…", "Color DMD…", "AltSound…"): files arriving soon are for that table. */
    static volatile String pendingBase, pendingRom;
    static volatile long pendingUntil;

    static volatile Context ctx;

    public static void expectFor(Context c, String tableBase, String rom) {
        ctx = c.getApplicationContext();
        pendingBase = tableBase; pendingRom = rom; pendingUntil = System.currentTimeMillis() + 3 * 3600 * 1000L;
    }
    static boolean pending() { return System.currentTimeMillis() < pendingUntil; }

    public static final int NONE = 0, TABLE = 1, ROM = 2, PACK = 3, COLOR = 4, SOUND = 5, NVRAM = 6, MUSIC = 7, TABLE_EXTRA = 8;

    static String ext(String n) {
        n = n.toLowerCase(Locale.US);
        int d = n.lastIndexOf('.');
        return d < 0 ? "" : n.substring(d);
    }
    static String base(String n) {
        n = n.substring(n.lastIndexOf('/') + 1);
        int d = n.lastIndexOf('.');
        return d < 0 ? n : n.substring(0, d);
    }
    static boolean colourExt(String e) { return e.equals(".crz") || e.equals(".crom") || e.equals(".pal") || e.equals(".vni") || e.equals(".cr2"); }
    static boolean musicExt(String e) { return e.equals(".mp3") || e.equals(".ogg") || e.equals(".wav"); }
    static boolean imageExt(String e) { return e.equals(".png") || e.equals(".jpg") || e.equals(".jpeg") || e.equals(".webp"); }
    static boolean romName(String b) { return b.matches("[A-Za-z0-9_\\-]{2,16}"); }

    /** What a file is, looking inside zips. */
    public static int classify(File f) {
        String e = ext(f.getName());
        if (e.equals(".vpx") || e.equals(".directb2s")) return TABLE;
        if (colourExt(e)) return COLOR;
        if (e.equals(".nv")) return NVRAM;
        if (musicExt(e)) return MUSIC;
        if (e.equals(".rar")) return Rar.looksUseful(f) ? PACK : NONE;
        if (e.equals(".zip") || e.equals(".7z")) {
            if (!e.equals(".zip")) return NONE; // can't unpack these here
            ZipFile z = null;
            try {
                z = new ZipFile(f);
                return classifyZip(z, base(f.getName()));
            } catch (IOException ex) {
                return NONE;
            } finally {
                try { if (z != null) z.close(); } catch (IOException ignored) {}
            }
        }
        return NONE;
    }

    static int classifyZip(ZipFile z, String zipBase) {
        boolean table = false, nested = false, colour = false, dirs = false, files = false;
        Enumeration<? extends ZipEntry> en = z.entries();
        while (en.hasMoreElements()) {
            ZipEntry ze = en.nextElement();
            if (ze.isDirectory()) continue;
            String n = ze.getName().replace('\\', '/');
            String e = ext(n);
            files = true;
            if (n.contains("/")) dirs = true;
            if (e.equals(".vpx") || e.equals(".directb2s")) table = true;
            else if (e.equals(".zip")) nested = true;
            else if (colourExt(e)) colour = true;
            String fl = n.toLowerCase(Locale.US);
            if (fl.endsWith("altsound.csv") || fl.endsWith("g-sound.csv") || fl.contains("altsound/") || fl.contains("/pinmame/") || fl.startsWith("pinmame/")) colour = true;
        }
        if (!files) return NONE;
        if (table || nested) return PACK;
        if (colour) return PACK;
        // ROM sets are flat zips of chip dumps named after the game
        if (!dirs && romName(zipBase)) return ROM;
        return NONE;
    }

    public static boolean wanted(File f) { return classify(f) != NONE; }

    /** Imports one file. When removeSource is set the original is deleted once it has been placed. */
    public static Result importFile(File f, Dest d, boolean removeSource) {
        Extras.stashed.clear();
        Result r = new Result();
        int kind = classify(f);
        try {
            switch (kind) {
                case TABLE: place(f, new File(d.tables, ext(f.getName()).equals(".directb2s") && pending() && pendingBase != null ? pendingBase + ".directb2s" : f.getName()), r); r.tables += ext(f.getName()).equals(".vpx") ? 1 : 0; r.extras += ext(f.getName()).equals(".vpx") ? 0 : 1; break;
                case ROM: place(f, new File(d.roms, f.getName()), r); r.roms++; break;
                case COLOR: { File dir = new File(d.altcolor, colourRom(f.getName(), f.getParentFile() != null ? f.getParentFile().getName() : "")); place(f, new File(dir, f.getName()), r); r.extras++; break; }
                case NVRAM: place(f, new File(d.nvram, f.getName()), r); r.extras++; break;
                case MUSIC: place(f, new File(d.music, f.getName()), r); r.extras++; break;
                case PACK:
                    if (ext(f.getName()).equals(".rar")) {
                        File z = Rar.toZip(f, d.tables.getParentFile() != null && d.tables.getParentFile().canWrite() ? d.tables.getParentFile() : null);
                        try { unpack(z, d, r, 0); } finally { z.delete(); }
                    } else unpack(f, d, r, 0);
                    break;
                default: r.skipped.add(f.getName()); return r;
            }
            // never delete a file that is already part of the library, or the copy that was just placed
            boolean placedHere = false;
            String cf = canon(f);
            for (String p : r.placed) if (cf != null && cf.equals(canon(new File(p)))) placedHere = true;
            if (removeSource && !placedHere && !inLibrary(f, d) && !r.placed.isEmpty()) f.delete();
        } catch (IOException ex) {
            r.skipped.add(f.getName() + ": " + ex.getMessage());
        }
        return r;
    }

    /** Colour files sit in altcolor/<rom>/; use the folder or file name when it looks like a ROM name. */
    static String colourRom(String file, String folder) {
        if (pending() && pendingRom != null && pendingRom.length() > 0) return pendingRom;
        String b = base(file);
        boolean generic = b.equalsIgnoreCase("pin2dmd") || b.equalsIgnoreCase("serum") || b.equalsIgnoreCase("altcolor");
        if (!generic && romName(b)) return b;   // Serum files are named after the ROM: mm_109c.cRZ
        String fl = folder.toLowerCase(java.util.Locale.US);
        if (romName(folder) && !fl.equals("altcolor") && !fl.equals("download") && !fl.equals("import") && !fl.equals("pinmame")) return folder;
        return "unknown";
    }

    static void unpack(File zipFile, Dest d, Result r, int depth) throws IOException {
        ZipFile z = new ZipFile(zipFile);
        try {
            final String soundRoot = altSoundRoot(z);
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String n = ze.getName().replace('\\', '/');
                if (n.contains("../") || n.startsWith("/") || n.startsWith("__MACOSX/") || base(n).startsWith(".")) continue;
                String lower = n.toLowerCase(Locale.US);
                String e = ext(n);
                String file = n.substring(n.lastIndexOf('/') + 1);
                String[] parts = lower.split("/");
                File target = null;
                int counter = 0; // 1 table, 2 rom, 3 extra
                int alt = indexOf(parts, "altsound"), col = indexOf(parts, "altcolor"), mus = indexOf(parts, "music");
                if (alt < 0 && soundRoot != null && lower.startsWith(soundRoot)) {
                    // an AltSound pack without the altsound folder: <rom>/altsound.csv + sounds
                    String rest = n.substring(soundRoot.length());
                    String[] rp = soundRoot.split("/");
                    String rom = pending() && pendingRom != null ? pendingRom : rp.length > 0 && rp[rp.length - 1].length() > 0 ? rp[rp.length - 1] : base(zipFile.getName());
                    target = new File(new File(d.altsound, rom), rest); counter = 3;
                } else if (alt >= 0 && alt + 2 < parts.length) {
                    target = new File(d.altsound, join(n.split("/"), alt + 1)); counter = 3;
                } else if (col >= 0 && col + 2 < parts.length) {
                    target = new File(d.altcolor, join(n.split("/"), col + 1)); counter = 3;
                } else if (mus >= 0 && mus + 1 < parts.length) {
                    target = new File(d.music, join(n.split("/"), mus + 1)); counter = 3;
                } else if (e.equals(".vpx")) {
                    target = new File(d.tables, file); counter = 1;
                } else if (e.equals(".directb2s") && pending() && pendingBase != null) {
                    target = new File(d.tables, pendingBase + ".directb2s"); counter = 3;
                } else if (e.equals(".directb2s") || e.equals(".vbs") || (e.equals(".ini") && indexOf(parts, "pinmame") < 0) || (imageExt(e) && parts.length <= 2) || e.equals(".pup")) {
                    target = new File(d.tables, file); counter = 3;
                } else if (e.equals(".zip")) {
                    File tmp = File.createTempFile("imp", ".zip", d.tables.getParentFile() != null && d.tables.getParentFile().canWrite() ? d.tables.getParentFile() : null);
                    try {
                        copy(z.getInputStream(ze), tmp);
                        int k;
                        ZipFile inner = new ZipFile(tmp);
                        try { k = classifyZip(inner, base(file)); } finally { inner.close(); }
                        if (k == ROM || (indexOf(parts, "roms") >= 0 && k != PACK)) {
                            File dst = new File(d.roms, file);
                            dst.getParentFile().mkdirs();
                            if (dst.exists()) dst.delete();
                            if (!tmp.renameTo(dst)) copy(new FileInputStream(tmp), dst);
                            r.placed.add(dst.getPath()); r.roms++;
                        } else if (k == PACK && depth < 2) {
                            unpack(tmp, d, r, depth + 1);
                        } else r.skipped.add(file);
                    } finally { tmp.delete(); }
                    continue;
                } else if (colourExt(e)) {
                    String folder = parts.length >= 2 ? n.split("/")[parts.length - 2] : "";
                    String rom = colourRom(file, folder);
                    if ("unknown".equals(rom)) rom = romName(base(zipFile.getName())) ? base(zipFile.getName()) : "unknown";
                    target = new File(new File(d.altcolor, rom), file); counter = 3;
                } else if (e.equals(".nv")) {
                    target = new File(d.nvram, file); counter = 3;
                } else if (musicExt(e)) {
                    target = new File(d.music, file); counter = 3;
                } else {
                    continue; // readme, screenshots in sub-folders, etc.
                }
                if (pending() && ctx != null) Extras.beforeReplace(ctx, target);
                File parent = target.getParentFile();
                if (parent != null) parent.mkdirs();
                File part = new File(target.getPath() + ".part");
                copy(z.getInputStream(ze), part);
                if (target.exists()) target.delete();
                if (!part.renameTo(target)) { part.delete(); throw new IOException("Could not write " + target.getName()); }
                r.placed.add(target.getPath());
                if (counter == 1) r.tables++; else if (counter == 2) r.roms++; else r.extras++;
            }
        } finally {
            z.close();
        }
    }

    /** The folder (lower case, ending in /) of an AltSound pack in this zip that has no "altsound" folder, or null. */
    static String altSoundRoot(ZipFile z) {
        Enumeration<? extends ZipEntry> en = z.entries();
        while (en.hasMoreElements()) {
            String n = en.nextElement().getName().replace('\\', '/').toLowerCase(Locale.US);
            if (n.contains("altsound/")) return null;
            if (n.endsWith("altsound.csv") || n.endsWith("g-sound.csv")) return n.substring(0, n.lastIndexOf('/') + 1);
        }
        return null;
    }

    static int indexOf(String[] a, String s) {
        for (int i = 0; i < a.length; i++) if (a[i].equals(s)) return i;
        return -1;
    }
    static String join(String[] a, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < a.length; i++) { if (sb.length() > 0) sb.append('/'); sb.append(a[i]); }
        return sb.toString();
    }

    static void place(File src, File dst, Result r) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null) parent.mkdirs();
        if (src.getCanonicalPath().equals(dst.getCanonicalPath())) { r.placed.add(src.getPath()); return; }
        // a backglass / colour / sound for a table picked on its page: the one it replaces is kept aside, not lost
        if (pending() && ctx != null) Extras.beforeReplace(ctx, dst);
        File part = new File(dst.getPath() + ".part");
        copy(new FileInputStream(src), part);
        if (dst.exists()) dst.delete();
        if (!part.renameTo(dst)) { part.delete(); throw new IOException("Could not write " + dst.getName()); }
        r.placed.add(dst.getPath());
    }

    static void copy(InputStream in, File out) throws IOException {
        OutputStream o = new FileOutputStream(out);
        try {
            byte[] b = new byte[1 << 16];
            int k;
            while ((k = in.read(b)) > 0) o.write(b, 0, k);
        } finally {
            o.close();
            in.close();
        }
    }

    /** Candidate files in the given folders (top level only). */
    public static List<File> scan(List<File> dirs) { return scan(dirs, null); }

    /**
     * Candidate files in the given folders. With library set, folders inside them are looked into too (3 deep), but
     * never the library itself (tables, ROMs, everything VPX Plus already put in place).
     */
    public static List<File> scan(List<File> dirs, File library) {
        List<File> out = new ArrayList<File>();
        String lib = canon(library);
        for (File dir : dirs) scanDir(dir, out, library == null ? 99 : 0, lib);
        return out;
    }

    static void scanDir(File dir, List<File> out, int depth, String lib) {
        File[] l = dir == null ? null : dir.listFiles();
        if (l == null) return;
        for (File f : l) {
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) {
                if (depth >= 3) continue;
                String n = f.getName().toLowerCase(Locale.US);
                if (n.equals("android")) continue;
                String cf = canon(f);
                if (lib != null && cf != null && (cf.equals(lib) || cf.startsWith(lib + "/") || lib.startsWith(cf + "/"))) continue;
                scanDir(f, out, depth + 1, lib);
                continue;
            }
            if (!f.isFile() || f.getName().endsWith(".part")) continue;
            String e = ext(f.getName());
            if (e.equals(".vpx") || e.equals(".directb2s") || e.equals(".zip") || e.equals(".rar") || colourExt(e)) {
                if (wanted(f)) out.add(f);
            }
        }
    }

    static String canon(File f) {
        if (f == null) return null;
        try { return f.getCanonicalPath(); } catch (Exception e) { return f.getAbsolutePath(); }
    }

    /** True when f is inside one of the folders VPX Plus keeps the library in (so it must never be deleted). */
    static boolean inLibrary(File f, Dest d) {
        String cf = canon(f);
        if (cf == null) return false;
        for (File dir : new File[]{d.tables, d.roms, d.altcolor, d.altsound, d.nvram, d.music}) {
            String cd = canon(dir);
            if (cd != null && cf.startsWith(cd + "/")) return true;
        }
        return false;
    }

    public static String key(File f) { return f.getName() + "|" + f.length() + "|" + f.lastModified(); }
}
