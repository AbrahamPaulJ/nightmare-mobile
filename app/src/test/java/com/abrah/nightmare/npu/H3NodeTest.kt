package com.abrah.nightmare.npu

import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.Node
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐ MiniMax H3 ([H3Node]): its frame grid and token count against the measured runs (`docs/MINIMAX-H3.md` §5b, §5d),
 * the limits per chip, the structured prompt the fields build ([H3Prompt]), the soundtrack file ([AudioMux.readNma1])
 * and its catalogue entry (licence, Krea 2's encoder).
 */
class H3NodeTest {

    @Test
    fun framesSitOnTheSeventeenPlusFiveGrid() {
        assertEquals(listOf(22, 56, 73, 90, 124), (1..5).map { H3Node.framesFor(it) })
        for (s in 1..5) assertEquals(0, (H3Node.framesFor(s) - 5) % 17)
        // ⚠ Clamped: 0 s would be a still, which H3 does not make; past 10 s is past 243 frames (the 10 s length).
        assertEquals(22, H3Node.framesFor(0))
        assertEquals(124, H3Node.framesFor(7))
        assertEquals(243, H3Node.framesFor(9))
        assertEquals(243, H3Node.framesFor(20))
        assertEquals(73, WanVideoNode.framesOf(Node("v", H3Node.name, mapOf("seconds" to "3")), mapOf("seconds" to "3")))
        assertEquals(73, WanVideoNode.framesFor(3, WanVideoNode.H3))
        // Wan's own grid is untouched.
        assertEquals(73, WanVideoNode.framesFor(3, WanVideoNode.TURBO))
        assertEquals(121, WanVideoNode.framesFor(5, WanVideoNode.TURBO))
    }

    @Test
    fun tokensMatchTheMeasuredLatents() {
        val h3 = WanVideoNode.H3
        // 256x256 x124 was a 16x16x37 latent; 832x480 x73 ~8,580 tokens; 544x960 x56 ~8,700; 768x1344 x22 7,056.
        assertEquals(37, H3Node.latentFrames(124))
        assertEquals(8 * 8 * 37L, WanVideoNode.tokens(256, 256, 124, h3))
        assertEquals(26 * 15 * 22L, WanVideoNode.tokens(832, 480, 73, h3))
        assertEquals(17 * 30 * 17L, WanVideoNode.tokens(544, 960, 56, h3))
        assertEquals(24 * 42 * 7L, WanVideoNode.tokens(768, 1344, 22, h3))
        // Wan's formula is untouched.
        assertEquals(26 * 15 * 31L, WanVideoNode.tokens(832, 480, 121, WanVideoNode.TURBO))
    }

    @Test
    fun theLengthsAreItsLatentSteps() {
        assertEquals(listOf("0.9", "1.6", "2.3", "3.0", "3.8", "4.5", "5.2", "10.1"), H3Node.LENGTH_LABELS)
        assertEquals(124, H3Node.framesFor(6.0))
        assertEquals(243, H3Node.framesFor(10.0))
        for (l in H3Node.LENGTH_LABELS) assertEquals(l, H3Node.label(H3Node.framesFor(l.toDouble())))
        assertEquals(56, H3Node.framesOf(emptyMap()))
        assertEquals("2.3", H3Node.widgets.first { it.name == "seconds" }.default)
        // ⭐ The opening clip fits the 8 Gen 3 as well as v79.
        assertTrue(WanVideoNode.fitsTokens(832, 480, H3Node.framesOf(emptyMap()), 75, WanVideoNode.H3))
        assertEquals(H3Node.LENGTH_LABELS, H3Node.widgets.first { it.name == "seconds" }.options)
        assertEquals(39, WanVideoNode.framesOf(Node("v", H3Node.name, mapOf("seconds" to "1.6")), mapOf("seconds" to "1.6")))
    }

    @Test
    fun theLimitsAreTheMeasuredOnes() {
        val h3 = WanVideoNode.H3
        val ram = 12L shl 30
        // ⭐ v79: every row of §5d's list fits, the next length of each does not.
        for ((w, h, f) in listOf(Triple(768, 1344, 22), Triple(1152, 640, 39), Triple(960, 544, 56), Triple(832, 480, 73), Triple(640, 640, 73), Triple(384, 384, 124))) {
            assertTrue("$w x $h x$f on v79", WanVideoNode.fitsPhone(w, h, f, 0, ram, 79, h3))
        }
        assertFalse(WanVideoNode.fitsPhone(768, 1344, 39, 0, ram, 79, h3))
        assertFalse(WanVideoNode.fitsPhone(1152, 640, 56, 0, ram, 79, h3))
        assertFalse(WanVideoNode.fitsPhone(832, 480, 90, 0, ram, 79, h3))
        // ⭐ v75 (the S25 forced): ran 384x384 3 s, 640x640 1.6 s, 544x960 1.6 s, 768x1344 0.9 s; failed 544x960 2.3 s
        // and 832x480 3 s.
        for ((w, h, f) in listOf(Triple(384, 384, 73), Triple(640, 640, 39), Triple(544, 960, 39), Triple(768, 1344, 22))) {
            assertTrue("$w x $h x$f on v75", WanVideoNode.fitsPhone(w, h, f, 0, ram, 75, h3))
        }
        assertFalse(WanVideoNode.fitsPhone(544, 960, 56, 0, ram, 75, h3))
        assertFalse(WanVideoNode.fitsPhone(832, 480, 73, 0, ram, 75, h3))
        // The inspector's advice: the longest length that fits.
        assertEquals("3.0", H3Node.lengthThatFits(832, 480, ram, 79))
        assertEquals("1.6", H3Node.lengthThatFits(1152, 640, ram, 79))
        assertEquals("0.9", H3Node.lengthThatFits(768, 1344, ram, 79))
        assertEquals("5.2", H3Node.lengthThatFits(384, 384, ram, 75))
        // ⭐ 10 s: 384x384 or smaller, 8 Elite or newer (the user, 2026-11-18).
        assertEquals("10.1", H3Node.lengthThatFits(384, 384, ram, 79))
        assertEquals("5.2", H3Node.lengthThatFits(416, 384, ram, 79))
        assertFalse(WanVideoNode.fitsTokens(384, 384, 243, 75, h3))
        assertEquals("2.3", H3Node.lengthThatFits(832, 480, ram, 75))
        // Wan has no token ceiling.
        assertTrue(WanVideoNode.fitsTokens(1280, 704, 121, 79, WanVideoNode.TURBO))
    }

    @Test
    fun itAlwaysStreamsAtTheMeasuredBudgets() {
        val h3 = WanVideoNode.H3
        assertEquals("4.5", WanVideoNode.memoryBudget(WanVideoNode.pinnedBytes(384, 384, 73, h3), 12L shl 30, 79, stream = false, prof = h3))
        assertEquals("4.5", WanVideoNode.memoryBudget(0L, 16L shl 30, 0, stream = false, prof = h3))
        assertEquals("2.75", WanVideoNode.memoryBudget(0L, 12L shl 30, 75, stream = false, prof = h3))
        // ⭐ The 10.1 s clip at 384²: block 0 asked 5,024 MB at 4.5 (S25, 2026-11-19); the longest everyday clips stay at 4.5.
        assertEquals("5.25", WanVideoNode.memoryBudget(WanVideoNode.pinnedBytes(384, 384, 243, h3), 12L shl 30, 79, stream = false, prof = h3))
        assertEquals("4.5", WanVideoNode.memoryBudget(WanVideoNode.pinnedBytes(384, 384, 124, h3), 12L shl 30, 79, stream = false, prof = h3))
        assertEquals("4.5", WanVideoNode.memoryBudget(WanVideoNode.pinnedBytes(832, 480, 73, h3), 12L shl 30, 79, stream = false, prof = h3))
    }

    @Test
    fun sizesStayOnItsGridAndRange() {
        val h3 = WanVideoNode.H3
        assertEquals(384 to 384, WanVideoNode.sizeOf(mapOf("width" to "256", "height" to "300"), h3))
        assertEquals(768 to 1344, WanVideoNode.sizeOf(mapOf("width" to "770", "height" to "1344"), h3))
        // ⭐ Dragging width up at 1344 tall gives way on the height: within 768x1344 worth.
        val (w, h) = WanVideoNode.fitArea(1344, 1344, widthMoved = true, prof = h3)
        assertEquals(1344, w)
        assertTrue(w.toLong() * h <= 768L * 1344 && h % 32 == 0 && h >= 384)
        assertEquals(832 to 480, H3Node.framesTo(Node("v", H3Node.name)))
    }

    @Test
    fun itRunsTheEnginesScheduleWithNoTiling() {
        val h3 = WanVideoNode.H3
        assertTrue(h3.sigmas.isEmpty())
        assertEquals(4, h3.steps)
        assertEquals(0, WanVideoNode.vaeTileFor(1152, 640, h3))
        assertEquals(24, h3.fps)
        assertTrue(h3.sound)
        // The others keep their step counts.
        assertEquals(4, WanVideoNode.TURBO.steps)
        assertEquals(5, WanVideoNode.NSFW13.steps)
        assertFalse(WanVideoNode.TURBO.sound)
    }

    @Test
    fun theReferenceFlowWiresItsPictureToReference() {
        // ⭐ Reference to video (1.6.281): 1.6.280 shipped H3 Reference reachable only through the Advanced view's port.
        val flow = com.abrah.nightmare.canvas.RECIPES.single { it.id == com.abrah.nightmare.canvas.H3REF }
        val g = flow.build().graph
        val video = g.byId.getValue("video")
        assertEquals(H3Node.name, video.type)
        assertEquals("image", video.inputs[H3Node.REFERENCE]?.node)
        assertNull("not a first frame", video.inputs["image"])
        assertEquals("core.image", g.byId.getValue("image").type)
        assertEquals(ModelCatalog.MINIMAX_H3_REF, H3Node.specFor(video))
        // Its opening size is the measured one, and its length is one of H3's chips.
        assertEquals(listOf("384", "672", "1.6"), listOf(video.params["width"], video.params["height"], video.params["seconds"]))
        assertTrue("1.6" in H3Node.LENGTH_LABELS)
        // The prompt names Picture 1, and Reset on the prompt puts the same one back.
        val prompt = g.byId.getValue("prompt").params["prompt"].orEmpty()
        assertEquals(VideoPrompts.H3_REF, prompt)
        assertTrue("Picture 1" in prompt)
        assertEquals(VideoPrompts.H3_REF, VideoPrompts.forNode(video, g))
        assertTrue(VideoPrompts.isDefault(prompt))
        assertFalse(flow.usesCheckpoint)
        assertEquals(ModelCatalog.MINIMAX_H3_REF.builds.minOf { it.minArch }, flow.minArch)
    }

    /**
     * ⭐ GitHub #93: H3 Reference alone listed three of its files, so with no FastH3 it read as installed and failed its
     * launch; and FastH3 keeps `llm.gguf` in Krea 2's folder, one step past the one-folder lookup.
     */
    @Test
    fun h3ReferenceFindsItsPartsThroughFastH3AndKrea() {
        val ref = ModelCatalog.MINIMAX_H3_REF
        assertEquals(
            setOf("dit.gguf", "llm_vision.gguf", ModelCatalog.H3_REF_LORA, "vae.gguf", "audio_vae.safetensors", "clipproj.safetensors", "llm.gguf"),
            ref.files.map { it.name }.toSet(),
        )
        assertEquals("its own DiT, never FastH3's", 1, ref.files.count { it.name == "dit.gguf" })
        val root = kotlin.io.path.createTempDirectory().toFile()
        try {
            val own = java.io.File(root, ref.id).apply { mkdirs() }
            val fast = java.io.File(root, "minimax_h3_fast").apply { mkdirs() }
            val krea = java.io.File(root, "krea2_turbo").apply { mkdirs() }
            assertEquals(listOf(fast, krea), ref.donorDirs(own))
            val llm = ref.files.first { it.name == "llm.gguf" }
            val vae = ref.files.first { it.name == "vae.gguf" }
            assertFalse("nothing installed: fetched", ref.borrows(own, llm))
            com.abrah.nightmare.sparseFile(java.io.File(krea, "llm.gguf"), llm.bytes)
            assertTrue("in Krea 2's folder, through FastH3", ref.borrows(own, llm))
            assertFalse(ref.borrows(own, vae))
            com.abrah.nightmare.sparseFile(java.io.File(fast, "vae.gguf"), vae.bytes)
            assertTrue(ref.borrows(own, vae))
            // ⚠ The control: FastH3 itself still reads one folder, and every other family keeps its one donor.
            assertEquals(listOf(krea), ModelCatalog.MINIMAX_H3.donorDirs(fast))
            assertEquals(1, ModelCatalog.WAN22_FUN.donorDirs(java.io.File(root, ModelCatalog.WAN22_FUN.id)).size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun theNodeHasOnePromptBoxAndAnOptionalPicture() {
        // ⭐ A wired picture is the first frame (H3's keyframe); nothing wired is text to video.
        assertEquals(listOf("prompt", "image", H3Node.REFERENCE), H3Node.inputs.map { it.name })
        // ⭐ A wired reference (GitHub #82) runs the Ref2VA weights, everywhere a node's model is asked.
        val ref = Node("v", H3Node.name, inputs = mapOf(H3Node.REFERENCE to com.abrah.nightmare.Source("img")))
        assertEquals("Reference to video with sound", H3Node.titleFor(ref))
        assertEquals(ModelCatalog.MINIMAX_H3_REF, H3Node.specFor(ref))
        assertEquals(ModelCatalog.MINIMAX_H3_REF, WanVideoNode.specOf(ref))
        assertEquals(ModelCatalog.MINIMAX_H3_REF.id, H3Node.contextKey(ref).model)
        assertEquals("minimax_h3_fast", ModelCatalog.MINIMAX_H3_REF.partsFrom)
        assertTrue("the prompt names Picture 1", "Picture 1" in H3Prompt.build("she dances in the rain", 73, reference = true))
        assertFalse("Picture 1" in H3Prompt.build("she dances in the rain", 73))
        assertEquals("Text to video with sound", H3Node.titleFor(Node("v", H3Node.name)))
        assertEquals("Image to video with sound", H3Node.titleFor(Node("v", H3Node.name, inputs = mapOf("image" to com.abrah.nightmare.Source("img")))))
        val knobs = H3Node.widgets.associateBy { it.name }
        // ⚠ ONE prompt box, the Prompt node's (the user, 2026-10-30): no sentence fields on this node; the framing as Wan's.
        // ⭐ LoRAs since 1.6.269 (a tester's ask): CivitAI's H3 LoRAs bind (`docs/MINIMAX-H3.md` §5g).
        assertEquals(
            setOf("width", "height", "seed", "seconds", WanVideoNode.SMOOTH, "x", "y", "w", "h", com.abrah.nightmare.SdSampler.LORAS) + WanParts.KNOBS,
            knobs.keys,
        )
        assertEquals(VideoPrompts.H3_I2V, VideoPrompts.forType(H3Node.name, i2v = true))
        assertEquals(ModelCatalog.MINIMAX_H3, WanVideoNode.specOf(Node("v", H3Node.name)))
        assertEquals(WanVideoNode.H3, WanVideoNode.profileOf(H3Node.name))
        assertTrue(H3Node.name in com.abrah.nightmare.WAN_TYPES)
        assertTrue(H3Node.name in com.abrah.nightmare.VIDEO_MODEL_TYPES)
        assertTrue(com.abrah.nightmare.NODE_TYPES.containsKey(H3Node.name))
    }

    @Test
    fun theOpeningPromptIsTheStructureH3WasTrainedOn() {
        val p = VideoPrompts.H3
        val sections = listOf("subject_definitions:", "summary:", "retention_analysis:", "detailed_description:", "overall_soundscape:", "non_diegetic_music:")
        assertTrue(sections.all { it in p })
        assertEquals(sections, sections.sortedBy { p.indexOf(it) })
        assertTrue(Regex("<d>\\[English\\] .+</d>").containsMatchIn(p))
        assertTrue(p, "The target video lasts 2.33 seconds." in p)
        assertEquals(VideoPrompts.H3, VideoPrompts.forType(H3Node.name, i2v = false))
    }

    @Test
    fun theStatedLengthFollowsTheClip() {
        // ⭐ The Seconds chip changes the frames; the prompt's own sentence follows (H3 reads it).
        val built = H3Prompt.build(VideoPrompts.H3, frames = 124)
        assertTrue(built, "The target video lasts 5.17 seconds." in built)
        assertFalse("2.33 seconds" in built)
        assertEquals(VideoPrompts.H3.replace("2.33", "0.92"), H3Prompt.build(VideoPrompts.H3, 22))
        // A structured prompt with no length sentence goes through as it is.
        val pasted = "subject_definitions:\nS1 is a cat.\n\nsummary:\nA cat meows."
        assertEquals(pasted, H3Prompt.build(pasted, 22))
    }

    @Test
    fun aPlainPromptIsWrappedWithNoSpeechAndNoMusic() {
        val p = H3Prompt.build("Rain falls on a quiet street at night", frames = 56)
        assertTrue(p, p.startsWith("subject_definitions:\nN/A - no speaking character is defined."))
        assertTrue(p, "The target video lasts 2.33 seconds.\n[Shot 1] Rain falls on a quiet street at night." in p)
        assertTrue(p, "overall_soundscape:\nDiegetic sound only: the natural sound of the scene." in p)
        assertTrue(p, "non_diegetic_music:\nN/A - no score" in p)
        assertFalse("<d>" in p)
    }

    @Test
    fun aLaterPartKeepsTheSpeakerAndSoundOfTheMainPrompt() {
        // ⭐ A plain part line takes the place of [Shot 1]; who speaks, the soundscape and the music carry through.
        val part = H3Prompt.forPart(VideoPrompts.H3, "She waves goodbye and walks out of the café.", frames = 56)
        assertTrue(part, "[Shot 1] She waves goodbye and walks out of the café." in part)
        assertTrue(part, "S1 is a barista in her twenties" in part)
        assertTrue(part, "The hiss of the espresso machine" in part)
        assertFalse(part, "Your flat white" in part)
        // A structured line is its own prompt; a plain main prompt has nothing to carry.
        val own = "subject_definitions:\nS1 is a dog.\n\nsummary:\nA dog barks."
        assertEquals(own, H3Prompt.forPart(VideoPrompts.H3, own, 22))
        assertTrue(H3Prompt.forPart("a beach", "the tide comes in", 22).startsWith("subject_definitions:\nN/A"))
    }

    /** ⭐ Parts of [pictures] frames at 2400 Hz stereo, 24 fps: a video frame is 100 sample frames of sound, the fade-in the first 7.2 of them. */
    private class Film(val dir: java.io.File, name: String, val pictures: Int = 5) {
        val into = java.io.File(dir, "$name.audio")
        val fmt = java.io.File(dir, "$name.fmt")

        fun part(k: Int, v: FloatArray) {
            val b = ByteBuffer.allocate(20 + v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            b.put("NMA1".toByteArray()).putInt(2400).putInt(2).putLong((v.size / 2).toLong())
            v.forEach { b.putFloat(it) }
            val pcm = java.io.File(dir, "part.pcm").apply { writeBytes(b.array()) }
            AudioMux.appendPart(pcm, into, fmt, firstFrame = k * (pictures - 1), fps = 24, part = k)
        }

        fun finish(): ByteArray {
            val f = AudioMux.finishParts(into, fmt, java.io.File(dir, "film.pcm"))!!.readBytes()
            assertEquals("nothing stays behind", listOf("film.pcm", "part.pcm"), dir.list()!!.sorted().filter { !it.startsWith("kept") })
            return f
        }
    }

    private fun films(run: (java.io.File) -> Unit) {
        val dir = java.nio.file.Files.createTempDirectory("h3parts").toFile()
        try { run(dir) } finally { dir.deleteRecursively() }
    }

    private val threeParts = List(3) { p -> FloatArray(2 * 500) { i -> 0.5f * kotlin.math.sin((i + 137 * p) * 0.7f) } }

    private fun samples(nma1: ByteArray): FloatArray =
        ByteBuffer.wrap(nma1, 20, nma1.size - 20).slice().order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also { b.get(it) } }

    @Test
    fun partSoundtracksJoinInSync() = films { dir ->
        val film = Film(dir, "a")
        threeParts.forEachIndexed { k, v -> film.part(k, v) }
        val bytes = film.finish()
        assertEquals("a later part is one video frame shorter, as its pictures are", 500 + 400 + 400, AudioMux.readNma1(bytes)!!.samples.size / 2)
        val s = samples(bytes)
        // Outside the shared frame every sample is the part's own, at the place its picture has.
        for (i in 0 until 400 * 2) assertEquals(threeParts[0][i], s[i], 0f)
        for (i in 100 * 2 until 400 * 2) assertEquals(threeParts[1][i], s[400 * 2 + i], 0f)
        for (i in 100 * 2 until 500 * 2) assertEquals(threeParts[2][i], s[800 * 2 + i], 0f)
        // In it the old sound goes out in a straight line and the new one is whole after 3 ms.
        for (i in listOf(8, 50, 99)) assertEquals(threeParts[0][(400 + i) * 2] * (1 - i / 99f) + threeParts[1][i * 2], s[(400 + i) * 2], 1e-6f)
        assertEquals("no click at the start", threeParts[0][400 * 2], s[400 * 2], 0f)
    }

    /**
     * ⭐ Ten parts of the default length and of 3 s, whose sound is 8.3 ms shorter and longer than their pictures (the engine's own rule:
     * 25 ms steps, `lround(frames * 40 / 24)`). A click in each part's 11th frame is heard at that frame's time, in the last part too.
     */
    @Test
    fun tenPartsStayInStepWithTheirPictures() = films { dir ->
        for (pictures in listOf(56, 73)) {
            val steps = Math.round(pictures * 40.0 / 24)
            val film = Film(dir, "kept$pictures", pictures)
            val click = 10 * 100
            repeat(10) { k -> film.part(k, FloatArray(2 * (steps * 60).toInt()) { i -> if (i / 2 == click) 0.7f else 0f }) }
            val s = samples(film.finish())
            val heard = (0 until s.size / 2).filter { s[it * 2] == 0.7f }
            assertEquals("$pictures frames", List(10) { k -> (k * (pictures - 1) + 10) * 100 }, heard)
            java.io.File(dir, "film.pcm").delete()
        }
    }

    @Test
    fun aWordThatBeginsInTheSharedFrameIsHeard() = films { dir ->
        // ⚠ The "f" of "favourite" lay in the first 42 ms of part 3 and was cut (2026-12-27).
        val film = Film(dir, "a")
        val word = FloatArray(2 * 500) { i -> if (i / 2 in 20 until 60) 0.4f else 0f }
        film.part(0, FloatArray(2 * 500))
        film.part(1, word)
        val s = samples(film.finish())
        for (i in 0 until 100) assertEquals("sample $i", if (i in 20 until 60) 0.4f else 0f, s[(400 + i) * 2 + 1], 0f)
    }

    @Test
    fun onePartAloneIsUnchanged() = films { dir ->
        val film = Film(dir, "a")
        film.part(0, threeParts[0])
        assertTrue(threeParts[0].contentEquals(samples(film.finish())))
    }

    @Test
    fun aRunStoppedAnywhereInAJoinGivesTheSameFilm() = films { dir ->
        val whole = Film(dir, "a").let { f -> threeParts.forEachIndexed { k, v -> f.part(k, v) }; f.finish() }
        for (again in 0..2) {
            // Stopped after the join, before the part was marked as done: it is joined once more.
            val done = Film(dir, "b")
            threeParts.forEachIndexed { k, v -> done.part(k, v); if (k == again) done.part(k, v) }
            assertTrue("part $again joined twice", whole.contentEquals(done.finish()))
            // Stopped inside the join: the sound is mixed, the note beside it is still the one from before.
            val broken = Film(dir, "c")
            threeParts.forEachIndexed { k, v ->
                val note = broken.fmt.takeIf { it.isFile }?.readText()
                broken.part(k, v)
                if (k == again) {
                    if (note == null) broken.fmt.delete() else broken.fmt.writeText(note)
                    broken.part(k, v)
                }
            }
            assertTrue("stopped inside the join of part $again", whole.contentEquals(broken.finish()))
        }
    }

    @Test
    fun aFilmBegunByAnOlderVersionGoesOn() = films { dir ->
        // Its note has three numbers and no part, and there is no kept end.
        val whole = Film(dir, "a").let { f -> threeParts.forEachIndexed { k, v -> f.part(k, v) }; f.finish() }
        val f = Film(dir, "b")
        f.part(0, threeParts[0])
        f.fmt.writeText("2400 2 500")
        f.part(1, threeParts[1]); f.part(2, threeParts[2])
        assertTrue(whole.contentEquals(f.finish()))
    }

    @Test
    fun theSoundtrackFileIsRead() {
        // ⭐ Backend 050's NMA1: "NMA1", int32 rate, int32 channels, int64 frames, f32 interleaved.
        val samples = floatArrayOf(0f, 0.5f, -0.5f, 1f, 2f, -3f)
        val b = ByteBuffer.allocate(20 + samples.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("NMA1".toByteArray()).putInt(32000).putInt(2).putLong(3)
        samples.forEach { b.putFloat(it) }
        val pcm = AudioMux.readNma1(b.array())!!
        assertEquals(32000, pcm.rate)
        assertEquals(2, pcm.channels)
        assertEquals(listOf<Short>(0, 16383, -16383, 32767, 32767, -32767), pcm.samples.toList())
        assertEquals(3.0 / 32000, pcm.seconds, 1e-12)
        assertNull(AudioMux.readNma1("NMV1xxxxxxxxxxxxxxxxxxxx".toByteArray()))
        assertNull(AudioMux.readNma1(ByteArray(8)))
    }

    @Test
    fun theCatalogueAsksForTheLicenceAndSharesKrea2sEncoder() {
        val spec = ModelCatalog.MINIMAX_H3
        assertTrue(spec in ModelCatalog.video)
        assertTrue(spec !in ModelCatalog.all)
        assertEquals("h3", spec.backendType)
        assertEquals("krea2_turbo", spec.partsFrom)
        val lic = spec.licence!!
        assertTrue(lic.url.startsWith("https://huggingface.co/MiniMaxAI/MiniMax-H3/"))
        assertEquals(
            setOf("dit.gguf", "vae.gguf", "audio_vae.safetensors", "clipproj.safetensors", "llm.gguf"),
            spec.files.map { it.name }.toSet(),
        )
        // ⭐ Two builds, the turbo file first: a new download takes it, an installed FastH3 stays a build of ours. All else is the same.
        val dits = spec.builds.map { b -> b.files.single { it.name == "dit.gguf" } }
        assertEquals(listOf(11_564_176_320L, 11_583_540_608L), dits.map { it.bytes })
        assertTrue("AbrahamPJ/fasth3-dense-v1-q4_0-gguf" in dits[1].url)
        assertEquals(dits[0], spec.files.first { it.name == "dit.gguf" })
        assertEquals("a wrong file would run with the wrong schedule", 64, dits[0].sha256?.length)
        assertEquals(1, spec.builds.map { b -> b.files.filter { it.name != "dit.gguf" } }.distinct().size)
        assertTrue("no other model offers an update", (ModelCatalog.all + ModelCatalog.video - spec).none { it.offersUpdate && it.id !in listOf("moss_image_4step", "moss_image", ModelCatalog.MINIMAX_H3_REF.id) })
        // ⭐ The same encoder file as Krea 2's, so it is borrowed, not fetched twice.
        val krea = ModelCatalog.byId("krea2_turbo")!!.files.first { it.name == "llm.gguf" }
        assertEquals(krea.url, spec.files.first { it.name == "llm.gguf" }.url)
        assertEquals(ModelCatalog.DIT_GGML_MIN_ARCH, spec.builds.minOf { it.minArch })
        // ⭐ H3 Reference is MiniMax H3 too: the same terms. MiniMax H3 Image has its own (H3ImageFamilyTest). No other model asks.
        assertEquals(lic, ModelCatalog.MINIMAX_H3_REF.licence)
        val h3Image = ModelCatalog.byId("minimax_h3_image")!!
        assertTrue(h3Image.licence != null && h3Image.licence != lic)
        assertTrue((ModelCatalog.all + ModelCatalog.video - spec - ModelCatalog.MINIMAX_H3_REF - h3Image).all { it.licence == null })
    }

    /** ⭐ MiniMax's official three-field prompt is passed as written, never wrapped in our six sections. */
    @Test
    fun anOfficialPromptPassesThrough() {
        val p = VideoPrompts.H3_T2VA
        assertEquals(p, H3Prompt.build(p, 73))
        assertTrue(H3Prompt.build("a cat on a sofa", 73).startsWith("subject_definitions:"))
    }

    /** ⭐ Audit A12-2: another reference picture is another clip; no reference leaves the clip's name as it was. */
    @Test
    fun theReferencePictureIsPartOfTheClipsKey() {
        val a = WanVideoNode.refKeyPart(com.abrah.nightmare.Value.Image("img_a", 512, 512))
        val b = WanVideoNode.refKeyPart(com.abrah.nightmare.Value.Image("img_b", 512, 512))
        org.junit.Assert.assertEquals("ref=img_a", a)
        org.junit.Assert.assertNotEquals(a, b)
        org.junit.Assert.assertNull(WanVideoNode.refKeyPart(null))
        org.junit.Assert.assertNull(WanVideoNode.refKeyPart(com.abrah.nightmare.Value.Prompt("p", "")))
    }

    /** ⭐ "Match picture" led to a size the same page then called too much: 864x1152 for a 3:4 photo at the opening 832x480. */
    @Test
    fun matchPictureKeepsAClipThatFitsOneThatFits() {
        val wan = WanVideoNode
        val now = H3Node.DEFAULT_W to H3Node.DEFAULT_H
        val frames = H3Node.framesFor(H3Node.DEFAULT_SECONDS)
        for ((pw, ph) in listOf(1080 to 1440, 1080 to 1920, 1024 to 1024, 1440 to 1080)) {
            val (w, h) = wan.matchPicture(pw, ph, now, WanVideoNode.H3)
            for (arch in listOf(75, 79)) assertTrue("${w}x$h on v$arch", wan.fitsPhone(w, h, frames, 0, 11_800_000_000L, arch, WanVideoNode.H3))
            assertTrue("${w}x$h keeps its pixels", w * h in now.first * now.second * 85 / 100..now.first * now.second)
        }
        assertEquals("Wan's largest, as before", wan.matchShape(1080, 1920), wan.matchPicture(1080, 1920, now, WanVideoNode.TURBO))
    }

    /** ⚠ One tap is enough: the size it gives has the picture's shape, from the smallest size too, and no side under the least. */
    @Test
    fun matchPictureMatchesAfterOneTap() {
        val wan = WanVideoNode
        val least = wan.H3.minSide
        for (now in listOf(384 to 384, 480 to 480, 640 to 384, 384 to 640, 832 to 480)) {
            for ((pw, ph) in listOf(1080 to 1920, 1920 to 1080, 1080 to 1440, 1440 to 1080, 1024 to 1024, 512 to 768, 1080 to 2340)) {
                val (w, h) = wan.matchPicture(pw, ph, now, wan.H3)
                assertFalse("${pw}x$ph from $now: ${w}x$h", wan.shapeDiffers(pw, ph, w, h))
                assertTrue("${w}x$h", minOf(w, h) >= least)
                assertEquals("the size the node then has", w to h, wan.sizeOf(mapOf("width" to "$w", "height" to "$h"), wan.H3))
                // ⚠ …and a clip that follows its picture never asks for less.
                val (fw, fh) = wan.followedSize(mapOf("width" to "${now.first}", "height" to "${now.second}"), pw, ph, wan.H3)
                assertTrue("followed: ${fw}x$fh", minOf(fw, fh) >= least)
            }
        }
        assertEquals("the smallest, not 320x448", 384 to 576, wan.followedSize(mapOf("width" to "384", "height" to "384"), 512, 768, wan.H3))
    }

    /** ⭐ A refused clip of 0.9 s was "0 s", and was told to choose fewer seconds than the fewest there are. */
    @Test
    fun aRefusedClipIsToldInItsOwnLengths() {
        val ram = 11_800_000_000L
        fun advice(w: Int, h: Int, seconds: Double, loras: Int = 0) = H3Node.refusalAdvice(w, h, H3Node.framesFor(seconds), loras, ram, 79)
        assertEquals("0.9", H3Node.label(H3Node.framesFor(0.9)))
        assertEquals("Choose a smaller size", advice(864, 1152, 0.9))
        assertEquals("Remove a LoRA or choose a smaller size", advice(864, 1152, 0.9, loras = 1))
        assertEquals("About 1.6 s fits at this size", advice(1152, 640, 5.2))
        assertEquals("the sum said it fits", "Choose fewer seconds", advice(832, 480, 2.3))
    }
}
