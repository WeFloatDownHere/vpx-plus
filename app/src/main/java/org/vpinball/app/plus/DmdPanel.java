package org.vpinball.app.plus;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.vpinball.app.plus.Ui.*;

/** The DMD tab, and the DMD card on each table's page. */
public final class DmdPanel {

    public static boolean overlayGlobal(android.content.Context c) { return Vpx.prefs(c).getBoolean("overlay", true); }
    public static Boolean overlayTable(android.content.Context c, String base) {
        android.content.SharedPreferences p = Vpx.prefs(c);
        return p.contains("overlay:" + base) ? p.getBoolean("overlay:" + base, true) : null;
    }
    public static boolean overlayFor(android.content.Context c, String base) {
        Boolean t = overlayTable(c, base);
        return t != null ? t : overlayGlobal(c);
    }

    public static View build(final Activity a, final LinearLayout reuse) {
        final LinearLayout col = reuse != null ? reuse : new LinearLayout(a);
        col.removeAllViews();
        col.setOrientation(LinearLayout.VERTICAL);
        final Runnable again = new Runnable() { public void run() { build(a, col); } };
        final SharedPreferences p = Vpx.prefs(a);
        final int mode = DmdColors.mode(a);

        col.addView(title(a, "DMD"));
        col.addView(text(a, "How the score display looks. Drag it around and resize it with your finger while playing.", 15, MUTE, false));

        // live preview
        final DmdColors.Look look = previewLook(a);
        final int unlit = p.getInt("dmdUnlit", 60);
        final int variant = p.getInt("dmdSample", 0);
        LinearLayout frame = card(a);
        frame.setPadding(px(a, 10), px(a, 10), px(a, 10), px(a, 10));
        frame.setBackground(round(0xFF060403, EDGE, px(a, 14), px(a, 1)));
        final DmdView pv = new DmdView(a) {
            @Override protected void onMeasure(int ws, int hs) {
                int w = MeasureSpec.getSize(ws);
                setMeasuredDimension(w, w / 4);
            }
        };
        pv.setDots(p.getInt("dmdDots", DmdView.DOTS_ROUND));
        pv.showLook(look, unlit, variant, 0);
        if (look.animated()) {
            pv.post(new Runnable() { public void run() {
                if (!pv.isAttachedToWindow()) return;
                pv.showLook(look, unlit, variant, SystemClock.uptimeMillis());
                pv.postDelayed(this, 50);
            } });
        }
        frame.addView(pv);
        col.addView(frame, fullWidth(a, 14));
        LinearLayout under = new LinearLayout(a);
        under.setGravity(Gravity.CENTER_VERTICAL);
        under.addView(text(a, look.label, 13, FAINT, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        String[] sn = {"Score", "Jackpot", "Shades"};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            TextView c = chip(a, sn[i], variant == i, new Runnable() { public void run() { p.edit().putInt("dmdSample", k).apply(); again.run(); } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = px(a, 6);
            under.addView(c, lp);
        }
        col.addView(under, fullWidth(a, 8));

        // colour style
        col.addView(header(a, "Colour style"));
        LinearLayout modes = card(a);
        int[] ids = {DmdColors.MODE_AUTO, DmdColors.MODE_PRESET, DmdColors.MODE_ROTATE, DmdColors.MODE_SHADES};
        String[] names = {"Realistic", "One colour", "A different colour per table", "Full colour"};
        String[] notes = {
            "Matches the real machine: orange plasma for most 1990s games, amber LED for newer Stern, blue-green for Gottlieb System 80B.",
            "Pick any colour, or mix your own.",
            "Pick a few colours. Each table gets one of them automatically.",
            "Every brightness level, or every part of the display, gets its own colour. Some effects move."};
        for (int i = 0; i < ids.length; i++) {
            if (i > 0) modes.addView(divider(a));
            final int m = ids[i];
            modes.addView(radioRow(a, names[i], notes[i], mode == m, new Runnable() { public void run() { DmdColors.setMode(a, m); again.run(); } }));
        }
        col.addView(modes);

        if (mode == DmdColors.MODE_PRESET) {
            final String cur = DmdColors.preset(a);
            col.addView(header(a, "Colour"));
            Ui.Flow f = swatches(a, new String[]{cur}, new SwatchPick() {
                public void pick(String id) { p.edit().putString("dmdPreset", id).putInt("dmdMode", DmdColors.MODE_PRESET).apply(); again.run(); }
            });
            f.addView(colourChip(a, "Custom", DmdColors.custom(a), "custom".equals(cur), new Runnable() { public void run() {
                p.edit().putString("dmdPreset", "custom").apply(); again.run();
            } }));
            col.addView(f);
            if ("custom".equals(cur)) {
                col.addView(rgbCard(a, DmdColors.custom(a), new ColorPick() {
                    public void pick(int c) { p.edit().putInt("dmdCustom", c).apply(); again.run(); }
                }), fullWidth(a, 10));
            }
        } else if (mode == DmdColors.MODE_ROTATE) {
            col.addView(header(a, "Colours to use"));
            col.addView(text(a, "Tap to add or remove.", 13, MUTE, false));
            final Set<String> set = DmdColors.rotateSet(a);
            col.addView(swatches(a, set.toArray(new String[0]), new SwatchPick() {
                public void pick(String id) {
                    if (set.contains(id)) { if (set.size() > 1) set.remove(id); } else set.add(id);
                    p.edit().putStringSet("dmdRotate", set).apply(); again.run();
                }
            }), fullWidth(a, 8));
            LinearLayout c = card(a);
            c.addView(switchRow(a, "New colour every game", "Otherwise each table keeps its colour.", DmdColors.rotateEachLaunch(a), new Toggle() {
                public void set(boolean on) { p.edit().putBoolean("dmdRotateLaunch", on).apply(); again.run(); }
            }));
            col.addView(c, fullWidth(a, 10));
        } else if (mode == DmdColors.MODE_SHADES) {
            String sel = DmdColors.palette(a);
            SwatchPick pick = new SwatchPick() { public void pick(String id) { p.edit().putString("dmdPalette", id).apply(); again.run(); } };
            col.addView(fullColourList(a, sel, true, pick));
        }

        // movable DMD
        col.addView(header(a, "Movable DMD"));
        LinearLayout g = card(a);
        g.addView(switchRow(a, "Show the movable DMD", "Tap it in game for options. Drag to move, drag a corner to resize.", overlayGlobal(a), new Toggle() {
            public void set(boolean on) { p.edit().putBoolean("overlay", on).apply(); again.run(); }
        }));
        g.addView(divider(a));
        LinearLayout dots = new LinearLayout(a);
        dots.setOrientation(LinearLayout.VERTICAL);
        dots.setPadding(0, px(a, 10), 0, px(a, 10));
        dots.addView(text(a, "Dot style", 16, INK, false));
        Ui.Flow df = new Ui.Flow(a);
        String[] dn = {"Round", "Square", "Smooth"};
        int cur = p.getInt("dmdDots", 0);
        for (int i = 0; i < 3; i++) {
            final int k = i;
            df.addView(chip(a, dn[i], cur == i, new Runnable() { public void run() { p.edit().putInt("dmdDots", k).apply(); again.run(); } }));
        }
        dots.addView(df, fullWidth(a, 8));
        g.addView(dots);
        g.addView(divider(a));
        g.addView(sliderRow(a, "Unlit dots", "How visible the dark dots are, like real glass.", unlit, 0, 100, new IntPick() {
            public void pick(int v) { p.edit().putInt("dmdUnlit", v).apply(); again.run(); }
        }));
        g.addView(divider(a));
        g.addView(switchRow(a, "See-through background", "Lets the table show between the dots.", p.getBoolean("dmdSeeThrough", false), new Toggle() {
            public void set(boolean on) { p.edit().putBoolean("dmdSeeThrough", on).apply(); }
        }));
        g.addView(divider(a));
        TextView resetPos = text(a, "Reset every saved DMD position", 15, CHANGED, true);
        resetPos.setMinHeight(px(a, 48));
        resetPos.setGravity(Gravity.CENTER_VERTICAL);
        resetPos.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            SharedPreferences.Editor e = p.edit();
            for (String k : p.getAll().keySet()) if (k.startsWith("dmdLay:")) e.remove(k);
            e.apply();
            toast(a, "DMD positions reset");
        } });
        g.addView(resetPos);
        col.addView(g);

        // per-ROM overview, folded
        final LinearLayout roms = card(a);
        roms.setVisibility(View.GONE);
        final TextView show = text(a, "See the colour each ROM gets  ▾", 15, ACCENT, true);
        show.setMinHeight(px(a, 48));
        show.setGravity(Gravity.CENTER_VERTICAL);
        show.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            if (roms.getVisibility() == View.VISIBLE) { roms.setVisibility(View.GONE); show.setText("See the colour each ROM gets  ▾"); return; }
            roms.setVisibility(View.VISIBLE);
            show.setText("Hide ROM colours  ▴");
            roms.removeAllViews();
            roms.addView(text(a, "Loading…", 14, MUTE, false));
            new Thread(new Runnable() { public void run() {
                final List<String> list = DmdColors.installedRoms(a);
                col.post(new Runnable() { public void run() { fillRoms(a, roms, list); } });
            } }).start();
        } });
        col.addView(show, fullWidth(a, 12));
        col.addView(roms);
        return col;
    }

    static DmdColors.Look previewLook(Activity a) {
        int mode = DmdColors.mode(a);
        DmdColors.Look l = DmdColors.resolve(a, null, mode == DmdColors.MODE_ROTATE || mode == DmdColors.MODE_SHADES ? "afm_113b" : "");
        if (l.engineDefault) l.color = DmdColors.DEFAULT_COLOR;
        return l;
    }

    static void fillRoms(Activity a, LinearLayout card, List<String> list) {
        card.removeAllViews();
        if (list.isEmpty()) {
            card.addView(text(a, "No ROMs yet. They go in tables/pinmame/roms, or the app puts them there when you add a table.", 14, MUTE, false));
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) card.addView(divider(a));
            String rom = list.get(i);
            DmdColors.Look l = DmdColors.resolve(a, null, rom);
            String[] m = Meta.lookupRom(a, rom);
            LinearLayout r = new LinearLayout(a);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, px(a, 8), 0, px(a, 8));
            r.addView(swatchView(a, l), new LinearLayout.LayoutParams(px(a, 34), px(a, 22)));
            LinearLayout t = new LinearLayout(a);
            t.setOrientation(LinearLayout.VERTICAL);
            t.setPadding(px(a, 12), 0, 0, 0);
            t.addView(text(a, rom, 15, INK, true));
            t.addView(text(a, (m != null ? m[3] + " · " + m[0] + " " + m[1] + " · " : "") + l.label, 13, MUTE, false));
            r.addView(t);
            card.addView(r);
        }
    }

    static View swatchView(Activity a, DmdColors.Look l) {
        View v = new View(a);
        String[] arr = l.effect != null ? l.effect : l.palette;
        int from = l.effect != null ? 4 : 2;
        if (arr != null) {
            int[] cs = new int[arr.length - from];
            for (int i = 0; i < cs.length; i++) cs[i] = Color.parseColor(arr[from + i]);
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, cs);
            g.setCornerRadius(px(a, 6));
            v.setBackground(g);
        } else v.setBackground(round(l.engineDefault ? DmdColors.DEFAULT_COLOR : l.color, 0, px(a, 6), 0));
        return v;
    }

    // ------------------------------------------------------------------ per-table card (TableActivity)
    public static View tableCard(final Activity a, final String base, final String rom, final Runnable changed) {
        LinearLayout c = card(a);
        DmdColors.Look l = DmdColors.resolve(a, base, rom);
        final String ov = DmdColors.override(a, base);
        LinearLayout top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(0, px(a, 10), 0, px(a, 6));
        top.addView(swatchView(a, l), new LinearLayout.LayoutParams(px(a, 44), px(a, 26)));
        LinearLayout tt = new LinearLayout(a);
        tt.setOrientation(LinearLayout.VERTICAL);
        tt.setPadding(px(a, 12), 0, 0, 0);
        tt.addView(text(a, l.label, 15, INK, true));
        tt.addView(text(a, ov == null ? "From the DMD tab" : "Chosen for this table", 13, MUTE, false));
        top.addView(tt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (ov != null) {
            TextView reset = text(a, "Reset", 13, CHANGED, true);
            reset.setPadding(px(a, 12), px(a, 10), px(a, 4), px(a, 10));
            reset.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { DmdColors.setOverride(a, base, null); changed.run(); } });
            top.addView(reset);
        }
        c.addView(top);
        final LinearLayout choices = new LinearLayout(a);
        choices.setOrientation(LinearLayout.VERTICAL);
        choices.setVisibility(View.GONE);
        final TextView open = text(a, "Choose a colour for this table  ▾", 15, ACCENT, true);
        open.setMinHeight(px(a, 44));
        open.setGravity(Gravity.CENTER_VERTICAL);
        open.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            boolean show = choices.getVisibility() != View.VISIBLE;
            choices.setVisibility(show ? View.VISIBLE : View.GONE);
            open.setText(show ? "Hide colours  ▴" : "Choose a colour for this table  ▾");
        } });
        c.addView(open);
        Ui.Flow f = new Ui.Flow(a);
        for (final String[] p : DmdColors.PRESETS)
            f.addView(colourChip(a, p[1], Color.parseColor(p[2]), ("preset:" + p[0]).equals(ov), new Runnable() { public void run() { DmdColors.setOverride(a, base, "preset:" + p[0]); changed.run(); } }));
        choices.addView(f);
        choices.addView(fullColourList(a, ov != null && ov.startsWith("palette:") ? ov.substring(8) : "", false, new SwatchPick() {
            public void pick(String id) { DmdColors.setOverride(a, base, "palette:" + id); changed.run(); }
        }));
        c.addView(choices);
        c.addView(divider(a), fullWidth(a, 8));
        Boolean tOv = overlayTable(a, base);
        boolean on = tOv != null ? tOv : overlayGlobal(a);
        c.addView(switchRow(a, "Movable DMD", tOv == null ? "Following the DMD tab" : "Set for this table", on, new Toggle() {
            public void set(boolean v) { Vpx.prefs(a).edit().putBoolean("overlay:" + base, v).apply(); changed.run(); }
        }));
        return c;
    }

    // ------------------------------------------------------------------ widgets
    interface SwatchPick { void pick(String id); }
    interface ColorPick { void pick(int c); }
    interface IntPick { void pick(int v); }
    interface Toggle { void set(boolean on); }

    /** Effects first, then shaded palettes, each drawn as a gradient bar. */
    static View fullColourList(Activity a, String selected, boolean withAuto, final SwatchPick pick) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        if (withAuto) {
            col.addView(header(a, "Full colour"));
            col.addView(paletteRow(a, new String[]{"auto", "Surprise me: a different one per table", "#FF2A2A", "#FFF02A", "#38FF5C", "#2AC8FF", "#FF2AD4"}, 2, "auto".equals(selected), null, pick), fullWidth(a, 8));
        }
        TextView h1 = text(a, "Effects", 15, MUTE, true);
        h1.setPadding(px(a, 4), px(a, 14), 0, px(a, 2));
        col.addView(h1);
        for (String[] e : DmdColors.EFFECTS)
            col.addView(paletteRow(a, e, 4, e[0].equals(selected), "1".equals(e[3]) ? "Moves" : null, pick), fullWidth(a, 8));
        TextView h2 = text(a, "Shaded palettes", 15, MUTE, true);
        h2.setPadding(px(a, 4), px(a, 14), 0, px(a, 2));
        col.addView(h2);
        for (String[] p : DmdColors.PALETTES) col.addView(paletteRow(a, p, 2, p[0].equals(selected), null, pick), fullWidth(a, 8));
        return col;
    }

    static View paletteRow(Activity a, final String[] p, int from, boolean on, String tag, final SwatchPick pick) {
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(a, 12), px(a, 10), px(a, 12), px(a, 10));
        r.setBackground(round(SURFACE, on ? ACCENT : EDGE, px(a, 12), px(a, on ? 2 : 1)));
        View sw = new View(a);
        int[] cs = new int[p.length - from];
        for (int i = 0; i < cs.length; i++) cs[i] = Color.parseColor(p[from + i]);
        GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, cs);
        gd.setCornerRadius(px(a, 6));
        sw.setBackground(gd);
        r.addView(sw, new LinearLayout.LayoutParams(px(a, 90), px(a, 24)));
        TextView t = text(a, p[1], 15, INK, on);
        t.setPadding(px(a, 14), 0, 0, 0);
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (tag != null) r.addView(text(a, tag, 12, FAINT, false));
        r.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { pick.pick(p[0]); } });
        r.setContentDescription(p[1] + (on ? ", selected" : ""));
        return r;
    }

    static View radioRow(Activity a, String title, String note, boolean on, final Runnable r) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, px(a, 12), 0, px(a, 12));
        View dot = new View(a);
        dot.setBackground(on ? round(ACCENT, ACCENT, px(a, 11), px(a, 2)) : round(0, FAINT, px(a, 11), px(a, 2)));
        row.addView(dot, new LinearLayout.LayoutParams(px(a, 22), px(a, 22)));
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(px(a, 14), 0, 0, 0);
        t.addView(text(a, title, 16, INK, on));
        if (on) t.addView(text(a, note, 13, MUTE, false));
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        row.setContentDescription(title + (on ? ", selected" : ""));
        return row;
    }

    static Ui.Flow swatches(Activity a, String[] selected, final SwatchPick pick) {
        Ui.Flow f = new Ui.Flow(a);
        java.util.HashSet<String> sel = new java.util.HashSet<String>(java.util.Arrays.asList(selected));
        for (final String[] p : DmdColors.PRESETS)
            f.addView(colourChip(a, p[1], Color.parseColor(p[2]), sel.contains(p[0]), new Runnable() { public void run() { pick.pick(p[0]); } }));
        return f;
    }

    static TextView colourChip(Activity a, String name, int color, boolean on, final Runnable r) {
        TextView t = text(a, "●  " + name, 14, INK, on);
        android.text.SpannableString s = new android.text.SpannableString("●  " + name);
        s.setSpan(new android.text.style.ForegroundColorSpan(color | 0xFF000000), 0, 1, 0);
        t.setText(s);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setMinHeight(px(a, 40));
        t.setPadding(px(a, 12), 0, px(a, 14), 0);
        t.setBackground(round(on ? alpha(color, 0x33) : SURFACE2, on ? (color | 0xFF000000) : EDGE, px(a, 20), px(a, on ? 2 : 1)));
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return t;
    }

    static View rgbCard(Activity a, final int start, final ColorPick pick) {
        LinearLayout c = card(a);
        final int[] v = {Color.red(start), Color.green(start), Color.blue(start)};
        String[] n = {"Red", "Green", "Blue"};
        int[] tint = {0xFFFF4A3A, 0xFF4ADB6A, 0xFF4A8BFF};
        final View sw = new View(a);
        sw.setBackground(round(start | 0xFF000000, 0, px(a, 8), 0));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(a, 28));
        slp.topMargin = px(a, 8);
        c.addView(sw, slp);
        for (int i = 0; i < 3; i++) {
            final int k = i;
            LinearLayout r = new LinearLayout(a);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(px(a, 48));
            r.addView(text(a, n[i], 15, INK, true), new LinearLayout.LayoutParams(px(a, 64), ViewGroup.LayoutParams.WRAP_CONTENT));
            SeekBar sb = new SeekBar(a);
            sb.setMax(255);
            sb.setProgress(v[i]);
            sb.setProgressTintList(ColorStateList.valueOf(tint[i]));
            sb.setThumbTintList(ColorStateList.valueOf(INK));
            sb.setContentDescription(n[i]);
            final TextView val = text(a, String.valueOf(v[i]), 15, INK, false);
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar s, int p, boolean u) {
                    v[k] = p; val.setText(String.valueOf(p));
                    sw.setBackground(round(Color.rgb(v[0], v[1], v[2]), 0, px(s.getContext(), 8), 0));
                }
                public void onStartTrackingTouch(SeekBar s) {}
                public void onStopTrackingTouch(SeekBar s) { pick.pick(Color.rgb(v[0], v[1], v[2])); }
            });
            r.addView(sb, new LinearLayout.LayoutParams(0, px(a, 44), 1));
            r.addView(val, new LinearLayout.LayoutParams(px(a, 40), ViewGroup.LayoutParams.WRAP_CONTENT));
            c.addView(r);
        }
        return c;
    }

    static View switchRow(Activity a, String title, String note, boolean on, final Toggle t) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, px(a, 10), 0, px(a, 10));
        LinearLayout tx = new LinearLayout(a);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(text(a, title, 16, INK, false));
        if (note != null) tx.addView(text(a, note, 13, MUTE, false));
        row.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final android.widget.Switch sw = new android.widget.Switch(a);
        sw.setChecked(on);
        sw.setThumbTintList(ColorStateList.valueOf(on ? ACCENT : 0xFFCFC4B8));
        sw.setTrackTintList(ColorStateList.valueOf(on ? 0x88FF7A3D : 0x55FFFFFF));
        sw.setContentDescription(title);
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton b, boolean v) {
                sw.setThumbTintList(ColorStateList.valueOf(v ? ACCENT : 0xFFCFC4B8));
                sw.setTrackTintList(ColorStateList.valueOf(v ? 0x88FF7A3D : 0x55FFFFFF));
                t.set(v);
            }
        });
        row.addView(sw);
        row.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { sw.toggle(); } });
        return row;
    }

    static View sliderRow(Activity a, String title, String note, int value, int min, int max, final IntPick pick) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, px(a, 10), 0, px(a, 10));
        LinearLayout top = new LinearLayout(a);
        LinearLayout tx = new LinearLayout(a);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(text(a, title, 16, INK, false));
        if (note != null) tx.addView(text(a, note, 13, MUTE, false));
        top.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final TextView val = text(a, value + "%", 15, INK, true);
        top.addView(val);
        row.addView(top);
        final int mn = min;
        SeekBar sb = new SeekBar(a);
        sb.setMax(max - min);
        sb.setProgress(value - min);
        sb.setProgressTintList(ColorStateList.valueOf(ACCENT));
        sb.setThumbTintList(ColorStateList.valueOf(INK));
        sb.setContentDescription(title);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) { val.setText((p + mn) + "%"); }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) { pick.pick(s.getProgress() + mn); }
        });
        row.addView(sb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(a, 44)));
        return row;
    }
}
