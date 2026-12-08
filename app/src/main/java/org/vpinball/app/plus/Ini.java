package org.vpinball.app.plus;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Minimal INI editor that keeps comments, ordering and unknown keys intact.
 * Section and key names are matched case-insensitively, like VPX and mINI do.
 */
public final class Ini {
    private final File file;
    private final List<String> lines = new ArrayList<String>();

    public Ini(File file) {
        this.file = file;
        reload();
    }

    public File file() { return file; }

    public synchronized void reload() {
        lines.clear();
        if (file == null || !file.isFile()) return;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
            String l;
            boolean first = true;
            while ((l = r.readLine()) != null) {
                if (first && l.length() > 0 && l.charAt(0) == '﻿') l = l.substring(1);
                first = false;
                lines.add(l);
            }
        } catch (Exception ignored) {
        } finally {
            try { if (r != null) r.close(); } catch (Exception ignored) {}
        }
    }

    /** Writes atomically (temp file + rename) so a crash never leaves a half-written ini. */
    public synchronized boolean save() {
        if (file == null) return false;
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory()) dir.mkdirs();
        File tmp = new File(dir, file.getName() + ".tmp");
        Writer w = null;
        try {
            w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
            for (String l : lines) { w.write(l); w.write('\n'); }
            w.close();
            w = null;
            if (!tmp.renameTo(file)) {
                // some filesystems refuse rename-over; fall back to delete + rename
                file.delete();
                if (!tmp.renameTo(file)) return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (w != null) w.close(); } catch (Exception ignored) {}
            if (tmp.exists()) tmp.delete();
        }
    }

    private static boolean isSection(String t) { return t.startsWith("[") && t.endsWith("]"); }

    /** [start, end) line range of a section's body, or null. */
    private int[] range(String section) {
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            String t = lines.get(i).trim();
            if (!isSection(t)) continue;
            if (start >= 0) return new int[]{start, i};
            if (t.substring(1, t.length() - 1).trim().equalsIgnoreCase(section)) start = i + 1;
        }
        return start >= 0 ? new int[]{start, lines.size()} : null;
    }

    private static String keyOf(String line) {
        String t = line.trim();
        if (t.length() == 0 || t.charAt(0) == ';' || t.charAt(0) == '#') return null;
        int eq = t.indexOf('=');
        return eq > 0 ? t.substring(0, eq).trim() : null;
    }

    private int find(String section, String key) {
        int[] r = range(section);
        if (r == null) return -1;
        for (int i = r[0]; i < r[1]; i++) {
            String k = keyOf(lines.get(i));
            if (k != null && k.equalsIgnoreCase(key)) return i;
        }
        return -1;
    }

    public synchronized boolean has(String section, String key) { return get(section, key) != null; }

    /** Raw value, or null when missing or empty. */
    public synchronized String get(String section, String key) {
        int i = find(section, key);
        if (i < 0) return null;
        String l = lines.get(i);
        String v = l.substring(l.indexOf('=') + 1).trim();
        return v.length() == 0 ? null : v;
    }

    public String get(String s, String k, String def) { String v = get(s, k); return v == null ? def : v; }

    public int getInt(String s, String k, int def) {
        String v = get(s, k);
        if (v == null) return def;
        try { return (int) Math.round(Double.parseDouble(v)); } catch (Exception e) { return def; }
    }

    public float getFloat(String s, String k, float def) {
        String v = get(s, k);
        if (v == null) return def;
        try { return Float.parseFloat(v); } catch (Exception e) { return def; }
    }

    public boolean getBool(String s, String k, boolean def) {
        String v = get(s, k);
        if (v == null) return def;
        v = v.toLowerCase(Locale.US);
        if (v.equals("true") || v.equals("yes") || v.equals("on")) return true;
        if (v.equals("false") || v.equals("no") || v.equals("off")) return false;
        try { return Double.parseDouble(v) != 0; } catch (Exception e) { return def; }
    }

    public synchronized void set(String section, String key, String value) {
        int i = find(section, key);
        String line = key + " = " + value;
        if (i >= 0) { lines.set(i, line); return; }
        int[] r = range(section);
        if (r == null) {
            if (!lines.isEmpty() && lines.get(lines.size() - 1).trim().length() > 0) lines.add("");
            lines.add("[" + section + "]");
            lines.add(line);
            return;
        }
        int at = r[1];
        while (at > r[0] && lines.get(at - 1).trim().length() == 0) at--;
        lines.add(at, line);
    }

    public void set(String s, String k, int v) { set(s, k, String.valueOf(v)); }
    public void set(String s, String k, boolean v) { set(s, k, v ? "1" : "0"); }
    public void set(String s, String k, float v) { set(s, k, fmt(v)); }

    public static String fmt(float v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e7) return String.valueOf((long) v);
        String s = String.format(Locale.US, "%.4f", v);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    public synchronized void remove(String section, String key) {
        int i = find(section, key);
        if (i >= 0) lines.remove(i);
    }

    /** Removes every key whose name starts with prefix (case-insensitive). Returns count. */
    public synchronized int removePrefix(String section, String prefix) {
        int[] r = range(section);
        if (r == null) return 0;
        int n = 0;
        for (int i = r[1] - 1; i >= r[0]; i--) {
            String k = keyOf(lines.get(i));
            if (k != null && k.toLowerCase(Locale.US).startsWith(prefix.toLowerCase(Locale.US))) { lines.remove(i); n++; }
        }
        return n;
    }

    /** All key/value pairs of a section, in file order. */
    public synchronized Map<String, String> section(String section) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        int[] r = range(section);
        if (r == null) return m;
        for (int i = r[0]; i < r[1]; i++) {
            String l = lines.get(i);
            String k = keyOf(l);
            if (k != null) m.put(k, l.substring(l.indexOf('=') + 1).trim());
        }
        return m;
    }

    public synchronized List<String> sections() {
        List<String> out = new ArrayList<String>();
        for (String l : lines) {
            String t = l.trim();
            if (isSection(t)) out.add(t.substring(1, t.length() - 1).trim());
        }
        return out;
    }

    public synchronized void removeSection(String section) {
        int[] r = range(section);
        if (r == null) return;
        int from = r[0] - 1;
        for (int i = r[1] - 1; i >= from; i--) lines.remove(i);
    }

    /** For tests. */
    public synchronized String text() {
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(l).append('\n');
        return sb.toString();
    }
}
