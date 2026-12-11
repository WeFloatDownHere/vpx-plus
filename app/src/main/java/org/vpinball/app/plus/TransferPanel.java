package org.vpinball.app.plus;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import static org.vpinball.app.plus.Ui.*;

/** Transfer tab: start the Wi-Fi upload page and show what arrived. */
public final class TransferPanel {
    private final Activity a;
    private TransferServer server;
    private LinearLayout col, log;

    public TransferPanel(Activity a) { this.a = a; }

    public View build() {
        col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        render();
        return col;
    }

    void render() {
        col.removeAllViews();
        col.addView(title(a, "Transfer"));
        col.addView(text(a, "Send tables, backglasses and ROMs from a computer on the same Wi-Fi. No cable or app needed.", 15, MUTE, false));
        LinearLayout c = card(a);
        c.setPadding(px(a, 16), px(a, 16), px(a, 16), px(a, 18));
        if (server == null) {
            c.addView(text(a, "Wi-Fi transfer is off", 18, INK, true));
            c.addView(text(a, "It runs only while this screen is open, and keeps the screen awake.", 14, MUTE, false));
            c.addView(button(a, "Start", true, new Runnable() { public void run() { start(); } }), fullWidth(a, 14));
        } else {
            String url = server.url();
            c.addView(text(a, "On your computer, open:", 15, MUTE, false));
            TextView u = text(a, url != null ? url : "No Wi-Fi address. Connect the device to Wi-Fi.", 22, url != null ? ACCENT : BAD, true);
            u.setTextIsSelectable(false);
            u.setPadding(0, px(a, 6), 0, px(a, 6));
            c.addView(u);
            c.addView(text(a, "Type it exactly, including the code at the end. Files go to the right folder automatically.", 14, MUTE, false));
            c.addView(button(a, "Stop", false, new Runnable() { public void run() { stop(); render(); } }), fullWidth(a, 14));
        }
        col.addView(c, fullWidth(a, 16));
        col.addView(header(a, "Where things go"));
        LinearLayout w = card(a);
        w.setPadding(px(a, 14), px(a, 10), px(a, 14), px(a, 12));
        String pmRel = Vpx.relative(a, Vpx.activePinmame(a));
        if (pmRel.length() > 0) pmRel += "/";
        String[][] rows = {{"Zipped downloads (table packs)", "Unpacked and sorted automatically"}, {".vpx, .directb2s, images, .ini", Vpx.relative(a, Vpx.tablesDir(a)) + "/"},
                {"ROM .zip (short names like afm_113b.zip)", pmRel + "ROMs/"},
                {".cRZ, .pal, .vni color files", pmRel + "altcolor/<rom>/"}, {".nv", pmRel + "nvram/"}, {".mp3, .ogg", "music/"}};
        for (int i = 0; i < rows.length; i++) {
            if (i > 0) w.addView(divider(a));
            LinearLayout r = new LinearLayout(a);
            r.setOrientation(LinearLayout.VERTICAL);
            r.setPadding(0, px(a, 8), 0, px(a, 8));
            r.addView(text(a, rows[i][0], 15, INK, false));
            r.addView(text(a, rows[i][1], 13, MUTE, false));
            w.addView(r);
        }
        col.addView(w);
        col.addView(header(a, "Received"));
        log = card(a);
        log.setPadding(px(a, 14), px(a, 10), px(a, 14), px(a, 12));
        log.addView(text(a, "Nothing yet.", 14, FAINT, false));
        col.addView(log);
    }

    void start() {
        server = new TransferServer(a, new TransferServer.Events() {
            public void uploaded(final String name, final String where, final long bytes) {
                a.runOnUiThread(new Runnable() { public void run() {
                    if (log == null) return;
                    if (log.getChildCount() == 1 && log.getChildAt(0) instanceof TextView && ((TextView) log.getChildAt(0)).getText().toString().equals("Nothing yet.")) log.removeAllViews();
                    TextView t = text(a, name + "  ·  " + (bytes / 1048576) + " MB\n" + where, 14, INK, false);
                    t.setPadding(0, px(a, 6), 0, px(a, 6));
                    t.setGravity(Gravity.START);
                    log.addView(t, 0);
                } });
            }
        });
        if (!server.start()) { server = null; toast(a, "Couldn't start: ports 8080-8089 are busy"); return; }
        a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        render();
    }

    public void stop() {
        if (server != null) server.stop();
        server = null;
        a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
}
