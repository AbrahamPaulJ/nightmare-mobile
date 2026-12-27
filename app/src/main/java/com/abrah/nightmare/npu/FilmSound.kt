package com.abrah.nightmare.npu

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.abrah.nightmare.music.MusicAudio
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException

/**
 * ⭐⭐ **A chain's film keeps its sound.** [FilmJoin] joins pictures only, so a clip continued from another one's last frame had none at
 * all. After the join the film so far's sound and the new part's are laid on one track, each at its own pictures, with silence where one has none.
 *
 * ⭐ A clip's sound is also kept beside it as a WAV ([keptOf]), and the next join reads that, not the MP4. ⚠ Not only for quality: Android's
 * AAC encoder puts its start-up samples (2,048 with the platform's own) before the sound and the MP4 does not say so. Read back and
 * encoded again at every join, the first clip's sound would come that much later each time.
 *
 * ⚠ Everything goes through files, a block at a time: minutes of sound never sit in memory.
 */
object FilmSound {

    /** Sound frames read or written at a time. */
    private const val BLOCK = 8192

    /** ⚠ The highest rate a film's sound is written at. */
    private const val MAX_RATE = 48_000

    /** 16-bit or float32 PCM in [file] from byte [start] on, interleaved by channel. */
    internal class Track(val file: File, val start: Long, val rate: Int, val channels: Int, val frames: Long, val float: Boolean)

    /** ⭐ Where [clip]'s sound is kept, beside it: it goes with the clip when temp files are cleaned. */
    internal fun keptOf(clip: File) = File(clip.path + ".wav")

    /** ⚠ A name [ClipFrames.stale] clears after a day, should the app be killed in the middle. */
    private fun scratch(clip: File, what: String) = File(clip.parentFile, "wan_${what}_${clip.name}.audio")

    /**
     * ⚠ Pure: what a film's name is made of. With sound it differs, so a film an older version made silent is made again, and so is a
     * silent one whose pictures had another rate than the new part's ([otherRate]): encoded again, it played at the wrong speed.
     * ⚠ The number is the way the sounds are laid ([lay]): change it with them, or the film made the old way is served.
     */
    fun keyOf(film: File, part: File, sound: Boolean, otherRate: Boolean = false): String =
        film.name + "\u0000" + part.name + if (sound) "\u0000sound=2" else if (otherRate) "\u0000time" else ""

    /** Whether [clip] has sound to bring into a film. */
    fun of(clip: File): Boolean = kept(clip) != null || hasTrack(clip)

    /** Whether the video file itself has a sound track. */
    fun hasTrack(clip: File): Boolean {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(clip.absolutePath)
            (0 until ex.trackCount).any { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        } catch (e: Exception) {
            false
        } finally {
            ex.release()
        }
    }

    /** ⭐ [pcm] (MiniMax H3's soundtrack, or null) kept beside [clip] for the clip that continues it. An older one never stays. */
    fun keep(clip: File, pcm: File?, log: (String) -> Unit) {
        val to = keptOf(clip)
        to.delete()
        try {
            val t = pcm?.let { nma1(it) } ?: return
            // ⚠ As long as it is: a join cuts it at its pictures.
            lay(t, null, Long.MAX_VALUE, 0L, t.frames * 1_000_000L / t.rate, to)
        } catch (e: Exception) {
            log("  sound: not kept for a clip that continues this one (${e.message ?: e.javaClass.simpleName})")
        }
    }

