// JNI bridge: libresidfp (MOS 6581 / 8580 emulation) and the LAME MP3 encoder.
#include <jni.h>
#include <cstdint>
#include <vector>
#include "residfp/residfp.h"
#include "lame.h"

using reSIDfp::residfp;

#define SID(name) Java_com_sidalchemist_v2_core_Sid_##name
#define MP3(name) Java_com_sidalchemist_v2_core_Mp3_##name

extern "C" {

JNIEXPORT jlong JNICALL SID(create)(JNIEnv *, jclass, jint model, jdouble clock, jdouble rate) {
    residfp *sid = nullptr;
    try {
        sid = new residfp();
        sid->setChipModel(model == 8580 ? reSIDfp::CSG8580 : reSIDfp::MOS6581);
        sid->setCombinedWaveforms(reSIDfp::AVERAGE);
        if (!sid->setSamplingParameters(clock, reSIDfp::RESAMPLE, rate)) { delete sid; return 0; }
        if (model == 8580) sid->setFilter8580Curve(0.5); else sid->setFilter6581Curve(0.5);
        sid->reset();
    } catch (...) { delete sid; return 0; }
    return reinterpret_cast<jlong>(sid);
}

JNIEXPORT void JNICALL SID(destroy)(JNIEnv *, jclass, jlong h) { delete reinterpret_cast<residfp *>(h); }

JNIEXPORT void JNICALL SID(write)(JNIEnv *, jclass, jlong h, jint reg, jint val) {
    reinterpret_cast<residfp *>(h)->write(reg, static_cast<unsigned char>(val));
}

// Advance the chip and append its samples to out from offset. Returns the count, -1 if it would not fit.
JNIEXPORT jint JNICALL SID(clock)(JNIEnv *env, jclass, jlong h, jint cycles, jshortArray out, jint offset) {
    residfp *sid = reinterpret_cast<residfp *>(h);
    const jint capacity = env->GetArrayLength(out);
    jshort tmp[4096];
    jint n = 0;
    while (cycles > 0) {
        unsigned int step = cycles > 2000 ? 2000u : static_cast<unsigned int>(cycles);
        int got = sid->clock(step, tmp);
        if (offset + n + got > capacity) return -1;
        env->SetShortArrayRegion(out, offset + n, got, tmp);
        n += got;
        cycles -= static_cast<jint>(step);
    }
    return n;
}

JNIEXPORT jlong JNICALL MP3(create)(JNIEnv *, jclass, jint rate, jint kbps) {
    lame_t l = lame_init();
    if (!l) return 0;
    lame_set_in_samplerate(l, rate);
    lame_set_num_channels(l, 2);
    lame_set_brate(l, kbps);
    lame_set_quality(l, 2);
    lame_set_bWriteVbrTag(l, 0);
    if (lame_init_params(l) < 0) { lame_close(l); return 0; }
    return reinterpret_cast<jlong>(l);
}

// Encode interleaved stereo frames; frames == 0 flushes. Returns the MP3 bytes produced.
JNIEXPORT jbyteArray JNICALL MP3(encode)(JNIEnv *env, jclass, jlong h, jshortArray pcm, jint frames) {
    lame_t l = reinterpret_cast<lame_t>(h);
    std::vector<unsigned char> buf(static_cast<size_t>(frames) * 5 / 4 + 7200);
    int n;
    if (frames > 0) {
        std::vector<jshort> in(static_cast<size_t>(frames) * 2);
        env->GetShortArrayRegion(pcm, 0, frames * 2, in.data());
        n = lame_encode_buffer_interleaved(l, in.data(), frames, buf.data(), static_cast<int>(buf.size()));
    } else {
        n = lame_encode_flush(l, buf.data(), static_cast<int>(buf.size()));
    }
    if (n < 0) return nullptr;
    jbyteArray out = env->NewByteArray(n);
    env->SetByteArrayRegion(out, 0, n, reinterpret_cast<const jbyte *>(buf.data()));
    return out;
}

JNIEXPORT void JNICALL MP3(destroy)(JNIEnv *, jclass, jlong h) { lame_close(reinterpret_cast<lame_t>(h)); }

}
