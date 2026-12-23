package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit A04-12 and CK-D4: the 8 Gen 1 route's 12 GB copies had no way out, and a Cancel could switch the route off. */
@RunWith(RobolectricTestRunner::class)
class RouteCopiesTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val model = File(ModelCatalog.root(ctx), "moss_image")

    @After
    fun clean() {
        ModelCatalog.root(ctx).deleteRecursively()
        Prefs.hexAnimaForce = false
        Prefs.v69Npu = true
    }

    private fun moss(done: Boolean) = File(model, HexAnima.MOSS_PACK).apply {
        mkdirs(); File(this, "glue.bin").writeText("x"); if (done) File(this, "mossconv.ok").writeText("")
    }

    private fun anima(done: Boolean) = File(model, HexAnima.ANIMA_TILES).apply {
        mkdirs(); File(this, "small.bin").writeText("x")
        repeat(28) { File(this, "blk%02d.bin".format(it)).writeText("x") }
        if (done) File(this, ".done").writeText("dit.gguf")
    }

    @Test
    fun cleanTempFilesOffersThemOnceTheRouteIsOff() {
        val own = File(model.apply { mkdirs() }, "dit.gguf").apply { writeText("x") }
        val pack = moss(done = true)
        val tiles = anima(done = true)
        Prefs.hexAnimaForce = true
        assertFalse("in use: the route is on", pack in TempCleaner.targets(ctx))
        assertFalse(TempCleaner.takesRouteCopies(ctx))
        Prefs.v69Npu = false
        assertTrue(TempCleaner.takesRouteCopies(ctx))
        TempCleaner.clean(ctx)
        assertFalse(pack.exists())
        assertFalse(tiles.exists())
        assertTrue("the model stays", own.isFile)
    }

    @Test
    fun aHalfMadeCopyAlwaysGoes() {
        val pack = moss(done = false)
        val tiles = anima(done = false)
        Prefs.hexAnimaForce = true
        assertEquals(listOf(pack, tiles), HexAnima.unusedCopies(model))
        assertEquals(listOf(pack, tiles), HexAnima.halfMade(model))
        moss(done = true)
        anima(done = true)
        assertEquals(emptyList<File>(), HexAnima.halfMade(model))
    }

    /** ⭐ Wan's 5.1 GB copy follows the same two rules: half-made always goes, a finished one once the route is off. */
    @Test
    fun wansCopyGoesLikeTheOthers() {
        val wan = File(ModelCatalog.root(ctx), HexAnima.WAN_ID).apply { mkdirs() }
        val own = File(wan, "dit.gguf").apply { writeText("x") }
        val pack = File(wan, HexAnima.WAN_PACK).apply { mkdirs(); File(this, "glue.bin").writeText("x") }
        Prefs.hexAnimaForce = true
        assertEquals(listOf(pack), HexAnima.halfMade(wan))
        repeat(30) { File(pack, "blk%02d.bin".format(it)).writeText("x") }
        File(pack, ".done").writeText("dit.gguf ${own.length()}")
        assertEquals(emptyList<File>(), HexAnima.unusedCopies(wan))
        assertFalse(TempCleaner.takesRouteCopies(ctx))
        Prefs.v69Npu = false
        assertEquals(listOf(pack), HexAnima.unusedCopies(wan))
        // ⭐ …and the confirm says so with Wan's as the only copy, by the switch's own name.
        assertTrue(TempCleaner.takesRouteCopies(ctx))
        assertTrue(ctx.getString(R.string.dit_v69_npu).startsWith("NPU for Anima, MOSS and Wan"))
        assertTrue("NPU for Anima, MOSS and Wan is off" in ctx.getString(R.string.clean_temp_route_copies))
    }

    /** ⚠ A half-made copy goes with the route ON too: the confirm must not say it is off. */
    @Test
    fun theConfirmBlamesTheSwitchOnlyWhenItIsOff() {
        moss(done = false)
        Prefs.hexAnimaForce = true
        assertFalse(TempCleaner.takesRouteCopies(ctx))
        Prefs.v69Npu = false
        assertTrue(TempCleaner.takesRouteCopies(ctx))
    }

    /** ⭐ CK-D4: the second hang in a row names the switch; a run that worked in between starts the count again. */
    @Test
    fun theSecondHangInARowNamesTheSwitch() {
        val h = RouteHangs()
        assertFalse(h.hung(onRoute = true, launch = 1))
        h.worked(launch = 1)
        assertTrue("a job with the engine still stopped cleared nothing", h.hung(onRoute = true, launch = 2))
        h.worked(launch = 3)
        assertFalse(h.hung(onRoute = true, launch = 4))
        assertFalse("another engine's hang", RouteHangs().run { hung(false, 1); hung(false, 2) })
        val said = ctx.getString(R.string.run_npu_hangs, ctx.getString(R.string.dit_v69_npu))
        assertTrue(said, ctx.getString(R.string.dit_v69_npu) in said)
    }

    /** ⚠ A pack whose originals gave way to it is the model: never offered. */
    @Test
    fun aPackThatIsTheModelIsNeverOffered() {
        val pack = moss(done = true)
        File(pack, ".originals-removed").writeText("dit.gguf llm.gguf")
        Prefs.v69Npu = false
        assertEquals(emptyList<File>(), HexAnima.unusedCopies(model))
    }

    /**
     * ⭐ CK-D4: only a start or a render that FAILED ends the route. ⚠ Read from the source: the Cancel branch needs a
     * live engine to reach. The third writer was that branch.
     */
    @Test
    fun aCancelNeverSwitchesTheRouteOff() {
        val src = File("src/main/java/com/abrah/nightmare")
        assertTrue(src.isDirectory)
        val off = Regex("setLowRam\\([^\n]*KEY_V69_NPU, false\\)")
        fun count(name: String) = off.findAll(File(src, name).readText()).count()
        assertEquals("learnFromFailure", 1, count("HarnessViewModel.kt"))
        assertEquals("routeFailure", 1, count("BackendProcess.kt"))
        val vm = File(src, "HarnessViewModel.kt").readText()
        val at = off.find(vm)!!.range.first
        assertTrue(vm.lastIndexOf("fun learnFromFailure", at) > vm.lastIndexOf("stuckAtCancel", at))
    }
}
