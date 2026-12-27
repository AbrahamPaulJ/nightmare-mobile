package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.readyPosePicture
import com.abrah.nightmare.pose.BodyMeasure
import com.abrah.nightmare.pose.BodyOutline
import com.abrah.nightmare.pose.BodyShape
import com.abrah.nightmare.pose.Masks
import com.abrah.nightmare.pose.OpenPoseRender
import com.abrah.nightmare.pose.Part
import com.abrah.nightmare.pose.ReadyPose
import com.abrah.nightmare.pose.WholeBodyPose
import com.abrah.nightmare.segment.Parser
import com.abrah.nightmare.segment.Segmenter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ [OwnBody]: the drawing before the drawing, measured, and never seen. */
@RunWith(RobolectricTestRunner::class)
class OwnBodyTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val anima = SdSampler.ANIMA_DIT
    private val on = arrayOf(SdSampler.CONTROLNET to "openpose", OwnBody.PARAM to "true")

    @Before fun elite() { DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")); OwnBody.forget(); FinishNow.reset() }
    @After fun back() { DeviceProbe.measuredForTest(null); listOf(WholeBodyPose.dir(app), Parser.dir(app), Segmenter.dir(app)).forEach { it.deleteRecursively() }; SwapInputs.controlnetFile(app, AnimaControl.ID).delete() }

    private fun node(vararg p: Pair<String, String>, wires: Map<String, Source> = emptyMap()) =
        Node("a", anima.name, mapOf("model" to "anima_turbo_1_1", "width" to "512", "height" to "1024", "seed" to "7", "steps" to "12", *p), wires)

    private fun graph(uri: String, vararg p: Pair<String, String>) = Graph(listOf(
        Node("prompt", "core.prompt", mapOf("prompt" to "1girl, full body, garden", "negative" to "blurry")),
        Node("pose", "core.image", mapOf("uri" to uri)),
        node(*p, wires = sources("prompt" to "prompt", SdSampler.CONTROL to "pose")),
    ))

    private fun toolsHere() {
        sparseFile(WholeBodyPose.file(app).apply { parentFile!!.mkdirs() }, WholeBodyPose.BYTES)
        sparseFile(WholeBodyPose.finderFile(app), WholeBodyPose.FINDER_BYTES)
        java.io.File(WholeBodyPose.dir(app), ".rev").writeText("9")
        Parser.dir(app).mkdirs(); java.io.File(Parser.dir(app), Parser.FILE).writeText("x"); java.io.File(Parser.dir(app), ".rev").writeText("9")
        Segmenter.dir(app).mkdirs(); Segmenter.FILES.forEach { java.io.File(Segmenter.dir(app), it).writeText("x") }; java.io.File(Segmenter.dir(app), ".rev").writeText("9")
    }

    private class Asked(val prompt: String, val seed: Int, val steps: Int, val control: DepthControl?, val refs: Int)

    private class Recorder(private val real: WholeRenderHost = WholeRenderHost()) : OpHost by real {
        val asked = ArrayList<Asked>()
        override suspend fun generate(
            prompt: String, negative: String, steps: Int, cfg: Double, seed: Int, width: Int, height: Int, imagePng: ByteArray?, denoise: Double,
            maskPng: ByteArray?, referencePngs: List<ByteArray>, loras: List<Pair<String, Double>>, onProgress: (Ops.Progress) -> Unit, scheduler: String?, control: DepthControl?,
        ): Ops.Result<Ops.Decoded> {
            asked += Asked(prompt, seed, steps, control, referencePngs.size)
            return real.generate(prompt, negative, steps, cfg, seed, width, height, imagePng, denoise, maskPng, referencePngs, loras, onProgress, scheduler, control)
        }
    }

    private val share = BodyShape.ofFigure(BodyShape.NEUTRAL).also { it[Part.WAIST.ordinal] *= 1.6; it[Part.HIP_WIDTH.ordinal] *= 1.4 }
    private fun ok() = BodyMeasure.Reading(emptyList(), share)
    private fun refused() = BodyMeasure.Reading(listOf(BodyMeasure.Why.FEET_CUT), share)
    private fun skeleton(p: ReadyPose, w: Int = 512, h: Int = 1024) = OpenPoseRender.render(listOf(p.pose(w.toFloat() / h)), w, h)

    /** What [OwnBody.posed] does with these [readings], the seeds it drew and what it said. */
    private fun run(vararg readings: BodyMeasure.Reading?, picture: Bitmap? = skeleton(ReadyPose.WALKING), key: String = "k", seeds: ArrayList<Int> = ArrayList(), said: ArrayList<String> = ArrayList(), progress: ArrayList<Ops.Progress> = ArrayList(), warned: ArrayList<String> = ArrayList()): OwnBody.Posed? = runBlocking {
        val left = readings.toMutableList()
        val ctx = NodeCtx(WholeRenderHost(), ImageStore(), app, onProgress = { progress += it }, say = { said += it }, warn = { said += it; warned += it })
        OwnBody.posed(ctx, picture, mapOf("seed" to "7", "steps" to "12"), key, "a girl", need = { null }, read = { _, _, step -> step(1); left.removeAt(0) }) { _, seed, steps, report ->
            assertEquals("the node's own schedule", 12, steps)
            seeds += seed
            report(Ops.Progress(3, 10, 0L, preview = ByteArray(4), previewFormat = "jpeg"))
            Bitmap.createBitmap(8, 16, Bitmap.Config.ARGB_8888)
        }
    }

    @Test
    fun `measured at once, and known for the next pose`() {
        val seeds = ArrayList<Int>(); val progress = ArrayList<Ops.Progress>()
        val a = run(ok(), seeds = seeds, progress = progress)!!
        assertEquals(ReadyPose.WALKING, a.pose)
        assertTrue("${a.body[Part.WAIST]}", a.body[Part.WAIST] > 1.3)
        assertTrue("nothing of it is shown", progress.all { it.preview == null && it.phase != null })
        val b = run(picture = skeleton(ReadyPose.SITTING), seeds = seeds)!!
        assertEquals(ReadyPose.SITTING, b.pose)
        assertEquals("no second drawing", listOf(7), seeds)
        run(ok(), key = "another person", seeds = seeds)
        assertEquals(listOf(7, 7), seeds)
    }

    @Test
    fun `refused takes the next seed, three at most, then the plain figure`() {
        val seeds = ArrayList<Int>()
        assertNotNull(run(refused(), refused(), ok(), seeds = seeds))
        assertEquals(listOf(7, 100_007, 200_007), seeds)
        val said = ArrayList<String>(); val warned = ArrayList<String>(); seeds.clear()
        assertNull(run(refused(), refused(), refused(), key = "b", seeds = seeds, said = said, warned = warned))
        assertEquals("told, not only logged, as Fix faces does", listOf(app.getString(R.string.run_body_not_measured)), warned)
        assertEquals(app.getString(R.string.run_body_not_measured), said.last())
        assertNull("not tried again for the same person", run(key = "b", seeds = seeds))
        assertEquals(3, seeds.size)
        seeds.clear()
        assertNull("a tool that would not open: no more drawings", run(null, key = "c", seeds = seeds))
        assertNotNull("and it may work at the next Run", run(ok(), key = "c", seeds = seeds))
        assertEquals(listOf(7, 7), seeds)
    }

    @Test
    fun `a picture that is no ready pose is left as it is`() {
        val seeds = ArrayList<Int>()
        val two = OpenPoseRender.render(listOf(ReadyPose.WAVING, ReadyPose.STANDING).mapIndexed { i, p -> p.pose(1f).transformed(.8f, if (i == 0) -.2f else .2f, 0f) }, 1024, 1024)
        for (p in listOf(null, two, Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888))) assertNull(run(picture = p, seeds = seeds))
        assertTrue(seeds.isEmpty())
        for (p in ReadyPose.entries) for ((w, h) in listOf(512 to 1024, 832 to 1216, 1024 to 704, 1024 to 1024, 1216 to 832)) assertEquals("$p $w", p, ReadyPose.of(skeleton(p, w, h)))
    }

    /** ⚠ Red here: a joint changed. Raise [ReadyPose.REVISION], then put the new number and sum in: phones keep the old drawings under the old number. */
    @Test
    fun `a changed figure has a new revision`() {
        val joints = ReadyPose.entries.joinToString("\n") { p ->
            val at = p.pose(1f)
            p.name + (0..17).joinToString("") { " %.4f,%.4f".format(java.util.Locale.ROOT, at.x[it], at.y[it]) }
        }
        val sum = java.security.MessageDigest.getInstance("SHA-256").digest(joints.toByteArray()).take(6).joinToString("") { "%02x".format(it) }
        assertEquals("2 34396891aa6c", "${ReadyPose.REVISION} $sum")
    }

    /** ⭐ The figure's drawing of an older revision is on the phone, at this size: the run draws its own and measures the person. */
    @Test
    fun `an old drawing on the phone is not taken for the figure`() = runBlocking {
        val old = java.io.File(java.io.File(app.filesDir, "drawings"), "pose_standing_1024x1024.png").apply { parentFile!!.mkdirs(); writeText("an old drawing") }
        val now = java.io.File(readyPosePicture(app, ReadyPose.STANDING, 1024, 1024))
        assertTrue(now.name, now != old && now.length() > 100)
        assertEquals(ReadyPose.STANDING, ReadyPose.of(android.graphics.BitmapFactory.decodeFile(now.path)))
        val g = graph(old.path, *on)
        assertTrue("its tools are still asked for", OwnBody.asks(Family.ANIMA_DIT, false, g, g.nodes.last()))
    }

    @Test
    fun `the first drawing goes without the pose, the real one with it, in one launch`() = runBlocking {
        sparseFile(SwapInputs.controlnetFile(app, AnimaControl.ID), 595_906_144L)
        toolsHere()
        val host = Recorder()
        val g = graph(readyPosePicture(app, ReadyPose.STANDING, 512, 1024), *on)
        // ⚠ The tools here hold no model, so nothing can be read: one drawing, then the plain figure.
        Executor(host, android = app).run(g)
        assertEquals("the person and the picture", 2, host.asked.size)
        for ((i, a) in host.asked.dropLast(1).withIndex()) {
            assertNull(a.control)
            assertEquals(7 + i * OwnBody.NEXT_SEED, a.seed)
            assertEquals(OwnBody.prompt("1girl, full body, garden"), a.prompt)
        }
        val real = host.asked.last()
        assertNotNull(real.control)
        assertEquals(7 to 12, real.seed to real.steps)
        assertEquals("facing the viewer, looking at viewer, 1girl, full body, garden", real.prompt)
        val part = RunFacts.snapshot().parts.last()
        assertEquals("kept for Info", PoseWords.WORDS, part.words)
        assertTrue("…and that it was the plain figure", part.plainBody && part.person != null)
        val off = node(SdSampler.CONTROLNET to "openpose")
        assertEquals("the same launch, so the same memory plan", anima.contextKey(off), anima.contextKey(node(*on)))
        Unit
    }

    @Test
    fun `off, or on another kind of picture, nothing more is drawn`() = runBlocking {
        sparseFile(SwapInputs.controlnetFile(app, AnimaControl.ID), 595_906_144L)
        val uri = readyPosePicture(app, ReadyPose.STANDING, 512, 1024)
        val host = Recorder()
        Executor(host, android = app).run(graph(uri, SdSampler.CONTROLNET to "openpose"))
        assertEquals(1, host.asked.size)
        assertFalse(OwnBody.on(Family.ANIMA_DIT, false, node(SdSampler.CONTROLNET to "depth", OwnBody.PARAM to "true")))
        assertFalse("an inpaint", OwnBody.on(Family.ANIMA_DIT, true, node(*on)))
        assertFalse("image to image", OwnBody.on(Family.ANIMA_DIT, false, node(*on, wires = sources("image" to "p"))))
        assertFalse(OwnBody.on(Family.SDXL_SWAP, false, node(*on)))
        assertTrue(OwnBody.on(Family.ANIMA_DIT, false, node(*on)))
    }

    @Test
    fun `its tools are asked for one after the other`() = runBlocking {
        sparseFile(SwapInputs.controlnetFile(app, AnimaControl.ID), 595_906_144L)
        val host = Recorder()
        val r = Executor(host, android = app).run(graph(readyPosePicture(app, ReadyPose.STANDING, 512, 1024), *on))
        assertEquals(NeedsDownload.WHOLE_BODY_PICTURE, r.missing)
        assertTrue(host.asked.isEmpty())
        assertEquals(WholeBodyPose.BYTES + WholeBodyPose.FINDER_BYTES + Parser.BYTES + Segmenter.BYTES, OwnBody.missingBytes(app))
        val g = graph(readyPosePicture(app, ReadyPose.STANDING, 512, 1024), *on)
        assertTrue("asked for before the Run", OwnBody.asks(Family.ANIMA_DIT, false, g, g.nodes.last()))
        val photo = graph("/sdcard/photo.png", *on)
        assertFalse("not for a photo behind the switch", OwnBody.asks(Family.ANIMA_DIT, false, photo, photo.nodes.last()))
        toolsHere()
        assertNull(OwnBody.missing(app))
        assertEquals(0L, OwnBody.missingBytes(app))
        Segmenter.dir(app).deleteRecursively()
        assertEquals(NeedsDownload.SEGMENTER, OwnBody.missing(app))
        Parser.dir(app).deleteRecursively()
        assertEquals(NeedsDownload.PARSER, OwnBody.missing(app))
    }

    @Test
    fun `the setting is a node's own, listed only when on`() {
        assertEquals("false", anima.widgets.single { it.name == OwnBody.PARAM }.default)
        for (t in listOf(SdSampler.ANIMA_DIT_INPAINT, SdSampler.SDXL_SWAP, SdSampler.ZIMAGE)) assertTrue(t.name, t.widgets.none { it.name == OwnBody.PARAM })
        fun rows(vararg p: Pair<String, String>) = InfoKnobs.rows(anima.widgets, applyDefaults(anima.widgets, node(*p)), InfoKnobs.Facts()).map { it.first }
        assertTrue(OwnBody.PARAM in rows(*on))
        assertFalse(OwnBody.PARAM in rows(SdSampler.CONTROLNET to "openpose"))
        assertFalse("nothing to act on", OwnBody.PARAM in rows(SdSampler.CONTROLNET to "none", OwnBody.PARAM to "true"))
    }

    @Test
    fun `a person is everything but the pose and its strength`() {
        val p = mapOf("model" to "m", "seed" to "7", "steps" to "10", "loras" to "a:1", SdSampler.CONTROL_STRENGTH to "0.8")
        fun key(q: Map<String, String> = p, text: String = "a girl", w: Int = 512, refs: List<ByteArray> = emptyList()) = OwnBody.key(q, Value.Prompt(text, ""), w, 1024, refs)
        assertEquals(key(), key(p + (SdSampler.CONTROL_STRENGTH to "0.5") + (SdSampler.CONTROL_IMAGE to "x")))
        val others = listOf(key(p + ("seed" to "8")), key(p + ("model" to "n")), key(p + ("loras" to "a:0.5")), key(text = "a boy"), key(w = 768), key(refs = listOf(byteArrayOf(1))), key(refs = listOf(byteArrayOf(2))))
        assertEquals(others.size, (others - key()).toSet().size)
    }

    /** The flow a page shows: a person, a pose and a picture of the character. */
    private fun page(vararg p: Pair<String, String>, text: String = "a girl", pose: String = "walking", face: String = "/x/face.png", id: String = "a") = Graph(listOf(
        Node("prompt", "core.prompt", mapOf("prompt" to text, "negative" to "")),
        Node("pose", "core.image", mapOf("uri" to "/x/drawings/pose_${pose}_512x1024.png")),
        Node("face", "core.image", mapOf("uri" to face)),
        node(*on, *p, wires = sources("prompt" to "prompt", SdSampler.CONTROL to "pose", "reference" to "face")).copy(id = id),
    ))
    private fun seen(g: Graph, prefix: String = "") = OwnBody.shown(g, g.nodes.last(), prefix)
    private fun ran(g: Graph, asRan: Graph = g, key: String = "k") = OwnBody.drawn(g, asRan, g.nodes.last().id, key, "")

    @Test
    fun `the figure on show is this person's, and only this person's`() {
        assertEquals(OwnBody.Shown(OwnBody.Seen.NOT_YET, null), seen(page()))
        val body = run(ok())!!.body
        ran(page())
        assertEquals(OwnBody.Shown(OwnBody.Seen.MEASURED, body), seen(page()))
        for ((what, same) in mapOf(
            "another pose" to page(pose = "sitting"), "its strength" to page(SdSampler.CONTROL_STRENGTH to "0.4"),
            "the node's name" to page(id = "b"), "a fix afterwards" to page(com.abrah.nightmare.detail.Detailer.FIX_FACES to "true"),
        )) assertEquals(what, OwnBody.Seen.MEASURED, seen(same)!!.seen)
        for ((what, other) in mapOf(
            "prompt" to page(text = "a boy"), "seed" to page("seed" to "8"), "a random seed" to page("seed" to "0"), "model" to page("model" to "anima_base_1_0"),
            "size" to page("width" to "1024"), "steps" to page("steps" to "10"), "LoRA" to page(SdSampler.LORAS to "x:1"), "character" to page(face = "/x/other.png"),
            "how it is cut" to page(SdSampler.REF_W to "0.5"),
        )) assertEquals(what, OwnBody.Shown(OwnBody.Seen.NOT_YET, null), seen(other))
        assertEquals("the model's fixed prompt", OwnBody.Seen.NOT_YET, seen(page(), prefix = "90s look")!!.seen)
        assertNull("switched off", seen(page(OwnBody.PARAM to "false")))
        assertNull("a photo", seen(page().let { g -> Graph(g.nodes.map { if (it.id == "pose") it.copy(params = mapOf("uri" to "/sdcard/me.png")) else it }) }))
        OwnBody.forget()
        assertEquals("the app was restarted", OwnBody.Seen.NOT_YET, seen(page())!!.seen)
    }

    @Test
    fun `a random seed shows the last run's person, and its lock keeps them`() {
        val body = run(ok())!!.body
        ran(page("seed" to "0"), asRan = page("seed" to "4242"))
        assertEquals(OwnBody.Shown(OwnBody.Seen.LAST_RUN, body), seen(page("seed" to "0")))
        assertEquals("no seed written is a random one", OwnBody.Seen.LAST_RUN, seen(page("seed" to ""))!!.seen)
        assertEquals("locked", OwnBody.Shown(OwnBody.Seen.MEASURED, body), seen(page("seed" to "4242")))
        run(refused(), refused(), refused(), key = "next")
        ran(page("seed" to "0"), asRan = page("seed" to "77"), key = "next")
        assertEquals("the next run could not measure", OwnBody.Shown(OwnBody.Seen.REFUSED, null), seen(page("seed" to "0")))
        assertEquals("the one before is still known", OwnBody.Seen.MEASURED, seen(page("seed" to "4242"))!!.seen)
    }

    @Test
    fun `a whole Run tells the page whose body it used`() = runBlocking {
        sparseFile(SwapInputs.controlnetFile(app, AnimaControl.ID), 595_906_144L)
        toolsHere()
        val ops = HarnessOps(app, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} })
        val host = Recorder()
        ops.host = host; ops.relaunch = { true }
        val g = graph(readyPosePicture(app, ReadyPose.STANDING, 512, 1024), *on)
        val n = g.nodes.last()
        // Measured in an earlier run, under the name the run itself gives this person.
        val body = run(ok(), key = OwnBody.key(anima.effectiveParams(n), Value.Prompt("1girl, full body, garden", "blurry"), 512, 1024, emptyList()))!!.body
        assertEquals(OwnBody.Seen.NOT_YET, OwnBody.shown(g, n)!!.seen)
        assertNull(ops.runWorkflow(com.abrah.nightmare.canvas.Workflow(g, emptyMap())).error)
        assertEquals("known: no first drawing", 1, host.asked.size)
        assertEquals(OwnBody.Shown(OwnBody.Seen.MEASURED, body), OwnBody.shown(app, g, n))
    }

    @Test
    fun `the page draws the very picture the engine reads`() {
        val g = page(); val n = g.nodes.last(); val picture = skeleton(ReadyPose.WALKING)
        val posed = run(ok())!!
        ran(g)
        fun page(person: OwnBody.Shown?) = SdSampler.controlHintFor(app, n, anima.effectiveParams(n), picture, null, person = person)!!.bitmap!!
        fun run(own: OwnBody.Posed?) = SwapInputs.depthHint(app, picture, SwapInputs.OPENPOSE, SdSampler.controlFrame(n, anima.effectiveParams(n), false), 512, 1024, own = own).bitmap!!
        assertTrue("on the body", page(seen(g)).sameAs(run(posed)))
        assertTrue("without one", page(OwnBody.Shown(OwnBody.Seen.NOT_YET, null)).sameAs(run(null)))
        assertFalse("and the two differ", run(posed).sameAs(run(null)))
    }

    @Test
    fun `the words are added where the measured prompts had them`() {
        val end = " The whole body is visible from the head to the shoes, facing the viewer."
        assertEquals("1girl, full body, standing, arms at sides, garden. She is here.$end", OwnBody.prompt("1girl, full body, garden. She is here."))
        assertEquals("a girl, full body, standing, arms at sides.$end", OwnBody.prompt("a girl"))
        assertEquals("A girl. full body, standing, arms at sides.$end", OwnBody.prompt("A girl. "))
    }

    @Test
    fun `the person is told to face the viewer, unless the prompt says where to look`() {
        val words = "facing the viewer, looking at viewer, "
        assertEquals("safe, masterpiece, best quality, score_7, ${words}1girl, garden", PoseWords.facing("safe, masterpiece, best quality, score_7, 1girl, garden", ReadyPose.STANDING))
        assertEquals("${words}a girl", PoseWords.facing("a girl", ReadyPose.WALKING))
        for (t in listOf("1girl, from behind", "a man looking at the sea", "Side view of a boy")) assertEquals(t, PoseWords.facing(t, ReadyPose.STANDING))
        assertEquals("running is seen from the side", "a girl", PoseWords.facing("a girl", ReadyPose.RUNNING))
        assertEquals(listOf(4, 4, 4, 12), listOf(4, 8, 10, 30).map(OwnBody::stopAfter))
    }

    @Test
    fun `a direction is known in every language people type in`() {
        val named = mapOf(
            "ru" to listOf("девушка, вид сзади", "мужчина стоит спиной", "женщина сбоку", "портрет в профиль", "она смотрит в сторону", "он отвернулся"),
            "zh" to listOf("一个女孩，背影", "从后面看的男人", "侧面，女孩", "女孩的侧脸", "她看向远方", "从侧面看", "她移开视线", "女孩回头"),
            "zh traditional" to listOf("從後面看的男人", "側面", "女孩的側臉", "她轉頭"),
            "ja" to listOf("女の子、後ろ姿", "後ろから見た男", "横から見た女性", "横顔", "横を向いている", "目をそらしている", "遠くを見ている女の子"),
            "ko" to listOf("소녀, 뒷모습", "뒤에서 본 남자", "옆에서 본 여자", "옆모습", "프로필", "먼 곳을 바라보는 소녀", "고개를 돌린 여자"),
        )
        for ((l, all) in named) for (t in all) assertEquals("$l: $t", t, PoseWords.facing(t, ReadyPose.STANDING))
        for (t in listOf("девушка в саду, красное платье", "花园里的女孩，红色连衣裙", "庭にいる女の子、赤いドレス", "정원에 있는 소녀, 빨간 드레스", "a man in a park"))
            assertEquals("no direction in $t", "facing the viewer, looking at viewer, $t", PoseWords.facing(t, ReadyPose.STANDING))
    }

    @Test
    fun `finish now is neither offered in it nor taken by it`() = runBlocking {
        FinishNow.aside { FinishNow.frame(true, 3); assertFalse(FinishNow.shown || FinishNow.enabled) }
        FinishNow.frame(true, 3)
        assertTrue(FinishNow.shown && FinishNow.enabled)
    }

    @Test
    fun `a wide body makes a wide figure in the picture the engine reads`() {
        val picture = skeleton(ReadyPose.STANDING)
        val wide = BodyShape.of(share, emptyList())
        fun width(own: OwnBody.Posed?): Int {
            val b = SwapInputs.depthHint(app, picture, SwapInputs.OPENPOSE, null, 512, 1024, own = own).bitmap!!
            val y = 440
            return (0 until 512).count { (b.getPixel(it, y) and 0xFF) > 170 }
        }
        assertTrue("${width(OwnBody.Posed(ReadyPose.STANDING, wide))} against ${width(null)}", width(OwnBody.Posed(ReadyPose.STANDING, wide)) > 1.25 * width(null))
    }

    @Test
    fun `squares grow and shrink, and the piece under the taps stays`() {
        val w = 40; val h = 30
        fun box(x0: Int, y0: Int, x1: Int, y1: Int) = BooleanArray(w * h) { it % w in x0..x1 && it / w in y0..y1 }
        assertTrue(box(8, 7, 22, 22).contentEquals(Masks.grown(box(10, 9, 20, 20), w, h, 2)))
        assertTrue(box(10, 9, 20, 20).contentEquals(Masks.shrunk(box(8, 7, 22, 22), w, h, 2)))
        assertTrue("the picture's edge takes nothing away", box(0, 0, 18, 29).contentEquals(Masks.shrunk(box(0, 0, 20, 29), w, h, 2)))
        val two = BooleanArray(w * h) { box(1, 1, 5, 5)[it] || box(10, 10, 30, 25)[it] }
        assertTrue(box(1, 1, 5, 5).contentEquals(BodyOutline.piece(two, w, h, listOf(3f to 3f, 4f to 4f, 20f to 20f))))
        assertTrue("on none: the largest", box(10, 10, 30, 25).contentEquals(BodyOutline.piece(two, w, h, emptyList())))
        assertNotEquals(0, two.count { it })
    }
}
