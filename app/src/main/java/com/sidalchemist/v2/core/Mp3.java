package com.sidalchemist.v2.core;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;

/** MP3 export through LAME. */
public final class Mp3 {
    static {
        System.loadLibrary("sidv2");
    }

    private static native long create(int sampleRate, int kbps);
    private static native byte[] encode(long handle, short[] pcm, int frames);
    private static native void destroy(long handle);

    /** Encodes a 16-bit stereo WAV written by {@link Renderer}. */
    public static void fromWav(File wav, OutputStream out) throws IOException {
        long handle = create(Renderer.RATE, 320);
        if (handle == 0) throw new IOException("The MP3 encoder could not start");
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(wav)))) {
            in.readFully(new byte[Renderer.WAV_HEADER]);
            long frames = (wav.length() - Renderer.WAV_HEADER) / 4;
            byte[] raw = new byte[4096 * 4];
            short[] pcm = new short[4096 * 2];
            while (frames > 0) {
                int n = (int) Math.min(frames, 4096);
                in.readFully(raw, 0, n * 4);
                for (int i = 0; i < n * 2; i++) pcm[i] = (short) ((raw[2 * i] & 0xFF) | (raw[2 * i + 1] << 8));
                out.write(checked(encode(handle, pcm, n)));
                frames -= n;
            }
            out.write(checked(encode(handle, pcm, 0)));
        } finally {
            destroy(handle);
        }
    }

    private static byte[] checked(byte[] data) throws IOException {
        if (data == null) throw new IOException("MP3 encoding failed");
        return data;
    }

    private Mp3() {}
}
