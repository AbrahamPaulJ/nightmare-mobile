package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.Color
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.CropRect
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.cropRectOf
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * ⭐ Review round four: a new photo fits the sampler it feeds once the picture has been read, and that wait was kept by
 * node id alone. Opening another flow did not end it, and starter flows share their ids (`generate`): a photo that
 * was never read (a file that is gone, a picture still loading) left the wait behind, and the NEXT flow opened, a
 * saved one with its own size and crop, was fitted to the whole of its photo with the crop window over it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoFitStaysWithItsFlowTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun HarnessViewModel.sampler() = canvas.workflow.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }

    /** A saved flow with a photo and a crop of its own, on a sampler of the same name as the starter flow's. */
    private fun saved(photo: String) = RECIPES.first { it.id == "img2img" }.build().let { w ->
        val s = w.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }
        w.copy(
            graph = w.graph.withParams(s.inputs.getValue("image").node, mapOf("uri" to photo))
                .withParams(s.id, mapOf("x" to "0.25", "y" to "0.25", "w" to "0.5", "h" to "0.5")),
        )
    }

    private fun picture(color: Int): String {
        val f = java.io.File.createTempFile("photo", ".png").apply { deleteOnExit() }
        val b = Bitmap.createBitmap(48, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f.path
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000L
        while (!done()) {
            assertTrue("never: $what", System.nanoTime() < end)
            ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }

    @Test
    fun aFitStillWaitingIsNotCarriedToTheNextFlow() {
        val vm = HarnessViewModel(app)
        try {
            vm.openRecipe(RECIPES.first { it.id == "img2img" })
            val first = vm.sampler()
            vm.editCanvas { it.setParam(first.inputs.getValue("image").node, "uri", "/sdcard/Pictures/gone.png") }
            assertEquals("a new photo waits to be fitted", setOf(first.id), vm.pendingAutoFrame.keys)

            vm.openWorkflow(saved("/sdcard/Pictures/portrait.png"))
            assertEquals("starter flows share their node names", first.id, vm.sampler().id)
            assertTrue("the wait ended with the flow it was for: ${vm.pendingAutoFrame}", vm.pendingAutoFrame.isEmpty())
            assertEquals(CropRect(0.25f, 0.25f, 0.5f, 0.5f), cropRectOf(vm.sampler()))
        } finally { vm.viewModelScope.cancel() }
    }

    /** ⭐ …and that flow's own photo, read a moment after it opened, lands in the crop it was saved with, no crop window over it. */
    @Test
    fun theNextFlowsPhotoLandsInTheCropItWasSavedWith() {
        val vm = HarnessViewModel(app)
        fun framing() = vm.sampler().params.filterKeys { it in setOf("x", "y", "w", "h", "width", "height", "aspect") }
        try {
            vm.openRecipe(RECIPES.first { it.id == "img2img" })
            val photo = vm.sampler().inputs.getValue("image").node
            vm.editCanvas { it.setParam(photo, "uri", "/sdcard/Pictures/gone.png") }
            vm.openWorkflow(saved(picture(Color.RED)))
            val asSaved = framing()
            until("its photo is read") { photo in vm.canvas.previews }
            assertEquals("the size and crop it was saved with", asSaved, framing())
            assertEquals(CropRect(0.25f, 0.25f, 0.5f, 0.5f), cropRectOf(vm.sampler()))
            assertNull("no crop window", vm.canvas.cropRequest)
            // ⚠ The control: a photo picked on THIS flow is fitted once it is read, and its crop window opens.
            vm.editCanvas { it.setParam(photo, "uri", picture(Color.BLUE)) }
            until("a photo picked here is fitted") { vm.canvas.cropRequest?.first == vm.sampler().id }
        } finally { vm.viewModelScope.cancel() }
    }
}
