package org.vpinball.app.plus;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * A simple drawing of the connected controller with what each button does in a game. Button names and face-button
 * symbols follow the controller type (PlayStation, Xbox, Nintendo or generic).
 */
public final class PadDiagram extends View {
    private final int kind;
    private final boolean triggerFlippers;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);

    private android.graphics.Bitmap photo;

    public PadDiagram(Context c, int kind, boolean triggerFlippers) {
        super(c);
        this.kind = kind;
        this.triggerFlippers = triggerFlippers;
        // the real controller's picture: PlayStation, Xbox, or a generic one for everything else
        folder = kind == Pad.PLAYSTATION ? "playstation" : kind == Pad.XBOX ? "xbox" : "generic";
        at = kind == Pad.PLAYSTATION ? AT : kind == Pad.XBOX ? AT_XBOX : AT_GENERIC;
        try { photo = android.graphics.BitmapFactory.decodeStream(c.getAssets().open(kind == Pad.PLAYSTATION ? "pad_ps.png" : kind == Pad.XBOX ? "pad_xbox.png" : "pad_generic.png")); } catch (Exception ignored) {}
        String[] files = kind == Pad.PLAYSTATION ? ICON_PS : kind == Pad.XBOX ? ICON_XBOX : ICON_GENERIC;
        for (int i = 0; i < files.length && i < N; i++) {
            try { icons[i] = android.graphics.BitmapFactory.decodeStream(c.getAssets().open("padicons/" + folder + "/" + files[i] + ".png")); } catch (Exception ignored) {}
        }
        tp.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        setContentDescription(describe());
    }

    String l1() { return kind == Pad.PLAYSTATION ? "L1" : kind == Pad.XBOX ? "LB" : kind == Pad.NINTENDO ? "L" : "L1"; }
    String r1() { return kind == Pad.PLAYSTATION ? "R1" : kind == Pad.XBOX ? "RB" : kind == Pad.NINTENDO ? "R" : "R1"; }
    String l2() { return kind == Pad.PLAYSTATION ? "L2" : kind == Pad.XBOX ? "LT" : kind == Pad.NINTENDO ? "ZL" : "L2"; }
    String r2() { return kind == Pad.PLAYSTATION ? "R2" : kind == Pad.XBOX ? "RT" : kind == Pad.NINTENDO ? "ZR" : "R2"; }
    String start() { return kind == Pad.PLAYSTATION ? "OPTIONS" : kind == Pad.XBOX ? "MENU" : kind == Pad.NINTENDO ? "+" : "START"; }
    String back() { return kind == Pad.PLAYSTATION ? "SHARE" : kind == Pad.XBOX ? "VIEW" : kind == Pad.NINTENDO ? "−" : "BACK"; }
    /** north, east, south, west */
    String[] face() {
        if (kind == Pad.PLAYSTATION) return new String[]{"△", "○", "✕", "□"};
        if (kind == Pad.NINTENDO) return new String[]{"X", "A", "B", "Y"};
        return new String[]{"Y", "B", "A", "X"};
    }
    int[] faceColors() {
        if (kind == Pad.PLAYSTATION) return new int[]{0xFF3DD9B4, 0xFFFF5A6E, 0xFF6EA8FF, 0xFFFF8AD8};
        if (kind == Pad.XBOX) return new int[]{0xFFF5C518, 0xFFE8453C, 0xFF5BBF4A, 0xFF3C7FE8};
        return new int[]{0xFFDDDDDD, 0xFFDDDDDD, 0xFFDDDDDD, 0xFFDDDDDD};
    }

    String describe() {
        String[] f = face();
        return (triggerFlippers ? l2() + " and " + r2() : l1() + " and " + r1()) + ": flippers. "
                + (triggerFlippers ? l1() + " and " + r1() : l2() + " and " + r2()) + ": magna-save. "
                + f[2] + ": launch ball. " + f[1] + ": start. " + f[0] + ": insert coin. " + start() + ": menu. Left stick: nudge. Right stick: plunger. D-pad: the machine's service buttons (up Up, down Down, right Enter, left Cancel).";
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws);
        setMeasuredDimension(w, (int) (w * (photo != null ? 0.54f : 0.62f)));
    }

    // ------------------------------------------------------------------ live highlighting
    // Buttons on the picture. Points are fractions of the picture; r is the glow radius as a fraction of its width.
    static final int L1 = 0, R1 = 1, L2 = 2, R2 = 3, SHARE = 4, OPTIONS = 5, DUP = 6, DDOWN = 7, DLEFT = 8, DRIGHT = 9,
            TRI = 10, CIR = 11, CRO = 12, SQU = 13, LS = 14, RS = 15, N = 16;
    static final float[][] AT = {
            {0.194f, 0.030f, 0.055f}, {0.808f, 0.030f, 0.055f}, {0.194f, 0.000f, 0.050f}, {0.808f, 0.000f, 0.050f},
            {0.292f, 0.151f, 0.026f}, {0.703f, 0.142f, 0.026f},
            {0.181f, 0.215f, 0.032f}, {0.181f, 0.383f, 0.032f}, {0.118f, 0.298f, 0.032f}, {0.244f, 0.298f, 0.032f},
            {0.819f, 0.183f, 0.040f}, {0.892f, 0.298f, 0.040f}, {0.819f, 0.414f, 0.040f}, {0.741f, 0.298f, 0.040f},
            {0.331f, 0.515f, 0.072f}, {0.674f, 0.515f, 0.072f}};
    private final boolean[] lit = new boolean[N];

    private void light(int b, boolean on) {
        if (b < 0 || lit[b] == on) return;
        lit[b] = on;
        invalidate();
    }

    /** A controller key went down or up while the picture is shown. */
    public void onKey(android.view.KeyEvent e) {
        boolean on = e.getAction() == android.view.KeyEvent.ACTION_DOWN;
        int b;
        switch (e.getKeyCode()) {
            case android.view.KeyEvent.KEYCODE_BUTTON_L1: b = L1; break;
            case android.view.KeyEvent.KEYCODE_BUTTON_R1: b = R1; break;
            case android.view.KeyEvent.KEYCODE_BUTTON_L2: b = L2; break;
            case android.view.KeyEvent.KEYCODE_BUTTON_R2: b = R2; break;
            case android.view.KeyEvent.KEYCODE_BUTTON_SELECT: b = SHARE; break;
            case android.view.KeyEvent.KEYCODE_BUTTON_START: b = OPTIONS; break;
            case android.view.KeyEvent.KEYCODE_BUTTON_Y: b = TRI; break;
            case android.view.KeyEvent.KEYCODE_BUTTON_B: b = CIR; break;
            case android.view.KeyEvent.KEYCODE_BUTTON_A: b = CRO; break;
            case android.view.KeyEvent.KEYCODE_BUTTON_X: b = SQU; break;
            case android.view.KeyEvent.KEYCODE_BUTTON_THUMBL: b = LS; break;
            case android.view.KeyEvent.KEYCODE_BUTTON_THUMBR: b = RS; break;
            case android.view.KeyEvent.KEYCODE_DPAD_UP: b = DUP; break;
            case android.view.KeyEvent.KEYCODE_DPAD_DOWN: b = DDOWN; break;
            case android.view.KeyEvent.KEYCODE_DPAD_LEFT: b = DLEFT; break;
            case android.view.KeyEvent.KEYCODE_DPAD_RIGHT: b = DRIGHT; break;
            default: b = -1;
        }
        light(b, on);
    }

    private boolean stickL, stickR;

    /** Sticks, triggers and the D-pad (when it arrives as axes). */
    public void onMotion(android.view.MotionEvent e) {
        float hx = e.getAxisValue(android.view.MotionEvent.AXIS_HAT_X), hy = e.getAxisValue(android.view.MotionEvent.AXIS_HAT_Y);
        light(DLEFT, hx < -0.5f); light(DRIGHT, hx > 0.5f); light(DUP, hy < -0.5f); light(DDOWN, hy > 0.5f);
        float lt = Math.max(e.getAxisValue(android.view.MotionEvent.AXIS_LTRIGGER), e.getAxisValue(android.view.MotionEvent.AXIS_BRAKE));
        float rt = Math.max(e.getAxisValue(android.view.MotionEvent.AXIS_RTRIGGER), e.getAxisValue(android.view.MotionEvent.AXIS_GAS));
        light(L2, lt > 0.3f); light(R2, rt > 0.3f);
        boolean l = Math.hypot(e.getAxisValue(android.view.MotionEvent.AXIS_X), e.getAxisValue(android.view.MotionEvent.AXIS_Y)) > 0.5;
        boolean r = Math.hypot(e.getAxisValue(android.view.MotionEvent.AXIS_Z), e.getAxisValue(android.view.MotionEvent.AXIS_RZ)) > 0.5;
        if (l != stickL) { stickL = l; light(LS, l); }
        if (r != stickR) { stickR = r; light(RS, r); }
    }

    private String folder;
    private float[][] at;
    private final android.graphics.Bitmap[] icons = new android.graphics.Bitmap[N];
    // icon files, in button order: L1 R1 L2 R2 SHARE OPTIONS DUP DDOWN DLEFT DRIGHT TRI CIR CRO SQU LS RS
    static final String[] ICON_PS = {"L1", "R1", "L2", "R2", "Share", "Options", "Dpad_N", "Dpad_S", "Dpad_W", "Dpad_E", "Triangle", "Circle", "Cross", "Square", "Left_Stick", "Right_Stick"};
    static final String[] ICON_XBOX = {"LB", "RB", "LT", "RT", "View", "Menu", "Dpad_Up", "Dpad_Down", "Dpad_Left", "Dpad_Right", "Y", "B", "A", "X", "Left_Stick", "Right_Stick"};
    static final String[] ICON_GENERIC = {"L1", "R1", "L2", "R2", "Select", "Start", "Dpad_Up", "Dpad_Down", "Left", "Right", "Y", "B", "A", "X", "Left_Stick", "Right_Stick"};
    static final float[][] AT_XBOX = {
            {0.240f, 0.030f, 0.055f}, {0.760f, 0.030f, 0.055f}, {0.240f, 0.000f, 0.050f}, {0.760f, 0.000f, 0.050f},
            {0.426f, 0.280f, 0.026f}, {0.576f, 0.280f, 0.026f},
            {0.367f, 0.445f, 0.030f}, {0.367f, 0.580f, 0.030f}, {0.319f, 0.512f, 0.030f}, {0.414f, 0.512f, 0.030f},
            {0.763f, 0.183f, 0.038f}, {0.836f, 0.286f, 0.038f}, {0.763f, 0.378f, 0.038f}, {0.694f, 0.283f, 0.038f},
            {0.236f, 0.273f, 0.065f}, {0.633f, 0.500f, 0.065f}};
    static final float[][] AT_GENERIC = {
            {0.228f, 0.025f, 0.055f}, {0.772f, 0.025f, 0.055f}, {0.228f, 0.000f, 0.050f}, {0.772f, 0.000f, 0.050f},
            {0.407f, 0.326f, 0.028f}, {0.591f, 0.326f, 0.028f},
            {0.211f, 0.240f, 0.032f}, {0.211f, 0.410f, 0.032f}, {0.153f, 0.326f, 0.032f}, {0.270f, 0.326f, 0.032f},
            {0.789f, 0.220f, 0.040f}, {0.861f, 0.326f, 0.040f}, {0.789f, 0.433f, 0.040f}, {0.717f, 0.326f, 0.040f},
            {0.356f, 0.562f, 0.068f}, {0.641f, 0.562f, 0.068f}};

    private boolean anyLit(int... ids) { for (int i : ids) if (lit[i]) return true; return false; }

    /** The real controller picture with labels on both sides; pressed buttons light up with their label. */
    private void drawPhoto(Canvas c) {
        float W = getWidth(), H = getHeight(), u = W / 100f;
        float iw = W * 0.5f, ih = iw * photo.getHeight() / photo.getWidth();
        float ix = (W - iw) / 2, iy = (H - ih) / 2 + 3 * u;
        c.drawBitmap(photo, null, new RectF(ix, iy, ix + iw, iy + ih), p);
        for (int i = 0; i < N; i++) {
            if (!lit[i]) continue;
            float x = ix + at[i][0] * iw, y = iy + at[i][1] * ih, r = at[i][2] * iw;
            p.setStyle(Paint.Style.FILL);
            p.setColor((Pad.RING & 0x00FFFFFF) | 0x66000000);
            c.drawCircle(x, y, r * 1.35f, p);
            p.setColor((Pad.RING & 0x00FFFFFF) | 0xCC000000);
            c.drawCircle(x, y, r * 0.8f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(2, 0.35f * u));
            p.setColor(0xFFFFFFFF);
            c.drawCircle(x, y, r * 1.35f, p);
        }
        boolean sf = !triggerFlippers;
        float lx = 1 * u, rx = 99 * u;
        int fl = sf ? L1 : L2, ml = sf ? L2 : L1, fr = sf ? R1 : R2, mr = sf ? R2 : R1;
        boolean any = false;
        for (String m : mapped) any |= m != null;
        photoCallout(c, ix, iy, iw, ih, fl, lx, 5 * u, any ? lab(fl, "—") : "Left flipper", true, true, u, fl);
        photoCallout(c, ix, iy, iw, ih, ml, lx, 11 * u, any ? lab(ml, "—") : "Magna-save", true, false, u, ml);
        photoCallout(c, ix, iy, iw, ih, SHARE, lx, 17 * u, "Menu", true, false, u, SHARE);
        photoCallout(c, ix, iy, iw, ih, DUP, lx, 23 * u, "Service Up", true, false, u, DUP);
        photoCallout(c, ix, iy, iw, ih, DDOWN, lx, 29 * u, "Service Down", true, false, u, DDOWN);
        photoCallout(c, ix, iy, iw, ih, DLEFT, lx, 35 * u, "Service Cancel", true, false, u, DLEFT);
        photoCallout(c, ix, iy, iw, ih, DRIGHT, lx, 41 * u, "Service Enter", true, false, u, DRIGHT);
        photoCallout(c, ix, iy, iw, ih, LS, lx, 48 * u, "Nudge", true, false, u, LS);
        photoCallout(c, ix, iy, iw, ih, fr, rx, 5 * u, any ? lab(fr, "—") : "Right flipper", false, true, u, fr);
        photoCallout(c, ix, iy, iw, ih, mr, rx, 11 * u, any ? lab(mr, "—") : "Magna-save", false, false, u, mr);
        photoCallout(c, ix, iy, iw, ih, OPTIONS, rx, 17 * u, "Menu", false, true, u, OPTIONS);
        photoCallout(c, ix, iy, iw, ih, TRI, rx, 23 * u, any ? lab(TRI, "—") : "Insert coin", false, false, u, TRI);
        photoCallout(c, ix, iy, iw, ih, CIR, rx, 29 * u, any ? lab(CIR, "—") : "Start game", false, false, u, CIR);
        photoCallout(c, ix, iy, iw, ih, CRO, rx, 35 * u, any ? lab(CRO, "—") : "Launch ball", false, false, u, CRO);
        photoCallout(c, ix, iy, iw, ih, SQU, rx, 41 * u, any ? lab(SQU, "—") : "Buy-in / extra ball", false, false, u, SQU);
        photoCallout(c, ix, iy, iw, ih, RS, rx, 48 * u, "Plunger", false, false, u, RS);
    }

    // ------------------------------------------------------------------ labels from the real button mapping
    private final String[] mapped = new String[N];

    /** What each button does now, read from the game's button list (rows "index|action|mapping"). */
    public void useMapping(String[] rows, boolean squareBuyIn) {
        java.util.Arrays.fill(mapped, null);
        if (rows == null) return;
        for (String row : rows) {
            String[] f = row.split("\\|", 3);
            if (f.length < 3) continue;
            String action = shortName(f[1]);
            if (action == null) continue;
            for (String bind : f[2].split(" or ")) {
                bind = bind.trim();
                if (bind.startsWith("'") || bind.contains(" and ") || bind.startsWith("[")) continue; // keyboard keys, combinations
                int dash = bind.lastIndexOf(" - ");
                String el = (dash >= 0 ? bind.substring(dash + 3) : bind).trim();
                int b = buttonFor(el);
                if (b < 0) continue;
                String a = b == SQU && squareBuyIn && action.equals("Extra ball") ? "Buy-in / extra ball" : action;
                if (mapped[b] == null) mapped[b] = a;
                else if (!mapped[b].contains(a)) mapped[b] = mapped[b] + " / " + a;
            }
        }
        invalidate();
    }

    static int buttonFor(String el) {
        if (el.equals("\uE1B2") || el.equals("A") || el.equals("South")) return CRO;
        if (el.equals("\uE076") || el.equals("B") || el.equals("East")) return CIR;
        if (el.equals("\uE167") || el.equals("X") || el.equals("West")) return SQU;
        if (el.equals("\uE192") || el.equals("Y") || el.equals("North")) return TRI;
        if (el.equals("Left Shoulder")) return L1;
        if (el.equals("Right Shoulder")) return R1;
        if (el.startsWith("Left Trigger")) return L2;
        if (el.startsWith("Right Trigger")) return R2;
        return -1;
    }

    /** The game's action names, shortened for the picture; null for ones not worth a label. */
    static String shortName(String a) {
        String l = a.toLowerCase(java.util.Locale.US);
        if (l.contains("staged") || l.startsWith("ui:") || l.contains("vr ")) return null;
        if (l.equals("left flipper")) return "Left flipper";
        if (l.equals("right flipper")) return "Right flipper";
        if (l.contains("magna")) return "Magna-save";
        if (l.equals("start")) return "Start game";
        if (l.startsWith("credit") || l.contains("add credit")) return "Insert coin";
        if (l.contains("launch") || l.equals("plunger")) return "Launch ball";
        if (l.contains("extra ball")) return "Extra ball";
        if (l.contains("toggle ingame ui")) return "Menu";
        if (l.equals("slam tilt")) return "Slam tilt";
        if (l.equals("tilt")) return "Tilt";
        if (l.contains("lockbar")) return "Lockbar";
        if (l.contains("nudge")) return a.replace("Nudge", "nudge");
        if (l.contains("coin door")) return "Coin door";
        if (l.contains("pause")) return "Pause";
        if (l.contains("volume")) return a;
        if (l.contains("mouse") || l.contains("perf") || l.contains("exit")) return null;
        return a;
    }

    private String lab(int b, String def) { return mapped[b] != null ? mapped[b] : def; }

    /** A line from the button to its label; the label starts with the button's own picture. */
    private void photoCallout(Canvas c, float ix, float iy, float iw, float ih, int target, float tx, float ty, String text, boolean left, boolean strong, float u, int... ids) {
        boolean on = anyLit(ids);
        float px0 = ix + at[target][0] * iw, py0 = iy + at[target][1] * ih;
        int col = on ? Pad.RING : strong ? Ui.ACCENT : 0xFFB5BED0;
        p.setStyle(Paint.Style.FILL);
        p.setColor(col);
        c.drawCircle(px0, py0, (on ? 1.2f : 0.8f) * u, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(on ? 3f : 1.5f, (on ? 0.45f : 0.22f) * u));
        float ex = left ? tx + 23 * u : tx - 23 * u;
        c.drawLine(px0, py0, ex, ty, p);
        c.drawLine(tx, ty, ex, ty, p);
        float size = (on ? 2.8f : 2.5f) * u;
        tp.setColor(on ? Pad.RING : strong ? Ui.INK : 0xFFC9D0DD);
        tp.setTextSize(size);
        tp.setTextAlign(left ? Paint.Align.LEFT : Paint.Align.RIGHT);
        android.graphics.Bitmap icon = icons[ids[0]];
        float ih2 = size * 1.35f, iw2 = icon == null ? 0 : ih2 * icon.getWidth() / icon.getHeight();
        float gap = 0.8f * u;
        if (left) {
            if (icon != null) c.drawBitmap(icon, null, new RectF(tx, ty - 0.7f * u - ih2 * 0.85f, tx + iw2, ty - 0.7f * u + ih2 * 0.15f), null);
            c.drawText(text, tx + (icon != null ? iw2 + gap : 0), ty - 0.7f * u, tp);
        } else {
            float textW = tp.measureText(text);
            c.drawText(text, tx, ty - 0.7f * u, tp);
            if (icon != null) c.drawBitmap(icon, null, new RectF(tx - textW - gap - iw2, ty - 0.7f * u - ih2 * 0.85f, tx - textW - gap, ty - 0.7f * u + ih2 * 0.15f), null);
        }
    }

    @Override protected void onDraw(Canvas c) {
        if (photo != null) { drawPhoto(c); return; }
        float W = getWidth(), H = getHeight();
        float u = W / 100f; // 1 unit = 1% of width
        float cx = W / 2;
        // body
        RectF body = new RectF(cx - 26 * u, 19 * u, cx + 26 * u, 43 * u);
        Path path = new Path();
        path.addRoundRect(body, 10 * u, 10 * u, Path.Direction.CW);
        path.addCircle(cx - 20 * u, 44 * u, 9 * u, Path.Direction.CW);
        path.addCircle(cx + 20 * u, 44 * u, 9 * u, Path.Direction.CW);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF1E2330);
        c.drawPath(path, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(2, 0.5f * u));
        p.setColor(0xFF4A5468);
        c.drawPath(path, p);

        // shoulders and triggers
        RectF ls = new RectF(cx - 25 * u, 15 * u, cx - 13 * u, 19 * u), rs = new RectF(cx + 13 * u, 15 * u, cx + 25 * u, 19 * u);
        RectF lt = new RectF(cx - 23 * u, 10 * u, cx - 15 * u, 14.5f * u), rt = new RectF(cx + 15 * u, 10 * u, cx + 23 * u, 14.5f * u);
        boolean shoulderFlip = !triggerFlippers;
        key(c, ls, l1(), shoulderFlip, u); key(c, rs, r1(), shoulderFlip, u);
        key(c, lt, l2(), !shoulderFlip, u); key(c, rt, r2(), !shoulderFlip, u);

        // d-pad
        float dx = cx - 17 * u, dy = 28 * u, a = 2.2f * u;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF2E3546);
        c.drawRect(dx - a, dy - 3 * a, dx + a, dy + 3 * a, p);
        c.drawRect(dx - 3 * a, dy - a, dx + 3 * a, dy + a, p);
        // sticks
        circle(c, cx - 9 * u, 37 * u, 4 * u, 0xFF2E3546);
        circle(c, cx + 9 * u, 37 * u, 4 * u, 0xFF2E3546);
        // face buttons
        float fx = cx + 17 * u, fy = 28 * u, r = 2.4f * u, s = 4.4f * u;
        String[] f = face();
        int[] fc = faceColors();
        float[][] pos = {{fx, fy - s}, {fx + s, fy}, {fx, fy + s}, {fx - s, fy}};
        for (int i = 0; i < 4; i++) {
            circle(c, pos[i][0], pos[i][1], r, 0xFF2E3546);
            tp.setColor(fc[i]);
            tp.setTextSize(2.9f * u);
            tp.setTextAlign(Paint.Align.CENTER);
            c.drawText(f[i], pos[i][0], pos[i][1] + 1.05f * u, tp);
        }
        // start / back
        RectF sb = new RectF(cx + 4 * u, 23 * u, cx + 9 * u, 25.5f * u), bb = new RectF(cx - 9 * u, 23 * u, cx - 4 * u, 25.5f * u);
        key(c, sb, "", true, u);
        key(c, bb, "", false, u);

        // callouts
        float lx = 3 * u, rx = 97 * u;
        callout(c, (shoulderFlip ? l1() : l2()) + "  Left flipper", ls.centerX() - 3 * u, (shoulderFlip ? ls : lt).centerY(), lx, (shoulderFlip ? 17 : 12) * u, true, u, true);
        callout(c, (shoulderFlip ? r1() : r2()) + "  Right flipper", rs.centerX() + 3 * u, (shoulderFlip ? rs : rt).centerY(), rx, (shoulderFlip ? 17 : 12) * u, false, u, true);
        callout(c, (shoulderFlip ? l2() : l1()) + "  Magna-save", lt.left, (shoulderFlip ? lt : ls).centerY(), lx, (shoulderFlip ? 7 : 22) * u, true, u, false);
        callout(c, (shoulderFlip ? r2() : r1()) + "  Magna-save", rt.right, (shoulderFlip ? rt : rs).centerY(), rx, (shoulderFlip ? 7 : 22) * u, false, u, false);
        callout(c, "D-pad  Service menu", dx - 3 * a, dy, lx, 30 * u, true, u, false);
        callout(c, "Left stick  Nudge", cx - 13 * u, 37 * u, lx, 40 * u, true, u, false);
        callout(c, back() + "  Menu", bb.centerX(), bb.top, lx, 50 * u, true, u, false);
        callout(c, f[0] + "  Insert coin", fx + r, fy - s, rx, 27 * u, false, u, false);
        callout(c, f[1] + "  Start game", fx + s + r, fy, rx, 32 * u, false, u, false);
        callout(c, f[2] + "  Launch ball", fx + r, fy + s, rx, 37 * u, false, u, false);
        callout(c, "Right stick  Plunger", cx + 13 * u, 37 * u, rx, 42 * u, false, u, false);
        callout(c, start() + "  Menu", sb.centerX(), sb.top, rx, 52 * u, false, u, true);
    }

    void key(Canvas c, RectF r, String label, boolean hot, float u) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(hot ? Ui.ACCENT : 0xFF2E3546);
        c.drawRoundRect(r, 1.2f * u, 1.2f * u, p);
        if (label.length() > 0) {
            tp.setColor(hot ? Ui.ACCENT_INK : 0xFFC9D0DD);
            tp.setTextSize(2.3f * u);
            tp.setTextAlign(Paint.Align.CENTER);
            c.drawText(label, r.centerX(), r.centerY() + 0.8f * u, tp);
        }
    }

    void circle(Canvas c, float x, float y, float r, int color) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawCircle(x, y, r, p);
    }

    void callout(Canvas c, String text, float fromX, float fromY, float toX, float toY, boolean left, float u, boolean strong) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, 0.25f * u));
        p.setColor(strong ? Ui.ACCENT : 0xFF5C6680);
        float elbowX = left ? toX + 18 * u : toX - 18 * u;
        c.drawLine(fromX, fromY, elbowX, toY, p);
        c.drawLine(elbowX, toY, left ? toX + 17 * u : toX - 17 * u, toY, p);
        tp.setColor(strong ? Ui.INK : 0xFFB5BED0);
        tp.setTextSize(2.6f * u);
        tp.setTextAlign(left ? Paint.Align.LEFT : Paint.Align.RIGHT);
        c.drawText(text, left ? toX : toX, toY - 0.8f * u, tp);
    }
}
