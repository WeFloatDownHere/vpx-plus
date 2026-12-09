package org.vpinball.app.plus;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.SeekBar;

import java.util.ArrayList;
import java.util.List;

/**
 * Game controllers in the app's screens: every button and row can be reached with the D-pad, shows a clear focus ring,
 * A (✕ on PlayStation) presses it, B (○) goes back, L1/R1 switch tabs.
 */
public final class Pad {
    private Pad() {}

    /** Kinds of controller, for button names and pictures. */
    public static final int GENERIC = 0, PLAYSTATION = 1, XBOX = 2, NINTENDO = 3;

    public static boolean isPadKey(KeyEvent e) {
        int s = e.getSource();
        return (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD || (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                || KeyEvent.isGamepadButton(e.getKeyCode());
    }

    public static int kindOf(InputDevice d) {
        if (d == null) return GENERIC;
        int v = d.getVendorId();
        String n = d.getName() == null ? "" : d.getName().toLowerCase(java.util.Locale.US);
        if (v == 0x054C || n.contains("wireless controller") || n.contains("dualsense") || n.contains("dualshock") || n.contains("playstation")) return PLAYSTATION;
        if (v == 0x045E || n.contains("xbox")) return XBOX;
        if (v == 0x057E || n.contains("pro controller") || n.contains("joy-con") || n.contains("nintendo")) return NINTENDO;
        return GENERIC;
    }

    private static volatile int lastPadId = -1;

    /** Notes the controller that just sent something (the most reliable way to know one is in use). */
    public static void remember(InputDevice d) {
        if (d != null && isPad(d)) lastPadId = d.getId();
    }

    public static boolean isPad(InputDevice d) {
        if (d == null || d.isVirtual()) return false;
        String n = d.getName() == null ? "" : d.getName().toLowerCase(java.util.Locale.US);
        if (n.contains("touchpad") || n.contains("motion sensor") || n.contains("uinput-fpc")) return false;
        int s = d.getSources();
        if ((s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD || (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) return true;
        boolean[] has = d.hasKeys(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_START);
        return has[0] && has[1];
    }

    /** The connected game controller (the last one used first), or null. */
    public static InputDevice connected() {
        if (lastPadId >= 0) {
            InputDevice d = InputDevice.getDevice(lastPadId);
            if (d != null) return d;
        }
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (isPad(d)) return d;
        }
        return null;
    }

    public static String confirmName(int kind) { return kind == PLAYSTATION ? "✕" : kind == NINTENDO ? "A" : "A"; }
    public static String backName(int kind) { return kind == PLAYSTATION ? "○" : kind == NINTENDO ? "B" : "B"; }

    /** Makes every clickable view focusable with a visible focus ring. Call after building a screen. */
    public static void prepare(View root) {
        if (root == null) return;
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) prepare(g.getChildAt(i));
        }
        if ((root.isClickable() || root.hasOnClickListeners() || root instanceof SeekBar) && root.getVisibility() == View.VISIBLE) {
            root.setFocusable(true);
            if (android.os.Build.VERSION.SDK_INT >= 26) root.setDefaultFocusHighlightEnabled(false);
            if (root.getForeground() == null || root.getForeground() instanceof StateListDrawable) root.setForeground(ring(root.getContext()));
        }
    }

    static Drawable ring(final Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, new Drawable() {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(Canvas cv) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Ui.px(c, 3));
                p.setColor(Ui.ACCENT);
                float k = Ui.px(c, 2);
                cv.drawRoundRect(getBounds().left + k, getBounds().top + k, getBounds().right - k, getBounds().bottom - k, Ui.px(c, 12), Ui.px(c, 12), p);
            }
            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter f) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        });
        return s;
    }

    /** Gives focus to the first focusable view inside root (so the controller has somewhere to start). */
    public static void focusFirst(View root) {
        if (root == null) return;
        List<View> l = new ArrayList<View>();
        collect(root, l);
        if (!l.isEmpty()) l.get(0).requestFocus();
    }

    static void collect(View v, List<View> out) {
        if (v.getVisibility() != View.VISIBLE) return;
        if (v.isFocusable() && !(v instanceof ViewGroup && ((ViewGroup) v).getChildCount() > 0 && !v.hasOnClickListeners())) { out.add(v); return; }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
        }
    }

    /**
     * Moves focus / clicks inside root for a controller key. Returns true if handled.
     * Used where the normal Android focus handling doesn't run (on top of the game).
     */
    public static boolean navigate(View root, KeyEvent e, Runnable back, Runnable prevTab, Runnable nextTab) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (k == KeyEvent.KEYCODE_BUTTON_B || k == KeyEvent.KEYCODE_BACK) { if (!down && back != null) back.run(); return true; }
        if (k == KeyEvent.KEYCODE_BUTTON_L1) { if (down && e.getRepeatCount() == 0 && prevTab != null) prevTab.run(); return true; }
        if (k == KeyEvent.KEYCODE_BUTTON_R1) { if (down && e.getRepeatCount() == 0 && nextTab != null) nextTab.run(); return true; }
        View f = root.findFocus();
        if (k == KeyEvent.KEYCODE_BUTTON_A || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) {
            if (f == null) { if (down) focusFirst(root); return true; }
            if (!down) f.performClick();
            return true;
        }
        int dir = k == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : k == KeyEvent.KEYCODE_DPAD_DOWN ? View.FOCUS_DOWN
                : k == KeyEvent.KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : k == KeyEvent.KEYCODE_DPAD_RIGHT ? View.FOCUS_RIGHT : 0;
        if (dir == 0) return false;
        if (!down) return true;
        if (f == null) { focusFirst(root); return true; }
        if (f instanceof SeekBar && (dir == View.FOCUS_LEFT || dir == View.FOCUS_RIGHT)) {
            SeekBar sb = (SeekBar) f;
            int step = Math.max(1, sb.getMax() / 50);
            sb.setProgress(sb.getProgress() + (dir == View.FOCUS_RIGHT ? step : -step));
            // let listeners act as for a finished drag
            sb.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, dir == View.FOCUS_RIGHT ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT));
            return true;
        }
        View next = f.focusSearch(dir);
        if (next != null && isInside(next, root)) {
            next.requestFocus(dir);
            next.post(new Runnable() { public void run() { scrollIntoView(next); } });
        }
        return true;
    }

    static boolean isInside(View v, View root) {
        for (Object p = v; p instanceof View; p = ((View) p).getParent()) if (p == root) return true;
        return false;
    }

    static void scrollIntoView(View v) {
        android.graphics.Rect r = new android.graphics.Rect(0, 0, v.getWidth(), v.getHeight());
        v.requestRectangleOnScreen(r, false);
    }

    /**
     * For ordinary screens (library, table page): A clicks the focused item, B goes back, L1/R1 switch tabs.
     * Arrow keys are left to Android's own focus handling. Returns true if handled.
     */
    public static boolean screenKey(android.app.Activity a, KeyEvent e, Runnable prevTab, Runnable nextTab) {
        if (!isPadKey(e)) return false;
        remember(e.getDevice());
        int k = e.getKeyCode();
        boolean up = e.getAction() == KeyEvent.ACTION_UP;
        if (k == KeyEvent.KEYCODE_BUTTON_A) {
            View f = a.getCurrentFocus();
            if (f == null) { if (!up) focusFirst(a.getWindow().getDecorView()); return true; }
            if (up) f.performClick();
            return true;
        }
        if (k == KeyEvent.KEYCODE_BUTTON_B) { if (up) a.onBackPressed(); return true; }
        if (k == KeyEvent.KEYCODE_BUTTON_L1) { if (!up && prevTab != null) prevTab.run(); return prevTab != null; }
        if (k == KeyEvent.KEYCODE_BUTTON_R1) { if (!up && nextTab != null) nextTab.run(); return nextTab != null; }
        return false;
    }
}
