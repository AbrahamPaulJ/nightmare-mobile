package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.CropRect
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.cropRectOf
import com.abrah.nightmare.canvas.framingOutSize
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** ⭐ A photo's frame through a Reset and a change of model: never a stretched photo, and never a size nobody asked for. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FramingKeptTest {
    @get:Rule val folder = TemporaryFolder()

    private val sdxl = ModelCatalog.all.filter { it.family == Family.SDXL && it.fixedCanvas }
    private val vm = HarnessViewModel(ApplicationProvider.getApplicationContext<android.app.Application>())

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    private fun node() = vm.canvas.workflow.graph.byId.getValue("s")

    /** The frame's own shape in PIXELS of the 300 x 400 photo: the render's, or the photo is stretched. */
    private fun shape(r: CropRect) = (r.w * 300) / (r.h * 400)

    /** Image to image on a portrait photo, read into memory and framed as a new one. */
    private fun open(model: ModelSpec) {
        val file = folder.newFile("photo.png")
        file.outputStream().use { Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        vm.openWorkflow(Workflow(Graph(listOf(
            Node("photo", "core.image"),
            Node("s", SdSampler.typeFor(model.family, false), mapOf("model" to model.id), mapOf("image" to Source("photo"))),
        )), emptyMap()))
        vm.editCanvas { it.setParam("photo", "uri", file.path) }
        val end = System.nanoTime() + 15_000_000_000L
        while (vm.pendingAutoFrame.isNotEmpty() || node().params["aspect"] != "3:4") {
            assertTrue("the photo was never framed: ${node().params}", System.nanoTime() < end)
            ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }

    /** A square picture of the face, framed by hand. */
    private fun square(): CropRect {
        vm.editCanvas { it.setParam("s", "aspect", "1:1") }
        vm.editCanvas { it.setParams("s", mapOf("x" to "0.2", "y" to "0.1", "w" to "0.4", "h" to "0.3")) }
        return cropRectOf(node())
    }

    @Test
    fun resetDefaultsLeavesTheFrame() {
        open(sdxl[0])
        val mine = square()
        vm.editCanvas { it.resetSamplerDefaults("s", NODE_TYPES) }
        assertEquals("1:1", node().params["aspect"])
        assertEquals(mine, cropRectOf(node()))
    }

    @Test
    fun resetNodeFramesThePhotoAsANewOne() {
        open(sdxl[0])
        square()
        vm.editCanvas { it.resetNode("s", NODE_TYPES) }
        val (w, h) = framingOutSize(node(), NODE_TYPES[node().type])
        assertEquals("not stretched", w.toFloat() / h, shape(cropRectOf(node())), 0.01f)
    }

    @Test
    fun anotherCheckpointWithMySettingsKeepsTheSizeAndTheFrame() {
        open(sdxl[0])
        val mine = square()
        vm.applyNodeModel("s", sdxl[1], node().type, takeRecipe = false)
        assertEquals(sdxl[1].id, node().params["model"])
        assertEquals("1:1", node().params["aspect"])
        assertEquals(mine, cropRectOf(node()))
    }

    /** ⚠ Its control: with the model's own settings the photo is framed anew, whole, as before. */
    @Test
    fun withTheModelsSettingsThePhotoIsFramedAnew() {
        open(sdxl[0])
        square()
        vm.applyNodeModel("s", sdxl[1], node().type, takeRecipe = true)
        assertEquals("3:4", node().params["aspect"])
        assertEquals(0.75f, shape(cropRectOf(node())), 0.01f)
    }
}
