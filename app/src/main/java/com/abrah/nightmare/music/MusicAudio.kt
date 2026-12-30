package com.abrah.nightmare.music

import android.content.ContentValues
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.provider.MediaStore
import com.abrah.nightmare.npu.AudioMux
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * ⭐ The pure halves of a Music render ([MusicNode]): the request `ace-synth` reads, its WAV back as PCM, the waveform
 * the cover draws, and what its log lines mean. No Android in here, so the JVM tests cover all of it.
 */
object MusicAudio {

    /** ⭐ ACE-Step turbo's own settings (the upstream examples and every phone run in `docs/MUSIC.md`). */
    const val STEPS = 8

    /** ⭐ YuE2's own: 32 midpoint steps of its flow-matching NAR half (yue2.cpp `docs/ARCHITECTURE.md`, the request reference). */
    const val YUE_STEPS = 32

    /** ⭐ ACE-Music V1 Flash's own: 15 intervals of its AB3 flow solver (audio.cpp's `num_inference_steps` default). */
    const val FLASH_STEPS = 15

    /** ⚠ Pure: the node's steps, where 0 (the knob's default) means the model's own. */
    fun stepsFor(knob: Int?, yue: Boolean, flash: Boolean = false): Int =
        knob?.takeIf { it > 0 }?.coerceAtMost(STEPS_MAX) ?: if (flash) FLASH_STEPS else if (yue) YUE_STEPS else STEPS

    /** The steps knob's top: the turbo model is trained for 8; more refines a little and costs DiT time in proportion. */
    const val STEPS_MAX = 50

    /** ⭐ The saved MP3's bit rate: near transparent for most listeners, a seventh of the WAV's size. */
    const val MP3_KBPS = 192
    const val SHIFT = 3.0
    const val SAMPLE_RATE = 48_000

    /** What one render is asked for. ⚠ 0 bpm and an empty key leave them to the model. */
    data class Request(
        val caption: String,
        val lyrics: String,
        val seconds: Int,
        val seed: Long,
        val bpm: Int = 0,
        val key: String = "",
        val language: String = "",
        /** ⭐ Off: the lyrics go straight to the renderer, no planner (testers, Saved #8752: faster, less faithful). */
        val planner: Boolean = true,
        val steps: Int = STEPS,
        /** ⭐ The engine writes MP3 (its own encoder; Android has none), which is decoded for the clip and also saved. */
        val mp3: Boolean = false,
        /** ⭐ ACE-Step 1.5 XL turbo's DiT instead of the 2B ([MusicModel.XL_DIT]). */
        val xl: Boolean = false,
        /** ⭐ YuE2 3B instead of ACE-Step ([MusicModel.YUE_LM]): [planner] off skips its score ("cot": "off"). */
        val yue: Boolean = false,
        /**
         * ⭐ LoRAs by file name and strength (the node's picker, P2): ACE-Step's `ace-synth` takes ONE (`adapter`), so
         * only the first is sent ([requestJson]); YuE2 stacks them all (`adapters`). The files are given to the engine
         * as `--adapters <dir>` ([MusicNode]).
         */
        val loras: List<Pair<String, Double>> = emptyList(),
        /** ⭐ An imported model's file name ([MusicImports]): the DiT for ACE-Step, the backbone for YuE2. */
        val imported: String? = null,
        /** ⭐ YuE2's score (ABC, P4): non-empty replaces its planning stage. */
        val score: String = "",
        /** ⭐ YuE2's Cover (P4): a song's URI, transcribed into [score] before the run when no score was typed in. */
        val cover: String = "",
        /** ⭐ ACE-Music V1 Flash ([MusicModel.FLASH_FILE]): it plans tempo, key and structure itself. */
        val flash: Boolean = false,
    )

