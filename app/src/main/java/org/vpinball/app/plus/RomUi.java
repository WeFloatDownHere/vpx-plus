package org.vpinball.app.plus;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The ROM screens: Settings ▸ ROM management, "What's a ROM?", adding a ROM file, and getting ROMs before Play. */
public final class RomUi {
    private RomUi() {}

    public static final int REQ_ROM = 4711;
    private static String pendingWanted;
    private static Runnable pendingAfter;

    /** Opens the phone's file picker for a ROM zip. wanted (may be null) is the ROM a table needs. */
    /** Run after any ROM file is added (set by the table page, so its status updates). */
    public static Runnable afterImport;

    public static void pickZip(Activity a, String wanted, Runnable after) {
        pendingWanted = wanted;
        pendingAfter = after;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        try { a.startActivityForResult(i, REQ_ROM); } catch (Exception e) { Ui.toast(a, "No file picker on this device."); }
    }

    /** Call from onActivityResult; returns true when it was the ROM picker. */
    public static boolean onResult(final Activity a, int req, int res, Intent data) {
        if (req != REQ_ROM) return false;
        if (res != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        importUri(a, data.getData(), pendingWanted, pendingAfter, false);
        return true;
    }

    static void importUri(final Activity a, final Uri uri, final String wanted, final Runnable after, final boolean overwrite) {
        Ui.toast(a, "Checking the file…");
        new Thread(new Runnable() { public void run() {
            final String msg = RomCheck.importZip(a, uri, wanted, overwrite);
            a.runOnUiThread(new Runnable() { public void run() {
                if (a.isFinishing()) return;
                if (msg.startsWith(RomCheck.EXISTS)) {
                    String name = msg.substring(RomCheck.EXISTS.length());
                    Ui.confirm(a, "Replace " + name + ".zip?", "You already have a different " + name + ".zip. Replace it with the file you picked?", "Replace",
                            new Runnable() { public void run() { importUri(a, uri, wanted, after, true); } });
                    return;
                }
                Ui.popup(a, "Add ROM", msg, null, "OK", null);
                if (after != null) after.run();
                if (afterImport != null) afterImport.run(); // the page that asked shows the new state
            } });
        } }, "RomImport").start();
    }

    // ------------------------------------------------------------------ before Play
    /**
     * Makes sure every ROM the table can load is there (and any parent set they need). Missing ones come from the
     * player's sources when downloads are on; otherwise (or if that fails) the player is told exactly which file
     * is missing, with Retry and Add ROM file. ready runs once everything is there.
     */
    public static void ensure(final Activity a, List<String> romsIn, final Runnable ready) {
        final List<String> roms = new ArrayList<String>();
        if (romsIn != null) for (String r : romsIn) if (r != null && r.length() > 0) roms.add(r.toLowerCase(Locale.US));
        final List<String> missing = new ArrayList<String>();
        for (String r : roms) if (Vpx.romZip(a, r) == null) missing.add(r);
        if (missing.isEmpty()) {
            // parents of split sets
            new Thread(new Runnable() { public void run() {
                final List<String> parents = new ArrayList<String>();
                for (String r : roms) {
                    RomCheck.Result res = RomCheck.check(a, r);
                    if (res.status == RomCheck.PARENT_MISSING && !parents.contains(res.parent)) parents.add(res.parent);
                    if (res.status == RomCheck.DAMAGED) RomFetch.removeBad(a, r, "it was damaged");
                }
                a.runOnUiThread(new Runnable() { public void run() {
                    if (a.isFinishing()) return;
                    if (parents.isEmpty()) ready.run(); else ensure(a, parents, ready);
                } });
            } }, "RomParents").start();
            return;
        }
        if (!RomFetch.enabled(a)) {
            if (!Vpx.prefs(a).getBoolean("romIntroSeen", false)) { intro(a, missing, ready); return; }
            missingDialog(a, missing, null, ready);
            return;
        }
        final TextView status = Ui.text(a, "Starting…", 15, Ui.INK, false);
        final android.app.Dialog d = Ui.popup(a, "Getting " + (missing.size() == 1 ? "ROM " + missing.get(0) : missing.size() + " ROMs"),
                "This table needs " + names(missing) + ". Downloading from your ROM sources.", status);
        fetchAll(a, missing, 0, status, new RomFetch.Done() { public void done(boolean ok, String message) {
            if (d != null) d.dismiss();
            if (a.isFinishing()) return;
            List<String> still = new ArrayList<String>();
            for (String r : missing) if (Vpx.romZip(a, r) == null) still.add(r);
            if (still.isEmpty()) { Ui.toast(a, "ROM ready"); ensure(a, roms, ready); }
            else missingDialog(a, still, message, ready);
        } });
    }

    static void fetchAll(final Activity a, final List<String> roms, final int i, final TextView status, final RomFetch.Done done) {
        fetchAll(a, roms, i, status, done, new StringBuilder());
    }

    /** Every ROM in turn, carrying on past one that isn't found (so one tap gets all of them). */
    static void fetchAll(final Activity a, final List<String> roms, final int i, final TextView status, final RomFetch.Done done, final StringBuilder errors) {
        if (i >= roms.size()) { done.done(errors.length() == 0, errors.length() == 0 ? null : errors.toString()); return; }
        RomFetch.fetch(a, roms.get(i), new RomFetch.Progress() { public void progress(String r, int pct) {
            status.setText("Downloading " + r + ".zip" + (pct >= 0 ? "  " + pct + "%" : "…") + (roms.size() > 1 ? "   (" + (i + 1) + " of " + roms.size() + ")" : ""));
        } }, new RomFetch.Done() { public void done(boolean ok, String message) {
            if (!ok && message != null) errors.append(errors.length() > 0 ? "\n" : "").append(roms.get(i)).append(": ").append(message);
            fetchAll(a, roms, i + 1, status, done, errors);
        } });
    }

    static String names(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size(); i++) sb.append(i == 0 ? "" : i == l.size() - 1 ? " and " : ", ").append(l.get(i)).append(".zip");
        return sb.toString();
    }

