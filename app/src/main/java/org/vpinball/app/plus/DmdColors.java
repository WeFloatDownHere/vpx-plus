package org.vpinball.app.plus;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * DMD colours.
 *  - The engine colours a mono PinMAME DMD from pinmame/ini/<rom>.ini ([settings] dmd_red/green/blue).
 *  - The movable DMD paints frames itself, so it can also do shaded palettes and full-colour effects.
 */
public final class DmdColors {
    // Modes shown to the user. (MODE_DEFAULT and MODE_CUSTOM stay for older saved settings.)
    public static final int MODE_DEFAULT = 0, MODE_AUTO = 1, MODE_PRESET = 2, MODE_CUSTOM = 3, MODE_ROTATE = 4, MODE_SHADES = 5;

    public static final int DEFAULT_COLOR = 0xFFFF5820; // 255/88/32, the engine default

    /** id, name, colour */
    public static final String[][] PRESETS = {
        {"plasma", "Orange plasma", "#FF5820"}, {"led", "Amber LED", "#FF4600"}, {"amber", "Warm amber", "#FFA020"},
        {"gold", "Gold", "#FFC83C"}, {"yellow", "Yellow", "#FFE823"}, {"lime", "Lime", "#B6FF2E"},
        {"green", "Green", "#15FF23"}, {"phos", "Phosphor green", "#3DFF6E"}, {"mint", "Mint", "#5CFFC0"},
        {"vfdg", "Green VFD", "#48FFBE"}, {"teal", "Teal", "#00E0C8"}, {"cyan", "Cyan", "#2AF0FF"},
        {"vfdb", "Blue VFD", "#3FEFFF"}, {"ice", "Ice blue", "#4FA3FF"}, {"blue", "Blue", "#2E6BFF"},
        {"indigo", "Indigo", "#6A4BFF"}, {"purple", "Ultraviolet", "#B347FF"}, {"magenta", "Magenta", "#FF2EE6"},
        {"pink", "Hot pink", "#FF3FA4"}, {"rose", "Rose", "#FF6F91"}, {"red", "Red LED", "#FF2315"},
        {"crimson", "Crimson", "#E0102F"}, {"warmwhite", "Warm white", "#FFE6C8"}, {"white", "Cool white", "#F2F2FF"},
    };

    /** Shaded palettes: id, name, 4 stops from dim to bright. Each brightness level gets its own colour. */
    public static final String[][] PALETTES = {
        {"realplasma", "Real plasma", "#1E0803", "#8A2A0A", "#FF5820", "#FFC9A6"},
        {"fire", "Fire", "#3A0500", "#B51A00", "#FF6A00", "#FFE14D"},
        {"lava", "Lava", "#200000", "#8F0A00", "#FF3D00", "#FFD000"},
        {"sunset", "Sunset", "#2A0033", "#B3135C", "#FF7A2E", "#FFE38A"},
        {"neon", "Neon", "#20003A", "#7A00FF", "#FF2BD6", "#FFF0FF"},
        {"vapor", "Vaporwave", "#1A0640", "#6B2CFF", "#00D8FF", "#FF9CF0"},
        {"ocean", "Ocean", "#001A33", "#0057B8", "#00B3FF", "#C8F7FF"},
        {"aurora", "Aurora", "#00140F", "#007A5E", "#3DFFB0", "#D6A6FF"},
        {"toxic", "Toxic", "#062000", "#1F8F00", "#8BFF00", "#F4FFB0"},
        {"matrix", "Matrix", "#001000", "#006B12", "#14E33C", "#C8FFD0"},
        {"ice", "Ice", "#000F1F", "#1B5E9E", "#7FD4FF", "#FFFFFF"},
        {"gold", "Gold", "#1F1200", "#8A5A00", "#FFB300", "#FFF4C2"},
        {"candy", "Candy", "#0A2A3A", "#00C2C7", "#FF4FA0", "#FFF6A8"},
        {"sakura", "Sakura", "#2A0A14", "#B23A6A", "#FF8FB8", "#FFF0F5"},
        {"galaxy", "Galaxy", "#08001A", "#3A1C8F", "#B04CFF", "#9CF6FF"},
        {"crt", "Retro amber CRT", "#140800", "#6E3A00", "#FFB000", "#FFF0C0"},
    };

