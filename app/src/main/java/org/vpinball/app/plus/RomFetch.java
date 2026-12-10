package org.vpinball.app.plus;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Automatic ROM downloads from an address the player sets up themselves.
 *
 * VPX Plus ships with no ROM source: the player enters a URL template with {romname} (e.g.
 * https://example.com/roms/{romname}.zip), turns it on, and accepts that ROMs must come from a legal source. When a
 * table needs a ROM that isn't installed, {romname} is replaced by the ROM the table asks for, the zip is downloaded,
 * checked (a real zip, every file intact, matching that ROM when PinMAME's list knows it) and only then put in the
 * ROMs folder. An existing ROM is never replaced without asking.
 */
public final class RomFetch {
    private RomFetch() {}

    public interface Progress {
        /** pct is 0..100, or -1 when the size is unknown. Called on the main thread. */
        void progress(String rom, int pct);
    }

    public interface Done {
        /** ok: the ROM is installed. Called on the main thread. */
        void done(boolean ok, String message);
    }

    static SharedPreferences prefs(Context c) { return Vpx.prefs(c); }

    public static boolean enabled(Context c) { return prefs(c).getBoolean("romDlOn", false) && accepted(c) && template(c).length() > 0; }
    public static boolean accepted(Context c) { return prefs(c).getBoolean("romDlAccepted", false); }
    public static String template(Context c) { return prefs(c).getString("romDlUrl", ""); }

    public static void setEnabled(Context c, boolean on) { prefs(c).edit().putBoolean("romDlOn", on).apply(); }
    public static void setAccepted(Context c) { prefs(c).edit().putBoolean("romDlAccepted", true).apply(); }

    /** Saves the template after checking it. Returns null when saved, else what is wrong with it. */
    public static String saveTemplate(Context c, String t) {
        t = t == null ? "" : t.trim();
        if (t.length() > 0) {
            String err = checkTemplate(t);
            if (err != null) return err;
        }
        prefs(c).edit().putString("romDlUrl", t).apply();
        return null;
    }

    static String checkTemplate(String t) {
        if (!t.contains("{romname}")) return "The address needs {romname} where the ROM's name goes.";
        String u = build(t, "example_rom");
        if (u == null) return "That isn't a valid web address.";
        if (!u.toLowerCase(Locale.US).startsWith("https://")) return "Use an https:// address.";
        return null;
    }

    /** The download address for a ROM, or null when the result isn't a valid https URL. */
    public static String build(String template, String rom) {
        try {
            String enc = URLEncoder.encode(rom, "UTF-8").replace("+", "%20");
            String u = template.trim().replace("{romname}", enc);
            URI uri = new URI(u);
            if (uri.getScheme() == null || uri.getHost() == null) return null;
            if (!"https".equalsIgnoreCase(uri.getScheme())) return null;
            return uri.toString();
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ status log
    static void log(Context c, String rom, boolean ok, String msg) {
        try {
            JSONArray a = new JSONArray(prefs(c).getString("romLog", "[]"));
            JSONArray b = new JSONArray();
            b.put(new JSONObject().put("at", System.currentTimeMillis()).put("rom", rom).put("ok", ok).put("msg", msg));
            for (int i = 0; i < Math.min(29, a.length()); i++) b.put(a.get(i));
            prefs(c).edit().putString("romLog", b.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** Recent downloads and imports, newest first, as lines. */
    public static String logText(Context c) {
        StringBuilder sb = new StringBuilder();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("romLog", "[]"));
            java.text.DateFormat df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                sb.append(o.optBoolean("ok") ? "✓ " : "✗ ").append(o.optString("rom")).append("  ·  ")
                        .append(df.format(new java.util.Date(o.optLong("at")))).append('\n').append(o.optString("msg")).append("\n\n");
            }
        } catch (Exception ignored) {}
        return sb.length() == 0 ? "Nothing yet." : sb.toString().trim();
    }

    // ------------------------------------------------------------------ downloading
    private static final Set<String> inFlight = new HashSet<String>();
    private static final Handler ui = new Handler(Looper.getMainLooper());

    /**
     * Gets a missing ROM (and its parent ROM when it needs one) from the player's source. Runs in the background;
     * done is told the outcome. A ROM that is already there, or already downloading, isn't fetched again.
     */
    public static void fetch(final Context c, final String rom, final Progress progress, final Done done) {
        final String r = rom.toLowerCase(Locale.US);
        synchronized (inFlight) {
            if (inFlight.contains(r)) { post(done, false, rom + " is already downloading."); return; }
            inFlight.add(r);
        }
        new Thread(new Runnable() { public void run() {
            String msg;
            boolean ok;
            try {
                if (Vpx.romZip(c, rom) != null) { ok = true; msg = rom + ".zip is already installed."; }
                else {
                    String err = downloadAndInstall(c, rom, progress, true);
                    ok = err == null;
                    msg = ok ? "Downloaded and installed " + rom + ".zip." : err;
                    if (ok) {
                        // a clone set may also need its parent set
                        RomCheck.Result res = RomCheck.check(c, rom);
                        if (res.status == RomCheck.PARENT_MISSING) {
                            String perr = downloadAndInstall(c, res.parent, progress, true);
                            if (perr != null) { ok = false; msg = rom + " was installed, but it also needs " + res.parent + ".zip: " + perr; }
                            else msg += " Also installed " + res.parent + ".zip, which it needs.";
                        }
                    }
                }
            } catch (Exception e) {
                ok = false;
                msg = "Couldn't get " + rom + ": " + e.getMessage();
            } finally {
                synchronized (inFlight) { inFlight.remove(r); }
            }
            log(c, rom, ok, msg);
            post(done, ok, msg);
        } }, "RomFetch").start();
    }

    static void post(final Done d, final boolean ok, final String m) {
        if (d != null) ui.post(new Runnable() { public void run() { d.done(ok, m); } });
    }

    /** Downloads one ROM zip, checks it and installs it. Returns null when installed, else the reason. */
    static String downloadAndInstall(Context c, String rom, final Progress progress, boolean install) throws Exception {
        File tmp = new File(c.getCacheDir(), "rom-" + rom.toLowerCase(Locale.US) + ".part");
        try {
            String err = download(c, rom, tmp, progress);
            if (err != null) return err;
            String bad = validate(c, rom, tmp);
            if (bad != null) return bad;
            if (!install) return null;
            File romsDir = Inbox.dest(c).roms;
            if (!romsDir.isDirectory() && !romsDir.mkdirs()) return "Can't create the ROMs folder.";
            File dst = Vpx.childCI(romsDir, rom + ".zip");
            if (dst != null && dst.isFile() && RomCheck.crcs(dst, false) != null) return null; // a valid one appeared meanwhile: keep it
            if (dst == null) dst = new File(romsDir, rom + ".zip");
            Importer.copy(new java.io.FileInputStream(tmp), dst);
            return null;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /** Fetches the zip for a ROM to a file. Returns null when done, else the reason. */
    static String download(Context c, final String rom, File to, final Progress progress) {
        String url = build(template(c), rom);
        if (url == null) return "The ROM download address isn't valid. Check it in Settings ▸ ROM management.";
        HttpURLConnection h = null;
        try {
            URL u = new URL(url);
            int redirects = 0;
            while (true) {
                h = (HttpURLConnection) u.openConnection();
                h.setConnectTimeout(15000);
                h.setReadTimeout(30000);
                h.setInstanceFollowRedirects(false);
                h.setRequestProperty("User-Agent", "VPX-Plus");
                int code = h.getResponseCode();
                if (code >= 300 && code < 400 && h.getHeaderField("Location") != null && redirects++ < 5) {
                    URL next = new URL(u, h.getHeaderField("Location"));
                    if (!"https".equalsIgnoreCase(next.getProtocol())) return "The source redirected to a non-secure (http) address.";
                    u = next;
                    h.disconnect();
                    continue;
                }
                if (code == 404) return "The source has no file for " + rom + " (not found).";
                if (code >= 400) return "The source answered with an error (HTTP " + code + ").";
                break;
            }
            String type = h.getContentType() == null ? "" : h.getContentType().toLowerCase(Locale.US);
            if (type.startsWith("text/html")) return "The address gives a web page, not a zip file. It must point straight at the .zip.";
            final long total = h.getContentLengthLong();
            if (total > 200L * 1024 * 1024) return "That file is far too big for a ROM.";
            InputStream in = h.getInputStream();
            OutputStream out = new FileOutputStream(to);
            byte[] b = new byte[1 << 16];
            long got = 0;
            int n, lastPct = -2;
            while ((n = in.read(b)) > 0) {
                out.write(b, 0, n);
                got += n;
                if (got > 200L * 1024 * 1024) { out.close(); in.close(); return "That file is far too big for a ROM."; }
                final int pct = total > 0 ? (int) (got * 100 / total) : -1;
                if (progress != null && pct != lastPct) {
                    lastPct = pct;
                    ui.post(new Runnable() { public void run() { progress.progress(rom, pct); } });
                }
            }
            out.close();
            in.close();
            if (total > 0 && got != total) return "The download was cut off. Try again.";
            return null;
        } catch (java.net.SocketTimeoutException e) {
            return "The source took too long to answer.";
        } catch (java.net.UnknownHostException e) {
            return "Can't reach the source (no internet, or the address is wrong).";
        } catch (Exception e) {
            return "The download failed: " + e.getMessage();
        } finally {
            if (h != null) h.disconnect();
        }
    }

    /** Checks a downloaded zip before it is installed. Returns null when good, else the reason. */
    static String validate(Context c, String rom, File f) {
        Set<Long> have = RomCheck.crcs(f, true);
        if (have == null || have.isEmpty()) return "The downloaded file isn't a working zip (damaged, incomplete or not a zip).";
        if (RomCheck.known(c, rom)) {
            String id = RomCheck.identify(c, have, rom);
            if (id == null || !id.equalsIgnoreCase(rom)) return "The downloaded zip doesn't contain the " + rom + " ROM (its files don't match). It wasn't installed.";
        }
        return null;
    }

    /** Settings ▸ Test: downloads and checks a ROM without installing it. Done gets the outcome. */
    public static void test(final Context c, final String rom, final Done done) {
        new Thread(new Runnable() { public void run() {
            String msg;
            boolean ok;
            try {
                String url = build(template(c), rom);
                String err = url == null ? "The address isn't valid." : downloadAndInstall(c, rom, null, false);
                ok = err == null;
                msg = ok ? "Works: " + url + " gave a valid " + rom + " zip." : (url != null ? url + "\n\n" : "") + err;
            } catch (Exception e) { ok = false; msg = e.getMessage(); }
            log(c, rom, ok, "Test: " + msg);
            post(done, ok, msg);
        } }, "RomTest").start();
    }
}
