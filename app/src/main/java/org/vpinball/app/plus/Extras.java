package org.vpinball.app.plus;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * A table's optional extras: its backglass, color DMD and AltSound. One of each is in use (where the engine looks
 * for it); others the player has added are kept aside, so they can switch between them, or turn one off, from the
 * table's page.
 *
 *  - Backglass in use: Tables/<table>.directb2s; kept aside: Tables/vplus-alternates/backglass/<table>/*.directb2s
 *  - Color DMD in use: <pinmame>/altcolor/<rom>/; kept aside: <pinmame>/vplus-alternates/altcolor/<rom>/<name>/
 *  - AltSound in use: <pinmame>/altsound/<rom>/; kept aside: <pinmame>/vplus-alternates/altsound/<rom>/<name>/
 */
public final class Extras {
    private Extras() {}

    public static final int B2S = 0, COLOR = 1, SOUND = 2;
    static final String[] TITLE = {"Backglass", "Color DMD", "AltSound"};
    static final int REQ_ADD = 7401;

    // ------------------------------------------------------------------ where things are
    /** The extra in use (a file for a backglass, a folder otherwise), or null. */
    public static File active(Context c, int kind, String base, String rom) {
        if (kind == B2S) return Meta.findB2s(c, base);
        File pm = Vpx.activePinmame(c);
        if (pm == null || rom == null || rom.length() == 0) return null;
        File f = Vpx.childCI(Vpx.childCI(pm, kind == COLOR ? "altcolor" : "altsound"), rom);
        return f != null && f.isDirectory() && hasFiles(f) ? f : null;
    }

    static File activeTarget(Context c, int kind, String base, String rom) {
        if (kind == B2S) return new File(Vpx.tablesDir(c), base + ".directb2s");
        File pm = Vpx.activePinmame(c);
        return pm == null ? null : new File(new File(pm, kind == COLOR ? "altcolor" : "altsound"), rom);
    }

    static File asideDir(Context c, int kind, String base, String rom) {
        if (kind == B2S) return new File(new File(new File(Vpx.tablesDir(c), "vplus-alternates"), "backglass"), base);
        File pm = Vpx.activePinmame(c);
        return pm == null ? null : new File(new File(new File(pm, "vplus-alternates"), kind == COLOR ? "altcolor" : "altsound"), rom);
    }

    /** The ones kept aside, newest first. */
    public static List<File> aside(Context c, int kind, String base, String rom) {
        List<File> out = new ArrayList<File>();
        File d = asideDir(c, kind, base, rom);
        File[] l = d == null ? null : d.listFiles();
        if (l == null) return out;
        Arrays.sort(l, new java.util.Comparator<File>() { public int compare(File x, File y) { return Long.compare(y.lastModified(), x.lastModified()); } });
        for (File f : l) if (kind == B2S ? f.isFile() && f.getName().toLowerCase(Locale.US).endsWith(".directb2s") : f.isDirectory()) out.add(f);
        return out;
    }

    static boolean hasFiles(File dir) {
        File[] l = dir.listFiles();
        if (l == null) return false;
        for (File f : l) if (f.isFile() || (f.isDirectory() && hasFiles(f))) return true;
        return false;
    }

    /** A name to show for the one in use. */
    static String label(Context c, File f) {
        String l = Vpx.prefs(c).getString("extraLabel:" + f.getAbsolutePath(), null);
        return l != null ? l : f.getName();
    }

    static void setLabel(Context c, File f, String label) {
        Vpx.prefs(c).edit().putString("extraLabel:" + f.getAbsolutePath(), label).apply();
    }

    static String clean(String s) {
        s = s == null ? "" : s.replaceAll("[^A-Za-z0-9 ._()-]", "_").trim();
        return s.length() == 0 ? "saved" : s.length() > 60 ? s.substring(0, 60) : s;
    }

