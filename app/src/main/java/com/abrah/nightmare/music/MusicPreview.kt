package com.abrah.nightmare.music

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐⭐ Hear the song while it is still being made (live preview). The engine (acestep.cpp patch 006, yue2.cpp patch 002:
 * `ACE_PREVIEW_PCM` / `YUE_PREVIEW_PCM`) appends each decoded VAE tile to [file] as interleaved stereo float32 at
 * 48 kHz, so the first part of the song exists while the later tiles still decode. [MusicNode] watches the file grow;
 * the run surfaces show a Listen button once there is something to hear ([MusicPreviewRow]); [play] streams the
 * growing file into an [AudioTrack] and waits for more at its end until the engine is done.
 *
 * ⚠ The level is the VAE's raw output: the finished song is normalised over its whole length, which a preview cannot
 * do. [gainFor] scales by the loudest sample heard so far, so the preview is about as loud as the result and never clips.
 * ⚠ Our own code (clean room): portablestudio-ai has no licence (`docs/MUSIC.md` §8).
 */
object MusicPreview {

    private const val TAG = "MusicPreview"
    const val RATE = 48_000

    /** Bytes per stereo float32 frame. */
    const val FRAME = 8

    /**
     * What the run surfaces show. [seconds] is how much of the song can be heard now; [playing] while the player runs;
     * [done] once the engine has written its last tile.
     */
    data class State(val seconds: Double = 0.0, val playing: Boolean = false, val done: Boolean = false) {
        /** ⭐ The Listen row shows only while there is sound and either the render or the playback goes on. */
        val shown: Boolean get() = seconds > 0.0 && (!done || playing)
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    @Volatile private var file: File? = null
    @Volatile private var finished = false
    @Volatile private var player: Thread? = null
    @Volatile private var stop = false

    /** ⚠ Pure: how many seconds [bytes] of the preview file hold (whole frames only). */
    fun secondsOf(bytes: Long): Double = (bytes / FRAME).toDouble() / RATE

    /**
     * ⚠ Pure: the gain for the loudest sample heard so far: its peak lands at 0.9 (the finished song is normalised so
     * its 99.999th percentile is 1.0). Never more than 8x, so a quiet intro is not pumped up into noise.
     */
    fun gainFor(peak: Float): Float = if (peak <= 1e-4f) 1f else (0.9f / peak).coerceAtMost(8f)

    /** ⭐ A render starts: [f] is where its engine will write (deleted now), nothing to hear yet. */
    fun begin(f: File) {
        stopPlayback()
        f.delete()
        file = f
        finished = false
        _state.value = State()
    }

    /** The engine is still writing: the file holds [bytes]. Called from the node's wait loop. */
    fun grew(bytes: Long) {
        val s = secondsOf(bytes)
        if (s != _state.value.seconds) _state.value = _state.value.copy(seconds = s)
    }

    /**
     * The engine finished (or was cancelled: [cancelled]). A playback in progress plays to the end of what was
     * written; a cancelled render's playback stops at once, and the file goes when nothing plays it.
     */
    fun end(cancelled: Boolean = false) {
        finished = true
        if (cancelled) stopPlayback()
        _state.value = _state.value.copy(done = true)
        if (player == null) file?.delete()
    }

    /** ⭐ Listen / Stop: the button's one action. */
    fun toggle() {
        if (player != null) stopPlayback() else play()
    }

    /** ⚠ Never joins: it is called on the main thread; the player sees [stop] within 0.1 s and ends itself. */
    private fun stopPlayback() {
        stop = true
        player = null
        _state.value = _state.value.copy(playing = false)
    }

    private fun play() {
        val f = file ?: return
        stop = false
        _state.value = _state.value.copy(playing = true)
        player = Thread {
            try {
                stream(f)
            } catch (e: Exception) {
                Log.w(TAG, "preview stopped: ${e.message}")
            } finally {
                // ⚠ Only while it is still THE player: a Stop then Listen starts a new one before this one ends.
                if (player === Thread.currentThread()) {
                    player = null
                    _state.value = _state.value.copy(playing = false)
                    if (finished && file == f) f.delete()
                }
            }
        }.apply { isDaemon = true; name = "music-preview" }
        player!!.start()
    }

    /** Reads [f] from the start as it grows, until its end once the engine is done, or [stop]. */
    private fun stream(f: File) {
        val minBuf = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
            .setBufferSizeInBytes(maxOf(minBuf, RATE * FRAME / 4))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            track.play()
            val chunk = ByteArray(RATE * FRAME / 10) // 0.1 s
            val floats = FloatArray(chunk.size / 4)
            var pos = 0L
            var peak = 0f
            RandomAccessFile(f, "r").use { raf ->
                val me = Thread.currentThread()
                while (!stop && player === me) {
                    val avail = (raf.length() / FRAME) * FRAME - pos
                    if (avail <= 0) {
                        if (finished && raf.length() / FRAME * FRAME <= pos) break
                        Thread.sleep(100)
                        continue
                    }
                    val n = minOf(avail, chunk.size.toLong()).toInt()
                    raf.seek(pos)
                    raf.readFully(chunk, 0, n)
                    pos += n
                    val count = n / 4
                    ByteBuffer.wrap(chunk, 0, n).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats, 0, count)
                    for (i in 0 until count) { val a = kotlin.math.abs(floats[i]); if (a > peak) peak = a }
                    val g = gainFor(peak)
                    for (i in 0 until count) floats[i] = (floats[i] * g).coerceIn(-1f, 1f)
                    track.write(floats, 0, count, AudioTrack.WRITE_BLOCKING)
                }
            }
            if (!stop && player === Thread.currentThread()) {
                // Let the last buffer play out before the track is released.
                Thread.sleep(300)
            }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }
}