    static void missingDialog(final Activity a, final List<String> missing, String why, final Runnable ready) {
        String text = "This table needs " + names(missing) + (missing.size() == 1 ? ", which isn't" : ", which aren't") + " in your ROMs folder."
                + (why != null ? "\n\nWhat happened: " + why : "")
                + (RomFetch.enabled(a) ? "\n\nRetry tries all your sources again (add another source in Settings ▸ ROM management), or add the file yourself."
                                       : "\n\nAdd the file from your device, or set up automatic ROM downloads in Settings ▸ ROM management.");
        final List<String> roms = new ArrayList<String>(missing);
        Runnable add = new Runnable() { public void run() { pickZip(a, missing.get(0), new Runnable() { public void run() { ensure(a, roms, ready); } }); } };
        if (RomFetch.enabled(a))
            Ui.popup(a, "ROM missing", text, null, "Retry", new Runnable() { public void run() { ensure(a, roms, ready); } }, "Add ROM file", add, "Close", null);
        else
            Ui.popup(a, "ROM missing", text, null, "Add ROM file", add, "ROM settings", new Runnable() { public void run() { openSettings(a); } }, "Close", null);
    }

    static void openSettings(Activity a) {
        Intent i = new Intent(a, HomeActivity.class);
        i.putExtra("tab", 4);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        a.startActivity(i);
    }

    /** First time a table needs a ROM: what ROMs are, and the choice to set up downloads. */
    static void intro(final Activity a, final List<String> missing, final Runnable ready) {
        Vpx.prefs(a).edit().putBoolean("romIntroSeen", true).apply();
        Ui.popup(a, "This table needs a ROM",
                "This table is a real machine, and real machines run a program from a chip called a ROM. This one needs "
                        + names(missing) + ".\n\nVPX Plus doesn't include ROMs. Add the file if you have it, or set up automatic downloads from a source you choose.",
                null,
                "Add ROM file", new Runnable() { public void run() { pickZip(a, missing.get(0), new Runnable() { public void run() { ensure(a, missing, ready); } }); } },
                "Set up downloads", new Runnable() { public void run() { openSettings(a); } },
                "What's a ROM?", new Runnable() { public void run() { explain(a); } });
    }

    /** The one-time notice before ROM downloads are used; then = what to do once agreed. */
    static void agree(final Activity a, final Runnable then, final Runnable refresh) {
        Ui.popup(a, "Before you use ROM downloads",
                "VPX Plus doesn't provide ROMs, doesn't recommend any ROM website and has no connection with any source you add.\n\n"
                        + "ROMs are copyrighted by the machines' makers. Only download ROMs you have the right to use, from a legal and reliable source. "
                        + "You alone are responsible for the sources you enter and what you download from them.",
                null, "I understand and agree", new Runnable() { public void run() {
                    RomFetch.setAccepted(a);
                    RomFetch.setEnabled(a, true);
                    if (refresh != null) refresh.run();
                    if (then != null) then.run();
                } }, "Cancel", new Runnable() { public void run() { if (refresh != null) refresh.run(); } });
    }