    /**
     * ⭐⭐ Where each part of Flash runs (flash-ci's `exec_plan`, `docs/MUSIC.md` §10): the LM's layers on HTP0 with its
     * embeddings and logits on the CPU (`split`, patch 005), the two text towers on the CPU at 4 threads (they have no HTP
     * path), the DiT and the decoder (`fused`, patch 004) on HTP0. Both may put the few ops ggml-hexagon lacks on the CPU,
     * but are REFUSED past 1 GFLOP of CPU work per evaluation: a CPU-only Flash DiT rebooted the S25 twice.
     * [lmOnCpu]: the whole LM on the CPU at 4 threads, the second try when it failed on the NPU ([MusicNode.flashLmRetry]).
     */
    fun flashExecPlan(lmOnCpu: Boolean = false): String =
        "{\"lm\":{" + (if (lmOnCpu) "\"backend\":\"cpu\"" else "\"impl\":\"split\"") + ",\"params\":{\"threads\":4}}," +
            "\"text_encoder\":{\"backend\":\"cpu\",\"params\":{\"threads\":4}}," +
            "\"dit\":{\"params\":{\"cpu_fallback\":true,\"threads\":4,\"max_cpu_gflop\":1}}," +
            "\"decoder\":{\"impl\":\"fused\",\"params\":{\"cpu_fallback\":true,\"threads\":4,\"max_cpu_gflop\":1}}}"

    /**
     * ⚠ Pure: audio.cpp's CLI arguments for one Flash song into [out] (a WAV): the description, the length, the steps,
     * the seed and the lyrics (none for an instrumental: the engine then sings "[Instrumental]"), the best device (HTP0)
     * with [flashExecPlan], its parts loaded one after another (patch 003). No tempo, key or score: Flash plans them itself and its request has no field for them.
     */
    fun flashArgs(r: Request, model: String, out: String, threads: Int, lmOnCpu: Boolean = false): List<String> = buildList {
        add("--task"); add("gen")
        add("--family"); add("ace_music")
        add("--model"); add(model)
        add("--text"); add(r.caption.trim())
        add("--request-option"); add("duration_sec=${r.seconds}")
        add("--request-option"); add("num_inference_steps=${r.steps.coerceIn(1, STEPS_MAX)}")
        val words = r.lyrics.trim()
        if (words.isNotEmpty() && words != INSTRUMENTAL) { add("--request-option"); add("lyrics=$words") }
        // ⚠ The engine's seed is a u32.
        add("--seed"); add((r.seed and 0xFFFF_FFFFL).toString())
        add("--backend"); add("best")
        add("--threads"); add(threads.coerceIn(1, 4).toString())
        add("--session-option"); add("exec_plan=" + flashExecPlan(lmOnCpu))
        add("--session-option"); add("sequential_modules=true")
        add("--out"); add(out)
    }

    /**
     * ⭐⭐ Words to sing need the planner LM's audio codes first: without them the DiT turns lyrics into noise, on the
     * HTP and the CPU alike (2026-12-02, S25: the Music flow's lyrics, seeds 42 to 46, every 0.3 s slice at -10 dB,
     * entropy 0.89 against 0.4 to 0.8 for music; with bpm, key, language or none). An instrumental renders from the
     * DiT alone (entropy 0.40, 50 dB of dynamics).
     */
    fun needsPlanner(r: Request): Boolean = r.planner && r.lyrics.trim().let { it.isNotEmpty() && it != INSTRUMENTAL }

    /**
     * ⚠ Pure: the planner's memory in tokens for [r] (`--max-seq`), reserved in full before it starts: 0.22 GB per 1024 for
     * the 0.6B, so the engine's own 8192 took 1.8 GB whatever the song. It holds the prompt (a token is at least a byte,
     * plus ~256 of template) and what follows it: up to 2048 tokens of plan, or 5 codes a second and 100 spare.
     */
    fun plannerSeq(r: Request): Int {
        val prompt = r.caption.encodeToByteArray().size + r.lyrics.encodeToByteArray().size + 256
        val need = prompt + maxOf(2048, r.seconds * 5 + 100)
        return ((need + 1023) / 1024 * 1024).coerceIn(3072, 8192)
    }

    /**
     * ⚠⚠ Pure: YuE2's memory in tokens for [r] (`--max-seq`), reserved in full before it starts, 112 KB a token and twice that
     * with no score (its guidance keeps a second set). Left out, the engine takes the model's whole 24576: 2.7 GB, or 5.4 GB,
     * beside 3.8 GB of weights, for a song of any length (a tester's 11 GB phone closed the app). It must hold the prompt
     * (a token is at least a byte, plus 256 of template), the score (yue2.cpp's budget of 4096 when it writes one), and the
     * song twice over, as codes and as frames, 25 a second each: less, and the song is rendered in chunks.
     */
    fun yueSeq(r: Request): Int {
        val prompt = r.caption.encodeToByteArray().size + r.lyrics.encodeToByteArray().size + 256
        val score = if (r.score.isNotBlank()) r.score.encodeToByteArray().size else if (r.planner) YUE_SCORE_TOKENS else 0
        val need = prompt + score + 2 * 25 * r.seconds + 64
        return ((need + 1023) / 1024 * 1024).coerceIn(2048, YUE_CONTEXT)
    }

