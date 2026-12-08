package org.vpinball.app.plus;

import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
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
        // let SDL create its surface before the table starts loading
        ui.postDelayed(new Runnable() { public void run() {
            if (path != null && !closed) Engine.play(path);
        } }, 1200);
    }

    private void showLoading() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(0xFF0B0907);
        box.setClickable(true);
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
                if (loading != null) {
                    final View l = loading;
                    loading = null;
                    l.animate().alpha(0f).setDuration(250).withEndAction(new Runnable() { public void run() {
                        if (l.getParent() != null) ((ViewGroup) l.getParent()).removeView(l);
                    } }).start();
                }
                if (overlay != null) overlay.onTableReady();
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

    private void close() {
        if (closed) return;
        closed = true;
        if (overlay != null) overlay.shutdown();
        ui.postDelayed(new Runnable() { public void run() { finish(); } }, 300);
    }

    /** Back opens the game menu instead of leaving the table. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (overlay != null && overlay.onKey(e)) return true;
        return super.dispatchKeyEvent(e);
    }

    @Override public void onBackPressed() {
        if (overlay != null) overlay.openMenuFromBack();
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
