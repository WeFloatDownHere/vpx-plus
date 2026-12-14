package org.vpinball.app.plus;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * First use of a ROM, before its table starts: the ROM runs on its own for a few seconds (no table, no input), so the
 * machine initialises its own memory and PinMAME saves a valid .nv. VPX Plus then sets, inside that file, the
 * machine's volume to 25 and Free Play on (where the open pinmame-nvram-maps data describes them and the checksums
 * that guard them, ODbL v1.0), so the table starts straight into attract mode at a good volume. No buttons are pressed.
 *
 * Safety: before changing anything, the checksums in the fresh file are recomputed with the map's rules; if they
 * don't match what the machine wrote, the file is left exactly as the machine made it.
 */
public final class MachineSetup {
    private MachineSetup() {}

    public static final int TARGET_VOLUME = 25;

    private static JSONObject data;

    static synchronized JSONObject data(Context c) {
        if (data != null) return data;
        try { data = new JSONObject(new String(RomCheck.readAll(c.getAssets().open("nv_setup.json")), "UTF-8")); }
        catch (Exception e) { data = new JSONObject(); }
        return data;
    }

    static File nvDir(Context c) {
        File pm = Vpx.activePinmame(c);
        return pm == null ? null : new File(pm, "nvram");
    }

    /** True when this ROM has never run here (no machine memory yet) and its ROM is installed. */
    public static boolean needed(Context c, String rom) {
        return rom != null && rom.length() > 0 && !Vpx.hasNvram(c, rom) && Vpx.romZip(c, rom) != null;
    }

    /** Set by run(): a ROM whose setup couldn't finish (no machine memory was written). */
    public static volatile boolean lastRunFailed;

    /**
     * Runs the setup for each ROM that needs it. Call off the main thread. Returns a short log.
     * 1. The ROM boots out of sight (on Williams WPC machines its "factory settings restored" message is acknowledged
     *    with the coin door Cancel button, as an operator would), and PinMAME saves its memory.
     * 2. Volume 25 and Free Play are written into that memory where the map's checksums check out.
     * 3. The ROM boots out of sight once more with the change; if the machine didn't keep it (it treated the memory as
     *    damaged and reset itself), the untouched memory from step 1 is put back and that ROM is never changed again.
     */
    public static String run(Context c, List<String> roms) {
        StringBuilder log = new StringBuilder();
        lastRunFailed = false;
        File pm = Vpx.activePinmame(c);
        if (pm == null || roms == null) return "";
        for (String rom : roms) {
            if (!needed(c, rom)) continue;
            int st = prepare(pm, rom, 6000);
            log.append(rom).append(": run ").append(st);
            File nvf = Vpx.childCI(nvDir(c), rom + ".nv");
            if (st != 0 || nvf == null) { lastRunFailed = true; log.append(", no memory written\n"); continue; }
            if (Vpx.prefs(c).getBoolean("nvNoPatch:" + rom, false)) { log.append(", left as the machine made it\n"); continue; }
            byte[] clean;
            try { clean = RomCheck.readAll(new java.io.FileInputStream(nvf)); } catch (Exception e) { log.append('\n'); continue; }
            String res = patch(c, rom);
            log.append(", ").append(res);
            if (res.startsWith("set")) {
                // check the machine keeps the change
                int st2 = prepare(pm, rom, 4000);
                String kept = st2 == 0 ? verify(c, rom) : "not checked";
                log.append(", check ").append(kept);
                if (!"kept".equals(kept)) {
                    writeFile(nvf, clean);
                    Vpx.prefs(c).edit().putBoolean("nvNoPatch:" + rom, true).apply();
                    log.append(", put back as the machine made it");
                }
            }
            log.append('\n');
        }
        return log.toString();
    }

    static int prepare(File pm, String rom, int ms) {
        try { return org.vpinball.app.jni.VPlusJNI.PrepareMachine(rom, pm.getAbsolutePath() + "/", ms); }
        catch (Throwable t) { return -99; }
    }

    static void writeFile(File f, byte[] b) {
        try {
            File tmp = new File(f.getPath() + ".part");
            FileOutputStream o = new FileOutputStream(tmp);
            o.write(b);
            o.close();
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
        } catch (Exception ignored) {}
    }

