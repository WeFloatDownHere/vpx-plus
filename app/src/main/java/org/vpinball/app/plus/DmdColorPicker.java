package org.vpinball.app.plus;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The one DMD color chooser, used the same way in the library (DMD tab: the default for every table) and in the
 * game menu and table page (this table only).
 *
 * Choices are grouped by kind, each shown as a small DMD drawn in that style, so what you see is what you get:
 *  - Color pack: the table's own colorization (only when one is installed; then it is the default);
 *  - Solid: one color (realistic automatic choice, presets, your own mix, or a different one per table);
 *  - Two-tone: one color for the softer parts of the picture, another for the brightest;
 *  - Shaded: every brightness level its own color, for a hand-colored look;
 *  - Animated: rainbows, waves and gradients, some moving.
 */
public final class DmdColorPicker {
    private DmdColorPicker() {}

    static final int G_PACK = 0, G_SOLID = 1, G_TWO = 2, G_SHADED = 3, G_ANIM = 4, G_GRAD = 5, G_FULL = 6;
    static final String[] GROUP_NAMES = {"Color pack", "Solid", "Two-tone", "Shaded", "Animated", "Gradients", "Full color"};
    /** The order the groups are shown in. */
    static final int[] GROUP_ORDER = {G_PACK, G_SOLID, G_TWO, G_SHADED, G_GRAD, G_ANIM, G_FULL};
    static final String[] GROUP_ABOUT = {
        "The colors this table's color pack was made with, scene by scene.",
        "One color, like a real single-color DMD.",
        "Softer parts in one color, the brightest parts in another.",
        "Each brightness level gets its own color, for a hand-colored look.",
        "Colors that keep moving across the display (the preview above moves too).",
        "Still color gradients across or down the display.",
        "Made to look like a colorized DMD: dim parts deep blue, brighter parts green, yellow and white."};

    private static final int[] lastGroup = {-1, -1};