    // ------------------------------------------------------------------ Settings ▸ ROM management
    public static View settings(final Activity a, final Runnable refresh) {
        LinearLayout box = Ui.card(a);
        box.setPadding(Ui.px(a, 14), Ui.px(a, 12), Ui.px(a, 14), Ui.px(a, 14));
        box.addView(Ui.text(a, "Tables of real machines need a ROM (the machine's program, a .zip file). Add ROM files you have, or let VPX Plus download them from sources you choose.", 13, Ui.MUTE, false));

        box.addView(Ui.toggleRow(a, "Automatic ROM downloads", "When a table needs a ROM you don't have, get it from your sources below",
                RomFetch.accepted(a) && Vpx.prefs(a).getBoolean("romDlOn", false), new Ui.ToggleListener() { public void set(boolean on) {
                    if (on && !RomFetch.accepted(a)) {
                        agree(a, new Runnable() { public void run() {
                            if (!RomFetch.sources(a).isEmpty())
                                RomFetch.fetchMissingForLibrary(a, new RomFetch.Done() { public void done(boolean ok, String m) { if (!a.isFinishing() && m != null) Ui.toast(a, m); } });
                        } }, refresh);
                        return;
                    }
                    RomFetch.setEnabled(a, on);
                    if (on) RomFetch.fetchMissingForLibrary(a, new RomFetch.Done() { public void done(boolean ok, String m) { if (!a.isFinishing()) Ui.toast(a, m); } });
                } }));

        box.addView(Ui.text(a, "Your ROM sources", 15, Ui.INK, true), Ui.fullWidth(a, 12));
        box.addView(Ui.text(a, "Tried from the top. Each address uses {romname} where the ROM's name goes, e.g. https://example.com/roms/{romname}.zip, and must lead straight to the .zip.", 12, Ui.MUTE, false));
        final List<String> src = RomFetch.sources(a);
        if (src.isEmpty()) box.addView(Ui.text(a, "None yet.", 13, Ui.FAINT, false), Ui.fullWidth(a, 6));
        for (int i = 0; i < src.size(); i++) {
            final String s = src.get(i);
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView t = Ui.text(a, (i + 1) + ".  " + s, 13, Ui.INK, false);
            row.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            if (i > 0) row.addView(Ui.chip(a, "▲", false, new Runnable() { public void run() { RomFetch.moveSource(a, s, -1); refresh.run(); } }));
            row.addView(Ui.chip(a, "Test", false, new Runnable() { public void run() { test(a, s); } }));
            row.addView(Ui.chip(a, "Remove", false, new Runnable() { public void run() {
                Ui.confirm(a, "Remove this source?", s, "Remove", new Runnable() { public void run() { RomFetch.removeSource(a, s); refresh.run(); } });
            } }));
            box.addView(row, Ui.fullWidth(a, 6));
        }
        final EditText url = new EditText(a);
        url.setSingleLine(true);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setTextColor(Ui.INK);
        url.setHintTextColor(Ui.FAINT);
        url.setHint("https://…/{romname}.zip");
        box.addView(url, Ui.fullWidth(a, 8));
        box.addView(Ui.button(a, "Add source", true, new Runnable() { public void run() {
            final String typed = url.getText().toString();
            final Runnable add = new Runnable() { public void run() {
                String err = RomFetch.addSource(a, typed);
                if (err != null) { Ui.toast(a, err); return; }
                RomFetch.setEnabled(a, true); // a source is added to be used
                Ui.toast(a, "Source added. Getting any ROMs your tables are missing…");
                refresh.run();
                RomFetch.fetchMissingForLibrary(a, new RomFetch.Done() { public void done(boolean ok, String m) { if (!a.isFinishing() && m != null) Ui.popup(a, "ROM downloads", m, null, "OK", null); } });
            } };
            if (RomFetch.accepted(a)) add.run();
            else agree(a, add, refresh);
        } }), Ui.fullWidth(a, 6));
        box.addView(Ui.button(a, "Check sources again for missing ROMs", false, new Runnable() { public void run() {
            Ui.toast(a, "Checking your sources…");
            RomFetch.fetchMissingForLibrary(a, new RomFetch.Done() { public void done(boolean ok, String m) { if (!a.isFinishing() && m != null) Ui.popup(a, "ROM downloads", m, null, "OK", null); } });
        } }), Ui.fullWidth(a, 6));

        box.addView(Ui.divider(a), Ui.fullWidth(a, 12));
        box.addView(Ui.button(a, "Import a ROM zip from this device", false, new Runnable() { public void run() { pickZip(a, null, refresh); } }), Ui.fullWidth(a, 10));
        box.addView(Ui.button(a, "Installed ROMs", false, new Runnable() { public void run() {
            List<String> roms = DmdColors.installedRoms(a);
            StringBuilder sb = new StringBuilder();
            for (String r : roms) sb.append(r).append(".zip\n");
            Ui.popup(a, roms.size() + " ROMs installed", sb.length() == 0 ? "None yet." : sb.toString().trim(), null, "OK", null);
        } }), Ui.fullWidth(a, 8));
        box.addView(Ui.button(a, "Download and import history", false, new Runnable() { public void run() {
            Ui.popup(a, "ROM history", RomFetch.logText(a), null, "OK", null);
        } }), Ui.fullWidth(a, 8));
        box.addView(Ui.button(a, "What's a ROM?", false, new Runnable() { public void run() { explain(a); } }), Ui.fullWidth(a, 8));
        return box;
    }

