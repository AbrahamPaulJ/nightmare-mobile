package com.abrah.nightmare.npu

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐⭐ **Keep audio** on Motion transfer (the user's ask, 2026-10-27: "keep original clip's audio, you can match by
 * frames"): the clip covers exactly [startUs] to [startUs] + its own length of the driving video, at any frame
 * rate and with Smooth motion too (2x the frames at 2x the rate is the same span). So the driving video's audio
 * samples over that span are copied into the clip as they are, no re-encode, next to its video samples.
 *
 * ⚠ To the audio frame (AAC: ~21 ms): a sample is kept when it STARTS inside the span.
 */
object AudioMux {

    /** ⚠ Pure: whether an audio sample at [sampleUs] belongs to a span starting at [startUs] and [lengthUs] long. */
    fun inSpan(sampleUs: Long, startUs: Long, lengthUs: Long): Boolean = sampleUs >= startUs && sampleUs < startUs + lengthUs

    /**
     * ⭐ [clip] with [source]'s audio over [startUs] for the clip's length, written over [clip]. False (and
     * [clip] untouched) when the source has no audio track or anything fails: a clip without sound beats no clip.
     */
    fun mux(context: Context, clip: File, source: Uri, startUs: Long, log: (String) -> Unit): Boolean {
        val tmp = File(clip.parentFile, clip.name + ".audio")
        val audio = MediaExtractor()
        val video = MediaExtractor()
        return try {
            audio.setDataSource(context, source, null)
            val at = (0 until audio.trackCount).firstOrNull {
                audio.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: run { log("  keep audio: the driving video has no sound"); return false }
            video.setDataSource(clip.absolutePath)
            val vt = (0 until video.trackCount).first {
                video.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            audio.selectTrack(at)
            video.selectTrack(vt)
            val vf = video.getTrackFormat(vt)
            val af = audio.getTrackFormat(at)
            val lengthUs = if (vf.containsKey(MediaFormat.KEY_DURATION)) vf.getLong(MediaFormat.KEY_DURATION) else 0L
            val muxer = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var copied = 0
            try {
                val v = muxer.addTrack(vf)
                val a = muxer.addTrack(af)
                muxer.start()
                val buf = ByteBuffer.allocate(4 shl 20)
                val info = MediaCodec.BufferInfo()
                while (true) {
                    val len = video.readSampleData(buf, 0)
                    if (len < 0) break
                    val key = video.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                    info.set(0, len, video.sampleTime, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    muxer.writeSampleData(v, buf, info)
                    video.advance()
                }
                audio.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                while (true) {
                    val len = audio.readSampleData(buf, 0)
                    if (len < 0) break
                    val t = audio.sampleTime
                    if (t >= startUs + lengthUs) break
                    if (inSpan(t, startUs, lengthUs)) {
                        info.set(0, len, t - startUs, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                        muxer.writeSampleData(a, buf, info)
                        copied++
                    }
                    audio.advance()
                }
                muxer.stop()
            } finally {
                runCatching { muxer.release() }
            }
            check(tmp.renameTo(clip) || (tmp.copyTo(clip, overwrite = true).exists() && tmp.delete())) { "could not write ${clip.name}" }
            log("  keep audio: $copied sound frames over ${"%.1f".format(lengthUs / 1e6)} s")
            true
        } catch (e: Exception) {
            tmp.delete()
            log("  keep audio failed (${e.message ?: e.javaClass.simpleName}); the clip has no sound")
            false
        } finally {
            audio.release()
            video.release()
        }
    }
    /** ⭐ A soundtrack as 16-bit PCM: [samples] interleaved by channel. */
    class Pcm(val rate: Int, val channels: Int, val samples: ShortArray) {
        val seconds: Double get() = samples.size.toDouble() / channels.coerceAtLeast(1) / rate.coerceAtLeast(1)
    }

    /**
     * ⚠ Pure: backend 050's soundtrack file ("NMA1", int32 LE sample rate and channels, int64 sample frames, then
     * float32 samples interleaved by channel) as 16-bit PCM, clipped to full scale. Null when it is not one.
     */
    fun readNma1(bytes: ByteArray): Pcm? {
        if (bytes.size < 20 || String(bytes, 0, 4, Charsets.US_ASCII) != "NMA1") return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.position(4)
        val rate = b.int
        val channels = b.int
        val frames = b.long
        if (rate <= 0 || channels !in 1..8 || frames < 0) return null
        val n = minOf(frames * channels, ((bytes.size - 20) / 4).toLong()).toInt()
        val out = ShortArray(n)
        for (i in 0 until n) out[i] = (b.float.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        return Pcm(rate, channels, out)
    }

    /**
     * ⭐⭐ MiniMax H3's soundtrack into [clip]: [pcm] (backend 050's NMA1) encoded to AAC-LC by the phone's encoder and
     * muxed beside the clip's video samples, which are copied as they are, written over [clip]. False (and [clip]
     * untouched) when anything fails: a clip without sound beats no clip, and the log says so.
     */
    fun muxPcm(clip: File, pcm: File, log: (String) -> Unit): Boolean {
        val sound = runCatching { readNma1(pcm.readBytes()) }.getOrNull()
            ?: run { log("  sound: the soundtrack file is not one"); return false }
        return muxPcm(clip, sound, log)
    }

    /** ⭐ The same with the soundtrack already in hand: a Music render's song ([com.abrah.nightmare.music.MusicNode]). */
    fun muxPcm(clip: File, sound: Pcm, log: (String) -> Unit): Boolean =
        muxSound(clip, sound.rate, sound.channels, sound.samples.size.toLong(), log) { into, from, n -> into.put(sound.samples, from.toInt(), n) }

    /** ⭐ The same from a WAV [FilmSound] wrote, read as the encoder takes it: a long film's sound never sits in memory. */
    internal fun muxWav(clip: File, wav: File, log: (String) -> Unit): Boolean {
        val t = FilmSound.wav(wav) ?: run { log("  sound: the film's sound file is not one"); return false }
        return java.io.RandomAccessFile(wav, "r").use { f ->
            muxSound(clip, t.rate, t.channels, t.frames * t.channels, log) { into, from, n ->
                val b = ByteArray(n * 2)
                f.seek(t.start + from * 2)
                f.readFully(b)
                into.put(ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer())
            }
        }
    }

    /** [samples] 16-bit samples of sound, interleaved by channel, into [clip]: [put] writes n of them from the given one on. */
    private fun muxSound(
        clip: File, rate: Int, channels: Int, samples: Long, log: (String) -> Unit, put: (java.nio.ShortBuffer, Long, Int) -> Unit,
    ): Boolean {
        val tmp = File(clip.parentFile, clip.name + ".audio")
        val video = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            video.setDataSource(clip.absolutePath)
            val vt = (0 until video.trackCount).first {
                video.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            video.selectTrack(vt)
            val vf = video.getTrackFormat(vt)
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AAC_BITRATE)
                // ⚠ 256 KB, not 16: each input buffer is a round trip to the codec service, and 30 s of 48 kHz stereo in
                // 16 KB buffers (~700) took 12 s whatever the wait (Music, S25, 2026-12-02).
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 256 shl 10)
            }
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also { codec = it }
            c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            // ⚠ All of it encoded before the muxer starts: the muxer needs the encoder's output format first.
            val packets = ArrayList<Pair<ByteArray, Long>>()
            var outFormat: MediaFormat? = null
            val info = MediaCodec.BufferInfo()
            var fed = 0L
            var inputDone = false
            while (true) {
                if (!inputDone) {
                    val ii = c.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = c.getInputBuffer(ii)!!
                        buf.clear()
                        val n = minOf((buf.capacity() / 2 / channels * channels).toLong(), samples - fed).toInt()
                        val pts = fed / channels * 1_000_000L / rate
                        if (n <= 0) {
                            c.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            put(buf.order(ByteOrder.nativeOrder()).asShortBuffer(), fed, n)
                            c.queueInputBuffer(ii, 0, n * 2, pts, 0)
                            fed += n
                        }
                    }
                }
                // ⚠⚠ Drain EVERY ready output on each pass, not one: an input buffer frees only once its AAC frames (1,024
                // samples each) are taken, so one frame per pass, then a 10 ms wait for an input buffer, encoded at
                // ~10 ms a frame: 13.6 s for a 30 s song, 29.9 s for 60 s (Music, S25, 2026-12-02). Only the drain after
                // end of stream waits.
                var eos = false
                while (true) {
                    val oi = c.dequeueOutputBuffer(info, if (inputDone) 10_000 else 0)
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { outFormat = c.outputFormat; continue }
                    if (oi < 0) break
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                        val ob = c.getOutputBuffer(oi)!!
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        packets += ByteArray(info.size).also { ob.get(it) } to info.presentationTimeUs
                    }
                    c.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { eos = true; break }
                }
                if (eos) break
            }
            val af = checkNotNull(outFormat) { "the AAC encoder gave no format" }
            val muxer = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                val v = muxer.addTrack(vf)
                val a = muxer.addTrack(af)
                muxer.start()
                val buf = ByteBuffer.allocate(4 shl 20)
                val vi = MediaCodec.BufferInfo()
                while (true) {
                    val len = video.readSampleData(buf, 0)
                    if (len < 0) break
                    val key = video.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                    vi.set(0, len, video.sampleTime, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    muxer.writeSampleData(v, buf, vi)
                    video.advance()
                }
                for ((bytes, us) in packets) {
                    buf.clear()
                    buf.put(bytes)
                    buf.flip()
                    vi.set(0, bytes.size, us, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    muxer.writeSampleData(a, buf, vi)
                }
                muxer.stop()
            } finally {
                runCatching { muxer.release() }
            }
            check(tmp.renameTo(clip) || (tmp.copyTo(clip, overwrite = true).exists() && tmp.delete())) { "could not write ${clip.name}" }
            log("  sound: ${"%.1f".format(samples.toDouble() / channels / rate)} s at ${rate / 1000} kHz, ${if (channels == 2) "stereo" else "$channels channels"}")
            true
        } catch (e: Exception) {
            tmp.delete()
            log("  sound failed (${e.message ?: e.javaClass.simpleName}); the clip has no sound")
            false
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            video.release()
        }
    }

    private const val AAC_BITRATE = 192_000
    /**
     * ⭐ Part [part]'s soundtrack ([pcm], backend 050's NMA1) joined to the film's ([into], float32 interleaved). A later part's frame 0
     * repeats the clip's last frame and is dropped ([WanVideoNode]'s parts), so its sound begins at that frame, the film's [firstFrame]
     * (0 for part 1), OVER the end of what is there: the old sound fades out while the new one comes in at once ([mixInto]).
     * ⚠ By the picture's place, never after the sound that is there: MiniMax H3 makes its sound in 25 ms steps, so 56 frames (2333.3 ms)
     * come with 2325.0 ms of it and 22, 73 or 124 with 8.3 ms too much. Put end to end, ten parts were 75 ms out of step.
     * ⚠ Those samples were cut until 1.6.489: a word that began in them lost its first sound (the "f" of "favourite", 2026-12-27).
     * ⭐ The new part begins with near silence: the room tone from before the join is added over it ([JoinTone]).
     *
     * ⭐ [again] pictures above 0: the part goes on from the latents of the one before ([WanParts.HELD]), so its first [again] pictures, from
     * [firstFrame] on, are the film's last ones and BOTH hold the same sound there. The old one stays until [CROSS_S] before its end and
     * goes over in a straight line, the two adding to 1: faded as above it was up to 6 dB louder for a moment. No tone: there is no hole.
     * ⚠ That sound begins at a 25 ms step of the engine, not at the picture ([heldStart]): laid by the picture it was 8.3 ms off itself.
     *
     * ⚠ [fmt] holds "rate channels frames part framesBefore" of what [into] holds, written last. A run stopped anywhere in here, or before
     * the caller marked the part as done, joins it again: [into] is trimmed back, and its end put back as it was before the mix ([tailOf]).
     */
    fun appendPart(pcm: File, into: File, fmt: File, firstFrame: Int, fps: Int, part: Int, again: Int = 0) {
        val bytes = pcm.readBytes()
        if (bytes.size < 20 || String(bytes, 0, 4, Charsets.US_ASCII) != "NMA1") return
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.position(4)
        val rate = b.int
        val channels = b.int
        val frames = minOf(b.long, ((bytes.size - 20) / 4 / channels.coerceAtLeast(1)).toLong())
        val perSecond = fps.coerceAtLeast(1)
        fun at(picture: Int) = (rate.toLong() * picture + perSecond / 2) / perSecond
        val start = if (again > 0) heldStart(firstFrame, perSecond, rate) else at(firstFrame)
        val was = runCatching { fmt.readText().trim().split(' ').map { it.toLong() } }.getOrDefault(emptyList())
        val held = (if (was.getOrNull(3) == part.toLong()) was.getOrNull(4) else was.getOrNull(2)) ?: 0L
        // ⚠ The sound that is there can end before the last picture does (56 frames: 8.3 ms) or after it: over at the earlier of the two.
        val lap = ((if (again > 0) minOf(held, at(firstFrame + again)) else held) - start).coerceIn(0L, frames)
        // Where in the shared stretch the old sound begins to go.
        val stays = if (again > 0) (lap - (rate * CROSS_S).toLong()).coerceAtLeast(0) else 0L
        val frame = channels * 4
        val tail = tailOf(into)
        java.io.RandomAccessFile(into, "rw").use { f ->
            fun read(from: Long, frames: Long) = ByteArray((frames * frame).toInt()).also { f.seek(from * frame); f.readFully(it) }
            f.setLength(held * frame)
            // ⚠ Joined before: its end first goes back to what it was, so that everything below sees what it saw the first time.
            val kept = readTail(tail, held)?.takeIf { it.size <= held * frame }
            if (kept != null) {
                f.seek(held * frame - kept.size); f.write(kept)
                f.fd.sync()
            }
            val pastFrom = (start - JoinTone.before(rate)).coerceAtLeast(0)
            val past = FloatArray(((start - pastFrom) * channels).toInt())
            if (held > pastFrom) floats(read(pastFrom, minOf(held, start) - pastFrom), 0).copyInto(past)
            val tone = if (again > 0) null else JoinTone.of(past, floats(bytes, 20, (minOf(frames, JoinTone.after(rate).toLong()) * channels).toInt()), rate, channels)
            // ⚠ The tone comes in before the join: the end that is kept begins there too.
            val from = (start + stays - (tone?.lead ?: 0)).coerceAtLeast(0)
            if (held > from) read(from, held - from).let { if (kept?.size != it.size) writeTail(tail, held, it) }
            if (lap > 0) {
                val end = read(start + stays, lap - stays)
                if (again > 0) crossInto(end, bytes, 20 + (stays * frame).toInt(), channels) else mixInto(end, bytes, 20, rate, channels)
                f.seek((start + stays) * frame); f.write(end)
            }
            // ⚠ A gap before it (the part before had no sound, or less of it) is silence; an old end past this part's is cut.
            f.setLength((start + lap) * frame)
            f.seek((start + lap) * frame)
            f.write(bytes, 20 + (lap * frame).toInt(), ((frames - lap) * frame).toInt())
            if (tone != null) {
                val under = read(from, minOf(start - tone.lead + tone.frames, start + frames) - from)
                val b = ByteBuffer.wrap(under).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until under.size / frame) for (c in 0 until channels) {
                    val k = (i * channels + c) * 4
                    b.putFloat(k, b.getFloat(k) + tone.at(from + i - start, c))
                }
                f.seek(from * frame); f.write(under)
            }
            f.fd.sync()
        }
        fmt.writeText("$rate $channels ${start + frames} $part $held")
    }

    /** [n] little-endian float32 samples of [bytes] from [at] on. */
    private fun floats(bytes: ByteArray, at: Int, n: Int = (bytes.size - at) / 4): FloatArray =
        FloatArray(n).also { ByteBuffer.wrap(bytes, at, n * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }

    /** ⚠ Pure: [end]'s float32 samples fade out in a straight line, 1 to 0, and [next]'s from [at] on are added, whole after [FADE_IN_S]. */
    internal fun mixInto(end: ByteArray, next: ByteArray, at: Int, rate: Int, channels: Int) {
        val a = ByteBuffer.wrap(end).order(ByteOrder.LITTLE_ENDIAN)
        val b = ByteBuffer.wrap(next).order(ByteOrder.LITTLE_ENDIAN)
        val n = end.size / 4 / channels
        for (i in 0 until n) {
            val out = if (n > 1) 1f - i.toFloat() / (n - 1) else 1f
            val come = (i / (rate * FADE_IN_S)).coerceAtMost(1f)
            for (c in 0 until channels) {
                val k = (i * channels + c) * 4
                a.putFloat(k, a.getFloat(k) * out + b.getFloat(at + k) * come)
            }
        }
    }

    /** ⚠ Pure: [end]'s float32 samples go over into [next]'s from [at] on in a straight line, the two always adding to 1. */
    internal fun crossInto(end: ByteArray, next: ByteArray, at: Int, channels: Int) {
        val a = ByteBuffer.wrap(end).order(ByteOrder.LITTLE_ENDIAN)
        val b = ByteBuffer.wrap(next).order(ByteOrder.LITTLE_ENDIAN)
        val n = end.size / 4 / channels
        for (i in 0 until n) {
            val come = (i + 0.5f) / n
            for (c in 0 until channels) {
                val k = (i * channels + c) * 4
                a.putFloat(k, a.getFloat(k) * (1f - come) + b.getFloat(at + k) * come)
            }
        }
    }

    /** ⚠ Pure: the sample a part that goes on from latents begins at, by the engine's own rule (`lround(frame * 40 / fps)` steps of 25 ms). */
    internal fun heldStart(firstFrame: Int, fps: Int, rate: Int): Long =
        Math.round(firstFrame * SOUND_STEPS / fps.toDouble()) * rate / SOUND_STEPS.toInt()

    /** MiniMax H3's sound latents a second. */
    private const val SOUND_STEPS = 40.0

    /** 50 ms from one part's sound into the next one's where both hold the same ([appendPart]). */
    private const val CROSS_S = 0.05

    /** ⚠ 3 ms: no click where a part begins loud, and short enough for the first sound of a word. */
    internal const val FADE_IN_S = 0.003f

    /**
     * ⭐ The end of [into] as it was before the last join mixed over it: int64 frames held then, and the samples up to there. ⚠ Any length: one
     * an older version kept is shorter, it had no room tone before the join.
     */
    internal fun tailOf(into: File) = File(into.path + ".tail")

    private fun readTail(tail: File, held: Long): ByteArray? {
        val t = runCatching { tail.readBytes() }.getOrNull()?.takeIf { it.size > 8 } ?: return null
        return if (ByteBuffer.wrap(t).order(ByteOrder.LITTLE_ENDIAN).long == held) t.copyOfRange(8, t.size) else null
    }

    /** ⚠ Whole or not there, and on the disk before the caller mixes: a half one would be mixed over a second time. */
    private fun writeTail(tail: File, held: Long, end: ByteArray) {
        val tmp = File(tail.path + ".tmp")
        java.io.FileOutputStream(tmp).use { o ->
            o.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(held).array())
            o.write(end)
            o.fd.sync()
        }
        tail.delete()
        check(tmp.renameTo(tail)) { "could not write ${tail.name}" }
    }

    /** ⭐ A new film: nothing of an earlier one's sound stays. */
    fun forgetParts(into: File, fmt: File) {
        into.delete()
        fmt.delete()
        tailOf(into).delete()
    }

    /** ⭐ The joined parts' soundtrack ([appendPart]) as one NMA1 file at [out], or null when no part had sound. */
    fun finishParts(into: File, fmt: File, out: File): File? {
        val f = runCatching { fmt.readText().trim().split(' ').map { it.toLong() } }.getOrNull() ?: return null
        if (f.size < 3 || !into.isFile) return null
        val (rate, channels, frames) = f
        val head = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        head.put("NMA1".toByteArray(Charsets.US_ASCII)).putInt(rate.toInt()).putInt(channels.toInt()).putLong(frames)
        out.outputStream().use { o ->
            o.write(head.array())
            into.inputStream().use { i -> i.copyTo(o) }
        }
        forgetParts(into, fmt)
        return out
    }
}
