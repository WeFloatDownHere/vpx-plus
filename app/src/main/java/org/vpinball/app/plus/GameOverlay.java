package org.vpinball.app.plus;

import android.app.Activity;
import android.app.Application;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;

/**
 * Everything on top of a running table:
 *  - the DMD: drag anywhere, drag a corner or pinch to resize, tap for its options;
 *  - one game menu (Back, or the top-right corner) with tabs: Game, DMD, This table, All tables;
 *  - large-screen fixes and a one-time restart offer when the screen really changes size.
 */
public final class GameOverlay {
    private static final String TAG = "VpxPlusOverlay";
    static final int TAB_GAME = 0, TAB_DMD = 1, TAB_TABLE = 2, TAB_ALL = 3, TAB_FEEL = 4;
    /** The tabs in the order shown: Game, Table (lights, nudge, difficulty), DMD, View, Settings. */
    static final int[] TAB_ORDER = {TAB_GAME, TAB_FEEL, TAB_DMD, TAB_TABLE, TAB_ALL};

    private static GameOverlay current;

    private final Activity act;
    private final SharedPreferences prefs;
    private final String table;
    private final float dp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final long startedAt = SystemClock.uptimeMillis();
    private FrameLayout layer;
    private DmdView dmd;
    private TextView menuPill;
    private FrameLayout sheet;
    private int menuTab = TAB_GAME;
    private ScrollView menuScroll;
    private View restartBanner;
    private boolean pendingRestart;
    private volatile boolean polling;
    private Thread poller;
    private volatile String rom = "";
    private volatile int[] levelCache;
    private volatile int frameW, frameH;
    private volatile long frames;
    private boolean hidden, locked, gotFrame, overlayEnabled;
    private int unlit;
    // service (coin door)
    private volatile String system;
    private LinearLayout serviceBar;
    private boolean doorOpen;
    // resize detection
    private String boundsAtStart;
    private boolean resizeAsked, resizeDeclined;

    // ================================================================== entry points (PlayActivity)
    public static GameOverlay attach(final Activity a, String table) {
        try {
            current = new GameOverlay(a, table);
            current.install();
        } catch (Throwable e) {
            Log.w(TAG, "overlay failed", e);
        }
        return current;
    }

