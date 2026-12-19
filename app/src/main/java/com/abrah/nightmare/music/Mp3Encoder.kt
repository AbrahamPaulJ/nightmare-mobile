package com.abrah.nightmare.music

import com.abrah.nightmare.npu.AudioMux

/**
 * ⭐ A song as MP3 bytes, for an engine that writes WAV only (ACE-Music V1 Flash): Android has no MP3 encoder, and
 * ACE-Step's and YuE2's engines carry their own. `libnmmp3.so` is that same encoder (acestep.cpp's, MIT), so
 * "Also save as MP3" gives the same kind of file with every music model ([MusicNode.MP3]).
 */
object Mp3Encoder {

    /** The song is encoded in this many parts at once, as the engines do. */
    private const val THREADS = 4

    @Volatile
    private var loaded = false

    /** [pcm] at [kbps], or null where MP3 cannot carry it (over 2 channels, or a rate other than 32, 44.1 or 48 kHz). */
    @Synchronized
    fun encode(pcm: AudioMux.Pcm, kbps: Int = MusicAudio.MP3_KBPS): ByteArray? {
        if (!loaded) {
            System.loadLibrary("nmmp3")
            loaded = true
        }
        return nativeEncode(pcm.samples, pcm.channels, pcm.rate, kbps, THREADS)?.takeIf { it.isNotEmpty() }
    }

    private external fun nativeEncode(pcm: ShortArray, channels: Int, rate: Int, kbps: Int, threads: Int): ByteArray?
}
