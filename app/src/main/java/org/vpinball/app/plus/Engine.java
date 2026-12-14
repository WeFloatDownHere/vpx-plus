package org.vpinball.app.plus;

import android.app.Activity;
import android.content.Context;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.libsdl.app.SDL;
import org.vpinball.app.jni.VPinballEventCallback;
import org.vpinball.app.jni.VPinballJNI;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** The Visual Pinball engine: start-up, settings, events and play. */
public final class Engine {
    static final String TAG = "VpxPlus";
    public static final VPinballJNI jni = new VPinballJNI();

    public static final int EV_INIT = 0, EV_SCRIPT = 1, EV_LOADING = 2, EV_READY = 3, EV_CLOSED = 4, EV_FAILED = 5;
    public static final int PATH_ROOT = 0, PATH_TABLES = 1, PATH_PREFS = 2, PATH_ASSETS = 3;

    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static boolean started;
    private static volatile boolean ready;
    private static final List<Runnable> waiting = new ArrayList<Runnable>();
    private static Context app;

    /** Receives player events (set by PlayActivity while it is open). */
    public interface Listener { void onEngineEvent(int event, int progress); }
    static volatile Listener listener;

    public static boolean isReady() { return ready; }

    /** Starts the engine once, from the first activity. */
    public static void start(Activity a) {
        app = a.getApplicationContext();
        SDL.setContext(a);
        if (started) return;
        started = true;
        jni.VPinballInit(new VPinballEventCallback() {
            public void onEvent(final int event, final String json) { handle(event, json); }
        });
        try {
            org.vpinball.app.jni.VPlusJNI.Install();
            org.vpinball.app.jni.VPlusJNI.SetControllerLayout(Vpx.prefs(app).getBoolean("padTriggerFlippers", false), false);
        } catch (Throwable t) { Log.w(TAG, "vplus hooks", t); }
    }

    /** Keeps SDL pointed at a live activity (the engine needs one to show dialogs and query the display). */
    public static void attach(Activity a) { SDL.setContext(a); }

    public static void whenReady(Runnable r) {
        synchronized (waiting) {
            if (ready) { ui.post(r); return; }
            waiting.add(r);
        }
    }

    static void handle(final int event, final String json) {
        if (event == EV_INIT) {
            new Thread(new Runnable() { public void run() {
                firstRunDefaults();
                copyEngineAssets();
                synchronized (waiting) {
                    ready = true;
                    for (Runnable r : waiting) ui.post(r);
                    waiting.clear();
                }
            } }, "engine-init").start();
            return;
        }
        final int progress = parseProgress(json);
        ui.post(new Runnable() { public void run() {
            Listener l = listener;
            if (l != null) l.onEngineEvent(event, progress);
        } });
    }

    static int parseProgress(String json) {
        if (json == null) return -1;
        int i = json.indexOf("\"progress\"");
        if (i < 0) return -1;
        int c = json.indexOf(':', i);
        StringBuilder sb = new StringBuilder();
        for (int k = c + 1; k < json.length(); k++) {
            char ch = json.charAt(k);
            if (Character.isDigit(ch)) sb.append(ch); else if (sb.length() > 0) break;
        }
        try { return Integer.parseInt(sb.toString()); } catch (Exception e) { return -1; }
    }