    /** ⚠ Pure: the RAM [yueSeq] reserves: 28 layers of keys and values, 8 heads of 128 in fp16; two sets with no score. */
    fun yueCacheBytes(r: Request): Long = yueSeq(r) * 114_688L * (if (r.planner || r.score.isNotBlank()) 1 else 2)

    /** yue2.cpp's budget for a score it writes (`YUE2_ABC_SAMPLING`), and YuE2's whole context. */
    private const val YUE_SCORE_TOKENS = 4096
    private const val YUE_CONTEXT = 24_576

    /** ⭐ What an empty lyrics box means: an instrumental, the tag ACE-Step is trained on. */
    const val INSTRUMENTAL = "[Instrumental]"

    /**
     * ⚠ Pure: the request file for [r], WAV out (16-bit) so the app can mux it without an MP3 decoder. [lmFile] names the
     * planner LM, which `ace-lm` reads ([needsPlanner]); `ace-synth` ignores it.
     */
    fun requestJson(r: Request, ditFile: String, lmFile: String? = null): String {
        val fields = buildList {
            if (lmFile != null) add("lm_model" to str(lmFile))
            add("synth_model" to str(ditFile))
            add("caption" to str(r.caption.trim()))
            add("lyrics" to str(r.lyrics.trim().ifEmpty { INSTRUMENTAL }))
            add("duration" to r.seconds.toString())
            if (r.bpm > 0) add("bpm" to r.bpm.toString())
            if (r.key.isNotBlank()) add("keyscale" to str(r.key.trim()))
            if (r.language.isNotBlank()) add("vocal_language" to str(r.language.trim()))
            add("seed" to r.seed.toString())
            // ⚠ The planner draws from its own seed: left out, `ace-lm` picks a random one and the same seed sang another song.
            if (lmFile != null) add("lm_seed" to r.seed.toString())
            add("inference_steps" to r.steps.coerceIn(1, STEPS_MAX).toString())
            add("guidance_scale" to "1.0")
            add("shift" to String.format(Locale.ROOT, "%.1f", SHIFT))
            add("output_format" to str(if (r.mp3) "mp3" else "wav16"))
            if (r.mp3) add("mp3_bitrate" to MP3_KBPS.toString())
            r.loras.firstOrNull()?.let { (name, scale) ->
                add("adapter" to str(name))
                add("adapter_scale" to String.format(Locale.ROOT, "%.2f", scale))
            }
        }
        return fields.joinToString(",\n", "{\n", "\n}\n") { (k, v) -> "  \"$k\": $v" }
    }

    /**
     * ⚠ Pure: yue2.cpp's request (`docs/ARCHITECTURE.md` of yue2.cpp): the description as its style tags, the lyrics,
     * the length, one seed for the tokens and the noise, the flow-matching steps, and the score on or off.
     */
    fun yueRequestJson(r: Request): String {
        val fields = buildList {
            add("style" to str(r.caption.trim()))
            add("lyrics" to str(r.lyrics.trim()))
            // ⭐ A score of the user's is sung as written (`abc`); it needs a symbolic stage, so the planner switch
            // does not turn it off.
            if (r.score.isNotBlank()) add("abc" to str(r.score.trim()))
            add("cot" to str(if (r.planner || r.score.isNotBlank()) "full" else "off"))
            add("duration" to r.seconds.toString())
            add("lm_seed" to r.seed.toString())
            add("seed" to r.seed.toString())
            add("steps" to r.steps.coerceIn(1, STEPS_MAX).toString())
            add("output_format" to str(if (r.mp3) "mp3" else "wav16"))
            if (r.mp3) add("mp3_bitrate" to MP3_KBPS.toString())
            if (r.loras.isNotEmpty()) {
                add("adapters" to r.loras.joinToString(", ", "[", "]") { (name, scale) ->
                    "{\"name\": ${str(name)}, \"scale\": ${String.format(Locale.ROOT, "%.2f", scale)}}"
                })
            }
        }
        return fields.joinToString(",\n", "{\n", "\n}\n") { (k, v) -> "  \"$k\": $v" }
    }

