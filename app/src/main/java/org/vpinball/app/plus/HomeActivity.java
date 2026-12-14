package org.vpinball.app.plus;

import android.app.Activity;
import android.app.ProgressDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.vpinball.app.plus.Ui.*;

public final class HomeActivity extends Activity {
    static final int REQ_FOLDER = 41;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private FrameLayout content;
    private LinearLayout nav;
    int tab;
    private TablesTab tables;
    private View tablesView;
    private TransferPanel transfer;

    @Override protected void onCreate(Bundle b) {
        Ui.applyTheme(this);
        super.onCreate(b);
        ScoreBackup.restoreFromFile(this);
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener(keepTabFocus);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(SURFACE);
        LinearLayout rootL = new LinearLayout(this);
        rootL.setOrientation(LinearLayout.VERTICAL);
        rootL.setBackgroundColor(BG);
        rootL.setFitsSystemWindows(true);
        content = new FrameLayout(this);
        rootL.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        nav = new LinearLayout(this);
        nav.setBackgroundColor(SURFACE);
        nav.setPadding(0, px(this, 4), 0, px(this, 4));
        rootL.addView(nav, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(rootL);
        Engine.start(this);
        tab = b != null ? b.getInt("tab", 0) : Vpx.prefs(this).getInt("tab", 0);
        if (Intent.ACTION_MAIN.equals(getIntent().getAction()) && b == null) tab = 0;
    }

    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); out.putInt("tab", tab); }

    /** Coming back from a table: show the table list. */
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        if (i.hasExtra("tab")) tab = i.getIntExtra("tab", 0);
    }

    /** Controller: D-pad moves between items, A opens, B goes back, L1 / R1 switch tabs. */
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) Pad.touched(this);
        return super.dispatchTouchEvent(e);
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        if (Pad.isPadKey(e)) Pad.padUsed(this);
        int kc = e.getKeyCode();
        if (kc == android.view.KeyEvent.KEYCODE_DPAD_UP || kc == android.view.KeyEvent.KEYCODE_DPAD_DOWN || kc == android.view.KeyEvent.KEYCODE_DPAD_LEFT
                || kc == android.view.KeyEvent.KEYCODE_DPAD_RIGHT || kc == android.view.KeyEvent.KEYCODE_BUTTON_A) pendingTabFocus = -1;
        if (ready() && Pad.screenKey(this, e,
                new Runnable() { public void run() { padTab(-1); } },
                new Runnable() { public void run() { padTab(1); } })) return true;
        return super.dispatchKeyEvent(e);
    }

    @Override protected void onResume() {
        super.onResume();
        Engine.attach(this);
        Vpx.finishSession(this);
        render();
        Vpx.relaunchIfAsked(this);
    }

    @Override protected void onPause() {
        super.onPause();
        if (transfer != null) transfer.stop();
    }

    @Override protected void onDestroy() { super.onDestroy(); io.shutdownNow(); }

    @Override public void onBackPressed() {
        if (tab != 0 && ready()) { show(0); return; }
        super.onBackPressed();
    }

    boolean ready() { return Vpx.hasAllFilesAccess() && Vpx.root(this) != null; }

    void render() {
        if (!ready()) { nav.setVisibility(View.GONE); showOnboarding(); return; }
        nav.setVisibility(View.VISIBLE);
        show(tab);
    }

    /** Tabs in the order shown (index = the tab's number). */
    static final int[] ORDER = {0, 1, 5, 2, 3, 4};
    static final String[] NAMES = {"Tables", "Find", "DMD", "Transfer", "Settings", "Scores"};

    /** L1 / R1: the next tab, with the controller ring on it. */
    void padTab(int step) {
        int pos = 0;
        for (int i = 0; i < ORDER.length; i++) if (ORDER[i] == tab) pos = i;
        focusTabAfter = true;
        show(ORDER[(pos + step + ORDER.length) % ORDER.length]);
    }

    private boolean focusTabAfter;
    /** After switching tabs with the controller, the ring stays on that tab even while the tab's content loads. */
    private int pendingTabFocus = -1;
    private long pendingTabUntil;
    private final android.view.ViewTreeObserver.OnGlobalFocusChangeListener keepTabFocus = new android.view.ViewTreeObserver.OnGlobalFocusChangeListener() {
        public void onGlobalFocusChanged(View oldF, View newF) {
            if (pendingTabFocus < 0 || newF == null || android.os.SystemClock.uptimeMillis() > pendingTabUntil) return;
            for (Object p = newF; p instanceof View; p = ((View) p).getParent()) if (p == nav) return;
            for (int i = 0; i < ORDER.length; i++) if (ORDER[i] == pendingTabFocus) {
                final View tv = nav.getChildAt(i);
                if (tv != null) tv.post(new Runnable() { public void run() { tv.requestFocusFromTouch(); } });
            }
        }
    };

    void show(int t) {
        // keep the controller ring on the tab bar when it was there (tab chosen with the controller)
        boolean navFocused = focusTabAfter || (nav.findFocus() != null && !nav.isInTouchMode());
        focusTabAfter = false;
        if (transfer != null && t != 3) { transfer.stop(); transfer = null; }
        // the same tab rebuilt (a setting changed): stay where the player was
        int keepY = -1;
        if (t == tab && content.getChildCount() > 0 && content.getChildAt(0) instanceof android.widget.ScrollView)
            keepY = content.getChildAt(0).getScrollY();
        tab = t;
        Vpx.prefs(this).edit().putInt("tab", t).apply();
        buildNav();
        content.removeAllViews();
        switch (t) {
            case 0:
                if (tables == null || tablesView == null) { tables = new TablesTab(); tablesView = tables.build(); }
                else tables.load();
                if (tablesView.getParent() != null) ((ViewGroup) tablesView.getParent()).removeView(tablesView);
                content.addView(tablesView);
                break;
            case 1: content.addView(scroll(Catalog.build(this))); break;
            case 2: content.addView(scroll(DmdPanel.build(this, null))); break;
            case 3: transfer = new TransferPanel(this); content.addView(scroll(transfer.build())); break;
            case 5: content.addView(scroll(HighScores.scoresTab(this))); break;
            default: content.addView(scroll(SettingsPanel.build(this))); break;
        }
        Pad.prepare(nav);
        Pad.prepare(content);
        if (keepY > 0 && content.getChildAt(0) instanceof android.widget.ScrollView) {
            final android.widget.ScrollView sv = (android.widget.ScrollView) content.getChildAt(0);
            final int y = keepY;
            sv.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                int tries;
                public boolean onPreDraw() {
                    sv.scrollTo(0, y);
                    if (sv.getScrollY() == y || ++tries > 8) sv.getViewTreeObserver().removeOnPreDrawListener(this);
                    return true;
                }
            });
        }
        if (navFocused) {
            pendingTabFocus = t;
            pendingTabUntil = android.os.SystemClock.uptimeMillis() + 5000;
            for (int i = 0; i < ORDER.length; i++) if (ORDER[i] == t) {
                final View tv = nav.getChildAt(i);
                if (tv != null) tv.post(new Runnable() { public void run() { tv.requestFocusFromTouch(); } });
            }
        }
    }

    void buildNav() {
        nav.removeAllViews();
        for (int i = 0; i < ORDER.length; i++) {
            final int k = ORDER[i];
            TextView t = text(this, NAMES[k], 13, k == tab ? ACCENT : MUTE, true);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight(px(this, 52));
            if (k == tab) t.setBackground(round(alpha(ACCENT, 0x22), 0, px(this, 12), 0));
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { show(k); } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.setMargins(px(this, 2), 0, px(this, 2), 0);
            nav.addView(t, lp);
        }
    }

    View scroll(View v) {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        int p = px(this, 16);
        v.setPadding(p, p, p, px(this, 32));
        Ui.MaxWidth mw = new Ui.MaxWidth(this, 760);
        mw.addView(v);
        s.addView(mw);
        return s;
    }

    // ================================================================== onboarding
    void showOnboarding() {
        content.removeAllViews();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(title(this, "Welcome to VPX Plus"));
        col.addView(text(this, "Two quick steps and you're playing. Everything stays on this device.", 15, MUTE, false));

        boolean access = Vpx.hasAllFilesAccess();
        LinearLayout c1 = card(this);
        c1.setPadding(px(this, 16), px(this, 14), px(this, 16), px(this, 16));
        c1.addView(text(this, (access ? "Done: " : "Step 1: ") + "allow file access", 18, access ? GOOD : INK, true));
        c1.addView(text(this, "The engine reads tables, ROMs and media straight from your storage, so it needs the \"All files access\" permission.", 14, MUTE, false));
        if (!access) c1.addView(button(this, "Open permission screen", true, new Runnable() { public void run() { askAllFiles(); } }), fullWidth(this, 12));
        col.addView(c1, fullWidth(this, 18));

        LinearLayout c2 = card(this);
        c2.setPadding(px(this, 16), px(this, 14), px(this, 16), px(this, 16));
        c2.addView(text(this, "Step 2: choose where your tables live", 18, access ? INK : FAINT, true));
        c2.addView(text(this, "A folder called VPX Plus, with Tables and ROMs inside. Drop downloads into it and the app sorts them for you.", 14, MUTE, false));
        if (access) {
            c2.addView(button(this, "Use Internal storage/VPX Plus", true, new Runnable() { public void run() { chooseRoot(Vpx.defaultRoot()); } }), fullWidth(this, 12));
            c2.addView(button(this, "Pick another folder", false, new Runnable() { public void run() { pickFolder(); } }), fullWidth(this, 8));
        }
        col.addView(c2, fullWidth(this, 12));
        content.addView(scroll(col));
    }

    void askAllFiles() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", getPackageName(), null)));
        } catch (Exception e) {
            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        }
    }

    void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        startActivityForResult(i, REQ_FOLDER);
    }

    /**
     * First start: the Visual Pinball Demo Table (from the Visual Pinball project itself, under its licence) goes into
     * Tables, so there's something to play right away. It needs no ROM. Only once: if it's deleted it stays deleted.
     */
    void installDemoTable() {
        if (Vpx.prefs(this).getBoolean("demoTableInstalled", false)) return;
        File td = Vpx.tablesDir(this);
        if (td == null || Vpx.root(this) == null) return;
        try {
            td.mkdirs();
            File out = new File(td, "Visual Pinball Demo Table.vpx");
            if (!out.exists()) {
                File part = new File(out.getPath() + ".part");
                Importer.copy(getAssets().open("bundled/Visual Pinball Demo Table.vpx"), part);
                if (!part.renameTo(out)) part.delete();
            }
            Vpx.prefs(this).edit().putBoolean("demoTableInstalled", true).apply();
        } catch (Exception ignored) {}
    }

    static final int REQ_TABLE_FILE = 7501;

    /** "+ Add": pick tables (.vpx), packs (.zip / .rar), backglasses, ROMs… from the device; they're put in place. */
    void pickTableFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, REQ_TABLE_FILE); } catch (Exception e) { toast(this, "No file picker on this device."); }
    }

    void importPicked(Intent data) {
        final List<android.net.Uri> uris = new ArrayList<android.net.Uri>();
        if (data.getClipData() != null) for (int k = 0; k < data.getClipData().getItemCount(); k++) uris.add(data.getClipData().getItemAt(k).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        if (uris.isEmpty()) return;
        toast(this, "Adding…");
        io.execute(new Runnable() { public void run() {
            Importer.Result sum = new Importer.Result();
            File tmpDir = new File(getCacheDir(), "add");
            tmpDir.mkdirs();
            for (android.net.Uri u : uris) {
                try {
                    String name = Extras.clean(Extras.displayName(HomeActivity.this, u));
                    File tmp = new File(tmpDir, name);
                    Importer.copy(getContentResolver().openInputStream(u), tmp);
                    Importer.Result r = Importer.importFile(tmp, Inbox.dest(HomeActivity.this), true);
                    sum.tables += r.tables; sum.roms += r.roms; sum.extras += r.extras;
                    sum.skipped.addAll(r.skipped);
                    if (r.tables + r.roms + r.extras == 0) sum.skipped.add(name);
                    tmp.delete();
                } catch (Exception e) { sum.skipped.add(String.valueOf(e.getMessage())); }
            }
            final String msg = sum.tables + sum.roms + sum.extras == 0 ? "Nothing VPX Plus can use was in that file." : sum.summary();
            ui.post(new Runnable() { public void run() {
                toast(HomeActivity.this, msg);
                show(0);
            } });
        } });
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (RomUi.onResult(this, req, res, data)) return;
        if (BallLook.onResult(this, req, res, data)) return;
        if (req == REQ_TABLE_FILE) { if (res == RESULT_OK && data != null) importPicked(data); return; }
        if (req != REQ_FOLDER || res != RESULT_OK || data == null || data.getData() == null) return;
        File f = Vpx.treeUriToFile(data.getData());
        if (f == null) { toast(this, "That folder can't be used. Pick one on internal storage or an SD card."); return; }
        chooseRoot(f);
    }

    void chooseRoot(File dir) {
        tables = null; tablesView = null;
        if (!dir.isDirectory() && !dir.mkdirs()) { toast(this, "Couldn't create " + dir); return; }
        Vpx.setRoot(this, dir);
        Vpx.createLayout(dir);
        tab = 0;
        render();
    }

    // ================================================================== tables tab
    final class TablesTab {
        final List<Vpx.Table> all = new ArrayList<Vpx.Table>();
        final List<Vpx.Table> shown = new ArrayList<Vpx.Table>();
        final LruCache<String, Bitmap> art = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
            @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
        };
        final Set<String> loading = new HashSet<String>();
        final Set<String> noArt = new HashSet<String>();
        volatile Set<String> romSet = new HashSet<String>();
        boolean romCheckDone;
        String query = "", filter = Vpx.prefs(HomeActivity.this).getString("filter", "All");
        int sort = Vpx.prefs(HomeActivity.this).getInt("sort", 0);
        Adapter adapter;
        LinearLayout chips;
        TextView count, sortBtn;
        GridView grid;
        LinearLayout empty, inbox;
        static final int SORT_N = 5;
        final String[] sortNames = {"A–Z", "Recently played", "Most played", "Year", "Manufacturer"};

        View build() {
            LinearLayout col = new LinearLayout(HomeActivity.this);
            col.setOrientation(LinearLayout.VERTICAL);
            int p = px(HomeActivity.this, 16);
            col.setPadding(p, p, p, 0);

            LinearLayout head = new LinearLayout(HomeActivity.this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(title(HomeActivity.this, "Tables"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            count = text(HomeActivity.this, "", 14, MUTE, false);
            head.addView(count);
            col.addView(head);
            inbox = new LinearLayout(HomeActivity.this);
            inbox.setOrientation(LinearLayout.VERTICAL);
            col.addView(inbox, fullWidth(HomeActivity.this, 8));

            LinearLayout bar = new LinearLayout(HomeActivity.this);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            final EditText search = new EditText(HomeActivity.this);
            search.setHint("Search tables, makers, years, ROMs");
            search.setHintTextColor(FAINT);
            search.setTextColor(INK);
            search.setTextSize(16);
            search.setSingleLine(true);
            search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            search.setBackground(round(SURFACE, EDGE, px(HomeActivity.this, 12), px(HomeActivity.this, 1)));
            search.setPadding(px(HomeActivity.this, 14), 0, px(HomeActivity.this, 14), 0);
            search.setMinHeight(px(HomeActivity.this, 48));
            search.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                public void onTextChanged(CharSequence s, int a, int b, int c) {}
                public void afterTextChanged(Editable e) { query = e.toString().trim().toLowerCase(Locale.US); apply(); }
            });
            bar.addView(search, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            sortBtn = Ui.button(HomeActivity.this, sortNames[sort], false, new Runnable() { public void run() {
                sort = (sort + 1) % SORT_N;
                Vpx.prefs(HomeActivity.this).edit().putInt("sort", sort).apply();
                sortBtn.setText(sortNames[sort]);
                apply();
            } });
            sortBtn.setContentDescription("Sort order");
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.leftMargin = px(HomeActivity.this, 8);
            bar.addView(sortBtn, slp);
            TextView addBtn = Ui.button(HomeActivity.this, "+ Add", true, new Runnable() { public void run() { pickTableFile(); } });
            addBtn.setContentDescription("Add a table from this device");
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.leftMargin = px(HomeActivity.this, 8);
            bar.addView(addBtn, alp);
            col.addView(bar, fullWidth(HomeActivity.this, 10));

            HorizontalScrollView hs = new HorizontalScrollView(HomeActivity.this);
            hs.setHorizontalScrollBarEnabled(false);
            chips = new LinearLayout(HomeActivity.this);
            hs.addView(chips);
            col.addView(hs, fullWidth(HomeActivity.this, 10));

            FrameLayout gridHolder = new FrameLayout(HomeActivity.this);
            grid = new GridView(HomeActivity.this);
            grid.setColumnWidth(px(HomeActivity.this, 158));
            grid.setNumColumns(GridView.AUTO_FIT);
            grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
            grid.setHorizontalSpacing(px(HomeActivity.this, 10));
            grid.setVerticalSpacing(px(HomeActivity.this, 10));
            grid.setPadding(0, px(HomeActivity.this, 12), 0, px(HomeActivity.this, 16));
            grid.setClipToPadding(false);
            // controller: the grid moves a ring over one table at a time (never around the whole list)
            grid.setSelector(Pad.selectorRing(HomeActivity.this, grid));
            grid.setOnFocusChangeListener(new View.OnFocusChangeListener() { public void onFocusChange(View v, boolean f) { v.invalidate(); } });
            grid.setDrawSelectorOnTop(true);
            adapter = new Adapter();
            grid.setAdapter(adapter);
            gridHolder.addView(grid);
            empty = new LinearLayout(HomeActivity.this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setVisibility(View.GONE);
            gridHolder.addView(empty);
            col.addView(gridHolder, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

            load();
            return col;
        }

        void load() {
            io.execute(new Runnable() { public void run() {
                installDemoTable();
                // files dropped loose into the VPX Plus folder are put in place first
                final String sorted = Inbox.sortLibraryFolder(HomeActivity.this);
                if (sorted != null) ui.post(new Runnable() { public void run() { toast(HomeActivity.this, sorted); } });
                final List<Vpx.Table> list = Vpx.listTables(HomeActivity.this);
                Set<String> rs = new HashSet<String>();
                for (String r : DmdColors.installedRoms(HomeActivity.this)) rs.add(r.toLowerCase(Locale.US));
                romSet = rs;
                for (Vpx.Table t : list) Meta.info(HomeActivity.this, t.base); // warm cache off the main thread
                final List<File> fresh = Inbox.pending(HomeActivity.this);
                ui.post(new Runnable() { public void run() {
                    showInbox(fresh);
                    all.clear(); all.addAll(list);
                    buildChips();
                    apply();
                    scanRoms();
                } });
            } });
        }

        /** "New downloads found" banner: one tap puts every part where it belongs. */
        void showInbox(final List<File> fresh) {
            inbox.removeAllViews();
            if (fresh.isEmpty()) { inbox.setVisibility(View.GONE); return; }
            inbox.setVisibility(View.VISIBLE);
            LinearLayout c = card(HomeActivity.this);
            c.setBackground(round(0x33FF7A3D, ACCENT, px(HomeActivity.this, 14), px(HomeActivity.this, 1)));
            int n = fresh.size();
            c.addView(text(HomeActivity.this, n == 1 ? "New download found" : n + " new downloads found", 16, INK, true));
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < Math.min(3, n); i++) names.append(i > 0 ? ", " : "").append(fresh.get(i).getName());
            if (n > 3) names.append(" and ").append(n - 3).append(" more");
            c.addView(text(HomeActivity.this, names.toString(), 13, MUTE, false));
            c.addView(text(HomeActivity.this, "Tables, ROMs, backglasses and color files are unpacked and put in the right folders for you.", 13, MUTE, false));
            LinearLayout btns = new LinearLayout(HomeActivity.this);
            btns.setGravity(Gravity.END);
            btns.addView(Ui.button(HomeActivity.this, "Not now", false, new Runnable() { public void run() {
                Inbox.dismiss(HomeActivity.this, fresh); showInbox(new ArrayList<File>());
            } }));
            TextView add = Ui.button(HomeActivity.this, "Add to library", true, new Runnable() { public void run() {
                inbox.removeAllViews();
                inbox.addView(text(HomeActivity.this, "Adding…", 15, MUTE, false));
                io.execute(new Runnable() { public void run() {
                    final String msg = Inbox.run(HomeActivity.this, fresh);
                    ui.post(new Runnable() { public void run() { toast(HomeActivity.this, msg); load(); } });
                } });
            } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = px(HomeActivity.this, 8);
            btns.addView(add, lp);
            c.addView(btns, fullWidth(HomeActivity.this, 10));
            inbox.addView(c);
        }

        /** Background ROM detection so missing-ROM badges appear without opening each table. */
        void scanRoms() {
            final List<Vpx.Table> todo = new ArrayList<Vpx.Table>();
            for (Vpx.Table t : all) if (Meta.cachedRoms(HomeActivity.this, t.vpx) == null) todo.add(t);
            io.execute(new Runnable() { public void run() {
                boolean newMissing = false;
                for (Vpx.Table t : todo) {
                    if (isFinishing()) return;
                    Meta.scanRom(HomeActivity.this, t.vpx);
                    List<String> rs = Meta.scanRoms(HomeActivity.this, t.vpx);
                    if (rs != null) for (String r : rs) if (Vpx.romZip(HomeActivity.this, r) == null) newMissing = true;
                    ui.post(new Runnable() { public void run() { adapter.notifyDataSetChanged(); } });
                }
                // any table missing any ROM (newly added ones included): get them all from the player's sources
                boolean anyMissing = newMissing;
                if (!anyMissing && !romCheckDone) for (Vpx.Table t : all) if (needsRom(t)) { anyMissing = true; break; }
                romCheckDone = true;
                if (anyMissing && RomFetch.enabled(HomeActivity.this))
                    RomFetch.fetchMissingForLibrary(HomeActivity.this, new RomFetch.Done() { public void done(boolean ok, String m) {
                        if (isFinishing()) return;
                        if (m != null) toast(HomeActivity.this, m);
                        load();
                    } });
            } });
        }

        void buildChips() {
            chips.removeAllViews();
            Set<String> eras = new LinkedHashSet<String>();
            for (Vpx.Table t : all) eras.add(Meta.info(HomeActivity.this, t.base).era());
            List<String> opts = new ArrayList<String>();
            opts.add("All"); opts.add("Favorites"); opts.add("Recent"); opts.add("Needs ROM");
            for (String e : new String[]{"EM", "Solid state", "DMD", "Modern", "Original", "Other"}) if (eras.contains(e)) opts.add(e);
            if (!opts.contains(filter)) filter = "All";
            for (final String o : opts) {
                TextView c = chip(HomeActivity.this, o, o.equals(filter), new Runnable() { public void run() {
                    filter = o;
                    Vpx.prefs(HomeActivity.this).edit().putString("filter", o).apply();
                    buildChips();
                    apply();
                } });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.rightMargin = px(HomeActivity.this, 8);
                chips.addView(c, lp);
            }
            Pad.prepare(chips); // the same controller ring as everywhere else
        }

        boolean needsRom(Vpx.Table t) {
            // every ROM the table names (some need two or more), not only the first
            List<String> roms = Meta.cachedRoms(HomeActivity.this, t.vpx);
            if (roms == null) {
                String rom = Meta.cachedRom(HomeActivity.this, t.vpx);
                return rom != null && rom.length() > 0 && !romSet.contains(rom.toLowerCase(Locale.US));
            }
            for (String r : roms) if (r.length() > 0 && !romSet.contains(r.toLowerCase(Locale.US))) return true;
            return false;
        }

        void apply() {
            final Set<String> favs = Vpx.favorites(HomeActivity.this);
            shown.clear();
            for (Vpx.Table t : all) {
                Meta.Info i = Meta.info(HomeActivity.this, t.base);
                if (filter.equals("Favorites") && !favs.contains(t.base)) continue;
                if (filter.equals("Recent") && Vpx.lastPlayed(HomeActivity.this, t.base) == 0) continue;
                if (filter.equals("Needs ROM") && !needsRom(t)) continue;
                if (!filter.equals("All") && !filter.equals("Favorites") && !filter.equals("Recent") && !filter.equals("Needs ROM") && !i.era().equals(filter)) continue;
                if (query.length() > 0) {
                    String rom = Meta.cachedRom(HomeActivity.this, t.vpx);
                    String hay = (t.base + " " + i.name + " " + i.manufacturer + " " + i.year + " " + (rom == null ? "" : rom)).toLowerCase(Locale.US);
                    boolean ok = true;
                    for (String w : query.split("\\s+")) if (!hay.contains(w)) { ok = false; break; }
                    if (!ok) continue;
                }
                shown.add(t);
            }
            Collections.sort(shown, new Comparator<Vpx.Table>() {
                public int compare(Vpx.Table a, Vpx.Table b) {
                    Meta.Info ia = Meta.info(HomeActivity.this, a.base), ib = Meta.info(HomeActivity.this, b.base);
                    int r = 0;
                    switch (sort) {
                        case 1: r = Long.compare(Vpx.lastPlayed(HomeActivity.this, b.base), Vpx.lastPlayed(HomeActivity.this, a.base)); break;
                        case 2: r = Integer.compare(Vpx.plays(HomeActivity.this, b.base), Vpx.plays(HomeActivity.this, a.base)); break;
                        case 3: r = Integer.compare(ia.year == 0 ? 9999 : ia.year, ib.year == 0 ? 9999 : ib.year); break;
                        case 4: r = ia.manufacturer.compareToIgnoreCase(ib.manufacturer); break;
                    }
                    if (r == 0 && favs.contains(a.base) != favs.contains(b.base)) r = favs.contains(a.base) ? -1 : 1;
                    return r != 0 ? r : ia.name.compareToIgnoreCase(ib.name);
                }
            });
            count.setText(shown.size() == all.size() ? all.size() + (all.size() == 1 ? " table" : " tables") : shown.size() + " of " + all.size());
            adapter.notifyDataSetChanged();
            empty.removeAllViews();
            if (all.isEmpty()) {
                empty.setVisibility(View.VISIBLE);
                LinearLayout c = card(HomeActivity.this);
                c.setPadding(px(HomeActivity.this, 16), px(HomeActivity.this, 14), px(HomeActivity.this, 16), px(HomeActivity.this, 16));
                c.addView(text(HomeActivity.this, "No tables yet", 18, INK, true));
                File td = Vpx.tablesDir(HomeActivity.this);
                c.addView(text(HomeActivity.this, "Find a table, download it (and its ROM), then come back here: VPX Plus puts everything in the right place.", 14, MUTE, false));
                c.addView(Ui.button(HomeActivity.this, "Find tables", true, new Runnable() { public void run() { show(1); } }), fullWidth(HomeActivity.this, 12));
                c.addView(Ui.button(HomeActivity.this, "Add a table from this device", false, new Runnable() { public void run() { pickTableFile(); } }), fullWidth(HomeActivity.this, 8));
                c.addView(Ui.button(HomeActivity.this, "Send from a computer", false, new Runnable() { public void run() { show(3); } }), fullWidth(HomeActivity.this, 8));
                empty.addView(c, fullWidth(HomeActivity.this, 16));
            } else if (shown.isEmpty()) {
                empty.setVisibility(View.VISIBLE);
                empty.addView(text(HomeActivity.this, "Nothing matches. Try another filter or search.", 15, MUTE, false), fullWidth(HomeActivity.this, 24));
            } else empty.setVisibility(View.GONE);
        }

        void loadArt(final String base, final int w) {
            if (loading.contains(base) || noArt.contains(base)) return;
            loading.add(base);
            io.execute(new Runnable() { public void run() {
                final Bitmap bm = Meta.loadArt(HomeActivity.this, base, w);
                ui.post(new Runnable() { public void run() {
                    loading.remove(base);
                    if (bm != null) art.put(base, bm); else noArt.add(base);
                    adapter.notifyDataSetChanged();
                } });
            } });
        }

        final class Adapter extends BaseAdapter {
            public int getCount() { return shown.size(); }
            public Object getItem(int i) { return shown.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int pos, View convert, ViewGroup parent) {
                Cell cell = convert instanceof Cell ? (Cell) convert : new Cell();
                cell.bind(shown.get(pos), grid.getColumnWidth());
                return cell;
            }
        }

        final class Cell extends LinearLayout {
            final ImageView img;
            final TextView initials, name, sub, badge, star;
            Vpx.Table t;

            Cell() {
                super(HomeActivity.this);
                setOrientation(VERTICAL);
                setBackground(round(SURFACE, EDGE, px(HomeActivity.this, 14), px(HomeActivity.this, 1)));
                setFocusable(false); // the grid moves its ring over the cells
                setPadding(px(HomeActivity.this, 6), px(HomeActivity.this, 6), px(HomeActivity.this, 6), px(HomeActivity.this, 10));
                FrameLayout pic = new FrameLayout(HomeActivity.this);
                img = new ImageView(HomeActivity.this);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                img.setClipToOutline(true);
                pic.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                initials = text(HomeActivity.this, "", 30, Color.WHITE, true);
                initials.setGravity(Gravity.CENTER);
                pic.addView(initials, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                badge = text(HomeActivity.this, "Needs ROM", 11, Color.WHITE, true);
                badge.setPadding(px(HomeActivity.this, 8), px(HomeActivity.this, 3), px(HomeActivity.this, 8), px(HomeActivity.this, 3));
                badge.setBackground(round(0xE0B3261E, 0, px(HomeActivity.this, 8), 0));
                FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
                blp.setMargins(px(HomeActivity.this, 6), 0, 0, px(HomeActivity.this, 6));
                pic.addView(badge, blp);
                star = text(HomeActivity.this, "★", 20, CHANGED, true);
                star.setShadowLayer(6, 0, 0, Color.BLACK);
                FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
                slp.setMargins(0, px(HomeActivity.this, 4), px(HomeActivity.this, 8), 0);
                pic.addView(star, slp);
                addView(pic, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(HomeActivity.this, 110)));
                name = text(HomeActivity.this, "", 15, INK, true);
                name.setMaxLines(2);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                name.setPadding(px(HomeActivity.this, 4), px(HomeActivity.this, 8), px(HomeActivity.this, 4), 0);
                addView(name);
                sub = text(HomeActivity.this, "", 13, MUTE, false);
                sub.setSingleLine(true);
                sub.setPadding(px(HomeActivity.this, 4), 0, px(HomeActivity.this, 4), 0);
                addView(sub);
                setLayoutParams(new AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                setOnClickListener(new OnClickListener() { public void onClick(View v) {
                    startActivity(new Intent(HomeActivity.this, TableActivity.class).putExtra("base", t.base));
                } });
                setOnLongClickListener(new OnLongClickListener() { public boolean onLongClick(View v) {
                    TableActions.show(HomeActivity.this, t, new Runnable() { public void run() { load(); } });
                    return true;
                } });
            }

            void bind(Vpx.Table table, int colW) {
                t = table;
                Meta.Info i = Meta.info(HomeActivity.this, t.base);
                name.setText(i.name);
                String s = i.subtitle();
                int plays = Vpx.plays(HomeActivity.this, t.base);
                if (plays > 0) s += (s.length() > 0 ? " · " : "") + plays + (plays == 1 ? " play" : " plays");
                sub.setText(s.length() > 0 ? s : i.era());
                star.setVisibility(Vpx.favorites(HomeActivity.this).contains(t.base) ? VISIBLE : GONE);
                badge.setVisibility(needsRom(t) ? VISIBLE : GONE);
                setContentDescription(i.name + ", " + s);
                Bitmap bm = art.get(t.base);
                if (bm != null) {
                    img.setImageBitmap(bm);
                    img.setBackground(null);
                    initials.setText("");
                } else {
                    img.setImageDrawable(null);
                    img.setBackground(fallback(i));
                    initials.setText(initialsOf(i.name));
                    loadArt(t.base, Math.max(320, colW));
                }
            }
        }
    }

    static String initialsOf(String name) {
        StringBuilder sb = new StringBuilder();
        for (String w : name.split("[\\s\\-:]+")) {
            if (w.length() == 0 || w.equalsIgnoreCase("the") || w.equalsIgnoreCase("of")) continue;
            sb.append(Character.toUpperCase(w.charAt(0)));
            if (sb.length() == 3) break;
        }
        return sb.toString();
    }

    /** Generated cover: a gradient from the era's colours, so the grid looks finished without artwork. */
    GradientDrawable fallback(Meta.Info i) {
        int h = Math.abs((i.name + i.manufacturer).hashCode());
        float hue = (h % 360);
        String era = i.era();
        if (era.equals("EM")) hue = 35 + h % 20;
        else if (era.equals("DMD")) hue = 12 + h % 18;
        int a = Color.HSVToColor(new float[]{hue, 0.75f, 0.55f});
        int b = Color.HSVToColor(new float[]{(hue + 40) % 360, 0.85f, 0.18f});
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{a, b});
        g.setCornerRadius(px(this, 10));
        return g;
    }
}
