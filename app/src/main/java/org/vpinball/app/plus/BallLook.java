package org.vpinball.app.plus;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/**
 * The ball's look: a pattern (or your own picture) wrapped on the ball, and a decal on top. Uses the engine's
 * Player.OverwriteBallImage / BallImage / DecalImage settings; a change shows the next time a table starts.
 */
public final class BallLook {
    private BallLook() {}

    static final int REQ_BALL = 7301, REQ_DECAL = 7302;
    static final String[] PATTERNS = {
        "70s_floral", "80s_memphis", "animal_print", "checkerboard", "circuit_board", "comic_pop", "confetti_dots", "cosmic_swirl",
        "cute_monsters", "cyber_hex", "disco_mosaic", "donut_dessert", "galaxy", "graffiti", "holographic_swirl", "houndstooth",
        "lava_cracks", "liquid_metal", "mermaid_scales", "painted_wood", "paisley", "quilt_patchwork", "rainbow_chevron", "sprinkles",
        "stained_glass", "stars_stripes", "steampunk_gears", "tartan_plaid", "tie_dye", "tribal_geometric", "tropical_leaves"};

    static String nice(String id) {
        String s = id.replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    static File dir(Context c) { File d = new File(c.getFilesDir(), "ball"); d.mkdirs(); return d; }

    /** What is chosen: "" (the table's own), a pattern id, or "own". */
    static String chosen(Context c, boolean decal) { return Vpx.prefs(c).getString(decal ? "ballDecalPick" : "ballPick", ""); }

    /** Settings card for the library's Settings tab. */
    public static View card(final Activity a) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(Ui.text(a, "The ball image wraps around the ball and rolls with it. The decal is a picture that stays in view on the ball as it moves. Changes show the next time a table starts.", 13, Ui.MUTE, false));
        col.addView(row(a, false), Ui.fullWidth(a, 8));
        col.addView(row(a, true), Ui.fullWidth(a, 8));
        return col;
    }