    /** Two-tone: id, name, dim colour, bright colour. Soft parts of the picture take one, bright parts the other. */
    public static final String[][] TWOTONE = {
        {"tt-orange-blue", "Orange & blue", "#FF5820", "#3FC8FF"},
        {"tt-red-yellow", "Red & yellow", "#E0102F", "#FFE823"},
        {"tt-blue-white", "Blue & white", "#2E6BFF", "#F2F2FF"},
        {"tt-green-gold", "Green & gold", "#15C823", "#FFC83C"},
        {"tt-purple-pink", "Purple & pink", "#6A4BFF", "#FF3FA4"},
        {"tt-teal-amber", "Teal & amber", "#00B8A6", "#FFA020"},
        {"tt-red-white", "Red & white", "#E0102F", "#FFE6C8"},
        {"tt-cyan-magenta", "Cyan & magenta", "#2AF0FF", "#FF2EE6"},
    };

    public static String[] twoToneById(String id) {
        for (String[] t : TWOTONE) if (t[0].equals(id)) return t;
        return null;
    }

    /** True when the ROM has a colour pack (Serum, PIN2DMD or VNI files) in altcolor. */
    public static boolean hasPack(Context c, String rom) {
        if (rom == null || rom.length() == 0) return false;
        for (File pm : Vpx.pinmameDirs(c)) {
            File dir = Vpx.childCI(Vpx.childCI(pm, "altcolor"), rom);
            String[] l = dir == null ? null : dir.list();
            if (l == null) continue;
            for (String n : l) {
                String s = n.toLowerCase(Locale.US);
                if (s.endsWith(".crz") || s.endsWith(".crom") || s.endsWith(".cromc") || s.endsWith(".pal") || s.endsWith(".vni") || s.endsWith(".pac")) return true;
            }
        }
        return false;
    }

