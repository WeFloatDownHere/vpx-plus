package org.vpinball.app.plus;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/** Shared look: colours, text, cards, and setting rows. */
public final class Ui {
    public static final int BG = 0xFF0D0A08, SURFACE = 0xFF17120E, SURFACE2 = 0xFF211A14, EDGE = 0xFF31271F;
    public static final int INK = 0xFFF3ECE4, MUTE = 0xFFB3A597, FAINT = 0xFF7D7064;
    public static final int ACCENT = 0xFFFF7A3D, ACCENT_INK = 0xFF1A0B04, GOOD = 0xFF7BD88F, BAD = 0xFFFF6B5E, CHANGED = 0xFFFFC15E;

    public static int px(Context c, float dp) { return (int) (dp * c.getResources().getDisplayMetrics().density + 0.5f); }

    public static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.12f);
        if (bold) t.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        return t;
    }

    public static TextView title(Context c, String s) {
        TextView t = text(c, s, 28, INK, true);
        t.setPadding(0, 0, 0, px(c, 4));
        return t;
    }

    public static TextView header(Context c, String s) {
        TextView t = text(c, s, 19, INK, true);
        t.setPadding(px(c, 4), px(c, 20), 0, px(c, 8));
        return t;
    }

    public static GradientDrawable round(int fill, int stroke, float radiusPx, int strokePx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        if (strokePx > 0) g.setStroke(strokePx, stroke);
        g.setCornerRadius(radiusPx);
        return g;
    }

    public static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(px(c, 14), px(c, 6), px(c, 14), px(c, 6));
        l.setBackground(round(SURFACE, EDGE, px(c, 14), px(c, 1)));
        return l;
    }

    public static LinearLayout.LayoutParams fullWidth(Context c, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(c, topDp);
        return lp;
    }

    public static TextView button(Context c, String s, boolean primary, final Runnable r) {
        TextView b = text(c, s, 15, primary ? ACCENT_INK : INK, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(px(c, 46));
        b.setPadding(px(c, 18), 0, px(c, 18), 0);
        b.setBackground(round(primary ? ACCENT : SURFACE2, primary ? ACCENT : EDGE, px(c, 12), px(c, 1)));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return b;
    }

    public static TextView chip(Context c, String s, boolean on, final Runnable r) {
        TextView b = text(c, s, 14, on ? ACCENT_INK : INK, on);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(px(c, 38));
        b.setPadding(px(c, 14), 0, px(c, 14), 0);
        b.setBackground(round(on ? ACCENT : SURFACE2, on ? ACCENT : EDGE, px(c, 19), px(c, 1)));
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return b;
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(EDGE);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, px(c, 1))));
        return v;
    }

    public static void toast(Context c, String s) { Toast.makeText(c, s, Toast.LENGTH_SHORT).show(); }

    public static AlertDialog.Builder dialog(Context c) {
        return new AlertDialog.Builder(c, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }

    public static void confirm(Context c, String title, String msg, String ok, final Runnable r) {
        dialog(c).setTitle(title).setMessage(msg).setNegativeButton("Cancel", null)
                .setPositiveButton(ok, new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int w) { r.run(); } }).show();
    }

    /** A horizontally wrapping row (simple flow layout). */
    public static final class Flow extends ViewGroup {
        private final int gap;
        public Flow(Context c) { super(c); gap = px(c, 8); }
        @Override protected void onMeasure(int ws, int hs) {
            int maxW = MeasureSpec.getSize(ws);
            int x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                measureChild(v, MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), hs);
                if (x > 0 && x + v.getMeasuredWidth() > maxW) { x = 0; y += rowH + gap; rowH = 0; }
                x += v.getMeasuredWidth() + gap;
                rowH = Math.max(rowH, v.getMeasuredHeight());
            }
            setMeasuredDimension(maxW, y + rowH);
        }
        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            int maxW = r - l, x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                if (x > 0 && x + v.getMeasuredWidth() > maxW) { x = 0; y += rowH + gap; rowH = 0; }
                v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
                x += v.getMeasuredWidth() + gap;
                rowH = Math.max(rowH, v.getMeasuredHeight());
            }
        }
    }

    /** Centres its child and caps its width, so phones use the full width and tablets/foldables get a readable column. */
    public static final class MaxWidth extends FrameLayout {
        private final int max;
        public MaxWidth(Context c, int maxDp) { super(c); max = px(c, maxDp); }
        @Override protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws);
            if (w > max) ws = MeasureSpec.makeMeasureSpec(max, MeasureSpec.EXACTLY);
            super.onMeasure(ws, hs);
            if (w > max) setMeasuredDimension(w, getMeasuredHeight());
        }
        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            int w = r - l, cw = Math.min(w, max), off = (w - cw) / 2;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                v.layout(off, 0, off + cw, v.getMeasuredHeight());
            }
        }
    }

    /** Caps its height (fraction of the parent's available height). */
    public static final class MaxHeight extends LinearLayout {
        private int maxPx;
        public MaxHeight(Context c) { super(c); setOrientation(VERTICAL); }
        public void setMax(int px) { maxPx = px; }
        @Override protected void onMeasure(int ws, int hs) {
            if (maxPx > 0) hs = MeasureSpec.makeMeasureSpec(maxPx, MeasureSpec.AT_MOST);
            super.onMeasure(ws, hs);
        }
    }

    // ================================================================== settings engine
    public static final int BOOL = 0, CHOICE = 1, SLIDER = 2, NUMBER = 3;

    /** One INI-backed setting. */
    public static final class Def {
        public final String section, key, title, desc;
        public int type;
        public boolean invert;               // BOOL: on-screen "on" means key = 0
        public boolean defBool;
        public float[] values; public String[] labels;  // CHOICE
        public float min, max, step, def, scale = 1f; public String unit = ""; public boolean percent; // SLIDER/NUMBER
        public boolean noInherit;            // table setting with no app-wide value (table's own value applies)

        public Def(String section, String key, String title, String desc) {
            this.section = section; this.key = key; this.title = title; this.desc = desc;
        }
        public static Def bool(String s, String k, String title, String desc, boolean def) {
            Def d = new Def(s, k, title, desc); d.type = BOOL; d.defBool = def; return d;
        }
        public static Def choice(String s, String k, String title, String desc, float[] values, String[] labels, float def) {
            Def d = new Def(s, k, title, desc); d.type = CHOICE; d.values = values; d.labels = labels; d.def = def; return d;
        }
        public static Def slider(String s, String k, String title, String desc, float min, float max, float step, float def) {
            Def d = new Def(s, k, title, desc); d.type = SLIDER; d.min = min; d.max = max; d.step = step; d.def = def; return d;
        }
        public Def inverted() { invert = true; return this; }
        public Def pct() { percent = true; return this; }
        public Def unit(String u) { unit = u; return this; }
        public Def stored(float k) { scale = k; return this; }   // stored = shown * scale
        public Def own() { noInherit = true; return this; }

        public String format(float shown) {
            if (type == CHOICE) {
                for (int i = 0; i < values.length; i++) if (Math.abs(values[i] - shown) < 1e-4) return labels[i];
                return Ini.fmt(shown);
            }
            if (type == BOOL) return shown != 0 ? "On" : "Off";
            if (percent) return Math.round(shown * 100) + "%";
            return (step >= 1 ? String.valueOf(Math.round(shown)) : String.format(Locale.US, step >= 0.1f ? "%.1f" : "%.2f", shown)) + unit;
        }
    }

    /** Where values live: ini to edit, optional parent ini that supplies inherited values (table → app). */
    public interface Store {
        Ini ini();
        Ini parent();
        void changed();
    }

    /** Builds a row for a setting; rebuild() re-renders it in place after a change. */
    public static View row(final Activity a, final Def d, final Store st) {
        final FrameLayout holder = new FrameLayout(a);
        Runnable[] rebuild = new Runnable[1];
        rebuild[0] = new Runnable() { public void run() { holder.removeAllViews(); holder.addView(buildRow(a, d, st, this)); } };
        rebuild[0].run();
        return holder;
    }

    static float shownValue(Def d, Ini ini) {
        if (d.type == BOOL) {
            boolean b = ini.getBool(d.section, d.key, d.invert ? !d.defBool : d.defBool);
            return (d.invert ? !b : b) ? 1 : 0;
        }
        return ini.getFloat(d.section, d.key, d.def * d.scale) / d.scale;
    }

    static View buildRow(final Activity a, final Def d, final Store st, final Runnable rebuild) {
        final Ini ini = st.ini();
        final Ini parent = st.parent();
        final boolean isSet = ini.has(d.section, d.key);
        final boolean inherits = parent != null && !d.noInherit;
        float value = isSet ? shownValue(d, ini) : (inherits ? shownValue(d, parent) : (d.type == BOOL ? (d.defBool ? 1 : 0) : d.def));
        final boolean tableOwn = parent != null && d.noInherit && !isSet;

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, px(a, 10), 0, px(a, 10));

        LinearLayout top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(a, d.title, 16, INK, false);
        texts.addView(t);
        String sub = d.desc;
        String status;
        if (tableOwn) status = "Uses the table's own value";
        else if (!isSet && inherits) status = "Same as app settings: " + d.format(value);
        else if (!isSet) status = null;
        else status = null;
        if (sub != null && sub.length() > 0) texts.addView(text(a, sub, 13, MUTE, false));
        if (status != null) texts.addView(text(a, status, 13, FAINT, false));
        top.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        if (isSet) {
            TextView reset = text(a, "Reset", 13, CHANGED, true);
            reset.setPadding(px(a, 12), px(a, 10), px(a, 4), px(a, 10));
            reset.setContentDescription("Reset " + d.title);
            reset.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                ini.remove(d.section, d.key); ini.save(); st.changed(); rebuild.run();
            } });
            top.addView(reset);
        }

        if (d.type == BOOL) {
            final Switch sw = new Switch(a);
            sw.setChecked(value != 0);
            sw.setThumbTintList(ColorStateList.valueOf(value != 0 ? ACCENT : 0xFFCFC4B8));
            sw.setTrackTintList(ColorStateList.valueOf(value != 0 ? 0x88FF7A3D : 0x55FFFFFF));
            sw.setContentDescription(d.title);
            sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                    ini.set(d.section, d.key, d.invert ? !on : on); ini.save(); st.changed(); rebuild.run();
                }
            });
            top.addView(sw);
            row.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { sw.toggle(); } });
            row.addView(top);
            return row;
        }

        if (d.type == CHOICE) {
            row.addView(top);
            Flow f = new Flow(a);
            for (int i = 0; i < d.values.length; i++) {
                final float v = d.values[i];
                f.addView(chip(a, d.labels[i], !tableOwn && Math.abs(v - value) < 1e-4, new Runnable() { public void run() {
                    ini.set(d.section, d.key, Ini.fmt(v * d.scale)); ini.save(); st.changed(); rebuild.run();
                } }));
            }
            LinearLayout.LayoutParams lp = fullWidth(a, 8);
            row.addView(f, lp);
            return row;
        }

        // SLIDER
        final TextView val = text(a, tableOwn ? "Not set" : d.format(value), 15, isSet ? CHANGED : INK, true);
        val.setPadding(px(a, 10), 0, 0, 0);
        top.addView(val);
        row.addView(top);
        if (tableOwn) {
            TextView set = button(a, "Customise", false, new Runnable() { public void run() {
                ini.set(d.section, d.key, Ini.fmt(((d.min + d.max) / 2f) * d.scale)); ini.save(); st.changed(); rebuild.run();
            } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = px(a, 8);
            row.addView(set, lp);
            return row;
        }
        final int steps = Math.max(1, Math.round((d.max - d.min) / d.step));
        final SeekBar sb = new SeekBar(a);
        sb.setMax(steps);
        sb.setProgress(Math.max(0, Math.min(steps, Math.round((value - d.min) / d.step))));
        sb.setProgressTintList(ColorStateList.valueOf(ACCENT));
        sb.setThumbTintList(ColorStateList.valueOf(INK));
        sb.setContentDescription(d.title);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user) { val.setText(d.format(d.min + p * d.step)); val.setTextColor(CHANGED); }
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {
                float v = d.min + s.getProgress() * d.step;
                ini.set(d.section, d.key, Ini.fmt(v * d.scale)); ini.save(); st.changed(); rebuild.run();
            }
        });
        // finer control: - / + buttons
        LinearLayout sl = new LinearLayout(a);
        sl.setGravity(Gravity.CENTER_VERTICAL);
        sl.addView(stepBtn(a, "−", new Runnable() { public void run() { nudge(d, ini, st, sb, -1, rebuild); } }));
        sl.addView(sb, new LinearLayout.LayoutParams(0, px(a, 44), 1));
        sl.addView(stepBtn(a, "+", new Runnable() { public void run() { nudge(d, ini, st, sb, 1, rebuild); } }));
        row.addView(sl, fullWidth(a, 4));
        return row;
    }

    static void nudge(Def d, Ini ini, Store st, SeekBar sb, int dir, Runnable rebuild) {
        int p = Math.max(0, Math.min(sb.getMax(), sb.getProgress() + dir));
        float v = d.min + p * d.step;
        ini.set(d.section, d.key, Ini.fmt(v * d.scale)); ini.save(); st.changed(); rebuild.run();
    }

    static TextView stepBtn(Context c, String s, final Runnable r) {
        TextView b = text(c, s, 20, INK, true);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(px(c, 44));
        b.setMinHeight(px(c, 44));
        b.setBackground(round(SURFACE2, EDGE, px(c, 22), px(c, 1)));
        b.setContentDescription(s.equals("+") ? "Increase" : "Decrease");
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return b;
    }

    /**
     * Renders setting groups: normal groups as a header plus a card; groups whose title starts with "+"
     * are folded under one "More settings" row, so the first view stays short but nothing is lost.
     */
    public static void defsInto(final Activity a, LinearLayout parent, List<Object> defs, Store st, boolean inGame, final String foldKey) {
        final LinearLayout more = new LinearLayout(a);
        more.setOrientation(LinearLayout.VERTICAL);
        LinearLayout target = parent, card = null;
        boolean first = true, anyMore = false;
        for (Object o : defs) {
            if (o instanceof String) {
                String title = (String) o;
                if (title.startsWith("+")) { target = more; title = title.substring(1); anyMore = true; }
                TextView h = inGame ? text(a, title, 16, INK, true) : header(a, title);
                if (inGame) h.setPadding(px(a, 2), px(a, 16), 0, px(a, 6));
                target.addView(h);
                card = card(a);
                if (inGame) card.setBackground(round(0xFF1C1611, 0xFF31271F, px(a, 14), px(a, 1)));
                target.addView(card);
                first = true;
                continue;
            }
            if (card == null) continue;
            if (!first) card.addView(divider(a));
            first = false;
            card.addView(row(a, (Def) o, st));
        }
        if (!anyMore) return;
        final boolean[] open = {openFolds.contains(foldKey)};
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
            if (open[0]) openFolds.add(foldKey); else openFolds.remove(foldKey);
            sync.run();
        } });
        sync.run();
        parent.addView(toggle);
        parent.addView(more);
    }

    private static final java.util.Set<String> openFolds = new java.util.HashSet<String>();

    /** A card holding several setting rows separated by dividers. */
    public static LinearLayout group(Activity a, Store st, List<Def> defs) {
        LinearLayout c = card(a);
        for (int i = 0; i < defs.size(); i++) {
            if (i > 0) c.addView(divider(a));
            c.addView(row(a, defs.get(i), st));
        }
        return c;
    }

    public static String ellipsize(String s, int n) { return s.length() <= n ? s : s.substring(0, n - 1) + "…"; }
    public static boolean empty(String s) { return TextUtils.isEmpty(s); }
    public static int alpha(int c, int a) { return (c & 0x00FFFFFF) | (a << 24); }
    public static int rgb(int r, int g, int b) { return Color.rgb(r, g, b); }
}
