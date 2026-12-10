package org.vpinball.app.plus;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** The ROM screens: Settings ▸ ROM management, adding a ROM file, and getting a missing ROM before Play. */
public final class RomUi {
    private RomUi() {}

    public static final int REQ_ROM = 4711;
    private static String pendingWanted;
    private static Runnable pendingAfter;

    /** Opens the phone's file picker for a ROM zip. wanted (may be null) is the ROM a table needs. */
    public static void pickZip(Activity a, String wanted, Runnable after) {
        pendingWanted = wanted;
        pendingAfter = after;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        try { a.startActivityForResult(i, REQ_ROM); } catch (Exception e) { Ui.toast(a, "No file picker on this phone."); }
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
            } });
        } }, "RomImport").start();
    }

    /**
     * Before Play: makes sure the table's ROM is there. Downloads it from the player's source when that is on,
     * else (or when that fails) explains what is missing and offers to add the file. ready runs once it's there.
     */
    public static void ensure(final Activity a, final String rom, final Runnable ready) {
        if (rom == null || rom.length() == 0 || Vpx.romZip(a, rom) != null) { ready.run(); return; }
        if (!RomFetch.enabled(a)) { missing(a, rom, null, ready); return; }
        final TextView status = Ui.text(a, "Starting…", 15, Ui.INK, false);
        final android.app.Dialog d = Ui.popup(a, "Getting ROM " + rom, "This table needs " + rom + ".zip. Downloading it from your ROM source.", status);
        RomFetch.fetch(a, rom, new RomFetch.Progress() { public void progress(String r, int pct) {
            status.setText("Downloading " + r + ".zip" + (pct >= 0 ? "  " + pct + "%" : "…"));
        } }, new RomFetch.Done() { public void done(boolean ok, String message) {
            if (d != null) d.dismiss();
            if (a.isFinishing()) return;
            if (ok && Vpx.romZip(a, rom) != null) { Ui.toast(a, message); ready.run(); }
            else missing(a, rom, message, ready);
        } });
    }

    static void missing(final Activity a, final String rom, String why, final Runnable ready) {
        String text = "This table needs the ROM " + rom + ".zip, which isn't in your ROMs folder."
                + (why != null ? "\n\nThe download didn't work: " + why : "")
                + "\n\nAdd the zip from your phone, then press Play again.";
        Ui.popup(a, "ROM missing", text, null,
                "Add ROM file", new Runnable() { public void run() { pickZip(a, rom, new Runnable() { public void run() {
                    if (Vpx.romZip(a, rom) != null) ready.run();
                } }); } },
                "Close", null);
    }

    // ------------------------------------------------------------------ Settings ▸ ROM management
    public static View settings(final Activity a, final Runnable refresh) {
        LinearLayout box = Ui.card(a);
        box.setPadding(Ui.px(a, 14), Ui.px(a, 12), Ui.px(a, 14), Ui.px(a, 14));

        box.addView(Ui.toggleRow(a, "Automatic ROM downloads", "When a table needs a ROM you don't have, get it from your own source below",
                RomFetch.enabled(a) || (RomFetch.accepted(a) && Vpx.prefs(a).getBoolean("romDlOn", false)), new Ui.ToggleListener() { public void set(boolean on) {
                    if (on && !RomFetch.accepted(a)) {
                        Ui.popup(a, "Before you turn this on",
                                "VPX Plus doesn't provide ROMs or point to any ROM website. You choose the source.\n\n"
                                        + "ROMs are copyrighted by the machines' makers. Only download ROMs you have the right to use, from a legal and reliable source. "
                                        + "You are responsible for the source you enter and for what you download from it.",
                                null, "I understand", new Runnable() { public void run() {
                                    RomFetch.setAccepted(a);
                                    RomFetch.setEnabled(a, true);
                                    if (refresh != null) refresh.run();
                                } }, "Cancel", new Runnable() { public void run() { if (refresh != null) refresh.run(); } });
                        return;
                    }
                    RomFetch.setEnabled(a, on);
                } }));

        box.addView(Ui.text(a, "ROM download URL", 15, Ui.INK, true), Ui.fullWidth(a, 12));
        box.addView(Ui.text(a, "Use {romname} where the ROM's name goes, for example https://example.com/roms/{romname}.zip. It must lead straight to the .zip file.", 12, Ui.MUTE, false));
        final EditText url = new EditText(a);
        url.setSingleLine(true);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setTextColor(Ui.INK);
        url.setHintTextColor(Ui.FAINT);
        url.setHint("https://…/{romname}.zip");
        url.setText(RomFetch.template(a));
        box.addView(url, Ui.fullWidth(a, 4));
        LinearLayout row = new LinearLayout(a);
        row.addView(Ui.button(a, "Save", true, new Runnable() { public void run() {
            String err = RomFetch.saveTemplate(a, url.getText().toString());
            Ui.toast(a, err == null ? "Saved" : err);
        } }), new LinearLayout.LayoutParams(0, Ui.px(a, 46), 1));
        row.addView(new View(a), new LinearLayout.LayoutParams(Ui.px(a, 8), 1));
        row.addView(Ui.button(a, "Test", false, new Runnable() { public void run() {
            String err = RomFetch.saveTemplate(a, url.getText().toString());
            if (err != null) { Ui.toast(a, err); return; }
            if (RomFetch.template(a).length() == 0) { Ui.toast(a, "Enter an address first."); return; }
            final EditText id = new EditText(a);
            id.setSingleLine(true);
            id.setTextColor(Ui.INK);
            id.setHint("ROM name, e.g. afm_113b");
            id.setHintTextColor(Ui.FAINT);
            Ui.popup(a, "Test the address", "Enter a ROM name. It is downloaded and checked, but not installed.", id, "Test", new Runnable() { public void run() {
                final String rom = id.getText().toString().trim();
                if (rom.length() == 0) return;
                Ui.toast(a, "Testing " + rom + "…");
                RomFetch.test(a, rom, new RomFetch.Done() { public void done(boolean ok, String m) {
                    if (!a.isFinishing()) Ui.popup(a, ok ? "It works" : "It didn't work", m, null, "OK", null);
                } });
            } }, "Cancel", null);
        } }), new LinearLayout.LayoutParams(0, Ui.px(a, 46), 1));
        box.addView(row, Ui.fullWidth(a, 8));

        box.addView(Ui.divider(a), Ui.fullWidth(a, 12));
        box.addView(Ui.button(a, "Import a ROM zip from this phone", false, new Runnable() { public void run() { pickZip(a, null, refresh); } }), Ui.fullWidth(a, 10));
        box.addView(Ui.button(a, "Installed ROMs", false, new Runnable() { public void run() {
            List<String> roms = DmdColors.installedRoms(a);
            StringBuilder sb = new StringBuilder();
            for (String r : roms) sb.append(r).append(".zip\n");
            Ui.popup(a, roms.size() + " ROMs installed", sb.length() == 0 ? "None yet." : sb.toString().trim(), null, "OK", null);
        } }), Ui.fullWidth(a, 8));
        box.addView(Ui.button(a, "Download and import history", false, new Runnable() { public void run() {
            Ui.popup(a, "ROM history", RomFetch.logText(a), null, "OK", null);
        } }), Ui.fullWidth(a, 8));
        return box;
    }
}
