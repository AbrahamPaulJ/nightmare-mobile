package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Audit CK-V2: a picture already on its Output when the Run was cancelled was not in Results, with Autosave on. */
@RunWith(RobolectricTestRunner::class)
class CancelledRunKeepsTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    private fun until(tries: Int = 200, done: () -> Boolean) {
        repeat(tries) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(10)
        }
    }

    private fun landed(autosave: Boolean): String {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val flow = vm.canvas.workflow
        val out = flow.graph.nodes.first { it.type == MediaOutputNode.name }.id
        val ran = flow.copy(graph = flow.graph.withParams(out, mapOf(MediaOutputNode.AUTOSAVE to "$autosave")))
        val pic = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(if (autosave) 0xFF102030.toInt() else 0xFF405060.toInt()) }
        val id = vm.ops.images.put(pic)
        vm.keepLanded(mapOf(out to Value.Image(id, 8, 8)), ran)
        assertEquals("the canvas knows whose picture it is", id, vm.canvas.rendered[out])
        return id
    }

    @Test
    fun aFinishedOutputIsAutosavedWhenTheRunIsCancelled() {
        val id = landed(autosave = true)
        until { vm.kept.any { it.imageId == id } }
        val item = vm.kept.firstOrNull { it.imageId == id }
        assertNotNull("in Results", item)
        assertTrue(item!!.auto)
        assertFalse("no other run's total", com.abrah.nightmare.ui.ResultFilter.TOTAL_MS_KEY in item.times)
    }

    /**
     * ⚠ The last total is another run's for a cancelled Run's picture: its Info shows none, and a look tried on it later
     * (an upscale after the Run) writes none into its item either ([HarnessViewModel.ranWhole]).
     */
    @Test
    fun aCancelledRunsPictureTakesNoOtherRunsTotal() {
        val id = landed(autosave = false)
        val out = vm.canvas.workflow.graph.nodes.first { it.type == MediaOutputNode.name }.id
        assertFalse(vm.ranWhole(out, id))
        assertFalse(vm.detailsOfNode(out).any { it.first == "Time · whole flow" })
        assertTrue("a picture of a Run that ended whole", vm.ranWhole(null, "another"))
    }

    @Test
    fun withAutosaveOffNothingIsKept() {
        val id = landed(autosave = false)
        until(tries = 20) { vm.kept.any { it.imageId == id } }
        assertTrue(vm.kept.none { it.imageId == id })
    }

    /** ⚠ A real Cancel needs a backend; that the Run's `finally` asks is read from the source. */
    @Test
    fun theCancelledEndCallsIt() {
        val src = java.io.File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText().replace("\r\n", "\n")
        val end = src.substringAfter(".also { landed = true } } finally {").substringBefore("\n        }\n")
        assertTrue("keepLanded(outputsDone, ran" in end)
    }
}
