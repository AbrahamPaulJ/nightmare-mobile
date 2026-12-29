package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.carryingFlow
import com.abrah.nightmare.canvas.swapWired
import com.abrah.nightmare.pose.PosePeople
import com.abrah.nightmare.pose.WholeBodyPose
import kotlinx.coroutines.cancel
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
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ⭐ Pose in Inpaint's ControlNet ([AnimaPose]) and Inpaint fix ([InpaintFix]): the nets at launch, what a run sends, and where they are offered. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AnimaPoseTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val inpaint = SdSampler.ANIMA_DIT_INPAINT
    private val dir get() = SwapInputs.controlnetFile(app, AnimaPose.ID).parentFile!!
    private val elite = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")

    @Before fun phone() { DeviceProbe.measuredForTest(elite); CpuFeatures.i8mmForTest = true; PosePeople.forget() }
    @After fun back() { DeviceProbe.measuredForTest(null); CpuFeatures.i8mmForTest = null; PosePeople.forget(); dir.deleteRecursively(); AnimaNets.idle(); AnimaNets.refresh(app); WholeBodyPose.dir(app).deleteRecursively() }

    private fun node(vararg p: Pair<String, String>, type: SdSampler = inpaint) =
        Node("a", type.name, mapOf("model" to "anima_turbo_1_1", "width" to "832", "height" to "1216", *p))
    private val on = SdSampler.CONTROLNET to "openpose"

    @Test
    fun aLaunchOfItsOwnAndNeverWithDepth() {
        val plain = inpaint.contextKey(node())!!
        assertEquals("off is the launch it always was", plain, inpaint.contextKey(node(SdSampler.CONTROLNET to "none")))
        assertEquals(plain.copy(nets = AnimaNets.POSE, npu = true), inpaint.contextKey(node(on)))
        assertEquals("depth is as it was", plain.copy(control = true, npu = true), inpaint.contextKey(node(SdSampler.CONTROLNET to "depth")))
        assertEquals("a pose picture of its own is the depth figure's", plain.copy(control = true, npu = true), inpaint.contextKey(node(on, SdSampler.CONTROL_IMAGE to "/c.png")))
        assertEquals("not in text to image", 0, SdSampler.ANIMA_DIT.contextKey(node(on, type = SdSampler.ANIMA_DIT))!!.nets)
        net(InpaintFix.ID); net(AnimaPose.ID)
        val both = plain.copy(nets = 3, npu = true)
        assertEquals("the fix is on by default", both, inpaint.contextKey(node()))
        assertEquals(both, inpaint.contextKey(node(on)))
        assertEquals("a pose without the fix keeps the same engine", both, inpaint.contextKey(node(on, InpaintFix.PARAM to "false")))
        assertEquals("switched off, the launch it always was", plain, inpaint.contextKey(node(InpaintFix.PARAM to "false")))
        assertEquals("depth has the engine to itself", plain.copy(control = true, npu = true), inpaint.contextKey(node(SdSampler.CONTROLNET to "depth")))
        assertEquals("not in text to image", 0, SdSampler.ANIMA_DIT.contextKey(node(type = SdSampler.ANIMA_DIT))!!.nets)
        CpuFeatures.i8mmForTest = false
        assertEquals("the GPU engine draws the depth figure", plain.copy(control = true, npu = true), inpaint.contextKey(node(on)))
    }

    @Test
    fun offeredWithTheEngineThatHasTheNets() {
        assertTrue("the NPU engine", DitEngine.interfaceOf(DitEngine.npuPin) >= 114)
        assertTrue(AnimaPose.offered(node()))
        assertEquals(listOf("depth", "openpose"), SwapInputs.offeredFor(Family.ANIMA_DIT, node()).sorted())
        assertFalse("text to image", AnimaPose.offered(node(type = SdSampler.ANIMA_DIT)))
        assertFalse("the GPU engine", AnimaPose.ready(elite, engine = 112))
        assertFalse("an 8 Gen 1", AnimaPose.ready(elite.copy(arch = 69), engine = 114))
        // ⚠ The other engine on this same phone: the page is what it was.
        CpuFeatures.i8mmForTest = false
        assertEquals(listOf("depth"), SwapInputs.offeredFor(Family.ANIMA_DIT, node()))
    }

    /** ⭐ Info lists what the run read: the ControlNet and its strength, and not the settings a pose sets aside. */
    @Test
    fun infoSaysWhatTheRunRead() {
        fun rows(pose: Boolean) = InfoKnobs.rows(inpaint.widgets, applyDefaults(inpaint.widgets, node(SdSampler.CONTROLNET to if (pose) "openpose" else "depth")), InfoKnobs.Facts(image = true, mask = true, maskPose = pose)).map { it.first }
        for (k in listOf(SdSampler.CONTROLNET, SdSampler.CONTROL_STRENGTH)) assertTrue(k, k in rows(true) && k in rows(false))
        for (k in listOf(MaskCropNode.ONLY_MASKED, "grow")) assertTrue(k, k !in rows(true) && k in rows(false))
        assertFalse(SdSampler.POSE_DETECTOR in rows(true))
        fun fix(used: Boolean, vararg p: Pair<String, String>) =
            InfoKnobs.rows(inpaint.widgets, applyDefaults(inpaint.widgets, node(*p)), InfoKnobs.Facts(image = true, mask = true, inpaintFix = used)).toMap()[InpaintFix.PARAM]
        assertEquals(InfoKnobs.Row.Switch(true), fix(true))
        assertNull("on, and not used: its file was not there", fix(false))
        assertEquals(InfoKnobs.Row.Switch(false), fix(false, InpaintFix.PARAM to "false"))
    }

    private fun points(scene: String) = ByteBuffer.wrap(javaClass.getResourceAsStream("/anima-pose/$scene-133.dat")!!.readBytes())
        .order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also(b::get) }

    /** The author's file of [id], by its size alone, and the engine's beside it: what is in them is AnimaPosePackTest's. */
    private fun net(id: String) {
        sparseFile(SwapInputs.controlnetFile(app, id), ControlNetCatalog.buildFor(id, elite)!!.bytes)
        AnimaNets.file(app, AnimaNets.installed(app)).writeText("made")
        AnimaNets.refresh(app)
    }

    private fun files() {
        net(InpaintFix.ID); net(AnimaPose.ID)
        val d = WholeBodyPose.file(app)
        sparseFile(d, WholeBodyPose.BYTES); sparseFile(WholeBodyPose.finderFile(app), WholeBodyPose.FINDER_BYTES)
        File(WholeBodyPose.dir(app), ".rev").writeText("9")
        assertTrue(WholeBodyPose.readsPictures(app))
    }

    private fun run(host: WholeRenderHost, mask: String, vararg p: Pair<String, String>, times: Int = 1): GraphRun =
        runBlocking { Executor(host, android = app).run(graph(times, mask, *p)) }

    private fun graph(times: Int, mask: String, vararg p: Pair<String, String>): Graph {
        val photo = File(app.cacheDir, "photo.png").apply { writeBytes(ditSolidPng(832 * times, 1216 * times, 0xFF3366AA.toInt())) }.absolutePath
        return Graph(listOf(
            Node("prompt", "core.prompt", mapOf("prompt" to "a knight", "negative" to "")),
            Node("photo", "core.image", mapOf("uri" to photo)),
            node("seed" to "1", MaskNode.OPS to mask, "grow" to "0.02", MaskCropNode.ONLY_MASKED to "false", "denoise" to "1.0", *p)
                .copy(inputs = sources("prompt" to "prompt", "image" to "photo")),
        ))
    }

    /** A thick line down the middle of the picture. */
    private val stroke = MaskState(listOf(MaskOp.Stroke(MaskStrokeData(listOf(.5f to .1f, .5f to .9f), .3f)))).encode()

    @Test
    fun aRunSendsTheBodyAndTheScene() {
        files()
        PosePeople.boxesForTest = { listOf(floatArrayOf(0f, 0f, 832f, 1216f)) }
        PosePeople.pointsForTest = { points("6-coffee") }
        val host = WholeRenderHost()
        val r = run(host, stroke, on, SdSampler.CONTROL_STRENGTH to "1.3")
        val c = host.control
        assertNotNull("nothing was sent: ${r.error}", c)
        assertEquals(1.3, c!!.strength, 1e-9); assertEquals(1.0, c.end, 1e-9); assertEquals(InpaintFix.STRENGTH, c.scene, 1e-9)
        val b = BitmapFactory.decodeByteArray(c.png, 0, c.png!!.size)
        assertEquals(832 to 1216, b.width to b.height)
        assertEquals("black around the body", 0xFF000000.toInt(), b.getPixel(3, 3))
        fun white(png: ByteArray): Int = BitmapFactory.decodeByteArray(png, 0, png.size).let { m -> (0 until m.width).count { m.getPixel(it, m.height / 2) and 0xFF > 127 } }
        val grown = white(host.mask!!)
        run(host, stroke, on, InpaintFix.PARAM to "false")
        assertNotNull(host.control!!.png); assertEquals("the pose alone", 0.0, host.control!!.scene, 1e-9)
        run(host, stroke, InpaintFix.PARAM to "false")
        assertNull("off sends nothing", host.control)
        // 5 % of 832 on each side.
        assertEquals(82, grown - white(host.mask!!), 3)
    }

    /** ⚠ The nets were studied on whole pictures: "Only masked", on by default, cuts nothing while the pose is kept. */
    @Test
    fun aRunWithAPoseNeverCuts() {
        files()
        PosePeople.boxesForTest = { listOf(floatArrayOf(0f, 0f, 832f, 1216f)) }
        PosePeople.pointsForTest = { points("6-coffee") }
        // ⚠ On a photo larger than the render: there is nothing to cut on one of its size.
        val small = MaskState(listOf(MaskOp.Stroke(MaskStrokeData(listOf(.5f to .45f, .5f to .55f), .1f)))).encode()
        fun mask(vararg p: Pair<String, String>): ByteArray = WholeRenderHost().also { run(it, small, *p, times = 2) }.mask!!
        assertTrue(mask(on, MaskCropNode.ONLY_MASKED to "false").contentEquals(mask(on, MaskCropNode.ONLY_MASKED to "true")))
        assertFalse("without a pose it does", mask(MaskCropNode.ONLY_MASKED to "false").contentEquals(mask(MaskCropNode.ONLY_MASKED to "true")))
    }

    private fun assertEquals(want: Int, got: Int, by: Int) = assertTrue("$got, not $want", Math.abs(got - want) <= by)

    @Test
    fun nobodyInTheMaskIsSaidAndTheSceneNetGoesAlone() {
        files()
        PosePeople.boxesForTest = { emptyList() }
        PosePeople.pointsForTest = { FloatArray(399) }
        val host = WholeRenderHost()
        val r = run(host, stroke, on)
        assertEquals("${r.error}", 1, host.renders)
        assertNull(host.control!!.png)
        assertEquals(InpaintFix.STRENGTH, host.control!!.scene, 1e-9)
        run(host, stroke, on, InpaintFix.PARAM to "false")
        assertNull("no pose and no fix: nothing to send", host.control)
    }

    /** ⭐ Inpaint fix with no ControlNet: the model alone, "Only masked" and Grow as ever. Without its file a run is what it was, and nothing is asked. */
    @Test
    fun theFixGoesAloneAndIsNeverAskedFor() {
        val host = WholeRenderHost()
        val before = run(host, stroke)
        assertNull("${before.error}", before.missing)
        assertEquals(1, host.renders); assertNull(host.control)
        val mask = host.mask!!
        net(InpaintFix.ID)
        run(host, stroke)
        assertNull("no picture of a body", host.control!!.png)
        assertEquals(InpaintFix.STRENGTH, host.control!!.scene, 1e-9)
        assertTrue("the same mask", mask.contentEquals(host.mask!!))
        assertTrue(inpaint.effectiveParams(node())[InpaintFix.PARAM] == "true")
        assertTrue("a run with depth is not one with the fix", inpaint.effectiveParams(node(SdSampler.CONTROLNET to "depth"))[InpaintFix.PARAM] == "false")
        CpuFeatures.i8mmForTest = false
        assertFalse("the GPU engine", InpaintFix.on(node()))
        CpuFeatures.i8mmForTest = true
        try {
            DitRoute.set(app, "anima_turbo_1_1", RunOn.CPU)
            assertFalse("Run on CPU stays there", InpaintFix.on(node()))
        } finally { DitRoute.set(app, "anima_turbo_1_1", RunOn.AUTO) }
        assertTrue("Turbo 1.2b", InpaintFix.on(node("model" to "anima_turbo_1_2b")))
        // ⚠ 40 blocks: the engine fails a picture asked for with these nets, so its runs are what they were, a pose included.
        val big = node("model" to "anima_29b_preview")
        assertFalse(InpaintFix.on(big)); assertFalse(InpaintFix.offered(big)); assertFalse(AnimaPose.offered(big))
        assertEquals(0, inpaint.contextKey(big)!!.nets)
        assertEquals(0, inpaint.contextKey(big.copy(params = big.params + on))!!.nets)
    }

    /** ⭐ The switch changed between two Runs: the second Run itself starts the engine again, once, and draws. With Pose on it does not even that. */
    @Test
    fun aChangedSwitchIsOneRestartInsideTheNextRun() {
        files()
        PosePeople.boxesForTest = { listOf(floatArrayOf(0f, 0f, 832f, 1216f)) }
        PosePeople.pointsForTest = { points("6-coffee") }
        var launched: ContextKey? = inpaint.contextKey(node())
        val starts = ArrayList<Int>()
        val host = WholeRenderHost()
        val ex = Executor(host, android = app, loadedKey = { launched }, 
            // ⚠ Asked once in every Run that draws, so it starts one only for another key, as [HarnessOps.ensureBackend] does.
            switchKey = { k -> if (k != launched) { starts += k.nets; launched = k }; true })
        fun go(vararg p: Pair<String, String>) = runBlocking { ex.run(graph(1, stroke, *p)) }
        for (p in listOf(emptyArray(), arrayOf(InpaintFix.PARAM to "false"), arrayOf(InpaintFix.PARAM to "true"), arrayOf(on), arrayOf(on, InpaintFix.PARAM to "false"))) {
            val r = go(*p)
            assertNull("${p.toList()}", r.error)
        }
        assertEquals("off is one start; on again is the first picture, kept, and starts none; Pose is one, and the switch under it none", listOf(0, 3), starts)
        // ⚠ What a Run does about an engine that is still loading: another launch replaces it, the same one is waited for ([HarnessOps.ensureBackend]).
        val fixed = inpaint.contextKey(node())!!; val plain = inpaint.contextKey(node(InpaintFix.PARAM to "false"))!!
        assertEquals(Silent.REPLACE, whenSilent(true, fixed, plain))
        assertEquals(Silent.WAIT, whenSilent(true, plain, plain))
    }

    /** ⭐ Which phones load the model in pieces only because of the fix: an 8 Elite or newer with less than about 6.5 GB free. An older chip does it either way. */
    @Test
    fun inPiecesOnlyWhereItIsShortOfMemory() {
        val spec = ModelCatalog.byId("anima_turbo_1_1")
        fun pieces(arch: Int, freeMb: Long, nets: Int, control: Boolean = false, w: Int = 832, h: Int = 1216) = DitMemoryPlan.plan(
            DitMemoryPlan.Request(spec, Family.ANIMA_DIT, w, h, control = control, nets = nets),
            DitMemoryPlan.Device(arch, known = true, ramBytes = 12L shl 30, availBytes = freeMb * 1_000_000),
        ).budget != null
        assertFalse("without it, whole whatever is free", pieces(79, 4000, 0))
        for (n in 1..3) { assertTrue("$n", pieces(79, 6500, n)); assertFalse("$n", pieces(79, 6650, n)) }
        assertTrue("never whole under 6.5, however small", pieces(79, 6400, AnimaNets.SCENE, w = 512, h = 512))
        assertTrue("depth keeps its own, larger", pieces(79, 6900, 0, control = true))
        for (arch in listOf(73, 75)) for (free in listOf(4000L, 9000L)) assertEquals("v$arch", pieces(arch, free, 0), pieces(arch, free, AnimaNets.SCENE))
    }

    /** ⭐ One file for the engine, of what is installed; the author's own stay, so the second net brings only itself. */
    @Test
    fun theEnginesFileFollowsWhatIsInstalled() {
        assertEquals(emptyMap<String, String>(), AnimaNets.env(app, AnimaNets.SCENE))
        net(InpaintFix.ID)
        assertEquals(mapOf("NM_ANIMA_LLLITE" to AnimaNets.file(app, 1).absolutePath), AnimaNets.env(app, AnimaNets.SCENE))
        assertEquals(65_772_872L + 4, ControlNetCatalog.bytesOnDisk(app, InpaintFix.ID))
        net(AnimaPose.ID)
        assertEquals(3, AnimaNets.here)
        assertTrue("the running engine opens its file at every picture: it stays", AnimaNets.file(app, 1).isFile)
        assertTrue("both authors' files are kept", InpaintFix.ID.let { SwapInputs.controlnetFile(app, it).isFile } && SwapInputs.controlnetFile(app, AnimaPose.ID).isFile)
        AnimaNets.env(app, 3); AnimaNets.refresh(app)
        assertFalse("started again, nothing reads it", AnimaNets.file(app, 1).exists())
        ControlNetCatalog.delete(app, InpaintFix.ID)
        assertTrue("the one in use", AnimaNets.file(app, 3).isFile)
        AnimaNets.idle(); AnimaNets.refresh(app)
        assertFalse(AnimaNets.file(app, 3).exists())
    }

    /** ⭐⭐ The engine's file cannot be made (files of zeros here, a full disk on a phone): Inpaint runs as it did, and only a pose is refused. */
    @Test
    fun theFixIsNeverWhyARunIsRefused() {
        sparseFile(SwapInputs.controlnetFile(app, InpaintFix.ID), 65_772_872L)
        AnimaNets.changed(app, InpaintFix.ID)
        assertEquals(1, AnimaNets.installed(app)); assertEquals(0, AnimaNets.here)
        assertFalse(InpaintFix.on(node()))
        assertEquals(0, inpaint.contextKey(node())!!.nets)
        val host = WholeRenderHost()
        assertNull(run(host, stroke).error); assertNull(host.control)
        assertNotNull("every Run tries again and says why not", AnimaNets.prepare(app))
        // The fix ready, then a pose that cannot be joined to it: the fix goes on alone.
        net(InpaintFix.ID)
        sparseFile(SwapInputs.controlnetFile(app, AnimaPose.ID), 51_133_584L)
        AnimaNets.changed(app, AnimaPose.ID)
        assertEquals(1, AnimaNets.here); assertTrue(InpaintFix.on(node()))
        assertEquals(1, AnimaNets.env(app, inpaint.contextKey(node())!!.nets).size)
        assertTrue("a pose says so", runCatching { AnimaNets.env(app, inpaint.contextKey(node(on))!!.nets) }.exceptionOrNull() is java.io.IOException)
    }

    /** ⭐ A Run makes the engine's file only for a node that would use it: on a full disk every other Run would try again and say so in red. */
    @Test
    fun onlyARunThatUsesThemMakesTheirFile() {
        for (n in listOf(node(), node(on), node(on, InpaintFix.PARAM to "false"))) assertTrue("${n.params}", AnimaNets.usedBy(n))
        for (n in listOf(
            node(InpaintFix.PARAM to "false"), node(SdSampler.CONTROLNET to "depth"), node("model" to "anima_29b_preview"), node(type = SdSampler.ANIMA_DIT),
        )) assertFalse("${n.type} ${n.params}", AnimaNets.usedBy(n))
        sparseFile(SwapInputs.controlnetFile(app, InpaintFix.ID), 65_772_872L)
        val said = java.util.concurrent.CopyOnWriteArrayList<String>()
        val ops = HarnessOps(app, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) { if (bad) said += text } })
        fun launch(vararg p: Pair<String, String>) {
            said.clear()
            val g = graph(1, stroke, *p)
            // ⚠ Off the main thread, whose posted work is run here: a launch waits for some of it.
            val t = Thread { runBlocking { ops.ensureBackendFor(g) } }.apply { start() }
            repeat(1000) { if (t.isAlive) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10) } }
            assertFalse("the launch ended", t.isAlive)
        }
        launch()
        assertTrue("$said", said.any { "Inpaint fix or Pose could not be made ready" in it })
        launch(InpaintFix.PARAM to "false")
        assertTrue("$said", said.none { "Inpaint fix or Pose" in it })
    }

    /** ⭐ A download that ended after the engine was started: this picture is drawn without the fix, not failed for it. */
    @Test
    fun anEngineStartedWithoutTheFixIsNotAskedForIt() {
        net(InpaintFix.ID)
        val launched = BackendProcess::class.java.getDeclaredField("launchedKey").apply { isAccessible = true }
        val before = launched.get(BackendProcess)
        try {
            val host = WholeRenderHost()
            launched.set(BackendProcess, inpaint.contextKey(node())!!.copy(nets = 0))
            assertNull(run(host, stroke).error); assertNull(host.control)
            launched.set(BackendProcess, inpaint.contextKey(node()))
            assertNull(run(host, stroke).error); assertEquals(InpaintFix.STRENGTH, host.control!!.scene, 1e-9)
        } finally { launched.set(BackendProcess, before) }
    }

    /** ⭐⭐ Another model takes Pose away and gives back what it took, by every way a model is changed. */
    @Test
    fun anotherModelGivesBackWhatPoseTook() {
        val had = node("denoise" to "0.6", SdSampler.CONTROL_STRENGTH to "0.7")
        val posed = AnimaPose.entered(had, had.copy(params = had.params + on))
        assertEquals("1.0", posed.params["denoise"])
        val turbo = AnimaPose.left(posed, posed.copy(params = posed.params + ("model" to "anima_turbo_1_2b")))
        assertEquals("the other turbo keeps it", "1.0", turbo.params["denoise"]); assertTrue(AnimaPose.on(turbo))
        for (id in listOf("anima_29b_preview", "z_image_turbo")) {
            val n = retargetedGraph(Graph(listOf(posed)), NODE_TYPES, ModelCatalog.byId(id)!!).byId.getValue("a")
            assertEquals(id, "0.6", n.params["denoise"]); assertEquals(id, "0.7", n.params[SdSampler.CONTROL_STRENGTH])
            assertFalse(id, AnimaPose.BEFORE in n.params)
            assertFalse("$id: no depth figure in its place", AnimaControl.on((NODE_TYPES[n.type] as SdSampler).family, n))
        }
        // ⚠ …but a Fill model runs at 1.0 whatever was kept, and only the strength is given back.
        val fill = retargetedGraph(Graph(listOf(posed)), NODE_TYPES, ModelCatalog.builtIn.first { it.fill }).byId.getValue("a")
        assertEquals("1.0", fill.params["denoise"]); assertEquals("0.7", fill.params[SdSampler.CONTROL_STRENGTH])
        val selected = SelectedModel.id
        val vm = HarnessViewModel(app)
        try {
            for (id in listOf("anima_29b_preview", "z_image_turbo", ModelCatalog.builtIn.first { it.fill }.id)) {
                val photo = Node("photo", "core.image", mapOf("uri" to "/none/photo.png"))
                vm.editCanvas { it.copy(workflow = it.workflow.copy(graph = Graph(listOf(photo, had.copy(inputs = sources("image" to "photo")))))) }
                vm.editCanvas { it.setParam("a", SdSampler.CONTROLNET, "openpose").swapWired("a", SdSampler.CONTROLNET, "openpose", it) }
                assertEquals("1.0", vm.canvas.workflow.graph.byId.getValue("a").params["denoise"])
                assertEquals("photo", vm.canvas.workflow.graph.byId.getValue("a").inputs[SdSampler.CONTROL]?.node)
                val spec = ModelCatalog.byId(id)!!
                vm.applyNodeModel("a", spec, SdSampler.typeFor(spec.family, true), takeRecipe = false)
                val n = vm.canvas.workflow.graph.byId.getValue("a")
                assertEquals(id, if (spec.fill) "1.0" else "0.6", n.params["denoise"]); assertFalse(id, AnimaPose.BEFORE in n.params)
                assertFalse(id, AnimaControl.on((NODE_TYPES[n.type] as SdSampler).family, n))
                assertNull("$id: no wire that does nothing", n.inputs[SdSampler.CONTROL]); assertEquals("photo", n.inputs["image"]?.node)
            }
        } finally { vm.viewModelScope.cancel(); SelectedModel.set(app, selected) }
    }

    /** ⚠ Swap flow to Image to image: the same setting is the depth figure there, another picture without a word. It goes, and the list says so. */
    @Test
    fun aSwapToAFlowWithoutAMaskLeavesPoseBehindAndSaysSo() {
        val photo = Node("photo", "core.image", mapOf("uri" to "/p/photo.png"))
        fun swapped(kind: String, toType: SdSampler): Pair<Node, List<Int>> {
            val had = node(SdSampler.CONTROLNET to kind, SdSampler.CONTROL_STRENGTH to "0.7").copy(inputs = sources("image" to "photo", SdSampler.CONTROL to "photo"))
            val old = Graph(listOf(photo, had))
            val fresh = Graph(listOf(photo.copy(params = mapOf("uri" to "")), node(type = toType).copy(inputs = sources("image" to "photo"))))
            val after = com.abrah.nightmare.canvas.CanvasState(com.abrah.nightmare.canvas.Workflow(fresh, emptyMap())).carryingFlow(old, NODE_TYPES).workflow.graph
            return after.byId.getValue("a") to com.abrah.nightmare.canvas.swapDrops(old, after).map { it.label }
        }
        val (still, dropped) = swapped("openpose", SdSampler.ANIMA_DIT)
        assertFalse(AnimaControl.on(Family.ANIMA_DIT, still)); assertNull(still.inputs[SdSampler.CONTROL])
        assertTrue("its strength is the pose net's", still.params[SdSampler.CONTROL_STRENGTH] != "0.7")
        assertEquals(listOf(R.string.cn_label), dropped)
        val (inpainted, none) = swapped("openpose", inpaint)
        assertTrue("control: Inpaint keeps it", AnimaPose.on(inpainted)); assertEquals("0.7", inpainted.params[SdSampler.CONTROL_STRENGTH]); assertEquals(emptyList<Int>(), none)
        val (depth, nothing) = swapped("depth", SdSampler.ANIMA_DIT)
        assertEquals("control: depth goes along", "depth", depth.params[SdSampler.CONTROLNET]); assertEquals(emptyList<Int>(), nothing)
    }

    @Test
    fun aMissingDownloadIsAskedFor() {
        val host = WholeRenderHost()
        assertEquals(AnimaPose.ID, run(host, stroke, on).missing)
        assertEquals(0, host.renders)
        assertTrue(AnimaPose.asks(Family.ANIMA_DIT, true, node(on), elite, installed = false))
        assertNotNull(ControlNetCatalog.buildFor(AnimaPose.ID, elite))
        assertNull("the depth net keeps its own", ControlNetCatalog.entry(AnimaControl.ID)!!.named)
    }

    /** ⭐ Each is its author's file at one revision, with its checksum: a wrong one is refused by the catalogue as every other. */
    @Test
    fun eachDownloadIsTheAuthorsOwn() {
        for ((id, bytes) in listOf(InpaintFix.ID to 65_772_872L, AnimaPose.ID to 51_133_584L)) {
            val e = ControlNetCatalog.entry(id)!!
            assertEquals(bytes, ControlNetCatalog.buildFor(id, elite)!!.bytes)
            assertEquals(64, e.sha256!!.length)
            assertTrue(e.base, Regex("/resolve/[0-9a-f]{40}$").containsMatchIn(e.base))
        }
    }

    /** ⚠ Clear around it, not black: it lies over the photo and the mask's colour. */
    @Test
    fun theSkeletonIsClearAroundIt() {
        val b = AnimaPose.skeletons(listOf(points("6-coffee")), 832, 1216)
        val px = IntArray(832 * 1216).also { b.getPixels(it, 0, 832, 0, 0, 832, 1216) }
        val drawn = px.filter { it != 0 }
        assertTrue("${drawn.size} of ${px.size} are drawn", drawn.size in 500..px.size / 5)
        assertTrue("solid where it is drawn", drawn.all { it ushr 24 == 255 })
    }
}