    /** "What's a ROM?": short, with a picture of a ROM chip. */
    public static void explain(Activity a) {
        LinearLayout b = new LinearLayout(a);
        b.setOrientation(LinearLayout.VERTICAL);
        b.addView(Ui.text(a, "Real pinball machines from about 1977 on have a little computer inside. Its program lives on a chip: the ROM.", 15, Ui.INK, false), Ui.fullWidth(a, 4));
        b.addView(Ui.text(a, "VPX Plus runs a copy of that program, so the table plays, talks and keeps score exactly like the real machine.", 14, Ui.MUTE, false), Ui.fullWidth(a, 8));
        b.addView(Ui.text(a, "• Each machine has its own ROM file, a .zip named after it (like afm_113b.zip).\n• Keep it zipped, in the ROMs folder.\n• Older electro-mechanical tables and many original tables don't need one.", 14, Ui.MUTE, false), Ui.fullWidth(a, 8));
        Ui.popup(a, "What's a ROM?", null, b, "Got it", null);
    }

    /** A drawn ROM chip (a black chip with legs and a label), for the explanation. */
    static final class RomChipView extends View {
        final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        RomChipView(android.content.Context c) { super(c); }
        @Override protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), h = getHeight(), cw = Math.min(w * 0.7f, h * 2.4f), ch = h * 0.52f;
            float x = (w - cw) / 2, y = (h - ch) / 2;
            p.setColor(0xFFB8BEC8);
            int legs = 14;
            for (int i = 0; i < legs; i++) {
                float lx = x + cw * (i + 0.5f) / legs - cw / legs * 0.18f;
                c.drawRect(lx, y - h * 0.16f, lx + cw / legs * 0.36f, y + 2, p);
                c.drawRect(lx, y + ch - 2, lx + cw / legs * 0.36f, y + ch + h * 0.16f, p);
            }
            p.setColor(0xFF1C1C20);
            c.drawRoundRect(x, y, x + cw, y + ch, 6, 6, p);
            p.setColor(0xFF34343A);
            c.drawCircle(x + ch * 0.22f, y + ch * 0.5f, ch * 0.12f, p);
            p.setColor(0xFFF2EFE4);
            c.drawRoundRect(x + cw * 0.22f, y + ch * 0.2f, x + cw * 0.92f, y + ch * 0.8f, 4, 4, p);
            p.setColor(0xFF222222);
            p.setTextSize(ch * 0.26f);
            p.setFakeBoldText(true);
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
            c.drawText("GAME ROM  U6", x + cw * 0.57f, y + ch * 0.47f, p);
            p.setFakeBoldText(false);
            p.setTextSize(ch * 0.18f);
            c.drawText("L-1  ©", x + cw * 0.57f, y + ch * 0.7f, p);
        }
    }

    static void test(final Activity a, final String source) {
        final EditText id = new EditText(a);
        id.setSingleLine(true);
        id.setTextColor(Ui.INK);
        id.setHint("ROM name, e.g. afm_113b");
        id.setHintTextColor(Ui.FAINT);
        Ui.popup(a, "Test this source", "Enter a ROM name. It is downloaded and checked, not installed.", id, "Test", new Runnable() { public void run() {
            final String rom = id.getText().toString().trim();
            if (rom.length() == 0) return;
            Ui.toast(a, "Testing " + rom.toLowerCase(Locale.US) + "…");
            RomFetch.test(a, source, rom, new RomFetch.Done() { public void done(boolean ok, String m) {
                if (!a.isFinishing()) Ui.popup(a, ok ? "It works" : "It didn't work", m, null, "OK", null);
            } });
        } }, "Cancel", null);
    }
}
