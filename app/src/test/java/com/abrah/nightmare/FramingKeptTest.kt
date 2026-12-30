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
    private fun open(model: ModelSpec, framed: (Map<String, String>) -> Boolean = { it["aspect"] == "3:4" }) {
        val file = folder.newFile("photo.png")
        file.outputStream().use { Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        vm.openWorkflow(Workflow(Graph(listOf(
            Node("photo", "core.image"),
            Node("s", SdSampler.typeFor(model.family, false), mapOf("model" to model.id), mapOf("image" to Source("photo"))),
        )), emptyMap()))
        vm.editCanvas { it.setParam("photo", "uri", file.path) }
        val end = System.nanoTime() + 15_000_000_000L
        while (vm.pendingAutoFrame.isNotEmpty() || !framed(node().params)) {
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

    /** ⭐ An SD 1.5 model's sizes are files on the phone: it declares 512x512 alone, and the chosen size went to that. */
    @Test
    fun anSd15ModelKeepsASizeThatIsAFile() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val (one, two) = ModelCatalog.all.filter { it.family == Family.SD15 && it.servesPatches && !it.fill }.take(2)
        val files = listOf(one, two).map { java.io.File(it.dir(app).apply { mkdirs() }, "512x768.patch").apply { writeText("x") } }
        SelectedModel.refresh(app)
        try {
            open(one) { it["height"] == "768" }
            vm.editCanvas { it.setParams("s", mapOf("x" to "0.2", "y" to "0.1", "w" to "0.4", "h" to "0.45")) }
            val mine = cropRectOf(node())
            vm.applyNodeModel("s", two, node().type, takeRecipe = false)
            assertEquals(two.id, node().params["model"])
            assertEquals("512x768", node().params["width"] + "x" + node().params["height"])
            assertEquals(mine, cropRectOf(node()))
            // The same rule for the Local API; a size the phone has no file for becomes the nearest it has.
            assertEquals(Res(512, 768), ModelCatalog.keptSize(app, two, 512, 768))
            assertEquals(Res(512, 512), ModelCatalog.keptSize(app, two, 768, 512))
        } finally {
            files.forEach { it.delete() }
            SelectedModel.refresh(app)
        }
    }

    /** ⭐ A picture made by another step is gone after a restart: the frame is fitted before the Run, so the mark that says it was is dropped. */
    @Test
    fun resetNodeForgetsWhatItWasFittedTo() {
        val c = com.abrah.nightmare.canvas.CanvasState(Workflow(Graph(listOf(
            Node("s", SdSampler.typeFor(sdxl[0].family, false), mapOf("model" to sdxl[0].id, "x" to "0.2", "w" to "0.4", FITTED_TO to "1024x1024")),
        )), emptyMap()))
        fun after(c: com.abrah.nightmare.canvas.CanvasState) = c.workflow.graph.byId.getValue("s").params
        assertEquals(null, after(c.resetNode("s", NODE_TYPES))[FITTED_TO])
        // ⚠ Its control: Reset defaults leaves the frame, and what it was fitted to with it.
        assertEquals("1024x1024", after(c.resetSamplerDefaults("s", NODE_TYPES))[FITTED_TO])
    }

    /** ⭐ A frame past the photo with Allow padding off lost its bars from the result. */
    @Test
    fun resetDefaultsLeavesAllowPaddingWithTheFrame() {
        val edit = NODE_TYPES.values.first { t -> t.widgets.any { it.name == SdSampler.ALLOW_PAD } }
        val c = com.abrah.nightmare.canvas.CanvasState(Workflow(Graph(listOf(
            Node("s", edit.name, mapOf(SdSampler.ALLOW_PAD to "true", "x" to "-0.2", "w" to "1.4")),
        )), emptyMap()))
        val p = c.resetSamplerDefaults("s", NODE_TYPES).workflow.graph.byId.getValue("s").params
        assertEquals("true" to "-0.2", p[SdSampler.ALLOW_PAD] to p["x"])
        assertEquals("false", c.resetNode("s", NODE_TYPES).workflow.graph.byId.getValue("s").params[SdSampler.ALLOW_PAD])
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
