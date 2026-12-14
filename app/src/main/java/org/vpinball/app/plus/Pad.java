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
        int k = kindOfName(d.getName());
        int v = d.getVendorId();
        if (v == 0x054C) return PLAYSTATION;
        if (v == 0x045E) return XBOX;
        if (v == 0x057E) return NINTENDO;
        return k;
    }

    /** Controller kind from a name (Android's or the game engine's, e.g. "PS4 Controller"). */
    public static int kindOfName(String name) {
        String n = name == null ? "" : name.toLowerCase(java.util.Locale.US);
        if (n.contains("wireless controller") || n.contains("dualsense") || n.contains("dualshock") || n.contains("playstation")
                || n.contains("ps3") || n.contains("ps4") || n.contains("ps5")) return PLAYSTATION;
        if (n.contains("xbox")) return XBOX;
        if (n.contains("pro controller") || n.contains("joy-con") || n.contains("nintendo") || n.contains("switch")) return NINTENDO;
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

    /** Every connected game controller, in the order they were connected (oldest first): controller 1, 2, … */
    public static java.util.List<InputDevice> all() {
        java.util.List<InputDevice> out = new java.util.ArrayList<InputDevice>();
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        int[] ids = InputDevice.getDeviceIds();
        java.util.Arrays.sort(ids);
        for (int id : ids) {
            InputDevice d = InputDevice.getDevice(id);
            if (!isPad(d)) continue;
            String key = d.getDescriptor() != null ? d.getDescriptor() : String.valueOf(id);
            if (seen.add(key)) out.add(d);
        }
        return out;
    }

    /** Which controller (0-based, in connection order) a device is, or -1. */
    public static int indexOf(InputDevice d) {
        if (d == null) return -1;
        java.util.List<InputDevice> l = all();
        for (int i = 0; i < l.size(); i++) {
            InputDevice x = l.get(i);
            if (x.getId() == d.getId() || (x.getDescriptor() != null && x.getDescriptor().equals(d.getDescriptor()))) return i;
        }
        return -1;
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
        if (root instanceof android.widget.AbsListView) {
            // lists move their own selection (drawn as a ring by their selector); no ring around the list itself
            root.setFocusable(true);
            if (android.os.Build.VERSION.SDK_INT >= 26) root.setDefaultFocusHighlightEnabled(false);
            if (root.getForeground() instanceof StateListDrawable) root.setForeground(null);
            return;
        }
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

    /** A ring drawn around the selected item of a list or grid (its selector). */
    public static Drawable selectorRing(final Context c) { return selectorRing(c, null); }

    /** As above; with owner, the ring only shows while that list has the focus (so it never lingers). */
    public static Drawable selectorRing(final Context c, final View owner) {
        return new Drawable() {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(Canvas cv) {
                if (!usingPad) return;
                if (owner != null && !owner.hasFocus()) return;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Ui.px(c, 3));
                p.setColor(RING);
                float k = Ui.px(c, 2);
                cv.drawRoundRect(getBounds().left + k, getBounds().top + k, getBounds().right - k, getBounds().bottom - k, Ui.px(c, 14), Ui.px(c, 14), p);
            }
            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter f) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
    }

    static Drawable ring(final Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, new Drawable() {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(Canvas cv) {
                if (!usingPad) return;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Ui.px(c, 3));
                p.setColor(RING);
                float k = Ui.px(c, 2);
                cv.drawRoundRect(getBounds().left + k, getBounds().top + k, getBounds().right - k, getBounds().bottom - k, Ui.px(c, 12), Ui.px(c, 12), p);
            }
            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter f) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        });
        return s;
    }

    // ------------------------------------------------------------------ controller selection over the game
    // Android's own focus does not work on top of the game (the screen is in "touch mode", where buttons can't take
    // focus), so menus drawn over the game keep their own selection: a bright ring around the chosen item.

    private static java.lang.ref.WeakReference<View> sel;
    private static final java.util.WeakHashMap<View, Drawable> oldFg = new java.util.WeakHashMap<View, Drawable>();

    /** The ring only shows while the controller is being used; a touch on the screen hides it again. */
    static volatile boolean usingPad;

    /** A controller key or stick was used. */
    public static void padUsed(android.app.Activity a) {
        if (usingPad) return;
        usingPad = true;
        refreshRings(a);
    }

    /** The screen was touched. */
    public static void touched(android.app.Activity a) {
        if (!usingPad) return;
        usingPad = false;
        refreshRings(a);
    }

    static void refreshRings(android.app.Activity a) {
        View s = sel == null ? null : sel.get();
        if (s != null) s.invalidate();
        View f = a == null ? null : a.getCurrentFocus();
        if (f != null) f.invalidate();
        if (a != null) invalidateAll(a.getWindow().getDecorView());
    }

    static void invalidateAll(View v) {
        v.invalidate();
        if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) invalidateAll(g.getChildAt(i)); }
    }

    /** The colour of the controller selection ring: bright and different from every theme's accent. */
    public static int RING = 0xFFFFD740;

    static Drawable selectionRing(final Context c) {
        return new Drawable() {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(Canvas cv) {
                if (!usingPad) return;
                android.graphics.Rect b = getBounds();
                float r = Ui.px(c, 14);
                p.setStyle(Paint.Style.FILL);
                p.setColor((RING & 0x00FFFFFF) | 0x26000000);
                cv.drawRoundRect(b.left, b.top, b.right, b.bottom, r, r, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Ui.px(c, 3));
                p.setColor(RING);
                float k = Ui.px(c, 1.5f);
                cv.drawRoundRect(b.left + k, b.top + k, b.right - k, b.bottom - k, r, r, p);
            }
            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter f) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
    }

    /** Moves the controller selection to v (null clears it) and scrolls it into view. */
    public static void select(final View v) {
        View o = sel == null ? null : sel.get();
        if (o == v) { if (v != null) scrollIntoView(v); return; }
        if (o != null && oldFg.containsKey(o)) { o.setForeground(oldFg.remove(o)); }
        sel = v == null ? null : new java.lang.ref.WeakReference<View>(v);
        if (v == null) return;
        oldFg.put(v, v.getForeground());
        v.setForeground(selectionRing(v.getContext()));
        v.post(new Runnable() { public void run() { scrollIntoView(v); } });
    }

    /** The selected item if it is inside root and on screen. */
    public static View selected(View root) {
        View v = sel == null ? null : sel.get();
        return v != null && v.isShown() && isInside(v, root) ? v : null;
    }

    public static int selectedIndex(View root) {
        View v = selected(root);
        return v == null ? -1 : items(root).indexOf(v);
    }

    public static void selectIndex(View root, int i) {
        List<View> l = items(root);
        if (l.isEmpty()) return;
        select(l.get(Math.max(0, Math.min(l.size() - 1, i))));
    }

    /** Selects the first item inside root (so the controller has somewhere to start). */
    public static void focusFirst(View root) {
        if (root == null) return;
        List<View> l = items(root);
        if (!l.isEmpty()) select(l.get(0));
    }

    /** Everything a controller can choose inside root, in reading order. */
    static List<View> items(View root) {
        List<View> l = new ArrayList<View>();
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), l);
        }
        return l;
    }

    static void collect(View v, List<View> out) {
        if (v.getVisibility() != View.VISIBLE || !v.isEnabled()) return;
        boolean container = v instanceof ViewGroup && ((ViewGroup) v).getChildCount() > 0 && !v.hasOnClickListeners();
        boolean choosable = v instanceof SeekBar || v.hasOnClickListeners() || (v.isClickable() && !container);
        if (choosable && !container) { out.add(v); return; }
        if (choosable && v.hasOnClickListeners()) { out.add(v); return; }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
        }
    }

    static android.graphics.RectF rect(View v) {
        int[] xy = new int[2];
        v.getLocationOnScreen(xy);
        return new android.graphics.RectF(xy[0], xy[1], xy[0] + v.getWidth(), xy[1] + v.getHeight());
    }

    /** The nearest item from 'from' in a direction (View.FOCUS_UP / DOWN / LEFT / RIGHT), or null. */
    static View nearest(View root, View from, int dir) {
        android.graphics.RectF f = rect(from);
        View best = null;
        float bestScore = Float.MAX_VALUE;
        for (View v : items(root)) {
            if (v == from || v.getWidth() == 0) continue;
            android.graphics.RectF r = rect(v);
            float major, minor;
            if (dir == View.FOCUS_UP || dir == View.FOCUS_DOWN) {
                boolean ok = dir == View.FOCUS_UP ? r.centerY() < f.centerY() - 2 && r.top < f.top : r.centerY() > f.centerY() + 2 && r.bottom > f.bottom;
                if (!ok) continue;
                major = dir == View.FOCUS_UP ? Math.max(0, f.top - r.bottom) : Math.max(0, r.top - f.bottom);
                minor = r.right < f.left ? f.left - r.right : r.left > f.right ? r.left - f.right : 0;
            } else {
                boolean ok = dir == View.FOCUS_LEFT ? r.centerX() < f.centerX() - 2 && r.left < f.left : r.centerX() > f.centerX() + 2 && r.right > f.right;
                if (!ok) continue;
                major = dir == View.FOCUS_LEFT ? Math.max(0, f.left - r.right) : Math.max(0, r.left - f.right);
                minor = r.bottom < f.top ? f.top - r.bottom : r.top > f.bottom ? r.top - f.bottom : 0;
                if (minor > Math.max(f.height(), r.height())) continue; // left / right stays on the same row
            }
            float score = major + minor * 4;
            if (score < bestScore) { bestScore = score; best = v; }
        }
        return best;
    }

    /** Moves a slider like a finger would (so it saves and updates exactly as after a drag). */
    static void nudgeSlider(SeekBar sb, int sign) {
        int min = android.os.Build.VERSION.SDK_INT >= 26 ? sb.getMin() : 0, max = sb.getMax();
        if (max <= min) return;
        int step = Math.max(1, (max - min) / 50);
        int target = Math.max(min, Math.min(max, sb.getProgress() + sign * step));
        int avail = sb.getWidth() - sb.getPaddingLeft() - sb.getPaddingRight();
        if (avail <= 0) return;
        float x = sb.getPaddingLeft() + avail * (target - min) / (float) (max - min);
        float y = sb.getHeight() / 2f;
        long t = android.os.SystemClock.uptimeMillis();
        android.view.MotionEvent d = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, y, 0);
        android.view.MotionEvent u = android.view.MotionEvent.obtain(t, t + 16, android.view.MotionEvent.ACTION_UP, x, y, 0);
        sb.dispatchTouchEvent(d);
        sb.dispatchTouchEvent(u);
        d.recycle();
        u.recycle();
    }

    /**
     * Moves the selection / presses inside root for a controller key. Returns true if handled.
     * Used where the normal Android focus handling doesn't run (on top of the game).
     */
    public static boolean navigate(View root, KeyEvent e, Runnable back, Runnable prevTab, Runnable nextTab) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (k == KeyEvent.KEYCODE_BUTTON_B || k == KeyEvent.KEYCODE_BACK) { if (!down && back != null) back.run(); return true; }
        if (k == KeyEvent.KEYCODE_BUTTON_L1) { if (down && e.getRepeatCount() == 0 && prevTab != null) prevTab.run(); return true; }
        if (k == KeyEvent.KEYCODE_BUTTON_R1) { if (down && e.getRepeatCount() == 0 && nextTab != null) nextTab.run(); return true; }
        View f = selected(root);
        if (k == KeyEvent.KEYCODE_BUTTON_A || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) {
            if (f == null) { if (down) focusFirst(root); return true; }
            if (!down && !(f instanceof SeekBar)) {
                f.setPressed(true);
                final View ff = f;
                f.postDelayed(new Runnable() { public void run() { ff.setPressed(false); } }, 120);
                f.performClick();
            }
            return true;
        }
        int dir = k == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : k == KeyEvent.KEYCODE_DPAD_DOWN ? View.FOCUS_DOWN
                : k == KeyEvent.KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : k == KeyEvent.KEYCODE_DPAD_RIGHT ? View.FOCUS_RIGHT : 0;
        if (dir == 0) return false;
        if (!down) return true;
        if (f == null) { focusFirst(root); return true; }
        if (f instanceof SeekBar && (dir == View.FOCUS_LEFT || dir == View.FOCUS_RIGHT)) {
            nudgeSlider((SeekBar) f, dir == View.FOCUS_RIGHT ? 1 : -1);
            return true;
        }
        View next = nearest(root, f, dir);
        if (next != null) select(next);
        return true;
    }

    static boolean isInside(View v, View root) {
        for (Object p = v; p instanceof View; p = ((View) p).getParent()) if (p == root) return true;
        return false;
    }

    static void scrollIntoView(View v) {
        android.graphics.Rect r = new android.graphics.Rect(-v.getWidth() / 4, -Ui.px(v.getContext(), 24), v.getWidth() + v.getWidth() / 4, v.getHeight() + Ui.px(v.getContext(), 24));
        v.requestRectangleOnScreen(r, false);
    }

    /** Android focus on the first item (ordinary screens, where Android's own focus handling works). */
    static void androidFocusFirst(View root) {
        List<View> l = items(root);
        for (View v : l) if (v.isFocusable() && v.requestFocusFromTouch()) return;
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
            if (f == null) { if (!up) androidFocusFirst(a.getWindow().getDecorView()); return true; }
            if (up) {
                if (f instanceof android.widget.AbsListView) {
                    // a list or grid: open the item the ring is on
                    android.widget.AbsListView l = (android.widget.AbsListView) f;
                    View item = l.getSelectedView();
                    int pos = l.getSelectedItemPosition();
                    if (item != null && item.hasOnClickListeners()) item.performClick();
                    else if (item != null && pos >= 0) l.performItemClick(item, pos, l.getItemIdAtPosition(pos));
                } else f.performClick();
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_BUTTON_B) { if (up) a.onBackPressed(); return true; }
        if (k == KeyEvent.KEYCODE_BUTTON_L1) { if (!up && prevTab != null) prevTab.run(); return prevTab != null; }
        if (k == KeyEvent.KEYCODE_BUTTON_R1) { if (!up && nextTab != null) nextTab.run(); return nextTab != null; }
        return false;
    }
}
