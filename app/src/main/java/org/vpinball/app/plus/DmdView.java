package org.vpinball.app.plus;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;

/** Draws a dot-matrix frame with round/square dots. Thread-safe frame updates. */
public class DmdView extends View {
    public static final int DOTS_ROUND = 0, DOTS_SQUARE = 1, DOTS_SMOOTH = 2;

    private final Object lock = new Object();
    private int fw = 128, fh = 32;
    private int[] pending = new int[128 * 32];
    private boolean dirty = true;
    private Bitmap frame;
    private Bitmap mask;
    private int maskKey;
    private final Paint px = new Paint();
    private final Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint corner = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bg = new Paint();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private int dots = DOTS_ROUND;
    private int bgAlpha = 255;
    private boolean editing;
    private float density;

    public DmdView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        px.setFilterBitmap(false);
        clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(2 * density);
        border.setColor(0xFFFFB066);
        border.setPathEffect(new DashPathEffect(new float[]{10 * density, 6 * density}, 0));
        border.setColor(0x88FFB066);
        border.setStrokeWidth(1 * density);
        corner.setColor(0xFFFFB066);
        corner.setStyle(Paint.Style.STROKE);
        corner.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setDots(int d) { if (dots != d) { dots = d; maskKey = 0; invalidate(); } }
    public int dots() { return dots; }
    public void setBackgroundAlpha(int a) { bgAlpha = a; maskKey = 0; invalidate(); }
    public void setEditing(boolean e) { editing = e; maskKey = 0; invalidate(); }

    /** Corner brackets shown while the DMD is being touched. */
    private boolean handles;
    public void setHandles(boolean on) { handles = on; editingBusy = on; invalidate(); }
    public void flashHandles() {
        setHandles(true);
        postDelayed(new Runnable() { public void run() { setHandles(false); } }, 2500);
    }
    public boolean editing() { return editing; }
    public float frameAspect() { synchronized (lock) { return fh == 0 ? 4f : (float) fw / fh; } }

    /** Any thread. */
    public void setFrame(int w, int h, int[] argb) {
        synchronized (lock) {
            if (w != fw || h != fh || pending.length < w * h) {
                fw = w; fh = h;
                pending = new int[w * h];
                maskKey = 0;
            }
            System.arraycopy(argb, 0, pending, 0, w * h);
            if (bgAlpha < 255) {
                // see-through: unlit pixels take the background alpha
                for (int i = 0; i < w * h; i++) {
                    int p = pending[i];
                    if (((p >> 16) & 0xff) + ((p >> 8) & 0xff) + (p & 0xff) < 40) pending[i] = (p & 0x00FFFFFF) | (bgAlpha << 24);
                }
            }
            dirty = true;
        }
        postInvalidateOnAnimation();
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        int bw, bh;
        synchronized (lock) {
            bw = fw; bh = fh;
            if (frame == null || frame.getWidth() != fw || frame.getHeight() != fh) {
                frame = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888);
                dirty = true;
            }
            if (dirty) { frame.setPixels(pending, 0, fw, 0, 0, fw, fh); dirty = false; }
        }
        // letterbox to keep dots square
        float scale = Math.min(w / (float) bw, h / (float) bh);
        float dw = bw * scale, dh = bh * scale;
        dst.set((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2);
        src.set(0, 0, bw, bh);
        // Fill only our own rectangle. (drawColor fills the whole clip, and with the parent not clipping
        // children that was the entire screen: the "black screen" / dimmed table bug.)
        if (bgAlpha > 0) { bg.setColor(Color.argb(bgAlpha, 0, 0, 0)); c.drawRect(0, 0, w, h, bg); }
        px.setFilterBitmap(dots == DOTS_SMOOTH);
        c.drawBitmap(frame, src, dst, px);
        if (dots != DOTS_SMOOTH && scale >= 2.5f && !editingBusy) {
            ensureMask(Math.round(dw), Math.round(dh), bw, bh, scale);
            if (mask != null) c.drawBitmap(mask, dst.left, dst.top, null);
        }
        if (handles) {
            float k = Math.min(26 * density, Math.min(w, h) * 0.35f), s = 3 * density;
            corner.setStrokeWidth(s);
            float i = s / 2;
            c.drawLine(i, i, k, i, corner); c.drawLine(i, i, i, k, corner);
            c.drawLine(w - i, i, w - k, i, corner); c.drawLine(w - i, i, w - i, k, corner);
            c.drawLine(i, h - i, k, h - i, corner); c.drawLine(i, h - i, i, h - k, corner);
            c.drawLine(w - i, h - i, w - k, h - i, corner); c.drawLine(w - i, h - i, w - i, h - k, corner);
            c.drawRect(i, i, w - i, h - i, border);
        }
    }

    /** While a pinch is in progress we skip the dot mask (rebuilding it every frame is wasteful). */
    boolean editingBusy;

