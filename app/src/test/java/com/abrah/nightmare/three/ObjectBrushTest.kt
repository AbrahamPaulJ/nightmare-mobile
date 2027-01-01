package com.abrah.nightmare.three

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ContentBlocked
import com.abrah.nightmare.ContentFilter
import com.abrah.nightmare.ContextKey
import com.abrah.nightmare.DepthControl
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.Family
import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.OpFailure
import com.abrah.nightmare.OpHost
import com.abrah.nightmare.Ops
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.WholeRenderHost
import com.abrah.nightmare.sparseFile
import com.abrah.nightmare.canvas.opensWith
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ What the engine is sent for one view of an object: the sentences, steps and order of pictures of the trials, and nothing of the person's own picture settings. */
@RunWith(RobolectricTestRunner::class)
class ObjectBrushTest {
    private class Sent(
        val prompt: String, val negative: String, val steps: Int, val cfg: Double, val seed: Int, val w: Int, val h: Int, val image: ByteArray?, val denoise: Double,
        val mask: ByteArray?, val refs: List<Int>, val loras: List<Pair<String, Double>>, val scheduler: String?, val control: DepthControl?,
    )

    private class Host(private val real: WholeRenderHost = WholeRenderHost(), var fails: Boolean = false) : OpHost by real {
        val sent = mutableListOf<Sent>()
        override suspend fun generate(
            prompt: String, negative: String, steps: Int, cfg: Double, seed: Int, width: Int, height: Int, imagePng: ByteArray?, denoise: Double,
            maskPng: ByteArray?, referencePngs: List<ByteArray>, loras: List<Pair<String, Double>>, onProgress: (Ops.Progress) -> Unit, scheduler: String?, control: DepthControl?,
        ): Ops.Result<Ops.Decoded> {
            val colours = referencePngs.map { BitmapFactory.decodeByteArray(it, 0, it.size).getPixel(0, 0) }
            sent += Sent(prompt, negative, steps, cfg, seed, width, height, imagePng, denoise, maskPng, colours, loras, scheduler, control)
            if (fails) return Ops.Result.Err(500, "no memory")
            return real.generate(prompt, negative, steps, cfg, seed, width, height, imagePng, denoise, maskPng, referencePngs, loras, onProgress, scheduler, control)
        }
    }

    private val host = Host()
    private val images = ImageStore()
    private val asked = mutableListOf<ContextKey>()
    private fun ctx(starts: Boolean = true) =
        NodeCtx(host, images, ApplicationProvider.getApplicationContext(), onProgress = {}, switchKey = { asked += it; starts })
    private fun plain(color: Int) = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    private val views = ObjectBrush.GROUPS.flatten()

