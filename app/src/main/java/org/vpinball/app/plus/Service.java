package org.vpinball.app.plus;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.KeyEvent;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Coin-door service buttons per machine family. Labels and keys come from the VPM system scripts
 * (WPC.vbs, sam.vbs, de.vbs, sega.vbs, s11.vbs, ...) and VPMKeys.vbs, which map each real button to a key.
 */
public final class Service {
    public static final class Button {
        public final String label; public final int key;
        Button(String l, int k) { label = l; key = k; }
    }

    public static final class Panel {
        public final String system, title, hint;
        public final Button[] buttons;
        public final Button[] extras;
        public final boolean door;
        Panel(String system, String title, boolean door, String hint, Button[] b, Button[] extras) {
            this.system = system; this.title = title; this.door = door; this.hint = hint; buttons = b; this.extras = extras;
        }
    }

    // VPMKeys.vbs: 7 = DIK 8, 8 = DIK 9, 9 = DIK 10, 0 = DIK 11, End = coin door, PgUp = master enter, 6 = hiscore reset
    static final int K7 = KeyEvent.KEYCODE_7, K8 = KeyEvent.KEYCODE_8, K9 = KeyEvent.KEYCODE_9, K0 = KeyEvent.KEYCODE_0;
    public static final int DOOR = KeyEvent.KEYCODE_MOVE_END, SLAM = KeyEvent.KEYCODE_MOVE_HOME;
    static final int PGUP = KeyEvent.KEYCODE_PAGE_UP, K6 = KeyEvent.KEYCODE_6, KPENTER = KeyEvent.KEYCODE_NUMPAD_ENTER;
    public static final int[] COINS = {KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_6};

    static Button b(String l, int k) { return new Button(l, k); }

    public static Panel panel(String system) {
        String s = system == null ? "" : system.toLowerCase(Locale.US);
        if (s.equals("wpc"))
            return new Panel(s, "Williams / Bally WPC", true,
                "Open the coin door, then press Enter to start the menu. + and − move through items, Enter selects or changes, Escape goes back. Hold + or − to scroll fast. Close the door when you're done.",
                new Button[]{b("Escape", K7), b("−", K8), b("+", K9), b("Enter", K0)}, new Button[]{b("Slam tilt", SLAM)});
        if (s.equals("sam"))
            return new Panel(s, "Stern S.A.M.", true,
                "Press Select to open the menu. Plus and Minus move, Select chooses, Back goes up a level. Hold Plus or Minus to scroll fast.",
                new Button[]{b("Back", K7), b("Minus", K8), b("Plus", K9), b("Select", K0)}, new Button[]{b("Slam tilt", SLAM)});
        if (s.startsWith("de"))
            return new Panel(s, "Data East", false,
                "Black starts the tests and steps forward. Green switches the direction between up and down.",
                new Button[]{b("Black", K7), b("Green", K8)}, new Button[]{b("Slam tilt", SLAM)});
        if (s.startsWith("sega"))
            return new Panel(s, "Sega / Stern Whitestar", false,
                "These are the coin door's Black, Green and Red buttons. Black opens the test menu; Green and Red step through it and change values.",
                new Button[]{b("Black", K7), b("Green", K8), b("Red", K9)}, new Button[]{b("Slam tilt", SLAM)});
        if (s.equals("s11") || s.equals("s9"))
            return new Panel(s, "Williams System 9 / 11", false,
                "Advance steps through tests and settings. Up/Down picks the direction; with it set, Advance changes the value.",
                new Button[]{b("Up/Down", K7), b("Advance", K8), b("CPU diag", K9), b("Sound diag", K0)}, new Button[]{b("High score reset", K6), b("Slam tilt", SLAM)});
        if (s.equals("s7") || s.equals("s6") || s.equals("s4") || s.equals("s3"))
            return new Panel(s, "Williams System 3–7", false,
                "Advance steps through tests and settings. Up/Down picks the direction. Master Enter stores a value on systems that need it.",
                new Button[]{b("Up/Down", K7), b("Advance", K8), b("CPU diag", K9), b("Sound diag", K0)}, new Button[]{b("Master enter", PGUP), b("High score reset", K6), b("Slam tilt", SLAM)});
        if (s.equals("stern") || s.equals("bally") || s.equals("ballyg"))
            return new Panel(s, s.equals("stern") ? "Stern MPU-100/200" : "Bally", false,
                "Self Test cycles through lamp, display, solenoid, switch and bookkeeping tests, then the settings.",
                new Button[]{b("Self test", K7), b("CPU diag", K9), b("Sound diag", K0)}, new Button[]{b("Slam tilt", SLAM)});
        if (s.equals("6803"))
            return new Panel(s, "Bally 6803", true,
                "Open the door and press Test. Use the keypad buttons to choose and change settings.",
                new Button[]{b("Test", K9), b("Keypad Clr", K7), b("Keypad Game", K6), b("Keypad Enter", KPENTER)}, new Button[]{b("Sound diag", K0), b("Slam tilt", SLAM)});
        if (s.startsWith("gts") || s.equals("sys80") || s.equals("sys80b"))
            return new Panel(s, "Gottlieb", false,
                "Test enters the diagnostics and steps through them.",
                new Button[]{b("Test", K7)}, new Button[]{b("Slam tilt", SLAM)});
        return new Panel(s, "Coin door", true,
            "This table's system isn't recognized, so these are the standard service keys (7, 8, 9, 0). Most machines use them for their coin door buttons.",
            new Button[]{b("Button 7", K7), b("Button 8", K8), b("Button 9", K9), b("Button 0", K0)}, new Button[]{b("Slam tilt", SLAM)});
    }