    /**
     * base: the table (null = the default for all tables). rom: the table's ROM ("" if none). changed runs after a
     * pick (rebuild / repaint).
     */
    public static View build(final Activity a, final String base, final String rom, final Runnable changed) {
        final boolean table = base != null;
        final boolean pack = table && DmdColors.hasPack(a, rom);
        final String cur = current(a, base, pack);
        final LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        final List<DmdView> animated = new ArrayList<DmdView>();

        int g = lastGroup[table ? 1 : 0];
        if (g < 0 || (g == G_PACK && !pack)) g = groupOf(cur);
        if (g == G_PACK && !pack) g = G_SOLID;
        final int group = g;

        // group selector
        Ui.Flow seg = new Ui.Flow(a);
        for (int oi = pack ? 0 : 1; oi < GROUP_ORDER.length; oi++) {
            final int i = GROUP_ORDER[oi], k = i;
            boolean holdsCurrent = groupOf(cur) == i;
            seg.addView(Ui.chip(a, GROUP_NAMES[i] + (holdsCurrent ? " ●" : ""), group == i, new Runnable() { public void run() {
                lastGroup[table ? 1 : 0] = k;
                changed.run();
            } }));
        }
        col.addView(seg);
        col.addView(Ui.text(a, GROUP_ABOUT[group], 12, Ui.MUTE, false), Ui.fullWidth(a, 6));

        Ui.Flow tiles = new Ui.Flow(a);
        final Picker pick = new Picker() { public void pick(String choice) {
            set(a, base, rom, choice);
            changed.run();
        } };
        switch (group) {
            case G_PACK:
                tiles.addView(textTile(a, "Table's color pack", "As its author colored it", cur.equals("pack"), "pack", pick));
                break;
            case G_SOLID:
                if (table) {
                    DmdColors.Look d = DmdColors.resolve(a, null, rom);
                    tiles.addView(tile(a, "My default: " + d.label, d, cur.equals("default"), "default", pick, animated));
                } else {
                    tiles.addView(tile(a, "Realistic (automatic)", DmdColors.resolve(a, null, rom), cur.equals("auto"), "auto", pick, animated));
                    tiles.addView(textTile(a, "Different per table", "Each table gets a color", cur.equals("rotate"), "rotate", pick));
                }
                for (String[] p : DmdColors.PRESETS) tiles.addView(tile(a, p[1], lookOf(a, "preset:" + p[0]), cur.equals("preset:" + p[0]), "preset:" + p[0], pick, animated));
                int cc = cur.startsWith("custom:") ? parse(cur.substring(7)) : DmdColors.custom(a);
                tiles.addView(tile(a, "Your own color", lookOf(a, "custom:" + hex(cc)), cur.startsWith("custom:"), "custom:" + hex(cc), pick, animated));
                break;
            case G_TWO:
                for (String[] t : DmdColors.TWOTONE) tiles.addView(tile(a, t[1], lookOf(a, "palette:" + t[0]), cur.equals("palette:" + t[0]), "palette:" + t[0], pick, animated));
                break;
            case G_SHADED:
                if (!table) tiles.addView(textTile(a, "Random per table", "A different palette for each table", cur.equals("palette:auto"), "palette:auto", pick));
                for (String[] p : DmdColors.PALETTES) tiles.addView(tile(a, p[1], lookOf(a, "palette:" + p[0]), cur.equals("palette:" + p[0]), "palette:" + p[0], pick, animated));
                break;
            default:
                for (String[] e : DmdColors.EFFECTS) {
                    if (effectGroup(e) != group) continue;
                    tiles.addView(tile(a, e[1] + (group == G_FULL && "1".equals(e[3]) ? "  (moves)" : ""), lookOf(a, "palette:" + e[0]), cur.equals("palette:" + e[0]), "palette:" + e[0], pick, animated));
                }
        }
        col.addView(tiles, Ui.fullWidth(a, 4));

        // extra settings for the chosen style
        if (cur.startsWith("custom:") && group == G_SOLID) {
            col.addView(DmdPanel.rgbCard(a, parse(cur.substring(7)), new DmdPanel.ColorPick() { public void pick(int c) {
                if (!table) Vpx.prefs(a).edit().putInt("dmdCustom", c).apply();
                set(a, base, rom, "custom:" + hex(c));
                changed.run();
            } }), Ui.fullWidth(a, 10));
        }
        if (!table && cur.equals("rotate") && group == G_SOLID) {
            final SharedPreferences p = Vpx.prefs(a);
            col.addView(Ui.text(a, "Colors to pick from (tap to add or remove):", 13, Ui.MUTE, false), Ui.fullWidth(a, 10));
            final Set<String> set = DmdColors.rotateSet(a);
            col.addView(DmdPanel.swatches(a, set.toArray(new String[0]), new DmdPanel.SwatchPick() { public void pick(String id) {
                if (set.contains(id)) { if (set.size() > 1) set.remove(id); } else set.add(id);
                p.edit().putStringSet("dmdRotate", set).apply();
                changed.run();
            } }), Ui.fullWidth(a, 6));
            col.addView(DmdPanel.switchRow(a, "New color every game", "Otherwise each table keeps its color.", DmdColors.rotateEachLaunch(a), new DmdPanel.Toggle() {
                public void set(boolean on) { p.edit().putBoolean("dmdRotateLaunch", on).apply(); changed.run(); }
            }));
        }
        if (pack && !cur.equals("pack"))
            col.addView(Ui.text(a, "This table has a color pack; your choice is used instead of it. Pick Color pack to go back.", 12, Ui.FAINT, false), Ui.fullWidth(a, 8));

        // moving tiles keep moving while shown
        if (!animated.isEmpty()) {
            col.post(new Runnable() { public void run() {
                if (!col.isAttachedToWindow()) return;
                long t = SystemClock.uptimeMillis();
                for (DmdView v : animated) {
                    DmdColors.Look l = (DmdColors.Look) v.getTag();
                    v.showLook(l, 55, 0, t);
                }
                col.postDelayed(this, 80);
            } });
        }
        return col;
    }

    interface Picker { void pick(String choice); }

    /** The current choice, as a choice string. */
    static String current(Activity a, String base, boolean pack) {
        if (base != null) {
            String ov = DmdColors.override(a, base);
            if (ov == null) return pack ? "pack" : "default";
            return ov;
        }
        switch (DmdColors.mode(a)) {
            case DmdColors.MODE_PRESET: {
                String id = DmdColors.preset(a);
                return "custom".equals(id) ? "custom:" + hex(DmdColors.custom(a)) : "preset:" + id;
            }
            case DmdColors.MODE_ROTATE: return "rotate";
            case DmdColors.MODE_SHADES: return "palette:" + DmdColors.palette(a);
            default: return "auto";
        }
    }

    static int effectGroup(String[] e) {
        if (DmdColors.isFullColorDmd(e)) return G_FULL;
        return "1".equals(e[3]) ? G_ANIM : G_GRAD;
    }