    /**
     * ⭐ The sound of [film], just joined from [prev] and [part] as [joined] says. False, with the film as it was, when neither can be
     * read or anything fails: a film without sound beats no film. ⚠ Only a Cancel ([stopped]) throws.
     */
    internal fun put(
        film: File, prev: File, part: File, joined: FilmJoin.Joined, stopped: () -> Boolean, log: (String) -> Unit,
        decode: (File, File) -> Boolean, mux: (File, File, (String) -> Unit) -> Boolean = AudioMux::muxWav,
    ): Boolean {
        val scratches = listOf(scratch(film, "before"), scratch(film, "part"))
        return try {
            val (old, next) = listOf(prev, part).zip(scratches).map { (clip, read) ->
                kept(clip) ?: if (!hasTrack(clip)) null else {
                    val t = if (decode(clip, read)) wav(read) else null
                    if (t == null) log("  sound: ${clip.name}'s could not be read, that part is silent")
                    t
                }
            }
            val to = keptOf(film)
            to.delete()
            lay(old, next, joined.partAtUs, joined.frameUs, joined.endUs, to, stopped) && mux(film, to, log)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("  sound failed (${e.message ?: e.javaClass.simpleName}); the film has no sound")
            false
        } finally {
            scratches.forEach { it.delete() }
        }
    }

    /** [put] with Android's decoder for a clip whose sound is only in its video file (Keep audio, or one an older version made). */
    fun put(
        context: Context, film: File, prev: File, part: File, joined: FilmJoin.Joined, stopped: () -> Boolean, log: (String) -> Unit,
    ): Boolean = put(film, prev, part, joined, stopped, log, { clip, wav -> MusicAudio.decodeToWav(context, Uri.fromFile(clip), wav, stopped) != null })

