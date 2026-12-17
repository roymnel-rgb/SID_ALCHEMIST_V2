package com.sidalchemist.v2.core;

/** Native SID chip (libresidfp). */
public final class Sid {
    static {
        System.loadLibrary("sidv2");
    }

    static native long create(int model, double clockHz, double sampleRate);
    static native void destroy(long handle);
    static native void write(long handle, int reg, int value);
    static native int clock(long handle, int cycles, short[] out, int offset);

    private Sid() {}
}