    static int groupOf(String choice) {
        if (choice.equals("pack")) return G_PACK;
        if (choice.startsWith("palette:")) {
            String id = choice.substring(8);
            if (DmdColors.twoToneById(id) != null) return G_TWO;
            if (DmdColors.effectById(id) != null) return effectGroup(DmdColors.effectById(id));
            return G_SHADED;
        }
        return G_SOLID;
    }

    /** Saves a choice: for a table as its own setting, else as the default for all tables. */
    static void set(Activity a, String base, String rom, String choice) {
        if (base != null) {
            if (choice.equals("pack")) DmdColors.setOverride(a, base, null);
            else if (choice.equals("default")) DmdColors.setOverride(a, base, DmdColors.hasPack(a, rom) ? "default" : null);
            else DmdColors.setOverride(a, base, choice);
            return;
        }
        SharedPreferences.Editor e = Vpx.prefs(a).edit();
        if (choice.equals("auto")) e.putInt("dmdMode", DmdColors.MODE_AUTO);
        else if (choice.equals("rotate")) e.putInt("dmdMode", DmdColors.MODE_ROTATE);
        else if (choice.startsWith("preset:")) e.putInt("dmdMode", DmdColors.MODE_PRESET).putString("dmdPreset", choice.substring(7));
        else if (choice.startsWith("custom:")) e.putInt("dmdMode", DmdColors.MODE_PRESET).putString("dmdPreset", "custom").putInt("dmdCustom", parse(choice.substring(7)));
        else if (choice.startsWith("palette:")) e.putInt("dmdMode", DmdColors.MODE_SHADES).putString("dmdPalette", choice.substring(8));
        e.apply();
    }

    static DmdColors.Look lookOf(Activity a, String choice) {
        DmdColors.Look l = new DmdColors.Look();
        if (choice.startsWith("preset:")) { l.color = DmdColors.presetColor(choice.substring(7)); l.label = DmdColors.presetName(choice.substring(7)); }
        else if (choice.startsWith("custom:")) { l.color = parse(choice.substring(7)); l.label = "Custom"; }
        else if (choice.startsWith("palette:")) DmdColors.applyFullColour(l, choice.substring(8), "");
        return l;
    }

    static int parse(String hex) {
        try { return Color.parseColor(hex) | 0xFF000000; } catch (Exception e) { return DmdColors.DEFAULT_COLOR; }
    }

    static String hex(int c) { return String.format("#%06X", c & 0xFFFFFF); }

    /** A choice drawn as a small DMD in that style, with its name. */
    static View tile(Activity a, String name, DmdColors.Look l, boolean on, final String choice, final Picker pick, List<DmdView> animated) {
        LinearLayout t = frame(a, on);
        DmdView v = new DmdView(a);
        v.setDots(DmdView.DOTS_ROUND);
        v.setTag(l);
        v.showLook(l, 55, 0, 0);
        if (l.animated()) animated.add(v);
        t.addView(v, new LinearLayout.LayoutParams(Ui.px(a, 132), Ui.px(a, 33)));
        TextView n = Ui.text(a, name, 12, on ? Ui.INK : Ui.MUTE, on);
        n.setMaxWidth(Ui.px(a, 132));
        n.setSingleLine(true);
        n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.addView(n, Ui.fullWidth(a, 4));
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { pick.pick(choice); } });
        t.setContentDescription(name);
        return t;
    }

    static View textTile(Activity a, String name, String sub, boolean on, final String choice, final Picker pick) {
        LinearLayout t = frame(a, on);
        TextView n = Ui.text(a, name, 13, on ? Ui.INK : Ui.MUTE, true);
        n.setGravity(Gravity.CENTER_VERTICAL);
        t.addView(n, new LinearLayout.LayoutParams(Ui.px(a, 132), Ui.px(a, 33)));
        TextView s = Ui.text(a, sub, 11, Ui.FAINT, false);
        s.setMaxWidth(Ui.px(a, 132));
        s.setSingleLine(true);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.addView(s, Ui.fullWidth(a, 4));
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { pick.pick(choice); } });
        t.setContentDescription(name);
        return t;
    }

    static LinearLayout frame(Activity a, boolean on) {
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(Ui.px(a, 8), Ui.px(a, 8), Ui.px(a, 8), Ui.px(a, 6));
        t.setBackground(Ui.round(on ? Ui.withAlpha(Ui.ACCENT, 30) : 0xFF0A0806, on ? Ui.ACCENT : Ui.EDGE, Ui.px(a, 12), Ui.px(a, on ? 2 : 1)));
        ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        t.setLayoutParams(lp);
        return t;
    }
}
