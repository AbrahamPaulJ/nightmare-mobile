// libnmmp3.so: 16-bit PCM to MP3, for a music engine that writes WAV only (music/Mp3Encoder.kt, docs/MUSIC.md 10f).
// The encoder is acestep.cpp's own (mp3enc/, MIT, copied unchanged), and so is the way the song is split over threads
// (its src/audio-io.h), so an MP3 made here is the one ACE-Step's and YuE2's engines write.
#include <algorithm>
#include <cstdint>
#include <thread>
#include <vector>

#include "mp3enc/mp3enc.h"

static const int kFrame = 1152;  // samples in one MP3 frame
static const int kWarm  = 10;    // frames encoded and thrown away before a part, so its filters hold the sound before it

// Frames [from, to) of interleaved 16-bit [pcm] into [out].
static void encodePart(const int16_t * pcm, int channels, int rate, int kbps, int from, int to,
                       std::vector<uint8_t> & out) {
    mp3enc_t * enc = mp3enc_init(rate, channels, kbps);
    if (enc == nullptr) return;
    // One second at a time, as planar floats: a whole 3 min song would be 70 MB of them.
    std::vector<float> planar((size_t) rate * channels);
    auto feed = [&](int a, int b, bool keep) {
        for (int at = a; at < b; at += rate) {
            const int n = std::min(rate, b - at);
            for (int c = 0; c < channels; c++)
                for (int i = 0; i < n; i++) planar[(size_t) c * n + i] = pcm[(size_t) (at + i) * channels + c] / 32768.0f;
            int size = 0;
            const uint8_t * mp3 = mp3enc_encode(enc, planar.data(), n, &size);
            if (keep) out.insert(out.end(), mp3, mp3 + size);
        }
    };
    int size = 0;
    if (from > 0) {
        // Whole frames, then a flush: nothing is left pending, and this part's first frame borrows no bits from before it.
        feed(std::max(0, from - kWarm * kFrame), from, false);
        mp3enc_flush(enc, &size);
    }
    feed(from, to, true);
    const uint8_t * mp3 = mp3enc_flush(enc, &size);
    out.insert(out.end(), mp3, mp3 + size);
    mp3enc_free(enc);
}

// Empty when MP3 cannot carry it (over 2 channels, or a rate other than 32, 44.1 and 48 kHz).
std::vector<uint8_t> encodeMp3(const int16_t * pcm, int total, int channels, int rate, int kbps, int threads) {
    if (channels < 1 || channels > 2 || (rate != 32000 && rate != 44100 && rate != 48000) || total <= 0) return {};
    const int frames = (total + kFrame - 1) / kFrame;
    const int parts  = std::max(1, std::min(threads, frames / 64));
    std::vector<std::vector<uint8_t>> out(parts);
    std::vector<std::thread> workers;
    for (int p = 0; p < parts; p++) {
        const int from = (int) ((int64_t) frames * p / parts) * kFrame;
        const int to   = p == parts - 1 ? total : (int) ((int64_t) frames * (p + 1) / parts) * kFrame;
        workers.emplace_back([=, &out] { encodePart(pcm, channels, rate, kbps, from, to, out[p]); });
    }
    for (auto & w : workers) w.join();
    std::vector<uint8_t> all;
    for (auto & o : out) all.insert(all.end(), o.begin(), o.end());
    return all;
}

#ifdef __ANDROID__
#include <jni.h>

extern "C" JNIEXPORT jbyteArray JNICALL Java_com_abrah_nightmare_music_Mp3Encoder_nativeEncode(
    JNIEnv * env, jobject, jshortArray pcm, jint channels, jint rate, jint kbps, jint threads) {
    if (pcm == nullptr || channels < 1) return nullptr;
    const jsize n = env->GetArrayLength(pcm);
    std::vector<int16_t> in((size_t) n);
    env->GetShortArrayRegion(pcm, 0, n, in.data());
    const std::vector<uint8_t> mp3 = encodeMp3(in.data(), n / channels, channels, rate, kbps, threads);
    if (mp3.empty()) return nullptr;
    jbyteArray result = env->NewByteArray((jsize) mp3.size());
    if (result != nullptr) env->SetByteArrayRegion(result, 0, (jsize) mp3.size(), (const jbyte *) mp3.data());
    return result;
}
#endif
