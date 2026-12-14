package org.vpinball.app.plus;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;

import static org.vpinball.app.plus.Ui.*;

/** App-wide settings. Short first view: library, quality, orientation; everything else folds under "More settings". */
public final class SettingsPanel {

    public static View build(final Activity a) {
        final LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(title(a, "Settings"));
        col.addView(text(a, "For every table. Each table can change these on its own page.", 15, MUTE, false));

        // library
        col.addView(header(a, "Library"));
        LinearLayout lib = card(a);
        lib.setPadding(px(a, 14), px(a, 12), px(a, 14), px(a, 14));
        File root = Vpx.root(a);
        TextView path = text(a, root == null ? "No folder chosen" : root.getAbsolutePath(), 15, INK, false);
        path.setTextIsSelectable(false);
        lib.addView(path);
        lib.addView(text(a, "Add tables from the Transfer tab, or download them and the app sorts them for you.", 13, MUTE, false));
        lib.addView(button(a, "Change folder", false, new Runnable() { public void run() {
            if (a instanceof HomeActivity) ((HomeActivity) a).pickFolder();
        } }), fullWidth(a, 12));
        col.addView(lib);

        col.addView(header(a, "Look"));
        LinearLayout lk = card(a);
        lk.setPadding(px(a, 14), px(a, 12), px(a, 14), px(a, 12));
        lk.addView(text(a, "Color scheme (whole app and the game menu)", 15, INK, false));
        lk.addView(GameOverlay.themePicker(a, new Runnable() { public void run() { Ui.applyTheme(a); a.recreate(); } }), fullWidth(a, 8));
        col.addView(lk);

        // the ball's look
        col.addView(header(a, "Ball"));
        LinearLayout bl = card(a);
        bl.setPadding(px(a, 14), px(a, 12), px(a, 14), px(a, 12));
        bl.addView(BallLook.card(a));
        col.addView(bl);

        // quality + orientation
        col.addView(header(a, "Quick setup"));
        LinearLayout q = card(a);
        q.addView(presets(a));
        q.addView(divider(a));
        q.addView(rotation(a));
        col.addView(q);

        col.addView(header(a, "ROM management"));
        col.addView(RomUi.settings(a, new Runnable() { public void run() { if (a instanceof HomeActivity) ((HomeActivity) a).show(4); } }));
        col.addView(header(a, "Scores and play counts"));
        LinearLayout share = card(a);
        share.addView(text(a, "Each time a table is played, one is added to its count for \"Most played\" in Find. Only the table's name is sent: nothing about you or your device.", 13, MUTE, false), fullWidth(a, 8));
        share.addView(ScoreBackup.settingsRow(a));
        col.addView(share);
        final int hiddenN = Vpx.hiddenNames(a).size();
        if (hiddenN > 0) col.addView(button(a, "Show " + hiddenN + (hiddenN == 1 ? " removed table" : " removed tables") + " again", false, new Runnable() { public void run() {
            Vpx.unhideAll(a);
            toast(a, "They're back in Tables");
            if (a instanceof HomeActivity) ((HomeActivity) a).show(4);
        } }), fullWidth(a, 10));

        if (Engine.isReady()) Settings.render(a, col, Settings.groups(a), new Settings.EngineValues(), false, "app");
        else col.addView(text(a, "The engine is starting. Settings appear in a moment.", 14, MUTE, false), fullWidth(a, 12));

        // troubleshooting
        col.addView(header(a, "Troubleshooting"));
        LinearLayout tr = card(a);
        tr.setPadding(px(a, 14), px(a, 12), px(a, 14), px(a, 14));
        tr.addView(button(a, "View engine log", false, new Runnable() { public void run() { showLog(a); } }));
        tr.addView(button(a, "Repair engine files", false, new Runnable() { public void run() {
            Vpx.prefs(a).edit().remove("engineAssets").apply();
            new Thread(new Runnable() { public void run() { Engine.copyEngineAssets(); } }).start();
            toast(a, "Engine files refreshed");
        } }), fullWidth(a, 8));
        tr.addView(button(a, "Reset all settings on this page", false, new Runnable() { public void run() {
            confirm(a, "Reset app settings?", "Returns every setting on this page to its default. Table pages, DMD choices and your library are not touched.", "Reset", new Runnable() { public void run() {
                Settings.resetAll(a);
                if (a instanceof HomeActivity) ((HomeActivity) a).show(4);
            } });
        } }), fullWidth(a, 8));
        String ver = "";
        try { PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0); ver = pi.versionName; } catch (Exception ignored) {}
        tr.addView(text(a, "VPX Plus " + ver + ", built on the Visual Pinball engine (GPLv3). Table data from the Virtual Pinball Spreadsheet. ROM checks use PinMAME's ROM list. High score locations from pinmame-nvram-maps by Tom Collins and contributors (ODbL 1.0).", 12, FAINT, false), fullWidth(a, 12));
        col.addView(tr);
        return col;
    }

    static void showLog(final Activity a) {
        String log = Vpx.logTail(a, 48 * 1024);
        final TextView t = text(a, log == null ? "No log yet. Play a table first." : log, 11, INK, false);
        t.setTypeface(android.graphics.Typeface.MONOSPACE);
        t.setTextIsSelectable(false);
        t.setPadding(px(a, 16), px(a, 8), px(a, 16), px(a, 8));
        final String copy = log == null ? "" : log;
        Ui.popup(a, "Engine log (latest)", null, t, "Copy", new Runnable() { public void run() {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) a.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("vpinball.log", copy));
            toast(a, "Log copied");
        } }, "Close", null);
        t.post(new Runnable() { public void run() { if (t.getParent() instanceof android.widget.ScrollView) ((android.widget.ScrollView) t.getParent()).fullScroll(View.FOCUS_DOWN); } });
    }

    static View rotation(final Activity a) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, px(a, 10), 0, px(a, 12));
        box.addView(text(a, "Screen orientation in game", 16, INK, false));
        box.addView(text(a, "Auto lets foldables and tablets use the whole screen.", 13, MUTE, false));
        Ui.Flow f = new Ui.Flow(a);
        // values kept as before (1 = the old "follow the table", now shown as Auto)
        final String[] n = {"Auto", "Portrait", "Landscape"};
        final int[] val = {0, 2, 3};
        int saved = Vpx.prefs(a).getInt("orient", 0);
        int cur = saved == 2 ? 1 : saved == 3 ? 2 : 0;
        for (int i = 0; i < n.length; i++) {
            final int k = val[i];
            f.addView(chip(a, n[i], cur == i, new Runnable() { public void run() {
                Vpx.prefs(a).edit().putInt("orient", k).apply();
                if (a instanceof HomeActivity) ((HomeActivity) a).show(4);
            } }));
        }
        box.addView(f, fullWidth(a, 8));
        return box;
    }

    /** One tap sets render scale, smoothing, reflections, frame rate and texture size together. */
    static final String[] GFX_NAMES = {"Battery saver", "Balanced", "Best looking"};
    static final String[] GFX_ABOUT = {
        "Smooth and cool-running: 30 frames a second, lighter effects. Good for older devices or long sessions.",
        "The default: 60 frames a second with good reflections. Right for most devices.",
        "Sharpest picture and every effect, as fast as the screen allows. Best on recent, powerful devices; uses more battery."};
    // AAFactor, MSAASamples, FXAA, PFReflection, SSRefl, DynamicAO, MaxFramerate, MaxTexDimension
    static final float[][] GFX_VALUES = {
        {0.75f, 0, 1, 2, 0, 0, 30, 2048},
        {1f, 0, 2, 3, 0, 0, 60, 3072},
        {1.25f, 1, 3, 5, 1, 1, -1, 4096}};

    static void applyGfx(int k) {
        float[] v = GFX_VALUES[k];
        Engine.setFloat("Player", "AAFactor", v[0]);
        Engine.setInt("Player", "MSAASamples", (int) v[1]);
        Engine.setInt("Player", "FXAA", (int) v[2]);
        Engine.setInt("Player", "PFReflection", (int) v[3]);
        Engine.setBool("Player", "SSRefl", v[4] != 0);
        Engine.setBool("Player", "DynamicAO", v[5] != 0);
        Engine.setFloat("Player", "MaxFramerate", v[6]);
        Engine.setInt("Player", "MaxTexDimension", (int) v[7]);
    }

    /**
     * Picks the graphics for this device on first start: Battery saver on modest devices; Balanced elsewhere, with
     * the render size matched to the screen (very sharp screens render near 1080p and are scaled up, which looks the
     * same on a phone and keeps 60 frames a second). Everything can still be raised or lowered by hand.
     */
    static String applyForDevice(Context c) {
        android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(mi);
        double gb = mi.totalMem / 1073741824.0;
        int cores = Runtime.getRuntime().availableProcessors();
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        double px = (double) dm.widthPixels * dm.heightPixels;
        boolean low = gb < 3.6 || cores < 6 || android.os.Build.VERSION.SDK_INT < 29 || (am != null && am.isLowRamDevice());
        boolean high = gb >= 7.5 && android.os.Build.VERSION.SDK_INT >= 31;
        if (low) { applyGfx(0); return "Battery saver"; }
        applyGfx(1);
        float aa = high ? 1f : (float) Math.max(0.7, Math.min(1.0, Math.sqrt(2.4e6 / Math.max(1, px))));
        if (high && px > 3.2e6) aa = (float) Math.max(0.85, Math.sqrt(3.2e6 / px));
        aa = Math.round(aa * 20) / 20f;
        Engine.setFloat("Player", "AAFactor", aa);
        return "Balanced (" + Math.round(aa * 100) + "% render size)";
    }

    /** Which preset the engine's settings match, or -1 (changed by hand). */
    static int currentGfx() {
        if (!Engine.isReady()) return -1;
        for (int i = 0; i < 3; i++) {
            float[] v = GFX_VALUES[i];
            // Balanced keeps its render size matched to the screen
            if ((i == 1 || Math.abs(Engine.getFloat("Player", "AAFactor", 1) - v[0]) < 0.01f) && Engine.getInt("Player", "FXAA", 7) == (int) v[2]
                    && Engine.getInt("Player", "PFReflection", 5) == (int) v[3] && Math.abs(Engine.getFloat("Player", "MaxFramerate", -1) - v[6]) < 0.01f)
                return i;
        }
        return -1;
    }

    static View presets(final Activity a) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, px(a, 10), 0, px(a, 12));
        box.addView(text(a, "Graphics", 16, INK, false));
        final int current = currentGfx();
        Ui.Flow f = new Ui.Flow(a);
        for (int i = 0; i < 3; i++) {
            final int k = i;
            f.addView(chip(a, GFX_NAMES[i], current == i, new Runnable() { public void run() {
                if (!Engine.isReady()) return;
                applyGfx(k);
                toast(a, GFX_NAMES[k] + " set");
                if (a instanceof HomeActivity) ((HomeActivity) a).show(4);
            } }));
        }
        if (current < 0) f.addView(chip(a, "Custom", true, null));
        f.addView(chip(a, "Pick for this device", false, new Runnable() { public void run() {
            if (!Engine.isReady()) return;
            toast(a, applyForDevice(a) + " set");
            if (a instanceof HomeActivity) ((HomeActivity) a).show(4);
        } }));
        box.addView(f, fullWidth(a, 8));
        box.addView(text(a, current >= 0 ? "On now: " + GFX_NAMES[current] + ". " + GFX_ABOUT[current]
                : "On now: Custom (graphics settings changed by hand below). Pick a preset to start from one.", 13, MUTE, false), fullWidth(a, 6));
        return box;
    }
}