    @Before fun elite() = DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11_500_000_000L))
    @After fun none() = DeviceProbe.measuredForTest(null)

    @Test
    fun eachViewIsSentAsTheTrialsSentIt() = runBlocking<Unit> {
        for (v in views) ObjectBrush.paint(ctx(), v, plain(Color.RED), plain(Color.BLUE), seed = 43)
        assertEquals(views.map { it.words.text }, host.sent.map { it.prompt })
        // ⚠ The render first, and the photo only where the view is the photo's own: with it a turned head comes back turned to the front.
        assertEquals(views.map { if (it.turn == 0) listOf(Color.RED, Color.BLUE) else listOf(Color.RED) }, host.sent.map { it.refs })
        for (s in host.sent) {
            assertEquals(listOf(ObjectBrush.SIDE, ObjectBrush.SIDE, 4, 43), listOf(s.w, s.h, s.steps, s.seed))
            assertEquals(1.0, s.cfg, 0.0)
            assertEquals(1.0, s.denoise, 0.0)
            assertEquals("", s.negative)
            assertNull("a reference, not a start picture", s.image)
            assertNull(s.mask); assertNull(s.control); assertNull(s.scheduler)
            assertEquals(emptyList<Pair<String, Double>>(), s.loras)
        }
    }

    /** ⚠ A half drawn view would stand on the Output, over the object. */
    @Test
    fun noLivePictureLeavesIt() = runBlocking<Unit> {
        val seen = mutableListOf<Ops.Progress>()
        val live = object : OpHost by host {
            override suspend fun generate(
                prompt: String, negative: String, steps: Int, cfg: Double, seed: Int, width: Int, height: Int, imagePng: ByteArray?, denoise: Double,
                maskPng: ByteArray?, referencePngs: List<ByteArray>, loras: List<Pair<String, Double>>, onProgress: (Ops.Progress) -> Unit, scheduler: String?, control: DepthControl?,
            ): Ops.Result<Ops.Decoded> {
                onProgress(Ops.Progress(2, 4, 0L, preview = ByteArray(3)))
                return host.generate(prompt, negative, steps, cfg, seed, width, height, imagePng, denoise, maskPng, referencePngs, loras, {}, scheduler, control)
            }
        }
        val c = NodeCtx(live, images, ApplicationProvider.getApplicationContext(), onProgress = { seen += it })
        ObjectBrush.paint(c, views[0], plain(Color.RED), plain(Color.BLUE), 42)
        assertEquals(2 to 4, seen.single().let { it.step to it.total }); assertNull(seen.single().preview)
    }

    /** ⚠ Twelve pictures fit in the store: a round of views must not push out the ones the person looks at. */
    @Test
    fun nothingIsLeftInTheStore() = runBlocking<Unit> {
        val theirs = (1..images.limit).map { images.put(plain(Color.rgb(it, 0, 0))) }
        for (v in views) ObjectBrush.paint(ctx(), v, plain(Color.RED), plain(Color.BLUE), 42)
        assertEquals(theirs.toSet(), theirs.filter { images.get(it) != null }.toSet())
    }

    /** ⭐ Klein 4B under an edit's budget, which a 12 GB phone needs at this size; the control is the same model without a picture. */
    @Test
    fun theEngineIsStartedOnceAndAsForAnEdit() = runBlocking<Unit> {
        ObjectBrush.load(ctx())
        for (v in views) ObjectBrush.paint(ctx(), v, plain(Color.RED), plain(Color.BLUE), 42)
        assertEquals(listOf(ObjectBrush.key()), asked)
        val key = asked.single()
        assertEquals(ObjectBrush.MODEL, key.model)
        val type = SdSampler.typeFor(Family.FLUX2, inpaint = false)
        val fromText = NODE_TYPES.getValue(type).contextKey(Node("t", type, params = mapOf("model" to ObjectBrush.MODEL, "width" to "${ObjectBrush.SIDE}", "height" to "${ObjectBrush.SIDE}")))!!
        assertNotEquals(fromText.memoryBudget, key.memoryBudget)
    }

    @Test
    fun anEngineThatDoesNotStartOrGivesNoPictureIsSaid() = runBlocking<Unit> {
        assertTrue(runCatching { ObjectBrush.load(ctx(starts = false)) }.isFailure)
        host.fails = true
        assertTrue(runCatching { ObjectBrush.paint(ctx(), views[0], plain(Color.RED), plain(Color.BLUE), 42) }.exceptionOrNull() is OpFailure)
    }

    /** ⚠ A painted view ends up on the object, so the filter looks at it as at any picture. Off, it is not asked. */
    @Test
    fun aViewTheFilterHidesIsNotUsed() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        val was = ContentFilter.scoreFn
        val dir = ContentFilter.dir(app).apply { mkdirs() }
        try {
            sparseFile(java.io.File(dir, "opennsfw2.onnx"), ContentFilter.BYTES)
            java.io.File(dir, ".rev").writeText(ContentFilter.REVISION.toString())
            ContentFilter.forgetScores()
            ContentFilter.scoreFn = { _, _ -> 1f }
            suspend fun painted() = runCatching { ObjectBrush.paint(ctx(), views[0], plain(Color.RED), plain(Color.BLUE), 42) }
            assertTrue("the control, the filter off", painted().isSuccess)
            Prefs.setContentFilter(app, true)
            assertTrue(painted().exceptionOrNull() is ContentBlocked)
            assertEquals("and it is not left in the store", 0, images.size)
        } finally {
            Prefs.setContentFilter(app, false)
            ContentFilter.scoreFn = was
            ContentFilter.forgetScores()
            dir.deleteRecursively()
        }
    }

    /** ⭐ Only where Image edit has Klein 4B too. ⚠ An 8 Gen 2 makes the object and has a Klein build, and no edit of Klein's was ever offered there. */
    @Test
    fun theSwitchIsOnlyWhereKleinEdits() {
        fun caps(soc: String, arch: Int, vtcm: Int = 8) = DeviceProbe.Caps(arch, vtcm, measured = true, soc = soc, ramBytes = 11L shl 30)
        val edit = com.abrah.nightmare.canvas.RECIPES.first { it.id == "flux_edit" }
        ObjectBrush.inBuild = true
        try {
            for (c in listOf(caps("SM8550", 73), caps("SM8635", 73, 4), caps("SM8735", 73), caps("SM8650", 75), caps("SM8750", 79), caps("SM8850", 81))) {
                assertTrue(c.soc, Trellis.offeredOn(c))
                assertEquals(c.soc, c.arch >= 75, ObjectBrush.offeredOn(c))
                assertEquals("${c.soc}, as Image edit", edit.opensWith(ObjectBrush.spec, c), ObjectBrush.offeredOn(c))
            }
        } finally { ObjectBrush.inBuild = ObjectBrush.asBuilt }
    }

    /** ⭐ The painter comes with the 3D pack, and the switch is shown by that alone. ⚠ A pack without it, or one not on the phone, is no painter. */
    /** ⭐ The colouring goes by the 3D pack, never by the repaint switch: a pack without the painter program has no such step at all. */
    @Test
    fun theColourStepGoesByThePack() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        fun pack(vararg names: String) = com.abrah.nightmare.music.MusicEngine.Pack(
            "3D engine", "https://example.org/solid-1.zip", 9L, "", names.map { Triple(it, 3L, "") }, "1", "solid-test-2", ".solid", { "lib3d_$it.so" },
        )
        val made = java.io.File(app.cacheDir, "solid_9.glb")
        val cut = java.io.File(app.cacheDir, "cut.png")
        try {
            for (repaints in listOf(true, false)) {
                ObjectBrush.inBuild = repaints
                val told = mutableListOf<String?>(); val said = mutableListOf<String>(); val noted = mutableListOf<String>()
                val ctx = NodeCtx(host, images, app, onProgress = { told += it.phase }, log = { said += it }, note = { noted += it })
                assertNull(ObjectNode.coloured(ctx, app, made, cut, pack(SolidEngine.PROGRAM)))
                assertEquals("no step is begun, and nothing said", 0, told.size + said.size + noted.size)
                // ⚠ This one is not on the phone: the step is begun, and the object comes back as it was.
                assertNull(ObjectNode.coloured(ctx, app, made, cut, pack(SolidEngine.PROGRAM, SolidEngine.PAINTER)))
                assertEquals("repaints $repaints", 1, told.size); assertEquals(1, said.size)
                assertEquals("the person is told, with the reason", listOf("The details of the image were not added to the 3D object: there is no painter in this build"), noted)
            }
        } finally { ObjectBrush.inBuild = ObjectBrush.asBuilt }
    }

    @Test
    fun thePainterIsStartedFromThePackThatHasIt() {
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        fun pack(vararg names: String) = com.abrah.nightmare.music.MusicEngine.Pack(
            "3D engine", "https://example.org/solid-1.zip", 9L, "", names.map { Triple(it, 3L, "") }, "1", "solid-test", ".solid", { "lib3d_$it.so" },
        )
        val with = pack(SolidEngine.PROGRAM, SolidEngine.PAINTER)
        val without = pack(SolidEngine.PROGRAM)
        assertTrue(SolidEngine.paints(with))
        assertTrue(!SolidEngine.paints(without) && !SolidEngine.paints(null))
        assertEquals("the build's own switch", ObjectBrush.REPAINTS && SolidEngine.paints(SolidEngine.PACK), ObjectBrush.inBuild)
        val dir = with.dir(app)
        try {
            assertEquals("not on the phone yet", null, SolidEngine.painter(app, dir, with))
            dir.mkdirs()
            with.files.forEach { with.file(app, it.first).writeText("abc") }
            with.stamp(app).writeText(with.url)
            assertTrue(SolidEngine.painter(app, dir, with) != null)
            assertEquals("installed, and no painter in it", null, SolidEngine.painter(app, dir, without))
            assertEquals(listOf(com.abrah.nightmare.HexAnima.LINKER, java.io.File(dir, "lib3d_painter.so").absolutePath), SolidEngine.starting(app, with, SolidEngine.PAINTER))
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun theViewsComeInAnOrderThatCanBeLaidOn() {
        assertEquals("front", views.first().name)
        assertEquals(views.size, views.map { it.name }.toSet().size)
        assertTrue(views.first { it.turn == 180 }.words == ObjectBrush.Words.BEHIND)
        assertEquals(3, ObjectBrush.SEEDS.toSet().size)
    }
}
