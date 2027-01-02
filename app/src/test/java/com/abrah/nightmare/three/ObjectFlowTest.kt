package com.abrah.nightmare.three

import android.app.Application
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.HarnessOps
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.R
import com.abrah.nightmare.Value
import com.abrah.nightmare.canvas.IMAGE_TO_3D
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.Refusal
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.flowRefusal
import com.abrah.nightmare.canvas.imageTo3dWorkflow
import com.abrah.nightmare.canvas.seedFor
import com.abrah.nightmare.canvas.videosAfter
import com.abrah.nightmare.seedRoll
import com.abrah.nightmare.ui.ResultFilter
import com.abrah.nightmare.ui.ResultFilterOptions
import com.abrah.nightmare.ui.ResultKind
import com.abrah.nightmare.ResultTags
import com.abrah.nightmare.RunFacts
import java.io.File
import com.abrah.nightmare.ui.resultTileLabel
import com.abrah.nightmare.ui.saveSelectedBody
import com.abrah.nightmare.ui.savedToGallery
import com.abrah.nightmare.ui.upscaleRefusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Image to 3D from its flow to a kept result: its file goes a clip's way, and nothing takes it for a clip. */
@RunWith(RobolectricTestRunner::class)
class ObjectFlowTest {
    @get:Rule val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val flow = RECIPES.single { it.id == IMAGE_TO_3D }
    private fun caps(soc: String, arch: Int, gb: Long) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc, ramBytes = gb shl 30)
    private fun result(id: String, file: String?) =
        Result(id = id, savedAt = 0L, seed = "7", model = null, prompt = null, width = 768, height = 768, videoPath = file)

    @Test
    fun theFlowOpensWhereTheModelRunsAndSaysWhyElsewhere() {
        assertTrue(flow.runsOnDevice(caps("SM8750", 79, 11)))
        assertTrue(flow.runsOnDevice(caps("SM8650", 75, 11)))
        val small = caps("SM8750", 79, 7)
        assertFalse(flow.runsOnDevice(small))
        assertEquals(Refusal(R.string.needs_ram_gb, listOf(12)), flowRefusal(flow, small, small.soc))
        val old = caps("SM8475", 69, 11)
        assertFalse(flow.runsOnDevice(old))
        assertEquals(R.string.flow_unsupported, flowRefusal(flow, old, old.soc).res)
        // ⚠ A v73 chip that is neither the 8 Gen 2 nor an 8s: the generation is right, the chip is not.
        val plain = caps("SM7675", 73, 11)
        if (!Trellis.offeredOn(plain)) assertEquals(Refusal(R.string.cannot_run_it), flowRefusal(flow, plain, plain.soc))
    }

    /** ⚠ A full storage: the copy fails, the caller hears of it and nothing half made stays under Results. A clip's still is worth keeping alone. */
    @Test
    fun anObjectThatCannotBeCopiedIsNotKept() {
        val dir = folder.newFolder("results")
        val store = ResultsStore(dir)
        fun keep(name: String) = runCatching { store.keep(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888), "p", imageTo3dWorkflow(), NODE_TYPES, seed = "7", model = null, prompt = null, video = File(dir, name)) }
        assertTrue(keep("gone.glb").isFailure)
        assertEquals(emptyList<String>(), dir.walk().filter { it.isFile }.map { it.name }.toList())
        assertTrue("the control, a clip", keep("gone.mp4").isSuccess)
    }

    /** ⭐ The cut out photo of an app that was killed goes; one that waits for its turn stays, and so does an object. */
    @Test
    fun aKilledRunsPictureIsSweptAndAWaitingOneIsNot() {
        val dir = folder.newFolder("solid")
        for (n in listOf("picture_1_5.png", "picture_2_6.png", "solid_7_1.glb")) File(dir, n).writeText("x")
        ObjectNode.dropOldPictures(dir, ours = "picture_2_")
        assertEquals(setOf("picture_2_6.png", "solid_7_1.glb"), dir.list()!!.toSet())
    }

    /** ⭐ Its progress and signs of life do not push the launch out of a shared log; everything else it says is kept. */
    @Test
    fun theLogKeepsWhatTheProgramSaysButNotItsCounters() {
        assertTrue(RunFacts.counter("@3d alive") && RunFacts.counter("@3d step 3/12"))
        for (l in listOf("@3d start version=1", "@3d stage 1/6 image need=1600 steps=0", "@3d done triangles=2 bytes=9", "@3d error memory need")) assertFalse(l, RunFacts.counter(l))
    }

    /** ⚠ A type the phone cannot match to .glb makes the second copy "x.glb (1)". */
    @Test
    fun aDownloadIsFiledUnderThePhonesOwnType() {
        assertEquals("application/octet-stream", downloadMime(null))
        assertEquals("model/gltf-binary", downloadMime("model/gltf-binary"))
    }

    /** ⚠ A flow that opens and leads to a model card that refuses is a dead end. An unknown chip is offered both, as every flow is. */
    @Test
    fun theFlowAndItsModelGiveTheSameAnswer() {
        val unknown = DeviceProbe.Caps(DeviceProbe.FLOOR_ARCH, 2, measured = false, soc = "")
        val mtk = DeviceProbe.Caps(DeviceProbe.FLOOR_ARCH, 2, measured = false, soc = "MT6835", qualcomm = false)
        assertTrue("an unknown chip", flow.runsOnDevice(unknown))
        assertFalse("no Snapdragon", flow.runsOnDevice(mtk))
        for (c in listOf(unknown, mtk, caps("SM8750", 79, 11), caps("SM8750", 79, 7), caps("SM8475", 69, 11), caps("SM8550", 73, 11), caps("SM7675", 73, 11)))
            assertEquals("${c.soc} ${c.ramBytes shr 30} GB", Trellis.offeredOn(c), flow.runsOnDevice(c))
    }

    @Test
    fun theFlowNeedsNoServerAndRollsItsSeed() {
        val g = imageTo3dWorkflow().graph
        assertTrue(HarnessOps(app, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} }).needsNoServer(g))
        assertNotNull(seedRoll(ObjectNode.name, "0", "0", null, java.util.Random(1)))
        assertNull("a typed seed stays", seedRoll(ObjectNode.name, "12", "0", null, java.util.Random(1)))
        assertEquals("the pill shows what was rolled", "1521459070", seedFor(g, "output") { if (it == "object") "seed 1521459070" else null })
    }

    /** ⭐ GitHub #250. ⚠ Untouched, the program is started word for word as before there were the two settings. */
    @Test
    fun stepsAndTrianglesReachTheProgramOnlyWhenTheyWereChanged() {
        val before = listOf("p.png", "o.glb", "--models", "m", "--seed", "7", "--res", "512", "--backend", "HTP", "--progress", "--ask")
        fun started(vararg set: Pair<String, String>): List<String> = imageTo3dWorkflow().graph.byId.getValue("object").let { it.copy(params = it.params + set) }
            .let { SolidEngine.arguments("p.png", "o.glb", "m", 7, ObjectNode.stepsFor(it), ObjectNode.trianglesFor(it)) }
        assertEquals(before, started())
        assertEquals("the values on the page", before, started("steps" to ObjectNode.widgets.first { it.name == "steps" }.default!!, "triangles" to ObjectNode.widgets.first { it.name == "triangles" }.default!!))
        assertEquals(before + listOf("--steps", "20"), started("steps" to "20"))
        assertEquals("fewer than 12 leave an object broken", before, started("steps" to "8"))
        assertEquals("50 at most", before + listOf("--steps", "50"), started("steps" to "60"))
        assertEquals(before + listOf("--faces", "50000"), started("triangles" to "50000"))
        assertEquals("within what the page offers", before + listOf("--faces", "300000"), started("steps" to "0", "triangles" to "9000000"))
    }

    /** ⭐ GitHub #262: each picture goes to its own side; one alone is the run it was. */
    @Test
    fun picturesOfOtherSidesStayOnTheirSide() {
        val types = com.abrah.nightmare.NODE_TYPES
        fun node(s: com.abrah.nightmare.canvas.CanvasState) = s.workflow.graph.byId.getValue("object")
        fun slots(s: com.abrah.nightmare.canvas.CanvasState) = com.abrah.nightmare.canvas.sideSlots(s, "object", types) { null }.associate { it.port to it.sourceNode }
        val one = com.abrah.nightmare.canvas.CanvasState(imageTo3dWorkflow())
        assertEquals("all there, none filled", mapOf("left" to "", "right" to "", "back" to ""), slots(one))
        assertEquals("object.sample", ObjectNode.timeKey(node(one)))
        // The back alone, then the left: nothing moves up into a place it was not put in.
        val two = one.addReference("object", "content://back", types, "back").addReference("object", "content://left", types, "left")
        assertEquals(mapOf("left" to "left", "right" to "", "back" to "back"), slots(two))
        assertEquals("content://back", two.workflow.graph.byId.getValue("back").params["uri"])
        assertEquals("the picture itself is untouched", "image", node(two).inputs.getValue("image").node)
        assertEquals(3, ObjectNode.pictures(node(two)))
        assertEquals("object.sample+3", ObjectNode.timeKey(node(two)))
        val less = two.removeReference("object", "left", types)
        assertEquals(mapOf("left" to "", "right" to "", "back" to "back"), slots(less))
        assertEquals("its picture node goes with it", null, less.workflow.graph.byId["left"])
        // An empty one is left out of the Run; the front is not.
        val (run, skipped) = com.abrah.nightmare.skipEmptyPictures(one.addReference("object", "", types, "right").setParam("image", "uri", "content://front").workflow.graph)
        assertEquals(listOf("right"), skipped.map { it.port })
        assertEquals(setOf("image"), run.byId.getValue("object").inputs.keys)
        assertEquals("nor of its time", "object.sample", ObjectNode.timeKey(run.byId.getValue("object")))
        // An edit's picture fits as well as a photo.
        assertEquals(listOf("IMAGE"), ObjectNode.inputs.map { it.type }.distinct())
        val before = SolidEngine.arguments("p.png", "o.glb", "m", 7, SolidEngine.STEPS, SolidEngine.TRIANGLES)
        assertEquals(before + listOf("--blend-temp", "4", "--view", "l.png:90:0", "--view", "b.png:180:0"),
            SolidEngine.arguments("p.png", "o.glb", "m", 7, SolidEngine.STEPS, SolidEngine.TRIANGLES, listOf("l.png" to 90, "b.png" to 180)))
        assertEquals(listOf(90, 270, 180), ObjectNode.Side.entries.map { it.degrees })
        // Each picture goes into its own side's file, and that file to the program with that side's angle.
        val dir = java.io.File("d")
        fun sent(vararg s: Pair<ObjectNode.Side, String>) = ObjectNode.shots(dir, "p", "F", s.toList()).let { all -> all.map { it.picture to it.file.name } to ObjectNode.views(all).map { (f, d) -> f.name to d } }
        assertEquals(listOf("F" to "p.png") to emptyList<Pair<String, Int>>(), sent())
        assertEquals(listOf("F" to "p.png", "B" to "p_back.png") to listOf("p_back.png" to 180), sent(ObjectNode.Side.BACK to "B"))
        assertEquals(listOf("F" to "p.png", "L" to "p_left.png", "B" to "p_back.png") to listOf("p_left.png" to 90, "p_back.png" to 180), sent(ObjectNode.Side.LEFT to "L", ObjectNode.Side.BACK to "B"))
        assertEquals(listOf("the front picture", "the right picture"), ObjectNode.shots(dir, "p", "F", listOf(ObjectNode.Side.RIGHT to "R")).map { it.named })
    }

    @Test
    fun aSeedTheProgramCannotReadIsFoldedNotLost() {
        assertEquals(1521459070L, ObjectNode.seedFor("1521459070"))
        for (long in listOf("-1", "18446744073709551615", "4294967296", "99999999999")) assertTrue(long, ObjectNode.seedFor(long) in 1..ObjectNode.SEED_MAX.toLong())
    }

    @Test
    fun theOutputTakesTheObjectAndOffersNoUpscale() {
        val g = imageTo3dWorkflow().graph
        val out = g.byId.getValue("output")
        assertTrue(MediaOutputNode.takesVideo(g, out, NODE_TYPES))
        assertTrue(MediaOutputNode.takesObject(g, out))
        val made = Value.Object("/x/solid_7_1.glb", 139_000, 768, 768, "p")
        assertEquals(mapOf("output" to "/x/solid_7_1.glb"), videosAfter(emptyMap(), mapOf("output" to made)))
        assertEquals("a picture made after it takes its place only where it is", mapOf("a" to "/x/a.mp4", "output" to "/x/solid_7_1.glb"),
            videosAfter(mapOf("a" to "/x/a.mp4", "output" to "/x/old.glb"), mapOf("output" to made)))
        assertEquals(app.getString(R.string.pictures_only_object), upscaleRefusal(app, 768, 768, isClip = true, busyWith = null, isObject = true))
    }

    @Test
    fun aKeptObjectHasItsOwnFileAndCountAndGoesWithItsResult() {
        val dir = folder.newFolder("results")
        val glb = folder.newFile("solid_7_1.glb").apply { writeBytes(SmallGlb.bytes()) }
        val store = ResultsStore(dir)
        val r = store.keep(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888), "p", imageTo3dWorkflow(), NODE_TYPES, seed = "7", model = "TRELLIS.2", prompt = null, video = glb)!!
        assertTrue(r.isObject)
        val read = ResultsStore(dir).all().single()
        assertTrue(read.isObject)
        assertFalse(read.isSong)
        assertEquals(2, read.triangles)
        assertNull(read.clipLength)
        assertTrue("its own file, not the run's", glb.delete() && store.clipFile(read.id)!!.readBytes().contentEquals(SmallGlb.bytes()))
        store.delete(read.id)
        assertEquals(emptyList<String>(), dir.walk().filter { it.isFile && it.extension == "glb" }.map { it.name }.toList())
    }

    @Test
    fun resultsTellsAnObjectFromAClip() {
        val clip = result("c", "/x/c.mp4")
        val solid = result("o", "/x/o.glb")
        val picture = result("p", null)
        val all = listOf(clip, solid, picture)
        val tags = ResultTags(emptySet(), "")
        fun shown(k: ResultKind) = all.filter { ResultFilter(kind = k).matches(it, tags) }.map { it.id }
        assertEquals(listOf("c"), shown(ResultKind.CLIPS))
        assertEquals(listOf("o"), shown(ResultKind.OBJECTS))
        assertEquals(listOf("p"), shown(ResultKind.PICTURES))
        val o = ResultFilterOptions.of(listOf(solid)) { tags }
        assertTrue(o.hasObjects && !o.hasClips)
        assertEquals("its still's pixels are no size of it", emptyList<String>(), o.sizes)
        assertTrue(resultTileLabel(app, solid, 1, 3).startsWith("3D object 1 of 3"))
    }

    @Test
    fun aSaveSaysWhereEachKindWent() {
        val res = app.resources
        assertEquals("3D object saved to Download/Nightmare", savedToGallery(res, 1, 0, objects = 1))
        assertEquals("3D objects saved to Download/Nightmare: 2", savedToGallery(res, 2, 0, objects = 2))
        assertEquals("Saved 2 pictures and 1 clip to the gallery. 3D objects saved to Download/Nightmare: 1", savedToGallery(res, 4, 1, objects = 1))
        val all = listOf(result("p", null), result("o", "/x/o.glb"))
        assertEquals(R.string.results_save_selected_body_objects, saveSelectedBody(all, setOf("p", "o")))
        assertEquals(R.string.results_save_selected_body, saveSelectedBody(all, setOf("p")))
    }

    @Test
    fun theCountIsShortOnThePill() {
        assertEquals("139K", trianglesShort(139_212))
        assertEquals("9999", trianglesShort(9_999))
        assertEquals("10K", trianglesShort(10_000))
    }
}
