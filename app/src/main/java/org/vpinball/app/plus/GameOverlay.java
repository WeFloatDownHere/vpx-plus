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
    static final int TAB_GAME = 0, TAB_DMD = 1, TAB_TABLE = 2, TAB_ALL = 3;

    private static GameOverlay current;

    private final Activity act;
    private final SharedPreferences prefs;
    private final String table;
    private final float dp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final long startedAt = SystemClock.uptimeMillis();
    private FrameLayout layer;
    private DmdView dmd;
    private View menuZone;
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
        float[] saved = savedView();
        if (saved != null) {
            for (int i = 0; i < saved.length; i++) org.vpinball.app.jni.VPlusJNI.SetView(i, saved[i]);
            ui.postDelayed(new Runnable() { public void run() { org.vpinball.app.jni.VPlusJNI.EndViewEdit(); } }, 400);
        }
        startPolling();
    }

    // ================================================================== setup
    private GameOverlay(Activity a, String table) {
        act = a;
        this.table = table;
        prefs = Vpx.prefs(a);
        dp = a.getResources().getDisplayMetrics().density;
        rom = "";
        hidden = prefs.getBoolean("ovHidden:" + table, false);
        locked = prefs.getBoolean("dmdLocked", false);
        unlit = prefs.getInt("dmdUnlit", 60);
        overlayEnabled = DmdPanel.overlayFor(a, table);
    }

    private int px(float v) { return (int) (v * dp + 0.5f); }

    private void install() {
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

        // The engine opens its own menu when the top-right of the screen is touched. Take that spot so it
        // opens this menu instead. Added first so a DMD placed up there still sits on top and can be dragged.
        menuZone = new View(act);
        menuZone.setContentDescription("Game menu");
        menuZone.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_UP) openMenu(TAB_GAME);
                return true;
            }
        });
        layer.addView(menuZone, new FrameLayout.LayoutParams(0, 0));

        dmd = new DmdView(act);
        dmd.setDots(prefs.getInt("dmdDots", DmdView.DOTS_ROUND));
        dmd.setBackgroundAlpha(prefs.getBoolean("dmdSeeThrough", false) ? 90 : 255);
        dmd.setVisibility(View.GONE);
        dmd.setContentDescription("DMD. Drag to move, drag a corner to resize, tap for options.");
        dmd.setOnTouchListener(new DmdTouch());
        layer.addView(dmd, new FrameLayout.LayoutParams(px(320), px(80)));

        menuPill = Ui.text(act, "Menu", 13, Color.WHITE, true);
        menuPill.setGravity(Gravity.CENTER);
        menuPill.setBackground(Ui.round(0x99181310, 0x66FFB066, px(16), px(1)));
        menuPill.setPadding(px(14), 0, px(14), 0);
        menuPill.setAlpha(0.6f);
        menuPill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(34), Gravity.TOP | Gravity.END);
        plp.setMargins(0, px(8), px(10), 0);
        layer.addView(menuPill, plp);

        act.addContentView(layer, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ui.postDelayed(new Runnable() { public void run() { if (sheet == null) menuPill.animate().alpha(0.25f).setDuration(600).start(); } }, 5000);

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
        } }, "SystemScan").start();
    }

    public void shutdown() {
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
        if (!gotFrame || newSize) {
            gotFrame = true;
            ui.post(new Runnable() { public void run() {
                if (!hidden) dmd.setVisibility(View.VISIBLE);
                applyLayout();
                if (!prefs.getBoolean("ovHint3", false) && !locked) {
                    prefs.edit().putBoolean("ovHint3", true).apply();
                    dmd.flashHandles();
                    toast("Drag the DMD to move it. Drag a corner to resize. Tap it for options.");
                }
            } });
        }
    }

    private void onDisconnected() {
        ui.post(new Runnable() { public void run() { gotFrame = false; dmd.setVisibility(View.GONE); } });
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
        return orient().equals("land") ? new float[]{0.30f, 0.11f, 0.40f} : new float[]{0.04f, 0.11f, 0.92f};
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
        FrameLayout.LayoutParams z = (FrameLayout.LayoutParams) menuZone.getLayoutParams();
        z.width = W / 2; z.height = Math.max(px(44), H / 10);
        z.leftMargin = W - z.width; z.topMargin = 0;
        z.gravity = Gravity.TOP | Gravity.START;
        menuZone.setLayoutParams(z);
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
            if (now.equals(boundsAtStart) || resizeAsked || resizeDeclined) return;
            if (SystemClock.uptimeMillis() - startedAt < 4000) { boundsAtStart = now; return; } // still starting up
            resizeAsked = true;
            showResizeCard();
        }
    };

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
                    if (!moved && SystemClock.uptimeMillis() - downAt < 450) openMenu(TAB_DMD);
                    else saveLayout(false);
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
    private void openMenu(int tab) {
        menuTab = tab;
        pauseGame(true);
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
        pauseGame(true);
        if (sheet != null) layer.removeView(sheet);
        menuPill.animate().alpha(0.9f).setDuration(150).start();
        sheet = new FrameLayout(act);
        sheet.setBackgroundColor(0x99000000);
        sheet.setClickable(true);
        sheet.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { closeSheet(); } });
        int W = layer.getWidth(), H = layer.getHeight();
        int w = Math.min(px(560), W - px(20));
        boolean viewTab = menuTab == TAB_TABLE && card != null && card.getTag() == null;
        // while adjusting the view, keep the table visible: no dimming, panel docked low and shorter
        if (viewTab) sheet.setBackgroundColor(0x00000000);
        if (card instanceof Ui.MaxHeight) ((Ui.MaxHeight) card).setMax((int) (H * (viewTab ? 0.48f : 0.9f)));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, viewTab ? Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL : Gravity.CENTER);
        if (viewTab) clp.bottomMargin = px(8);
        sheet.addView(card, clp);
        layer.addView(sheet, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void closeSheet() {
        if (sheet == null) return;
        layer.removeView(sheet);
        sheet = null;
        if (viewEditing) { viewEditing = false; org.vpinball.app.jni.VPlusJNI.EndViewEdit(); saveView(); }
        pauseGame(false);
        menuScroll = null;
        menuPill.animate().alpha(0.25f).setDuration(400).start();
    }

    private Ui.MaxHeight card() {
        Ui.MaxHeight c = new Ui.MaxHeight(act);
        c.setPadding(px(16), px(12), px(16), px(14));
        c.setBackground(Ui.round(0xF8151009, 0xFF3A2E24, px(20), px(1)));
        c.setClickable(true);
        return c;
    }

    private View buildMenu() {
        Ui.MaxHeight c = card();
        // header
        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(act, Meta.info(act, table).name, 19, Ui.INK, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView x = Ui.text(act, "✕", 20, Ui.MUTE, true);
        x.setGravity(Gravity.CENTER);
        x.setMinWidth(px(44)); x.setMinHeight(px(44));
        x.setContentDescription("Close menu");
        x.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { closeSheet(); } });
        head.addView(x);
        c.addView(head);

        // tabs
        LinearLayout tabs = new LinearLayout(act);
        tabs.setBackground(Ui.round(0xFF0D0A08, 0xFF2C241D, px(12), px(1)));
        tabs.setPadding(px(3), px(3), px(3), px(3));
        String[] names = {"Game", "DMD", "View", "Settings"};
        for (int i = 0; i < names.length; i++) {
            final int k = i;
            TextView t = Ui.text(act, names[i], 14, i == menuTab ? Ui.ACCENT_INK : Ui.INK, true);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(px(42));
            if (i == menuTab) t.setBackground(Ui.round(Ui.ACCENT, Ui.ACCENT, px(9), 0));
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { openMenu(k); } });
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

        // content
        ScrollView sv = new ScrollView(act);
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, px(4), 0, px(8));
        switch (menuTab) {
            case TAB_DMD: buildDmdTab(body); break;
            case TAB_TABLE: buildViewTab(body); break;
            case TAB_ALL: buildSettingsTab(body); break;
            default: buildGameTab(body);
        }
        sv.addView(body);
        menuScroll = sv;
        c.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return c;
    }

    private void buildGameTab(LinearLayout b) {
        LinearLayout row = new LinearLayout(act);
        row.addView(bigButton("Resume", true, new Runnable() { public void run() { closeSheet(); } }), weight());
        row.addView(gap());
        row.addView(bigButton("Quit table", false, new Runnable() { public void run() { closeSheet(); quit(false); } }), weight());
        b.addView(row, Ui.fullWidth(act, 10));
        LinearLayout row2 = new LinearLayout(act);
        row2.addView(bigButton("Insert coin", false, new Runnable() { public void run() { tap(KeyEvent.KEYCODE_5); toast("Coin inserted"); } }), weight());
        row2.addView(gap());
        row2.addView(bigButton("Start game", false, new Runnable() { public void run() { closeSheet(); tap(KeyEvent.KEYCODE_1); } }), weight());
        b.addView(row2, Ui.fullWidth(act, 8));
        b.addView(Ui.text(act, pausedByMenu ? "Paused while this menu is open." : "The table is still loading.", 13, Ui.FAINT, false), Ui.fullWidth(act, 8));

        b.addView(bigButton("Service menu (open the coin door)", false, new Runnable() { public void run() { closeSheet(); openService(); } }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(52)) {{ topMargin = px(8); }});

        section(b, "Right now");
        b.addView(line("Restart table", "Start this table again from the beginning", new Runnable() { public void run() { closeSheet(); quit(true); } }));
        b.addView(Ui.divider(act));
        b.addView(line("DMD options", "Colours, size, position, style", new Runnable() { public void run() { openMenu(TAB_DMD); } }));
        b.addView(Ui.divider(act));
        b.addView(line("Adjust the view", "Camera angle, zoom and position, live", new Runnable() { public void run() { openMenu(TAB_TABLE); } }));

        section(b, "Status");
        b.addView(Ui.text(act, status(), 13, Ui.MUTE, false));
    }

    private void buildDmdTab(LinearLayout b) {
        b.addView(Ui.text(act, gotFrame ? "Drag the DMD to move it. Drag a corner, or pinch, to resize." : status(), 13, Ui.MUTE, false), Ui.fullWidth(act, 6));
        section(b, "Colour (saved for this table)");
        HorizontalScrollView hs = new HorizontalScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(act);
        String ov = DmdColors.override(act, table);
        chips.addView(colourChip("From DMD settings", 0, ov == null, null));
        for (String[] e : DmdColors.EFFECTS) chips.addView(colourChip(e[1], Color.parseColor(e[5]), ("palette:" + e[0]).equals(ov), "palette:" + e[0]));
        for (String[] p : DmdColors.PALETTES) chips.addView(colourChip(p[1], Color.parseColor(p[4]), ("palette:" + p[0]).equals(ov), "palette:" + p[0]));
        for (String[] p : DmdColors.PRESETS) chips.addView(colourChip(p[1], Color.parseColor(p[2]), ("preset:" + p[0]).equals(ov), "preset:" + p[0]));
        hs.addView(chips);
        b.addView(hs);

        section(b, "Dots");
        LinearLayout seg = new LinearLayout(act);
        String[] dn = {"Round", "Square", "Smooth"};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            seg.addView(smallButton(dn[i], dmd.dots() == i, new Runnable() { public void run() {
                dmd.setDots(k); prefs.edit().putInt("dmdDots", k).apply(); openMenu(TAB_DMD);
            } }), new LinearLayout.LayoutParams(0, px(44), 1));
            if (i < 2) seg.addView(gap());
        }
        b.addView(seg);
        b.addView(DmdPanel.sliderRow(act, "Unlit dots", "How visible the dark dots are", unlit, 0, 100, new DmdPanel.IntPick() {
            public void pick(int v) { unlit = v; prefs.edit().putInt("dmdUnlit", v).apply(); colourGen++; look = null; }
        }));

        section(b, "Placement");
        final boolean see = prefs.getBoolean("dmdSeeThrough", false);
        b.addView(DmdPanel.switchRow(act, "See-through background", null, see, new DmdPanel.Toggle() {
            public void set(boolean on) { prefs.edit().putBoolean("dmdSeeThrough", on).apply(); dmd.setBackgroundAlpha(on ? 90 : 255); }
        }));
        b.addView(DmdPanel.switchRow(act, "Lock in place", "Touches on the DMD go to the game", locked, new DmdPanel.Toggle() {
            public void set(boolean on) { locked = on; prefs.edit().putBoolean("dmdLocked", on).apply(); }
        }));
        b.addView(DmdPanel.switchRow(act, "Show the DMD", null, !hidden, new DmdPanel.Toggle() {
            public void set(boolean on) {
                hidden = !on;
                prefs.edit().putBoolean("ovHidden:" + table, hidden).apply();
                dmd.setVisibility(!hidden && gotFrame ? View.VISIBLE : View.GONE);
            }
        }));
        b.addView(line("Use this spot for every table", null, new Runnable() { public void run() { saveLayout(true); toast("Saved as the default spot"); } }));
        b.addView(Ui.divider(act));
        b.addView(line("Reset size and position", null, new Runnable() { public void run() { resetLayout(); } }));
    }

    /** App-wide settings, the same list as the library's Settings tab. */
    private void buildSettingsTab(LinearLayout b) {
        b.addView(Ui.text(act, "For every table. Picture and sound changes show when you close this menu; a few apply the next time a table starts.", 13, Ui.MUTE, false), Ui.fullWidth(act, 6));
        Settings.render(act, b, Settings.groups(act), new Settings.EngineValues(), true, "game-all");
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

    private void buildViewTab(LinearLayout b) {
        if (!tableReady) { b.addView(Ui.text(act, "Available once the table has loaded.", 14, Ui.MUTE, false)); return; }
        final float[] v = new float[13];
        if (!org.vpinball.app.jni.VPlusJNI.GetView(v)) { b.addView(Ui.text(act, "Available once the table has loaded.", 14, Ui.MUTE, false)); return; }
        if (viewOriginal == null) {
            float[] saved = savedView();
            // the table's own view is what was there before any saved changes were applied
            viewOriginal = prefs.getString("viewOrig:" + table, null) != null ? parse(prefs.getString("viewOrig:" + table, null)) : v.clone();
            if (saved == null) prefs.edit().putString("viewOrig:" + table, join(v)).apply();
        }
        viewNow = v;
        b.addView(Ui.text(act, "Changes show on the table right away and are kept for this table.", 13, Ui.MUTE, false), Ui.fullWidth(act, 6));
        final int mode = Math.round(v[0]);
        LinearLayout seg = new LinearLayout(act);
        String[] modes = {"Classic", "Camera", "Window"};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            seg.addView(smallButton(modes[i], mode == i, new Runnable() { public void run() { setView(0, k); openMenu(TAB_TABLE); } }), new LinearLayout.LayoutParams(0, px(44), 1));
            if (i < 2) seg.addView(gap());
        }
        b.addView(seg, Ui.fullWidth(act, 6));
        b.addView(Ui.text(act, mode == 0 ? "Classic: the original look, with layback." : mode == 1 ? "Camera: a real camera looking at the table." : "Window: the screen is a window onto the table (for cabinets).", 12, Ui.FAINT, false));
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        if (mode != 2) {
            viewSlider(card, "Zoom (field of view)", 2, 25, 90, 1, "°", 1);
            viewSlider(card, "Tilt (look at)", 1, 0, 1, 0.01f, "%", 100);
        }
        if (mode == 0) viewSlider(card, "Layback", 3, -90, 90, 1, "°", 1);
        viewSlider(card, "Camera height", 9, -100 * VPU_PER_CM, 100 * VPU_PER_CM, VPU_PER_CM, " cm", 1 / VPU_PER_CM);
        viewSlider(card, "Camera distance", 8, -100 * VPU_PER_CM, 100 * VPU_PER_CM, VPU_PER_CM, " cm", 1 / VPU_PER_CM);
        viewSlider(card, "Camera left / right", 7, -30 * VPU_PER_CM, 30 * VPU_PER_CM, VPU_PER_CM * 0.5f, " cm", 1 / VPU_PER_CM);
        viewSlider(card, "Shift up / down", 11, -20, 50, 0.5f, "", 1);
        viewSlider(card, "Shift left / right", 10, -30, 30, 0.5f, "", 1);
        viewSlider(card, "Table width", 4, 0.5f, 1.5f, 0.01f, "%", 100);
        viewSlider(card, "Table length", 5, 0.5f, 1.5f, 0.01f, "%", 100);
        viewSlider(card, "Table height", 6, 0.5f, 1.5f, 0.01f, "%", 100);
        b.addView(card);
        section(b, "Rotate");
        LinearLayout rot = new LinearLayout(act);
        int[] angles = {0, 90, 180, 270};
        for (int i = 0; i < 4; i++) {
            final int ang = angles[i];
            rot.addView(smallButton(ang + "°", Math.round(v[12]) % 360 == ang, new Runnable() { public void run() { setView(12, ang); openMenu(TAB_TABLE); } }), new LinearLayout.LayoutParams(0, px(44), 1));
            if (i < 3) rot.addView(gap());
        }
        b.addView(rot);
        b.addView(line("Back to the table's own view", null, new Runnable() { public void run() {
            if (viewOriginal != null) for (int i = 0; i < 13; i++) setView(i, viewOriginal[i]);
            prefs.edit().remove("view:" + table).apply();
            viewNow = null;
            openMenu(TAB_TABLE);
        } }));
    }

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
                if (!user) return;
                float nv = min + p * step;
                val.setText(fmtView(nv * shownScale, unit));
                setView(field, nv);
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
        float nv = min + p * step;
        val.setText(fmtView(nv * shownScale, unit));
        setView(field, nv);
    }

    private static String fmtView(float v, String unit) {
        if (unit.equals("%") || unit.equals("°")) return Math.round(v) + unit;
        return String.format(Locale.US, "%.1f", v) + unit;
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
        if (frames > 0) return "DMD: " + frameW + "×" + frameH + (colourFrame ? " in colour" : "") + (rom != null && rom.length() > 0 ? " from " + rom : "") + ".";
        if (!tableReady) return "The table is still loading.";
        return "No DMD from this table yet. It appears once the game shows something on its display. Tables with only segment or reel displays have no DMD to move.";
    }

    // ================================================================== service (coin door) bar
    private void openService() {
        closeService();
        final Service.Panel sp = Service.panel(system);
        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(px(14), px(10), px(14), px(14));
        bar.setBackground(Ui.round(0xF5151009, 0xFF3A2E24, px(20), px(1)));
        bar.setClickable(true); // touches on the bar don't reach the game

        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(act);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(Ui.text(act, "Service menu", 17, Ui.INK, true));
        titles.addView(Ui.text(act, sp.title + (rom.length() > 0 ? " · " + rom : ""), 12, Ui.MUTE, false));
        head.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (sp.door) {
            final TextView door = smallButton(doorOpen ? "Door open" : "Door closed", doorOpen, null);
            door.setPadding(px(14), 0, px(14), 0);
            door.setContentDescription("Coin door, tap to open or close");
            door.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
                tap(Service.DOOR);
                doorOpen = !doorOpen;
                door.setText(doorOpen ? "Door open" : "Door closed");
                door.setTextColor(doorOpen ? Ui.ACCENT_INK : Ui.INK);
                door.setBackground(Ui.round(doorOpen ? Ui.ACCENT : 0xFF241C16, doorOpen ? Ui.ACCENT : 0xFF3A2E24, px(12), px(1)));
            } });
            head.addView(door, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(40)));
        }
        TextView x = Ui.text(act, "✕", 20, Ui.MUTE, true);
        x.setGravity(Gravity.CENTER);
        x.setMinWidth(px(44)); x.setMinHeight(px(44));
        x.setContentDescription("Close service menu");
        x.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { closeService(); } });
        head.addView(x);
        bar.addView(head);

        LinearLayout pad = new LinearLayout(act);
        for (int i = 0; i < sp.buttons.length; i++) {
            if (i > 0) pad.addView(gap());
            pad.addView(holdButton(sp.buttons[i], true), new LinearLayout.LayoutParams(0, px(62), 1));
        }
        bar.addView(pad, Ui.fullWidth(act, 10));

        Ui.Flow more = new Ui.Flow(act);
        for (Service.Button e : sp.extras) more.addView(holdButton(e, false));
        for (int i = 0; i < Service.COINS.length; i++) more.addView(holdButton(new Service.Button("Coin " + (i + 1), Service.COINS[i]), false));
        bar.addView(more, Ui.fullWidth(act, 10));
        bar.addView(Ui.text(act, sp.hint + " Changes are saved by the machine itself and kept for next time.", 12, Ui.MUTE, false), Ui.fullWidth(act, 10));

        int w = Math.min(px(560), layer.getWidth() - px(16));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = px(10);
        serviceBar = bar;
        layer.addView(bar, lp);
        if (!gotFrame && !hidden) toast("The machine's menu shows on the DMD.");
    }

    private void closeService() {
        if (serviceBar == null) return;
        layer.removeView(serviceBar);
        serviceBar = null;
        if (doorOpen) { // never leave the door open: many machines cut flipper power while it is
            tap(Service.DOOR);
            doorOpen = false;
            toast("Coin door closed");
        }
    }

    /** A button that holds its key down for as long as it is touched (menus auto-repeat on a long press). */
    private TextView holdButton(final Service.Button btn, boolean big) {
        final TextView t = Ui.text(act, btn.label, big ? 17 : 14, Ui.INK, true);
        t.setGravity(Gravity.CENTER);
        if (!big) { t.setMinHeight(px(40)); t.setPadding(px(14), 0, px(14), 0); }
        t.setBackground(Ui.round(0xFF241C16, 0xFF3A2E24, px(14), px(1)));
        t.setContentDescription(btn.label + " button");
        t.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sendKey(btn.key, true);
                        t.setBackground(Ui.round(Ui.ACCENT, Ui.ACCENT, px(14), px(1)));
                        t.setTextColor(Ui.ACCENT_INK);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        sendKey(btn.key, false);
                        t.setBackground(Ui.round(0xFF241C16, 0xFF3A2E24, px(14), px(1)));
                        t.setTextColor(Ui.INK);
                        return true;
                }
                return true;
            }
        });
        return t;
    }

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
        b.setBackground(Ui.round(primary ? Ui.ACCENT : 0xFF241C16, primary ? Ui.ACCENT : 0xFF3A2E24, px(14), px(1)));
        b.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
        return b;
    }

    private TextView smallButton(String s, boolean on, final Runnable r) {
        TextView b = Ui.text(act, s, 14, on ? Ui.ACCENT_INK : Ui.INK, on);
        b.setGravity(Gravity.CENTER);
        b.setBackground(Ui.round(on ? Ui.ACCENT : 0xFF241C16, on ? Ui.ACCENT : 0xFF3A2E24, px(12), px(1)));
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
        int edge = on ? (value == null ? Ui.ACCENT : (color | 0xFF000000)) : 0xFF3A2E24;
        t.setBackground(Ui.round(0xFF241C16, edge, px(21), px(on ? 2 : 1)));
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            DmdColors.setOverride(act, table, value);
            colourGen++; look = null;
            openMenu(TAB_DMD);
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