    /** Defaults chosen for phones, applied once (the user's own choices are kept after that). */
    static void firstRunDefaults() {
        if (!jni.VPinballLoadValueBool("Standalone", "PlusCheat1", false)) {
            // PinMAME's "skip the startup test" option: machines come up faster
            jni.VPinballSaveValueBool("Plugin.PinMAME", "Cheat", true);
            jni.VPinballSaveValueBool("Standalone", "PlusCheat1", true);
        }
        if (!jni.VPinballLoadValueBool("Standalone", "PlusGfxPreset", false)) {
            // start on the graphics that suit this device (Battery saver or Balanced, sized to the screen)
            if (app != null) SettingsPanel.applyForDevice(app); else SettingsPanel.applyGfx(1);
            jni.VPinballSaveValueBool("Standalone", "PlusGfxPreset", true);
        }
        // the ball's look (image rolls, decal stays in view), with the current meaning of each picture
        if (app != null && (Vpx.prefs(app).getString("ballPick", "").length() > 0 || Vpx.prefs(app).getString("ballDecalPick", "").length() > 0)) BallLook.syncEngine(app);
        if (jni.VPinballLoadValueBool("Standalone", "PlusDefaults", false)) return;
        // Vulkan draws flippers, saucers and the ball correctly where OpenGL ES drops parts on many phones
        jni.VPinballSaveValueString("Player", "GfxBackend", "Vulkan");
        jni.VPinballSaveValueBool("Standalone", "PlusDefaults", true);
    }

    /** The engine reads its scripts, shaders and plugin data from its own folder; refresh them when the app changes. */
    static void copyEngineAssets() {
        try {
            File root = new File(path(PATH_ROOT));
            long stamp = Vpx.prefs(app).getLong("engineAssets", 0);
            long now = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).lastUpdateTime;
            if (stamp == now && new File(root, "scripts").isDirectory()) return;
            copyTree(app.getAssets(), "", root);
            Vpx.prefs(app).edit().putLong("engineAssets", now).apply();
        } catch (Throwable t) {
            Log.w(TAG, "asset copy failed", t);
        }
    }

    static void copyTree(AssetManager am, String src, File dst) throws Exception {
        String[] kids = am.list(src);
        if (kids != null && kids.length > 0) {
            dst.mkdirs();
            for (String k : kids) {
                if (src.length() == 0 && (k.equals("images") || k.equals("webkit") || k.equals("dmdmod") || k.startsWith("plus_"))) continue;
                copyTree(am, src.length() == 0 ? k : src + "/" + k, new File(dst, k));
            }
            return;
        }
        InputStream in;
        try { in = am.open(src); } catch (Exception notAFile) { dst.mkdirs(); return; }
        try {
            File parent = dst.getParentFile();
            if (parent != null) parent.mkdirs();
            OutputStream out = new FileOutputStream(dst);
            byte[] buf = new byte[64 * 1024];
            int k;
            while ((k = in.read(buf)) > 0) out.write(buf, 0, k);
            out.close();
        } finally {
            in.close();
        }
    }

    public static String path(int type) {
        try { return jni.VPinballGetPath(type); } catch (Throwable t) { return ""; }
    }
    public static String prefsPath() { return ready ? path(PATH_PREFS) : null; }

    /** Before a table starts: point PinMAME at the library's pinmame folder as a fallback. */
    static void prepareTable(Context c, Vpx.Table t) {
        File pm = Vpx.activePinmame(c);
        if (pm != null) jni.VPinballSaveValueString("Plugin.PinMAME", "PinMAMEPath", pm.getAbsolutePath() + "/");
    }

    public static void play(String path) { jni.VPinballPlay(path); }
    public static void stop() { jni.VPinballStop(); }

    // ------------------------------------------------------------------ typed settings
    public static int getInt(String s, String k, int d) { return jni.VPinballLoadValueInt(s, k, d); }
    public static float getFloat(String s, String k, float d) { return jni.VPinballLoadValueFloat(s, k, d); }
    public static boolean getBool(String s, String k, boolean d) { return jni.VPinballLoadValueBool(s, k, d); }
    public static String getString(String s, String k, String d) { return jni.VPinballLoadValueString(s, k, d); }
    public static void setInt(String s, String k, int v) { jni.VPinballSaveValueInt(s, k, v); }
    public static void setFloat(String s, String k, float v) { jni.VPinballSaveValueFloat(s, k, v); }
    public static void setBool(String s, String k, boolean v) { jni.VPinballSaveValueBool(s, k, v); }
    public static void setString(String s, String k, String v) { jni.VPinballSaveValueString(s, k, v); }
}