    // ------------------------------------------------------------------ switching
    /** Moves the one in use aside (keeping its name). Returns false if that failed. */
    static boolean putAside(Context c, int kind, String base, String rom) {
        File cur = active(c, kind, base, rom);
        if (cur == null) return true;
        File dir = asideDir(c, kind, base, rom);
        if (dir == null) return false;
        dir.mkdirs();
        String name = label(c, cur);
        if (kind == B2S && !name.toLowerCase(Locale.US).endsWith(".directb2s")) name = name + ".directb2s";
        if (kind == B2S && name.equalsIgnoreCase(base + ".directb2s")) name = "Backglass " + new java.text.SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(new java.util.Date(cur.lastModified())) + ".directb2s";
        if (kind != B2S && name.equalsIgnoreCase(rom)) name = TITLE[kind] + " " + new java.text.SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(new java.util.Date(cur.lastModified()));
        File to = unique(dir, clean(name));
        boolean ok = cur.renameTo(to);
        if (ok) Vpx.prefs(c).edit().remove("extraLabel:" + cur.getAbsolutePath()).apply();
        return ok;
    }

    static File unique(File dir, String name) {
        File f = new File(dir, name);
        int dot = name.toLowerCase(Locale.US).endsWith(".directb2s") ? name.length() - 10 : name.length();
        for (int i = 2; f.exists(); i++) f = new File(dir, name.substring(0, dot) + " (" + i + ")" + name.substring(dot));
        return f;
    }

    /** Puts a kept-aside one in use (the one in use now is kept aside). */
    public static boolean use(Context c, int kind, String base, String rom, File pick) {
        if (!putAside(c, kind, base, rom)) return false;
        File target = activeTarget(c, kind, base, rom);
        if (target == null) return false;
        if (target.getParentFile() != null) target.getParentFile().mkdirs();
        String name = pick.getName();
        boolean ok = pick.renameTo(target);
        if (ok) setLabel(c, target, name);
        return ok;
    }

    /** Plays without it (the one in use is kept aside, to turn back on later). */
    public static boolean off(Context c, int kind, String base, String rom) { return putAside(c, kind, base, rom); }

    // ------------------------------------------------------------------ the chooser on the table page
    public interface Refresh { void run(); }

    private static int pendingKind;
    private static String pendingBase, pendingRom;
    private static Refresh pendingRefresh;

