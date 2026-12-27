package com.abrah.nightmare.npu

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.util.Log
import java.io.File
import java.nio.ByteBuffer

/**
 * ⭐⭐ **A chain of clips becomes one film** (GitHub #29, the user's call 2026-10-15: "the chain carries
 * it"). A video node started from the previous node's `last_frame` joins that node's film and its own
 * part, so the last node of a chain hands the output the whole film.
 *
 * ⭐ The join frame appears ONCE: the part's first frame IS the film's last (it was the start
 * picture), so the film's last frame is dropped. Dropping the last sample is safe in a stream
 * with no B-frames (nothing refers to it); dropping the part's first would break its IDR.
 *
 * ⭐ Lossless when it can be: both files come from the same encoder at the same size, so the
 * samples are copied as they are. ⚠ Only when their codec headers (`csd-0`, `csd-1`) match and
 * neither stream reorders frames; otherwise the film is RE-ENCODED from decoded frames
 * ([VideoWriter.encode]), never muxed into a stream a player would misdecode.
 */
object FilmJoin {

    private const val TAG = "FilmJoin"

    /** ⚠ Frames decoded at a time on the re-encode path: 8 at 1280x704 is ~29 MB. */
    private const val BATCH = 8

    /** ⭐ A film's frame count, for one made by an earlier Run. */
    fun frames(f: File): Int = MediaMetadataRetriever().let { r ->
        try {
            r.setDataSource(f.absolutePath)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull() ?: 0
        } finally {
            runCatching { r.release() }
        }
    }

