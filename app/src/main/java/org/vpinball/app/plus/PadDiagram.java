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
        if (kind == Pad.PLAYSTATION) {
            try { photo = android.graphics.BitmapFactory.decodeStream(c.getAssets().open("pad_ps.png")); } catch (Exception ignored) {}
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
                + f[2] + ": launch ball. " + f[1] + ": start. " + f[0] + ": insert coin. " + start() + ": menu. Left stick: nudge. Right stick: plunger. D-pad: service buttons.";
    }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws);
        setMeasuredDimension(w, (int) (w * (photo != null ? 0.56f : 0.62f)));
    }

    /** The real controller picture with labels on both sides. Points are fractions of the picture. */
    private void drawPhoto(Canvas c) {
        float W = getWidth(), H = getHeight(), u = W / 100f;
        float iw = W * 0.5f, ih = iw * photo.getHeight() / photo.getWidth();
        float ix = (W - iw) / 2, iy = (H - ih) / 2 + 2 * u;
        c.drawBitmap(photo, null, new RectF(ix, iy, ix + iw, iy + ih), p);
        boolean sf = !triggerFlippers;
        float lx = 1 * u, rx = 99 * u;
        // left column
        photoCallout(c, ix, iy, iw, ih, 0.221f, 0.12f, lx, 6 * u, (sf ? "L1" : "L2") + "  Left flipper", true, true, u);
        photoCallout(c, ix, iy, iw, ih, 0.221f, 0.16f, lx, 13 * u, (sf ? "L2" : "L1") + "  Magna-save", true, false, u);
        photoCallout(c, ix, iy, iw, ih, 0.314f, 0.238f, lx, 22 * u, "SHARE  Menu", true, false, u);
        photoCallout(c, ix, iy, iw, ih, 0.17f, 0.367f, lx, 31 * u, "D-pad  Service menu", true, false, u);
        photoCallout(c, ix, iy, iw, ih, 0.30f, 0.544f, lx, 40 * u, "Left stick  Nudge", true, false, u);
        // right column
        photoCallout(c, ix, iy, iw, ih, 0.780f, 0.12f, rx, 6 * u, (sf ? "R1" : "R2") + "  Right flipper", false, true, u);
        photoCallout(c, ix, iy, iw, ih, 0.780f, 0.16f, rx, 13 * u, (sf ? "R2" : "R1") + "  Magna-save", false, false, u);
        photoCallout(c, ix, iy, iw, ih, 0.691f, 0.238f, rx, 20 * u, "OPTIONS  Menu", false, true, u);
        photoCallout(c, ix, iy, iw, ih, 0.83f, 0.267f, rx, 27 * u, "△  Insert coin", false, false, u);
        photoCallout(c, ix, iy, iw, ih, 0.90f, 0.367f, rx, 33 * u, "○  Start game", false, false, u);
        photoCallout(c, ix, iy, iw, ih, 0.83f, 0.462f, rx, 39 * u, "✕  Launch ball", false, false, u);
        photoCallout(c, ix, iy, iw, ih, 0.69f, 0.544f, rx, 46 * u, "Right stick  Plunger", false, false, u);
    }

    private void photoCallout(Canvas c, float ix, float iy, float iw, float ih, float fx, float fy, float tx, float ty, String text, boolean left, boolean strong, float u) {
        float px0 = ix + fx * iw, py0 = iy + fy * ih;
        p.setStyle(Paint.Style.FILL);
        p.setColor(strong ? Ui.ACCENT : 0xFFB5BED0);
        c.drawCircle(px0, py0, 0.8f * u, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, 0.22f * u));
        float ex = left ? tx + 22 * u : tx - 22 * u;
        c.drawLine(px0, py0, ex, ty, p);
        tp.setColor(strong ? Ui.INK : 0xFFC9D0DD);
        tp.setTextSize(2.5f * u);
        tp.setTextAlign(left ? Paint.Align.LEFT : Paint.Align.RIGHT);
        c.drawText(text, tx, ty - 0.6f * u, tp);
        c.drawLine(tx, ty, ex, ty, p);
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