    /**
     * Full-colour effects, painted per pixel: id, name, axis (x across, y down, d diagonal, t whole display over time),
     * animated (1/0), then 3-7 colour stops.
     */
    public static final String[][] EFFECTS = {
        {"fx-rainbow", "Rainbow", "x", "0", "#FF2A2A", "#FF9A1F", "#FFF02A", "#38FF5C", "#2AC8FF", "#6A4BFF", "#FF2AD4"},
        {"fx-rainbow-sweep", "Rainbow sweep", "x", "1", "#FF2A2A", "#FF9A1F", "#FFF02A", "#38FF5C", "#2AC8FF", "#6A4BFF", "#FF2AD4"},
        {"fx-sunset-down", "Sunset sky", "y", "0", "#FFE38A", "#FF7A2E", "#FF2E6B", "#8A2BE2"},
        {"fx-fire-up", "Flames", "y", "0", "#FFF06A", "#FF9A1F", "#FF3D00", "#B51A00"},
        {"fx-ocean-down", "Deep sea", "y", "0", "#C8F7FF", "#00B3FF", "#0057B8", "#3A1C8F"},
        {"fx-synth", "Synthwave", "y", "0", "#FF2BD6", "#B04CFF", "#2AC8FF"},
        {"fx-aurora", "Aurora", "x", "1", "#3DFFB0", "#2AC8FF", "#B04CFF", "#3DFFB0"},
        {"fx-prism", "Prism", "d", "1", "#FF2A2A", "#FFF02A", "#2AC8FF", "#FF2AD4"},
        {"fx-cycle", "Color cycle", "t", "1", "#FF2A2A", "#FFF02A", "#38FF5C", "#2AC8FF", "#FF2AD4", "#FF2A2A"},
        {"fx-candy", "Candy stripes", "x", "0", "#FF4FA0", "#FFF6A8", "#00C2C7", "#FF4FA0"},
        {"fx-ice-down", "Ice", "y", "0", "#FFFFFF", "#A8E6FF", "#3A8DFF", "#2445B8"},
        {"fx-toxic-down", "Toxic", "y", "0", "#F2FF6A", "#7CFF3D", "#13B35A", "#06603A"},
        {"fx-gold-down", "Gold", "y", "0", "#FFF7C2", "#FFD54A", "#E89B0C", "#8F5600"},
        {"fx-dusk-across", "Dusk", "x", "0", "#2AC8FF", "#8A5CFF", "#FF4FA0", "#FF9A1F"},
        // moving
        {"fx-fire-flicker", "Fire flicker", "y", "1", "#FFF06A", "#FF9A1F", "#FF3D00", "#FF9A1F", "#FFF06A"},
        {"fx-ocean-wave", "Ocean wave", "x", "1", "#C8F7FF", "#00B3FF", "#0057B8", "#00B3FF", "#C8F7FF"},
        {"fx-neon-pulse", "Neon pulse", "t", "1", "#FF2BD6", "#B04CFF", "#2AC8FF", "#B04CFF", "#FF2BD6"},
        {"fx-sunset-sweep", "Sunset sweep", "d", "1", "#FFE38A", "#FF7A2E", "#FF2E6B", "#8A2BE2", "#FF2E6B", "#FF7A2E", "#FFE38A"},
        // like a colorized DMD: each brightness level its own colour, from deep to bright ("l" = by level)
        {"fx-cdmd-classic", "Color DMD", "l", "0", "#1A1080", "#1E5BFF", "#00C2D4", "#3CDC4A", "#FFD21F", "#FF7A1F", "#FFFFFF"},
        {"fx-cdmd-warm", "Color DMD: warm", "l", "0", "#3A0A5A", "#B0124A", "#FF3D1F", "#FF9A1F", "#FFE45A", "#FFFFFF"},
        {"fx-cdmd-cool", "Color DMD: cool", "l", "0", "#0A1450", "#1E4BD8", "#16A6E0", "#33E0C0", "#B8FFE8", "#FFFFFF"},
        {"fx-cdmd-comic", "Color DMD: comic", "l", "0", "#202020", "#D81E1E", "#1E6BD8", "#2FB82F", "#FFD21F", "#FFFFFF"},
        {"fx-cdmd-shimmer", "Color DMD: shimmer", "l", "1", "#1E5BFF", "#00C2D4", "#3CDC4A", "#FFD21F", "#FF7A1F", "#FF2AD4", "#1E5BFF"},
    };

    /** Effects by kind, for the colour chooser: gradients that stay still, moving ones, and colorized-DMD styles. */
    public static boolean isFullColorDmd(String[] e) { return e != null && "l".equals(e[2]); }

    static SharedPreferences prefs(Context c) { return Vpx.prefs(c); }

    public static int mode(Context c) {
        int m = prefs(c).getInt("dmdMode", MODE_AUTO);
        return m == MODE_DEFAULT ? MODE_AUTO : m == MODE_CUSTOM ? MODE_PRESET : m;
    }
    public static void setMode(Context c, int m) { prefs(c).edit().putInt("dmdMode", m).apply(); }
    /** Single colour choice: a preset id, or "custom". */
    public static String preset(Context c) {
        if (prefs(c).getInt("dmdMode", MODE_AUTO) == MODE_CUSTOM) return "custom";
        return prefs(c).getString("dmdPreset", "plasma");
    }
    public static int custom(Context c) { return prefs(c).getInt("dmdCustom", DEFAULT_COLOR) | 0xFF000000; }
    /** Shaded palette or effect id, or "auto". */
    public static String palette(Context c) { return prefs(c).getString("dmdPalette", "auto"); }

    public static Set<String> rotateSet(Context c) {
        Set<String> s = prefs(c).getStringSet("dmdRotate", null);
        if (s == null || s.isEmpty()) return new HashSet<String>(Arrays.asList("plasma", "red", "green", "ice", "purple", "yellow"));
        return new HashSet<String>(s);
    }
    public static boolean rotateEachLaunch(Context c) { return prefs(c).getBoolean("dmdRotateLaunch", false); }