    static View row(final Activity a, final boolean decal) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.px(a, 12), Ui.px(a, 10), Ui.px(a, 12), Ui.px(a, 10));
        box.setBackground(Ui.round(Ui.SURFACE2, Ui.EDGE, Ui.px(a, 12), Ui.px(a, 1)));
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        ImageView img = new ImageView(a);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        String pick = chosen(a, decal);
        Bitmap b = thumb(a, pick, decal);
        if (b != null) img.setImageBitmap(b);
        img.setBackground(Ui.round(0xFF333333, Ui.EDGE, Ui.px(a, 22), Ui.px(a, 1)));
        img.setClipToOutline(true);
        r.addView(img, new LinearLayout.LayoutParams(Ui.px(a, 44), Ui.px(a, 44)));
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(Ui.px(a, 12), 0, 0, 0);
        t.addView(Ui.text(a, decal ? "Ball decal" : "Ball image", 15, Ui.INK, true));
        t.addView(Ui.text(a, pick.length() == 0 ? (decal ? "None (the table's own)" : "The table's own ball") : pick.equals("own") ? "Your picture" : nice(pick), 13, Ui.MUTE, false));
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        box.addView(r);
        Ui.Flow btns = new Ui.Flow(a);
        if (!decal) btns.addView(Ui.chip(a, "Choose a pattern", false, new Runnable() { public void run() { chooser(a); } }));
        btns.addView(Ui.chip(a, "Use my own picture…", false, new Runnable() { public void run() { pickOwn(a, decal); } }));
        if (pick.length() > 0) btns.addView(Ui.chip(a, decal ? "Remove" : "Use the table's own", false, new Runnable() { public void run() { apply(a, decal, ""); } }));
        box.addView(btns, Ui.fullWidth(a, 8));
        return box;
    }

    static void pickOwn(Activity a, boolean decal) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try { a.startActivityForResult(i, decal ? REQ_DECAL : REQ_BALL); } catch (Exception e) { Ui.toast(a, "No picture picker found"); }
    }

    static Bitmap thumb(Context c, String pick, boolean decal) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 4;
            if (pick.equals("own")) return BitmapFactory.decodeFile(new File(dir(c), decal ? "own_decal.png" : "own_ball.png").getPath(), o);
            if (pick.length() == 0) return null;
            InputStream in = c.getAssets().open("balls/" + pick + ".jpg");
            try { return BitmapFactory.decodeStream(in, null, o); } finally { in.close(); }
        } catch (Exception e) { return null; }
    }

    /** Pattern presets, for the ball image only. */
    static void chooser(final Activity a) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        final Ui.Flow grid = new Ui.Flow(a);
        final String cur = chosen(a, false);
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        for (final String p : PATTERNS) grid.addView(tile(a, p, nice(p), p.equals(cur), new Runnable() { public void run() {
            if (dlg[0] != null) dlg[0].dismiss();
            apply(a, false, p);
        } }));
        col.addView(grid);
        dlg[0] = Ui.popup(a, "Ball pattern", null, col, "Close", null);
    }

    static View tile(Activity a, String pattern, String label, boolean on, final Runnable r) {
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setPadding(Ui.px(a, 6), Ui.px(a, 6), Ui.px(a, 6), Ui.px(a, 6));
        t.setBackground(Ui.round(Ui.SURFACE2, on ? Ui.ACCENT : Ui.EDGE, Ui.px(a, 12), Ui.px(a, on ? 2 : 1)));
        ImageView img = new ImageView(a);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (pattern != null) { Bitmap b = thumb(a, pattern, false); if (b != null) img.setImageBitmap(b); }
        else img.setBackgroundColor(0xFF2A2A2A);
        img.setBackground(Ui.round(0xFF2A2A2A, 0x00000000, Ui.px(a, 30), 0));
        img.setClipToOutline(true);
        t.addView(img, new LinearLayout.LayoutParams(Ui.px(a, 60), Ui.px(a, 60)));
        TextView l = Ui.text(a, label, 11, Ui.INK, false);
        l.setGravity(Gravity.CENTER);
        l.setMaxLines(2);
        t.addView(l, new LinearLayout.LayoutParams(Ui.px(a, 76), ViewGroup.LayoutParams.WRAP_CONTENT));
        t.setFocusable(true);
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return t;
    }

    /** Copies the choice to a file the engine can read and sets the engine's ball settings. */
    static void apply(Activity a, boolean decal, String pick) {
        try {
            String n = decal ? "decal" : "ball";
            new File(dir(a), n + ".png").delete();
            new File(dir(a), n + ".jpg").delete();
            if (pick.equals("own")) copy(new java.io.FileInputStream(new File(dir(a), "own_" + n + ".png")), new File(dir(a), n + ".png"));
            else if (pick.length() > 0) copy(a.getAssets().open("balls/" + pick + ".jpg"), new File(dir(a), n + ".jpg"));
            Vpx.prefs(a).edit().putString(decal ? "ballDecalPick" : "ballPick", pick).apply();
            syncEngine(a);
            Ui.toast(a, "Saved. It shows the next time a table starts.");
        } catch (Exception e) {
            Ui.toast(a, "Couldn't set that picture: " + e.getMessage());
        }
        if (a instanceof HomeActivity) { HomeActivity h = (HomeActivity) a; h.show(h.tab); }
    }

    /** Puts the choices into the engine's settings (also at app start, in case they were reset). */
    public static void syncEngine(Context c) {
        try {
            // what the player calls the ball image wraps around the ball and rolls with it: in the engine that's the
            // ball decal (drawn as a picture, see the engine patch). The player's decal stays facing the viewer: in the
            // engine that's the ball's image (sphere mapped). With only a rolling image, a dark shaded ball sits under
            // it so the picture shows in full colour.
            File skin = new File(dir(c), "ball.png"), still = new File(dir(c), "decal.png");
            if (!skin.isFile()) skin = new File(dir(c), "ball.jpg");
            if (!still.isFile()) still = new File(dir(c), "decal.jpg");
            boolean any = skin.isFile() || still.isFile();
            String envPath = "";
            if (still.isFile()) envPath = still.getPath();
            else if (skin.isFile()) envPath = darkBall(c).getPath();
            org.vpinball.app.jni.VPinballJNI jni = Engine.jni;
            jni.VPinballSaveValueBool("Player", "OverwriteBallImage", any);
            jni.VPinballSaveValueString("Player", "BallImage", envPath);
            jni.VPinballSaveValueString("Player", "DecalImage", skin.isFile() ? skin.getPath() : "");
        } catch (Throwable ignored) {}
    }

    /** A plain dark, softly shaded ball (sphere map), under a rolling picture. */
    static File darkBall(Context c) throws java.io.IOException {
        File f = new File(dir(c), "under.png");
        if (f.isFile()) return f;
        int n = 256;
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas cv = new android.graphics.Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setShader(new android.graphics.RadialGradient(n * 0.4f, n * 0.35f, n * 0.75f, new int[]{0xFF3A3A3A, 0xFF141414, 0xFF050505},
                new float[]{0f, 0.6f, 1f}, android.graphics.Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, n, n, p);
        OutputStream o = new FileOutputStream(f);
        b.compress(Bitmap.CompressFormat.PNG, 100, o);
        o.close();
        return f;
    }

    /** A picture chosen with "Your picture…". */
    public static boolean onResult(Activity a, int req, int res, Intent data) {
        if (req != REQ_BALL && req != REQ_DECAL) return false;
        if (res != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        boolean decal = req == REQ_DECAL;
        try {
            // scaled to at most 1024 px, saved as PNG (keeps transparency for decals)
            InputStream in = a.getContentResolver().openInputStream(data.getData());
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(in, null, o);
            in.close();
            int s = 1;
            while (Math.max(o.outWidth, o.outHeight) / s > 2048) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            in = a.getContentResolver().openInputStream(data.getData());
            Bitmap b = BitmapFactory.decodeStream(in, null, o);
            in.close();
            if (b == null) throw new Exception("not a picture");
            int max = Math.max(b.getWidth(), b.getHeight());
            if (max > 1024) b = Bitmap.createScaledBitmap(b, b.getWidth() * 1024 / max, b.getHeight() * 1024 / max, true);
            OutputStream out = new FileOutputStream(new File(dir(a), decal ? "own_decal.png" : "own_ball.png"));
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.close();
            apply(a, decal, "own");
        } catch (Exception e) {
            Ui.toast(a, "Couldn't use that picture: " + e.getMessage());
        }
        return true;
    }

    static void copy(InputStream in, File out) throws java.io.IOException {
        OutputStream o = new FileOutputStream(out);
        try {
            byte[] b = new byte[1 << 15];
            int k;
            while ((k = in.read(b)) > 0) o.write(b, 0, k);
        } finally { o.close(); in.close(); }
    }

    static String lower(String s) { return s.toLowerCase(Locale.US); }
}