    // ------------------------------------------------------------------ which system a table uses
    private static final Pattern LOAD_VPM = Pattern.compile("(?i)LoadVPM\\s*\"[^\"]*\"\\s*,\\s*\"([A-Za-z0-9_]+)\\.vbs\"");

    /** From the table script's LoadVPM line, cached; falls back to the ROM's board type. Slow on first call. */
    public static String systemFor(Context c, File vpx, String rom) {
        SharedPreferences p = c.getSharedPreferences("romcache", Context.MODE_PRIVATE);
        String k = "sys|" + vpx.getName() + "|" + vpx.length() + "|" + vpx.lastModified();
        String hit = p.getString(k, null);
        if (hit != null) return hit.length() > 0 ? hit : fromBoard(c, rom);
        String found = "";
        InputStream in = null;
        try {
            in = new BufferedInputStream(new FileInputStream(vpx), 1 << 16);
            byte[] buf = new byte[1 << 20];
            String carry = "";
            int n;
            while ((n = read(in, buf)) > 0) {
                String chunk = carry + new String(buf, 0, n, "ISO-8859-1");
                Matcher m = LOAD_VPM.matcher(chunk);
                if (m.find()) { found = m.group(1).toLowerCase(Locale.US); break; }
                carry = chunk.length() > 300 ? chunk.substring(chunk.length() - 300) : chunk;
            }
        } catch (Exception ignored) {
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
        }
        p.edit().putString(k, found).apply();
        return found.length() > 0 ? found : fromBoard(c, rom);
    }

    static int read(InputStream in, byte[] b) throws java.io.IOException {
        int off = 0;
        while (off < b.length) { int k = in.read(b, off, b.length - off); if (k < 0) break; off += k; }
        return off;
    }

    static String fromBoard(Context c, String rom) {
        String[] r = Meta.lookupRom(c, rom);
        if (r == null) return "";
        String b = r[2].toLowerCase(Locale.US);
        if (b.contains("wpc")) return "wpc";
        if (b.contains("s.a.m")) return "sam";
        if (b.contains("whitestar")) return "sega";
        if (b.contains("dataeast") || b.contains("data east")) return "de";
        if (b.contains("system 11") || b.contains("system 9")) return "s11";
        if (b.contains("williams system")) return "s7";
        if (b.contains("6803")) return "6803";
        if (b.contains("bally mpu")) return "bally";
        if (b.contains("stern m-")) return "stern";
        if (b.contains("gottlieb system 3")) return "gts3";
        if (b.contains("gottlieb system 80")) return "sys80";
        if (b.contains("gottlieb system 1")) return "gts1";
        return "";
    }
}