    /** Per-table override: null = follow DMD tab; "preset:id", "custom:#RRGGBB" or "palette:id" (palette or effect). */
    public static String override(Context c, String base) { return base == null ? null : prefs(c).getString("dmdOv:" + base, null); }
    public static void setOverride(Context c, String base, String v) {
        if (v == null) prefs(c).edit().remove("dmdOv:" + base).apply();
        else prefs(c).edit().putString("dmdOv:" + base, v).apply();
    }

    public static int presetColor(String id) {
        for (String[] p : PRESETS) if (p[0].equals(id)) return Color.parseColor(p[2]);
        return DEFAULT_COLOR;
    }
    public static String presetName(String id) {
        for (String[] p : PRESETS) if (p[0].equals(id)) return p[1];
        return "Custom";
    }
    public static String[] paletteById(String id) {
        for (String[] p : PALETTES) if (p[0].equals(id)) return p;
        return null;
    }
    public static String[] effectById(String id) {
        for (String[] e : EFFECTS) if (e[0].equals(id)) return e;
        return null;
    }
    /** All palette and effect ids, for "auto" and for cycling in game. */
    public static List<String> fullColourIds() {
        List<String> l = new ArrayList<String>();
        for (String[] p : PALETTES) l.add(p[0]);
        for (String[] e : EFFECTS) l.add(e[0]);
        return l;
    }

    static int hash(String s) {
        int h = 0;
        for (int i = 0; i < s.length(); i++) h = h * 31 + Character.toLowerCase(s.charAt(i));
        return h & 0x7fffffff;
    }

    // ------------------------------------------------------------------ auto rules
    public static final class Pick {
        public final String preset, why;
        Pick(String p, String w) { preset = p; why = w; }
    }

    public static Pick autoPick(Context c, String rom, Meta.Info info) {
        String man = "", mpu = "";
        int y = 0;
        String[] r = Meta.lookupRom(c, rom);
        if (r != null) { man = r[0]; y = Meta.parseInt(r[1]); mpu = r[2]; }
        else if (info != null) { man = info.manufacturer; y = info.year; mpu = info.board; }
        man = man.toLowerCase(Locale.US);
        mpu = mpu.toLowerCase(Locale.US);
        if (man.length() == 0 && y == 0) return new Pick("plasma", "Unknown machine, so the most common real DMD: orange neon plasma");
        if (mpu.contains("spike")) return new Pick("led", "Stern SPIKE: amber LED dot matrix");
        if (mpu.contains("s.a.m")) return y >= 2009 ? new Pick("led", "Late Stern S.A.M.: amber LED panel")
                : new Pick("plasma", "Early Stern S.A.M.: orange neon plasma");
        if (man.contains("stern") && y >= 2009) return new Pick("led", "Stern from 2009: amber LED panel");
        if (mpu.contains("80b")) return new Pick("vfdb", "Gottlieb System 80B: blue-green vacuum fluorescent");
        if (y > 0 && y < 1990) return new Pick("plasma", "Before dot matrix: orange gas-discharge displays");
        return new Pick("plasma", "Orange neon plasma, as shipped");
    }

    // ------------------------------------------------------------------ resolve
    public static final class Look {
        public int color;          // engine colour (and single-colour DMD colour)
        public String[] palette;   // shaded palette, or null
        public String[] effect;    // full-colour effect, or null
        public String[] two;       // two-tone, or null
        public String label;
        public boolean engineDefault;
        public boolean animated() { return effect != null && "1".equals(effect[3]); }
    }

    static void applyFullColour(Look l, String id, String suffix) {
        String[] t = twoToneById(id);
        if (t != null) {
            l.two = t;
            l.color = Color.parseColor(t[3]);
            l.label = t[1] + suffix;
            return;
        }
        String[] e = effectById(id);
        if (e != null) {
            l.effect = e;
            l.color = Color.parseColor(e[4 + (e.length - 4) / 2]);
            l.label = e[1] + suffix;
            return;
        }
        String[] p = paletteById(id);
        if (p == null) p = PALETTES[0];
        l.palette = p;
        l.color = Color.parseColor(p[4]);
        l.label = p[1] + suffix;
    }

