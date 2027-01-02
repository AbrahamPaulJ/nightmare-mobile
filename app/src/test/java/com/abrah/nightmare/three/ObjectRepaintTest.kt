package com.abrah.nightmare.three

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.DitEngine
import com.abrah.nightmare.Executor
import com.abrah.nightmare.Graph
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.NeedsDownload
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.NodeRun
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.Outcome
import com.abrah.nightmare.R
import com.abrah.nightmare.RunFacts
import com.abrah.nightmare.Value
import com.abrah.nightmare.WholeRenderHost
import com.abrah.nightmare.canvas.Doing
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.hiddenKnob
import com.abrah.nightmare.canvas.imageTo3dWorkflow
import com.abrah.nightmare.canvas.runStatus
import com.abrah.nightmare.detail.PartDetector
import com.abrah.nightmare.segment.Cutout
import com.abrah.nightmare.sparseFile
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ "Repaint with Klein 4B" around the painting itself: where it is offered, what it asks for before the object is made, and what is said afterwards. */
@RunWith(RobolectricTestRunner::class)
class ObjectRepaintTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val elite = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11_500_000_000L)
    private fun node(on: Boolean) = Node("output", MediaOutputNode.name, mapOf(ObjectNode.REPAINT to "$on", ObjectNode.DETAILS to "false"))
    private fun flow(on: Boolean): Workflow = imageTo3dWorkflow().let { w ->
        w.copy(graph = Graph(w.graph.nodes.map { if (it.id == "output") it.copy(params = it.params + (ObjectNode.REPAINT to "$on")) else it }))
    }

    @Before fun here() { DeviceProbe.measuredForTest(elite); ObjectBrush.inBuild = true }
    @After fun gone() { DeviceProbe.measuredForTest(null); ObjectBrush.inBuild = ObjectBrush.asBuilt }

    /** ⚠ A flow made where it can comes to a phone or a build that cannot: no switch, and no repainting behind its back. */
    @Test
    fun itIsOfferedOnlyWhereItCanRun() {
        assertFalse(hiddenKnob(node(true), ObjectNode.REPAINT)); assertTrue(ObjectNode.repaints(node(true))); assertFalse(ObjectNode.repaints(node(false)))
        DeviceProbe.measuredForTest(elite.copy(ramBytes = 7L shl 30))
        assertTrue(hiddenKnob(node(true), ObjectNode.REPAINT)); assertFalse(ObjectNode.repaints(node(true)))
        DeviceProbe.measuredForTest(elite); ObjectBrush.inBuild = false
        assertTrue(hiddenKnob(node(true), ObjectNode.REPAINT)); assertFalse(ObjectNode.repaints(node(true)))
        ObjectBrush.inBuild = true
        val g = flow(true).graph
        assertTrue(ObjectNode.repaints(g, g.byId["output"]!!))
        assertFalse("an Output of pictures", ObjectNode.repaints(Graph(listOf(node(true))), node(true)))
        assertFalse("off at the start", ObjectNode.repaints(imageTo3dWorkflow().graph.byId["output"]!!))
        fun told(w: Workflow) = com.abrah.nightmare.HexMossKnobs.offered(w.graph, w.graph.byId["output"]!!, MediaOutputNode.widgets).map { it.name }
        assertTrue(ObjectNode.REPAINT in told(flow(false)))
        assertFalse("nor told to the API there", ObjectNode.REPAINT in told(com.abrah.nightmare.canvas.removeBgWorkflow(false)))
        assertFalse("a switch kept on the other card does nothing", ObjectNode.repaints(Node("object", ObjectNode.name, mapOf(ObjectNode.REPAINT to "true"))))
    }

    /** ⭐ What the repainting reads is kept beside the object, so the Output can paint it in a later Run. Without it the object stays as it is. */
    @Test
    fun theOutputHandsTheObjectOnWhenItCannotPaint() = runBlocking<Unit> {
        val glb = File(app.cacheDir, "solid_7_1_coloured.glb").apply { writeBytes(SmallGlb.bytes()) }
        assertEquals(File(app.cacheDir, "solid_7_1_coloured.png"), ObjectNode.cutOf(glb))
        val plain = Value.Object(glb.path, 2, 8, 8, "p")
        val said = mutableListOf<String>()
        val host = WholeRenderHost()
        fun ctx() = NodeCtx(host, com.abrah.nightmare.ImageStore(), app, onProgress = {}, note = { said += it })
        assertEquals(plain, MediaOutputNode.run(ctx(), node(false), mapOf("media" to plain)))
        assertTrue("switched off it says nothing", said.isEmpty())
        assertEquals(plain, MediaOutputNode.run(ctx(), node(true), mapOf("media" to plain)))
        assertEquals("Klein 4B is not here: the person is told once", 1, said.size)
    }

    /** ⭐ All of it is asked for before minutes go into the object. */
    @Test
    fun whatIsMissingIsAskedForFirst() {
        val made = mutableListOf<File>()
        fun file(f: File, bytes: Long) { f.parentFile!!.mkdirs(); sparseFile(f, bytes); made += f }
        fun words(f: File, t: String) { f.parentFile!!.mkdirs(); f.writeText(t); made += f }
        fun asked(on: Boolean): HarnessViewModel.MissingModel? {
            val vm = HarnessViewModel(app)
            try {
                vm.openWorkflow(flow(on)); vm.runCanvas()
                repeat(400) { shadowOf(Looper.getMainLooper()).idle(); if (vm.missingModel == null && vm.runError == null) Thread.sleep(5) }
                return vm.missingModel
            } finally { vm.viewModelScope.cancel() }
        }
        try {
            Trellis.PARTS.forEach { (name, size, _) -> file(Trellis.FILES.file(app, name), size) }
            words(File(Trellis.dir(app), ".sha256-ok"), Trellis.PARTS.joinToString("\n") { it.third })
            val pack = SolidEngine.PACK!!
            assertEquals("the model without its program", NeedsDownload.OBJECT, (asked(true) as HarnessViewModel.MissingModel.Tool).key)
            pack.files.forEach { (name, size, _) -> file(pack.file(app, name), size) }
            words(pack.stamp(app), pack.url)
            file(File(Cutout.dir(app), Cutout.FILE), 1); words(File(Cutout.dir(app), ".rev"), "${Cutout.REVISION}")
            assertEquals(ObjectBrush.MODEL, (asked(true) as HarnessViewModel.MissingModel.Checkpoint).offer.id)
            for (f in ObjectBrush.spec.files) file(File(ObjectBrush.spec.dir(app), f.name), f.bytes)
            assertEquals(HarnessViewModel.MissingModel.Engine, asked(true))
            file(DitEngine.file(app), DitEngine.FILE_BYTES); words(File(DitEngine.dir(app), ".dit-engine"), DitEngine.URL)
            assertEquals(NeedsDownload.DETAILER, (asked(true) as HarnessViewModel.MissingModel.Tool).key)
            assertNull("the control: switched off it asks for none of them", asked(false))
        } finally { made.forEach { it.delete() } }
    }

    /** ⭐ The object is on the canvas before its repainting, and the painted one takes its place. */
    @Test
    fun theObjectIsShownBeforeItIsPainted() = runBlocking<Unit> {
        val plain = Value.Object("/x/solid_7_1.glb", 2, 768, 768, "p"); val painted = plain.copy(path = "/x/solid_7_1_painted.glb")
        val type = object : NodeType by ObjectNode {
            override val inputs = emptyList<com.abrah.nightmare.Port>()
            override suspend fun runPorts(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Map<String, Value> = mapOf("object" to plain)
        }
        val out = object : NodeType by MediaOutputNode {
            override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value { assertEquals(plain, inputs["media"]); return painted }
            override suspend fun runPorts(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Map<String, Value> = mapOf(outputs.firstOrNull()?.name.orEmpty() to run(ctx, node, inputs))
        }
        val seen = mutableListOf<Value>()
        Executor(WholeRenderHost(), types = mapOf(ObjectNode.name to type, MediaOutputNode.name to out)).run(
            Graph(listOf(Node("object", ObjectNode.name), node(true).copy(inputs = com.abrah.nightmare.sources("media" to "object")))), onValue = { _, v -> seen += v })
        assertEquals(listOf<Value>(plain, painted), seen)
    }

    /** ⭐ A Cancel in the middle of the repainting: the finished object is in Results, with the flow that made it. */
    @Test
    fun aStoppedRepaintingKeepsTheObject() {
        val vm = HarnessViewModel(app)
        try {
            vm.openWorkflow(flow(true))
            val g = vm.canvas.workflow.graph
            val glb = File(app.cacheDir, "stopped.glb").apply { writeBytes(SmallGlb.bytes()) }
            val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF224466.toInt()) })
            val plain = Value.Object(glb.path, 2, 8, 8, id)
            assertEquals("an Output that has its own keeps it", mapOf("output" to plain), MediaOutputNode.withSoFar(g, mapOf("output" to plain), mapOf("object" to plain.copy(path = "/x/other.glb"))))
            // As [NodeCtx.onSoFar] shows it during the Run.
            vm.openDesk.canvas = vm.canvas.copy(videos = vm.canvas.videos + ("output" to glb.path), previews = vm.canvas.previews + ("output" to (id to 1f)))
            vm.keepLanded(MediaOutputNode.withSoFar(g, emptyMap(), mapOf("object" to plain)), vm.canvas.workflow, stopped = true)
            for (k in 1..200) {
                shadowOf(Looper.getMainLooper()).idle()
                if (vm.kept.any { it.imageId == id }) break
                Thread.sleep(10)
            }
            assertTrue(vm.kept.first { it.imageId == id }.videoPath!!.endsWith(".glb"))
        } finally { vm.viewModelScope.cancel() }
    }

    @Test
    fun theRunLineCountsTheViews() {
        val line = runStatus(listOf(Doing.Counted(3, 4, Doing.Counted.What.VIEW, 2 to 5)), 0.5f, app).toString()
        assertTrue(line, "Painting\u00A02\u00A0of\u00A05" in line)
    }

    /** ⭐ Info says what was painted, not what was asked for. */
    @Test
    fun infoSaysHowManyViewsWerePainted() {
        val vm = HarnessViewModel(app)
        try {
            fun row(painted: String?): String? {
                vm.openWorkflow(flow(true))
                RunFacts.begin(vm.canvas.workflow.graph)
                RunFacts.add(RunFacts.Part("FLUX.2 Klein 4B", painted = painted))
                vm.noteNodeRun(NodeRun("output", MediaOutputNode.name, Outcome.RAN, 1000, ""))
                val glb = File(app.cacheDir, "o_$painted".replace('/', '_') + ".glb").apply { writeBytes(SmallGlb.bytes()) }
                val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(painted.hashCode() or 0xFF000000.toInt()) })
                vm.keepLanded(mapOf("output" to Value.Object(glb.path, 2, 8, 8, id)), vm.canvas.workflow)
                for (k in 1..200) {
                    shadowOf(Looper.getMainLooper()).idle()
                    if (vm.kept.any { it.imageId == id }) break
                    Thread.sleep(10)
                }
                return vm.detailsOf(vm.kept.first { it.imageId == id }).toMap()[app.getString(R.string.info_repainted)]
            }
            assertEquals(app.getString(R.string.info_repainted_views, "4", "5"), row("4/5"))
            assertNull("it stayed as it was", row(null))
        } finally { vm.viewModelScope.cancel() }
    }

    /** ⭐ …and which other sides an object was made from, and the steps that ran: 60 from a file are 50. */
    @Test
    fun infoSaysWhichSidesAndStepsItWasMadeFrom() {
        val vm = HarnessViewModel(app)
        try {
            fun rows(sides: String?): Map<String, String> {
                vm.openWorkflow(flow(false)); vm.updateCanvas(vm.canvas.setParam("object", "steps", "60"))
                RunFacts.begin(vm.canvas.workflow.graph)
                RunFacts.add(RunFacts.Part("TRELLIS.2", sides = sides))
                vm.noteNodeRun(NodeRun("object", ObjectNode.name, Outcome.RAN, 1000, ""))
                val glb = File(app.cacheDir, "s_${sides.hashCode()}.glb").apply { writeBytes(SmallGlb.bytes()) }
                val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(sides.hashCode() or 0xFF000000.toInt()) })
                vm.keepLanded(mapOf("output" to Value.Object(glb.path, 2, 8, 8, id)), vm.canvas.workflow)
                for (k in 1..200) {
                    shadowOf(Looper.getMainLooper()).idle()
                    if (vm.kept.any { it.imageId == id }) break
                    Thread.sleep(10)
                }
                return vm.detailsOf(vm.kept.first { it.imageId == id }).toMap()
            }
            val two = rows("left,back")
            assertEquals("Left, Back", two[app.getString(R.string.object_sides)])
            assertEquals("50", two["Steps"])
            assertNull("one picture", rows(null)[app.getString(R.string.object_sides)])
        } finally { vm.viewModelScope.cancel() }
    }
}
