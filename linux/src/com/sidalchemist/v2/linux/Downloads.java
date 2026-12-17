package com.sidalchemist.v2.linux;

import com.sidalchemist.v2.core.Midi;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Reads MIDI files (also from inside a zip) and notices new ones in the Downloads folder. */
final class Downloads {
    private final File folder;
    private final Set<String> old = new HashSet<>();
    private final Map<String, Long> sizes = new HashMap<>();

    Downloads(File folder) {
        this.folder = folder;
        File[] files = folder.listFiles();
        if (files != null) for (File f : files) old.add(key(f));
    }

    static File folder() {
        try {
            Process p = new ProcessBuilder("xdg-user-dir", "DOWNLOAD").start();
            String path = new String(p.getInputStream().readAllBytes()).trim();
            if (p.waitFor() == 0 && !path.isEmpty() && new File(path).isDirectory()) return new File(path);
        } catch (IOException e) {
            // not available: use the usual name
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return new File(System.getProperty("user.home"), "Downloads");
    }

    private static String key(File f) {
        return f.getName() + ":" + f.lastModified();
    }

    /** A new, completely written MIDI or zip file, or null. */
    File poll() {
        File[] files = folder.listFiles();
        if (files == null) return null;
        for (File f : files) {
            if (!f.getName().toLowerCase(Locale.ROOT).matches(".*\\.(mid|midi|kar|rmi|zip)")) continue;
            if (!f.isFile() || old.contains(key(f)) || f.length() == 0) continue;
            Long before = sizes.put(f.getName(), f.length());
            if (before == null || before != f.length()) continue;       // still being written
            old.add(key(f));
            return f;
        }
        return null;
    }

    /** The MIDI bytes themselves, or the first MIDI file inside a zip. */
    static byte[] midiBytes(File file) throws IOException {
        byte[] data;
        try (InputStream in = Files.newInputStream(file.toPath())) {
            data = read(in);
        }
        if (Midi.looksLikeMidi(data)) return data;
        if (data.length > 4 && data[0] == 'P' && data[1] == 'K') {
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
                ZipEntry entry;
                for (int i = 0; i < 100 && (entry = zip.getNextEntry()) != null; i++) {
                    if (entry.isDirectory()) continue;
                    byte[] content = read(zip);
                    if (Midi.looksLikeMidi(content)) return content;
                }
            }
        }
        throw new IOException(file.getName() + " is not a MIDI file");
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        for (int n; (n = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, n);
            if (out.size() > Midi.MAX_BYTES) throw new IOException("That file is too large to be a MIDI song");
        }
        return out.toByteArray();
    }
}