    /**
     * ⭐ A film's frame rate, rounded, or null if it cannot be read: a chain continues at its film's rate (a smoothed
     * film is twice the model's, [WanVideoNode.SMOOTH]).
     */
    fun fpsOf(f: File): Int? = MediaMetadataRetriever().let { r ->
        try {
            r.setDataSource(f.absolutePath)
            val n = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull()
            val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            if (n == null || ms == null || n <= 0 || ms <= 0) null else Math.round(n * 1000.0 / ms).toInt()
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    /** ⭐ A film's first frame: its poster. */
    fun firstFrame(f: File): Bitmap? = MediaMetadataRetriever().let { r ->
        try {
            r.setDataSource(f.absolutePath)
            r.getFrameAtIndex(0)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    /**
     * ⭐ What a join made: the film's frame count, and whether the samples were copied. For its sound ([FilmSound]): when the part's
     * first picture shows, how long one picture lasts, and the film's length.
     */
    data class Joined(val frames: Int, val copied: Boolean, val partAtUs: Long, val frameUs: Long, val endUs: Long)

    /**
     * Joins [film] and [part] into [out]: the film without its last frame, then all of the part. [keepTime]: a film at another rate than
     * [fps] keeps its speed when it is encoded again ([pictures]): silent, it only played too fast or too slow, and its sound could not stay with it.
     */
    fun join(
        film: File, part: File, out: File, fps: Int, log: (String) -> Unit = { Log.i(TAG, it) },
        isCancelled: () -> Boolean = { false }, keepTime: Boolean = false,
    ): Joined {
        val tmp = File(out.parentFile, out.name + ".part")
        tmp.delete()
        val copied = runCatching { copySamples(film, part, tmp, fps) }.getOrElse { e ->
            log("  join: copying failed (${e.message}); re-encoding")
            null
        }
        val joined = copied ?: reencode(film, part, tmp, fps, log, isCancelled, keepTime)
        check(tmp.renameTo(out) || (tmp.copyTo(out, overwrite = true).exists() && tmp.delete())) { "could not write ${out.name}" }
        return joined
    }

    private class Track(val extractor: MediaExtractor, val format: MediaFormat) {
        fun csd(key: String): ByteBuffer? = if (format.containsKey(key)) format.getByteBuffer(key) else null
    }

    private fun open(f: File): Track {
        val ex = MediaExtractor()
        // ⚠ Released on a throw here too (an unreadable file): it leaked a native extractor per try.
        try { ex.setDataSource(f.absolutePath) } catch (e: Exception) { ex.release(); throw e }
        val i = (0 until ex.trackCount).firstOrNull {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        } ?: run { ex.release(); error("no video track in ${f.name}") }
        ex.selectTrack(i)
        return Track(ex, ex.getTrackFormat(i))
    }

    /** ⚠ Every sample's time, in DECODE order; a stream that is not increasing has B-frames. */
    private fun times(t: Track): List<Long> {
        val out = ArrayList<Long>()
        t.extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        while (true) {
            val ts = t.extractor.sampleTime
            if (ts < 0) break
            out += ts
            t.extractor.advance()
        }
        t.extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        return out
    }

    private fun copySamples(film: File, part: File, out: File, fps: Int): Joined? {
        val a = open(film)
        val b = try { open(part) } catch (e: Exception) { a.extractor.release(); throw e }
        try {
            if (a.format.getString(MediaFormat.KEY_MIME) != b.format.getString(MediaFormat.KEY_MIME)) return null
            if (a.csd("csd-0") != b.csd("csd-0") || a.csd("csd-1") != b.csd("csd-1")) return null
            if (a.format.getInteger(MediaFormat.KEY_WIDTH) != b.format.getInteger(MediaFormat.KEY_WIDTH) ||
                a.format.getInteger(MediaFormat.KEY_HEIGHT) != b.format.getInteger(MediaFormat.KEY_HEIGHT)
            ) return null
            val ta = times(a)
            val tb = times(b)
            if (ta.size < 2 || tb.isEmpty()) return null
            if (ta.zipWithNext().any { (x, y) -> y <= x } || tb.zipWithNext().any { (x, y) -> y <= x }) return null
            val frameUs = 1_000_000L / fps
            val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                val track = muxer.addTrack(a.format)
                muxer.start()
                val size = maxOf(
                    if (a.format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) a.format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0,
                    if (b.format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) b.format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0,
                    4 shl 20,
                )
                val buf = ByteBuffer.allocate(size)
                val info = MediaCodec.BufferInfo()
                fun copy(t: Track, count: Int, shiftUs: Long) {
                    var n = 0
                    while (n < count) {
                        val len = t.extractor.readSampleData(buf, 0)
                        if (len < 0) break
                        val sync = t.extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                        info.set(0, len, t.extractor.sampleTime + shiftUs, if (sync) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        muxer.writeSampleData(track, buf, info)
                        t.extractor.advance()
                        n++
                    }
                }
                copy(a, ta.size - 1, 0L)
                // The part starts one frame after the film's last KEPT frame.
                val partAt = ta[ta.size - 2] + frameUs
                copy(b, tb.size, partAt - tb[0])
                muxer.stop()
                return Joined(ta.size - 1 + tb.size, copied = true, partAt, frameUs, partAt + tb.last() - tb[0] + frameUs)
            } finally {
                runCatching { muxer.release() }
            }
        } finally {
            a.extractor.release()
            b.extractor.release()
        }
    }

    /** ⭐ Frames [from] onward of a clip, a few at a time, in order ([BATCH]). */
    private class Frames(f: File) : AutoCloseable {
        private val r = MediaMetadataRetriever().also { m ->
            try { m.setDataSource(f.absolutePath) } catch (e: Exception) { runCatching { m.release() }; throw e }
        }
        val count = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull() ?: 0
        private var start = -1
        private var held: List<Bitmap> = emptyList()
        fun at(i: Int): Bitmap {
            if (i !in start until start + held.size) {
                start = i
                held = r.getFramesAtIndex(i, minOf(BATCH, count - i))
            }
            return held[i - start]
        }
        override fun close() { runCatching { r.release() } }
    }

    /**
     * ⚠ Pure: which of a film's pictures shows at each step of [fps], for pictures shown at [timesUs]. The last one is left out: the part's
     * first stands there. At the film's own rate that is every picture once; MiniMax H3's 24 fps in a 32 fps film shows every third one twice.
     */
    internal fun pictures(timesUs: List<Long>, fps: Int): IntArray {
        val ts = timesUs.sorted()
        val keep = ts.size - 1
        val n = Math.round((ts[keep] - ts[0]) * fps / 1e6).toInt()
        var j = 0
        return IntArray(n) { i ->
            // ⚠ A quarter of a step late: a time rounded by a microsecond is still its own picture.
            val t = ts[0] + ((i + 0.25) * 1e6 / fps).toLong()
            while (j + 1 < keep && ts[j + 1] <= t) j++
            j
        }
    }

    private fun reencode(
        film: File, part: File, out: File, fps: Int, log: (String) -> Unit, isCancelled: () -> Boolean, keepTime: Boolean,
    ): Joined {
        Frames(film).use { a ->
            Frames(part).use { b ->
                check(a.count >= 2 && b.count >= 1) { "cannot read the frames to join" }
                val shown = if (!keepTime) null else runCatching {
                    val t = open(film)
                    try { times(t) } finally { t.extractor.release() }
                }.getOrNull()?.takeIf { it.size == a.count }?.let { pictures(it, fps) }
                val keep = shown?.size ?: (a.count - 1)
                val total = keep + b.count
                val first = a.at(0)
                // ⚠ Cancellable like every other encode: the join was the one caller that passed none.
                VideoWriter.encode(total, first.width, first.height, fps, out, log, isCancelled) { i ->
                    if (i < keep) a.at(shown?.get(i) ?: i) else b.at(i - keep)
                }
                return Joined(total, copied = false, keep * 1_000_000L / fps, 1_000_000L / fps, total * 1_000_000L / fps)
            }
        }
    }
}