    public static void chooser(final Activity a, final int kind, final String base, final String rom, final String tableName,
                               final String maker, final int year, final Refresh refresh) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        final Runnable close = new Runnable() { public void run() { if (dlg[0] != null) dlg[0].dismiss(); refresh.run(); } };
        File cur = active(a, kind, base, rom);
        col.addView(Ui.text(a, cur != null ? "In use: " + label(a, cur) : "None in use.", 14, cur != null ? Ui.GOOD : Ui.MUTE, true));
        List<File> others = aside(a, kind, base, rom);
        if (!others.isEmpty()) {
            col.addView(Ui.text(a, "Your others:", 13, Ui.MUTE, false), Ui.fullWidth(a, 10));
            for (final File f : others) col.addView(Ui.button(a, "Use " + displayName(f), false, new Runnable() { public void run() {
                if (!use(a, kind, base, rom, f)) Ui.toast(a, "Couldn't switch: the file is in use or the folder is read-only.");
                close.run();
            } }), Ui.fullWidth(a, 6));
        }
        if (cur != null) col.addView(Ui.button(a, "Off (play without it)", false, new Runnable() { public void run() {
            if (!off(a, kind, base, rom)) Ui.toast(a, "Couldn't turn it off.");
            close.run();
        } }), Ui.fullWidth(a, 10));
        col.addView(Ui.button(a, "Add from this device…", true, new Runnable() { public void run() {
            if (dlg[0] != null) dlg[0].dismiss();
            pendingKind = kind; pendingBase = base; pendingRom = rom; pendingRefresh = refresh;
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            try { a.startActivityForResult(i, REQ_ADD); } catch (Exception e) { Ui.toast(a, "No file picker on this device."); }
        } }), Ui.fullWidth(a, 10));
        col.addView(Ui.button(a, "Find more online…", false, new Runnable() { public void run() {
            if (dlg[0] != null) dlg[0].dismiss();
            Catalog.pickExtra(a, tableName, maker, year, kind == B2S ? "b2sFiles" : kind == COLOR ? "altColorFiles" : "altSoundFiles", TITLE[kind], base, rom);
        } }), Ui.fullWidth(a, 6));
        col.addView(Ui.text(a, kind == B2S ? "A backglass is a .directb2s file." : kind == COLOR ? "A color DMD is a Serum (.cRZ / .cROMc) or VNI (.vni + .pal) file, or a zip of them."
                : "An AltSound is a zip with a folder of sounds and an altsound.csv (or g-sound.csv).", 12, Ui.FAINT, false), Ui.fullWidth(a, 10));
        dlg[0] = Ui.popup(a, TITLE[kind], null, col, "Close", null);
    }

    static String displayName(File f) {
        String n = f.getName();
        return n.toLowerCase(Locale.US).endsWith(".directb2s") ? n.substring(0, n.length() - 10) : n;
    }

    /** "Add from this device…": the picked file becomes the one in use; the previous one is kept aside. */
    public static boolean onResult(final Activity a, int req, int res, Intent data) {
        if (req != REQ_ADD) return false;
        if (res != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        final Uri uri = data.getData();
        final int kind = pendingKind;
        final String base = pendingBase, rom = pendingRom;
        final Refresh refresh = pendingRefresh;
        Ui.toast(a, "Adding…");
        new Thread(new Runnable() { public void run() {
            String msg;
            try {
                String name = displayName(a, uri);
                String e = Importer.ext(name);
                File tmpDir = new File(a.getCacheDir(), "extra");
                tmpDir.mkdirs();
                File tmp = new File(tmpDir, clean(name));
                Importer.copy(a.getContentResolver().openInputStream(uri), tmp);
                if (kind == B2S) {
                    if (!e.equals(".directb2s")) throw new Exception("That isn't a backglass (.directb2s) file.");
                    putAside(a, kind, base, rom);
                    File target = activeTarget(a, kind, base, rom);
                    Importer.copy(new java.io.FileInputStream(tmp), target);
                    setLabel(a, target, name);
                    msg = "Backglass added and in use.";
                } else {
                    // colour / sound packs (files or zips): the importer puts them in place for this table's ROM
                    putAside(a, kind, base, rom);
                    Importer.expectFor(a, base, rom);
                    Importer.Result r = Importer.importFile(tmp, Inbox.dest(a), false);
                    File now = active(a, kind, base, rom);
                    if (now == null) {
                        // nothing usable: bring the previous one back
                        List<File> back = aside(a, kind, base, rom);
                        if (!back.isEmpty()) use(a, kind, base, rom, back.get(0));
                        throw new Exception("No " + TITLE[kind] + " was found in that file.");
                    }
                    setLabel(a, now, base(name));
                    msg = TITLE[kind] + " added and in use." + (r.skipped.isEmpty() ? "" : " (" + r.skipped.size() + " files skipped)");
                }
                tmp.delete();
            } catch (Exception ex) {
                msg = "Couldn't add it: " + ex.getMessage();
            }
            final String m = msg;
            a.runOnUiThread(new Runnable() { public void run() {
                if (a.isFinishing()) return;
                Ui.toast(a, m);
                if (refresh != null) refresh.run();
            } });
        } }, "ExtraAdd").start();
        return true;
    }

    static String base(String n) { int d = n.lastIndexOf('.'); return d > 0 ? n.substring(0, d) : n; }

    static String displayName(Context c, Uri u) {
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cur != null && cur.moveToFirst()) { String n = cur.getString(0); if (n != null) return n; }
        } catch (Exception ignored) {
        } finally { if (cur != null) cur.close(); }
        String p = u.getLastPathSegment();
        return p == null ? "file" : p.substring(p.lastIndexOf('/') + 1);
    }

    /** Called by the importer when a download for a table picked on its page arrives: keeps the current one aside. */
    static void beforeReplace(Context c, File target) {
        try {
            String base = Importer.pendingBase, rom = Importer.pendingRom;
            if (base == null) return;
            String t = target.getCanonicalPath();
            File b = activeTarget(c, B2S, base, rom);
            if (b != null && t.equals(b.getCanonicalPath())) { putAside(c, B2S, base, rom); return; }
            for (int k : new int[]{COLOR, SOUND}) {
                File d = activeTarget(c, k, base, rom);
                if (d != null && t.startsWith(d.getCanonicalPath() + "/") && !stashed.contains(k + ":" + rom)) {
                    stashed.add(k + ":" + rom);
                    putAside(c, k, base, rom);
                }
            }
        } catch (Exception ignored) {}
    }

    static final java.util.HashSet<String> stashed = new java.util.HashSet<String>();
}
