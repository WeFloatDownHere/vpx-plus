package org.vpinball.app.plus;

import com.github.junrar.Archive;
import com.github.junrar.rarfile.FileHeader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** .rar archives (tables are often shared this way): read with junrar and handed to the zip importer. */
final class Rar {
    private Rar() {}

    /** True when the archive holds something VPX Plus can use (a table, backglass, ROM, colour DMD or AltSound). */
    static boolean looksUseful(File f) {
        Archive a = null;
        try {
            a = new Archive(f);
            FileHeader h;
            while ((h = a.nextFileHeader()) != null) {
                if (h.isDirectory()) continue;
                String n = h.getFileName().replace('\\', '/').toLowerCase(Locale.US);
                if (n.endsWith(".vpx") || n.endsWith(".directb2s") || n.endsWith(".zip") || n.endsWith(".crz") || n.endsWith(".cromc") || n.endsWith(".pal")
                        || n.endsWith(".vni") || n.endsWith("altsound.csv") || n.endsWith("g-sound.csv") || n.contains("altsound/") || n.contains("altcolor/")) return true;
            }
        } catch (Throwable t) {
            return false;
        } finally {
            try { if (a != null) a.close(); } catch (IOException ignored) {}
        }
        return false;
    }

    /** Re-packs the archive as a temporary zip (same folders and names). The caller deletes it. */
    static File toZip(File rar, File tmpDir) throws IOException {
        File out = File.createTempFile("rar", ".zip", tmpDir);
        Archive a = null;
        ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out));
        try {
            a = new Archive(rar);
            FileHeader h;
            while ((h = a.nextFileHeader()) != null) {
                if (h.isDirectory()) continue;
                String n = h.getFileName().replace('\\', '/');
                if (n.contains("../") || n.startsWith("/")) continue;
                z.putNextEntry(new ZipEntry(n));
                a.extractFile(h, z);
                z.closeEntry();
            }
        } catch (IOException e) {
            out.delete();
            throw e;
        } catch (Throwable t) {
            out.delete();
            throw new IOException("Couldn't read the .rar file: " + t.getMessage());
        } finally {
            z.close();
            if (a != null) try { a.close(); } catch (IOException ignored) {}
        }
        return out;
    }
}
