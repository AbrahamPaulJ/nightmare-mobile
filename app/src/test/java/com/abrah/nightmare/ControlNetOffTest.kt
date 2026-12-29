package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.Pt
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.carryingTools
import com.abrah.nightmare.canvas.offWhereEmptied
import com.abrah.nightmare.canvas.poseLeft
import com.abrah.nightmare.canvas.readyPosesFor
import com.abrah.nightmare.canvas.swapWired
import com.abrah.nightmare.canvas.withoutEmptyControl
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ ControlNet is off exactly when it has no picture (the user, 2026-12-28), on Anima and both Swap families. */
@RunWith(RobolectricTestRunner::class)
class ControlNetOffTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val lazyVm = lazy { HarnessViewModel(app) }
    private val vm by lazyVm
    @After fun stop() { if (lazyVm.isInitialized()) vm.viewModelScope.cancel() }

    private val families = listOf(SdSampler.ANIMA_DIT, SdSampler.SDXL_SWAP, SdSampler.SD15_SWAP)
    private val inpaints = listOf(SdSampler.ANIMA_DIT_INPAINT, SdSampler.SDXL_SWAP_INPAINT, SdSampler.SD15_SWAP_INPAINT)

    private fun flow(type: SdSampler, photo: Boolean, kind: String = "none") = Workflow(
        Graph(listOfNotNull(
            Node("prompt", "core.prompt"),
            if (photo) Node("image", "core.image", mapOf("uri" to "/photo.png")) else null,
            Node("a", type.name, mapOf(SdSampler.CONTROLNET to kind, SdSampler.IP_ADAPTER to "none"), if (photo) sources("prompt" to "prompt", "image" to "image") else sources("prompt" to "prompt")),
        )),
        mapOf("a" to Pt(500f, 500f)),
    )

    private fun CanvasState.edit(k: String, v: String) = setParam("a", k, v).swapWired("a", k, v, this)
    private fun CanvasState.node() = workflow.graph.byId.getValue("a")
    private fun assertOff(where: String, s: CanvasState, nodes: Int) {
        assertEquals(where, SwapInputs.NONE, s.node().params[SdSampler.CONTROLNET])
        assertNull(where, s.node().inputs[SdSampler.CONTROL])
        assertEquals("$where: no picture node is left", nodes, s.workflow.graph.nodes.size)
    }

    @Test fun `the bin switches it off, whatever the picture is`() {
        for (t in families + inpaints) for (kind in SwapInputs.kindsFor(t.family)) for (photo in listOf(false, true)) {
            val start = CanvasState(flow(t, photo))
            val n = start.workflow.graph.nodes.size
            val own = start.edit(SdSampler.CONTROLNET, kind).edit(SdSampler.CONTROL_IMAGE, "/c.png")
            assertEquals("/c.png", own.workflow.graph.byId[own.node().inputs[SdSampler.CONTROL]!!.node]!!.params["uri"])
            assertOff("${t.name} $kind", own.edit(SdSampler.CONTROLNET, "none"), n)
            assertOff("${t.name} $kind, by its picture", own.edit(SdSampler.CONTROL_IMAGE, ""), n)
            if (photo) {
                val same = start.edit(SdSampler.CONTROLNET, kind)
                assertEquals("image", same.node().inputs[SdSampler.CONTROL]!!.node)
                val off = same.edit(SdSampler.CONTROLNET, "none")
                assertOff("${t.name} $kind on its photo", off, n)
                assertEquals("the photo stays", "image", off.node().inputs["image"]!!.node)
            }
        }
    }

    /** ⭐ Pose in Anima's Inpaint starts at its own strength and denoise, theirs to change; leaving it any way brings back what they had. */
    @Test fun `Pose gives back the settings it found`() {
        val s = SdSampler.CONTROL_STRENGTH; val d = "denoise"
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")); CpuFeatures.i8mmForTest = true
        try {
            // One edit as the canvas makes it.
            fun CanvasState.go(k: String, v: String) = edit(k, v).offWhereEmptied(this).poseLeft(this)
            fun CanvasState.has(where: String, strength: String?, denoise: String?) {
                assertEquals(where, strength, node().params[s]); assertEquals(where, denoise, node().params[d])
            }
            val depth = CanvasState(flow(SdSampler.ANIMA_DIT_INPAINT, true)).let { c -> c.setParam("a", "model", "anima_turbo_1_1") }
                .go(SdSampler.CONTROLNET, "depth").go(s, "0.5").go(d, "0.6")
            val pose = depth.go(SdSampler.CONTROLNET, "none").go(SdSampler.CONTROLNET, "openpose")
            assertTrue(AnimaPose.on(pose.node()))
            pose.has("picked", "1.0", "1.0")
            val theirs = pose.go(s, "1.3").go(d, "0.9")
            theirs.has("changed", "1.3", "0.9")
            theirs.go("steps", "12").has("and they stay", "1.3", "0.9")
            theirs.go(SdSampler.CONTROLNET, "none").has("to none", "0.5", "0.6")
            theirs.go(SdSampler.CONTROLNET, "none").go(SdSampler.CONTROLNET, "depth").has("to depth on the photo", "0.5", "0.6")
            theirs.go(SdSampler.CONTROLNET, "depth").has("to depth at once", "0.5", "0.6")
            assertFalse("nothing is left behind", AnimaPose.BEFORE in theirs.go(SdSampler.CONTROLNET, "none").node().params)
            // Never set before: the declared values are back, not the pose's.
            val plain = CanvasState(flow(SdSampler.ANIMA_DIT_INPAINT, true)).setParam("a", "model", "anima_turbo_1_1")
            plain.go(SdSampler.CONTROLNET, "openpose").go(SdSampler.CONTROLNET, "none").has("unset", plain.node().params[s], plain.node().params[d])
            // The Chat sets a strength in the same edit.
            val chat = plain.setParam("a", SdSampler.CONTROLNET, "openpose").setParam("a", s, "0.7").swapWired("a", SdSampler.CONTROLNET, "openpose", plain)
            chat.has("the Chat's own strength", "0.7", "1.0")
        } finally { DeviceProbe.measuredForTest(null); CpuFeatures.i8mmForTest = null }
    }

    /** ⚠ The crop was made on the old picture. */
    @Test fun `the next picture is not cut by the last one's crop`() {
        val on = CanvasState(flow(SdSampler.SDXL_SWAP, false)).edit(SdSampler.CONTROLNET, "depth").edit(SdSampler.CONTROL_IMAGE, "/c.png")
        val cut = on.setParams("a", mapOf(SdSampler.CTL_X to "0.4", SdSampler.CTL_W to "0.2"))
        val again = cut.edit(SdSampler.CONTROLNET, "none").edit(SdSampler.CONTROLNET, "depth").edit(SdSampler.CONTROL_IMAGE, "/d.png")
        assertNull(again.node().params[SdSampler.CTL_X])
    }

    /** ⚠⚠ The user, 2026-12-28: "remove btn does nothing". The node was emptied; the view model went on showing its picture. */
    @Test fun `a picture taken out of a node is no longer shown`() {
        for (t in listOf(SdSampler.SDXL_SWAP, SdSampler.SD15_SWAP)) {
            vm.openWorkflow(flow(t, false))
            fun edit(k: String, v: String) = vm.editCanvas { s -> s.setParam("a", k, v).swapWired("a", k, v, s) }
            val on = vm.canvas.edit(SdSampler.IP_ADAPTER, IpAdapter.PLUS).edit(SdSampler.IP_IMAGE, "/face.png")
                .edit(SdSampler.CONTROLNET, "depth").edit(SdSampler.CONTROL_IMAGE, "/c.png")
            val ip = on.node().inputs["reference"]!!.node
            val control = on.node().inputs[SdSampler.CONTROL]!!.node
            // ⚠ Nodes new to the view model bring their pictures along; from here on the map is its own.
            vm.updateCanvas(on.copy(previews = mapOf(ip to ("img-1" to 1f), control to ("img-2" to 1f))))
            assertEquals("img-1", vm.canvas.pictureInto("a", NODE_TYPES, "reference"))
            edit(SdSampler.IP_IMAGE, "")
            assertNull("IP-Adapter on ${t.name}", vm.canvas.pictureInto("a", NODE_TYPES, "reference"))
            assertEquals("the other stays", "img-2", vm.canvas.pictureInto("a", NODE_TYPES, SdSampler.CONTROL))
            // The control picture's own node, emptied where it stands on the canvas.
            vm.editCanvas { s -> s.setParam(control, "uri", "") }
            assertNull("ControlNet on ${t.name}", vm.canvas.pictureInto("a", NODE_TYPES, SdSampler.CONTROL))
            assertOff("${t.name}, and it is off", vm.canvas, 2)
        }
    }

    @Test fun `a flow saved with a kind and no picture opens as off`() {
        for (t in families) {
            val bare = flow(t, false, kind = "depth")
            assertOff(t.name, CanvasState(bare.withoutEmptyControl()), 2)
            val empty = CanvasState(flow(t, false)).edit(SdSampler.CONTROLNET, "depth").workflow
            assertOff("${t.name}, an empty node", CanvasState(empty.withoutEmptyControl()), 2)
            val set = CanvasState(empty).edit(SdSampler.CONTROL_IMAGE, "/c.png").workflow
            assertSame("a picture: as saved", set, set.withoutEmptyControl())
            if (SdSampler.isSwapType(t.name)) {
                val ip = CanvasState(flow(t, false)).edit(SdSampler.IP_ADAPTER, IpAdapter.PLUS).workflow
                assertEquals("${t.name}: an empty IP-Adapter picture", 3, ip.graph.nodes.size)
                val open = CanvasState(ip.withoutEmptyControl())
                assertEquals(2, open.workflow.graph.nodes.size)
                assertEquals(IpAdapter.NONE, open.node().params[SdSampler.IP_ADAPTER])
            }
            val photo = flow(t, true, kind = "depth")
            assertSame("the photo is its picture", photo, photo.withoutEmptyControl())
        }
    }

    @Test fun `a family without ControlNet takes the picture away with the wire`() {
        val on = CanvasState(flow(SdSampler.SDXL_SWAP, false)).edit(SdSampler.CONTROLNET, "depth")
        val spec = ModelCatalog.builtIn.first { it.family == Family.ZIMAGE }
        for (uri in listOf("", "/c.png")) {
            val g = retargetedGraph((if (uri == "") on else on.edit(SdSampler.CONTROL_IMAGE, uri)).workflow.graph, NODE_TYPES, spec)
            assertEquals("'$uri'", listOf("prompt", "a"), g.nodes.map { it.id })
            assertTrue(g.byId.getValue("a").params[SdSampler.CONTROLNET].orEmpty().ifBlank { "none" } == "none")
        }
    }

    /** ⚠ `node "control": no image chosen`: its wire was deleted on the canvas, or another picture dragged onto it. */
    @Test fun `an empty picture nothing reads does not stop a run`() {
        val g = Graph(flow(SdSampler.ANIMA_DIT, false).graph.nodes + Node("control", "core.image", mapOf("uri" to "")))
        assertEquals(listOf("prompt", "a"), skipEmptyPictures(g).first.nodes.map { it.id })
        val alone = Graph(listOf(Node("control", "core.image", mapOf("uri" to ""))))
        assertEquals("the only node still says so itself", 1, skipEmptyPictures(alone).first.nodes.size)
    }

    @Test fun `a reset takes the wire and the picture too`() {
        val on = CanvasState(flow(SdSampler.SDXL_SWAP, false)).edit(SdSampler.CONTROLNET, "depth").edit(SdSampler.CONTROL_IMAGE, "/c.png")
        assertOff("reset", on.resetNode("a", NODE_TYPES), 2)
        val ip = on.edit(SdSampler.IP_ADAPTER, IpAdapter.FACE).edit(SdSampler.IP_IMAGE, "/face.png").resetNode("a", NODE_TYPES)
        assertOff("reset", ip, 2)
        assertEquals("IP-Adapter is off, not Plus", IpAdapter.NONE, ip.node().params[SdSampler.IP_ADAPTER])
        assertNull(ip.node().inputs["reference"])
    }

    /** ⭐ The picture's own page empties it: the tool is off, as from its tile. The photo itself only waits for its next picture. */
    @Test fun `a picture node emptied on its page switches its tool off`() {
        val on = CanvasState(flow(SdSampler.SDXL_SWAP, true)).edit(SdSampler.CONTROLNET, "depth").edit(SdSampler.CONTROL_IMAGE, "/c.png")
            .edit(SdSampler.IP_ADAPTER, IpAdapter.FACE).edit(SdSampler.IP_IMAGE, "/face.png")
        val control = on.node().inputs[SdSampler.CONTROL]!!.node
        val face = on.node().inputs["reference"]!!.node
        assertOff("ControlNet", on.setParam(control, "uri", "").offWhereEmptied(on), 4)
        val ip = on.setParam(face, "uri", "").offWhereEmptied(on)
        assertEquals(IpAdapter.NONE, ip.node().params[SdSampler.IP_ADAPTER])
        assertEquals("ControlNet stays", "depth", ip.node().params[SdSampler.CONTROLNET])
        val photo = on.setParam("image", "uri", "").offWhereEmptied(on)
        assertEquals("image", photo.node().inputs["image"]!!.node)
        assertSame("nothing emptied, nothing changed", on, on.offWhereEmptied(on))
    }

    /** ⭐ Run asks for the ControlNet's file before it starts, and for nothing when the tool is off or has no picture. */
    @Test fun `Run asks for the ControlNet that is missing`() {
        val spec = ModelCatalog.builtIn.first { it.family == Family.SDXL_SWAP && ModelFeatures.CONTROLNET in (it.featureSet ?: ModelFeatures.defaultFor(it.family)) }
        val on = CanvasState(flow(SdSampler.SDXL_SWAP, false)).edit(SdSampler.CONTROLNET, "depth").edit(SdSampler.CONTROL_IMAGE, "/c.png")
        val id = ControlNetCatalog.idFor(Family.SDXL_SWAP, "depth")
        assertTrue("a chip with a build", ControlNetCatalog.buildFor(id) != null)
        assertEquals(id, vm.swapToolMissing(app, on.node(), spec))
        assertNull(vm.swapToolMissing(app, on.edit(SdSampler.CONTROLNET, "none").node(), spec))
        val control = on.node().inputs[SdSampler.CONTROL]!!.node
        val empty = skipEmptyPictures(on.setParam(control, "uri", "").workflow.graph).first.byId.getValue("a")
        assertNull("an empty picture is left out of the run", vm.swapToolMissing(app, empty, spec))
    }

    /** ⭐ …and for IP-Adapter's files, on a model converted with it. */
    @Test fun `Run asks for IP-Adapter when it is missing`() {
        val spec = ModelCatalog.builtIn.first { it.family == Family.SDXL_SWAP && ModelFeatures.IP_ADAPTER in (it.featureSet ?: ModelFeatures.defaultFor(it.family)) }
        val on = CanvasState(flow(SdSampler.SDXL_SWAP, false)).edit(SdSampler.IP_ADAPTER, IpAdapter.FACE).edit(SdSampler.IP_IMAGE, "/face.png")
        assertNull("a conversion without it", vm.swapToolMissing(app, on.node(), spec))
        java.io.File(spec.dir(app).apply { mkdirs() }, IpAdapter.TARGETS_FILE).writeText("x")
        assertEquals(IpAdapter.rowKey(IpAdapter.adapterFor(Family.SDXL_SWAP, IpAdapter.FACE)), vm.swapToolMissing(app, on.node(), spec))
        assertNull("off", vm.swapToolMissing(app, on.edit(SdSampler.IP_ADAPTER, IpAdapter.NONE).node(), spec))
    }

    private fun photo() = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until 64) for (x in 0 until 64) setPixel(x, y, android.graphics.Color.rgb(x * 4, y * 4, if ((x / 8 + y / 8) % 2 == 0) 200 else 20))
    }

    /** ⭐ A photo needs the detector its tile names; a finished skeleton needs none, and canny never does. */
    @Test fun `Run asks for the detector a photo needs`() {
        fun asked(kind: String, picture: android.graphics.Bitmap, detector: String = SwapInputs.POSE_BODY): String? {
            val on = CanvasState(flow(SdSampler.SDXL_SWAP, false)).edit(SdSampler.CONTROLNET, kind).edit(SdSampler.CONTROL_IMAGE, "/c.png")
                .setParam("a", SdSampler.POSE_DETECTOR, detector)
            vm.openWorkflow(flow(SdSampler.SDXL_SWAP, false))
            vm.updateCanvas(on.copy(previews = mapOf(on.node().inputs[SdSampler.CONTROL]!!.node to (vm.ops.images.put(picture) to 1f))))
            return vm.detectorMissing(app, vm.canvas.node(), vm.canvas.node().params)
        }
        val skeleton = com.abrah.nightmare.pose.OpenPoseRender.render(listOf(com.abrah.nightmare.pose.ReadyPose.WAVING.pose(1f)), 512, 512)
        assertEquals(NeedsDownload.DEPTH, asked("depth", photo()))
        assertEquals(NeedsDownload.POSE, asked("openpose", photo()))
        assertEquals(NeedsDownload.WHOLE_BODY_PICTURE, asked("openpose", photo(), SwapInputs.POSE_WHOLE))
        assertNull(asked("openpose", skeleton))
        assertNull(asked("canny", photo()))
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            assertTrue(what, System.currentTimeMillis() < end)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    /** ⭐ A changed aspect: the canvas shows what the ControlNet sees at the NEW shape, and a ready pose is drawn for it. */
    @Test fun `the canvas follows a changed shape`() {
        val model = ModelCatalog.builtIn.first { it.family == Family.SDXL_SWAP }.id
        val drawn = com.abrah.nightmare.canvas.readyPosePicture(app, com.abrah.nightmare.pose.ReadyPose.WAVING, 1024, 1024)
        val on = CanvasState(flow(SdSampler.SDXL_SWAP, false)).edit(SdSampler.CONTROLNET, "canny").edit(SdSampler.CONTROL_IMAGE, "/c.png").setParams("a", mapOf("model" to model, "aspect" to "1:1"))
        val control = on.node().inputs[SdSampler.CONTROL]!!.node
        vm.openWorkflow(flow(SdSampler.SDXL_SWAP, false))
        vm.updateCanvas(on.copy(previews = mapOf(control to (vm.ops.images.put(photo()) to 1f))))
        // ⚠ Called here as the preview step calls it: that step itself starts the plugins' engine, which a PC does not have.
        fun edit(id: String, k: String, v: String) { vm.editCanvas { it.setParam(id, k, v) }; vm.applyControlHints(vm.canvas.workflow.graph) }
        edit("a", "steps", "9")
        waitFor("a hint") { "a" in vm.canvas.controlHints }
        val square = vm.canvas.controlHints.getValue("a").first
        edit("a", "aspect", "9:16")
        waitFor("a new hint for the new aspect") { vm.canvas.controlHints["a"]?.first.let { it != null && it != square } }

        edit(control, "uri", drawn)
        waitFor("the pose drawn again") { vm.canvas.workflow.graph.byId.getValue(control).params["uri"] != drawn }
        val uri = vm.canvas.workflow.graph.byId.getValue(control).params["uri"]!!
        assertEquals(com.abrah.nightmare.pose.ReadyPose.WAVING, com.abrah.nightmare.canvas.readyPoseOf(uri))
        assertTrue(uri, uri.endsWith("x1024.png") && java.io.File(uri).length() > 0)
    }

    /** ⭐ On Anima a photo is depth's, and the pose is the ready poses' (the user, 2026-12-28). */
    @Test fun `what each tile offers`() {
        fun offered(t: SdSampler, photo: Boolean) = SwapInputs.offeredFor(t.family, flow(t, photo).graph.byId.getValue("a"))
        assertEquals(listOf("depth", "openpose"), offered(SdSampler.ANIMA_DIT, false).sorted())
        assertEquals(listOf("depth"), offered(SdSampler.ANIMA_DIT, true))
        // ⭐ Inpaint has a pose where the engine has its nets ([AnimaPoseTest]).
        assertEquals(if (AnimaPose.offered(flow(SdSampler.ANIMA_DIT_INPAINT, false).graph.byId.getValue("a"))) listOf("depth", "openpose") else listOf("depth"), offered(SdSampler.ANIMA_DIT_INPAINT, false).sorted())
        for (t in listOf(SdSampler.SDXL_SWAP, SdSampler.SD15_SWAP, SdSampler.SDXL_SWAP_INPAINT, SdSampler.SD15_SWAP_INPAINT)) for (photo in listOf(false, true))
            assertEquals(t.name, listOf("canny", "depth", "openpose"), offered(t, photo).sorted())
    }

    @Test fun `a Swap model's pose from a photo becomes depth on Anima, a ready pose stays`() {
        val anima = ModelCatalog.byId("anima_turbo_1_1")!!
        for ((uri, kind) in listOf("/photo.png" to "depth", "/files/drawings/pose_standing_832x1216.png" to "openpose")) {
            val g = CanvasState(flow(SdSampler.SDXL_SWAP, false)).edit(SdSampler.CONTROLNET, "openpose").edit(SdSampler.CONTROL_IMAGE, uri).workflow.graph
            val a = retargetedGraph(g, NODE_TYPES, anima).byId.getValue("a")
            assertEquals(SdSampler.ANIMA_DIT.name, a.type)
            assertEquals(uri, kind, a.params[SdSampler.CONTROLNET])
        }
    }

    private val REV = com.abrah.nightmare.pose.ReadyPose.REVISION
    private val pose = "/files/drawings/pose_waving_1024x1024.png"

    @Test fun `a ready pose is drawn again for the shape of the render`() {
        for ((t, file) in listOf(SdSampler.SDXL_SWAP to "pose_waving_r${REV}_1024x1024.png", SdSampler.SD15_SWAP to "pose_waving_r${REV}_512x512.png")) {
            val s = CanvasState(flow(t, false)).edit(SdSampler.CONTROLNET, "openpose").edit(SdSampler.CONTROL_IMAGE, "/files/drawings/$file")
                .setParams("a", mapOf("model" to ModelCatalog.builtIn.first { it.family == t.family }.id))
            val draw = { p: com.abrah.nightmare.pose.ReadyPose, w: Int, h: Int -> "/files/drawings/" + com.abrah.nightmare.canvas.readyPoseName(p, w, h) }
            // ⚠ SDXL Swap is a fixed square cut to its aspect; SD 1.5 Swap's shape is its own width and height.
            fun uriAt(w: Int, h: Int): String {
                val shape = if (t == SdSampler.SDXL_SWAP) mapOf("aspect" to "$w:$h") else mapOf("width" to "${w * 64}", "height" to "${h * 64}")
                val g = com.abrah.nightmare.canvas.withPosesFitted(s.setParams("a", shape).workflow.graph, NODE_TYPES, draw)
                return g.byId[g.byId.getValue("a").inputs[SdSampler.CONTROL]!!.node]!!.params["uri"]!!.substringAfterLast('/')
            }
            assertEquals("the same shape: as picked", file, uriAt(1, 1))
            // ⚠ A figure that changed since: the phone still holds the old drawing under the old name, at this very size.
            for (old in listOf(file.replace("_r$REV", ""), file.replace("_r$REV", "_r1"))) {
                assertEquals(old, com.abrah.nightmare.pose.ReadyPose.WAVING, com.abrah.nightmare.canvas.readyPoseOf("/files/drawings/$old"))
                val was = s.edit(SdSampler.CONTROL_IMAGE, "/files/drawings/$old").setParams("a", if (t == SdSampler.SDXL_SWAP) mapOf("aspect" to "1:1") else mapOf("width" to "512", "height" to "512")).workflow.graph
                val g = com.abrah.nightmare.canvas.withPosesFitted(was, NODE_TYPES, draw)
                assertEquals("drawn again: $old", "/files/drawings/$file", g.byId[g.byId.getValue("a").inputs[SdSampler.CONTROL]!!.node]!!.params["uri"])
                assertSame("once", g, com.abrah.nightmare.canvas.withPosesFitted(g, NODE_TYPES, draw))
            }
            val (w, h) = uriAt(9, 16).removePrefix("pose_waving_r${REV}_").removeSuffix(".png").split('x').map { it.toInt() }
            assertEquals(file.substringAfterLast('x').removeSuffix(".png").toInt(), h)
            assertEquals("${w}x$h", 9f / 16, w.toFloat() / h, 0.03f)
        }
        val photo = CanvasState(flow(SdSampler.SDXL_SWAP, false)).edit(SdSampler.CONTROLNET, "openpose").edit(SdSampler.CONTROL_IMAGE, "/c.png").workflow.graph
        assertSame("a photo is left alone", photo, com.abrah.nightmare.canvas.withPosesFitted(photo, NODE_TYPES) { _, _, _ -> error("drawn") })
        assertEquals(com.abrah.nightmare.pose.ReadyPose.HANDS_ON_HIPS, com.abrah.nightmare.canvas.readyPoseOf("/x/drawings/pose_hands_on_hips_512x768.png"))
        assertNull(com.abrah.nightmare.canvas.readyPoseOf("/x/other/pose_waving_512x768.png"))
    }

    @Test fun `canny becomes depth on Anima, and a style picture never becomes its character`() {
        val anima = ModelCatalog.byId("anima_turbo_1_1")!!
        val swap = ModelCatalog.builtIn.first { it.family == Family.SDXL_SWAP }
        val from = CanvasState(flow(SdSampler.SDXL_SWAP, true)).edit(SdSampler.CONTROLNET, "canny").edit(SdSampler.IP_ADAPTER, IpAdapter.FACE).edit(SdSampler.IP_IMAGE, "/face.png")
        val g = retargetedGraph(from.workflow.graph, NODE_TYPES, anima)
        val a = g.byId.getValue("a")
        assertEquals("depth", a.params[SdSampler.CONTROLNET])
        assertEquals("image", a.inputs[SdSampler.CONTROL]!!.node)
        assertNull(a.inputs["reference"])
        assertEquals("and its picture is not left behind", listOf("prompt", "image", "a"), g.nodes.map { it.id })
        val character = Graph(flow(SdSampler.ANIMA_DIT, false).graph.nodes + Node("character", "core.image", mapOf("uri" to "/girl.png"))).connected("a", "reference", "character")
        val back = retargetedGraph(character, NODE_TYPES, swap)
        assertNull(back.byId.getValue("a").inputs["reference"])
        assertEquals(IpAdapter.NONE, back.byId.getValue("a").params[SdSampler.IP_ADAPTER])
    }

    @Test fun `another flow of the model keeps ControlNet and IP-Adapter`() {
        for (t in listOf(SdSampler.SDXL_SWAP, SdSampler.SD15_SWAP)) {
            fun carried(from: CanvasState, photo: Boolean) = carrying(CanvasState(flow(t, photo)), from)
            val set = CanvasState(flow(t, false)).edit(SdSampler.CONTROLNET, "openpose").edit(SdSampler.CONTROL_IMAGE, "/c.png")
                .edit(SdSampler.IP_ADAPTER, IpAdapter.FACE).edit(SdSampler.IP_IMAGE, "/face.png")
                .setParams("a", mapOf(SdSampler.CONTROL_STRENGTH to "0.4", SdSampler.IP_SCALE to "0.3", SdSampler.CTL_X to "0.2", SdSampler.POSE_DETECTOR to SwapInputs.POSE_WHOLE))
            for (photo in listOf(false, true)) {
                val s = carried(set, photo); val n = s.node()
                assertEquals("openpose", n.params[SdSampler.CONTROLNET])
                assertEquals("/c.png", s.workflow.graph.byId[n.inputs[SdSampler.CONTROL]!!.node]!!.params["uri"])
                assertEquals("/face.png", s.workflow.graph.byId[n.inputs["reference"]!!.node]!!.params["uri"])
                assertEquals(listOf("0.4", "0.3", "0.2", SwapInputs.POSE_WHOLE, IpAdapter.FACE),
                    listOf(SdSampler.CONTROL_STRENGTH, SdSampler.IP_SCALE, SdSampler.CTL_X, SdSampler.POSE_DETECTOR, SdSampler.IP_ADAPTER).map { n.params[it] })
            }
            val posed = CanvasState(flow(t, false)).edit(SdSampler.CONTROLNET, "openpose").edit(SdSampler.CONTROL_IMAGE, pose)
            assertEquals("openpose", carried(posed, false).node().params[SdSampler.CONTROLNET])
            assertOff("a ready pose does not go to a photo", carried(posed, true), 3)
            val own = CanvasState(flow(t, true)).edit(SdSampler.CONTROLNET, "depth")
            assertEquals("the photo steers there too", "image", carried(own, true).node().inputs[SdSampler.CONTROL]!!.node)
            assertOff("no photo to follow", carried(own, false), 2)
        }
        val girl = CanvasState(Workflow(Graph(flow(SdSampler.ANIMA_DIT, false).graph.nodes + Node("character", "core.image", mapOf("uri" to "/girl.png"))).connected("a", "reference", "character"), mapOf("a" to Pt(0f, 0f))))
        val there = carrying(CanvasState(flow(SdSampler.ANIMA_DIT, true)), girl)
        assertEquals("/girl.png", there.workflow.graph.byId[there.node().inputs["reference"]!!.node]!!.params["uri"])
    }

    private fun carrying(to: CanvasState, from: CanvasState) = with(to) { carryingTools(from.node(), from.workflow.graph, "a") }

    @Test fun `ready poses are for text to image`() {
        for (t in families) {
            assertTrue(t.name, readyPosesFor(flow(t, false).graph.byId.getValue("a")))
            assertFalse("${t.name}, image to image", readyPosesFor(flow(t, true).graph.byId.getValue("a")))
        }
        for (t in inpaints) assertFalse(t.name, readyPosesFor(flow(t, false).graph.byId.getValue("a")))
    }
}