    public static Look resolve(Context c, String base, String rom) {
        Look l = new Look();
        String key = rom != null && rom.length() > 0 ? rom : (base != null ? base : "");
        String ov = override(c, base);
        if (ov != null && !"default".equals(ov)) {
            if (ov.startsWith("preset:")) { l.color = presetColor(ov.substring(7)); l.label = presetName(ov.substring(7)) + " (this table)"; return l; }
            if (ov.startsWith("custom:")) { try { l.color = Color.parseColor(ov.substring(7)); } catch (Exception e) { l.color = DEFAULT_COLOR; } l.label = "Custom (this table)"; return l; }
            if (ov.startsWith("palette:")) { applyFullColour(l, ov.substring(8), " (this table)"); return l; }
        }
        switch (mode(c)) {
            case MODE_PRESET: {
                String id = preset(c);
                if ("custom".equals(id)) { l.color = custom(c); l.label = "Custom"; }
                else { l.color = presetColor(id); l.label = presetName(id); }
                return l;
            }
            case MODE_ROTATE: {
                List<String> set = new ArrayList<String>(rotateSet(c));
                Collections.sort(set);
                if (set.isEmpty()) set.add("plasma");
                int idx = hash(key) + (rotateEachLaunch(c) && base != null ? prefs(c).getInt("plays:" + base, 0) : 0);
                String id = set.get(idx % set.size());
                l.color = presetColor(id); l.label = presetName(id); return l;
            }
            case MODE_SHADES: {
                String pid = palette(c);
                if ("auto".equals(pid)) { List<String> all = fullColourIds(); pid = all.get(hash(key) % all.size()); }
                applyFullColour(l, pid, "");
                return l;
            }
            default: {
                Pick pk = autoPick(c, rom, base != null ? Meta.info(c, base) : null);
                l.color = presetColor(pk.preset); l.label = presetName(pk.preset) + " (realistic)"; return l;
            }
        }
    }

    // ------------------------------------------------------------------ painting
    static int[] stops(String[] arr, int from) {
        int[] s = new int[arr.length - from];
        for (int i = 0; i < s.length; i++) s[i] = Color.parseColor(arr[from + i]);
        return s;
    }

    static int gradient(int[] stops, float t, boolean wrap) {
        if (wrap) t -= (float) Math.floor(t);
        else t = Math.max(0f, Math.min(1f, t));
        float f = t * (stops.length - 1);
        int a = Math.min(stops.length - 2, (int) f);
        return mix(stops[a], stops[a + 1], f - a);
    }

    /** 16 ARGB colours, level 0 (off) to 15 (full), for single colours and shaded palettes. */
    public static int[] levels(Look l, int unlitPct) {
        int[] out = new int[16];
        if (l.two != null) {
            int dim = Color.parseColor(l.two[2]), bright = Color.parseColor(l.two[3]);
            out[0] = scale(dim, unlitPct / 100f * 0.12f);
            // levels 1-9: the first colour, getting brighter; 10-15: the second colour
            for (int i = 1; i < 10; i++) out[i] = mix(out[0], dim, (float) Math.pow(i / 9f, 0.8));
            for (int i = 10; i < 16; i++) out[i] = mix(scale(bright, 0.75f), bright, (i - 10) / 5f);
            return out;
        }
        if (l.palette != null) {
            int[] s = stops(l.palette, 2);
            out[0] = scale(s[0], unlitPct / 100f * 0.8f);
            for (int i = 1; i < 16; i++) {
                float t = (i - 1) / 14f * 3f;
                int a = Math.min(2, (int) t);
                out[i] = mix(s[a], s[a + 1], t - a);
            }
            return out;
        }
        out[0] = scale(l.color, unlitPct / 100f * 0.12f);
        for (int i = 1; i < 16; i++) out[i] = mix(out[0], l.color, (float) Math.pow(i / 15f, 0.8));
        return out;
    }

