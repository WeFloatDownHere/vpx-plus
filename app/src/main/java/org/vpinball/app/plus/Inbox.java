package org.vpinball.app.plus;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Finds new pinball downloads (Download folder and <library>/import) and adds them to the library. */
public final class Inbox {
    public static File importDir(Context c) {
        File r = Vpx.root(c);
        return r == null ? null : new File(r, "import");
    }

    public static Importer.Dest dest(Context c) {
        File root = Vpx.root(c);
        File pm = Vpx.activePinmame(c);
        if (pm == null) pm = new File(Vpx.tablesDir(c), "pinmame");
        return new Importer.Dest(Vpx.tablesDir(c), pm, new File(root, "music"));
    }

    static Set<String> handled(Context c) {
        return new HashSet<String>(Vpx.prefs(c).getStringSet("inboxDone", new HashSet<String>()));
    }

    /** New files the user hasn't added or dismissed. Runs off the main thread. */
    public static List<File> pending(Context c) {
        List<File> dirs = new ArrayList<File>();
        dirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS));
        File imp = importDir(c);
        if (imp != null) { imp.mkdirs(); dirs.add(imp); }
        Set<String> done = handled(c);
        List<File> out = new ArrayList<File>();
        for (File f : Importer.scan(dirs, Vpx.root(c))) if (!done.contains(Importer.key(f))) out.add(f);
        return out;
    }

    public static void dismiss(Context c, List<File> files) {
        Set<String> done = handled(c);
        for (File f : files) done.add(Importer.key(f));
        Vpx.prefs(c).edit().putStringSet("inboxDone", done).apply();
    }

    /**
     * Sorts anything dropped loose into the library folder itself (tables, ROMs, packs, colour files) into place,
     * moving the files. Returns a short summary, or null when there was nothing to do. Runs off the main thread.
     */
    public static String sortLibraryFolder(Context c) {
        File root = Vpx.root(c);
        if (root == null) return null;
        List<File> dirs = new ArrayList<File>();
        dirs.add(root);
        List<File> loose = Importer.scan(dirs);
        if (loose.isEmpty()) return null;
        Importer.Dest d = dest(c);
        Importer.Result sum = new Importer.Result();
        for (File f : loose) {
            Importer.Result r = Importer.importFile(f, d, true);
            sum.tables += r.tables; sum.roms += r.roms; sum.extras += r.extras;
            sum.skipped.addAll(r.skipped);
        }
        return sum.tables + sum.roms + sum.extras == 0 ? null : sum.summary() + " from the VPX Plus folder";
    }

    /** Adds the files. Files in the import folder are moved; files in Download are left where they are. */
    public static String run(Context c, List<File> files) {
        Importer.Dest d = dest(c);
        File imp = importDir(c);
        int t = 0, r = 0, x = 0;
        List<String> bad = new ArrayList<String>();
        for (File f : files) {
            String key = Importer.key(f);
            boolean inbox = imp != null && imp.equals(f.getParentFile());
            Importer.Result res = Importer.importFile(f, d, inbox);
            t += res.tables; r += res.roms; x += res.extras;
            bad.addAll(res.skipped);
            if (!inbox) {
                Set<String> done = handled(c);
                done.add(key);
                Vpx.prefs(c).edit().putStringSet("inboxDone", done).apply();
            }
        }
        Importer.Result sum = new Importer.Result();
        sum.tables = t; sum.roms = r; sum.extras = x;
        sum.skipped.addAll(bad);
        String s = sum.summary();
        if (!bad.isEmpty() && (t + r + x) > 0) s += ". Skipped " + bad.size();
        return s;
    }
}
