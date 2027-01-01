package com.abrah.nightmare

import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.Pt
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.controlNetAbout
import com.abrah.nightmare.canvas.readyPosePicture
import com.abrah.nightmare.canvas.swapWired
import com.abrah.nightmare.canvas.switchingOffFor
import com.abrah.nightmare.canvas.switchingOnFor
import com.abrah.nightmare.pose.DepthFigure
import com.abrah.nightmare.pose.OpenPoseRender
import com.abrah.nightmare.pose.PoseDetector
import com.abrah.nightmare.pose.ReadyPose
import com.abrah.nightmare.pose.SkeletonReader
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Anima's ControlNet ([AnimaControl]): the Swap models' knobs and wires, a depth picture inside. */
@RunWith(RobolectricTestRunner::class)
class AnimaControlTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val anima = SdSampler.ANIMA_DIT
    private val file get() = SwapInputs.controlnetFile(app, AnimaControl.ID)

    @Before fun elite() = DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750"))
    @After fun back() { DeviceProbe.measuredForTest(null); file.delete() }

    private fun install() = sparseFile(file, 595_906_144L)

    private fun node(vararg p: Pair<String, String>, wires: Map<String, Source> = emptyMap()) =
        Node("a", anima.name, mapOf("model" to "anima_turbo_1_1", "width" to "832", "height" to "1216", *p), wires)

    @Test
    fun `the Swap models' knobs, without edges, on Anima alone`() {
        val swap = SdSampler.SDXL_SWAP.widgets.map { it.name }
        val knobs = listOf(SdSampler.CONTROLNET, SdSampler.CONTROL_STRENGTH, SdSampler.CONTROL_IMAGE, SdSampler.POSE_DETECTOR, SdSampler.CTL_X)
        for (k in knobs) assertTrue(k, k in swap && anima.widgets.any { it.name == k })
        assertEquals(listOf("none", "depth", "openpose"), anima.widgets.first { it.name == SdSampler.CONTROLNET }.options)
        assertEquals("0.8", anima.widgets.first { it.name == SdSampler.CONTROL_STRENGTH }.default)
        assertTrue(anima.inputs.any { it.name == SdSampler.CONTROL })
        for (t in listOf(SdSampler.ZIMAGE, SdSampler.ANIMA)) assertFalse(t.name, t.widgets.any { it.name == SdSampler.CONTROLNET } || t.inputs.any { it.name == SdSampler.CONTROL })
        assertFalse("not in that build.", AnimaControl.takes(Family.ANIMA_DIT, inBuild = false))
        // ⭐ Its Inpaint has the tile as a Swap model's has (Abraham: no differences between the two).
        assertEquals(anima.widgets.map { it.name }.filter { it.startsWith("control") }, SdSampler.ANIMA_DIT_INPAINT.widgets.map { it.name }.filter { it.startsWith("control") })
        for (t in listOf(SdSampler.SDXL_SWAP_INPAINT, SdSampler.ANIMA_DIT_INPAINT)) assertTrue(t.name, SdSampler.hasControlNet(t.name) && t.inputs.any { it.name == SdSampler.CONTROL })
    }

    @Test
    fun `offered where a character is, from the author's page, pinned and checked`() {
        fun caps(arch: Int, soc: String = "") = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)
        for (a in listOf(68, 69, 73, 75, 79, 81)) assertEquals("v$a", SnapRef.runsOn(caps(a)), ControlNetCatalog.buildFor(AnimaControl.ID, caps(a)) != null)
        assertNull(ControlNetCatalog.buildFor(AnimaControl.ID, caps(69)))
        assertNotNull(ControlNetCatalog.buildFor(AnimaControl.ID, caps(79)))
        val e = ControlNetCatalog.entry(AnimaControl.ID)!!
        assertEquals(64, e.sha256!!.length)
        assertTrue(e.base, Regex("https://huggingface.co/TaihoC/.*/resolve/[0-9a-f]{40}").matches(e.base))
        for (t in listOf("depth", "openpose")) assertEquals(AnimaControl.ID, ControlNetCatalog.idFor(Family.ANIMA_DIT, t))
    }

    @Test
    fun `each card says which models it is for`() {
        assertEquals(R.string.cn_about_anima, controlNetAbout(AnimaControl.ID))
        assertEquals(R.string.cn_about_sdxl, controlNetAbout("sdxl_openpose"))
        assertEquals(R.string.cn_about, controlNetAbout("openpose"))
    }

    @Test
    fun `steered is another launch, and off is the launch it always was`() {
        val plain = anima.contextKey(node())!!
        assertEquals(plain, anima.contextKey(node(SdSampler.CONTROLNET to "none", SdSampler.CONTROL_STRENGTH to "0.4")))
        assertEquals("edges, left by another model", plain, anima.contextKey(node(SdSampler.CONTROLNET to "canny")))
        val both = node(SdSampler.CONTROLNET to "openpose", wires = sources("reference" to "p"))
        assertEquals("a character with it", 1 to true, anima.contextKey(both)!!.let { it.snapRef to it.control })
        for (k in listOf("depth", "openpose")) assertEquals(k, plain.copy(control = true, npu = true), anima.contextKey(node(SdSampler.CONTROLNET to k)))
        assertEquals(mapOf("NM_ANIMA_CONTROL" to file.absolutePath), AnimaControl.env(app))
    }

    @Test
    fun `whole it costs more than plain Anima, and streams below that`() {
        val spec = ModelCatalog.byId("anima_turbo_1_1")
        fun plan(control: Boolean, free: Long) = DitMemoryPlan.plan(
            DitMemoryPlan.Request(spec, width = 1152, height = 896, control = control), DitMemoryPlan.Device(79, true, 12_000_000_000L, free),
        ).budget
        assertNull(plan(false, 5_000_000_000L))
        assertNull(plan(true, 8_000_000_000L))
        assertEquals("2", plan(true, 5_000_000_000L))
        // ⭐ Together with a character: dearer than either, never refused.
        fun whole(control: Boolean, characters: Int) = DitMemoryPlan.footprint(
            DitMemoryPlan.Request(spec, width = 1024, height = 1024, control = control, snapRef = characters), DitMemoryPlan.Device(79, true, 12_000_000_000L, 0L),
        )!!.whole!!
        assertTrue(whole(true, 1) > maxOf(whole(true, 0), whole(false, 1)))
        assertTrue(whole(true, 2) > whole(true, 1))
    }

    @Test
    fun `a wire into control reads depth, and one into reference stays a character`() {
        val g = Graph(listOf(node(wires = sources(SdSampler.CONTROL to "p", "reference" to "p")), Node("p", "core.image")))
        assertEquals("depth", g.switchingOnFor("a", SdSampler.CONTROL).byId["a"]!!.params[SdSampler.CONTROLNET])
        assertEquals(g, g.switchingOnFor("a", "reference"))
        val off = Graph(listOf(node(SdSampler.CONTROLNET to "depth")))
        assertEquals("none", off.switchingOffFor("a", SdSampler.CONTROL).byId["a"]!!.params[SdSampler.CONTROLNET])
        assertEquals(off, off.switchingOffFor("a", "reference"))
    }

    @Test
    fun `a ready pose is a picture node of its own, and none takes it away`() {
        val s = CanvasState(Workflow(Graph(listOf(node())), mapOf("a" to Pt(500f, 500f))))
        fun CanvasState.edit(k: String, v: String) = setParam("a", k, v).swapWired("a", k, v, this)
        val on = s.edit(SdSampler.CONTROLNET, "openpose").edit(SdSampler.CONTROL_IMAGE, "/x/pose.png")
        val pic = on.workflow.graph.byId["a"]!!.inputs[SdSampler.CONTROL]!!.node
        assertEquals("/x/pose.png", on.workflow.graph.byId[pic]!!.params["uri"])
        assertNull(on.edit(SdSampler.CONTROLNET, "none").workflow.graph.byId[pic])
    }

    @Test
    fun `every ready pose comes back out of its own skeleton`() {
        for (size in listOf(512 to 512, 700 to 1024, 1024 to 700)) for (p in ReadyPose.entries) {
            val (w, h) = size
            val want = p.pose(w.toFloat() / h)
            val drawn = OpenPoseRender.render(listOf(want), w, h)
            assertTrue("$p is taken for a skeleton", PoseDetector.looksLikeSkeleton(drawn))
            val got = SkeletonReader.people(drawn).single()
            for (i in 0 until OpenPoseRender.JOINTS) if (got.present[i]) {
                assertEquals("$p joint $i x", want.x[i] * w, got.x[i] * w, 3f)
                assertEquals("$p joint $i y", want.y[i] * h, got.y[i] * h, 3f)
            }
            // ⚠ One ear may lie under the other from the side; the body never.
            for (i in 0..13) assertTrue("$p joint $i", got.present[i])
        }
    }

    /** [b] at [scale] of its size, each pixel the mean of what it covers, as a picture made smaller is. */
    private fun smaller(b: android.graphics.Bitmap, scale: Float): Triple<IntArray, Int, Int> {
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val w = (b.width * scale).toInt(); val h = (b.height * scale).toInt()
        val fx = b.width.toFloat() / w; val fy = b.height.toFloat() / h
        return Triple(IntArray(w * h) { i ->
            val x0 = i % w * fx; val y0 = i / w * fy
            val sum = FloatArray(4)
            for (y in y0.toInt()..minOf(b.height - 1, (y0 + fy).toInt())) for (x in x0.toInt()..minOf(b.width - 1, (x0 + fx).toInt())) {
                val part = (minOf(x + 1f, x0 + fx) - maxOf(x.toFloat(), x0)) * (minOf(y + 1f, y0 + fy) - maxOf(y.toFloat(), y0))
                if (part <= 0) continue
                val p = px[y * b.width + x]
                for (c in 0..2) sum[c] += part * (p shr (16 - 8 * c) and 0xFF)
                sum[3] += part
            }
            (0..2).fold(0xFF) { a, c -> a shl 8 or (sum[c] / sum[3] + .5f).toInt() }
        }, w, h)
    }

    @Test
    fun `a skeleton made much smaller keeps its body, whose dots are a few soft pixels`() {
        for (scale in listOf(.75f, .5f, .4f, .33f)) for (p in ReadyPose.entries) {
            val want = p.pose(832f / 1216)
            val (px, w, h) = smaller(OpenPoseRender.render(listOf(want), 832, 1216), scale)
            val got = SkeletonReader.people(px, w, h)
            assertEquals("$p at $scale: people", 1, got.size)
            for (i in 0..13) {
                assertTrue("$p at $scale, joint $i", got[0].present[i])
                assertEquals("$p at $scale, joint $i x", want.x[i] * 832, got[0].x[i] * 832, 10f)
                assertEquals("$p at $scale, joint $i y", want.y[i] * 1216, got[0].y[i] * 1216, 10f)
            }
        }
    }

    @Test
    fun `two small people stay two, and a face whose nose is painted over stays on its body`() {
        val two = listOf(ReadyPose.WAVING, ReadyPose.HANDS_ON_HIPS).mapIndexed { i, p -> p.pose(1.2f).transformed(.8f, if (i == 0) -.18f else .18f, 0f) }
        val (px, w, h) = smaller(OpenPoseRender.render(two, 1216, 1024), .4f)
        val got = SkeletonReader.people(px, w, h).sortedBy { it.x[1] }
        assertEquals(2, got.size)
        for (k in 0..1) for (i in 0..13) assertEquals("person $k joint $i", two[k].x[i], got[k].x[i], .012f)
        val b = OpenPoseRender.render(listOf(ReadyPose.STANDING.pose(1f)), 1024, 1024)
        val all = IntArray(1024 * 1024); b.getPixels(all, 0, 1024, 0, 0, 1024, 1024)
        val nose = OpenPoseRender.jointColour(0) or (0xFF shl 24)
        val one = SkeletonReader.people(IntArray(all.size) { if (all[it] == nose) 0xFF shl 24 else all[it] }, 1024, 1024).single()
        assertTrue(!one.present[0] && (1..17).all { one.present[it] })
    }

    /** [b] at twice its size, each pixel four: dots of about 17 px. */
    private fun doubled(b: android.graphics.Bitmap): Triple<IntArray, Int, Int> {
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val w = b.width * 2
        return Triple(IntArray(px.size * 4) { px[it / w / 2 * b.width + it % w / 2] }, w, b.height * 2)
    }

    @Test
    fun `one arm in large dots is still that arm`() {
        val whole = ReadyPose.STANDING.pose(1f)
        val arm = OpenPoseRender.Pose().also { for (i in 2..4) it.set(i, whole.x[i], whole.y[i]) }
        val (px, w, h) = doubled(OpenPoseRender.render(listOf(arm), 512, 512))
        val got = SkeletonReader.people(px, w, h).single()
        assertEquals(listOf(2, 3, 4), (0 until OpenPoseRender.JOINTS).filter { got.present[it] })
        for (i in 2..4) assertEquals("joint $i", arm.x[i], got.x[i], .01f)
    }

    @Test
    fun `a person in large dots stays beside one in small soft dots`() {
        // The large one without a right forearm: a whole body would end the reading before the soft one.
        val large = ReadyPose.STANDING.pose(1f).also { it.present[4] = false }
        val (a, w, h) = doubled(OpenPoseRender.render(listOf(large), 512, 512))
        val small = ReadyPose.STANDING.pose(832f / 1216)
        val (b, bw, bh) = smaller(OpenPoseRender.render(listOf(small), 832, 1216), .4f)
        val wide = w + bw
        val px = IntArray(wide * h) { val x = it % wide; val y = it / wide; if (x < w) a[y * w + x] else if (y < bh) b[y * bw + x - w] else 0xFF shl 24 }
        val got = SkeletonReader.people(px, wide, h).sortedBy { it.x[1] }
        assertEquals("people", 2, got.size)
        for (i in 0..13) {
            assertEquals("large, joint $i", i != 4, got[0].present[i])
            assertTrue("small, joint $i", got[1].present[i])
        }
        assertEquals(large.x[1] * w / wide, got[0].x[1], .01f)
        assertEquals((w + small.x[1] * bw) / wide, got[1].x[1], .01f)
    }

    @Test
    fun `two people stay two, and a photo's worth of nothing is nobody`() {
        val two = listOf(ReadyPose.WAVING, ReadyPose.HANDS_ON_HIPS).mapIndexed { i, p -> p.pose(1.2f).transformed(.8f, if (i == 0) -.18f else .18f, 0f) }
        val got = SkeletonReader.people(OpenPoseRender.render(two, 1216, 1024)).sortedBy { it.x[1] }
        assertEquals(listOf(18, 18), got.map { it.count })
        assertEquals(two[0].x[1], got[0].x[1], .01f)
        assertTrue(SkeletonReader.people(IntArray(4096) { -0x1000000 }, 64, 64).isEmpty())
        assertTrue("nobody is an empty picture", DepthFigure.depth(emptyList(), 64, 64).all { it.toInt() == 0 })
    }

    @Test
    fun `a figure is near, the sky far, and the floor comes toward us`() {
        val w = 832; val h = 1216
        val pose = ReadyPose.STANDING.pose(w.toFloat() / h)
        val d = DepthFigure.depth(listOf(pose), w, h)
        fun at(x: Float, y: Float) = d[(y * h).toInt() * w + (x * w).toInt()].toInt() and 0xFF
        assertEquals(0, at(.02f, .02f))
        assertTrue("the chest", at(.5f, (pose.y[1] + pose.y[8]) / 2) in 190..245)
        val floor = listOf(.6f, .7f, .8f, .9f).map { at(.02f, it) }
        assertEquals("$floor", floor.sorted().distinct(), floor)
        // ⚠ Someone sitting has their knees nearer than their chest.
        val sit = ReadyPose.SITTING.pose(w.toFloat() / h)
        val s = DepthFigure.depth(listOf(sit), w, h)
        fun sat(i: Int) = s[(sit.y[i] * h).toInt() * w + (sit.x[i] * w).toInt()].toInt() and 0xFF
        assertTrue("${sat(9)} against ${sat(1)}", sat(9) > sat(1) + 15)
    }

    /** The runs of figure along one row of the picture, as shares of the person's height: (from, to), the middle of the picture at 0. */
    private fun outline(p: OpenPoseRender.Pose, w: Int, h: Int, y: Float, tall: Float): List<Pair<Float, Float>> {
        val d = DepthFigure.depth(listOf(p), w, h)
        val row = (y * h).toInt() * w
        // ⚠ The floor is behind a figure: what is brighter than the floor at the edge of the same row is the person.
        val floor = d[row].toInt() and 0xFF
        val on = (0 until w).filter { (d[row + it].toInt() and 0xFF) > floor + 8 }
        val runs = ArrayList<Pair<Int, Int>>()
        for (x in on) if (runs.isNotEmpty() && runs.last().second == x - 1) runs[runs.lastIndex] = runs.last().first to x else runs += x to x
        return runs.map { (a, b) -> (a - w / 2f) / (tall * h) to (b - w / 2f) / (tall * h) }
    }

    /** ⚠ 2026-12-27: a trunk as wide at the waist as at the chest, arms stuck to it: the people drawn from it were boxes. */
    @Test
    fun `a standing figure has a waist, and its arms hang free`() {
        for ((w, h) in listOf(512 to 1024, 1024 to 1024)) {
            val p = ReadyPose.STANDING.pose(w.toFloat() / h)
            val tall = (p.y[10] - p.y[1]) / .77f
            fun at(share: Float) = outline(p, w, h, p.y[1] + (share - .18f) * tall, tall)
            val waist = at(.38f)
            assertEquals("arm, trunk, arm: $waist", 3, waist.size)
            val trunk = waist[1].let { it.second - it.first }
            assertTrue("the waist $trunk", trunk in .12f..0.17f)
            assertTrue("air beside it: $waist", waist[1].first - waist[0].second > .03f && waist[2].first - waist[1].second > .03f)
            val chest = at(.24f).let { it.last().second - it.first().first }
            assertTrue("the shoulders $chest against the waist $trunk", chest > 1.5f * trunk)
        }
    }

    @Test
    fun `shoulders slope from the neck, and a head from the side keeps its nose`() {
        val w = 1024; val h = 1024
        val p = ReadyPose.STANDING.pose(1f)
        val d = DepthFigure.depth(listOf(p), w, h)
        fun top(x: Float) = (0 until h).first { (d[it * w + (x * w).toInt()].toInt() and 0xFF) > 150 }
        val near = top(p.x[1] + (p.x[5] - p.x[1]) * .45f); val far = top(p.x[5])
        assertTrue("$near then $far", far - near > 10)
        // ⚠ The nose of the running figure hung in the air before its head.
        val run = ReadyPose.RUNNING.pose(1f)
        val r = DepthFigure.depth(listOf(run), w, h)
        val y = (run.y[0] * h).toInt()
        for (x in (run.x[0] * w).toInt()..(run.x[16] * w).toInt()) assertTrue("a hole at $x", (r[y * w + x].toInt() and 0xFF) > 150)
    }

    private fun graph(uri: String, vararg p: Pair<String, String>) = Graph(
        listOf(
            Node("prompt", "core.prompt", mapOf("prompt" to "a girl", "negative" to "")),
            Node("pose", "core.image", mapOf("uri" to uri)),
            node("seed" to "1", "steps" to "10", *p, wires = sources("prompt" to "prompt", SdSampler.CONTROL to "pose")),
        ),
    )

    @Test
    fun `the engine gets the figure's depth, at the picture's own size`() = runBlocking {
        LastUse.forget()
        install()
        val host = WholeRenderHost()
        val uri = readyPosePicture(app, ReadyPose.STANDING, 832, 1216)
        Executor(host, android = app).run(graph(uri, SdSampler.CONTROLNET to "openpose", SdSampler.CONTROL_STRENGTH to "0.6"))
        val c = host.control!!
        assertEquals(0.6, c.strength, 1e-9); assertEquals(0.5, c.end, 1e-9)
        // ⭐ …and the run is written down for "Recently used first" in Models: the model and its ControlNet.
        assertTrue(LastUse.all(app).keys.toString(), LastUse.all(app).keys.containsAll(listOf(AnimaControl.ID, graph(uri).nodes.last().params.getValue("model"))))
        val b = BitmapFactory.decodeByteArray(c.png, 0, c.png!!.size)
        assertEquals(832 to 1216, b.width to b.height)
        val chest = b.getPixel(416, 400)
        assertTrue("grey and near", (chest and 0xFF) > 180 && (chest shr 16 and 0xFF) == (chest and 0xFF))
        Executor(host, android = app).run(graph(uri, SdSampler.CONTROLNET to "none"))
        assertNull("off sends nothing", host.control)
    }

    // ⚠ NATIVE: the mask is an ALPHA_8 bitmap, which Robolectric's plain mode cannot read.
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test
    fun `an inpaint sends the mask and the pose, at the picture's own size`() = runBlocking {
        install()
        val host = WholeRenderHost()
        val uri = readyPosePicture(app, ReadyPose.STANDING, 832, 1216)
        val photo = java.io.File(app.cacheDir, "photo.png").apply { writeBytes(ditSolidPng(832, 1216, 0xFF3366AA.toInt())) }.absolutePath
        val white = java.io.File(app.cacheDir, "mask.png").apply { writeBytes(ditSolidPng(832, 1216, -1)) }.absolutePath
        val g = graph(uri, SdSampler.CONTROLNET to "openpose")
        val inpaint = Graph(
            g.nodes.map { n -> if (n.id != "a") n else n.copy(type = SdSampler.ANIMA_DIT_INPAINT.name, inputs = n.inputs + sources("image" to "photo", "mask" to "white")) } +
                Node("photo", "core.image", mapOf("uri" to photo)) + Node("white", "core.image", mapOf("uri" to white)),
        )
        val run = Executor(host, android = app).run(inpaint)
        assertNotNull("no depth picture was sent: $run", host.control)
        val b = host.control!!.let { BitmapFactory.decodeByteArray(it.png!!, 0, it.png!!.size) }
        assertNotNull(host.mask)
        val sent = BitmapFactory.decodeByteArray(host.image!!, 0, host.image!!.size)
        assertEquals(sent.width to sent.height, b.width to b.height)
        assertTrue("the figure is in it", (b.getPixel(b.width / 2, b.height / 3) and 0xFF) > 180)
    }

    @Test
    fun `not downloaded says so before the engine is asked`() = runBlocking {
        val host = WholeRenderHost()
        val uri = readyPosePicture(app, ReadyPose.WAVING, 832, 1216)
        val on = SdSampler.CONTROLNET to "openpose"
        val missing = runCatching { Executor(host, android = app).run(graph(uri, on)) }
        assertTrue(AnimaControl.asks(Family.ANIMA_DIT, node(on), DeviceProbe.caps(), installed = false))
        assertEquals("nothing was rendered: $missing", 0, host.renders)
    }
}
