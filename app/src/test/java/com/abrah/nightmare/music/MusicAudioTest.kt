package com.abrah.nightmare.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MusicAudioTest {

    private fun wav(rate: Int, channels: Int, samples: ShortArray, extraChunk: Boolean = false): ByteArray {
        val extra = if (extraChunk) 8 + 5 + 1 else 0
        val b = ByteBuffer.allocate(44 + extra + samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + extra + samples.size * 2).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate)
            .putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
        if (extraChunk) b.put("LIST".toByteArray()).putInt(5).put(byteArrayOf(1, 2, 3, 4, 5, 0))
        b.put("data".toByteArray()).putInt(samples.size * 2)
        samples.forEach { b.putShort(it) }
        return b.array()
    }

    @Test
    fun `a 16-bit wav reads back as its samples, past an odd-sized chunk`() {
        val s = shortArrayOf(1, -2, 300, -400, 32767, -32768)
        for (extra in listOf(false, true)) {
            val pcm = MusicAudio.readWav(wav(48_000, 2, s, extra))!!
            assertEquals(48_000, pcm.rate)
            assertEquals(2, pcm.channels)
            assertEquals(s.toList(), pcm.samples.toList())
            assertEquals(3.0 / 48_000, pcm.seconds, 1e-9)
        }
    }

    @Test
    fun `not a wav, or not 16-bit pcm, is null`() {
        assertNull(MusicAudio.readWav("ID3 not a wav file".toByteArray()))
        val w = wav(48_000, 2, shortArrayOf(1, 2))
        w[34] = 24 // bits per sample
        assertNull(MusicAudio.readWav(w))
    }

    @Test
    fun `the request carries the song and escapes what a user types`() {
        val j = MusicAudio.requestJson(
            MusicAudio.Request("lofi \"chill\" beat", "[Verse]\nline one\\two", 30, 42L, bpm = 90, key = "A minor"), "dit.gguf",
        )
        assertTrue(j, "\"caption\": \"lofi \\\"chill\\\" beat\"" in j)
        assertTrue(j, "\"lyrics\": \"[Verse]\\nline one\\\\two\"" in j)
        assertTrue(j, "\"duration\": 30" in j)
        assertTrue(j, "\"bpm\": 90" in j)
        assertTrue(j, "\"keyscale\": \"A minor\"" in j)
        assertTrue(j, "\"seed\": 42" in j)
        assertTrue(j, "\"output_format\": \"wav16\"" in j)
        assertTrue(j, "\"synth_model\": \"dit.gguf\"" in j)
    }

    @Test
    fun `empty lyrics are an instrumental, and auto tempo and key are left out`() {
        val j = MusicAudio.requestJson(MusicAudio.Request("ambient pads", "  ", 10, 1L), "d.gguf")
        assertTrue(j, "\"lyrics\": \"[Instrumental]\"" in j)
        assertFalse(j, "bpm" in j)
        assertFalse(j, "keyscale" in j)
    }

    @Test
    fun `control characters in a caption are escaped`() {
        assertEquals("\"a\\u0001b\\tc\"", MusicAudio.str("a\u0001b\tc"))
    }

    @Test
    fun `levels are each slice's loudness against the loudest`() {
        val pcm = com.abrah.nightmare.npu.AudioMux.Pcm(4, 1, shortArrayOf(0, 16384, 0, 0, -32767, 0, 0, 0))
        val p = MusicAudio.peaks(pcm, 4)
        assertEquals(0.5f, p[0], 0.001f)
        assertEquals(0f, p[1], 0.001f)
        assertEquals(1f, p[2], 0.001f)
        assertEquals(0f, p[3], 0.001f)
    }

    @Test
    fun `the cover lasts as long as the song`() {
        assertEquals(120, MusicAudio.frames(30.0, 4))
        assertEquals(121, MusicAudio.frames(30.1, 4))
        assertEquals("3:00", MusicAudio.clock(180))
        assertEquals("0:07", MusicAudio.clock(7))
    }

    @Test
    fun `the engine's log lines name its stages`() {
        assertEquals(MusicAudio.Stage.Encoding, MusicAudio.stageOf("[Load] TextEncoder backend: HTP0 (CPU threads: 8)"))
        assertEquals(MusicAudio.Stage.Composing(3, 8), MusicAudio.stageOf("[DiT] Step 3/8 t=0.900"))
        assertEquals(MusicAudio.Stage.Decoding(12), MusicAudio.stageOf("[VAE] Tiled decode: 12 tiles (chunk=512, overlap=64, stride=384)"))
        assertNull(MusicAudio.stageOf("[DiT] Graph: 1937 nodes"))
        assertEquals(MusicAudio.Stage.Planning(1), MusicAudio.stageOf("[LM-Phase1] Prefill 766ms, 100 tokens, N=1, CFG=1.00"))
        assertEquals(MusicAudio.Stage.Planning(2), MusicAudio.stageOf("[LM-Phase2] Decode 18348ms"))
    }

    @Test
    fun `a cpu list counts its cores`() {
        assertEquals(4, MusicAudio.cpuCount("0-1,4-5"))
        assertEquals(8, MusicAudio.cpuCount("\t0-7\n"))
        assertEquals(3, MusicAudio.cpuCount("0,2,5"))
        assertEquals(0, MusicAudio.cpuCount("garbage"))
    }

    @Test
    fun `a key is spelled the model's way or left to it`() {
        assertEquals("C major", MusicAudio.keyOf("C major"))
        assertEquals("A minor", MusicAudio.keyOf("am"))
        assertEquals("Eb minor", MusicAudio.keyOf("Ebm"))
        assertEquals("F# minor", MusicAudio.keyOf("f♯ min"))
        assertEquals("Bb major", MusicAudio.keyOf("Bb"))
        assertEquals("", MusicAudio.keyOf(MusicAudio.AUTO_KEY))
        assertEquals("", MusicAudio.keyOf("sad"))
        assertEquals("", MusicAudio.keyOf("Cmaj7"))
        assertEquals("", MusicAudio.keyOf(null))
        // Every key offered is one the model knows, as offered.
        for (k in MusicAudio.KEYS.drop(1)) assertEquals(k, MusicAudio.keyOf(k))
        assertEquals(25, MusicAudio.KEYS.size)
    }

    /** ⭐ The same seed gives the same song: the planner draws from the song's seed, not from a random one of its own. */
    @Test
    fun theSeedReachesThePlannerToo() {
        val r = MusicNode.requestOf(mapOf("lyrics" to "la la", "seed" to "42"), "pop")
        assertTrue(MusicAudio.requestJson(r, "dit.gguf", "lm.gguf").contains("\"lm_seed\": 42,"))
        assertTrue(MusicAudio.requestJson(r.copy(seed = 43), "dit.gguf", "lm.gguf").contains("\"lm_seed\": 43,"))
        assertFalse(MusicAudio.requestJson(r, "dit.gguf").contains("lm_seed"))
    }

    /** ⭐ The planner's memory follows the song: it holds the prompt and the longest plan, and never passes the engine's 8192. */
    @Test
    fun plannerMemoryHoldsThePromptAndThePlan() {
        val short = MusicNode.requestOf(mapOf("lyrics" to "la la", "seconds" to "30"), "pop")
        assertEquals(3072, MusicAudio.plannerSeq(short))
        val words = "x".repeat(2000)
        val long = MusicNode.requestOf(mapOf("lyrics" to words, "seconds" to "180"), "pop")
        assertEquals(5120, MusicAudio.plannerSeq(long))
        assertTrue(MusicAudio.plannerSeq(long) >= words.length + 2048)
        // Cyrillic is two bytes a letter, and its tokens are counted by the byte.
        assertTrue(MusicAudio.plannerSeq(long.copy(lyrics = "\u0436".repeat(2000))) > MusicAudio.plannerSeq(long))
        assertEquals(8192, MusicAudio.plannerSeq(long.copy(lyrics = "x".repeat(20_000))))
    }

    /** ⭐ YuE2's memory follows the song too: prompt, score and the song twice over, never its whole 24576 for a short one. */
    @Test
    fun yueMemoryHoldsThePromptTheScoreAndTheSongTwice() {
        val r = MusicAudio.Request("pop", "la la", 30, 1L)
        assertEquals(6144, MusicAudio.yueSeq(r))
        // With no score there are two sets of it, so nothing is reserved for one.
        assertEquals(2048, MusicAudio.yueSeq(r.copy(planner = false)))
        val typed = r.copy(planner = false, score = "x".repeat(5000))
        assertTrue(MusicAudio.yueSeq(typed) >= 5000 + 2 * 25 * 30)
        val long = r.copy(seconds = 180, lyrics = "\u0436".repeat(1000))
        assertTrue(MusicAudio.yueSeq(long) >= 2000 + 4096 + 2 * 25 * 180)
        assertEquals(24576, MusicAudio.yueSeq(r.copy(lyrics = "x".repeat(40_000))))
    }

    @Test
    fun `words to sing go through the planner, an instrumental does not`() {
        val sung = MusicAudio.Request("pop", "[Verse]\nla la", 30, 1L)
        assertTrue(MusicAudio.needsPlanner(sung))
        assertTrue("\"lm_model\": \"lm.gguf\"" in MusicAudio.requestJson(sung, "d.gguf", "lm.gguf"))
        assertFalse(MusicAudio.needsPlanner(sung.copy(lyrics = "  ")))
        assertFalse(MusicAudio.needsPlanner(sung.copy(lyrics = MusicAudio.INSTRUMENTAL)))
        assertFalse("lm_model" in MusicAudio.requestJson(sung, "d.gguf"))
    }

    @Test
    fun `a node's request takes its knobs and keeps them in range`() {
        val r = MusicNode.requestOf(mapOf("lyrics" to "la", "seconds" to "60", "seed" to "7", "bpm" to "12", "key" to "C major"), "pop")
        assertEquals(60, r.seconds)
        assertEquals(7L, r.seed)
        // ⭐ Review knob-parity-8: 12 ran as Auto while the slider said 12; it runs at the slowest tempo taken now.
        assertEquals(MusicNode.BPM_MIN, r.bpm)
        assertEquals("C major", r.key)
        assertEquals(30, MusicNode.requestOf(emptyMap(), "pop").seconds)
    }

    @Test
    fun `jni names are unique lib so names`() {
        assertEquals("libace_synth.so", MusicEngine.jniName("ace-synth"))
        assertEquals("libace_lm.so", MusicEngine.jniName("ace-lm"))
        assertEquals("libace_ggml-htp-v79.so", MusicEngine.jniName("libggml-htp-v79.so"))
        assertEquals(MusicEngine.FILES.size, MusicEngine.FILES.map { MusicEngine.jniName(it.first) }.toSet().size)
    }

    @Test
    fun `HTP0 only where the engine carries the chip's skel`() {
        assertEquals("HTP0", MusicNode.deviceFor(79))
        assertEquals("HTP0", MusicNode.deviceFor(73))
        assertEquals("CPU", MusicNode.deviceFor(69))
        assertEquals("CPU", MusicNode.deviceFor(85))
        assertEquals("CPU", MusicNode.deviceFor(0))
    }

    /** ⭐ Testers' controls (Saved #8752-8754): no planner, the steps, MP3 out. */
    @Test
    fun plannerStepsAndMp3ReachTheRequest() {
        val sung = MusicAudio.Request("pop", "[Verse]\nhello", 30, 1)
        assertTrue(MusicAudio.needsPlanner(sung))
        assertFalse(MusicAudio.needsPlanner(sung.copy(planner = false)))
        val node = MusicNode.requestOf(mapOf("lyrics" to "la", "planner" to "false", "steps" to "12", "mp3" to "true"), "pop")
        assertFalse(node.planner)
        assertEquals(12, node.steps)
        assertTrue(node.mp3)
        val json = MusicAudio.requestJson(node, "dit.gguf")
        assertTrue(json.contains("\"inference_steps\": 12"))
        assertTrue(json.contains("\"output_format\": \"mp3\""))
        assertTrue(json.contains("\"mp3_bitrate\": 192"))
        val plain = MusicAudio.requestJson(MusicNode.requestOf(emptyMap(), "pop"), "dit.gguf")
        assertTrue(plain.contains("\"inference_steps\": 8") && plain.contains("\"wav16\""))
        assertEquals(MusicAudio.STEPS_MAX, MusicNode.requestOf(mapOf("steps" to "999"), "pop").steps)
    }

    /** ⭐ The knobs follow the exact model (the user, 2026-12-09). */
    @Test
    fun eachModelGetsItsOwnStepsAndKnobs() {
        assertEquals(MusicAudio.STEPS, MusicNode.requestOf(mapOf("model" to "xl"), "pop").steps)
        assertEquals(MusicAudio.YUE_STEPS, MusicNode.requestOf(mapOf("model" to "yue2"), "pop").steps)
        assertEquals(MusicAudio.YUE_STEPS, MusicNode.requestOf(mapOf("model" to "yue2", "steps" to "0"), "pop").steps)
        assertEquals(12, MusicNode.requestOf(mapOf("model" to "yue2", "steps" to "12"), "pop").steps)
        assertTrue(MusicAudio.yueRequestJson(MusicNode.requestOf(mapOf("model" to "yue2"), "pop")).contains("\"steps\": 32"))
        assertEquals(setOf(MusicNode.BPM, MusicNode.KEY), MusicNode.unusedKnobs("yue2"))
        // ⭐ ACE-Step has no score or cover (P4): YuE2's alone.
        assertEquals(setOf(MusicNode.SCORE, MusicNode.COVER), MusicNode.unusedKnobs("turbo"))
        // ⭐ XL takes no LoRA either (the owner, 2026-12-24): [MusicXlLoraTest].
        assertEquals(setOf(MusicNode.SCORE, MusicNode.COVER, com.abrah.nightmare.SdSampler.LORAS), MusicNode.unusedKnobs("xl"))
        assertEquals("YuE2 3B", MusicNode.modelLabel("yue2"))
        assertEquals("ACE-Step 1.5 XL", MusicNode.modelLabel("xl"))
    }

    @Test
    fun `ACE-Step sends one LoRA as adapter, YuE2 stacks them as adapters`() {
        val ace = MusicNode.requestOf(mapOf("loras" to "a.safetensors@0.8, b.safetensors"), "pop")
        assertEquals(listOf("a.safetensors" to 0.8), ace.loras)
        val json = MusicAudio.requestJson(ace, "dit.gguf")
        assertTrue(json, json.contains("\"adapter\": \"a.safetensors\"") && json.contains("\"adapter_scale\": 0.80"))
        val yue = MusicNode.requestOf(mapOf("model" to "yue2", "loras" to "a.safetensors@0.8, b.safetensors"), "pop")
        assertEquals(2, yue.loras.size)
        val yj = MusicAudio.yueRequestJson(yue)
        assertTrue(yj, yj.contains("\"adapters\": [{\"name\": \"a.safetensors\", \"scale\": 0.80}, {\"name\": \"b.safetensors\", \"scale\": 1.00}]"))
        assertFalse(MusicAudio.requestJson(MusicNode.requestOf(emptyMap(), "pop"), "dit.gguf").contains("adapter"))
    }

    @Test
    fun `a YuE2 score is sung as written, and needs the symbolic stage even with the planner off`() {
        val r = MusicNode.requestOf(mapOf("model" to "yue2", "planner" to "false", "score" to "X:1\nK:C\nCDEF|"), "pop")
        val j = MusicAudio.yueRequestJson(r)
        assertTrue(j, j.contains("\"abc\": \"X:1\\nK:C\\nCDEF|\"") && j.contains("\"cot\": \"full\""))
        // ACE-Step never sends one, even if a flow carries a score from YuE2.
        assertEquals("", MusicNode.requestOf(mapOf("score" to "X:1"), "pop").score)
        assertFalse(MusicAudio.yueRequestJson(MusicNode.requestOf(mapOf("model" to "yue2", "planner" to "false"), "pop")).contains("abc"))
    }

    @Test
    fun `a decoded song becomes a 16-bit wav the engines read, past two channels the first two kept`() {
        val stereo = com.abrah.nightmare.npu.AudioMux.Pcm(44_100, 2, shortArrayOf(1, -2, 300, -400, 32767, -32768))
        val back = MusicAudio.readWav(MusicAudio.wavBytes(stereo))!!
        assertEquals(44_100, back.rate)
        assertEquals(2, back.channels)
        assertEquals(stereo.samples.toList(), back.samples.toList())
        val mono = MusicAudio.readWav(MusicAudio.wavBytes(com.abrah.nightmare.npu.AudioMux.Pcm(22_050, 1, shortArrayOf(5, 6, 7))))!!
        assertEquals(1, mono.channels)
        assertEquals(listOf<Short>(5, 6, 7), mono.samples.toList())
        // A video's 5.1: frames of six, the engine reads L and R.
        val six = com.abrah.nightmare.npu.AudioMux.Pcm(48_000, 6, ShortArray(12) { it.toShort() })
        val two = MusicAudio.readWav(MusicAudio.wavBytes(six))!!
        assertEquals(2, two.channels)
        assertEquals(listOf<Short>(0, 1, 6, 7), two.samples.toList())
        // The header's sizes: RIFF = file - 8, data = frames * block.
        val bytes = MusicAudio.wavBytes(stereo)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(bytes.size - 8, b.getInt(4))
        assertEquals(12, b.getInt(40))
    }

    /**
     * ⭐ Review music-7: a Cover song is streamed into its WAV buffer by buffer, never held whole (a long video's sound ran
     * out of memory and was called an unreadable format). The file is byte for byte the WAV [MusicAudio.wavBytes] makes.
     */
    @Test
    fun `a cover song streamed into its wav, buffer by buffer, is the same wav as one made in memory`() {
        val f = java.io.File.createTempFile("cover", ".wav")
        try {
            fun le(vararg s: Short): ByteArray = ByteBuffer.allocate(s.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { s.forEach { putShort(it) } }.array()
            val stereo = shortArrayOf(1, -2, 300, -400, 32767, -32768)
            MusicAudio.WavSink(f).apply {
                write(le(*stereo.copyOfRange(0, 2)), 2)
                write(le(*stereo.copyOfRange(2, 6)), 2)
                finish(44_100, 2)
            }
            assertEquals(MusicAudio.wavBytes(com.abrah.nightmare.npu.AudioMux.Pcm(44_100, 2, stereo)).toList(), f.readBytes().toList())
            // A video's 5.1 in two buffers: L and R of each frame are kept, as in memory.
            val six = ShortArray(18) { it.toShort() }
            MusicAudio.WavSink(f).apply {
                write(le(*six.copyOfRange(0, 6)), 6)
                write(le(*six.copyOfRange(6, 18)), 6)
                finish(48_000, 6)
            }
            assertEquals(MusicAudio.wavBytes(com.abrah.nightmare.npu.AudioMux.Pcm(48_000, 6, six)).toList(), f.readBytes().toList())
            val back = MusicAudio.readWav(f.readBytes())!!
            assertEquals(listOf<Short>(0, 1, 6, 7, 12, 13), back.samples.toList())
        } finally {
            f.delete()
        }
    }

    /** ⭐ Android decodes high-resolution sound to 24-bit, 32-bit or float: read as 16-bit it was noise, a float song twice as long. */
    @Test
    fun `sound decoded in any encoding becomes the same 16-bit samples`() {
        fun le(bytes: Int, fill: ByteBuffer.() -> Unit) = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()
        fun read(pcm: ByteArray, encoding: Int): List<Int> {
            val b = ByteBuffer.wrap(MusicAudio.to16Bit(pcm, encoding)).order(ByteOrder.LITTLE_ENDIAN)
            return List(b.remaining() / 2) { b.getShort().toInt() }
        }
        val f = android.media.AudioFormat.ENCODING_PCM_FLOAT
        assertEquals(listOf(0, 16383, -16383, 32767, -32767), read(le(20) { listOf(0f, 0.5f, -0.5f, 1.5f, -1f).forEach { putFloat(it) } }, f))
        // 24-bit: 0x123456, then -0x123456 (0xEDCBAA); the low byte goes.
        val packed = byteArrayOf(0x56, 0x34, 0x12, 0xAA.toByte(), 0xCB.toByte(), 0xED.toByte())
        assertEquals(listOf(0x1234, 0xEDCB.toShort().toInt()), read(packed, android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED))
        assertEquals(listOf(0x1234, -2), read(le(8) { putInt(0x12345678); putInt(-0x18000) }, android.media.AudioFormat.ENCODING_PCM_32BIT))
        assertEquals(listOf(0, -32768, 32512), read(byteArrayOf(-128, 0, -1), android.media.AudioFormat.ENCODING_PCM_8BIT))
        val same = byteArrayOf(1, 2, 3, 4)
        assertTrue(same === MusicAudio.to16Bit(same, android.media.AudioFormat.ENCODING_PCM_16BIT))
        assertTrue(runCatching { MusicAudio.to16Bit(same, android.media.AudioFormat.ENCODING_AC3) }.isFailure)
    }

    @Test
    fun `only a RIFF WAVE song goes to the transcriber as it is, an mp3 or m4a is decoded first`() {
        assertTrue(MusicAudio.isWav(wav(48_000, 2, shortArrayOf(1, 2)).copyOf(12)))
        assertFalse(MusicAudio.isWav("ID3\u0004\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray()))
        assertFalse(MusicAudio.isWav(byteArrayOf(0, 0, 0, 0x20) + "ftypM4A ".toByteArray()))
        assertFalse(MusicAudio.isWav("OggS".toByteArray()))
        assertFalse(MusicAudio.isWav("RIFF".toByteArray()))
        assertFalse(MusicAudio.isWav(ByteArray(0)))
    }

    /** ⭐ A Cancel while a long video's sound is decoded ends it at the next buffer, not at the end of the film. */
    @Test
    fun `a cancelled cover song stops being decoded`() {
        val f = java.io.File.createTempFile("cover", ".wav")
        try {
            var stop = false
            MusicAudio.WavSink(f) { stop }.use { sink ->
                sink.write(ByteArray(8), 2)
                stop = true
                val e = runCatching { sink.write(ByteArray(8), 2) }.exceptionOrNull()
                assertTrue("$e", e is java.util.concurrent.CancellationException)
                assertEquals("nothing more is written", 8L, sink.dataBytes)
            }
        } finally {
            f.delete()
        }
    }

    /** ⭐ A phone that filled up while a song was decoded said the song's format cannot be read. */
    @Test
    fun `a full phone is not told as a song that cannot be read`() {
        val f = java.io.File.createTempFile("cover", ".wav")
        try {
            val full = java.io.IOException("write failed: ENOSPC (No space left on device)")
            val e = runCatching { MusicAudio.intoWav(f, { false }) { onPcm -> onPcm(ByteArray(8), 2); throw full } }.exceptionOrNull()
            assertTrue("$e", e === full)
            assertFalse("the half-written song stays", f.exists())
            // What Android cannot decode is still no song, and a decoded one is kept.
            assertEquals(null, MusicAudio.intoWav(f, { false }) { throw IllegalStateException("codec") })
            assertEquals(2.0, MusicAudio.intoWav(f, { false }) { onPcm -> onPcm(ByteArray(32), 2); 4 to 2 }!!.seconds, 1e-9)
            assertEquals(44L + 32, f.length())
        } finally {
            f.delete()
        }
    }

    /** ⭐ The engine refuses an 8-bit, 32-bit integer or ADPCM WAV, which Android decodes as it does an MP3. */
    @Test
    fun `a wav the transcriber cannot read is decoded first`() {
        fun head(format: Int, bits: Int, sub: Int? = null, before: Int = 0): ByteArray {
            val fmt = if (sub == null) 16 else 40
            val b = ByteBuffer.allocate(12 + (if (before > 0) 8 + before else 0) + 8 + fmt + 8).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(1000).put("WAVE".toByteArray())
            if (before > 0) b.put("bext".toByteArray()).putInt(before).put(ByteArray(before))
            b.put("fmt ".toByteArray()).putInt(fmt).putShort(format.toShort()).putShort(2).putInt(48_000)
                .putInt(48_000 * 2 * bits / 8).putShort((2 * bits / 8).toShort()).putShort(bits.toShort())
            if (sub != null) b.putShort(22).putShort(bits.toShort()).putInt(3).putShort(sub.toShort()).put(ByteArray(14))
            b.put("data".toByteArray()).putInt(100)
            return b.array()
        }
        for (ok in listOf(head(1, 16), head(1, 24), head(3, 32), head(0xfffe, 24, sub = 1), head(1, 16, before = 602))) {
            assertTrue(MusicAudio.engineReadsWav(ok))
        }
        for (no in listOf(head(1, 8), head(1, 32), head(3, 64), head(2, 4), head(0xfffe, 32, sub = 1), head(1, 32, before = 602))) {
            assertFalse(MusicAudio.engineReadsWav(no))
        }
        // Not seen in what was read: the engine looks for itself. And an MP3 is no WAV at all.
        assertTrue(MusicAudio.engineReadsWav(head(1, 32, before = 602).copyOf(100)))
        assertFalse(MusicAudio.engineReadsWav("ID3 and much more of an mp3 file".toByteArray()))
    }

    @Test
    fun `the cover picker offers every audio file and a video's sound`() {
        val m = MusicAudio.COVER_MIMES.toList()
        assertTrue("audio/*" in m)
        assertTrue("video/*" in m)
        assertTrue("application/ogg" in m)
        assertFalse(m.any { it == "*/*" || it == "audio/wav" || it == "audio/x-wav" })
    }
}
