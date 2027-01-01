package com.abrah.nightmare.three

import android.graphics.Bitmap
import android.graphics.Color
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ The repainting of an object, with a painter program, an edit model and a face finder made up here: whatever goes wrong, the object that was there is still
 * whole, and what is handed back is either painted up to a point worth showing or nothing.
 * ⚠ Pictures carry what they are in their colour: a face is a picture with green in it.
 */
@RunWith(RobolectricTestRunner::class)
class ObjectPainterTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var work: File
    private lateinit var solid: File

    private val ran = mutableListOf<List<String>>()
    private val painted = mutableListOf<String>()
    private var loads = 0
    private var frees = 0
    /** "view seed" that the program refuses; a view that stops the edit model; a command that fails. */
    private var refused = setOf<String>()
    private var stopsAt: Pair<String, Throwable>? = null
    private var broken: (List<String>) -> Boolean = { false }
    private var photoHasFace = true
    /** A render too dull for the finder; a view the person finishes early. */
    private var dull = false
    private var early: String? = null
    private var ghostBehind = setOf<Int>()
    private var last = ""

    private fun picture(f: File, color: Int) = f.outputStream().use { Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
    private val face = Color.GREEN
    private val noFace = Color.BLUE

    private val tool = ObjectPainter.Tool { args ->
        val a = args.toList(); ran += a
        if (broken(a)) throw IllegalStateException("${a[0]} broke")
        when (a[0]) {
            "cut" -> { picture(File(a[2]), if (photoHasFace) face else noFace); listOf("@3d figure top=100 bottom=900 height=1000") }
            "render" -> { picture(File(a[3] + ".png"), if (a[2] == "back" || !photoHasFace || (dull && a[2] in listOf("front", "head"))) noFace else face); listOf("@3d figure top=100 bottom=900 height=1000") }
            "check" -> listOf("log", "@3d check outside=0.004 gone=0.00 inside=0.06 ok=${if (last in refused) 0 else 1}")
            "colour" -> { File(a[3]).writeText(a.joinToString(" ")); emptyList() }
            else -> { File(a[2]).writeText(a.joinToString(" ")); emptyList() }
        }
    }
    private val brush = object : ObjectPainter.Brush {
        override suspend fun load() { loads++ }
        override suspend fun free() { frees++ }
        override suspend fun paint(view: ObjectBrush.View, render: Bitmap, photo: Bitmap, seed: Int): Bitmap? {
            last = "${view.name} $seed"; painted += last
            stopsAt?.let { (v, e) -> if (v == view.name) { if (e is CancellationException) currentCoroutineContext().cancel(); throw e } }
            if (view.name == early) return null
            val withFace = if (view.name == "back") seed in ghostBehind else photoHasFace
            return Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(if (withFace) face else noFace) }
        }
    }
    private val faces = ObjectPainter.Faces { if (it.getPixel(0, 0) == face) .5f else null }

    private fun run(onView: (Int, Int) -> Unit = { _, _ -> }) = runBlocking {
        ObjectPainter(tool, brush, faces) {}.paint(solid, Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888), work, onView)
    }
    private fun lays() = ran.filter { it[0] == "lay" }.map { l -> l.drop(3).map { File(it).name } }

    @Before fun files() { work = folder.newFolder("work"); solid = folder.newFile("object.glb").apply { writeText("the object") } }

    @Test
    fun aWholeRoundLaysTheHeadFirstAndMatchesTheColoursLast() {
        val seen = mutableListOf<Pair<Int, Int>>()
        val r = run { n, of -> seen += n to of }
        assertEquals(listOf("front 42", "head 42", "slant-left 42", "slant-right 42", "back 42"), painted)
        assertEquals((1..5).map { it to 5 }, seen)
        // ⭐ The face's lower edge plus 2 %; and each time everything is laid on the same ground.
        assertEquals(listOf(listOf("front"), listOf("head:0.52", "front"), listOf("head:0.52", "front", "slant-left", "slant-right"), listOf("head:0.52", "front", "slant-left", "slant-right", "back")), lays())
        assertEquals(setOf("object.glb"), ran.filter { it[0] == "lay" }.map { File(it[1]).name }.toSet())
        // ⭐ (0.5 - 0.1) / 0.8 + 0.04, in the photo and on the object.
        ran.filter { "--head" in it }.map { it.last().toFloat() }.let { assertEquals(2, it.size); it.forEach { x -> assertEquals(.54f, x, 1e-4f) } }
        assertEquals("half may change where the photo is copied", listOf("front", "head"), ran.filter { it[0] == "check" && "--front" in it }.map { File(it[1]).name })
        assertEquals("the photo's colours were matched before", 1, ran.count { it[0] == "colour" })
        assertEquals("colour", ran.last()[0]); assertEquals("--only", ran.last().last())
        assertEquals("painted.glb", r.file!!.name)
        assertEquals(5 to 5, r.views.size to r.of)
        assertNull(r.failed)
        assertEquals("the object", solid.readText())
        assertEquals("one start for all views", 1 to 1, loads to frees)
    }

    @Test
    fun aRefusedViewIsPaintedAgainTwiceAndThenLeftOut() {
        refused = setOf("slant-left 42", "slant-right 42", "slant-right 43", "slant-right 44")
        val r = run()
        assertEquals(listOf("slant-left 42", "slant-left 43", "slant-right 42", "slant-right 43", "slant-right 44"), painted.filter { "slant" in it })
        assertEquals(listOf("head", "front", "slant-left", "back"), r.views)
        assertNotNull(r.file)
    }

    /** ⚠ The program says yes to it: only the face finder sees an eye in the hair. */
    @Test
    fun aFaceBehindAHeadIsRefused() {
        ghostBehind = setOf(42, 43)
        assertTrue("back" in run().views)
        assertEquals(listOf("back 42", "back 43", "back 44"), painted.filter { "back" in it })
        painted.clear(); ghostBehind = setOf(42, 43, 44)
        assertTrue("back" !in run().views)
    }

    /** ⭐ A face too blurred to be found before its painting and found after it is what the painting is for. */
    @Test
    fun aFaceThatOnlyThePaintingShowsIsNoGhost() {
        dull = true
        assertEquals(5, run().views.size)
        assertEquals("each at its first seed", ObjectBrush.GROUPS.flatten().map { "${it.name} 42" }, painted)
    }

    /** ⭐ On purpose, unlike a round that stops there: no seed gives this head, and the front painted the face too. */
    @Test
    fun aRefusedHeadLeavesTheRestPainted() {
        refused = ObjectBrush.SEEDS.map { "head $it" }.toSet()
        val r = run()
        assertEquals(listOf("front", "slant-left", "slant-right", "back"), r.views)
        assertNotNull(r.file); assertNull(r.failed)
    }

    @Test
    fun aPictureFinishedEarlyIsNotLaidOn() {
        early = "slant-right"
        val r = run()
        assertEquals("the round ends with what it has", listOf("head", "front"), r.views)
        assertNotNull(r.file); assertNull("the person ended it, nothing failed", r.failed)
        early = "front"
        assertNull(run().file)
        assertEquals(loads, frees)
    }

    @Test
    fun withoutAFrontNothingIsPainted() {
        refused = ObjectBrush.SEEDS.map { "front $it" }.toSet()
        val r = run()
        assertNull(r.file); assertNotNull(r.failed)
        assertEquals("and nothing is painted on top of it", 3, painted.size)
        assertEquals(1, frees)
    }

    /** ⭐ A thing without a face has no head view, and that is not a view that failed. */
    @Test
    fun anObjectWithoutAFaceHasFourViews() {
        photoHasFace = false
        val seen = mutableListOf<Int>()
        val r = run { _, of -> seen += of }
        assertEquals(listOf("front", "slant-left", "slant-right", "back"), r.views)
        assertEquals(4, r.of); assertEquals(4, seen.last())
        assertTrue(ran.none { "--head" in it })
    }

    @Test
    fun whatIsLaidOnWhenTheEngineStopsIsKeptOnlyWithItsHead() {
        stopsAt = "head" to IllegalStateException("ended by Android")
        assertNull("a clean body under a blurred face", run().file)
        stopsAt = "back" to IllegalStateException("ended by Android")
        val r = run()
        assertEquals(listOf("head", "front", "slant-left", "slant-right"), r.views)
        assertEquals("painted.glb", r.file!!.name)
        assertEquals("ended by Android", r.failed!!.message)
        assertEquals(loads, frees)
    }

    @Test
    fun aProgramThatFailsLeavesTheObjectAndTheEngineIsLetGo() {
        broken = { it[0] == "cut" }
        assertNull(run().file); assertEquals("Klein was not loaded for nothing", 0, loads)
        broken = { it[0] == "lay" }
        assertNull(run().file); assertEquals(1, frees)
        // ⭐ The last step only: the painting before it is still good.
        broken = { "--only" in it }
        assertEquals("now-5.glb", run().file!!.name)
        assertEquals("the object", solid.readText())
    }

    /** ⭐ Every object gets it; when it does not work the object is shown as it was made. */
    @Test
    fun anObjectKeepsItsOwnColoursWhenThePainterCannot() {
        val said = mutableListOf<String>()
        fun colour(t: ObjectPainter.Tool?) = runBlocking { ObjectPainter.colour(t, solid, folder.newFile().apply { writeText("png") }, File(work, "c.glb")) { said += it } }
        assertEquals("c.glb", colour(tool)!!.name); assertEquals(emptyList<String>(), said)
        assertNull(colour(null)); assertEquals(1, said.size)
        broken = { true }
        assertNull(colour(tool)); assertTrue(said.last(), "colour broke" in said.last())
        assertNull("a file with nothing in it", colour(ObjectPainter.Tool { a -> File(a[3]).writeText(""); emptyList() }))
        assertEquals("the object", solid.readText())
        // ⚠ The run is stopped, as its Stop button does it, not the step's own time limit inside it.
        assertTrue(runCatching { runBlocking { val run = this; ObjectPainter.colour({ run.cancel(); kotlinx.coroutines.delay(20_000); emptyList() }, solid, solid, File(work, "c.glb")) { said += it } } }.exceptionOrNull() is CancellationException)
        assertNull("a stray one is the step failing", colour(ObjectPainter.Tool { throw CancellationException("timed out") }))
    }

    /** ⚠ A painter that never ends: it is stopped, the object stays as it was made, and the log has one line about it. */
    @Test
    fun aPainterThatTakesTooLongIsStopped() {
        val said = mutableListOf<String>()
        var stopped = false
        val slow = ObjectPainter.Tool { try { kotlinx.coroutines.delay(60_000); emptyList() } finally { stopped = true } }
        val began = System.nanoTime()
        assertNull(runBlocking { ObjectPainter.colour(slow, solid, folder.newFile(), File(work, "c.glb"), limitMs = 50) { said += it } })
        assertTrue("at once", stopped && System.nanoTime() - began < 30_000_000_000L)
        assertEquals(1, said.size); assertTrue(said.single(), "was not done after" in said.single())
        assertEquals("the object", solid.readText())
    }

    @Test
    fun aCancelIsACancel() {
        stopsAt = "slant-left" to CancellationException("stop")
        assertTrue(runCatching { run() }.exceptionOrNull() is CancellationException)
        assertEquals("and Klein is not left in memory", 1, frees)
    }

    @Test
    fun theHeadReachesALittleBelowTheFace() {
        assertEquals(.54f, ObjectPainter.headShare(.5f, .1f to .9f)!!, 1e-4f)
        assertEquals("never past the feet", 1f, ObjectPainter.headShare(.95f, .1f to .9f)!!, 0f)
        assertNull(ObjectPainter.headShare(null, .1f to .9f))
        assertEquals(.05f to .95f, ObjectPainter.figure(listOf("@3d start", "@3d figure top=50 bottom=950 height=1000")))
        assertNull("a face above the figure is none of its own", ObjectPainter.headShare(.05f, .1f to .9f))
    }
}