    /** ⭐ The key picker's "let the model choose". */
    const val AUTO_KEY = "auto"

    /** ⭐ The keys offered: the 12 usual spellings, major and minor, all inside the 70 the model was trained on. */
    val KEYS: List<String> = listOf(AUTO_KEY) +
        listOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B").flatMap { listOf("$it major", "$it minor") }

    private val KEY_RE = Regex("""^\s*([A-Ga-g])\s*([#b♯♭]?)\s*(maj|major|min|minor|m)?\s*$""")

    /**
     * ⚠ Pure: [s] as a key the model was trained on (`metadata-fsm.h`: A to G, natural, sharp or flat, major or minor), or
     * "" for the model to choose. The engine forces whatever it is given into the plan unchecked, so text from an older
     * flow's free box ("c minor", "Am", "sad") is spelled the model's way or dropped. A bare note is major.
     */
    fun keyOf(s: String?): String {
        val m = KEY_RE.matchEntire(s.orEmpty()) ?: return ""
        val note = m.groupValues[1].uppercase()
        val acc = when (m.groupValues[2]) { "♯" -> "#"; "♭" -> "b"; else -> m.groupValues[2] }
        val mode = when (m.groupValues[3]) { "min", "minor", "m" -> "minor"; else -> "major" }
        return "$note$acc $mode"
    }

