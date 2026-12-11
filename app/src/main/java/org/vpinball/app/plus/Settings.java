package org.vpinball.app.plus;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.vpinball.app.plus.Ui.*;

/**
 * Engine settings, described by assets/plus_settings.json (generated from the engine's own list of settings, so keys,
 * ranges and defaults always match the engine). Values are read and written through the engine, or a table's .ini.
 */
public final class Settings {

    public static final class Item {
        public String section, key, label, desc, type, unit = "";
        public float min, max, step, def;
        public String defString;
        public boolean defBool, percent, restart;
        public String[] options;     // enum labels (value = index)
        public float[] values;       // choiceFloat/choiceInt values
        public String[] labels;      // choice labels
        public String[] strings;     // choiceString values
    }

    public static final class Group {
        public String title;
        public boolean folded;
        public final List<Item> items = new ArrayList<Item>();
    }

    private static List<Group> groups;
    /** Groups shown only in a particular place (the game menu's Lighting or Nudge), not in the general lists. */
    private static final java.util.HashMap<String, Group> placed = new java.util.HashMap<String, Group>();

    /** One of those groups by name ("More lighting", "Nudge"), or null. */
    public static Group placedGroup(Context c, String name) { groups(c); return placed.get(name); }

    public static synchronized List<Group> groups(Context c) {
        if (groups != null) return groups;
        List<Group> out = new ArrayList<Group>();
        try {
            InputStream in = c.getAssets().open("plus_settings.json");
            byte[] b = new byte[in.available()];
            int n = 0, k;
            while (n < b.length && (k = in.read(b, n, b.length - n)) > 0) n += k;
            in.close();
            JSONArray arr = new JSONArray(new String(b, 0, n, "UTF-8"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject g = arr.getJSONObject(i);
                Group gr = new Group();
                gr.title = g.getString("title");
                if (gr.title.startsWith("+")) { gr.folded = true; gr.title = gr.title.substring(1); }
                if (gr.title.startsWith("@")) { gr.title = gr.title.substring(1); gr.items.clear(); JSONArray its = g.getJSONArray("items"); for (int j = 0; j < its.length(); j++) gr.items.add(item(its.getJSONObject(j))); placed.put(gr.title, gr); continue; }
                JSONArray items = g.getJSONArray("items");
                for (int j = 0; j < items.length(); j++) gr.items.add(item(items.getJSONObject(j)));
                out.add(gr);
            }
        } catch (Exception e) {
            android.util.Log.w("VpxPlus", "settings list", e);
        }
        groups = out;
        return out;
    }

    static Item item(JSONObject o) throws Exception {
        Item it = new Item();
        it.section = o.getString("section");
        it.key = o.getString("key");
        it.label = o.optString("label", it.key);
        it.desc = o.optString("desc", "");
        if (it.desc.length() > 160) it.desc = it.desc.substring(0, it.desc.indexOf('.', 60) > 0 ? it.desc.indexOf('.', 60) + 1 : 160);
        it.type = o.getString("type");
        it.min = (float) o.optDouble("min", 0);
        it.max = (float) o.optDouble("max", 1);
        it.step = (float) o.optDouble("step", 0);
        it.unit = o.optString("unit", "");
        it.percent = o.optBoolean("percent", false);
        it.restart = o.optBoolean("restart", false);
        Object d = o.opt("def");
        if (d instanceof Boolean) it.defBool = (Boolean) d;
        else if (d instanceof Number) it.def = ((Number) d).floatValue();
        else if (d instanceof String) it.defString = (String) d;
        if (o.has("options")) it.options = strings(o.getJSONArray("options"));
        if (o.has("labels")) it.labels = strings(o.getJSONArray("labels"));
        if (o.has("values")) {
            JSONArray v = o.getJSONArray("values");
            it.values = new float[v.length()];
            for (int i = 0; i < v.length(); i++) it.values[i] = (float) v.getDouble(i);
        }
        if ("choiceString".equals(it.type)) it.strings = it.options;
        if (it.step == 0 && ("float".equals(it.type))) {
            float span = it.max - it.min;
            it.step = span <= 1.01f ? 0.01f : span <= 10.01f ? 0.1f : 1f;
        }
        if ("int".equals(it.type)) it.step = 1;
        return it;
    }

    static String[] strings(JSONArray a) throws Exception {
        String[] s = new String[a.length()];
        for (int i = 0; i < s.length; i++) s[i] = a.getString(i);
        return s;
    }

    // ------------------------------------------------------------------ where values live
    /** Values for one place (the engine's app-wide settings, or one table). Numbers are carried as float. */
    public interface Values {
        boolean isSet(Item it);
        float get(Item it);
        String getString(Item it);
        void set(Item it, float v);
        void setString(Item it, String v);
        void reset(Item it);
        /** For a table: the app-wide value it falls back to; null for the app itself. */
        Values parent();
    }

    /** App-wide values, through the engine. "Reset" stores the engine default. */
    public static final class EngineValues implements Values {
        public boolean isSet(Item it) {
            if (isString(it)) return !getString(it).equals(it.defString);
            if ("bool".equals(it.type)) return (get(it) != 0) != it.defBool;
            return Math.abs(get(it) - it.def) > 1e-4f;
        }
        public float get(Item it) {
            if ("bool".equals(it.type)) return Engine.getBool(it.section, it.key, it.defBool) ? 1 : 0;
            if (isInt(it)) return Engine.getInt(it.section, it.key, Math.round(it.def));
            return Engine.getFloat(it.section, it.key, it.def);
        }
        public String getString(Item it) { return Engine.getString(it.section, it.key, it.defString == null ? "" : it.defString); }
        public void set(Item it, float v) {
            if ("bool".equals(it.type)) Engine.setBool(it.section, it.key, v != 0);
            else if (isInt(it)) Engine.setInt(it.section, it.key, Math.round(v));
            else Engine.setFloat(it.section, it.key, v);
        }
        public void setString(Item it, String v) { Engine.setString(it.section, it.key, v); }
        public void reset(Item it) {
            if (isString(it)) setString(it, it.defString == null ? "" : it.defString);
            else set(it, "bool".equals(it.type) ? (it.defBool ? 1 : 0) : it.def);
        }
        public Values parent() { return null; }
    }

    /** One table's values, in its .ini beside the table. Unset keys follow the app-wide value. */
    public static final class TableValues implements Values {
        final Ini ini;
        final Values parent = new EngineValues();
        public TableValues(Ini ini) { this.ini = ini; }
        public boolean isSet(Item it) { return ini.has(it.section, it.key); }
        public float get(Item it) {
            if (!ini.has(it.section, it.key)) return parent.get(it);
            if ("bool".equals(it.type)) return ini.getBool(it.section, it.key, it.defBool) ? 1 : 0;
            return ini.getFloat(it.section, it.key, it.def);
        }
        public String getString(Item it) { return ini.has(it.section, it.key) ? ini.get(it.section, it.key, "") : parent.getString(it); }
        public void set(Item it, float v) {
            if ("bool".equals(it.type)) ini.set(it.section, it.key, v != 0);
            else if (isInt(it)) ini.set(it.section, it.key, Math.round(v));
            else ini.set(it.section, it.key, v);
            ini.save();
        }
        public void setString(Item it, String v) { ini.set(it.section, it.key, v); ini.save(); }
        public void reset(Item it) { ini.remove(it.section, it.key); ini.save(); }
        public Values parent() { return parent; }
    }

    static boolean isString(Item it) { return "string".equals(it.type) || "choiceString".equals(it.type); }
    static boolean isInt(Item it) { return "int".equals(it.type) || "enum".equals(it.type) || "choiceInt".equals(it.type); }

    // ------------------------------------------------------------------ rendering
    private static final Set<String> openFolds = new HashSet<String>();

    /** Groups as header + card; folded groups go under one "More settings" row. */
    public static void render(final Activity a, LinearLayout parent, List<Group> gs, final Values vals, final boolean dark, String foldKey) {
        final LinearLayout more = new LinearLayout(a);
        more.setOrientation(LinearLayout.VERTICAL);
        boolean anyMore = false;
        for (Group g : gs) {
            LinearLayout target = g.folded ? more : parent;
            if (g.folded) anyMore = true;
            if (g.title.length() > 0) {
                TextView h = dark ? text(a, g.title, 16, INK, true) : header(a, g.title);
                if (dark) h.setPadding(px(a, 2), px(a, 16), 0, px(a, 6));
                target.addView(h);
            }
            LinearLayout card = card(a);
            if (dark) card.setBackground(round(Ui.SURFACE2, Ui.EDGE, px(a, 14), px(a, 1)));
            for (int i = 0; i < g.items.size(); i++) {
                if (i > 0) card.addView(divider(a));
                card.addView(row(a, g.items.get(i), vals));
            }
            target.addView(card);
        }
        if (!anyMore) return;
        final String key = foldKey;
        final boolean[] open = {openFolds.contains(key)};
        final TextView toggle = text(a, "", 15, ACCENT, true);
        toggle.setMinHeight(px(a, 48));
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        toggle.setPadding(px(a, 4), px(a, 8), 0, 0);
        final Runnable sync = new Runnable() { public void run() {
            toggle.setText(open[0] ? "Fewer settings  ▴" : "More settings  ▾");
            more.setVisibility(open[0] ? View.VISIBLE : View.GONE);
        } };
        toggle.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            open[0] = !open[0];
            if (open[0]) openFolds.add(key); else openFolds.remove(key);
            sync.run();
        } });
        sync.run();
        parent.addView(toggle);
        parent.addView(more);
    }

    public static View row(final Activity a, final Item it, final Values vals) {
        final FrameLayout holder = new FrameLayout(a);
        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = new Runnable() { public void run() { holder.removeAllViews(); holder.addView(build(a, it, vals, rebuild[0])); } };
        rebuild[0].run();
        return holder;
    }

    static String format(Item it, float v) {
        if ("bool".equals(it.type)) return v != 0 ? "On" : "Off";
        if ("enum".equals(it.type) && it.options != null) {
            int i = Math.round(v);
            return i >= 0 && i < it.options.length ? it.options[i] : String.valueOf(i);
        }
        if (it.values != null && it.labels != null) {
            for (int i = 0; i < it.values.length; i++) if (Math.abs(it.values[i] - v) < 1e-3) return it.labels[i];
        }
        if (it.percent) return Math.round(v * 100) + "%";
        if (it.step >= 1) return Math.round(v) + it.unit;
        return String.format(Locale.US, it.step >= 0.1f ? "%.1f" : "%.2f", v) + it.unit;
    }

    static View build(final Activity a, final Item it, final Values vals, final Runnable rebuild) {
        final boolean set = vals.isSet(it);
        final Values parent = vals.parent();
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, px(a, 10), 0, px(a, 10));
        LinearLayout top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(a, it.label, 16, INK, false));
        if (it.desc != null && it.desc.length() > 0) texts.addView(text(a, it.desc, 13, MUTE, false));
        if (parent != null && !set) {
            String inh = isString(it) ? labelForString(it, parent.getString(it)) : format(it, parent.get(it));
            texts.addView(text(a, "Same as app settings: " + inh, 13, FAINT, false));
        }
        if (it.restart) texts.addView(text(a, "Applies when a table starts", 12, FAINT, false));
        top.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (set) {
            TextView reset = text(a, "Reset", 13, CHANGED, true);
            reset.setPadding(px(a, 12), px(a, 10), px(a, 4), px(a, 10));
            reset.setContentDescription("Reset " + it.label);
            reset.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { vals.reset(it); rebuild.run(); } });
            top.addView(reset);
        }

        if ("bool".equals(it.type)) {
            final boolean on = vals.get(it) != 0;
            final Ui.ToggleView tv = new Ui.ToggleView(a, on);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = px(a, 12);
            top.addView(tv, tlp);
            row.setClickable(true);
            row.setFocusable(true);
            row.setContentDescription(it.label);
            row.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { vals.set(it, on ? 0 : 1); rebuild.run(); } });
            row.addView(top);
            return row;
        }

        if ("choiceString".equals(it.type) || "string".equals(it.type)) {
            row.addView(top);
            if (it.strings == null) return row;
            String cur = vals.getString(it);
            Flow f = new Flow(a);
            for (int i = 0; i < it.strings.length; i++) {
                final String v = it.strings[i];
                String lab = it.labels != null && i < it.labels.length ? it.labels[i] : v;
                f.addView(chip(a, lab, v.equalsIgnoreCase(cur), new Runnable() { public void run() { vals.setString(it, v); rebuild.run(); } }));
            }
            row.addView(f, fullWidth(a, 8));
            return row;
        }

        final float value = vals.get(it);
        if ("enum".equals(it.type) || it.values != null) {
            row.addView(top);
            Flow f = new Flow(a);
            int n = it.values != null ? it.values.length : it.options.length;
            for (int i = 0; i < n; i++) {
                final float v = it.values != null ? it.values[i] : i;
                String lab = it.values != null ? it.labels[i] : it.options[i];
                f.addView(chip(a, lab, Math.abs(v - value) < 1e-3, new Runnable() { public void run() { vals.set(it, v); rebuild.run(); } }));
            }
            row.addView(f, fullWidth(a, 8));
            return row;
        }

        // slider
        final TextView val = text(a, format(it, value), 15, set ? CHANGED : INK, true);
        val.setPadding(px(a, 10), 0, 0, 0);
        top.addView(val);
        row.addView(top);
        final float step = it.step > 0 ? it.step : 1;
        final int steps = Math.max(1, Math.round((it.max - it.min) / step));
        final SeekBar sb = new SeekBar(a);
        sb.setMax(steps);
        sb.setProgress(Math.max(0, Math.min(steps, Math.round((value - it.min) / step))));
        sb.setProgressTintList(ColorStateList.valueOf(ACCENT));
        sb.setThumbTintList(ColorStateList.valueOf(INK));
        sb.setContentDescription(it.label);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) { val.setText(format(it, it.min + p * step)); val.setTextColor(CHANGED); } }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) { vals.set(it, it.min + s.getProgress() * step); rebuild.run(); }
        });
        LinearLayout sl = new LinearLayout(a);
        sl.setGravity(Gravity.CENTER_VERTICAL);
        sl.addView(stepBtn(a, "−", new Runnable() { public void run() { nudge(it, vals, sb, -1, step, rebuild); } }));
        sl.addView(sb, new LinearLayout.LayoutParams(0, px(a, 44), 1));
        sl.addView(stepBtn(a, "+", new Runnable() { public void run() { nudge(it, vals, sb, 1, step, rebuild); } }));
        row.addView(sl, fullWidth(a, 4));
        return row;
    }

    static String labelForString(Item it, String v) {
        if (it.strings != null) for (int i = 0; i < it.strings.length; i++)
            if (it.strings[i].equalsIgnoreCase(v)) return it.labels != null && i < it.labels.length ? it.labels[i] : v;
        return v;
    }

    static void nudge(Item it, Values vals, SeekBar sb, int dir, float step, Runnable rebuild) {
        int p = Math.max(0, Math.min(sb.getMax(), sb.getProgress() + dir));
        vals.set(it, it.min + p * step);
        rebuild.run();
    }

    /** Puts every app-wide setting in the list back to the engine default. */
    public static void resetAll(Context c) {
        Values v = new EngineValues();
        for (Group g : groups(c)) for (Item it : g.items) v.reset(it);
    }

    // ------------------------------------------------------------------ table settings
    /** Settings that make sense per table (shown on the table page). */
    public static List<Group> tableGroups(Context c) {
        List<Group> out = new ArrayList<Group>();
        Group g = new Group();
        g.title = "This table";
        g.items.add(tableItem("TableOverride", "Difficulty", "Difficulty", "Slope, flipper strength and ball scatter. 100% is the table's own setting.", "float", 0, 1, 0.01f, 1, true));
        g.items.add(tableItem("TableOverride", "Exposure", "Brightness", "Overall brightness of this table.", "float", 0, 4, 0.01f, 1, true));
        out.add(g);
        for (Group src : groups(c)) {
            if (!src.title.equals("Sound")) continue;
            out.add(src);
        }
        return out;
    }

    public static Item tableItem(String s, String k, String label, String desc, String type, float min, float max, float step, float def, boolean pct) {
        Item it = new Item();
        it.section = s; it.key = k; it.label = label; it.desc = desc; it.type = type;
        it.min = min; it.max = max; it.step = step; it.def = def; it.percent = pct;
        return it;
    }
}
