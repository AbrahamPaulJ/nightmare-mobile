package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.defaultWorkflow
import com.abrah.nightmare.ui.ResultFilter
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ The owner, 2026-12-24 ("Add the upscale to the total"): a picture enlarged after its Run shows a whole flow time of
 * the Run plus that upscale, so the rows add up, and counts each upscale once however the look is reached.
 */
@RunWith(RobolectricTestRunner::class)
class UpscaleTotalTimeTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @After fun stop() { vm.viewModelScope.cancel() }

    private val total = "@@total"

    /** A Run: the sampler 23.9 s, the Output's pass-through 12 ms, 25.1 s in all. */
    private val run = mapOf("generate" to 23_900L, "output" to 12L)
    private val runTotal = 25_100L

    private fun until(done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(10)
        }
    }

    @Test
    fun anUpscaleAfterTheRunIsAddedToTheTotal() {
        val t = shownTimes(run, runTotal, "output", upscaled = true, upscaleMs = 8_200)
        assertEquals(8_200L, t["output"])
        assertEquals(23_900L, t["generate"])
        // ⭐ The Output's own 12 ms step is what the upscale replaced: the rows add up.
        assertEquals(runTotal - 12 + 8_200, t[total])
        assertEquals("33.3s", com.abrah.nightmare.canvas.formatMs(t.getValue(total)))
    }

    @Test
    fun aLookNotEnlargedHasTheRunsTotal() {
        assertEquals(run + (total to runTotal), shownTimes(run, runTotal, "output", upscaled = false, upscaleMs = null))
        assertEquals(run + (total to runTotal), shownTimes(run, runTotal, null, upscaled = true, upscaleMs = 8_200))
    }

    /** ⚠ Not known (another session's cache): no upscale time, and the total stays the Run's. */
    @Test
    fun anUnknownUpscaleTimeLeavesTheRunsTotal() {
        val t = shownTimes(run, runTotal, "output", upscaled = true, upscaleMs = null)
        assertEquals(runTotal, t[total])
        assertFalse("output" in t)
    }

    /**
     * ⚠⚠ Derived from the Run's numbers, never from a total shown before: a second upscaler is counted instead of the first,
     * and an upscale the Run itself made (Auto upscale ticked for the Run) is swapped out, not kept beside the new one.
     */
    @Test
    fun anotherUpscalerReplacesTheFirstInTheTotal() {
        val first = shownTimes(run, runTotal, "output", true, 8_200)
        val second = shownTimes(run, runTotal, "output", true, 9_000)
        assertEquals(runTotal - 12 + 9_000, second[total])
        assertEquals("the same look again: the same total", first, shownTimes(run, runTotal, "output", true, 8_200))
        val upscaledRun = mapOf("generate" to 23_900L, "output" to 8_000L)
        assertEquals(31_900L - 8_000 + 9_000, shownTimes(upscaledRun, 31_900L, "output", true, 9_000)[total])
        assertFalse("a cancelled Run has no total", total in shownTimes(run, null, "output", true, 8_200))
    }

    /** ⭐ The Results item: each look's times are written over the last ([ResultsStore.replaceLook]), so its filter follows. */
    @Test
    fun theResultsItemFollowsTheLookItShows() {
        val store = ResultsStore(File(app.filesDir, "looks-total").apply { mkdirs() })
        val out = defaultWorkflow().graph.nodes.first { it.type == MediaOutputNode.name }.id
        val run = mapOf(out to 12L)
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val r = store.keep(bmp, "base", defaultWorkflow(), NODE_TYPES, "7", "m", "a cat", auto = true, times = run + (total to runTotal))
        val up = defaultWorkflow().let { it.copy(graph = it.graph.withParams(out, mapOf(MediaOutputNode.UPSCALE to "true"))) }
        fun look(id: String, upscaled: Boolean, ms: Long?) =
            store.replaceLook(r.id, Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888), id, up, NODE_TYPES, "base") {
                shownTimes(it - total, it[total], out, upscaled, ms)
            }
        look("look", true, 8_200)
        assertEquals(runTotal - 12 + 8_200, store.read(r.id)!!.times[total])
        assertEquals("Render time follows the total, rounded up", 34, ResultFilter.secondsOf(store.read(r.id)!!))
        look("look", true, 8_200)
        assertEquals("applied again: added once", runTotal - 12 + 8_200, store.read(r.id)!!.times[total])
        look("look2", true, 9_000)
        assertEquals(runTotal - 12 + 9_000, store.read(r.id)!!.times[total])
        look("off", false, null)
        assertEquals("switched off: the Run's", runTotal, store.read(r.id)!!.times[total])
    }

    /** ⭐ What Info shows for it: the sampler, the upscale and a whole flow that is their sum. */
    @Test
    fun theInfoRowsAddUp() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val g = vm.canvas.workflow.graph
        val sampler = g.nodes.first { it.type in IMAGE_SAMPLER_TYPES }.id
        val out = g.nodes.first { it.type == MediaOutputNode.name }.id
        val w = vm.canvas.workflow.copy(graph = g.withParams(out, mapOf(MediaOutputNode.UPSCALE to "true")))
        val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        vm.keepResult(id, flow = w, times = shownTimes(mapOf(sampler to 23_900L, out to 12L), runTotal, out, true, 8_200))
        until { vm.kept.any { it.imageId == id } }
        val info = vm.detailsOf(vm.kept.first { it.imageId == id }).toMap()
        val upscale = app.getString(R.string.info_time_upscale)
        assertEquals("8.2s", info[upscale])
        assertEquals("33.3s", info["Time · whole flow"])
        assertEquals("the sampler's own", "23.9s", info.filterKeys { it.startsWith("Time · ") && it != upscale && it != "Time · whole flow" }.values.single())
    }
}
