package org.vpinball.app.plus;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.vpinball.app.plus.Ui.*;

/** One table: play, status, stats, DMD and settings for just this table. */
public final class TableActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Vpx.Table table;
    private Meta.Info info;
    private Ini ini;
    private LinearLayout col;
    private String rom;
    private boolean scanned;
    private Bitmap heroArt;
    private boolean heroLoading;
    private RomCheck.Result romResult;
    private List<String> roms;
    private boolean romChecking;
    private static final int PICK_ROM = 41;

    @Override protected void onCreate(Bundle b) {
        Ui.applyTheme(this);
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        String base = getIntent().getStringExtra("base");
        File td = Vpx.tablesDir(this);
        File f = td == null || base == null ? null : new File(td, base + ".vpx");
        if (f == null || !f.isFile()) {
            // fall back to a case-insensitive match (some file managers change the extension case)
            for (Vpx.Table t : Vpx.listTables(this)) if (t.base.equals(base)) f = t.vpx;
        }
        if (f == null || !f.isFile()) { toast(this, "Table not found"); finish(); return; }
        table = new Vpx.Table(f);
        info = Meta.info(this, table.base);
        ini = new Ini(Vpx.tableIni(this, table.base));
        rom = Meta.cachedRom(this, table.vpx);
        scanned = rom != null;
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        sv.setFitsSystemWindows(true);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(this, 16), px(this, 12), px(this, 16), px(this, 40));
        Ui.MaxWidth mw = new Ui.MaxWidth(this, 760);
        mw.addView(col);
        sv.addView(mw);
        setContentView(sv);
        render();
        checkRom(null);
    }

    /** Finds the table's ROM (from its script) and checks it, off the main thread; then runs after (may be null). */
    void checkRom(final Runnable after) {
        if (romChecking) return;
        romChecking = true;
        new Thread(new Runnable() { public void run() {
            final List<String> all = Meta.scanRoms(TableActivity.this, table.vpx);
            final String r = all == null ? null : all.isEmpty() ? "" : all.get(0);
            // the result shown is the first ROM with a problem (or the first ROM when all are fine)
            RomCheck.Result first = RomCheck.check(TableActivity.this, r == null ? "" : r);
            final java.util.HashMap<String, RomCheck.Result> each = new java.util.HashMap<String, RomCheck.Result>();
            if (all != null) for (String x : all) {
                RomCheck.Result rx = RomCheck.check(TableActivity.this, x);
                each.put(x, rx);
                if (rx.warn() && !first.warn()) first = rx;
            }
            final RomCheck.Result res = first;
            roms = all;
            ui.post(new Runnable() { public void run() {
                romChecking = false;
                rom = r != null && r.length() > 0 ? r : res.rom; scanned = true; romResult = res; romResults = each;
                if (isFinishing()) return;
                render();
                if (after != null) after.run();
            } });
        } }, "RomCheck").start();
    }

    /** Play: the ROM is fetched (from the player's source) or asked for first when it's missing. */
    void play() {
        if (romResult == null) { toast(this, "Checking the ROM…"); checkRom(new Runnable() { public void run() { play(); } }); return; }
        RomUi.ensure(this, roms, new Runnable() { public void run() { recheckRom(); launch(); } });
        RomUi.afterImport = new Runnable() { public void run() { if (!isFinishing()) recheckRom(); } };
    }

    void launch() {
        String err = Vpx.launch(this, table);
        if (err != null) toast(this, err);
    }

    void pickRom() {
        RomUi.pickZip(this, romResult != null && romResult.status == RomCheck.PARENT_MISSING ? romResult.parent : rom,
                new Runnable() { public void run() { recheckRom(); } });
    }

    @Override protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (Extras.onResult(this, req, res, data)) return;
        RomUi.onResult(this, req, res, data);
    }

    @Override protected void onResume() {
        super.onResume();
        if (table != null) {
            Engine.attach(this); Vpx.finishSession(this); ini.reload();
            if (romResult != null) checkRom(null); // files may have been added meanwhile (cheap: results are cached)
            render(); Vpx.relaunchIfAsked(this);
        }
    }


    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) Pad.touched(this);
        return super.dispatchTouchEvent(e);
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (Pad.isPadKey(e)) Pad.padUsed(this);
        if (Pad.screenKey(this, e, null, null)) return true;
        return super.dispatchKeyEvent(e);
    }

    void render() {
        // redraw the page where it is (no jump to the top)
        final ScrollView sv = col.getParent() != null && col.getParent().getParent() instanceof ScrollView ? (ScrollView) col.getParent().getParent() : null;
        final int sy = sv != null ? sv.getScrollY() : 0;
        View f = getCurrentFocus();
        if (f != null && !Pad.usingPad) f.clearFocus();
        renderInner();
        Pad.prepare(col);
        if (sv != null && sy > 0) {
            sv.scrollTo(0, sy);
            sv.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                int tries;
                public boolean onPreDraw() {
                    if (sv.getScrollY() != sy) sv.scrollTo(0, sy);
                    if (sv.getScrollY() == sy || ++tries > 5) sv.getViewTreeObserver().removeOnPreDrawListener(this);
                    return true;
                }
            });
        }
    }

    void renderInner() {
        col.removeAllViews();
        // back
        TextView back = text(this, "‹  Tables", 16, MUTE, true);
        back.setMinHeight(px(this, 44));
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { finish(); } });
        col.addView(back);

        // hero
        final FrameLayout hero = new FrameLayout(this);
        final ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setClipToOutline(true);
        int h = Math.abs(info.name.hashCode());
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{
                Color.HSVToColor(new float[]{h % 360, 0.7f, 0.5f}), Color.HSVToColor(new float[]{(h + 50) % 360, 0.8f, 0.15f})});
        g.setCornerRadius(px(this, 16));
        img.setBackground(g);
        hero.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        col.addView(hero, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(this, 190)));
        if (heroArt != null) img.setImageBitmap(heroArt);
        else if (!heroLoading) {
            heroLoading = true;
            new Thread(new Runnable() { public void run() {
                final Bitmap bm = Meta.loadArt(TableActivity.this, table.base, 1000);
                ui.post(new Runnable() { public void run() { heroArt = bm; if (bm != null && !isFinishing()) render(); } });
            } }, "Art").start();
        }

        TextView name = title(this, info.name);
        name.setPadding(0, px(this, 14), 0, 0);
        col.addView(name);
        String sub = info.subtitle();
        if (info.board.length() > 0) sub += (sub.length() > 0 ? " · " : "") + info.board;
        col.addView(text(this, sub.length() > 0 ? sub + " · " + info.era() : info.era(), 15, MUTE, false));

        // actions
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        TextView play = button(this, "Play", true, new Runnable() { public void run() { play(); } });
        play.setTextSize(18);
        actions.addView(play, new LinearLayout.LayoutParams(0, px(this, 54), 1));
        final boolean fav = Vpx.favorites(this).contains(table.base);
        TextView favB = button(this, fav ? "★ Favorite" : "☆ Favorite", false, new Runnable() { public void run() {
            Vpx.setFavorite(TableActivity.this, table.base, !fav); render();
        } });
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(this, 54));
        flp.leftMargin = px(this, 10);
        actions.addView(favB, flp);
        col.addView(actions, fullWidth(this, 16));

        // status
        col.addView(header(this, "Ready to play?"));
        LinearLayout st = card(this);
        if (!scanned || romResult == null) statusRow(st, "ROM", "Checking the table and its ROM…", MUTE);
        else if (romResult.status == RomCheck.NOT_NEEDED) statusRow(st, "ROM", "Not needed. This table doesn't use PinMAME.", GOOD);
        else {
            // every ROM the table uses (some need two or more), each with its own state
            final List<String> missing = new ArrayList<String>();
            List<String> all = roms != null && !roms.isEmpty() ? roms : java.util.Collections.singletonList(rom);
            for (String r : all) {
                RomCheck.Result rr = romResults.get(r);
                boolean bad = rr == null ? Vpx.romZip(this, r) == null
                        : rr.status == RomCheck.MISSING || rr.status == RomCheck.PARENT_MISSING || rr.status == RomCheck.DAMAGED;
                if (bad) {
                    String need = rr != null && rr.status == RomCheck.PARENT_MISSING ? rr.parent : r;
                    missing.add(need);
                    statusRow(st, "ROM missing: " + need + ".zip", rr != null && rr.status == RomCheck.DAMAGED ? "The zip you have is damaged; add it again."
                            : RomFetch.enabled(this) ? "It will be downloaded from your ROM sources when you press Play." : "Add it before playing.", BAD);
                } else statusRow(st, "ROM " + r, rr != null && rr.status == RomCheck.MISMATCH ? "Installed (it may be a different version than this table expects)." : "Installed.", GOOD);
            }
            if (!missing.isEmpty()) {
                Ui.Flow br = new Ui.Flow(this);
                if (RomFetch.enabled(this)) {
                    br.addView(button(this, "Check sources again", true, new Runnable() { public void run() {
                        RomUi.ensure(TableActivity.this, missing, new Runnable() { public void run() { recheckRom(); } });
                    } }));
                }
                br.addView(button(this, missing.size() == 1 ? "Add ROM file" : "Add " + missing.get(0) + ".zip", false, new Runnable() { public void run() {
                    RomUi.pickZip(TableActivity.this, missing.get(0), new Runnable() { public void run() { recheckRom(); } });
                } }));
                st.addView(br, Ui.fullWidth(this, 8));
            }
        }
        // backglass, color DMD, AltSound: tap one to switch, add, find more or turn it off
        final Meta.Info fi = info;
        final Extras.Refresh again = new Extras.Refresh() { public void run() { render(); } };
        st.addView(divider(this));
        File b2s = Extras.active(this, Extras.B2S, table.base, rom);
        int b2sOthers = Extras.aside(this, Extras.B2S, table.base, rom).size();
        extraRow(st, "Backglass", b2s != null ? "In use: " + Extras.label(this, b2s) + more(b2sOthers) : "None" + more(b2sOthers) + ". Tap to add one.", b2s != null,
                new Runnable() { public void run() { Extras.chooser(TableActivity.this, Extras.B2S, table.base, rom, fi.name, fi.manufacturer, fi.year, again); } });
        if (rom != null && rom.length() > 0) {
            File ac = Extras.active(this, Extras.COLOR, table.base, rom);
            int acOthers = Extras.aside(this, Extras.COLOR, table.base, rom).size();
            st.addView(divider(this));
            extraRow(st, "Color DMD (Serum/VNI)", ac != null ? "In use: " + Extras.label(this, ac) + more(acOthers) : "Off" + more(acOthers) + ". Tap to add one.", ac != null,
                    new Runnable() { public void run() { Extras.chooser(TableActivity.this, Extras.COLOR, table.base, rom, fi.name, fi.manufacturer, fi.year, again); } });
            File as = Extras.active(this, Extras.SOUND, table.base, rom);
            int asOthers = Extras.aside(this, Extras.SOUND, table.base, rom).size();
            st.addView(divider(this));
            extraRow(st, "AltSound", as != null ? "In use: " + Extras.label(this, as) + more(asOthers) : "Off (the machine's own sound)" + more(asOthers) + ". Tap to add one.", as != null,
                    new Runnable() { public void run() { Extras.chooser(TableActivity.this, Extras.SOUND, table.base, rom, fi.name, fi.manufacturer, fi.year, again); } });
        }
        col.addView(st);

        // high scores
        if (rom != null && rom.length() > 0 && romResult != null && romResult.status != RomCheck.NOT_NEEDED) {
            col.addView(header(this, "High scores"));
            LinearLayout hs = card(this);
            hs.setPadding(px(this, 14), px(this, 12), px(this, 14), px(this, 12));
            hs.addView(HighScores.top(this, rom, info.name, 5));
            col.addView(hs);
        }

        // stats
        int plays = Vpx.plays(this, table.base);
        if (plays > 0) {
            long last = Vpx.lastPlayed(this, table.base);
            long secs = Vpx.playSeconds(this, table.base);
            String s = plays + (plays == 1 ? " game" : " games") + " · " + (secs >= 3600 ? (secs / 3600) + " h " + (secs % 3600 / 60) + " min" : Math.max(1, secs / 60) + " min") +
                    " played · last " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(last));
            col.addView(text(this, s, 14, MUTE, false), fullWidth(this, 10));
        }

        // DMD for this table
        col.addView(header(this, "DMD for this table"));
        // a change here only redraws this card: the page doesn't move
        final android.widget.FrameLayout dmdHolder = new android.widget.FrameLayout(this);
        final Runnable[] rebuildDmd = new Runnable[1];
        rebuildDmd[0] = new Runnable() { public void run() {
            View cur = dmdHolder.getChildAt(0);
            int h = cur != null ? cur.getHeight() : 0;
            dmdHolder.setMinimumHeight(h); // keep the page the same height while the card is redrawn
            dmdHolder.removeAllViews();
            dmdHolder.addView(DmdPanel.tableCard(TableActivity.this, table.base, rom, rebuildDmd[0]));
            Pad.prepare(dmdHolder);
            dmdHolder.post(new Runnable() { public void run() { dmdHolder.setMinimumHeight(0); } });
        } };
        dmdHolder.addView(DmdPanel.tableCard(this, table.base, rom, rebuildDmd[0]));
        col.addView(dmdHolder);

        // settings
        col.addView(header(this, "Settings for this table"));
        col.addView(text(this, "Changes save at once and apply the next time you play. Anything you leave alone follows the app settings. Adjust the camera live from the game menu (View).", 14, MUTE, false));
        Settings.render(this, col, Settings.tableGroups(this), new Settings.TableValues(ini), false, "table");

        // reset
        LinearLayout danger = new LinearLayout(this);
        danger.setOrientation(LinearLayout.VERTICAL);
        if (roms != null && !roms.isEmpty()) danger.addView(button(this, "Reset this machine", false, new Runnable() { public void run() {
            Ui.confirm(TableActivity.this, "Reset this machine?", "Clears the machine's memory (its settings, credits and its own high-score table) and sets it up fresh the next time you play: straight into attract mode, volume 25. Your submitted scores are kept.", "Reset", new Runnable() { public void run() {
                boolean any = false;
                for (String r : roms) any |= MachineSetup.reset(TableActivity.this, r);
                toast(TableActivity.this, any ? "Machine reset. It's set up again when you press Play." : "Nothing to reset yet.");
            } });
        } }), fullWidth(this, 8));
        danger.addView(button(this, "Remove or delete this table…", false, new Runnable() { public void run() {
            TableActions.remove(TableActivity.this, table, new Runnable() { public void run() { finish(); } });
        } }), fullWidth(this, 8));
        danger.addView(button(this, "Reset camera only", false, new Runnable() { public void run() {
            confirm(TableActivity.this, "Reset camera?", "Removes saved camera changes for every view of this table, including ones saved from the in-game menu. Fixes a table that looks tilted, zoomed or off-center.", "Reset", new Runnable() { public void run() {
                ini.removePrefix("TableOverride", "ViewDT"); ini.removePrefix("TableOverride", "ViewCab"); ini.removePrefix("TableOverride", "ViewFSS");
                ini.save();
                Vpx.prefs(TableActivity.this).edit().remove("view:" + table.base).remove("viewOrig:" + table.base).apply();
                toast(TableActivity.this, "Camera reset"); render();
            } });
        } }), fullWidth(this, 20));
        danger.addView(button(this, "Reset all settings for this table", false, new Runnable() { public void run() {
            confirm(TableActivity.this, "Reset this table?", "Deletes " + table.base + ".ini, the DMD position and the color choice for this table. Your app settings are not touched.", "Reset", new Runnable() { public void run() {
                File f = ini.file();
                if (f != null) f.delete();
                ini.reload();
                DmdColors.setOverride(TableActivity.this, table.base, null);
                android.content.SharedPreferences.Editor e = Vpx.prefs(TableActivity.this).edit();
                for (String k : Vpx.prefs(TableActivity.this).getAll().keySet())
                    if (k.startsWith("dmdLay:" + table.base + ":") || k.equals("overlay:" + table.base) || k.equals("ovHidden:" + table.base)
                        || k.equals("view:" + table.base) || k.equals("viewOrig:" + table.base)) e.remove(k);
                e.apply();
                toast(TableActivity.this, "Table reset");
                render();
            } });
        } }), fullWidth(this, 8));
        col.addView(danger);
        col.addView(text(this, table.vpx.getAbsolutePath(), 12, FAINT, false), fullWidth(this, 16));
    }

    static String more(int n) { return n <= 0 ? "" : " (+" + n + " more)"; }

    /** A Ready-to-play row you can tap (backglass, color DMD, AltSound). */
    void extraRow(LinearLayout parent, String title, String detail, boolean on, final Runnable tap) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(android.view.Gravity.CENTER_VERTICAL);
        r.setPadding(0, px(this, 10), 0, px(this, 10));
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.addView(text(this, title, 16, INK, true));
        t.addView(text(this, detail, 13, on ? GOOD : MUTE, false));
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        r.addView(text(this, "Change ›", 14, ACCENT, true));
        r.setFocusable(true);
        r.setBackground(Ui.ripple(this));
        r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { tap.run(); } });
        parent.addView(r);
    }

    /** After a ROM was added or downloaded: check again and show the new state. */
    java.util.HashMap<String, RomCheck.Result> romResults = new java.util.HashMap<String, RomCheck.Result>();

    void recheckRom() {
        romResult = null;
        romChecking = false;
        checkRom(null);
    }

    void statusRow(LinearLayout parent, String title, String detail, int color) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, px(this, 10), 0, px(this, 10));
        r.addView(text(this, title, 16, color == BAD ? BAD : INK, true));
        TextView d = text(this, detail, 13, color == GOOD ? GOOD : MUTE, false);
        d.setTextIsSelectable(false);
        r.addView(d);
        parent.addView(r);
    }
}
