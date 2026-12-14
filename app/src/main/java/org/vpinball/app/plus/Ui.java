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
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/** Shared look: colours, text, cards, and setting rows. */
public final class Ui {
    // Colours come from the chosen theme (Ui.applyTheme); defaults are the VPX Plus blue.
    public static int BG = 0xFF070A12, SURFACE = 0xFF101624, SURFACE2 = 0xFF172033, EDGE = 0xFF243049;
    public static int INK = 0xFFEAF0FA, MUTE = 0xFF9AA8C0, FAINT = 0xFF66738C;
    public static int ACCENT = 0xFF3FA2FF, ACCENT_INK = 0xFF03101F;
    public static final int GOOD = 0xFF7BD88F, BAD = 0xFFFF6B5E, CHANGED = 0xFFFFC15E;

    /** name, then BG, SURFACE, SURFACE2, EDGE, INK, MUTE, FAINT, ACCENT, ACCENT_INK */
    public static final Object[][] THEMES = {
        {"Neon blue", 0xFF070A12, 0xFF101624, 0xFF172033, 0xFF243049, 0xFFEAF0FA, 0xFF9AA8C0, 0xFF66738C, 0xFF3FA2FF, 0xFF03101F},
        {"Classic amber", 0xFF0D0A08, 0xFF17120E, 0xFF211A14, 0xFF31271F, 0xFFF3ECE4, 0xFFB3A597, 0xFF7D7064, 0xFFFF7A3D, 0xFF1A0B04},
        {"Arcade red", 0xFF0E0707, 0xFF1A0E0F, 0xFF251416, 0xFF3A2024, 0xFFF7EAEA, 0xFFC09FA2, 0xFF86686B, 0xFFFF3B4E, 0xFF1A0306},
        {"Toxic green", 0xFF060B07, 0xFF0E1710, 0xFF142017, 0xFF1F3323, 0xFFE8F7EA, 0xFF9DBBA2, 0xFF67836C, 0xFF3BE36A, 0xFF021A08},
        {"Purple haze", 0xFF0A0710, 0xFF15101F, 0xFF1D162B, 0xFF2E2442, 0xFFF0EAFA, 0xFFAD9FC6, 0xFF76698D, 0xFFB46BFF, 0xFF12031F},
        {"Synthwave", 0xFF0B0612, 0xFF170D22, 0xFF21122F, 0xFF3A1D4C, 0xFFFBEAF7, 0xFFC79DC0, 0xFF8C6687, 0xFFFF3FB4, 0xFF1F0316},
        {"Gold", 0xFF0C0A05, 0xFF17140B, 0xFF201C10, 0xFF352E1A, 0xFFF7F2E4, 0xFFC2B48F, 0xFF877B5C, 0xFFFFC93C, 0xFF1A1302},
        {"Chrome", 0xFF0A0A0B, 0xFF151517, 0xFF1E1E21, 0xFF323236, 0xFFF2F2F4, 0xFFA9A9B0, 0xFF707077, 0xFFD8DCE6, 0xFF111114},
    };

    public static int themeIndex(Context c) {
        int i = Vpx.prefs(c).getInt("theme", 0);
        return i >= 0 && i < THEMES.length ? i : 0;
    }

    public static void applyTheme(Context c) {
        Object[] t = THEMES[themeIndex(c)];
        BG = (Integer) t[1]; SURFACE = (Integer) t[2]; SURFACE2 = (Integer) t[3]; EDGE = (Integer) t[4];
        INK = (Integer) t[5]; MUTE = (Integer) t[6]; FAINT = (Integer) t[7]; ACCENT = (Integer) t[8]; ACCENT_INK = (Integer) t[9];
        // the controller ring (and hold-to-choose bar): the accent's opposite colour, bright, so it always stands out
        float[] hsv = new float[3];
        android.graphics.Color.colorToHSV(ACCENT, hsv);
        hsv[0] = (hsv[0] + 180f) % 360f;
        hsv[1] = Math.max(0.65f, hsv[1]);
        hsv[2] = 1f;
        Pad.RING = android.graphics.Color.HSVToColor(hsv);
    }

    /** In-game menu opacity, 10..100 (%). */
    /** The game menu's background opacity, 0..100 (only the background: text and controls stay solid). */
    public static int menuOpacity(Context c) { return Math.max(0, Math.min(100, Vpx.prefs(c).getInt("menuOpacity2", 50))); }