    /** ⚠ Pure: [s] as a JSON string, every control character escaped. */
    fun str(s: String): String = buildString {
        append('"')
        for (c in s) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c < ' ' -> append(String.format(Locale.ROOT, "\\u%04x", c.code))
            else -> append(c)
        }
        append('"')
    }

    /**
     * ⚠ Pure: a 16-bit PCM WAV as [AudioMux.Pcm], or null when it is not one. Walks the chunks, so a `LIST` or `fact`
     * chunk before `data` is skipped rather than read as sound.
     */
    fun readWav(bytes: ByteArray): AudioMux.Pcm? {
        if (bytes.size < 12 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" || String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE") return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var rate = 0
        var channels = 0
        var bits = 0
        var format = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val len = b.getInt(pos + 4).toLong() and 0xffffffffL
            val body = pos + 8
            if (id == "fmt " && len >= 16 && body + 16 <= bytes.size) {
                format = b.getShort(body).toInt() and 0xffff
                channels = b.getShort(body + 2).toInt()
                rate = b.getInt(body + 4)
                bits = b.getShort(body + 14).toInt()
            } else if (id == "data") {
                if (format != 1 || bits != 16 || channels !in 1..8 || rate <= 0) return null
                val avail = (minOf(len, (bytes.size - body).toLong()) / 2).toInt()
                val n = avail - avail % channels
                val out = ShortArray(n)
                b.position(body)
                b.asShortBuffer().get(out, 0, n)
                return AudioMux.Pcm(rate, channels, out)
            }
            // ⚠ A chunk is padded to an even length.
            val next = body.toLong() + len + (len and 1L)
            if (next > bytes.size) return null
            pos = next.toInt()
        }
        return null
    }

    /**
     * ⚠ Pure: [columns] levels (0..1) across [pcm], each its slice's RMS over every channel, the quietest slice 0 and
     * the loudest 1: the cover's waveform. ⚠ RMS, not peaks: a mastered song peaks at full scale in nearly every slice (the
     * first in-app song: max -0.0 dB, mean -10.1 dB), and peak bars were one flat block. Silence gives zeros.
     */
    fun peaks(pcm: AudioMux.Pcm, columns: Int): FloatArray {
        val out = FloatArray(columns)
        val frames = pcm.samples.size / pcm.channels.coerceAtLeast(1)
        if (frames == 0 || columns <= 0) return out
        for (c in 0 until columns) {
            val from = (c.toLong() * frames / columns).toInt() * pcm.channels
            val to = (((c + 1).toLong() * frames / columns).toInt() * pcm.channels).coerceAtMost(pcm.samples.size)
            var sum = 0.0
            for (i in from until to) {
                val v = pcm.samples[i].toDouble()
                sum += v * v
            }
            out[c] = if (to > from) kotlin.math.sqrt(sum / (to - from)).toFloat() else 0f
        }
        // ⚠ Stretched between the quietest and loudest slice: compressed music keeps its RMS within a few dB, and
        // RMS scaled to the loudest alone was still a near-flat block (seed 43, 2026-12-02).
        val top = out.maxOrNull() ?: 0f
        val low = out.minOrNull() ?: 0f
        if (top > low) for (c in out.indices) out[c] = ((out[c] - low) / (top - low)).coerceIn(0f, 1f)
        else if (top > 0f) out.fill(1f)
        return out
    }

    /** ⚠ Pure: the cover clip's frames for [seconds] of sound at [fps], so the picture lasts as long as the song. */
    fun frames(seconds: Double, fps: Int): Int = kotlin.math.ceil(seconds * fps).toInt().coerceAtLeast(1)

    /** ⚠ Pure: how many cores a Linux cpu list names ("0-1,4-5" is 4); 0 when it cannot be read. */
    fun cpuCount(list: String): Int = runCatching {
        list.trim().split(',').filter { it.isNotBlank() }.sumOf { part ->
            val ends = part.trim().split('-').map { it.trim().toInt() }
            if (ends.size == 1) 1 else ends[1] - ends[0] + 1
        }
    }.getOrDefault(0)

    /** ⚠ Pure: `m:ss`. */
    fun clock(seconds: Int): String = String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)

    /** Where a render is, read off one line of `ace-synth`'s log. */
    sealed interface Stage {
        /** The planner LM: 1 writes the song's plan (tempo, key, a fuller caption), 2 its audio codes. */
        data class Planning(val phase: Int) : Stage
        data object Encoding : Stage
        /** ⭐ YuE2 writing its score. ⚠ No count: its `n/m` is against a budget it nearly always stops short of. */
        data object Scoring : Stage
        /** ⭐ Flash's LM writing the music itself, 25 tokens a second of song (flash-ci patch 008). */
        data class Melody(val token: Int, val total: Int) : Stage
        data class Composing(val step: Int, val total: Int) : Stage
        data class Decoding(val tiles: Int) : Stage
        data object Writing : Stage
    }

    private val STEP = Regex("""^\[DiT] Step (\d+)/(\d+)""")
    private val FLASH_PROGRESS = Regex("""^\[ace_music\.progress] (music|dit) (\d+)/(\d+)""")
    /** ⭐ yue2.cpp's `nar.h` and `generate.h`: the sound's steps, and the song's tokens against its length. */
    private val YUE_STEP = Regex("""^\[NAR] Step (\d+)/(\d+)""")
    private val YUE_TOKENS = Regex("""^\[AR] Semantic (\d+)/(\d+)""")
    private val TILES = Regex("""^\[VAE] Tiled decode: (\d+) tiles""")

    /** ⚠ Pure: the [Stage] a log line starts, or null for every other line. */
    fun stageOf(line: String): Stage? {
        val t = line.trim()
        STEP.find(t)?.let { return Stage.Composing(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
        FLASH_PROGRESS.find(t)?.let {
            val (what, n, of) = it.destructured
            return if (what == "dit") Stage.Composing(n.toInt(), of.toInt()) else Stage.Melody(n.toInt(), of.toInt())
        }
        YUE_STEP.find(t)?.let { return Stage.Composing(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
        YUE_TOKENS.find(t)?.let { return Stage.Melody(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
        TILES.find(t)?.let { return Stage.Decoding(it.groupValues[1].toInt()) }
        return when {
            t.startsWith("[LM-Phase1]") -> Stage.Planning(1)
            t.startsWith("[LM-Phase2]") -> Stage.Planning(2)
            t.startsWith("[Load] TextEncoder") || t.startsWith("[ace_music.memory] text towers loaded") -> Stage.Encoding
            // ⚠ With its bracket: at launch Flash prints "decoder -> HTP0 …" and "decoder tile 128 frames …", which are no stage (the
            // run said "rendering the sound" for its first seconds, 1.6.424).
            t.startsWith("[ace_music.placement] decoder (") -> Stage.Decoding(1)
            t.startsWith("[AR] Score ") -> Stage.Scoring
            t.startsWith("[AR] Semantic prefill") -> Stage.Melody(0, 0)
            // ⚠ Not "[WAV] Read buffer": a cover's transcription opens with it, and said "writing the song".
            t.startsWith("[WAV] Wrote") || t.startsWith("[MP3] Encoding") || t.startsWith("[MP3] Wrote") -> Stage.Writing
            else -> null
        }
    }

    /** ⭐ An audio file (the engine's MP3) decoded to 16-bit PCM for the clip, with Android's own decoder. Null on failure. */
    fun decode(file: File): AudioMux.Pcm? = decodeWith { it.setDataSource(file.absolutePath) }

    /** What [decodeToWav] wrote: the decoder's [rate] and [channels], and the song's length. */
    class Decoded(val rate: Int, val channels: Int, val seconds: Double)

    /**
     * ⭐ A picked Cover song ([uri]: any audio Android reads, or a video's sound) decoded straight into [wav], a 16-bit WAV
     * the transcriber reads ([WavSink]). Null when Android cannot decode it. ⚠⚠ Review music-7: it was decoded into memory
     * first, three or four copies of it, so a 20 min video's sound (230 MB of PCM) ran out of memory and was then reported
     * as an unreadable format. Now nothing of the song is held, and an OutOfMemoryError is not taken for a bad file.
     * ⚠ [stopped] (the run's Cancel) ends it with a CancellationException, the half-written file deleted. A full phone throws too
     * ([com.abrah.nightmare.CustomModels.outOfStorage]): it was told as an unreadable format, "try an MP3", about an MP3.
     */
    fun decodeToWav(context: Context, uri: android.net.Uri, wav: File, stopped: () -> Boolean = { false }): Decoded? =
        intoWav(wav, stopped) { onPcm -> decodeStream({ it.setDataSource(context, uri, null) }, onPcm) }

    /** ⭐ No Android in it (tested on the JVM): [decodeToWav] over any [decode], which hands on its PCM and returns the rate and channels. */
    internal fun intoWav(wav: File, stopped: () -> Boolean, decode: ((ByteArray, Int) -> Unit) -> Pair<Int, Int>): Decoded? {
        var sink: WavSink? = null
        var kept = false
        try {
            val s = WavSink(wav, stopped).also { sink = it }
            val (rate, channels) = decode { b, ch -> s.write(b, ch) }
            s.finish(rate, channels)
            if (s.dataBytes <= 0) return null
            kept = true
            return Decoded(rate, channels, s.dataBytes.toDouble() / (2 * channels.coerceIn(1, 2)) / rate.coerceAtLeast(1))
        } catch (e: java.util.concurrent.CancellationException) {
            // ⚠ Not a song that cannot be read: the run was stopped.
            throw e
        } catch (e: Exception) {
            if (com.abrah.nightmare.CustomModels.outOfStorage(e)) throw e
            return null
        } finally {
            if (!kept) { runCatching { sink?.close() }; wav.delete() }
        }
    }

    /**
     * ⭐ No Android in it (tested on the JVM): 16-bit PCM written to [file] as it comes, then its 44-byte header once the
     * length is known ([finish]), so a long song never sits in memory ([decodeToWav]). ⚠ Past two channels the first two
     * are kept, as [wavBytes] does.
     */
    internal class WavSink(private val file: File, private val stopped: () -> Boolean = { false }) : java.io.Closeable {
        private val out = java.io.BufferedOutputStream(java.io.FileOutputStream(file), 1 shl 16).apply { write(ByteArray(44)) }

        var dataBytes = 0L
            private set

        /** One decoder buffer of interleaved 16-bit [channels]-channel PCM. */
        fun write(pcm: ByteArray, channels: Int) {
            // ⭐ A film's sound is minutes of decoding and over a gigabyte of WAV: Cancel left it going to its end.
            if (stopped()) throw java.util.concurrent.CancellationException("cancelled")
            val inCh = channels.coerceAtLeast(1)
            val ch = inCh.coerceAtMost(2)
            val b = if (inCh == ch) pcm else {
                val frames = pcm.size / (inCh * 2)
                ByteArray(frames * ch * 2).also { o -> for (f in 0 until frames) System.arraycopy(pcm, f * inCh * 2, o, f * ch * 2, ch * 2) }
            }
            out.write(b)
            dataBytes += b.size
        }

        /** Closes the file and writes its header for [rate] and [channels], the decoder's last format. */
        fun finish(rate: Int, channels: Int) {
            out.close()
            java.io.RandomAccessFile(file, "rw").use { it.write(wavHeader(rate, channels.coerceIn(1, 2), dataBytes)) }
        }

        override fun close() = out.close()
    }

    /** ⚠ Pure: a 16-bit PCM WAV's 44-byte header for [data] bytes of sound (sizes as unsigned 32-bit, capped). */
    internal fun wavHeader(rate: Int, ch: Int, data: Long): ByteArray {
        fun u32(v: Long) = v.coerceIn(0L, 0xFFFF_FFFFL).toInt()
        val b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(u32(36 + data)).put("WAVE".toByteArray(Charsets.US_ASCII))
        b.put("fmt ".toByteArray(Charsets.US_ASCII)).putInt(16).putShort(1).putShort(ch.toShort()).putInt(rate)
            .putInt(rate * ch * 2).putShort((ch * 2).toShort()).putShort(16)
        b.put("data".toByteArray(Charsets.US_ASCII)).putInt(u32(data))
        return b.array()
    }

    /**
     * ⭐ The picker's types for a Cover song: any audio, a video's sound track, and Ogg files that some providers
     * label `application/ogg`. [SongPicker][com.abrah.nightmare.canvas.SongPicker] launches with these.
     */
    val COVER_MIMES = arrayOf("audio/*", "video/*", "application/ogg")

    /**
     * ⚠ Pure: whether a song whose first bytes are [head] is a WAV. The engine's reader (`wav.h`, `read_wav_buf`) takes
     * RIFF/WAVE only, and only some kinds of it ([engineReadsWav]), so everything else (MP3, AAC, Ogg, FLAC, a video) is
     * decoded to a WAV first: the tester's MP3s failed with "Not a valid WAV buffer".
     */
    fun isWav(head: ByteArray): Boolean =
        head.size >= 12 && String(head, 0, 4, Charsets.US_ASCII) == "RIFF" && String(head, 8, 4, Charsets.US_ASCII) == "WAVE"

    /** How much of a song [engineReadsWav] looks at: past the `bext` and `JUNK` chunks a recorder writes before `fmt `. */
    const val WAV_HEAD = 4096

    /**
     * ⚠ Pure: whether the engine's reader takes the WAV that starts with [head] ([WAV_HEAD] bytes): PCM16, PCM24 or float32, plain or
     * extensible (`wav.h`). An 8-bit, 32-bit integer or ADPCM one was sent as it is and refused ("Unsupported: format=..."), though
     * Android decodes it like any other song. ⚠ True when `fmt ` is not in [head]: the engine then looks for itself.
     */
    fun engineReadsWav(head: ByteArray): Boolean {
        if (!isWav(head)) return false
        val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12L
        while (pos + 24 <= head.size) {
            val at = pos.toInt()
            val len = b.getInt(at + 4).toLong() and 0xffffffffL
            if (String(head, at, 4, Charsets.US_ASCII) == "fmt ") {
                var format = b.getShort(at + 8).toInt() and 0xffff
                val bits = b.getShort(at + 22).toInt() and 0xffff
                // Extensible: the real format is the first two bytes of its GUID.
                if (format == 0xfffe && len >= 40 && at + 34 <= head.size) format = b.getShort(at + 32).toInt() and 0xffff
                return (format == 1 && (bits == 16 || bits == 24)) || (format == 3 && bits == 32)
            }
            pos += 8 + len + (len and 1L)
        }
        return true
    }

    /**
     * ⚠ Pure: [pcm] as a 16-bit PCM WAV for the engines. ⚠ More than two channels (a video's 5.1) keeps the first two:
     * the engines' reader reads only those.
     */
    fun wavBytes(pcm: AudioMux.Pcm): ByteArray {
        val inCh = pcm.channels.coerceAtLeast(1)
        val ch = inCh.coerceAtMost(2)
        val frames = pcm.samples.size / inCh
        val data = frames * ch * 2
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put(wavHeader(pcm.rate, ch, data.toLong()))
        for (f in 0 until frames) for (c in 0 until ch) b.putShort(pcm.samples[f * inCh + c])
        return b.array()
    }

    private fun decodeWith(source: (MediaExtractor) -> Unit): AudioMux.Pcm? = runCatching {
        val out = java.io.ByteArrayOutputStream()
        val (rate, channels) = decodeStream(source) { b, _ -> out.write(b) }
        val b = ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples = ShortArray(b.remaining()).also { b.get(it) }
        AudioMux.Pcm(rate, channels, samples).takeIf { samples.isNotEmpty() }
    }.getOrNull()

    /**
     * ⚠ Pure: one decoder buffer in [encoding] ([AudioFormat]'s ENCODING_PCM_*) as little-endian 16-bit PCM. Android hands high-resolution
     * sound on as it is, a .mov's 24-bit track or a 32-bit float one among it: read as 16-bit it was noise, and twice as long for
     * float. ⚠ An encoding this does not know throws, so the song is refused and never read as noise.
     */
    internal fun to16Bit(pcm: ByteArray, encoding: Int): ByteArray {
        if (encoding == AudioFormat.ENCODING_PCM_16BIT) return pcm
        val width = when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 1
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 4
            else -> throw IllegalArgumentException("sound in an encoding this app cannot read ($encoding)")
        }
        val n = pcm.size / width
        val src = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        val out = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) {
            val at = i * width
            val v = when (encoding) {
                // Unsigned, silence at 128.
                AudioFormat.ENCODING_PCM_8BIT -> ((pcm[at].toInt() and 0xFF) - 128) shl 8
                AudioFormat.ENCODING_PCM_24BIT_PACKED -> src.getShort(at + 1).toInt()
                AudioFormat.ENCODING_PCM_32BIT -> src.getInt(at) shr 16
                else -> (src.getFloat(at).coerceIn(-1f, 1f) * 32767f).toInt()
            }
            out.putShort(v.toShort())
        }
        return out.array()
    }

    /**
     * Android's decoder over [source]'s first audio track: [onPcm] gets each output buffer's 16-bit PCM and the channel
     * count it is in. Returns the last sample rate and channel count. ⚠ Throws on failure.
     */
    private fun decodeStream(source: (MediaExtractor) -> Unit, onPcm: (ByteArray, Int) -> Unit): Pair<Int, Int> {
        val ex = MediaExtractor()
        try {
            source(ex)
            val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(fmt, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var inDone = false
                // ⚠ The decoder's own format says how its samples are written; no key means 16-bit ([to16Bit]).
                fun encodingOf(f: MediaFormat) =
                    if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                var encoding = AudioFormat.ENCODING_PCM_16BIT
                while (true) {
                    if (!inDone) {
                        val ii = codec.dequeueInputBuffer(10_000)
                        if (ii >= 0) {
                            val buf = codec.getInputBuffer(ii)!!
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inDone = true
                            } else {
                                codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val oi = codec.dequeueOutputBuffer(info, 10_000)
                    if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        codec.outputFormat.let { rate = it.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = it.getInteger(MediaFormat.KEY_CHANNEL_COUNT); encoding = encodingOf(it) }
                    } else if (oi >= 0) {
                        val buf = codec.getOutputBuffer(oi)!!
                        val bytes = ByteArray(info.size)
                        buf.position(info.offset); buf.get(bytes)
                        onPcm(to16Bit(bytes, encoding), channels)
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
            return rate to channels
        } finally {
            ex.release()
        }
    }

    /** ⭐ Whether [publishMp3] put [displayName] there and it is there still. ⚠ An app sees its own rows without a permission. */
    fun mp3Saved(context: Context, displayName: String): Boolean = runCatching {
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Audio.Media._ID),
            MediaStore.Audio.Media.DISPLAY_NAME + " = ?", arrayOf(displayName), null,
        )?.use { it.count > 0 }
    }.getOrNull() ?: false

    /** ⭐ The MP3 into the phone's Music/Nightmare folder (MediaStore: an app cannot write there by path since Android 10). */
    fun publishMp3(context: Context, mp3: File, displayName: String, log: (String) -> Unit) {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/Nightmare")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: error("MediaStore refused the MP3")
        // ⚠ A failed copy deletes its pending row (as ImageSaver.insert does): it is hidden from every player, for days.
        try {
            resolver.openOutputStream(uri).use { os ->
                checkNotNull(os) { "could not open $uri" }
                mp3.inputStream().use { it.copyTo(os) }
            }
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        log("MP3 saved, ${mp3.length() / 1024} KB -> Music/Nightmare/$displayName")
    }
}