    /**
     * Paints a frame of levels (0..15) into ARGB. Effects colour each pixel by its position (and time when animated);
     * everything else uses the 16-level table.
     */
    public static void paint(Look l, int unlitPct, int[] lv, int w, int h, int[] out, long timeMs) {
        if (l.effect == null) {
            int[] t = levels(l, unlitPct);
            for (int i = 0, n = w * h; i < n; i++) out[i] = t[lv[i]];
            return;
        }
        int[] s = stops(l.effect, 4);
        String axis = l.effect[2];
        float phase = l.animated() ? (timeMs % 6000) / 6000f : 0f;
        float unlit = unlitPct / 100f * 0.12f;
        if (axis.equals("l")) {
            // colorized look: the colour follows the brightness of each dot (and drifts across when it moves)
            boolean an = l.animated();
            int dark = scale(s[0], Math.max(0.02f, unlit));
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int v = lv[y * w + x];
                if (v == 0) { out[y * w + x] = dark; continue; }
                float pos = (v - 1) / 14f;
                out[y * w + x] = an ? gradient(s, pos * 0.6f + phase + x / (float) Math.max(1, w) * 0.4f, true) : gradient(s, pos, false);
            }
            return;
        }
        // precompute per column/row/diagonal colour
        int span = axis.equals("y") ? h : axis.equals("d") ? w + h : axis.equals("t") ? 1 : w;
        int[] base = new int[Math.max(1, span)];
        boolean anim = l.animated();
        for (int i = 0; i < base.length; i++) {
            float pos = axis.equals("t") ? 0 : anim ? i / (float) Math.max(1, span) : i / (float) Math.max(1, span - 1);
            base[i] = gradient(s, pos + phase, anim);
        }
        float[] k = new float[16];
        for (int i = 1; i < 16; i++) k[i] = (float) Math.pow(i / 15f, 0.8);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c = base[axis.equals("y") ? y : axis.equals("d") ? x + y : axis.equals("t") ? 0 : x];
                int v = lv[y * w + x];
                int dark = scale(c, unlit);
                out[y * w + x] = v == 0 ? dark : mix(dark, c, k[v]);
            }
        }
    }

    static int scale(int c, float k) {
        return Color.rgb((int) (Color.red(c) * k), (int) (Color.green(c) * k), (int) (Color.blue(c) * k));
    }

    static int mix(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        return Color.rgb((int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    // ------------------------------------------------------------------ write engine colours
    public static List<String> installedRoms(Context c) {
        List<String> out = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (File pm : Vpx.pinmameDirs(c)) {
            File rd = Vpx.childCI(pm, "roms");
            String[] list = rd == null ? null : rd.list();
            if (list == null) continue;
            for (String n : list) {
                if (!n.toLowerCase(Locale.US).endsWith(".zip")) continue;
                String rom = n.substring(0, n.length() - 4);
                if (seen.add(rom.toLowerCase(Locale.US))) out.add(rom);
            }
        }
        Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    public static boolean writeRom(Context c, String rom, int color) {
        boolean ok = false;
        List<File> dirs = Vpx.pinmameDirs(c);
        if (dirs.isEmpty()) { File a = Vpx.activePinmame(c); if (a != null) dirs.add(a); }
        for (File pm : dirs) {
            File iniDir = Vpx.childCI(pm, "ini");
            if (iniDir == null) { iniDir = new File(pm, "ini"); iniDir.mkdirs(); }
            File f = Vpx.childCI(iniDir, rom + ".ini");
            Ini ini = new Ini(f != null ? f : new File(iniDir, rom + ".ini"));
            ini.set("settings", "dmd_red", Color.red(color));
            ini.set("settings", "dmd_green", Color.green(color));
            ini.set("settings", "dmd_blue", Color.blue(color));
            ok |= ini.save();
        }
        return ok;
    }
}