    /**
     * ⭐ No Android in it (tested on the JVM): [old] from the start and [next] from [partAtUs], [endUs] in all, as a 16-bit WAV at [out].
     * False, and no file, when neither has any sound. The higher rate (up to [MAX_RATE]) and the larger channel count win.
     *
     * ⚠ The rule of the parts of one clip ([AudioMux.appendPart]): the new sound begins at its own first picture, never after the sound
     * that is there. That picture stands where the film's last one was, so the old sound has one picture ([lapUs]) more: it fades out there
     * under the new one. What is longer than its pictures is cut, what is shorter is followed by silence. ⭐ A MiniMax H3 clip begins with near
     * silence: the room tone from before the join is added over it ([JoinTone]). Only H3's clips have a sound here, so [next] is always one.
     */
    internal fun lay(
        old: Track?, next: Track?, partAtUs: Long, lapUs: Long, endUs: Long, out: File, stopped: () -> Boolean = { false },
    ): Boolean {
        val all = listOfNotNull(old, next)
        if (all.isEmpty()) return false
        val rate = all.maxOf { it.rate }.coerceAtMost(MAX_RATE)
        val channels = all.maxOf { it.channels }.coerceAtMost(2)
        fun frameAt(us: Long) = if (us == Long.MAX_VALUE) us else (us * rate + 500_000L) / 1_000_000L
        val at = frameAt(partAtUs)
        val end = frameAt(endUs)
        val lap = (if (old == null) 0L else old.frames * rate / old.rate - at).coerceIn(0L, frameAt(lapUs))
        val tmp = scratch(out, "new")
        try {
            MusicAudio.WavSink(tmp, stopped).use { sink ->
                old?.let { Reader(it, rate) }.use { a ->
                    next?.let { Reader(it, rate) }.use { b ->
                        val tone = if (a == null || b == null) null else {
                            val from = (at - JoinTone.before(rate)).coerceAtLeast(0)
                            val heard = minOf(end - at, next!!.frames * rate / next.rate, JoinTone.after(rate).toLong()).coerceAtLeast(0)
                            JoinTone.of(
                                FloatArray(((at - from) * channels).toInt()) { a.at(from + it / channels, it % channels) },
                                FloatArray((heard * channels).toInt()) { b.at((it / channels).toLong(), it % channels) }, rate, channels,
                            )
                        }
                        var i = 0L
                        while (i < end) {
                            val n = minOf(BLOCK.toLong(), end - i).toInt()
                            val block = ByteBuffer.allocate(n * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
                            for (k in i until i + n) {
                                val into = k - at
                                val goes = when {
                                    into < 0 -> 1f
                                    into >= lap -> 0f
                                    lap > 1 -> 1f - into.toFloat() / (lap - 1)
                                    else -> 1f
                                }
                                val comes = when {
                                    into < 0 -> 0f
                                    into < lap -> (into / (rate * AudioMux.FADE_IN_S)).coerceAtMost(1f)
                                    else -> 1f
                                }
                                for (c in 0 until channels) {
                                    var v = 0f
                                    if (a != null && goes > 0f) v += a.at(k, c) * goes
                                    if (b != null && comes > 0f) v += b.at(into, c) * comes
                                    if (tone != null) v += tone.at(into, c)
                                    block.putShort((v.coerceIn(-1f, 1f) * 32767f).let { Math.round(it) }.toShort())
                                }
                            }
                            sink.write(block.array(), channels)
                            i += n
                        }
                    }
                }
                sink.finish(rate, channels)
            }
            check(tmp.renameTo(out)) { "could not write ${out.name}" }
            return true
        } finally {
            tmp.delete()
        }
    }

    private fun kept(clip: File): Track? = keptOf(clip).takeIf { it.isFile }?.let { f -> runCatching { wav(f) }.getOrNull() }

    /** A WAV this app wrote ([MusicAudio.WavSink]: 16-bit, a 44-byte header), or null when it holds no sound. */
    internal fun wav(f: File): Track? {
        val h = head(f, 44) ?: return null
        val rate = h.getInt(24)
        val channels = h.getShort(22).toInt()
        if (rate <= 0 || channels !in 1..2) return null
        return Track(f, 44L, rate, channels, (f.length() - 44) / (2 * channels), float = false).takeIf { it.frames > 0 }
    }

    /** ⭐ Backend 050's soundtrack file ([AudioMux.readNma1]), read where it is. */
    internal fun nma1(f: File): Track? {
        val h = head(f, 20) ?: return null
        if (String(h.array(), 0, 4, Charsets.US_ASCII) != "NMA1") return null
        val rate = h.getInt(4)
        val channels = h.getInt(8)
        if (rate <= 0 || channels !in 1..8) return null
        val frames = minOf(h.getLong(12), (f.length() - 20) / (4 * channels))
        return Track(f, 20L, rate, channels, frames, float = true).takeIf { it.frames > 0 }
    }

    private fun head(f: File, n: Int): ByteBuffer? {
        if (f.length() < n) return null
        val b = ByteArray(n)
        RandomAccessFile(f, "r").use { it.readFully(b) }
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    }

    /** [t] read at [rate], one block in memory; silence outside it. ⚠ A sound at another rate is read between its samples, in a straight line. */
    private class Reader(private val t: Track, private val rate: Int) : Closeable {
        private val f = RandomAccessFile(t.file, "r")
        private val frame = t.channels * if (t.float) 4 else 2
        private val bytes = ByteArray(BLOCK * frame)
        private val block = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        private var from = 0L
        private var held = 0

        fun at(i: Long, channel: Int): Float {
            // ⚠ A mono sound is on both sides.
            val c = channel.coerceAtMost(t.channels - 1)
            if (t.rate == rate) return own(i, c)
            val x = i * t.rate
            val a = own(x / rate, c)
            return a + (own(x / rate + 1, c) - a) * ((x % rate).toFloat() / rate)
        }

        private fun own(i: Long, c: Int): Float {
            if (i !in 0 until t.frames) return 0f
            if (i < from || i >= from + held) {
                val n = minOf(BLOCK.toLong(), t.frames - i).toInt()
                held = 0
                f.seek(t.start + i * frame)
                f.readFully(bytes, 0, n * frame)
                from = i
                held = n
            }
            val k = (i - from).toInt() * t.channels + c
            return if (t.float) block.getFloat(k * 4) else block.getShort(k * 2) / 32767f
        }

        override fun close() = f.close()
    }
}