    public static int withAlpha(int color, int pct) { return (color & 0x00FFFFFF) | (Math.round(255 * pct / 100f) << 24); }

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
        b.setFocusable(true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(px(c, 38));
        b.setPadding(px(c, 14), 0, px(c, 14), 0);
        b.setBackground(round(on ? ACCENT : SURFACE2, on ? ACCENT : EDGE, px(c, 19), px(c, 1)));
        if (r != null) b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return b;
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(EDGE);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, px(c, 1))));
        return v;
    }

    public static void toast(Context c, String s) { Toast.makeText(c, s, Toast.LENGTH_SHORT).show(); }

    /**
     * A popup in the app's own style (same fonts, colours and buttons everywhere). buttons: label, action (null closes);
     * the first one is the main action. Returns the dialog.
     */
    public static android.app.Dialog popup(final Context c, String title, CharSequence message, View body, Object... buttons) {
        final android.app.Dialog d = new android.app.Dialog(c);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(c, 20), px(c, 18), px(c, 20), px(c, 16));
        col.setBackground(round(SURFACE, EDGE, px(c, 20), px(c, 1)));
        if (title != null) col.addView(text(c, title, 20, INK, true));
        if (message != null) {
            TextView m = text(c, message, 15, MUTE, false);
            m.setPadding(0, px(c, 6), 0, 0);
            col.addView(m);
        }
        if (body != null) {
            android.widget.ScrollView sv = new android.widget.ScrollView(c);
            sv.addView(body);
            col.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1) {{ topMargin = px(c, 10); }});
        }
        if (buttons.length > 0) {
            Flow row = new Flow(c);
            for (int i = 0; i < buttons.length; i += 2) {
                final Runnable r = (Runnable) buttons[i + 1];
                row.addView(button(c, (String) buttons[i], i == 0, new Runnable() { public void run() { d.dismiss(); if (r != null) r.run(); } }));
            }
            col.addView(row, fullWidth(c, 16));
        }
        Ui.MaxHeight cap = new Ui.MaxHeight(c);
        cap.addView(col, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        cap.setMax((int) (c.getResources().getDisplayMetrics().heightPixels * 0.86f));
        d.setContentView(cap);
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            d.getWindow().setLayout(Math.min(c.getResources().getDisplayMetrics().widthPixels - px(c, 24), px(c, 520)), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        Pad.prepare(col);
        d.show();
        return d;
    }

    public static void confirm(Context c, String title, String msg, String ok, final Runnable r) {
        popup(c, title, msg, null, ok, r, "Cancel", null);
    }

    /** An on/off switch drawn in the app's style (the platform switch is invisible in some themes). */
    public static final class ToggleView extends View {
        private boolean on;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        public ToggleView(Context c, boolean on) { super(c); this.on = on; setFocusable(false); }
        public void set(boolean v) { on = v; invalidate(); }
        public boolean on() { return on; }
        @Override protected void onMeasure(int ws, int hs) { setMeasuredDimension(px(getContext(), 52), px(getContext(), 30)); }
        @Override protected void onDraw(android.graphics.Canvas cv) {
            float w = getWidth(), h = getHeight(), r = h / 2;
            p.setColor(on ? ACCENT : 0xFF3A3F4A);
            cv.drawRoundRect(0, 0, w, h, r, r, p);
            p.setColor(on ? ACCENT_INK : 0xFFDADDE4);
            float cx = on ? w - r : r;
            cv.drawCircle(cx, r, r - px(getContext(), 4), p);
        }
    }

    /** A full-width row with a title, optional note and a toggle; tapping anywhere flips it. */
    public static View toggleRow(Context c, String title, String note, boolean on, final ToggleListener l) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(px(c, 52));
        row.setPadding(0, px(c, 8), 0, px(c, 8));
        LinearLayout tx = new LinearLayout(c);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(text(c, title, 16, INK, false));
        if (note != null) tx.addView(text(c, note, 13, MUTE, false));
        row.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final ToggleView tv = new ToggleView(c, on);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = px(c, 12);
        row.addView(tv, lp);
        row.setContentDescription(title);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { tv.set(!tv.on()); l.set(tv.on()); } });
        return row;
    }

    public interface ToggleListener { void set(boolean on); }

    /** A horizontally wrapping row (simple flow layout). */
    public static final class Flow extends ViewGroup {
        private final int gap;
        public Flow(Context c) { super(c); gap = px(c, 8); }
        @Override protected void onMeasure(int ws, int hs) {
            // honours its padding (a boxed row of chips isn't cut off at the edges)
            int full = MeasureSpec.getSize(ws), pl = getPaddingLeft(), pr = getPaddingRight(), pt = getPaddingTop(), pb = getPaddingBottom();
            int maxW = Math.max(0, full - pl - pr);
            int x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                measureChild(v, MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), hs);
                if (x > 0 && x + v.getMeasuredWidth() > maxW) { x = 0; y += rowH + gap; rowH = 0; }
                x += v.getMeasuredWidth() + gap;
                rowH = Math.max(rowH, v.getMeasuredHeight());
            }
            setMeasuredDimension(full, pt + y + rowH + pb);
        }
        @Override protected void onLayout(boolean ch, int l, int t, int r, int b) {
            int pl = getPaddingLeft(), pt = getPaddingTop();
            int maxW = r - l - pl - getPaddingRight(), x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                if (x > 0 && x + v.getMeasuredWidth() > maxW) { x = 0; y += rowH + gap; rowH = 0; }
                v.layout(pl + x, pt + y, pl + x + v.getMeasuredWidth(), pt + y + v.getMeasuredHeight());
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

    public static TextView stepBtn(Context c, String s, final Runnable r) {
        TextView b = text(c, s, 20, INK, true);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(px(c, 44));
        b.setMinHeight(px(c, 44));
        b.setBackground(round(SURFACE2, EDGE, px(c, 22), px(c, 1)));
        b.setContentDescription(s.equals("+") ? "Increase" : "Decrease");
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return b;
    }

    public static String ellipsize(String s, int n) { return s.length() <= n ? s : s.substring(0, n - 1) + "…"; }
    public static boolean empty(String s) { return TextUtils.isEmpty(s); }
    public static int alpha(int c, int a) { return (c & 0x00FFFFFF) | (a << 24); }
    public static int rgb(int r, int g, int b) { return Color.rgb(r, g, b); }

    /** The standard touch feedback for a tappable row. */
    public static android.graphics.drawable.Drawable ripple(Context c) {
        android.util.TypedValue tv = new android.util.TypedValue();
        c.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        try { return c.getResources().getDrawable(tv.resourceId, c.getTheme()); } catch (Exception e) { return null; }
    }
}
