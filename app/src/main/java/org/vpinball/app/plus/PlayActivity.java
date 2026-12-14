package org.vpinball.app.plus;

import android.graphics.Color;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import java.util.List;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.libsdl.app.SDLActivity;

/** The running table: the engine draws into this activity, VPX Plus adds its overlay on top. */
public final class PlayActivity extends SDLActivity implements Engine.Listener {
    public static volatile PlayActivity running;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private String path, table;
    private View loading;
    private TextView loadingText;
    private ProgressBar loadingBar;
    private GameOverlay overlay;
    private boolean closed;

    @Override protected String[] getLibraries() { return new String[]{"vpinball"}; }

    @Override protected void onCreate(Bundle savedInstanceState) {
        Ui.applyTheme(this);
        super.onCreate(savedInstanceState);
        running = this;
        path = getIntent().getStringExtra("path");
        table = getIntent().getStringExtra("table");
        Engine.listener = this;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        overlay = GameOverlay.attach(this, table == null ? "_" : table);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY,
                    new android.window.OnBackInvokedCallback() { public void onBackInvoked() { if (overlay != null) overlay.openMenuFromBack(); } });
        }
        showLoading();
        try { org.vpinball.app.jni.VPlusJNI.SetHideTableDmd(false); } catch (Throwable ignored) {}
        // A ROM that has never run here is set up first (its own memory, volume, Free Play), then the table starts.
        final android.content.Context ctx = this;
        new Thread(new Runnable() { public void run() {
            List<String> roms = null;
            try {
                java.io.File vpx = Vpx.tableFile(ctx, table);
                roms = vpx == null ? null : Meta.cachedRoms(ctx, vpx);
                if (roms == null && vpx != null) roms = Meta.scanRoms(ctx, vpx);
                boolean any = false;
                if (roms != null) for (String r : roms) any |= MachineSetup.needed(ctx, r);
                if (any) {
                    ui.post(new Runnable() { public void run() { if (loadingText != null) loadingText.setText("Setting up the machine (first time only)…"); } });
                    SystemClock.sleep(600); // let SDL settle
                    String log = MachineSetup.run(ctx, roms);
                    android.util.Log.i("VPXPlus", "machine setup:\n" + log);
                }
            } catch (Throwable ignored) {}
            final boolean stillNew = MachineSetup.lastRunFailed || (roms != null && !roms.isEmpty() && Vpx.romZip(ctx, roms.get(0)) != null && !Vpx.hasNvram(ctx, roms.get(0)));
            ui.postDelayed(new Runnable() { public void run() {
                if (overlay != null) overlay.setFirstBoot(stillNew);
                if (loadingText != null) loadingText.setText("Loading");
                if (path != null && !closed) Engine.play(path);
            } }, 600);
        } }, "MachineSetup").start();
    }

    private void showLoading() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(Ui.BG);
        box.setClickable(true);
        try {
            android.graphics.Bitmap logo = android.graphics.BitmapFactory.decodeStream(getAssets().open("plus_logo.png"));
            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setImageBitmap(logo);
            iv.setAdjustViewBounds(true);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(Ui.px(this, 220), ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.bottomMargin = Ui.px(this, 28);
            box.addView(iv, llp);
        } catch (Exception ignored) {}
        Meta.Info info = Meta.info(this, table);
        TextView name = Ui.text(this, info.name, 22, Ui.INK, true);
        name.setGravity(Gravity.CENTER);
        box.addView(name);
        TextView sub = Ui.text(this, info.subtitle(), 14, Ui.MUTE, false);
        sub.setGravity(Gravity.CENTER);
        box.addView(sub);
        loadingBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        loadingBar.setMax(100);
        loadingBar.setIndeterminate(true);
        loadingBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.px(this, 240), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.px(this, 24);
        box.addView(loadingBar, lp);
        loadingText = Ui.text(this, "Loading", 13, Ui.FAINT, false);
        loadingText.setGravity(Gravity.CENTER);
        box.addView(loadingText);
        loading = box;
        addContentView(box, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** Auto lets foldables and tablets use the whole screen; phones follow what the table asks for. */
    static int orientation(android.app.Activity a, int requested) {
        int mode = Vpx.prefs(a).getInt("orient", 0);
        if (mode == 2) return android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT;
        if (mode == 3) return android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        if (mode == 1) return requested;
        int sw = a.getResources().getConfiguration().smallestScreenWidthDp;
        return sw >= 600 ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED : requested;
    }

    @Override public void setRequestedOrientation(int requested) { super.setRequestedOrientation(orientation(this, requested)); }

    private long waitStarted;
    private final Runnable waitEngine = new Runnable() { public void run() {
        boolean busy;
        try { busy = org.vpinball.app.jni.VPlusJNI.IsLoading(); } catch (Throwable t) { busy = false; }
        if (busy && android.os.SystemClock.uptimeMillis() - waitStarted < 240000) { getWindow().getDecorView().postDelayed(this, 120); return; }
        tableShown();
    } };

    private void tableShown() {
        if (loading != null) {
            final View l = loading;
            loading = null;
            l.animate().alpha(0f).setDuration(250).withEndAction(new Runnable() { public void run() {
                if (l.getParent() != null) ((ViewGroup) l.getParent()).removeView(l);
            } }).start();
        }
        if (overlay != null) overlay.onTableReady();
    }

    @Override public void onEngineEvent(int event, int progress) {
        switch (event) {
            case Engine.EV_SCRIPT:
            case Engine.EV_LOADING:
                if (loadingBar != null && progress >= 0) {
                    loadingBar.setIndeterminate(false);
                    loadingBar.setProgress(progress);
                    loadingText.setText("Loading " + progress + "%");
                }
                break;
            case Engine.EV_READY:
                // one loading screen: ours stays up while the engine finishes its own start-up
                if (loadingText != null) loadingText.setText("Starting the table…");
                waitStarted = android.os.SystemClock.uptimeMillis();
                waitEngine.run();
                break;
            case Engine.EV_FAILED:
                Toast.makeText(this, "This table couldn't be started. Check that its files are complete.", Toast.LENGTH_LONG).show();
                close();
                break;
            case Engine.EV_CLOSED:
                close();
                break;
        }
    }

    /** Back to the library's table list (or straight into the table again when "Restart" was chosen). */
    private void close() {
        if (closed) return;
        closed = true;
        if (overlay != null) overlay.shutdown();
        ui.postDelayed(new Runnable() { public void run() {
            Intent home = new Intent(PlayActivity.this, HomeActivity.class);
            home.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            home.putExtra("tab", 0);
            startActivity(home);
            finish();
        } }, 300);
    }

    /** Back opens the game menu; controller keys drive the menu while it is open (and never reach the game then). */
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) Pad.touched(this);
        return super.dispatchTouchEvent(e);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (overlay != null) {
            if (Pad.isPadKey(e)) {
                Pad.remember(e.getDevice());
                if (overlay.menuOpen()) Pad.padUsed(this);
                if (overlay.onPadKey(e)) return true;
                // only the controller whose turn it is plays (menus work from any)
                if (!overlay.allowPadInput(e.getDevice())) return true;
                // a controller the game hasn't taken in yet: never let its buttons fall through as keys (Circle would
                // become Back and leave the table)
                if (fromPad(e) && !padKnownToGame(e.getDeviceId())) return true;
            }
            // Back made up by Android from an unused controller button: ignore it
            if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && fromPad(e)) return true;
            if (overlay.onKey(e)) return true;
        }
        return super.dispatchKeyEvent(e);
    }

    static boolean fromPad(KeyEvent e) {
        int s = e.getSource();
        return (s & android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD
                || (s & android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK
                || (e.getFlags() & KeyEvent.FLAG_FALLBACK) != 0 && e.getDevice() != null && Pad.isPad(e.getDevice());
    }

    static boolean padKnownToGame(int deviceId) {
        try { return org.libsdl.app.SDLControllerManager.isDeviceSDLJoystick(deviceId); } catch (Throwable t) { return true; }
    }

    /** Controller sticks and the D-pad (sent as motion by many controllers) drive the menu while it is open. */
    @Override public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) {
        int s = e.getSource();
        if (overlay != null && ((s & android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK
                || (s & android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD)) {
            Pad.remember(e.getDevice());
            if (overlay.menuOpen()) Pad.padUsed(this);
            if (overlay.onPadMotionEvent(e)) return true;
            if (!overlay.allowPadInput(e.getDevice())) return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    @Override public void onBackPressed() {
        if (overlay != null) overlay.openMenuFromBack();
    }

    /** Folding / unfolding (or split screen): resize the game live, no restart. */
    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (mSurface != null) mSurface.requestLayout();
        if (overlay != null) overlay.screenChanged();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    @Override protected void onDestroy() {
        if (Engine.listener == this) Engine.listener = null;
        if (overlay != null) overlay.shutdown();
        if (running == this) running = null;
        super.onDestroy();
    }

    @Override public void finish() {
        super.finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }
}
