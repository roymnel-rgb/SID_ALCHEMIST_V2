package com.sidalchemist.v2.linux;

import com.sidalchemist.v2.core.Renderer;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

/** Plays the rendered WAV, with pause and seek. Used from the screen thread only. */
final class Audio {
    private static final int FRAME = 4;

    private SourceDataLine line;
    private Thread feeder;
    private volatile boolean running;
    private long startFrame, pausedFrame, totalFrames;
    private File file;

    void open(File wav) {
        stop();
        file = wav;
        totalFrames = (wav.length() - Renderer.WAV_HEADER) / FRAME;
    }

    boolean playing() {
        return line != null && position() < length() - 0.05;
    }

    double length() {
        return totalFrames / (double) Renderer.RATE;
    }

    /** Seconds into the song. */
    double position() {
        long frame = line == null ? pausedFrame : startFrame + line.getLongFramePosition();
        return Math.min(frame, totalFrames) / (double) Renderer.RATE;
    }

    void play() throws IOException, LineUnavailableException {
        if (file == null || playing()) return;
        if (line != null) pause();                  // the song had reached its end
        if (pausedFrame >= totalFrames - Renderer.RATE / 20) pausedFrame = 0;
        AudioFormat format = new AudioFormat(Renderer.RATE, 16, 2, true, false);
        SourceDataLine out = AudioSystem.getSourceDataLine(format);
        out.open(format, Renderer.RATE * FRAME / 5);
        RandomAccessFile in = new RandomAccessFile(file, "r");
        in.seek(Renderer.WAV_HEADER + pausedFrame * FRAME);
        startFrame = pausedFrame;
        line = out;
        running = true;
        out.start();
        feeder = new Thread(() -> {
            byte[] buffer = new byte[4096 * FRAME];
            try (in) {
                for (int n; running && (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n - n % FRAME);
                if (running) out.drain();
            } catch (IOException ignored) {
                // playback simply ends
            }
        }, "audio");
        feeder.setDaemon(true);
        feeder.start();
    }

    void pause() {
        if (line == null) return;
        pausedFrame = Math.min(totalFrames, startFrame + line.getLongFramePosition());
        running = false;
        line.stop();
        line.flush();                       // releases a blocked write
        try {
            feeder.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        line.close();
        line = null;
    }

    void seek(double seconds) throws IOException, LineUnavailableException {
        boolean was = playing();
        pause();
        pausedFrame = Math.max(0, Math.min(totalFrames, (long) (seconds * Renderer.RATE)));
        if (was) play();
    }

    void stop() {
        pause();
        pausedFrame = 0;
        file = null;
        totalFrames = 0;
    }
}
