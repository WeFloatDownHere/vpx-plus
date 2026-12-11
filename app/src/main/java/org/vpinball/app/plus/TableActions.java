package org.vpinball.app.plus;

import android.app.Activity;
import android.widget.LinearLayout;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Long press on a table (and the table page's Delete): play, remove from the list, or delete from the phone. */
public final class TableActions {
    private TableActions() {}

    public static void show(final Activity a, final Vpx.Table t, final Runnable changed) {
        Meta.Info i = Meta.info(a, t.base);
        Ui.popup(a, i.name, null, null,
                "Play", new Runnable() { public void run() {
                    RomUi.ensure(a, Meta.cachedRoms(a, t.vpx), new Runnable() { public void run() {
                        String err = Vpx.launch(a, t);
                        if (err != null) Ui.toast(a, err);
                    } });
                } },
                "Remove or delete…", new Runnable() { public void run() { remove(a, t, changed); } },
                "Cancel", null);
    }

    /** One group of files the delete can take with the table. */
    static class Part {
        final String title, note;
        final List<File> files = new ArrayList<File>();
        boolean on = true;
        Part(String title, String note) { this.title = title; this.note = note; }
    }

    public static void remove(final Activity a, final Vpx.Table t, final Runnable changed) {
        final String name = Meta.info(a, t.base).name;
        Ui.popup(a, "Remove " + name + "?",
                "Remove from my list: the table disappears from Tables; its files stay on the device (adding it again brings it back).\n\n"
                        + "Delete from this device: the table file is deleted, and the files you choose with it.",
                null,
                "Remove from my list", new Runnable() { public void run() {
                    Vpx.hide(a, t.vpx);
                    Ui.toast(a, name + " removed from your list");
                    if (changed != null) changed.run();
                } },
                "Delete from this device…", new Runnable() { public void run() { deleteDialog(a, t, changed); } },
                "Cancel", null);
    }

    static void deleteDialog(final Activity a, final Vpx.Table t, final Runnable changed) {
        final String name = Meta.info(a, t.base).name;
        Ui.toast(a, "Looking for its files…");
        new Thread(new Runnable() { public void run() {
            final List<Part> parts = parts(a, t);
            a.runOnUiThread(new Runnable() { public void run() {
                if (a.isFinishing()) return;
                LinearLayout body = new LinearLayout(a);
                body.setOrientation(LinearLayout.VERTICAL);
                body.addView(Ui.text(a, "Everything ticked is deleted. Untick what you want to keep.", 13, Ui.MUTE, false));
                for (final Part p : parts) {
                    body.addView(Ui.toggleRow(a, p.title, p.note, p.on, new Ui.ToggleListener() { public void set(boolean on) { p.on = on; } }));
                }
                Ui.popup(a, "Delete " + name, null, body,
                        "Delete", new Runnable() { public void run() {
                            int n = 0;
                            for (Part p : parts) if (p.on) for (File f : p.files) n += deleteTree(f);
                            Vpx.prefs(a).edit().remove("hidden:" + t.vpx.getName()).apply();
                            Ui.toast(a, name + " deleted (" + n + (n == 1 ? " file)" : " files)"));
                            if (changed != null) changed.run();
                        } },
                        "Cancel", null);
            } });
        } }, "TableFiles").start();
    }

    /** The table and what belongs to it. Shared things (ROM and its data) only when no other table uses them. */
    static List<Part> parts(Activity a, Vpx.Table t) {
        List<Part> out = new ArrayList<Part>();
        Part table = new Part("The table", t.vpx.getName());
        table.files.add(t.vpx);
        out.add(table);

        Part extras = new Part("Its own extra files", "");
        File dir = t.vpx.getParentFile();
        File[] sib = dir == null ? null : dir.listFiles();
        String lower = t.base.toLowerCase(Locale.US);
        if (sib != null) for (File f : sib) {
            if (f.equals(t.vpx)) continue;
            String n = f.getName().toLowerCase(Locale.US);
            if (n.startsWith(lower + ".") || (f.isDirectory() && n.equals(lower))) extras.files.add(f);
        }
        if (!extras.files.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (File f : extras.files) sb.append(sb.length() == 0 ? "" : ", ").append(f.getName());
            out.add(new Part(extras.title, sb.toString()) {{ files.addAll(extras.files); }});
        }

        // ROMs not used by any other table
        List<String> roms = Meta.cachedRoms(a, t.vpx);
        if (roms == null) roms = Meta.scanRoms(a, t.vpx);
        List<String> mine = new ArrayList<String>();
        if (roms != null) for (String r : roms) {
            boolean shared = false;
            for (Vpx.Table o : Vpx.listTables(a)) {
                if (o.vpx.equals(t.vpx)) continue;
                List<String> or = Meta.cachedRoms(a, o.vpx);
                if (or != null && or.contains(r)) { shared = true; break; }
            }
            if (!shared) mine.add(r);
        }
        Part rom = new Part("Its ROM", ""), mem = new Part("Its saved machine memory", "The machine's settings and high-score table (your submitted scores are kept)"),
             col = new Part("Its color pack and alt sound", "");
        for (String r : mine) {
            File z = Vpx.romZip(a, r);
            if (z != null) rom.files.add(z);
            for (File pm : Vpx.pinmameDirs(a)) {
                File nv = Vpx.childCI(Vpx.childCI(pm, "nvram"), r + ".nv");
                if (nv != null) mem.files.add(nv);
                File cfg = Vpx.childCI(Vpx.childCI(pm, "cfg"), r + ".cfg");
                if (cfg != null) mem.files.add(cfg);
                File ac = Vpx.childCI(Vpx.childCI(pm, "altcolor"), r);
                if (ac != null) col.files.add(ac);
                File as = Vpx.childCI(Vpx.childCI(pm, "altsound"), r);
                if (as != null) col.files.add(as);
            }
        }
        if (!rom.files.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (File f : rom.files) sb.append(sb.length() == 0 ? "" : ", ").append(f.getName());
            final String note = sb + " (no other table uses it)";
            out.add(new Part("Its ROM", note) {{ files.addAll(rom.files); }});
        }
        if (!mem.files.isEmpty()) out.add(mem);
        if (!col.files.isEmpty()) out.add(new Part(col.title, "Folders for " + mine) {{ files.addAll(col.files); }});
        return out;
    }

    static int deleteTree(File f) {
        int n = 0;
        if (f.isDirectory()) {
            File[] l = f.listFiles();
            if (l != null) for (File x : l) n += deleteTree(x);
        }
        return f.delete() ? n + 1 : n;
    }
}