    /** After a second boot: are the volume / Free Play values still what was written? "kept", or what differs. */
    static String verify(Context c, String rom) {
        try {
            JSONObject d = data(c);
            JSONObject m = d.optJSONArray("maps").optJSONObject(d.optJSONObject("roms").optInt(rom));
            JSONObject plat = d.optJSONObject("platforms").optJSONObject(m.optString("p"));
            File nvf = Vpx.childCI(nvDir(c), rom + ".nv");
            if (nvf == null) return "no memory";
            Mem mem = new Mem(plat, RomCheck.readAll(new java.io.FileInputStream(nvf)));
            JSONObject vol = m.optJSONObject("vol");
            if (vol != null) {
                int v = Math.max(vol.optInt("min"), Math.min(vol.optInt("max"), TARGET_VOLUME));
                if (mem.readInt(vol.optInt("s"), vol.optInt("l", 1)) != v) return "volume reset";
            }
            JSONObject free = m.optJSONObject("free");
            if (free != null && mem.readInt(free.optInt("s"), free.optInt("l", 1)) != free.optInt("v")) return "free play reset";
            return "kept";
        } catch (Exception e) { return "error"; }
    }

    /** Deletes a ROM's machine memory so the setup runs again next time (Reset this machine). */
    public static boolean reset(Context c, String rom) {
        boolean any = false;
        Vpx.prefs(c).edit().remove("nvNoPatch:" + rom).apply();
        for (File pm : Vpx.pinmameDirs(c)) {
            File nv = Vpx.childCI(Vpx.childCI(pm, "nvram"), rom + ".nv");
            if (nv != null && nv.delete()) any = true;
        }
        return any;
    }

    // ------------------------------------------------------------------ changing the .nv
    /** Sets volume / Free Play in a ROM's .nv when that can be done safely. Returns what was done. */
    static String patch(Context c, String rom) {
        try {
            JSONObject d = data(c);
            JSONObject roms = d.optJSONObject("roms");
            if (roms == null || !roms.has(rom)) return "no map";
            JSONObject m = d.optJSONArray("maps").optJSONObject(roms.optInt(rom));
            JSONObject plat = d.optJSONObject("platforms").optJSONObject(m.optString("p"));
            File nvf = Vpx.childCI(nvDir(c), rom + ".nv");
            if (nvf == null) return "no nv written";
            byte[] nv = RomCheck.readAll(new java.io.FileInputStream(nvf));
            Mem mem = new Mem(plat, nv);
            JSONArray sums = m.optJSONArray("sum");
            // the map's checksum rules must agree with what the machine itself wrote
            for (int i = 0; i < sums.length(); i++) if (!mem.checksumOk(sums.optJSONObject(i))) return "checksum rule doesn't match: left as is";
            List<String> done = new ArrayList<String>();
            JSONObject vol = m.optJSONObject("vol");
            if (vol != null) {
                int v = Math.max(vol.optInt("min"), Math.min(vol.optInt("max"), TARGET_VOLUME));
                if (mem.writeInt(vol.optInt("s"), vol.optInt("l", 1), v, m.optJSONArray("mir"))) done.add("volume " + v);
            }
            JSONObject free = m.optJSONObject("free");
            if (free != null && mem.writeInt(free.optInt("s"), free.optInt("l", 1), free.optInt("v"), m.optJSONArray("mir"))) done.add("free play");
            if (done.isEmpty()) return "nothing to set";
            for (int i = 0; i < sums.length(); i++) mem.fixChecksum(sums.optJSONObject(i));
            File tmp = new File(nvf.getPath() + ".part");
            FileOutputStream o = new FileOutputStream(tmp);
            o.write(mem.nv);
            o.close();
            if (!tmp.renameTo(nvf)) { nvf.delete(); tmp.renameTo(nvf); }
            return "set " + done;
        } catch (Exception e) {
            return "error " + e.getMessage();
        }
    }

    /** The machine's memory as stored in the .nv (CPU addresses mapped to file positions). */
    static final class Mem {
        final int[][] regions; // address, size, nibble (0 both), file offset
        final boolean little;
        final byte[] nv;