    /** Back: closes what is open, otherwise opens the menu. */
    public boolean onKey(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_BACK) return false;
        if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) openMenuFromBack();
        return true;
    }

    public void openMenuFromBack() {
        if (sheet != null) closeSheet();
        else if (serviceBar != null) closeService();
        else openMenu(TAB_GAME);
    }

    /** The table is on screen: restore this table's saved point of view and start showing the DMD. */
    public void onTableReady() {
        tableReady = true;
        ui.postDelayed(romFailCheck, 4000);
        // a table without a DMD has no DMD guide: go on to controller / touch after a moment
        ui.postDelayed(new Runnable() { public void run() { if (!revealed) afterGuides(); } }, 3000);
        applySavedLight();
        ui.postDelayed(romFailCheck, 12000);
        ui.postDelayed(new Runnable() { public void run() { setupTip(); } }, 6000);
        ui.post(rumbleFollow);
        // this version adds Square / X = Extra ball / Buy-in to the controller layout: put the layout in place once
        if (!prefs.getBoolean("padLayoutV8", false) && hasPad()) {
            try { org.vpinball.app.jni.VPlusJNI.SetControllerLayout(prefs.getBoolean("padTriggerFlippers", false), true); } catch (Throwable ignored) {}
            prefs.edit().putBoolean("padLayoutV8", true).apply();
        }
        float[] sv0 = new float[13];
        try { if (org.vpinball.app.jni.VPlusJNI.GetView(sv0)) startView = sv0; } catch (Throwable ignored) {}
        float[] saved = savedView();
        if (saved != null) {
            for (int i = 0; i < saved.length; i++) org.vpinball.app.jni.VPlusJNI.SetView(i, saved[i]);
            ui.postDelayed(new Runnable() { public void run() { org.vpinball.app.jni.VPlusJNI.EndViewEdit(); } }, 400);
        }
        startPolling();
        if (!prefs.getBoolean("padLayoutV7", false) && hasPad()) {
            // controllers set up by an earlier version get the VPX Plus layout (flippers on L1 / R1) once
            prefs.edit().putBoolean("padLayoutV7", true).apply();
            org.vpinball.app.jni.VPlusJNI.SetControllerLayout(prefs.getBoolean("padTriggerFlippers", false), true);
        }
        ui.post(revealCheck);
    }

    // ================================================================== setup
    private final HighScores.Watch scores;
    private long logStart = -1;
    private boolean romFailShown;

    /** The machine didn't start (missing or broken ROM): say which ROM, and remove it if VPX Plus downloaded it. */
    private final Runnable romFailCheck = new Runnable() { public void run() {
        if (romFailShown || act.isFinishing()) return;
        new Thread(new Runnable() { public void run() {
            java.io.File log = Vpx.engineLog(act);
            if (log == null || logStart < 0 || log.length() <= logStart) return;
            String text;
            try {
                java.io.RandomAccessFile f = new java.io.RandomAccessFile(log, "r");
                long len = Math.min(log.length() - logStart, 512 * 1024);
                f.seek(log.length() - len);
                byte[] b = new byte[(int) len];
                f.readFully(b);
                f.close();
                text = new String(b, "UTF-8");
            } catch (Exception e) { return; }
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)failed to start emulation of rom '([^']+)'").matcher(text);
            if (!m.find()) return;
            final String bad = m.group(1).toLowerCase(java.util.Locale.US);
            Meta.addRom(act, Vpx.tableFile(act, table), bad);
            final boolean have = Vpx.romZip(act, bad) != null;
            final boolean removed = have && RomFetch.removeBad(act, bad, "the machine couldn't start with it");
            ui.post(new Runnable() { public void run() {
                if (romFailShown || act.isFinishing()) return;
                romFailShown = true;
                String msg = removed ? "The downloaded " + bad + ".zip didn't work, so it was removed. Quit, then press Play to get it again (or add the file yourself)."
                        : have ? "The machine couldn't start with " + bad + ".zip. It may be damaged or a different version. Quit to replace it."
                        : "The machine needs the ROM " + bad + ".zip, which isn't installed. Quit, then press Play to get it.";
                Ui.popup(act, "The machine couldn't start", msg, null,
                        "Quit table", new Runnable() { public void run() { quit(false); } }, "Stay", null);
            } });
        } }, "RomFail").start();
    } };

    private GameOverlay(Activity a, String table) {
        act = a;
        this.table = table;
        prefs = Vpx.prefs(a);
        dp = a.getResources().getDisplayMetrics().density;
        java.io.File lg = Vpx.engineLog(a);
        logStart = lg != null ? lg.length() : 0;
        rom = "";
        scores = new HighScores.Watch(a);
        scores.setTitle(Meta.info(a, table).name);
        scores.onGameEnded = new Runnable() { public void run() {
            final HighScores.Game g = scores.last;
            if (g == null) return;
            final List<Integer> best = HighScores.newBests(act, g);
            if (best.isEmpty()) {
                if (sheet == null && serviceBar == null) toast("Game over. Menu ▸ Submit score to post it.");
                return;
            }
            // a new personal best: congratulate and offer to save it, once the final score is on the display
            ui.postDelayed(new Runnable() { public void run() {
                if (scores.last != g || !g.open()) return;
                if (sheet != null || serviceBar != null) { toast("New personal best! Menu ▸ Submit score to save it."); return; }
                scores.snapshot(g);
                showSubmit(g, best.get(0));
            } }, 3500);
        } };
        hidden = prefs.contains("ovHidden:" + table) ? prefs.getBoolean("ovHidden:" + table, false) : prefs.getBoolean("ovHiddenAll", false);
        locked = prefs.getBoolean("dmdLocked", false);
        unlit = prefs.getInt("dmdUnlit", 60);
        overlayEnabled = DmdPanel.overlayFor(a, table);
    }

    private int px(float v) { return (int) (v * dp + 0.5f); }

    /** A controller connected while playing: give it the VPX Plus layout and show what each button does. */
    private final android.hardware.input.InputManager.InputDeviceListener padListener = new android.hardware.input.InputManager.InputDeviceListener() {
        public void onInputDeviceAdded(final int id) {
            ui.postDelayed(new Runnable() { public void run() {
                InputDevice d = InputDevice.getDevice(id);
                if (d == null || !Pad.isPad(d)) return;
                Pad.remember(d);
                String name = d.getName() == null ? "Controller" : d.getName();
                if (!prefs.getBoolean("padSeen:" + name, false)) {
                    prefs.edit().putBoolean("padSeen:" + name, true).apply();
                    if (tableReady) org.vpinball.app.jni.VPlusJNI.SetControllerLayout(prefs.getBoolean("padTriggerFlippers", false), true);
                }
                padConnected(name, d);
            } }, 1200);
        }
        public void onInputDeviceRemoved(int id) {
            ui.postDelayed(new Runnable() { public void run() { padLost(); } }, 900);
        }
        public void onInputDeviceChanged(int id) {}
    };

    private void install() {
        try {
            android.hardware.input.InputManager im = (android.hardware.input.InputManager) act.getSystemService(Context.INPUT_SERVICE);
            if (im != null) im.registerInputDeviceListener(padListener, ui);
        } catch (Throwable ignored) {}
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                WindowManager.LayoutParams lp = act.getWindow().getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                act.getWindow().setAttributes(lp);
            }
        } catch (Throwable ignored) {}

        layer = new FrameLayout(act) {
            @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
                super.onSizeChanged(w, h, ow, oh);
                ui.post(new Runnable() { public void run() { applyLayout(); scheduleResizeCheck(); } });
            }
        };

        dmd = new DmdView(act);
        dmd.setDots(prefs.getInt("dmdDots", DmdView.DOTS_ROUND));
        dmd.setBackgroundAlpha(prefs.getBoolean("dmdSeeThrough", false) ? 90 : 255);
        dmd.setVisibility(View.GONE);
        dmd.setContentDescription("DMD. Drag to move, drag a corner or pinch to resize.");
        dmd.setOnTouchListener(new DmdTouch());
        layer.addView(dmd, new FrameLayout.LayoutParams(px(320), px(80)));

        menuPill = Ui.text(act, "☰  Menu", 14, Color.WHITE, true);
        menuPill.setGravity(Gravity.CENTER);
        menuPill.setBackground(Ui.round(Ui.withAlpha(Ui.SURFACE, 70), Ui.withAlpha(Ui.ACCENT, 70), px(20), px(1)));
        menuPill.setPadding(px(16), 0, px(16), 0);
        menuPill.setAlpha(0.9f);
        menuPill.setContentDescription("Game menu");
        menuPill.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { if (sheet == null) openMenu(TAB_GAME); else closeSheet(); } });
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(40), Gravity.TOP | Gravity.END);
        plp.setMargins(0, px(10), px(10), 0);
        layer.addView(menuPill, plp);

        act.addContentView(layer, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ui.postDelayed(new Runnable() { public void run() { if (sheet == null) menuPill.animate().alpha(0.45f).setDuration(600).start(); } }, 6000);

        new Thread(new Runnable() { public void run() {
            try {
                java.io.File td = Vpx.tablesDir(act);
                java.io.File f = td == null ? null : new java.io.File(td, table + ".vpx");
                if (f != null && f.isFile()) {
                    String r = Meta.cachedRom(act, f);
                    if (r == null) r = Meta.scanRom(act, f);
                    if (r != null) { rom = r; colourGen++; }
                }
                system = f != null && f.isFile() ? Service.systemFor(act, f, rom) : "";
            } catch (Throwable t) { system = ""; }
            ui.post(revealCheck);
            ui.post(new Runnable() { public void run() { scores.start(rom); syncPackChoice(); } });
        } }, "SystemScan").start();
    }

    private void showSubmit(HighScores.Game g) { showSubmit(g, -1); }

    private void showSubmit(HighScores.Game g, int bestPlayer) {
        final Ui.MaxHeight card = card();
        ScrollView sv = new ScrollView(act);
        sv.addView(HighScores.submitCard(act, g, new Runnable() { public void run() { closeSheet(); } }, bestPlayer));
        card.addView(sv);
        menuCard = null;
        menuBodyHolder = null;
        showSheet(card);
    }

    public void shutdown() {
        scores.keepLast();
        scores.stop();
        try {
            android.hardware.input.InputManager im = (android.hardware.input.InputManager) act.getSystemService(Context.INPUT_SERVICE);
            if (im != null) im.unregisterInputDeviceListener(padListener);
        } catch (Throwable ignored) {}
        polling = false;
        ui.removeCallbacksAndMessages(null);
        if (current == this) current = null;
    }

    private boolean tableReady;

    /** Reads DMD frames straight from the engine (VPlusJNI), about 60 times a second. */
    private void startPolling() {
        if (!overlayEnabled || polling) return;
        polling = true;
        poller = new Thread(new Runnable() { public void run() {
            int[] buf = new int[512 * 128], info = new int[4], lv = new int[512 * 128], out = new int[512 * 128];
            int misses = 0;
            while (polling) {
                int r;
                try { r = org.vpinball.app.jni.VPlusJNI.GetDmdFrame(buf, info); } catch (Throwable t) { r = -1; }
                if (r == 1) {
                    misses = 0;
                    int w = info[0], h = info[1], n = w * h;
                    if (info[2] == 0) {
                        for (int i = 0; i < n; i++) lv[i] = (buf[i] * 15 + 127) / 255;
                        paint(rom, DmdColors.DEFAULT_COLOR, lv, w, h, out);
                        onFrame(w, h, out);
                    } else {
                        colourFrame = true;
                        onFrame(w, h, buf);
                    }
                } else if (r < 0 && gotFrame && ++misses > 120) {
                    misses = 0;
                    onDisconnected();
                }
                try { Thread.sleep(16); } catch (InterruptedException e) { return; }
            }
        } }, "DmdPoll");
        poller.start();
    }

    private volatile boolean colourFrame;

    // ================================================================== frames
    /** Bumped whenever a colour setting changes, so the per-frame path doesn't read preferences. */
    private volatile int colourGen;
    private int lookGen = -1, lookEngine;
    private String lookRom;
    private DmdColors.Look look;
    // last frame's levels, so animated colour effects keep moving between engine frames
    private final Object lastLock = new Object();
    private int[] lastLv = new int[256 * 64];
    private int lastW, lastH, lastEngine;
    private final int[] animOut = new int[256 * 64];

    private DmdColors.Look lookFor(String r, int engineColor) {
        if (look == null || lookGen != colourGen || lookEngine != engineColor || !r.equals(lookRom)) {
            DmdColors.Look l = DmdColors.resolve(act, table, r);
            if (l.engineDefault) l.color = engineColor;
            look = l; lookGen = colourGen; lookEngine = engineColor; lookRom = r;
            ui.post(new Runnable() { public void run() { scheduleAnim(); } });
        }
        return look;
    }

    private void paint(String r, int engineColor, int[] lv15, int w, int h, int[] out) {
        DmdColors.Look l = lookFor(rom == null ? "" : rom, engineColor);
        DmdColors.paint(l, unlit, lv15, w, h, out, SystemClock.uptimeMillis());
        synchronized (lastLock) {
            System.arraycopy(lv15, 0, lastLv, 0, w * h);
            lastW = w; lastH = h; lastEngine = engineColor;
        }
    }

    private final Runnable anim = new Runnable() {
        public void run() {
            DmdColors.Look l = look;
            if (l == null || !l.animated() || !gotFrame || colourFrame) return;
            int w, h;
            synchronized (lastLock) {
                w = lastW; h = lastH;
                if (w > 0) DmdColors.paint(l, unlit, lastLv, w, h, animOut, SystemClock.uptimeMillis());
            }
            if (w > 0) dmd.setFrame(w, h, animOut);
            ui.postDelayed(this, 40);
        }
    };

    private void scheduleAnim() {
        ui.removeCallbacks(anim);
        DmdColors.Look l = look;
        if (l != null && l.animated()) ui.postDelayed(anim, 40);
    }

    private void onFrame(int w, int h, int[] argb) {
        frames++;
        boolean newSize = w != frameW || h != frameH;
        frameW = w; frameH = h;
        dmd.setFrame(w, h, argb);
        scores.frame(w, h, argb);

        if (!gotFrame || newSize) {
            final boolean first = !gotFrame;
            gotFrame = true;
            ui.post(new Runnable() { public void run() {
                // our DMD has a picture: hide the table's own copy. Tables whose DMD never reaches us keep theirs.
                if (first) syncTableDmd();
                applyLayout();
                ui.removeCallbacks(revealCheck);
                ui.post(revealCheck);
            } });
        }
    }

    private boolean revealed, holdForSetup, setupResetDone;

    /**
     * The DMD appears only once the table has finished loading (engine progress screens closed) and, on a machine's
     * very first start, after its factory setup has been cleared.
     */
    private final Runnable revealCheck = new Runnable() {
        public void run() {
            if (hidden) return;
            // hidden until the table actually sends a picture: tables without a DMD (segment displays, reels) never show it
            if (!gotFrame) return;
            boolean engineBusy;
            try { engineBusy = org.vpinball.app.jni.VPlusJNI.EngineUiOpen(); } catch (Throwable t) { engineBusy = false; }
            if (!tableReady || holdForSetup || engineBusy) { ui.postDelayed(this, 250); return; }
            if (dmd.getVisibility() != View.VISIBLE) {
                if (!gotFrame) { int[] blank = new int[128 * 32]; java.util.Arrays.fill(blank, 0xFF140804); dmd.setFrame(128, 32, blank); applyLayout(); }
                dmd.setAlpha(0f);
                dmd.setVisibility(View.VISIBLE);
                dmd.animate().alpha(1f).setDuration(350).start();
            }
            if (!revealed) {
                revealed = true;
                if (!prefs.getBoolean("dmdTutorial1", false) && !locked) ui.postDelayed(new Runnable() { public void run() { showTutorial(); } }, 250);
                else afterGuides();
            }
        }
    };


    private void onDisconnected() {
        ui.post(new Runnable() { public void run() { gotFrame = false; dmd.setVisibility(View.GONE); syncTableDmd(); } });
    }

    // ================================================================== layout
    private String orient() {
        return act.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? "land" : "port";
    }

    private float[] loadLayout() {
        String s = prefs.getString("dmdLay:" + table + ":" + orient(), null);
        if (s == null) s = prefs.getString("dmdLay:*:" + orient(), null);
        if (s != null) {
            try {
                String[] p = s.split(",");
                return new float[]{Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2])};
            } catch (Exception ignored) {}
        }
        // just below the top 10% of the screen, where the game's Credit and Extra Ball touch areas are
        return orient().equals("land") ? new float[]{0.015f, 0.11f, 0.24f} : new float[]{0.02f, 0.105f, 0.38f};
    }

    private void saveLayout(boolean forAll) {
        int W = layer.getWidth(), H = layer.getHeight();
        if (W == 0 || H == 0) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) dmd.getLayoutParams();
        String v = String.format(Locale.US, "%.4f,%.4f,%.4f", lp.leftMargin / (float) W, lp.topMargin / (float) H, lp.width / (float) W);
        SharedPreferences.Editor e = prefs.edit().putString("dmdLay:" + table + ":" + orient(), v);
        if (forAll) e.putString("dmdLay:*:" + orient(), v);
        e.apply();
    }

    private void applyLayout() {
        if (layer == null || layer.getWidth() == 0) return;
        int W = layer.getWidth(), H = layer.getHeight();
        if (dmd.getVisibility() == View.VISIBLE || gotFrame) {
            float[] l = loadLayout();
            place(l[0] * W, l[1] * H, l[2] * W);
        }
    }

    private void place(float left, float top, float width) {
        int W = layer.getWidth(), H = layer.getHeight();
        if (W == 0 || H == 0) return;
        float aspect = dmd.frameAspect();
        width = Math.max(px(96), Math.min(width, W));
        float height = width / aspect;
        if (height > H) { height = H; width = height * aspect; }
        left = Math.max(0, Math.min(left, W - width));
        top = Math.max(0, Math.min(top, H - height));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) dmd.getLayoutParams();
        lp.width = Math.round(width);
        lp.height = Math.round(height);
        lp.leftMargin = Math.round(left);
        lp.topMargin = Math.round(top);
        lp.gravity = Gravity.TOP | Gravity.START;
        dmd.setLayoutParams(lp);
    }

    private void resetLayout() {
        prefs.edit().remove("dmdLay:" + table + ":" + orient()).apply();
        applyLayout();
    }

    // ================================================================== resize (fold / unfold / rotate)
    /**
     * Fixes the repeating prompt: the old check compared view sizes, which also change when system bars
     * show or hide, and re-armed itself after every prompt. Now it compares the real window bounds,
     * waits for them to settle, and asks at most once per game (never again after "Keep playing").
     */
    private String bounds() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                Rect r = act.getWindowManager().getCurrentWindowMetrics().getBounds();
                return r.width() + "x" + r.height();
            }
        } catch (Throwable ignored) {}
        Configuration c = act.getResources().getConfiguration();
        return c.screenWidthDp + "x" + c.screenHeightDp;
    }

    private final Runnable resizeCheck = new Runnable() {
        public void run() {
            String now = bounds();
            if (boundsAtStart == null) { boundsAtStart = now; return; }
            if (now.equals(boundsAtStart)) return;
            if (SystemClock.uptimeMillis() - startedAt < 4000) { boundsAtStart = now; return; } // still starting up
            boundsAtStart = now;
            // the screen changed shape (folded / unfolded, split screen): have the game lay the table out again
            // for the new shape, twice in case Android hands over the new size a little late
            resyncEngine();
            ui.postDelayed(new Runnable() { public void run() { resyncEngine(); applyLayout(); } }, 900);
            applyLayout();
        }
    };

    /** The device was folded / unfolded: check the new size soon (and again a bit later). */
    void screenChanged() {
        ui.postDelayed(resizeCheck, 250);
        ui.postDelayed(resizeCheck, 1200);
    }

    private void resyncEngine() {
        View root = act.getWindow().getDecorView();
        try { org.vpinball.app.jni.VPlusJNI.Resync(root.getWidth(), root.getHeight()); } catch (Throwable ignored) {}
    }

    private void scheduleResizeCheck() {
        ui.removeCallbacks(resizeCheck);
        ui.postDelayed(resizeCheck, 1500);
    }

    // ================================================================== DMD touch
    private final class DmdTouch implements View.OnTouchListener {
        final int slop = ViewConfiguration.get(act).getScaledTouchSlop();
        float downX, downY, l0, t0, w0, h0, pinch0;
        int corner;
        boolean moved, pinching;
        long downAt;

        public boolean onTouch(View v, MotionEvent e) {
            if (locked || sheet != null) return false;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) dmd.getLayoutParams();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    downX = e.getRawX(); downY = e.getRawY(); downAt = SystemClock.uptimeMillis();
                    l0 = lp.leftMargin; t0 = lp.topMargin; w0 = lp.width; h0 = lp.height;
                    float k = Math.min(px(44), Math.min(v.getWidth(), v.getHeight()) * 0.45f);
                    boolean left = e.getX() < k, right = e.getX() > v.getWidth() - k;
                    boolean top = e.getY() < k, bottom = e.getY() > v.getHeight() - k;
                    corner = top && left ? 1 : top && right ? 2 : bottom && left ? 3 : bottom && right ? 4 : 0;
                    moved = false; pinching = false;
                    dmd.setHandles(true);
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (e.getPointerCount() == 2) {
                        pinching = true; moved = true;
                        pinch0 = spread(e);
                        l0 = lp.leftMargin; t0 = lp.topMargin; w0 = lp.width; h0 = lp.height;
                    }
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (pinching && e.getPointerCount() >= 2) {
                        float f = spread(e) / Math.max(1f, pinch0);
                        float nw = w0 * f, nh = nw / dmd.frameAspect();
                        place(l0 + w0 / 2 - nw / 2, t0 + h0 / 2 - nh / 2, nw);
                        return true;
                    }
                    if (pinching) return true;
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (!moved && Math.hypot(dx, dy) < slop) return true;
                    moved = true;
                    float a = dmd.frameAspect();
                    switch (corner) {
                        case 4: { float nw = w0 + Math.max(dx, dy * a); place(l0, t0, nw); break; }
                        case 3: { float nw = w0 + Math.max(-dx, dy * a); place(l0 + w0 - nw, t0, nw); break; }
                        case 2: { float nw = w0 + Math.max(dx, -dy * a); place(l0, t0 + h0 - nw / a, nw); break; }
                        case 1: { float nw = w0 + Math.max(-dx, -dy * a); place(l0 + w0 - nw, t0 + h0 - nw / a, nw); break; }
                        default: place(l0 + dx, t0 + dy, w0);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    dmd.setHandles(false);
                    // a tap never opens the menu (only the Menu button does), so moving the DMD can't open it by accident
                    if (moved) saveLayout(false); else dmd.flashHandles();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dmd.setHandles(false);
                    saveLayout(false);
                    return true;
            }
            return true;
        }

        float spread(MotionEvent e) {
            return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
        }
    }

    // ================================================================== the menu
    private Ui.MaxHeight menuCard;
    private FrameLayout menuBodyHolder;
    private final TextView[] tabViews = new TextView[5];
    private String settingsPage = "";   // "" or "controls" inside the Settings tab

    /** Opens the menu on a tab; when it is already open only the content below the tabs changes, so nothing jumps. */
    private void openMenu(int tab) {
        menuTab = tab;
        pauseGame(true);
        if (sheet != null && menuCard != null && menuCard.getParent() == sheet) {
            fillMenuBody();
            fitMenu();
            return;
        }
        showSheet(buildMenu());
    }

    private boolean pausedByMenu;

    /** Pauses the table (physics, timers, music) while the menu is open. */
    private void pauseGame(boolean pause) {
        if (pause == pausedByMenu || !tableReady) return;
        try { org.vpinball.app.jni.VPlusJNI.SetPaused(pause); } catch (Throwable t) { Log.w(TAG, "pause", t); }
        pausedByMenu = pause;
    }

    private void showSheet(View card) {
        controllerDiagram = null;
        pauseGame(true);
        if (sheet != null) layer.removeView(sheet);
        menuPill.animate().alpha(0.95f).setDuration(150).start();
        sheet = new FrameLayout(act);
        sheet.setClickable(true);
        sheet.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { closeSheet(); } });
        int W = layer.getWidth();
        int w = Math.min(px(580), W - px(20));
        // the menu always sits at the same spot (top centre), whatever the tab
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        clp.topMargin = px(56);
        sheet.addView(card, clp);
        layer.addView(sheet, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        fitMenu();
        Pad.prepare(card);
        if (hasPad()) card.post(new Runnable() { public void run() { Pad.focusFirst(menuBodyHolder != null ? menuBodyHolder : sheet); } });
    }

    /** Sizes the open card: fixed height for menu tabs (so tabs never move); the View tab stays short and see-through. */
    private void fitMenu() {
        if (sheet == null) return;
        int H = layer.getHeight();
        View card = sheet.getChildCount() > 0 ? sheet.getChildAt(0) : null;
        boolean isMenu = card == menuCard && card != null;
        boolean viewTab = isMenu && menuTab == TAB_TABLE;
        sheet.setBackgroundColor(viewTab || !isMenu && card != null && "tutorial".equals(card.getTag()) ? 0x00000000 : 0x88000000);
        if (isMenu) {
            int h = H - px(66); // every tab, View included, reaches the bottom
            ViewGroup.LayoutParams lp = menuCard.getLayoutParams();
            lp.height = h;
            menuCard.setLayoutParams(lp);
            menuCard.setMax(h);
            for (int i = 0; i < tabViews.length; i++) {
                TextView t = tabViews[i];
                if (t == null) continue;
                boolean on = i == menuTab;
                t.setTextColor(on ? Ui.ACCENT_INK : Ui.INK);
                t.setBackground(on ? Ui.round(Ui.ACCENT, Ui.ACCENT, px(9), 0) : null);
            }
        } else if (card instanceof Ui.MaxHeight) {
            ((Ui.MaxHeight) card).setMax((int) (H * 0.86f));
        }
    }

    private void closeSheet() {
        if (sheet == null) return;
        if (capturing) cancelCapture();
        controllerDiagram = null;
        layer.removeView(sheet);
        sheet = null;
        menuCard = null;
        settingsPage = "";
        if (viewEditing) { viewEditing = false; org.vpinball.app.jni.VPlusJNI.EndViewEdit(); saveView(); }
        stopPreview();
        pauseGame(false);
        menuScroll = null;
        menuPill.animate().alpha(0.45f).setDuration(400).start();
    }

    private Ui.MaxHeight card() {
        Ui.MaxHeight c = new Ui.MaxHeight(act);
        c.setPadding(px(16), px(12), px(16), px(14));
        c.setBackground(Ui.round(Ui.withAlpha(Ui.SURFACE, Ui.menuOpacity(act)), Ui.EDGE, px(20), px(1)));
        c.setClickable(true);
        return c;
    }

    private View buildMenu() {
        Ui.MaxHeight c = card();
        menuCard = c;
        c.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // header
        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(act, Meta.info(act, table).name, 19, Ui.INK, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        InputDevice pad = Pad.connected();
        if (pad != null) head.addView(Ui.text(act, "L1 / R1: tabs   " + Pad.backName(Pad.kindOf(pad)) + ": back", 11, Ui.FAINT, false));
        TextView x = Ui.text(act, "✕", 20, Ui.MUTE, true);
        x.setGravity(Gravity.CENTER);
        x.setMinWidth(px(44)); x.setMinHeight(px(44));
        x.setContentDescription("Close menu");
        x.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { closeSheet(); } });
        head.addView(x);
        c.addView(head);

        // tabs (they stay put: only the content below changes)
        LinearLayout tabs = new LinearLayout(act);
        menuTabs = tabs;
        tabs.setBackground(Ui.round(Ui.withAlpha(Ui.BG, Math.min(100, Ui.menuOpacity(act) + 4)), Ui.EDGE, px(12), px(1)));
        tabs.setPadding(px(3), px(3), px(3), px(3));
        String[] names = {"Game", "DMD", "View", "Settings", "Table"};
        for (int oi = 0; oi < TAB_ORDER.length; oi++) {
            final int i = TAB_ORDER[oi], k = i;
            TextView t = Ui.text(act, names[i], 14, Ui.INK, true);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(px(42));
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { settingsPage = ""; openMenu(k); } });
            tabViews[i] = t;
            tabs.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        c.addView(tabs, Ui.fullWidth(act, 8));

        // restart banner (settings that only apply when the table starts)
        LinearLayout banner = new LinearLayout(act);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(px(12), px(6), px(6), px(6));
        banner.setBackground(Ui.round(0x33FFC15E, 0x88FFC15E, px(12), px(1)));
        banner.addView(Ui.text(act, "Saved. Make all your changes, then restart once to see them.", 14, Ui.INK, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView rb = smallButton("Restart now", true, new Runnable() { public void run() { closeSheet(); quit(true); } });
        rb.setPadding(px(14), 0, px(14), 0);
        banner.addView(rb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(40)));
        banner.setVisibility(pendingRestart ? View.VISIBLE : View.GONE);
        restartBanner = banner;
        c.addView(banner, Ui.fullWidth(act, 8));

        menuBodyHolder = new FrameLayout(act);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        hlp.rightMargin = -px(12); // reaches into the card's edge so the scroll bar sits out of the way
        c.setClipToPadding(false);
        c.addView(menuBodyHolder, hlp);
        fillMenuBody();
        return c;
    }

    /** A part of the tab that stays put above the scrolling list (the DMD preview). */
    private View pinned;

    private void fillMenuBody() {
        stopPreview();
        pinned = null;
        menuBodyHolder.removeAllViews();
        ScrollView sv = new ScrollView(act);
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, px(4), 0, px(8));
        switch (menuTab) {
            case TAB_DMD: buildDmdTab(body); break;
            case TAB_TABLE: buildViewTab(body); break;
            case TAB_FEEL: buildFeelTab(body); break;
            case TAB_ALL: if ("controls".equals(settingsPage)) buildControlsPage(body); else buildSettingsTab(body); break;
            default: buildGameTab(body);
        }
        // the scroll bar sits out at the card's right edge, clear of the controls
        sv.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        sv.setPadding(0, 0, px(11), 0);
        sv.addView(body);
        menuScroll = sv;
        if (pinned != null) {
            LinearLayout stack = new LinearLayout(act);
            stack.setOrientation(LinearLayout.VERTICAL);
            stack.addView(pinned, Ui.fullWidth(act, 4));
            stack.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            menuBodyHolder.addView(stack, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else
        menuBodyHolder.addView(sv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (menuCard != null) Pad.prepare(menuCard);
        if (!keepPlace && hasPad()) body.post(new Runnable() { public void run() { Pad.focusFirst(menuBodyHolder); } });
    }

    private boolean keepPlace;
    private LinearLayout menuTabs;
    private int chipScrollX;

    /**
     * Re-renders the current tab after a change without moving: the new rows replace the old ones inside the same
     * scrolling list (same height, so the list stays exactly where it was), and the controller selection is kept.
     */
    private void refreshTab() {
        if (sheet == null || menuCard == null || menuScroll == null || menuScroll.getChildCount() == 0) { openMenu(menuTab); return; }
        final int selIdx = Pad.selectedIndex(menuBodyHolder);
        final ScrollView sv = menuScroll;
        final int sy = sv.getScrollY();
        final LinearLayout oldBody = (LinearLayout) sv.getChildAt(0);
        View oldPinned = pinned;
        stopPreview();
        pinned = null;
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        switch (menuTab) {
            case TAB_DMD: buildDmdTab(body); break;
            case TAB_TABLE: buildViewTab(body); break;
            case TAB_FEEL: buildFeelTab(body); break;
            case TAB_ALL: if ("controls".equals(settingsPage)) buildControlsPage(body); else buildSettingsTab(body); break;
            default: buildGameTab(body);
        }
        // the pinned preview: swap it in place too
        if (pinned != null && oldPinned != null && oldPinned.getParent() instanceof ViewGroup) {
            ViewGroup st = (ViewGroup) oldPinned.getParent();
            int at = st.indexOfChild(oldPinned);
            ViewGroup.LayoutParams lp = oldPinned.getLayoutParams();
            st.removeViewAt(at);
            st.addView(pinned, at, lp);
        }
        java.util.List<View> kids = new java.util.ArrayList<View>();
        for (int i = 0; i < body.getChildCount(); i++) kids.add(body.getChildAt(i));
        body.removeAllViews();
        oldBody.removeAllViews();
        for (View k : kids) oldBody.addView(k);
        sv.scrollTo(0, sy);
        if (menuCard != null) Pad.prepare(menuCard);
        sv.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            int tries;
            public boolean onPreDraw() {
                if (sv.getScrollY() != sy) sv.scrollTo(0, sy);
                if (sv.getScrollY() == sy || ++tries > 5) {
                    sv.getViewTreeObserver().removeOnPreDrawListener(this);
                    if (selIdx >= 0) Pad.selectIndex(menuBodyHolder, selIdx);
                }
                return true;
            }
        });
    }

    private void buildGameTab(LinearLayout b) {
        LinearLayout row = new LinearLayout(act);
        row.addView(bigButton("Resume", true, new Runnable() { public void run() { closeSheet(); } }), weight());
        row.addView(gap());
        row.addView(bigButton("Quit table", false, new Runnable() { public void run() { closeSheet(); quit(false); } }), weight());
        b.addView(row, Ui.fullWidth(act, 10));
        LinearLayout row2 = new LinearLayout(act);
        row2.addView(bigButton("Insert coin", false, new Runnable() { public void run() { tap(KeyEvent.KEYCODE_5); } }), weight());
        row2.addView(gap());
        row2.addView(bigButton("Start game", false, new Runnable() { public void run() { closeSheet(); tap(KeyEvent.KEYCODE_1); } }), weight());
        b.addView(row2, Ui.fullWidth(act, 8));
        b.addView(Ui.text(act, pausedByMenu ? "Paused while this menu is open." : "The table is still loading.", 13, Ui.FAINT, false), Ui.fullWidth(act, 8));

        section(b, "Sound");
        b.addView(volumeRow(0, "Main volume (ROM, music)"));
        b.addView(volumeRow(1, "Table sounds (flippers, balls)"));

        if (scores.supported()) {
            section(b, "High scores");
            final HighScores.Game g = scores.last;
            if (g != null) for (int i = 0; i < g.scores.length; i++) if (HighScores.alreadySubmitted(act, rom, g.scores[i])) g.submitted[i] = true;
            if (g != null && g.open()) {
                b.addView(bigButton("Submit score: " + HighScores.fmt(g.scores[0]) + (g.scores.length > 1 ? " …" : ""), true, new Runnable() { public void run() {
                    scores.snapshot(g); // what's on the DMD now is the starting picture
                    showSubmit(g);
                } }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(52)));
            } else b.addView(Ui.text(act, g == null ? "Finish a game to submit your score." : "Your last game's score is submitted.", 13, Ui.MUTE, false));
            final List<HighScores.Game> earlier = HighScores.savedGames(act, rom);
            for (final HighScores.Game e : earlier) {
                if (g != null && (e.id.equals(g.id) || java.util.Arrays.equals(e.scores, g.scores))) continue;
                b.addView(line("Earlier game: " + HighScores.fmt(e.scores[0]) + (e.scores.length > 1 ? " …" : ""), HighScores.when(e.at) + " · not submitted yet",
                        new Runnable() { public void run() { showSubmit(e); } }));
            }
            b.addView(HighScores.top(act, rom, Meta.info(act, table).name, 5), Ui.fullWidth(act, 6));
        }

        // less used: tucked under More
        LinearLayout more = fold(b, "game-more", "More");
        more.addView(bigButton("Service menu (operator settings)", false, new Runnable() { public void run() { closeSheet(); openService(); } }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(52)) {{ topMargin = px(8); }});
        more.addView(bigButton("Restart table", false, new Runnable() { public void run() { closeSheet(); quit(true); } }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(52)) {{ topMargin = px(8); }});
        section(more, "Status");
        more.addView(Ui.text(act, status(), 13, Ui.MUTE, false));
    }

    private static final java.util.HashSet<String> openFolds = new java.util.HashSet<String>();

    /** A "More ▾" row that shows / hides what is put in the returned layout (remembered while the app runs). */
    private LinearLayout fold(LinearLayout parent, final String key, final String label) {
        final LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        final TextView t = Ui.text(act, "", 15, Ui.ACCENT, true);
        t.setMinHeight(px(48));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(px(4), px(10), 0, 0);
        t.setFocusable(true);
        final Runnable sync = new Runnable() { public void run() {
            boolean open = openFolds.contains(key);
            t.setText(open ? label + "  ▴" : label + "  ▾");
            box.setVisibility(open ? View.VISIBLE : View.GONE);
        } };
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            if (!openFolds.remove(key)) openFolds.add(key);
            sync.run();
        } });
        sync.run();
        parent.addView(t);
        parent.addView(box);
        return box;
    }

    private int tabStep(int dir) {
        int at = 0;
        for (int i = 0; i < TAB_ORDER.length; i++) if (TAB_ORDER[i] == menuTab) at = i;
        return TAB_ORDER[(at + dir + TAB_ORDER.length) % TAB_ORDER.length];
    }

    /** Table tab: this table's lighting, nudge and difficulty. */
    private void buildFeelTab(LinearLayout b) {
        buildLighting(b);
        if (light == null) b.addView(Ui.text(act, "Lighting can be changed once the table is running.", 13, Ui.MUTE, false));
        final Settings.Group nudge = Settings.placedGroup(act, "Nudge");
        if (nudge != null) {
            LinearLayout box = new LinearLayout(act);
            box.setOrientation(LinearLayout.VERTICAL);
            Settings.render(act, box, java.util.Collections.singletonList(nudgeNoTitle(nudge)), new Settings.EngineValues(), true, "game-nudge");
            b.addView(box);
        }
        section(b, "Difficulty");
        try {
            final Ini ini = new Ini(Vpx.tableIni(act, table));
            Settings.Group d = new Settings.Group();
            d.title = "";
            d.items.add(Settings.tableItem("TableOverride", "Difficulty", "Difficulty", "Slope, flipper strength and ball scatter. 100% is the table's own setting. Applies when the table restarts.", "float", 0, 1, 0.01f, 1, true));
            LinearLayout box = new LinearLayout(act);
            box.setOrientation(LinearLayout.VERTICAL);
            Settings.render(act, box, java.util.Collections.singletonList(d), new Settings.TableValues(ini), true, "game-diff");
            b.addView(box);
        } catch (Throwable t) { b.addView(Ui.text(act, "Set the difficulty on the table's page.", 13, Ui.MUTE, false)); }
        b.addView(Ui.text(act, "Graphics quality, controller buttons, ROMs and backups are in the library's Settings tab: they're the same for every table.", 12, Ui.FAINT, false), Ui.fullWidth(act, 14));
    }

    private static Settings.Group nudgeNoTitle(Settings.Group g) {
        Settings.Group c = new Settings.Group();
        c.title = "More nudge settings (every table)";
        c.items.addAll(g.items);
        return c;
    }

    // ------------------------------------------------------------------ DMD tab
    private DmdView preview;

    private void stopPreview() {
        if (preview != null) preview.removeCallbacks(previewTick);
        preview = null;
    }

    /** Repaints the live preview: the table's real current picture when there is one, with the chosen colours. */
    private final Runnable previewTick = new Runnable() {
        public void run() {
            DmdView pv = preview;
            if (pv == null || !pv.isAttachedToWindow()) return;
            DmdColors.Look l = DmdColors.resolve(act, table, rom == null ? "" : rom);
            if (l.engineDefault) l.color = DmdColors.DEFAULT_COLOR;
            int w, h;
            int[] out;
            synchronized (lastLock) {
                w = lastW; h = lastH;
                out = new int[Math.max(1, w * h)];
                if (w > 0 && !colourFrame) DmdColors.paint(l, unlit, lastLv, w, h, out, SystemClock.uptimeMillis());
            }
            if (w > 0 && !colourFrame) pv.setFrame(w, h, out);
            else pv.showLook(l, unlit, 0, SystemClock.uptimeMillis());
            pv.postDelayed(this, l.animated() ? 50 : 400);
        }
    };

    private void buildDmdTab(LinearLayout b) {
        // live preview
        LinearLayout frame = new LinearLayout(act);
        frame.setPadding(px(8), px(8), px(8), px(8));
        frame.setBackground(Ui.round(0xFF050403, Ui.EDGE, px(14), px(1)));
        preview = new DmdView(act) {
            @Override protected void onMeasure(int ws, int hs) {
                int w = MeasureSpec.getSize(ws);
                setMeasuredDimension(w, Math.min(w / 4, px(110)));
            }
        };
        preview.setDots(dmd.dots());
        frame.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // the preview stays at the top while the colours below scroll
        LinearLayout pin = new LinearLayout(act);
        pin.setOrientation(LinearLayout.VERTICAL);
        pin.addView(frame);
        pin.addView(Ui.text(act, colourFrame ? "This table sends a full-color DMD (colorized ROM): it is shown as it is." : "Live preview: moving colours move here too.", 12, Ui.FAINT, false));
        pinned = pin;
        preview.post(previewTick);

        section(b, "Color (for this table)");
        b.addView(DmdColorPicker.build(act, table, rom == null ? "" : rom, new Runnable() { public void run() {
            colourGen++; look = null;
            syncPackChoice();
            refreshTab();
        } }));

        section(b, "Look");
        LinearLayout seg = new LinearLayout(act);
        String[] dn = {"Round dots", "Square dots", "Smooth"};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            seg.addView(smallButton(dn[i], dmd.dots() == i, new Runnable() { public void run() {
                dmd.setDots(k); prefs.edit().putInt("dmdDots", k).apply(); refreshTab();
            } }), new LinearLayout.LayoutParams(0, px(44), 1));
            if (i < 2) seg.addView(gap());
        }
        b.addView(seg);
        b.addView(DmdPanel.sliderRow(act, "Unlit dots", "How visible the dark dots are", unlit, 0, 100, new DmdPanel.IntPick() {
            public void pick(int v) { unlit = v; prefs.edit().putInt("dmdUnlit", v).apply(); colourGen++; look = null; }
        }));
        final boolean see = prefs.getBoolean("dmdSeeThrough", false);
        b.addView(Ui.toggleRow(act, "See-through background", "Lets the table show between the dots", see, new Ui.ToggleListener() {
            public void set(boolean on) { prefs.edit().putBoolean("dmdSeeThrough", on).apply(); dmd.setBackgroundAlpha(on ? 90 : 255); }
        }));

        section(b, "Size and position");
        b.addView(Ui.text(act, "Or drag the DMD with your finger: drag to move, drag a corner or pinch to resize.", 12, Ui.FAINT, false));
        Ui.Flow spots = new Ui.Flow(act);
        final String[] spotNames = {"Top left", "Top center", "Top right", "Bottom left", "Bottom center", "Bottom right"};
        for (int i = 0; i < spotNames.length; i++) {
            final int k = i;
            spots.addView(Ui.chip(act, spotNames[i], false, new Runnable() { public void run() { moveToSpot(k); } }));
        }
        b.addView(spots, Ui.fullWidth(act, 8));
        final int W = Math.max(1, layer.getWidth()), H = Math.max(1, layer.getHeight());
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) dmd.getLayoutParams();
        b.addView(liveSlider("Size", Math.round(lp.width * 100f / W), 10, 100, new DmdPanel.IntPick() {
            public void pick(int v) { FrameLayout.LayoutParams l = (FrameLayout.LayoutParams) dmd.getLayoutParams(); place(l.leftMargin, l.topMargin, v / 100f * layer.getWidth()); }
        }));
        b.addView(liveSlider("Left / right", Math.round(lp.leftMargin * 100f / Math.max(1, W - lp.width)), 0, 100, new DmdPanel.IntPick() {
            public void pick(int v) { FrameLayout.LayoutParams l = (FrameLayout.LayoutParams) dmd.getLayoutParams(); place(v / 100f * (layer.getWidth() - l.width), l.topMargin, l.width); }
        }));
        b.addView(liveSlider("Up / down", Math.round(lp.topMargin * 100f / Math.max(1, H - lp.height)), 0, 100, new DmdPanel.IntPick() {
            public void pick(int v) { FrameLayout.LayoutParams l = (FrameLayout.LayoutParams) dmd.getLayoutParams(); place(l.leftMargin, v / 100f * (layer.getHeight() - l.height), l.width); }
        }));
        b.addView(line("Use this size and spot for every table", null, new Runnable() { public void run() { saveLayout(true); toast("Saved for every table"); } }));
        b.addView(Ui.divider(act));
        b.addView(line("Reset size and position", null, new Runnable() { public void run() { resetLayout(); refreshTab(); } }));

        section(b, "Behavior");
        b.addView(Ui.toggleRow(act, "Show the DMD", null, !hidden, new Ui.ToggleListener() {
            public void set(boolean on) {
                hidden = !on;
                // remembered for this table and as the choice for tables not set yet
                prefs.edit().putBoolean("ovHidden:" + table, hidden).putBoolean("ovHiddenAll", hidden).apply();
                dmd.setVisibility(!hidden && gotFrame && revealed ? View.VISIBLE : View.GONE);
                if (!hidden) ui.post(revealCheck);
                syncTableDmd();
            }
        }));
        b.addView(Ui.toggleRow(act, "Lock in place", "Touches on the DMD go to the game instead", locked, new Ui.ToggleListener() {
            public void set(boolean on) { locked = on; prefs.edit().putBoolean("dmdLocked", on).apply(); }
        }));
        b.addView(line("Show me how to move and resize it", null, new Runnable() { public void run() { closeSheet(); showTutorial(); } }));
    }

    /** A slider that changes the DMD while it moves; the spot is saved when it is let go. */
    private View liveSlider(String title, int value, final int min, int max, final DmdPanel.IntPick live) {
        return liveRow(title, value, min, max, "%", live, new Runnable() { public void run() { saveLayout(false); } });
    }

    /** A slider that acts while it moves; 'done' (may be null) runs when it is let go. */
    private View liveRow(String title, int value, final int min, int max, final String unit, final DmdPanel.IntPick live, final Runnable done) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, px(6), 0, px(4));
        LinearLayout top = new LinearLayout(act);
        top.addView(Ui.text(act, title, 15, Ui.INK, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final TextView val = Ui.text(act, value + unit, 14, Ui.ACCENT, true);
        top.addView(val);
        row.addView(top);
        final android.widget.SeekBar sb = new android.widget.SeekBar(act);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, value - min)));
        sb.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        sb.setThumbTintList(android.content.res.ColorStateList.valueOf(Ui.INK));
        sb.setContentDescription(title);
        sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(android.widget.SeekBar s, int p, boolean user) {
                val.setText((p + min) + unit);
                live.pick(p + min);
            }
            public void onStartTrackingTouch(android.widget.SeekBar s) {}
            public void onStopTrackingTouch(android.widget.SeekBar s) { if (done != null) done.run(); }
        });
        row.addView(sb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(44)));
        return row;
    }

    /** A table with a color pack shows it, unless the player chose other colors for the table. */
    private void syncPackChoice() {
        final String r = rom;
        new Thread(new Runnable() { public void run() {
            boolean mono = DmdColors.hasPack(act, r) && DmdColors.override(act, table) != null;
            try { org.vpinball.app.jni.VPlusJNI.SetPreferMono(mono); } catch (Throwable ignored) {}
        } }, "PackChoice").start();
    }

    /** The table's own DMD is hidden exactly while ours is showing its picture. */
    private void syncTableDmd() {
        try { org.vpinball.app.jni.VPlusJNI.SetHideTableDmd(overlayEnabled && !hidden && gotFrame); } catch (Throwable ignored) {}
    }

    private void moveToSpot(int k) {
        FrameLayout.LayoutParams l = (FrameLayout.LayoutParams) dmd.getLayoutParams();
        int W = layer.getWidth(), H = layer.getHeight(), m = px(10);
        float x = k % 3 == 0 ? m : k % 3 == 1 ? (W - l.width) / 2f : W - l.width - m;
        float y = k < 3 ? m + px(50) : H - l.height - m;
        if (k < 3 && k % 3 == 2) y = m + px(56); // below the Menu button
        place(x, y, l.width);
        saveLayout(false);
        refreshTab();
    }

    /** App-wide settings, the same list as the library's Settings tab, plus menu look, controller and touch. */
    private void buildSettingsTab(LinearLayout b) {
        section(b, "Menu look");
        b.addView(liveRow("Menu background", Ui.menuOpacity(act), 0, 100, "%", new DmdPanel.IntPick() { public void pick(int v) {
            prefs.edit().putInt("menuOpacity2", v).apply();
            // only the menu's background changes, live; text and controls stay fully visible
            if (menuCard != null) menuCard.setBackground(Ui.round(Ui.withAlpha(Ui.SURFACE, v), Ui.EDGE, px(20), px(1)));
            if (menuTabs != null) menuTabs.setBackground(Ui.round(Ui.withAlpha(Ui.BG, Math.min(100, v + 4)), Ui.EDGE, px(12), px(1)));
        } }, null));
        b.addView(Ui.text(act, "0% shows the table fully behind the menu; 100% is solid.", 12, Ui.FAINT, false));

        section(b, "Controller");
        final String padNow = padName();
        b.addView(Ui.text(act, padNow == null ? "No controller connected. Connect one by Bluetooth or USB at any time." : "Connected: " + padNow, 13, Ui.MUTE, false));
        b.addView(line("Show the button map", "Which button does what, and lights up what you press", new Runnable() { public void run() { closeSheet(); showControllerCard(padNow == null ? "Controller" : padNow, false); } }));
        b.addView(Ui.divider(act));
        b.addView(line("Change buttons", "Pick any button for any action", new Runnable() { public void run() { settingsPage = "controls"; refreshTab(); } }));

        section(b, "Touch controls");
        b.addView(Ui.toggleRow(act, "Always show the touch areas", "Outlines where to tap for flippers, plunger and more", Engine.getBool("Player", "TouchOverlay", false), new Ui.ToggleListener() {
            public void set(boolean on) { org.vpinball.app.jni.VPlusJNI.SetTouchOverlay(on); }
        }));
        b.addView(line("Show me where they are", null, new Runnable() { public void run() { closeSheet(); org.vpinball.app.jni.VPlusJNI.FlashTouchAreas(6000); } }));

        b.addView(Ui.text(act, "Graphics quality, colour theme, ROMs and backups are in the library's Settings tab: they're the same for every table.", 12, Ui.FAINT, false), Ui.fullWidth(act, 16));
    }

    /** Theme chips; shared with the library's Settings tab. */
    static View themePicker(final Activity a, final Runnable changed) {
        Ui.Flow f = new Ui.Flow(a);
        int cur = Ui.themeIndex(a);
        for (int i = 0; i < Ui.THEMES.length; i++) {
            final int k = i;
            final int accent = (Integer) Ui.THEMES[i][8];
            TextView t = Ui.text(a, "●  " + Ui.THEMES[i][0], 14, Ui.INK, k == cur);
            android.text.SpannableString s = new android.text.SpannableString("●  " + Ui.THEMES[i][0]);
            s.setSpan(new android.text.style.ForegroundColorSpan(accent), 0, 1, 0);
            t.setText(s);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setMinHeight(Ui.px(a, 40));
            t.setPadding(Ui.px(a, 12), 0, Ui.px(a, 14), 0);
            t.setBackground(Ui.round(Ui.SURFACE2, k == cur ? accent : Ui.EDGE, Ui.px(a, 20), Ui.px(a, k == cur ? 2 : 1)));
            t.setFocusable(true);
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                Vpx.prefs(a).edit().putInt("theme", k).apply();
                changed.run();
            } });
            f.addView(t);
        }
        return f;
    }

    /** After a theme or opacity change: rebuild the open menu and the buttons on screen in the new colours. */
    private void rebuildAll() {
        menuPill.setBackground(Ui.round(Ui.withAlpha(Ui.SURFACE, 70), Ui.withAlpha(Ui.ACCENT, 70), px(20), px(1)));
        int tab = menuTab;
        String page = settingsPage;
        if (sheet != null) { layer.removeView(sheet); sheet = null; menuCard = null; }
        menuTab = tab;
        settingsPage = page;
        showSheet(buildMenu());
    }

    private void setFlipperStyle(boolean triggers) {
        prefs.edit().putBoolean("padTriggerFlippers", triggers).apply();
        org.vpinball.app.jni.VPlusJNI.SetControllerLayout(triggers, true);
        toast(triggers ? "Flippers now on L2 / R2" : "Flippers now on L1 / R1");
    }

    // ================================================================== live point of view
    private boolean viewEditing;
    private float[] viewNow, viewOriginal;

    private float[] savedView() {
        String s = prefs.getString("view:" + table, null);
        if (s == null) return null;
        try {
            String[] p = s.split(",");
            float[] v = new float[13];
            for (int i = 0; i < 13; i++) v[i] = Float.parseFloat(p[i]);
            return v;
        } catch (Exception e) { return null; }
    }

    private void saveView() {
        if (viewNow == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < viewNow.length; i++) sb.append(i == 0 ? "" : ",").append(viewNow[i]);
        prefs.edit().putString("view:" + table, sb.toString()).apply();
    }

    private static final float VPU_PER_CM = 50f / 2.54f;


    private boolean viewMore;

    /**
     * Point of view, applied live. Classic and Camera each remember their own settings (switching style never
     * carries one style's numbers into the other, which made the table look wrong). The main controls are few and
     * plainly named; every engine setting is still there under "Fine-tune".
     */
    private void buildViewTab(LinearLayout b) {
        if (!tableReady) { b.addView(Ui.text(act, "Available once the table has loaded.", 14, Ui.MUTE, false)); return; }
        final float[] v = new float[13];
        if (!org.vpinball.app.jni.VPlusJNI.GetView(v)) { b.addView(Ui.text(act, "Available once the table has loaded.", 14, Ui.MUTE, false)); return; }
        if (viewOriginal == null) {
            String orig = prefs.getString("viewOrig:" + table, null);
            viewOriginal = orig != null ? parse(orig) : null;
            if (viewOriginal == null) {
                // the table's own view is what it had before any saved changes were applied at start
                viewOriginal = startView != null ? startView.clone() : v.clone();
                prefs.edit().putString("viewOrig:" + table, join(viewOriginal)).apply();
            }
        }
        viewNow = v;
        final int mode = Math.round(v[0]);

        LinearLayout seg = new LinearLayout(act);
        String[] modes = mode == 2 ? new String[]{"Classic", "Camera", "Window"} : new String[]{"Classic", "Camera"};
        for (int i = 0; i < modes.length; i++) {
            final int k = i;
            seg.addView(smallButton(modes[i], mode == i, new Runnable() { public void run() { switchViewMode(k); refreshTab(); } }), new LinearLayout.LayoutParams(0, px(44), 1));
            if (i < modes.length - 1) seg.addView(gap());
        }
        b.addView(seg, Ui.fullWidth(act, 4));
        b.addView(Ui.text(act, mode == 0 ? "Classic: the table's original look, as its author set it up."
                : mode == 1 ? "Camera: a real camera looking at the table. Natural perspective."
                : "Window: for cabinets only. Pick Classic or Camera on a handheld device.", 12, Ui.FAINT, false));

        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        if (mode == 0) {
            viewSlider(card, "Tilt", 1, 0, 100, 0.5f, "°", 1);
            viewSlider(card, "Zoom (field of view)", 2, 25, 90, 0.5f, "°", 1);
            viewSlider(card, "Table size", 4, 0.5f, 1.5f, 0.005f, "%", 100);
            viewSlider(card, "Move up / down", 8, -60 * VPU_PER_CM, 60 * VPU_PER_CM, 0.5f * VPU_PER_CM, " cm", 1 / VPU_PER_CM);
            viewSlider(card, "Distance", 9, -100 * VPU_PER_CM, 100 * VPU_PER_CM, 0.5f * VPU_PER_CM, " cm", 1 / VPU_PER_CM);
        } else if (mode == 1) {
            viewSlider(card, "Look at (along the table)", 1, 0, 100, 0.5f, "%", 1);
            viewSlider(card, "Zoom (field of view)", 2, 25, 90, 0.5f, "°", 1);
            viewSlider(card, "Camera height", 9, 10 * VPU_PER_CM, 100 * VPU_PER_CM, 0.5f * VPU_PER_CM, " cm", 1 / VPU_PER_CM);
            viewSlider(card, "Camera distance", 8, -30 * VPU_PER_CM, 100 * VPU_PER_CM, 0.5f * VPU_PER_CM, " cm", 1 / VPU_PER_CM);
            viewSlider(card, "Table size", 4, 0.5f, 1.5f, 0.005f, "%", 100);
        }
        if (mode != 2) {
            card.addView(line(viewMore ? "Fine-tune ▴" : "Fine-tune ▾", "Every other setting of this view", new Runnable() { public void run() { viewMore = !viewMore; refreshTab(); } }));
            if (viewMore) {
                if (mode == 0) viewSlider(card, "Layback (lean)", 3, -90, 90, 0.5f, "°", 1);
                viewSlider(card, "Table width", 4, 0.5f, 1.5f, 0.005f, "%", 100, false);
                viewSlider(card, "Table length", 5, 0.5f, 1.5f, 0.005f, "%", 100, false);
                viewSlider(card, "Table height", 6, 0.5f, 1.5f, 0.005f, "%", 100, false);
                viewSlider(card, mode == 0 ? "Move left / right" : "Camera left / right", 7, -30 * VPU_PER_CM, 30 * VPU_PER_CM, 0.5f * VPU_PER_CM, " cm", 1 / VPU_PER_CM);
                if (mode == 1) {
                    viewSlider(card, "Lens shift left / right", 10, -30, 30, 0.25f, " cm", 1);
                    viewSlider(card, "Lens shift up / down", 11, -20, 50, 0.25f, " cm", 1);
                }
            }
        }
        b.addView(card);
        section(b, "Rotate the screen");
        LinearLayout rot = new LinearLayout(act);
        int[] angles = {0, 90, 180, 270};
        for (int i = 0; i < 4; i++) {
            final int ang = angles[i];
            rot.addView(smallButton(ang + "°", Math.round(v[12]) % 360 == ang, new Runnable() { public void run() { setView(12, ang); refreshTab(); } }), new LinearLayout.LayoutParams(0, px(44), 1));
            if (i < 3) rot.addView(gap());
        }
        b.addView(rot);
        b.addView(bigButton(mode == 0 ? "Restore the table's view" : "Restore the default camera", false, new Runnable() { public void run() {
            float[] d = viewDefaults(mode);
            prefs.edit().remove(modeKey(mode)).apply();
            applyView(d);
            refreshTab();
        } }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(52)) {{ topMargin = px(14); }});
    }

    private String modeKey(int mode) { return "viewMode:" + table + ":" + mode; }

    /** Where a style starts: the table's own view when it was made in that style, else the engine's default. */
    private float[] viewDefaults(int mode) {
        if (viewOriginal != null && Math.round(viewOriginal[0]) == mode) return viewOriginal.clone();
        float[] d = new float[13];
        if (mode == 1 && org.vpinball.app.jni.VPlusJNI.GetDefaultCamera(d)) return d;
        if (viewOriginal != null) { d = viewOriginal.clone(); d[0] = mode; return d; }
        d = viewNow != null ? viewNow.clone() : new float[13];
        d[0] = mode;
        return d;
    }

    /** Changes style, keeping each style's own settings. */
    private void switchViewMode(int to) {
        float[] cur = new float[13];
        if (!org.vpinball.app.jni.VPlusJNI.GetView(cur)) return;
        int from = Math.round(cur[0]);
        if (from == to) return;
        prefs.edit().putString(modeKey(from), join(cur)).apply();
        float[] target = parse(prefs.getString(modeKey(to), ""));
        if (target == null) target = viewDefaults(to);
        target[0] = to;
        target[12] = cur[12]; // the screen rotation is not part of a style
        applyView(target);
    }

    private void applyView(float[] t) {
        for (int i = 0; i < 13; i++) setView(i, t[i]);
    }

    /** The view as the table started (before saved changes), captured at load. */
    private float[] startView;

    private static float[] parse(String s) {
        try { String[] p = s.split(","); float[] v = new float[13]; for (int i = 0; i < 13; i++) v[i] = Float.parseFloat(p[i]); return v; }
        catch (Exception e) { return null; }
    }
    private static String join(float[] v) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length; i++) sb.append(i == 0 ? "" : ",").append(v[i]);
        return sb.toString();
    }

    private void setView(int field, float value) {
        viewEditing = true;
        if (viewNow == null) { viewNow = new float[13]; org.vpinball.app.jni.VPlusJNI.GetView(viewNow); }
        viewNow[field] = value;
        org.vpinball.app.jni.VPlusJNI.SetView(field, value);
        saveView();
    }

    /** A live slider: moving it changes the table immediately. shownScale converts the engine value for display. */
    private void viewSlider(LinearLayout parent, String title, final int field, final float min, final float max, final float step, final String unit, final float shownScale) {
        viewSlider(parent, title, field, min, max, step, unit, shownScale, true);
    }

    private void viewSlider(LinearLayout parent, String title, final int field, final float min, final float max, final float step, final String unit, final float shownScale, final boolean even) {
        float cur = Math.max(min, Math.min(max, viewNow[field]));
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, px(6), 0, px(4));
        LinearLayout top = new LinearLayout(act);
        top.addView(Ui.text(act, title, 15, Ui.INK, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final TextView val = Ui.text(act, fmtView(cur * shownScale, unit), 14, Ui.ACCENT, true);
        top.addView(val);
        row.addView(top);
        final int steps = Math.max(1, Math.round((max - min) / step));
        final android.widget.SeekBar sb = new android.widget.SeekBar(act);
        sb.setMax(steps);
        sb.setProgress(Math.round((cur - min) / step));
        sb.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        sb.setThumbTintList(android.content.res.ColorStateList.valueOf(Ui.INK));
        sb.setContentDescription(title);
        sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(android.widget.SeekBar s, int p, boolean user) {
                float nv = min + p * step;
                if (viewNow != null && Math.abs(viewNow[field] - nv) < step * 0.5f) return;
                val.setText(fmtView(nv * shownScale, unit));
                if (even) setViewScaled(field, nv); else setView(field, nv);
            }
            public void onStartTrackingTouch(android.widget.SeekBar s) {}
            public void onStopTrackingTouch(android.widget.SeekBar s) {}
        });
        LinearLayout sl = new LinearLayout(act);
        sl.setGravity(Gravity.CENTER_VERTICAL);
        sl.addView(Ui.stepBtn(act, "−", new Runnable() { public void run() { bump(sb, -1, min, step, val, unit, shownScale, field); } }));
        sl.addView(sb, new LinearLayout.LayoutParams(0, px(44), 1));
        sl.addView(Ui.stepBtn(act, "+", new Runnable() { public void run() { bump(sb, 1, min, step, val, unit, shownScale, field); } }));
        row.addView(sl);
        parent.addView(row);
    }

    private void bump(android.widget.SeekBar sb, int dir, float min, float step, TextView val, String unit, float shownScale, int field) {
        int p = Math.max(0, Math.min(sb.getMax(), sb.getProgress() + dir));
        sb.setProgress(p);
    }

    /** Like setView, but "Table size" moves width, length and height together. */
    private void setViewScaled(int field, float value) {
        if (field == 4 && viewNow != null) {
            float d = value - viewNow[4];
            setView(5, clampf(viewNow[5] + d, 0.5f, 1.5f));
            setView(6, clampf(viewNow[6] + d, 0.5f, 1.5f));
        }
        setView(field, value);
    }

    static float clampf(float v, float a, float b) { return Math.max(a, Math.min(b, v)); }

    private static String fmtView(float v, String unit) {
        if (Math.abs(v - Math.round(v)) < 0.05f) return Math.round(v) + unit;
        return String.format(Locale.US, "%.1f", v) + unit;
    }

    // ================================================================== controller: buttons
    private volatile boolean capturing;
    private Runnable capturePoll;

    public boolean isCapturing() { return capturing; }

    private void cancelCapture() {
        capturing = false;
        if (capturePoll != null) ui.removeCallbacks(capturePoll);
        try { org.vpinball.app.jni.VPlusJNI.CancelCapture(); } catch (Throwable ignored) {}
    }

    static final String[] MAIN_ACTIONS = {"Left Flipper", "Right Flipper", "Launch Ball", "Plunger", "Start", "Add Credit", "Credit", "Left Magna", "Right Magna",
            "Tilt", "Toggle InGame UI", "Exit", "Lockbar", "Extra Ball", "Coin Door"};

    static boolean isMain(String label) {
        for (String m : MAIN_ACTIONS) if (label.toLowerCase(Locale.US).contains(m.toLowerCase(Locale.US))) return true;
        return false;
    }

    static String friendly(String label) {
        if (label.equals("Toggle InGame UI")) return "Open the menu";
        if (label.equals("Extra Ball")) return "Extra ball / Buy-in";
        return label;
    }

    /** Engine button names can contain icon-font symbols: keep readable text only. */
    static String cleanMapping(String m) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < m.length(); i++) {
            char ch = m.charAt(i);
            if (ch >= 0xE000 && ch <= 0xF8FF) continue;
            if (Character.isHighSurrogate(ch)) { i++; continue; }
            sb.append(ch);
        }
        String s = sb.toString().trim();
        return s.length() == 0 ? "(controller button)" : s;
    }

    private void buildControlsPage(LinearLayout b) {
        b.addView(line("‹  Back to settings", null, new Runnable() { public void run() { settingsPage = ""; refreshTab(); } }));
        section(b, "Buttons");
        if (!tableReady) { b.addView(Ui.text(act, "Available once the table has loaded.", 14, Ui.MUTE, false)); return; }
        b.addView(Ui.text(act, "Tap an action, then press the button (or key) you want for it. Pressing two buttons together makes a combination.", 13, Ui.MUTE, false));
        String[] rows;
        try { rows = org.vpinball.app.jni.VPlusJNI.ListActions(); } catch (Throwable t) { rows = new String[0]; }
        LinearLayout main = new LinearLayout(act), rest = new LinearLayout(act);
        main.setOrientation(LinearLayout.VERTICAL);
        rest.setOrientation(LinearLayout.VERTICAL);
        for (String r : rows) {
            String[] p = r.split("\\|", 3);
            if (p.length < 2) continue;
            final int index = Integer.parseInt(p[0]);
            final String label = p[1];
            String map = p.length > 2 ? cleanMapping(p[2]) : "";
            View row = actionRow(index, friendly(label), map.length() == 0 ? "Not set" : map);
            (isMain(label) ? main : rest).addView(row);
        }
        b.addView(main);
        final TextView more = Ui.text(act, "All other actions  ▾", 15, Ui.ACCENT, true);
        more.setMinHeight(px(48));
        more.setGravity(Gravity.CENTER_VERTICAL);
        rest.setVisibility(View.GONE);
        more.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            boolean show = rest.getVisibility() != View.VISIBLE;
            rest.setVisibility(show ? View.VISIBLE : View.GONE);
            more.setText(show ? "Fewer actions  ▴" : "All other actions  ▾");
            Pad.prepare(rest);
        } });
        b.addView(more);
        b.addView(rest);
        section(b, "Start over");
        b.addView(line("Restore all default buttons", "Keyboard, touch and controller (flippers on L1 / R1)", new Runnable() { public void run() {
            prefs.edit().putBoolean("padTriggerFlippers", false).apply();
            org.vpinball.app.jni.VPlusJNI.SetControllerLayout(false, false);
            org.vpinball.app.jni.VPlusJNI.ResetAllActions();
            toast("Default buttons restored");
            refreshTab();
        } }));
    }

    private View actionRow(final int index, final String label, String mapping) {
        LinearLayout l = new LinearLayout(act);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setMinimumHeight(px(52));
        l.setPadding(px(2), px(6), px(2), px(6));
        LinearLayout t = new LinearLayout(act);
        t.setOrientation(LinearLayout.VERTICAL);
        t.addView(Ui.text(act, label, 15, Ui.INK, false));
        t.addView(Ui.text(act, mapping, 12, Ui.MUTE, false));
        l.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView reset = Ui.text(act, "Default", 13, Ui.CHANGED, true);
        reset.setPadding(px(12), px(10), px(6), px(10));
        reset.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            org.vpinball.app.jni.VPlusJNI.ResetAction(index, 1);
            refreshTab();
        } });
        l.addView(reset);
        l.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { capture(index, label); } });
        return l;
    }

    /** Waits for the next button press and gives it to the action. */
    private String capLabel = "";

    private void capture(final int index, String label) {
        capLabel = label;
        final Ui.MaxHeight c = card();
        c.setTag("capture");
        c.addView(Ui.text(act, "Press a button for", 15, Ui.MUTE, false));
        c.addView(Ui.text(act, label, 22, Ui.INK, true));
        c.addView(Ui.text(act, "Use the controller, keyboard or touch area you want. Waiting…", 13, Ui.MUTE, false), Ui.fullWidth(act, 6));
        c.addView(bigButton("Cancel", false, new Runnable() { public void run() { cancelCapture(); openMenu(TAB_ALL); } }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(52)) {{ topMargin = px(14); }});
        menuCard = null;
        showSheet(c);
        capturing = true;
        org.vpinball.app.jni.VPlusJNI.StartCapture();
        final long started = SystemClock.uptimeMillis();
        capturePoll = new Runnable() { public void run() {
            if (!capturing) return;
            if (org.vpinball.app.jni.VPlusJNI.PollCapture() == 1) {
                org.vpinball.app.jni.VPlusJNI.AssignCapture(index, false);
                settingsPage = "controls";
                // keep ignoring menu requests a moment: the button that was just pressed may also be a menu button
                ui.postDelayed(new Runnable() { public void run() { capturing = false; } }, 400);
                openMenu(TAB_ALL);
                toast(capLabel + " set");
                return;
            }
            if (SystemClock.uptimeMillis() - started > 15000) { cancelCapture(); toast("No button pressed"); settingsPage = "controls"; openMenu(TAB_ALL); return; }
            ui.postDelayed(this, 80);
        } };
        ui.postDelayed(capturePoll, 250);
    }

    // ================================================================== controller: welcome card
    /** Shown when a controller is first used: a picture of it with what each button does. */
    private PadDiagram controllerDiagram;
    private TextView mapOk, mapChange, holding;
    private android.graphics.drawable.Drawable holdBg;
    private long holdStart;
    private final Runnable holdTick = new Runnable() { public void run() {
        if (holding == null) return;
        float f = Math.min(1f, (SystemClock.uptimeMillis() - holdStart) / 1000f);
        final TextView t = holding;
        final int base = t == mapOk ? Ui.ACCENT : Ui.SURFACE2;
        final float frac = f;
        t.setBackground(new android.graphics.drawable.Drawable() {
            final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(android.graphics.Canvas cv) {
                android.graphics.Rect b = getBounds();
                float r = px(16);
                p.setColor(base);
                cv.drawRoundRect(b.left, b.top, b.right, b.bottom, r, r, p);
                cv.save();
                cv.clipRect(b.left, b.top, b.left + b.width() * frac, b.bottom);
                p.setColor(Pad.RING);
                cv.drawRoundRect(b.left, b.top, b.right, b.bottom, r, r, p);
                cv.restore();
            }
            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter cf) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        });
        if (f >= 1f) { holding = null; t.setBackground(holdBg); t.performClick(); return; }
        ui.postDelayed(this, 30);
    } };

    private void startHold(TextView t) {
        if (t == null) return;
        stopHold();
        holding = t;
        holdBg = t.getBackground();
        holdStart = SystemClock.uptimeMillis();
        ui.post(holdTick);
    }

    private void stopHold() {
        if (holding != null) { holding.setBackground(holdBg); holding = null; }
        ui.removeCallbacks(holdTick);
    }

    private String cachedPadName;
    private long padNameAt;

    /**
     * The connected controller's name, or null. Android is asked first; the game engine (which reads controllers
     * itself) is asked too, so a controller is never reported missing while it is working in the game.
     */
    String padName() {
        InputDevice d = Pad.connected();
        if (d != null) return d.getName();
        long now = SystemClock.uptimeMillis();
        if (now - padNameAt > 1500) {
            padNameAt = now;
            cachedPadName = null;
            if (tableReady) {
                try {
                    String[] n = org.vpinball.app.jni.VPlusJNI.Controllers();
                    if (n != null && n.length > 0) cachedPadName = n[0];
                } catch (Throwable ignored) {}
            }
        }
        return cachedPadName;
    }

    boolean hasPad() { return padName() != null; }

    /** A menu or panel the controller moves around in is on screen. */
    public boolean menuOpen() { return sheet != null || serviceBar != null || touchCard != null; }

    void showControllerCard(final String name, final boolean firstTime) { showControllerCard(name, firstTime, 0); }

    /** player > 0: the map of that player's controller (several controllers connected). */
    void showControllerCard(final String name, final boolean firstTime, final int player) {
        InputDevice dev = Pad.connected();
        final int kind = dev != null ? Pad.kindOf(dev) : Pad.kindOfName(padName());
        final boolean trig = prefs.getBoolean("padTriggerFlippers", false);
        final Ui.MaxHeight c = card();
        c.setTag("controller");
        c.addView(Ui.text(act, player > 0 ? "Player " + player + "'s controller" : firstTime ? "Controller ready" : "Controller buttons", 20, Ui.INK, true));
        if (player > 0) c.addView(Ui.text(act, "With several controllers, each one plays its own turn: controller " + player + " plays player " + player + ". Anyone can open the menu.", 13, Ui.MUTE, false));
        String shown = dev != null ? dev.getName() : padName() != null ? padName() : name;
        String ok = kind == Pad.PLAYSTATION ? "✕" : "A", no = kind == Pad.PLAYSTATION ? "○" : "B";
        c.addView(Ui.text(act, shown + (firstTime ? " is set up for pinball. Touch controls are hidden while it's connected. " : ". ")
                + "Press any button to see what it does. Hold " + ok + " for OK, hold " + no + " to change buttons.", 13, Ui.MUTE, false));
        prefs.edit().putBoolean("padMapSeen", true).apply();
        ScrollView sv = new ScrollView(act);
        LinearLayout inner = new LinearLayout(act);
        inner.setOrientation(LinearLayout.VERTICAL);
        final PadDiagram diagram = new PadDiagram(act, kind, trig);
        if (tableReady) {
            try { diagram.useMapping(org.vpinball.app.jni.VPlusJNI.ListActions(), prefs.getBoolean("squareBuyIn", true)); } catch (Throwable ignored) {}
        }
        inner.addView(diagram, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sv.addView(inner);
        c.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        LinearLayout row = new LinearLayout(act);
        mapOk = bigButton("Looks good (hold " + ok + ")", true, new Runnable() { public void run() { closeSheet(); } });
        mapChange = bigButton("Change buttons (hold " + no + ")", false, new Runnable() { public void run() { settingsPage = "controls"; closeSheetKeepPause(); openMenu(TAB_ALL); } });
        row.addView(mapOk, weight());
        row.addView(gap());
        row.addView(mapChange, weight());
        c.addView(row, Ui.fullWidth(act, 10));
        menuCard = null;
        showSheet(c);
        controllerDiagram = diagram; // set after showSheet (which clears it)
    }

    private void closeSheetKeepPause() {
        controllerDiagram = null;
        if (sheet == null) return;
        layer.removeView(sheet);
        sheet = null;
        menuCard = null;
    }

    // ================================================================== first-run guides
    /** Shows how to move and resize the DMD: an animated finger over the DMD, then the Menu button. */
    void showTutorial() {
        if (hidden || dmd.getVisibility() != View.VISIBLE) return;
        prefs.edit().putBoolean("dmdTutorial1", true).apply();
        final FrameLayout.LayoutParams dl = (FrameLayout.LayoutParams) dmd.getLayoutParams();
        final Tutorial t = new Tutorial(act, new android.graphics.RectF(dl.leftMargin, dl.topMargin, dl.leftMargin + dl.width, dl.topMargin + dl.height),
                menuPill.getLeft(), menuPill.getTop(), menuPill.getWidth(), menuPill.getHeight());
        t.setTag("tutorial");
        final Runnable done = new Runnable() { public void run() { closeSheet(); afterGuides(); } };
        t.onDone = done;
        menuCard = null;
        if (sheet != null) layer.removeView(sheet);
        sheet = new FrameLayout(act);
        sheet.setClickable(true);
        sheet.addView(t, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView ok = bigButton("Got it", true, done);
        // near the middle of the screen, where it's seen right away
        FrameLayout.LayoutParams olp = new FrameLayout.LayoutParams(px(200), px(56), Gravity.CENTER);
        olp.topMargin = px(90);
        sheet.addView(ok, olp);
        layer.addView(sheet, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        Pad.prepare(ok); // the game keeps running underneath
        if (hasPad()) Pad.select(ok);
        t.start();
    }

    /** Draws the animated guide: dims everything except the DMD, a finger drags it, then resizes from a corner. */
    static final class Tutorial extends View {
        final android.graphics.RectF dmdRect;
        final float mx, my, mw, mh;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        long start;
        Runnable onDone;
        Tutorial(Context c, android.graphics.RectF dmd, float mx, float my, float mw, float mh) {
            super(c);
            dmdRect = dmd; this.mx = mx; this.my = my; this.mw = mw; this.mh = mh;
            tp.setColor(Ui.INK);
            tp.setTypeface(android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD));
            tp.setTextSize(Ui.px(c, 18));
        }
        void start() { start = SystemClock.uptimeMillis(); postInvalidateOnAnimation(); }

        @Override protected void onDraw(Canvas cv) {
            float d = getResources().getDisplayMetrics().density;
            long t = (SystemClock.uptimeMillis() - start) % 11000;
            // dim all but the DMD and the Menu button
            p.setColor(0xB0000000);
            cv.drawRect(0, 0, getWidth(), dmdRect.top, p);
            cv.drawRect(0, dmdRect.bottom, getWidth(), getHeight(), p);
            cv.drawRect(0, dmdRect.top, dmdRect.left, dmdRect.bottom, p);
            cv.drawRect(dmdRect.right, dmdRect.top, getWidth(), dmdRect.bottom, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2 * d);
            p.setColor(Ui.ACCENT);
            cv.drawRoundRect(dmdRect.left - 3 * d, dmdRect.top - 3 * d, dmdRect.right + 3 * d, dmdRect.bottom + 3 * d, 8 * d, 8 * d, p);
            p.setStyle(Paint.Style.FILL);

            String msg;
            float fx, fy;
            float cx = dmdRect.centerX(), cy = dmdRect.centerY();
            if (t < 3500) { // drag to move
                float k = ease(Math.min(1, Math.max(0, (t - 500) / 2500f)));
                float off = (float) Math.sin(k * Math.PI) * 60 * d;
                fx = cx + off; fy = cy + off * 0.4f;
                msg = "Drag the DMD to move it";
            } else if (t < 7000) { // corner resize
                float k = ease(Math.min(1, Math.max(0, (t - 4000) / 2500f)));
                float off = (float) Math.sin(k * Math.PI) * 50 * d;
                fx = dmdRect.right - 6 * d + off; fy = dmdRect.bottom - 6 * d + off * 0.3f;
                msg = "Drag a corner (or pinch) to resize it";
                p.setColor(Ui.ACCENT);
                cv.drawCircle(dmdRect.right, dmdRect.bottom, 7 * d, p);
            } else { // menu
                fx = mx + mw / 2; fy = my + mh / 2;
                msg = "Tap Menu any time for options";
                p.setStyle(Paint.Style.STROKE);
                p.setColor(Ui.ACCENT);
                cv.drawRoundRect(mx - 4 * d, my - 4 * d, mx + mw + 4 * d, my + mh + 4 * d, 20 * d, 20 * d, p);
                p.setStyle(Paint.Style.FILL);
            }
            // finger
            p.setColor(0x55FFFFFF);
            cv.drawCircle(fx, fy, 26 * d, p);
            p.setColor(0xEEFFFFFF);
            cv.drawCircle(fx, fy, 14 * d, p);
            // caption below the DMD (or above if no room); for the Menu step, right under the Menu button
            float ty = dmdRect.bottom + 40 * d;
            if (ty > getHeight() - 120 * d) ty = dmdRect.top - 20 * d;
            float ax = cx;
            if (t >= 7000) { ty = my + mh + 44 * d; ax = mx + mw / 2; }
            tp.setTextAlign(Paint.Align.CENTER);
            float tx = Math.max(tp.measureText(msg) / 2 + 12 * d, Math.min(getWidth() - tp.measureText(msg) / 2 - 12 * d, ax));
            cv.drawText(msg, tx, ty, tp);
            postInvalidateOnAnimation();
        }

        static float ease(float x) { return x * x * (3 - 2 * x); }
    }

    private boolean touchHintPending;

    /** The engine asked to explain the touch controls: wait until the DMD guide (if any) is done, then ask. */
    // ------------------------------------------------------------------ controller or touch
    // After the DMD guide: with a controller, the button map shows and touch controls stay hidden; without one,
    // the touch-controls choice shows. A controller connecting later pauses the game and shows its map (touch
    // controls hide); one disconnecting pauses the game and offers touch controls.
    private boolean guidesDone;

    private void afterGuides() {
        if (guidesDone) return;
        guidesDone = true;
        if (hasPad()) {
            try { org.vpinball.app.jni.VPlusJNI.SetTouchOverlay(false); } catch (Throwable ignored) {}
            touchHintPending = false;
            String name = padName();
            prefs.edit().putBoolean("padUsedBefore", true).apply();
            // the same controller as last time: no prompt; a different one: its map, once per app session
            boolean same = name != null && name.equals(prefs.getString("lastPad", null));
            if (name != null) prefs.edit().putString("lastPad", name).apply();
            java.util.List<InputDevice> pads = Pad.all();
            boolean firstShownBefore = !pads.isEmpty() && padsShown.contains(padKey(pads.get(0)));
            for (InputDevice d : pads) if (d == pads.get(0)) padsShown.add(padKey(d));
            if (sheet == null && !same && !firstShownBefore && !mapShownThisRun.contains(String.valueOf(name))) {
                mapShownThisRun.add(String.valueOf(name));
                showControllerCard(name, !prefs.getBoolean("padMapSeen", false));
            } else if (sheet == null) {
                // more controllers than one: the next player's controller map, once
                for (int i = 1; i < pads.size(); i++) if (!padsShown.contains(padKey(pads.get(i)))) {
                    padsShown.add(padKey(pads.get(i)));
                    showControllerCard(pads.get(i).getName(), true, i + 1);
                    break;
                }
            }
        } else {
            if (prefs.getBoolean("padUsedBefore", false)) noPadNote();
            runPendingTouchHint();
        }
    }

    /** Controllers whose map was shown since the app started (shown again only when one reconnects). */
    private static final java.util.HashSet<String> mapShownThisRun = new java.util.HashSet<String>();

    /** A small note, without pausing: a controller was used before but none is connected now. */
    private void noPadNote() {
        final LinearLayout n = new LinearLayout(act);
        n.setGravity(Gravity.CENTER_VERTICAL);
        n.setPadding(px(14), px(8), px(8), px(8));
        n.setBackground(Ui.round(Ui.withAlpha(Ui.SURFACE, 94), Ui.EDGE, px(14), px(1)));
        n.addView(Ui.text(act, "No controller connected: playing with touch controls", 14, Ui.INK, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final Runnable gone = new Runnable() { public void run() { if (n.getParent() != null) layer.removeView(n); } };
        TextView ok = smallButton("OK", true, gone);
        ok.setPadding(px(16), 0, px(16), 0);
        n.addView(ok, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(40)));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.min(Math.max(px(300), layer.getWidth() - px(24)), px(460)), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = px(28);
        layer.addView(n, lp);
        ui.postDelayed(gone, 9000);
    }

    /**
     * Several controllers: only the controller of the player whose turn it is plays (controller 1 = player 1, …).
     * Menus work from any of them. When the machine can't tell whose turn it is, or between games, all of them play.
     */
    public boolean allowPadInput(InputDevice d) {
        if (menuOpen() || d == null) return true;
        java.util.List<InputDevice> pads = Pad.all();
        if (pads.size() < 2) return true;
        int cp = scores.currentPlayer;
        if (cp <= 0 || cp > pads.size()) return true;
        return Pad.indexOf(d) == cp - 1;
    }

    private int rumblePadSent = -2;
    private final Runnable rumbleFollow = new Runnable() { public void run() {
        int cp = scores.currentPlayer, n = Pad.all().size();
        int want = n >= 2 && cp > 0 && cp <= n ? cp - 1 : -1;
        if (want != rumblePadSent) {
            rumblePadSent = want;
            try { org.vpinball.app.jni.VPlusJNI.SetRumblePad(want); } catch (Throwable ignored) {}
        }
        ui.postDelayed(this, 500);
    } };

    /** Controllers (by their device descriptor) whose button map was shown since the app started. */
    private static final java.util.HashSet<String> padsShown = new java.util.HashSet<String>();

    static String padKey(InputDevice d) { return d == null ? "" : d.getDescriptor() != null ? d.getDescriptor() : d.getName(); }

    private void padConnected(String name, InputDevice d) {
        if (!tableReady || !guidesDone || capturing) return;
        try { org.vpinball.app.jni.VPlusJNI.SetTouchOverlay(false); } catch (Throwable ignored) {}
        if (touchCard != null) { layer.removeView(touchCard); touchCard = null; }
        prefs.edit().putString("lastPad", name).putBoolean("padUsedBefore", true).apply();
        boolean wasLost = sheet != null && "padlost".equals(sheet.getTag());
        if (wasLost) {
            // the controller is back: the "disconnected" box closes, the game stays paused until a button is pressed
            closeSheetKeepPause();
            waitForPadResume();
            padsShown.add(padKey(d));
            return;
        }
        // a controller that hasn't been shown yet (a new player's, for example): its button map, once
        if (padsShown.contains(padKey(d))) return;
        padsShown.add(padKey(d));
        if (sheet != null) closeSheetKeepPause();
        int idx = Pad.indexOf(d);
        showControllerCard(name, true, idx >= 0 && Pad.all().size() > 1 ? idx + 1 : 0);
    }

    /** After a controller came back: paused until any of its buttons is pressed. */
    private View resumeNote;

    private void waitForPadResume() {
        pauseGame(true);
        final LinearLayout n = new LinearLayout(act);
        n.setGravity(Gravity.CENTER);
        n.setPadding(px(18), px(12), px(18), px(12));
        n.setBackground(Ui.round(Ui.withAlpha(Ui.SURFACE, 94), Ui.EDGE, px(14), px(1)));
        n.addView(Ui.text(act, "Controller connected. Paused: press any button to play.", 15, Ui.INK, true));
        resumeNote = n;
        layer.addView(n, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    private boolean resumeFromNote() {
        if (resumeNote == null) return false;
        layer.removeView(resumeNote);
        resumeNote = null;
        if (sheet == null) pauseGame(false);
        return true;
    }

    private void padLost() {
        if (!tableReady || Pad.connected() != null) return;
        if (sheet != null && "padlost".equals(sheet.getTag())) return;
        final Ui.MaxHeight c = card();
        c.setTag("padlost");
        c.addView(Ui.text(act, "Controller disconnected", 20, Ui.INK, true));
        final TextView msg = Ui.text(act, "The game is paused until the controller is back. Or play on with touch controls.", 14, Ui.MUTE, false);
        c.addView(msg, Ui.fullWidth(act, 6));
        final LinearLayout row = new LinearLayout(act);
        row.addView(bigButton("Use touch controls", true, new Runnable() { public void run() {
            // then: show the touch buttons on screen, or play with them hidden?
            msg.setText("Show the touch buttons on screen? (They work either way.)");
            row.removeAllViews();
            row.addView(bigButton("Show them", true, new Runnable() { public void run() {
                prefs.edit().putBoolean("touchChoiceMade", true).apply();
                try { org.vpinball.app.jni.VPlusJNI.SetTouchOverlay(true); } catch (Throwable ignored) {}
                closeSheet();
            } }), weight());
            row.addView(gap());
            row.addView(bigButton("Hide them", false, new Runnable() { public void run() {
                prefs.edit().putBoolean("touchChoiceMade", true).apply();
                try { org.vpinball.app.jni.VPlusJNI.SetTouchOverlay(false); } catch (Throwable ignored) {}
                closeSheet();
            } }), weight());
        } }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(52)));
        c.addView(row, Ui.fullWidth(act, 12));
        if (sheet != null) closeSheetKeepPause();
        menuCard = null;
        showSheet(c);
    }

    void requestTouchHint() {
        if (hasPad() || prefs.getBoolean("touchChoiceMade", false)) return;
        if (!guidesDone) { touchHintPending = true; return; }
        touchHintPending = true;
        if (revealed && sheet == null) runPendingTouchHint();
        else if (!gotFrame) ui.postDelayed(new Runnable() { public void run() { if (!gotFrame && sheet == null) runPendingTouchHint(); } }, 4000);
    }

    private void runPendingTouchHint() {
        if (!touchHintPending) return;
        touchHintPending = false;
        showTouchHint();
    }

    /** Shows the touch areas and asks whether to keep them: nothing fades until the player decides. */
    void showTouchHint() {
        org.vpinball.app.jni.VPlusJNI.SetTouchOverlay(true);
        final Ui.MaxHeight c = card();
        c.setTag("touch");
        c.addView(Ui.text(act, "Touch controls", 19, Ui.INK, true));
        c.addView(Ui.text(act, "The outlined areas are buttons: flippers, plunger and more. Keep them on screen?", 14, Ui.MUTE, false), Ui.fullWidth(act, 4));
        LinearLayout row = new LinearLayout(act);
        row.addView(bigButton("Keep them", false, new Runnable() { public void run() {
            prefs.edit().putBoolean("touchChoiceMade", true).apply();
            closeTouchHint();
        } }), weight());
        row.addView(gap());
        row.addView(bigButton("Hide them", true, new Runnable() { public void run() {
            prefs.edit().putBoolean("touchChoiceMade", true).apply();
            org.vpinball.app.jni.VPlusJNI.SetTouchOverlay(false);
            closeTouchHint();
        } }), weight());
        c.addView(row, Ui.fullWidth(act, 10));
        c.addView(Ui.text(act, "Change this any time: Menu ▸ Settings ▸ Touch controls.", 12, Ui.FAINT, false), Ui.fullWidth(act, 8));
        touchCard = c;
        dmd.animate().alpha(0.2f).setDuration(200).start();
        int w = Math.min(px(460), layer.getWidth() - px(20));
        layer.addView(c, new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        Pad.prepare(c); // the game keeps running underneath
        if (hasPad()) Pad.focusFirst(c);
    }

    private View touchCard;

    private void closeTouchHint() {
        if (touchCard == null) return;
        layer.removeView(touchCard);
        touchCard = null;
        dmd.animate().alpha(1f).setDuration(200).start();
        if (sheet == null) pauseGame(false);
    }

    // ================================================================== engine requests
    /** Called (on the game thread) when the engine wants a menu, saw a new controller, or wants to explain touch. */
    public static void onEngine(final String what, final String arg) {
        final GameOverlay o = current;
        if (o == null) return;
        o.ui.post(new Runnable() { public void run() {
            if ("menu".equals(what)) {
                if (o.capturing) return;
                if (arg != null && (arg.contains("startup_wizard") || arg.contains("rules"))) return;
                if (o.sheet != null) o.closeSheet();
                else o.openMenu(arg != null && arg.contains("pov") ? TAB_TABLE : TAB_GAME);
            } else if ("controller".equals(what)) {
                // the engine found a controller: the map is shown after the first-start guides (or at once later)
                if (o.guidesDone && o.sheet == null && o.controllerDiagram == null && !mapShownThisRun.contains(String.valueOf(arg)) && padsShown.isEmpty()
                        && !String.valueOf(arg).equals(o.prefs.getString("lastPad", null))) {
                    mapShownThisRun.add(String.valueOf(arg));
                    o.showControllerCard(arg, true);
                }
            } else if ("touchhint".equals(what)) {
                o.requestTouchHint();
            }
        } });
    }

    /** Controller keys from PlayActivity. Returns true if the overlay used the key (it then doesn't reach the game). */
    public boolean onPadKey(KeyEvent e) {
        int k = e.getKeyCode();
        if (capturing) return false; // the engine is listening for a button
        if (resumeNote != null) { if (e.getAction() == KeyEvent.ACTION_UP) resumeFromNote(); return true; }
        if (controllerDiagram != null) {
            // the button map lights up whatever is pressed. Holding ✕ (A) about a second = OK, holding ○ (B) = change
            // buttons, with a bar filling on that button; a quick tap only lights up. OPTIONS still closes.
            controllerDiagram.onKey(e);
            boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
            if (k == KeyEvent.KEYCODE_BUTTON_A || k == KeyEvent.KEYCODE_BUTTON_B) {
                TextView target = k == KeyEvent.KEYCODE_BUTTON_A ? mapOk : mapChange;
                if (down && e.getRepeatCount() == 0) startHold(target);
                else if (!down) stopHold();
            }
            if ((k == KeyEvent.KEYCODE_BUTTON_START || k == KeyEvent.KEYCODE_BUTTON_SELECT) && e.getAction() == KeyEvent.ACTION_UP) closeSheet();
            return true;
        }
        if (k == KeyEvent.KEYCODE_BUTTON_START || k == KeyEvent.KEYCODE_BUTTON_SELECT || k == KeyEvent.KEYCODE_MENU) {
            if (e.getAction() == KeyEvent.ACTION_UP) {
                if (sheet != null) closeSheet();
                else if (serviceBar != null) closeService();
                else openMenu(TAB_GAME);
            }
            return true;
        }
        // Square (X on Xbox) is Extra ball for the engine; it also presses the machine's Buy-in / front button
        // (the "2" key tables listen for), so buying an extra ball works on machines like Twilight Zone
        if (k == KeyEvent.KEYCODE_BUTTON_X && sheet == null && serviceBar == null && e.getRepeatCount() == 0 && prefs.getBoolean("squareBuyIn", true))
            sendKey(KeyEvent.KEYCODE_2, e.getAction() == KeyEvent.ACTION_DOWN);
        if (touchCard != null) return Pad.navigate(touchCard, e, null, null, null);
        if (sheet == null && serviceBar != null) {
            // the service panel is a menu like any other: the D-pad moves between its buttons
            if (isDpad(k) || k == KeyEvent.KEYCODE_BUTTON_A || k == KeyEvent.KEYCODE_BUTTON_B)
                return Pad.navigate(serviceBar, e, new Runnable() { public void run() { closeService(); } }, null, null);
            return false;
        }
        if (sheet == null) {
            if (isDpad(k)) {
                if (e.getRepeatCount() == 0) dpad(k, e.getAction() == KeyEvent.ACTION_DOWN);
                return true;
            }
            return false;
        }
        Runnable back = new Runnable() { public void run() {
            if (menuTab == TAB_ALL && "controls".equals(settingsPage)) { settingsPage = ""; refreshTab(); }
            else closeSheet();
        } };
        Runnable prev = menuCard == null ? null : new Runnable() { public void run() { settingsPage = ""; openMenu(tabStep(-1)); } };
        Runnable next = menuCard == null ? null : new Runnable() { public void run() { settingsPage = ""; openMenu(tabStep(1)); } };
        Pad.navigate(sheet, e, back, prev, next);
        return true;
    }

    // ================================================================== first start of a game
    private boolean firstBoot;
    /** Set when this ROM has never run here (no saved machine memory): the machine may need one reset to finish its factory setup. */
    /** The first-start setup couldn't finish for this machine: once the table plays, a short tip on getting it going. */
    public void setFirstBoot(boolean b) { firstBoot = b; }

    private void setupTip() {
        if (!firstBoot || setupLoopDone) return;
        setupLoopDone = true;
        final LinearLayout n = new LinearLayout(act);
        n.setGravity(Gravity.CENTER_VERTICAL);
        n.setPadding(px(14), px(8), px(8), px(8));
        n.setBackground(Ui.round(Ui.withAlpha(Ui.SURFACE, 94), Ui.EDGE, px(14), px(1)));
        n.addView(Ui.text(act, "If the display is stuck on a message, Menu ▸ Game ▸ More ▸ Service menu ▸ Exit fixes it.", 14, Ui.INK, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final Runnable gone = new Runnable() { public void run() { if (n.getParent() != null) layer.removeView(n); } };
        TextView ok = smallButton("OK", true, gone);
        ok.setPadding(px(16), 0, px(16), 0);
        n.addView(ok, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(40)));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.min(Math.max(px(300), layer.getWidth() - px(24)), px(520)), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = px(28);
        layer.addView(n, lp);
        ui.postDelayed(gone, 15000);
    }

    // A brand-new machine may sit on "factory settings restored / bookkeeping totals cleared", flipping between those
    // two pictures until Cancel is pressed. Only on a machine's first start, the DMD is watched for a few seconds: if
    // it only shows a handful of different pictures (attract mode shows many), Cancel is pressed once.
    private boolean setupLoopDone;
    private long setupWatchFrom;
    private final java.util.HashSet<Integer> setupFrames = new java.util.HashSet<Integer>();
    private int setupChanges, setupLastHash;

    private void watchSetupLoop(int[] argb) {
        long now = SystemClock.uptimeMillis();
        if (!tableReady) return;
        if (setupWatchFrom == 0) { setupWatchFrom = now + 2500; return; }
        if (now < setupWatchFrom) return;
        int h = java.util.Arrays.hashCode(argb);
        if (h != setupLastHash) { setupChanges++; setupLastHash = h; }
        setupFrames.add(h);
        if (setupFrames.size() > 6) { setupLoopDone = true; return; } // a lively display: nothing to do
        if (now - setupWatchFrom > 9000) {
            setupLoopDone = true;
            if (setupChanges >= 4) ui.post(new Runnable() { public void run() { if (sheet == null && serviceBar == null) tap(KeyEvent.KEYCODE_7); } });
        }
    }

    private void showResizeCard() {
        Ui.MaxHeight c = card();
        c.addView(Ui.text(act, "The screen changed size", 20, Ui.INK, true));
        c.addView(Ui.text(act, "The table was set up for the old size, so it may look cut off or stretched. Restart it to fit this screen.", 14, Ui.MUTE, false));
        LinearLayout row = new LinearLayout(act);
        row.addView(bigButton("Restart table", true, new Runnable() { public void run() { closeSheet(); quit(true); } }), weight());
        row.addView(gap());
        row.addView(bigButton("Keep playing", false, new Runnable() { public void run() { resizeDeclined = true; closeSheet(); } }), weight());
        c.addView(row, Ui.fullWidth(act, 14));
        c.setTag("resize");
        showSheet(c);
    }

    private String status() {
        if (!overlayEnabled) return "The movable DMD is off for this table. Turn it on in the DMD tab of the library or on the table's page.";
        if (frames > 0) return "DMD: " + frameW + "×" + frameH + (colourFrame ? " in color" : "") + (rom != null && rom.length() > 0 ? " from " + rom : "") + ".";
        if (!tableReady) return "The table is still loading.";
        return "No DMD from this table yet. It appears once the game shows something on its display. Tables with only segment or reel displays have no DMD to move.";
    }

    // ================================================================== service menu and coin door
    //
    // While playing with no menu open, the controller D-pad is the machine's four service buttons:
    // up = Up, down = Down, right = Enter, left = Cancel (so up / down also set the machine's own volume, as on the
    // real machine with the door shut). The coin door only opens from Menu > Service menu, and closes when the
    // panel is left. Inside the panel the D-pad simply moves between its buttons, like every other menu.

    private static final int SVC_CANCEL = KeyEvent.KEYCODE_7, SVC_DOWN = KeyEvent.KEYCODE_8, SVC_UP = KeyEvent.KEYCODE_9, SVC_ENTER = KeyEvent.KEYCODE_0;

    private TextView doorState, doorButton;

    /** Opens or closes the coin door (a switch on the machine). */
    private void setDoor(boolean open) {
        if (open != doorOpen) {
            tap(Service.DOOR);
            doorOpen = open;
        }
        if (doorState != null) {
            doorState.setText(doorOpen ? "●  Door open" : "●  Door closed");
            doorState.setTextColor(doorOpen ? 0xFFFFB648 : Ui.MUTE);
            doorButton.setText(doorOpen ? "Close door" : "Open door");
        }
    }

    /** How far into the machine's menu the player went in the panel (Enter in, Cancel out). */
    private int svcDepth;

    private void countService(int key) {
        if (serviceBar == null) return;
        if (key == SVC_ENTER) svcDepth++;
        else if (key == SVC_CANCEL && svcDepth > 0) svcDepth--;
    }

    private void serviceKey(final int key, final boolean down) {
        if (down) countService(key);
        sendKey(key, down);
    }

    private void serviceTap(final int key) {
        countService(key);
        sendKey(key, true);
        ui.postDelayed(new Runnable() { public void run() { sendKey(key, false); } }, 90);
    }

    /** Menu > Service menu: opens the coin door and shows the machine's buttons. */
    private void openService() {
        if (serviceBar != null) return;
        final Service.Panel sp = Service.panel(system);
        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(px(14), px(10), px(14), px(14));
        bar.setBackground(Ui.round(Ui.withAlpha(Ui.SURFACE, 97), Ui.EDGE, px(20), px(1)));
        bar.setClickable(true); // touches on the bar don't reach the game

        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(act);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(Ui.text(act, "Service menu", 17, Ui.INK, true));
        if (sp.door) {
            doorState = Ui.text(act, "", 13, Ui.MUTE, true);
            titles.addView(doorState);
        } else titles.addView(Ui.text(act, sp.title, 12, Ui.MUTE, false));
        head.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (sp.door) {
            doorButton = smallButton("Open door", false, new Runnable() { public void run() { setDoor(!doorOpen); } });
            head.addView(doorButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(40)));
            head.addView(gap());
        }
        TextView x = Ui.text(act, "Done", 15, Ui.ACCENT_INK, true);
        x.setGravity(Gravity.CENTER);
        x.setPadding(px(16), 0, px(16), 0);
        x.setMinHeight(px(40));
        x.setBackground(Ui.round(Ui.ACCENT, Ui.ACCENT, px(14), 0));
        x.setContentDescription("Leave the service menu");
        x.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { closeService(); } });
        head.addView(x);
        bar.addView(head);

        String[] fn = {"Cancel", "Down", "Up", "Enter"};
        int[] keys = {SVC_CANCEL, SVC_DOWN, SVC_UP, SVC_ENTER};
        LinearLayout pad = new LinearLayout(act);
        for (int i = 0; i < 4; i++) {
            if (i > 0) pad.addView(gap());
            String real = i < sp.buttons.length ? sp.buttons[i].label : null;
            pad.addView(holdButton(new Service.Button(fn[i], keys[i]), real), new LinearLayout.LayoutParams(0, px(66), 1));
        }
        bar.addView(pad, Ui.fullWidth(act, 10));
        if (sp.extras.length > 0) {
            Ui.Flow more = new Ui.Flow(act);
            for (Service.Button e : sp.extras) more.addView(holdButton(e, null));
            bar.addView(more, Ui.fullWidth(act, 8));
        }

        int w = Math.min(px(560), layer.getWidth() - px(16));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = px(10);
        serviceBar = bar;
        svcDepth = 0;
        layer.addView(bar, lp);
        Pad.prepare(bar);
        if (sp.door) setDoor(true);
        if (hasPad()) bar.post(new Runnable() { public void run() { Pad.focusFirst(serviceBar); } });
    }

    /** Leaves the panel: backs out of the machine's menu only as far as the player went in, then closes the door. */
    private void closeService() {
        if (serviceBar == null) return;
        layer.removeView(serviceBar);
        serviceBar = null;
        doorState = null;
        doorButton = null;
        final int n = svcDepth;
        svcDepth = 0;
        // leave the operator menus at once, wherever they are: shut the door and restart the machine, which keeps the
        // settings it has saved and boots straight back into attract mode (a few seconds)
        setDoor(false);
        boolean reset = false;
        try { reset = org.vpinball.app.jni.VPlusJNI.ResetMachine(); } catch (Throwable ignored) {}
        if (reset) { toast("Back to the game: the machine restarts with your settings."); return; }
        for (int i = 0; i < n; i++) ui.postDelayed(new Runnable() { public void run() { tap(SVC_CANCEL); } }, 150 + i * 350);
    }

    // ------------------------------------------------------------------ machine volume
    private volatile boolean machineVolBusy;

    /**
     * The machine's own volume (its setting, like on the real machine). Read from its memory; moving the slider
     * presses the machine's own Up / Down buttons one step at a time and checks each step really changed it, so a
     * machine that works differently is never sent the wrong buttons more than once or twice.
     */
    private View machineVolumeRow() {
        if (!scores.volumeKnown()) {
            return Ui.text(act, "Machine volume: press D-pad Up / Down while playing (this machine's level can't be shown here).", 12, Ui.FAINT, false);
        }
        final int min = scores.volumeMin(), max = scores.volumeMax();
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, px(6), 0, px(4));
        LinearLayout top = new LinearLayout(act);
        top.addView(Ui.text(act, "Machine volume (its own setting)", 15, Ui.INK, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final TextView val = Ui.text(act, "…", 14, Ui.ACCENT, true);
        top.addView(val);
        row.addView(top);
        final android.widget.SeekBar sb = new android.widget.SeekBar(act);
        sb.setMax(max - min);
        sb.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        sb.setThumbTintList(android.content.res.ColorStateList.valueOf(Ui.INK));
        sb.setContentDescription("Machine volume");
        sb.setEnabled(false);
        row.addView(sb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(44)));
        final TextView note = Ui.text(act, "", 12, Ui.FAINT, false);
        row.addView(note);
        new Thread(new Runnable() { public void run() {
            final int cur = scores.machineVolume();
            ui.post(new Runnable() { public void run() {
                if (cur < 0) { val.setText("?"); note.setText("Start the table first, then try again."); return; }
                val.setText(cur + " / " + max);
                sb.setProgress(cur - min);
                sb.setEnabled(!doorOpen);
                if (doorOpen) note.setText("Close the coin door to change it here.");
            } });
        } }, "MachineVol").start();
        sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(android.widget.SeekBar s, int p, boolean user) { if (user) val.setText((p + min) + " / " + max); }
            public void onStartTrackingTouch(android.widget.SeekBar s) {}
            public void onStopTrackingTouch(android.widget.SeekBar s) { stepMachineVolume(s.getProgress() + min, sb, val, note, min, max); }
        });
        return row;
    }

    private void stepMachineVolume(final int target, final android.widget.SeekBar sb, final TextView val, final TextView note, final int min, final int max) {
        if (machineVolBusy) return;
        machineVolBusy = true;
        note.setText("Setting the machine's volume…");
        new Thread(new Runnable() { public void run() {
            int cur = scores.machineVolume(), stuck = 0;
            String result = null;
            for (int i = 0; i < 80 && cur >= 0 && cur != target; i++) {
                final int key = cur < target ? SVC_UP : SVC_DOWN;
                ui.post(new Runnable() { public void run() { tap(key); } });
                try { Thread.sleep(320); } catch (InterruptedException e) { break; }
                int now = scores.machineVolume();
                if (now == cur) {
                    if (++stuck >= 3) { result = "This machine doesn't change its volume with Up / Down while playing. Use its service menu instead."; break; }
                } else stuck = 0;
                cur = now;
            }
            final int fin = cur;
            final String r = result;
            ui.post(new Runnable() { public void run() {
                machineVolBusy = false;
                if (fin >= 0) { val.setText(fin + " / " + max); sb.setProgress(fin - min); }
                note.setText(r != null ? r : "");
            } });
        } }, "MachineVolSet").start();
    }

    // ------------------------------------------------------------------ lighting and nudge
    private float[] light;

    private void buildLighting(LinearLayout b) {
        final float[] v = new float[9];
        try { if (!org.vpinball.app.jni.VPlusJNI.GetLight(v)) return; } catch (Throwable t) { return; }
        light = v;
        section(b, "Lighting");
        b.addView(liveRow("Brightness", Math.round(v[0] * 100), 0, 400, "%", new DmdPanel.IntPick() { public void pick(int x) { setLight(0, x / 100f); } }, endLight));
        b.addView(Ui.text(act, "Tone style", 15, Ui.INK, false), Ui.fullWidth(act, 8));
        Ui.Flow tones = new Ui.Flow(act);
        String[] tn = {"Classic", "Natural", "Film", "Neutral"};
        String[] tAbout = {"Reinhard: bright, soft highlights", "AgX: balanced (default)", "Filmic: more contrast", "Neutral: true colors"};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            tones.addView(Ui.chip(act, tn[i], Math.round(v[1]) == i, new Runnable() { public void run() { setLight(1, k); endLight.run(); refreshTab(); } }));
        }
        b.addView(tones);
        b.addView(Ui.text(act, tAbout[Math.max(0, Math.min(3, Math.round(v[1])))], 12, Ui.FAINT, false));
        b.addView(Ui.toggleRow(act, "Bloom (glow around lights)", "Off makes bright lights crisper and can help dark tables look clearer", v[2] == 0, new Ui.ToggleListener() {
            public void set(boolean on) { setLight(2, on ? 0 : 1); endLight.run(); } }));
        b.addView(Ui.text(act, "Room light", 15, Ui.INK, false), Ui.fullWidth(act, 8));
        Ui.Flow modes = new Ui.Flow(act);
        String[] mn = {"Table's own", "My level", "Time of day"};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            modes.addView(Ui.chip(act, mn[i], Math.round(v[3]) == i, new Runnable() { public void run() {
                if (k == 2) { float[] ll = latLong(); setLight(5, ll[0]); setLight(6, ll[1]); }
                setLight(3, k); endLight.run(); refreshTab();
            } }));
        }
        b.addView(modes);
        int m = Math.round(v[3]);
        if (m == 1) b.addView(liveRow("Light level (night to day)", Math.round(v[4] * 100), 0, 100, "%", new DmdPanel.IntPick() { public void pick(int x) { setLight(4, x / 100f); } }, endLight));
        else b.addView(Ui.text(act, m == 0 ? "The light the table's author set." : "Follows real daylight where you are (from your time zone): brighter by day, darker at night.", 12, Ui.FAINT, false));

        final Settings.Group ml = Settings.placedGroup(act, "More lighting");
        if (ml != null) {
            LinearLayout more = fold(b, "game-light-more", "More lighting");
            more.addView(Ui.text(act, "These are the same for every table and apply the next time a table starts.", 12, Ui.FAINT, false));
            Settings.Group c = new Settings.Group();
            c.title = "";
            c.items.addAll(ml.items);
            Settings.render(act, more, java.util.Collections.singletonList(c), new Settings.EngineValues(), true, "game-light");
        }

        section(b, "Nudge");
        b.addView(liveRow("Touch nudge strength", Math.round(v[7] * 100), 0, 200, "%", new DmdPanel.IntPick() { public void pick(int x) { setLight(7, x / 100f); } }, null));
        b.addView(Ui.text(act, "Tapping the nudge areas of the screen (and the nudge keys).", 12, Ui.FAINT, false));
        b.addView(liveRow("Controller nudge strength", Math.round(v[8] * 100), 0, 300, "%", new DmdPanel.IntPick() { public void pick(int x) { setLight(8, x / 100f); } }, null));
        b.addView(Ui.text(act, "Each flick of the left stick is one bump in that direction; flick back and forth to shake the table. Low barely moves the ball, high can tilt it.", 12, Ui.FAINT, false));
    }

    private final Runnable endLight = new Runnable() { public void run() {
        try { org.vpinball.app.jni.VPlusJNI.EndViewEdit(); } catch (Throwable ignored) {}
    } };

    /** Sets a lighting / nudge value now and remembers it for this table. */
    private void setLight(int what, float value) {
        try { org.vpinball.app.jni.VPlusJNI.SetLight(what, value); } catch (Throwable ignored) {}
        if (light != null) light[what] = value;
        String[] saved = prefs.getString("light:" + table, ",,,,,,,,").split(",", -1);
        String[] out = new String[9];
        for (int i = 0; i < 9; i++) out[i] = i < saved.length ? saved[i] : "";
        out[what] = String.valueOf(value);
        SharedPreferences.Editor ed = prefs.edit().putString("light:" + table, android.text.TextUtils.join(",", out));
        if (what == 7) ed.putBoolean("nudgeSplit:" + table, true);
        ed.apply();
    }

    /** Puts back this table's saved lighting and nudge at start. */
    private void applySavedLight() {
        // controller nudge: its own default (stronger than touch, one bump per flick) until the player sets one
        try { org.vpinball.app.jni.VPlusJNI.SetLight(8, prefs.getFloat("stickNudgeDefault", 1.5f)); } catch (Throwable ignored) {}
        if (!prefs.getBoolean("nudgeSplit:" + table, false)) {
            try { org.vpinball.app.jni.VPlusJNI.SetLight(7, 1f); } catch (Throwable ignored) {}
        }
        String s = prefs.getString("light:" + table, null);
        if (s == null) return;
        String[] a = s.split(",", -1);
        // a touch strength saved before touch and controller had their own sliders is dropped (it was often raised
        // for the controller, which made touch far too strong)
        boolean touchOwn = prefs.getBoolean("nudgeSplit:" + table, false);
        // light level and position before the mode that uses them
        int[] order = {0, 1, 2, 4, 5, 6, 7, 8, 3};
        for (int i : order) {
            if (i == 7 && !touchOwn) continue;
            if (i >= a.length || a[i].length() == 0) continue;
            try { org.vpinball.app.jni.VPlusJNI.SetLight(i, Float.parseFloat(a[i])); } catch (Throwable ignored) {}
        }
        ui.postDelayed(endLight, 500);
    }

    /** Rough latitude / longitude from the phone's time zone (enough for sunrise and sunset). */
    static float[] latLong() {
        java.util.TimeZone tz = java.util.TimeZone.getDefault();
        float lon = tz.getRawOffset() / 3600000f * 15f;
        String id = tz.getID();
        float lat = id.startsWith("America/") ? 38 : id.startsWith("Europe/") ? 50 : id.startsWith("Australia/") ? -33
                : id.startsWith("Africa/") ? 5 : id.startsWith("Asia/") ? 30 : id.startsWith("Pacific/Auckland") ? -40 : 35;
        if (id.contains("Argentina") || id.contains("Sao_Paulo") || id.contains("Santiago")) lat = -30;
        return new float[]{lat, lon};
    }

    // ------------------------------------------------------------------ volume
    private int volumeNow(int which) {
        int v = -1;
        try { v = org.vpinball.app.jni.VPlusJNI.GetVolume(which); } catch (Throwable ignored) {}
        if (v < 0) v = Engine.getInt("Player", which == 0 ? "MusicVolume" : "SoundVolume", 100);
        return v;
    }

    private void setVolume(int which, int v) {
        v = Math.max(0, Math.min(100, v));
        try { org.vpinball.app.jni.VPlusJNI.SetVolume(which, v); } catch (Throwable ignored) {}
    }

    /** A live volume slider. which: 0 game (ROM, music and backglass), 1 table (mechanical sounds). */
    private View volumeRow(final int which, String title) {
        return liveRow(title, volumeNow(which), 0, 100, "%", new DmdPanel.IntPick() { public void pick(int v) { setVolume(which, v); } }, null);
    }

    // ------------------------------------------------------------------ controller D-pad while playing
    private int hatX, hatY;

    private static boolean isDpad(int k) {
        return k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT;
    }

    /** No menu open: the D-pad is the machine's service buttons, held for as long as it is pressed. */
    private void dpad(int dir, boolean down) {
        if (!tableReady) return;
        int key = dir == KeyEvent.KEYCODE_DPAD_LEFT ? SVC_CANCEL : dir == KeyEvent.KEYCODE_DPAD_DOWN ? SVC_DOWN : dir == KeyEvent.KEYCODE_DPAD_UP ? SVC_UP : SVC_ENTER;
        sendKey(key, down);
    }

    /** Joystick motion (the PlayStation D-pad arrives this way). Returns true when the overlay used it. */
    private int lastNavDir;
    private long lastNavAt;

    public boolean onPadMotionEvent(MotionEvent e) {
        if (capturing) return false;
        if (controllerDiagram != null) { controllerDiagram.onMotion(e); return true; }
        View root = touchCard != null ? touchCard : sheet != null ? sheet : serviceBar;
        if (root == null) { onPadMotion(e); return false; }
        float hx = e.getAxisValue(MotionEvent.AXIS_HAT_X), hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        float sx = e.getAxisValue(MotionEvent.AXIS_X), sy = e.getAxisValue(MotionEvent.AXIS_Y);
        float x = Math.abs(hx) > 0.5f ? hx : Math.abs(sx) > 0.6f ? sx : 0;
        float y = Math.abs(hy) > 0.5f ? hy : Math.abs(sy) > 0.6f ? sy : 0;
        int dir = y < 0 ? KeyEvent.KEYCODE_DPAD_UP : y > 0 ? KeyEvent.KEYCODE_DPAD_DOWN : x < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : x > 0 ? KeyEvent.KEYCODE_DPAD_RIGHT : 0;
        // first move at once, then repeat while held (after a short pause), like a keyboard
        if (dir != lastNavDir) {
            lastNavDir = dir;
            ui.removeCallbacks(navRepeat);
            if (dir != 0) {
                Pad.navigate(root, new KeyEvent(KeyEvent.ACTION_DOWN, dir), null, null, null);
                ui.postDelayed(navRepeat, 450);
            }
        }
        return true;
    }

    private final Runnable navRepeat = new Runnable() { public void run() {
        View root = touchCard != null ? touchCard : sheet != null ? sheet : serviceBar;
        if (lastNavDir == 0 || root == null) return;
        Pad.navigate(root, new KeyEvent(KeyEvent.ACTION_DOWN, lastNavDir), null, null, null);
        ui.postDelayed(this, 90);
    } };

    private long navHeldSince;

    /** The D-pad as hat axes while playing: turned into presses and releases. */
    public void onPadMotion(MotionEvent e) {
        int nx = Math.round(e.getAxisValue(MotionEvent.AXIS_HAT_X)), ny = Math.round(e.getAxisValue(MotionEvent.AXIS_HAT_Y));
        if (nx != hatX) {
            if (hatX != 0) dpad(hatX < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT, false);
            if (nx != 0) dpad(nx < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT, true);
            hatX = nx;
        }
        if (ny != hatY) {
            if (hatY != 0) dpad(hatY < 0 ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN, false);
            if (ny != 0) dpad(ny < 0 ? KeyEvent.KEYCODE_DPAD_UP : KeyEvent.KEYCODE_DPAD_DOWN, true);
            hatY = ny;
        }
    }

    /** A button that holds its key down for as long as it is touched (menus auto-repeat on a long press). */
    private View holdButton(final Service.Button btn, String sub) {
        final LinearLayout t = new LinearLayout(act);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        final TextView main = Ui.text(act, btn.label, sub != null ? 17 : 14, Ui.INK, true);
        main.setGravity(Gravity.CENTER);
        t.addView(main);
        if (sub != null && !sub.equalsIgnoreCase(btn.label)) {
            TextView s = Ui.text(act, sub, 11, Ui.MUTE, false);
            s.setGravity(Gravity.CENTER);
            t.addView(s);
        }
        if (sub == null) { t.setMinimumHeight(px(40)); t.setPadding(px(14), 0, px(14), 0); }
        t.setBackground(Ui.round(Ui.SURFACE2, Ui.EDGE, px(14), px(1)));
        t.setContentDescription(btn.label + " button");
        t.setClickable(true);
        t.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (isSvc(btn.key)) serviceKey(btn.key, true); else sendKey(btn.key, true);
                        t.setBackground(Ui.round(Ui.ACCENT, Ui.ACCENT, px(14), px(1)));
                        main.setTextColor(Ui.ACCENT_INK);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (isSvc(btn.key)) serviceKey(btn.key, false); else sendKey(btn.key, false);
                        t.setBackground(Ui.round(Ui.SURFACE2, Ui.EDGE, px(14), px(1)));
                        main.setTextColor(Ui.INK);
                        return true;
                }
                return true;
            }
        });
        // controller: A presses it briefly
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { if (isSvc(btn.key)) serviceTap(btn.key); else tap(btn.key); } });
        return t;
    }

    private static boolean isSvc(int k) { return k == SVC_CANCEL || k == SVC_DOWN || k == SVC_UP || k == SVC_ENTER; }

    // ------------------------------------------------------------------ widgets
    private void section(LinearLayout b, String s) {
        TextView t = Ui.text(act, s, 16, Ui.INK, true);
        t.setPadding(px(2), px(16), 0, px(6));
        b.addView(t);
    }

    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, px(52), 1); }
    private View gap() { View v = new View(act); v.setLayoutParams(new LinearLayout.LayoutParams(px(8), 1)); return v; }

    private TextView bigButton(String s, boolean primary, final Runnable r) {
        TextView b = Ui.text(act, s, 16, primary ? Ui.ACCENT_INK : Ui.INK, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.round(primary ? Ui.ACCENT : Ui.SURFACE2, primary ? Ui.ACCENT : Ui.EDGE, px(14), px(1)));
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return b;
    }

    private TextView smallButton(String s, boolean on, final Runnable r) {
        TextView b = Ui.text(act, s, 14, on ? Ui.ACCENT_INK : Ui.INK, on);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.round(on ? Ui.ACCENT : Ui.SURFACE2, on ? Ui.ACCENT : Ui.EDGE, px(12), px(1)));
        if (r != null) b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return b;
    }

    private View line(String title, String sub, final Runnable r) {
        LinearLayout l = new LinearLayout(act);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setMinimumHeight(px(52));
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(px(2), px(8), px(2), px(8));
        l.addView(Ui.text(act, title, 15, Ui.INK, false));
        if (sub != null) l.addView(Ui.text(act, sub, 12, Ui.MUTE, false));
        l.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return l;
    }

    private TextView colourChip(String name, int color, boolean on, final String value) {
        TextView t = Ui.text(act, value == null ? name : "●  " + name, 14, Ui.INK, on);
        if (value != null) {
            android.text.SpannableString s = new android.text.SpannableString("●  " + name);
            s.setSpan(new android.text.style.ForegroundColorSpan(color | 0xFF000000), 0, 1, 0);
            t.setText(s);
        }
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setMinHeight(px(42));
        t.setPadding(px(12), 0, px(14), 0);
        int edge = on ? (value == null ? Ui.ACCENT : (color | 0xFF000000)) : Ui.EDGE;
        t.setBackground(Ui.round(Ui.SURFACE2, edge, px(21), px(on ? 2 : 1)));
        t.setFocusable(true);
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            DmdColors.setOverride(act, table, value);
            colourGen++; look = null;
            refreshTab();
        } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = px(8);
        t.setLayoutParams(lp);
        return t;
    }

    // ------------------------------------------------------------------ talking to the engine
    /** Engine keys: 5 coin, 1 start; service keys come from Service. */
    private void tap(final int keycode) {
        if (!sendKey(keycode, true)) { toast("The game didn't accept the key."); return; }
        ui.postDelayed(new Runnable() { public void run() { sendKey(keycode, false); } }, 90);
    }

    private static Method keyDown, keyUp;

    private static boolean sendKey(int keycode, boolean down) {
        try {
            if (keyDown == null) {
                Class<?> sdl = Class.forName("org.libsdl.app.SDLActivity");
                keyDown = sdl.getMethod("onNativeKeyDown", int.class);
                keyUp = sdl.getMethod("onNativeKeyUp", int.class);
            }
            (down ? keyDown : keyUp).invoke(null, keycode);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "key", t);
            return false;
        }
    }

    private void quit(boolean restart) {
        if (restart) prefs.edit().putString("relaunch", table).apply();
        pauseGame(false);
        Engine.stop();
        ui.postDelayed(new Runnable() { public void run() { if (!act.isFinishing()) Engine.stop(); } }, 2500);
        ui.postDelayed(new Runnable() { public void run() {
            if (!act.isFinishing()) toast("The table is still closing…");
        } }, 5000);
    }

    private void toast(String s) { android.widget.Toast.makeText(act, s, android.widget.Toast.LENGTH_LONG).show(); }
}