    private void ensureMask(int mw, int mh, int cols, int rows, float pitch) {
        int key = (((mw * 31 + mh) * 31 + cols) * 31 + rows) * 31 + dots * 7 + bgAlpha;
        if (mask != null && key == maskKey) return;
        if (mw <= 0 || mh <= 0 || (long) mw * mh > 6_000_000L) { mask = null; return; }
        if (mask == null || mask.getWidth() != mw || mask.getHeight() != mh) {
            if (mask != null) mask.recycle();
            mask = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888);
        }
        mask.eraseColor(Color.argb(bgAlpha < 255 ? bgAlpha : 255, 0, 0, 0));
        Canvas mc = new Canvas(mask);
        float pw = mw / (float) cols, ph = mh / (float) rows;
        float r = Math.min(pw, ph) * (dots == DOTS_ROUND ? 0.42f : 0.44f);
        for (int y = 0; y < rows; y++) {
            float cy = (y + 0.5f) * ph;
            for (int x = 0; x < cols; x++) {
                float cx = (x + 0.5f) * pw;
                if (dots == DOTS_ROUND) mc.drawCircle(cx, cy, r, clear);
                else mc.drawRect(cx - r, cy - r, cx + r, cy + r, clear);
            }
        }
        maskKey = key;
    }

    // --------------------------------------------------------------- sample frame for previews
    private static final String[] KEYS = {"0","1","2","3","4","5","6","7","8","9","A","B","C","D","E","F","G","H","I","J","K","L","M","N","O","P","R","S","T","U","V","W","X","Y",",","!","."," "};
    private static final String[] BITS = {"111101101101111","010110010010111","111001111100111","111001111001111","101101111001001","111100111001111","111100111101111","111001001010010","111101111101111","111101111001111","010101111101101","110101110101110","011100100100011","110101101101110","111100110100111","111100110100100","011100101101011","101101111101101","111010010010111","001001001101010","101101110101101","100100100100111","101111111101101","110101101101101","010101101101010","110101110100100","110101110101101","011100010001110","111010010010010","101101101101111","101101101101010","101101111111101","101101010101101","101101010010010","000000000010100","010010010000010","000000000000010","000000000000000"};
    private static final int BLANK = 37;

    /** Fills levels (0..15) for a 128x32 score screen. */
    public static int[] sampleLevels(int variant) {
        int[] lv = new int[128 * 32];
        if (variant == 1) {
            text(lv, "JACKPOT!", 64 - w("JACKPOT!", 3) / 2, 3, 3, 15);
            text(lv, "20,000,000", 64 - w("20,000,000", 1) / 2, 25, 1, 15);
        } else if (variant == 2) {
            for (int x = 0; x < 128; x++) for (int y = 8; y < 32; y++) lv[y * 128 + x] = x / 8;
            text(lv, "16 SHADES", 2, 1, 1, 15);
        } else {
            text(lv, "PLAYER 1", 2, 1, 1, 10);
            text(lv, "BALL 2", 126 - w("BALL 2", 1), 1, 1, 10);
            text(lv, "4,206,950", 64 - w("4,206,950", 3) / 2, 9, 3, 15);
            int[] copy = lv.clone();
            for (int i = 0; i < copy.length; i++) {
                int j = i + 129;
                if (copy[i] == 15 && j < copy.length && (i % 128) < 127 && lv[j] < 5) lv[j] = 5;
            }
            text(lv, "CREDITS 3", 64 - w("CREDITS 3", 1) / 2, 26, 1, 5);
        }
        return lv;
    }

    static int w(String s, int k) { return s.length() * 4 * k - k; }

    static void text(int[] lv, String s, int x, int y, int k, int v) {
        for (int i = 0; i < s.length(); i++) {
            String b = BITS[BLANK];
            String ch = String.valueOf(s.charAt(i));
            for (int f = 0; f < KEYS.length; f++) if (KEYS[f].equals(ch)) b = BITS[f];
            for (int r = 0; r < 5; r++) for (int q = 0; q < 3; q++) {
                if (b.charAt(r * 3 + q) != '1') continue;
                for (int a = 0; a < k; a++) for (int z = 0; z < k; z++) {
                    int X = x + i * 4 * k + q * k + z, Y = y + r * k + a;
                    if (X >= 0 && X < 128 && Y >= 0 && Y < 32) lv[Y * 128 + X] = Math.max(lv[Y * 128 + X], v);
                }
            }
        }
    }

    /** Shows a sample frame using 16 level colours. */
    public void showSample(int[] levelColors, int variant) {
        int[] lv = sampleLevels(variant);
        int[] argb = new int[lv.length];
        for (int i = 0; i < lv.length; i++) argb[i] = levelColors[lv[i]];
        setFrame(128, 32, argb);
    }

    private int[] lookBuf;
    /** Preview with any look, including per-pixel effects. */
    public void showLook(DmdColors.Look l, int unlitPct, int variant, long timeMs) {
        int[] lv = sampleLevels(variant);
        if (lookBuf == null || lookBuf.length != lv.length) lookBuf = new int[lv.length];
        DmdColors.paint(l, unlitPct, lv, 128, 32, lookBuf, timeMs);
        setFrame(128, 32, lookBuf);
    }
}