        Mem(JSONObject plat, byte[] nv) {
            this.nv = nv;
            little = "little".equals(plat.optString("e"));
            JSONArray r = plat.optJSONArray("r");
            regions = new int[r.length()][];
            int off = 0;
            for (int i = 0; i < r.length(); i++) {
                JSONArray a = r.optJSONArray(i);
                regions[i] = new int[]{a.optInt(0), a.optInt(1), "both".equals(a.optString(2)) ? 0 : 1, off};
                off += a.optInt(1);
            }
        }

        int pos(int addr) {
            for (int[] r : regions) if (addr >= r[0] && addr < r[0] + r[1]) return r[2] == 0 ? r[3] + addr - r[0] : -1;
            return -1;
        }

        int get(int addr) { int p = pos(addr); return p < 0 || p >= nv.length ? -1 : nv[p] & 0xFF; }

        boolean set(int addr, int v) { int p = pos(addr); if (p < 0 || p >= nv.length) return false; nv[p] = (byte) v; return true; }

        long readInt(int start, int len) {
            long v = 0;
            for (int i = 0; i < len; i++) {
                int b = get(start + i);
                if (b < 0) return -1;
                int shift = little ? 8 * i : 8 * (len - 1 - i);
                v |= ((long) b) << shift;
            }
            return v;
        }

        boolean writeInt(int start, int len, int value, JSONArray mirrors) {
            for (int i = 0; i < len; i++) if (pos(start + i) < 0) return false;
            for (int i = 0; i < len; i++) {
                int shift = little ? 8 * i : 8 * (len - 1 - i);
                int b = (value >> shift) & 0xFF;
                set(start + i, b);
                if (mirrors != null) for (int k = 0; k < mirrors.length(); k++) {
                    JSONObject mi = mirrors.optJSONObject(k);
                    JSONArray offs = mi.optJSONArray("o");
                    int l = mi.optInt("l");
                    for (int j = 0; j < offs.length(); j++) {
                        int o = offs.optInt(j);
                        if (start + i >= o && start + i < o + l) for (int q = 0; q < offs.length(); q++) set(offs.optInt(q) + (start + i - o), b);
                    }
                }
            }
            return true;
        }

        /** Where a checksum is stored, its size in bytes, and the sum of the bytes it covers. */
        long[] sum(JSONObject cs) {
            int s = cs.optInt("s"), e = cs.optInt("e"), bytes = cs.optInt("b", 8) == 16 ? 2 : 1;
            int at = cs.has("at") ? cs.optInt("at") : e - bytes + 1;
            int lastSummed = cs.has("at") ? e : e - bytes;
            long sum = 0;
            for (int a = s; a <= lastSummed; a++) { int v = get(a); if (v < 0) return null; sum += v; }
            return new long[]{at, bytes, sum};
        }

        long stored(int at, int bytes) {
            if (bytes == 1) return get(at);
            int hi = get(little ? at + 1 : at), lo = get(little ? at : at + 1);
            return hi < 0 || lo < 0 ? -1 : (hi << 8) | lo;
        }

        long expected(JSONObject cs, long sum, int bytes) {
            long mask = bytes == 2 ? 0xFFFF : 0xFF;
            long v = sum & mask;
            return cs.optBoolean("c") ? (~v) & mask : v;
        }

        boolean checksumOk(JSONObject cs) {
            long[] r = sum(cs);
            if (r == null) return false;
            return stored((int) r[0], (int) r[1]) == expected(cs, r[2], (int) r[1]);
        }

        void fixChecksum(JSONObject cs) {
            long[] r = sum(cs);
            if (r == null) return;
            int at = (int) r[0], bytes = (int) r[1];
            long v = expected(cs, r[2], bytes);
            if (bytes == 1) set(at, (int) v);
            else {
                set(little ? at + 1 : at, (int) (v >> 8) & 0xFF);
                set(little ? at : at + 1, (int) v & 0xFF);
            }
        }
    }

    static String lower(String s) { return s == null ? "" : s.toLowerCase(Locale.US); }
}
