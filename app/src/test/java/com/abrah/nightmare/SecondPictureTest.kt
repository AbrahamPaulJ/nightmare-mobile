package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.CropRect
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.SNAPREF
import com.abrah.nightmare.canvas.asPortParams
import com.abrah.nightmare.canvas.portCropRectOf
import com.abrah.nightmare.canvas.refCropRectOf
import com.abrah.nightmare.canvas.snapRefWorkflow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * ⭐ The second character's picture (the user, 2026-12-22: `image_2` was blank in Advanced after a run that had used it).
 * One took its node away with the picture in it, and Two put an empty one back.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SecondPictureTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun picture(color: Int): String {
        val f = java.io.File.createTempFile("pic", ".png").apply { deleteOnExit() }
        val b = android.graphics.Bitmap.createBitmap(6, 8, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        f.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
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

    private fun CanvasState.second() = workflow.graph.byId.getValue("character").inputs[SnapRef.SECOND]?.node

    @Test
    fun oneAndBackToTwoKeepsThePicture() {
        val two = CanvasState(snapRefWorkflow()).addReference("character", "", NODE_TYPES)
        val picked = two.setParam(two.second()!!, "uri", "/b.png")
        val one = picked.removeReference("character", SnapRef.SECOND, NODE_TYPES)
        assertNull("One leaves no second node", one.second())
        val back = one.addReference("character", "", NODE_TYPES)
        assertEquals("/b.png", back.workflow.graph.byId.getValue(back.second()!!).params["uri"])
        // A picture given with the wire wins, and nothing is kept past its use.
        assertEquals("/c.png", one.addReference("character", "/c.png", NODE_TYPES).let { it.workflow.graph.byId.getValue(it.second()!!).params["uri"] })
        assertTrue(back.setAside.isEmpty())
    }

    /**
     * ⭐ Review round four: the picture put aside is kept by its sampler's name, and a rename did not take it along: One,
     * a new name for the node, and Two gave back an empty second picture. A deleted sampler left its own behind for the
     * next node of that name.
     */
    @Test
    fun thePicturePutAsideFollowsItsSampler() {
        val two = CanvasState(snapRefWorkflow()).addReference("character", "", NODE_TYPES)
        val one = two.setParam(two.second()!!, "uri", "/b.png").removeReference("character", SnapRef.SECOND, NODE_TYPES)
        assertEquals(mapOf("character" to "/b.png"), one.setAside)
        val back = one.renameNode("character", "hero").addReference("hero", "", NODE_TYPES)
        val second = back.workflow.graph.byId.getValue("hero").inputs[SnapRef.SECOND]!!.node
        assertEquals("/b.png", back.workflow.graph.byId.getValue(second).params["uri"])
        assertTrue("a deleted sampler takes its picture with it", one.removeNode("character").setAside.isEmpty())
    }

    private fun CanvasState.node() = workflow.graph.byId.getValue("character")

    /** ⭐ Each picture has its own crop: a new picture forgets its own and leaves the other's. */
    @Test
    fun eachPictureKeepsItsOwnCrop() {
        val a = CropRect(0.1f, 0.2f, 0.5f, 0.5f)
        val b = CropRect(0.4f, 0f, 0.6f, 0.6f)
        var s = CanvasState(snapRefWorkflow()).addReference("character", "/b.png", NODE_TYPES)
        s = s.setParams("character", a.asPortParams("reference")).setParams("character", b.asPortParams(SnapRef.SECOND))
        assertEquals(a to b, refCropRectOf(s.node()) to portCropRectOf(s.node(), SnapRef.SECOND))
        val again = s.removeReference("character", SnapRef.SECOND, NODE_TYPES).addReference("character", "", NODE_TYPES)
        assertEquals("One and back to Two", b, portCropRectOf(again.node(), SnapRef.SECOND))
        val newSecond = s.setParam(s.second()!!, "uri", "/c.png").node()
        assertEquals(a to CropRect.WHOLE, refCropRectOf(newSecond) to portCropRectOf(newSecond, SnapRef.SECOND))
        val newFirst = s.setParam("image", "uri", "/d.png").node()
        assertEquals(CropRect.WHOLE to b, refCropRectOf(newFirst) to portCropRectOf(newFirst, SnapRef.SECOND))
    }

    /** ⭐ What the engine is sent of the second picture is its own crop, never the first's (the phone run: `docs/SNAPREF.md` §7). */
    @Test
    fun theSecondCropIsWhatIsSent() {
        val pic = android.graphics.Bitmap.createBitmap(80, 40, android.graphics.Bitmap.Config.ARGB_8888)
        for (x in 0 until 80) for (y in 0 until 40) pic.setPixel(x, y, if (x < 40) android.graphics.Color.RED else android.graphics.Color.BLUE)
        val p = CropRect(0f, 0f, 0.5f, 1f).asPortParams("reference") + CropRect(0.5f, 0f, 0.5f, 1f).asPortParams(SnapRef.SECOND)
        val sent = SnapRef.PORTS.map { SdSampler.referenceRegion(pic, p, it) }
        assertEquals(listOf(40 to 40, 40 to 40), sent.map { it.width to it.height })
        assertEquals(listOf(android.graphics.Color.RED, android.graphics.Color.BLUE), sent.map { it.getPixel(20, 20) })
    }

    @Test
    fun bothPicturesShowAfterOneAndTwoAndInASavedFlow() {
        val vm = HarnessViewModel(app)
        vm.openRecipe(RECIPES.first { it.id == SNAPREF })
        vm.editCanvas { it.setParam("image", "uri", picture(android.graphics.Color.RED)) }
        vm.editCanvas { it.addReference("character", "", NODE_TYPES) }
        val second = vm.canvas.second()!!
        vm.editCanvas { it.setParam(second, "uri", picture(android.graphics.Color.BLUE)) }
        until("both pictures") { vm.canvas.previews.keys.containsAll(listOf("image", second)) }
        vm.editCanvas { it.removeReference("character", SnapRef.SECOND, NODE_TYPES) }
        vm.editCanvas { it.addReference("character", "", NODE_TYPES) }
        until("the second again") { vm.canvas.previews[vm.canvas.second()!!]?.let { vm.imageFor(it.first) } != null }

        vm.editCanvas { it.setParams("character", CropRect(0.25f, 0f, 0.5f, 0.5f).asPortParams(SnapRef.SECOND)) }
        vm.saveWorkflowAs("two of them")
        val later = HarnessViewModel(app)
        until("the saved flow") { later.openSaved("two of them"); later.canvas.workflow.graph.byId["character"]?.inputs?.get(SnapRef.SECOND) != null }
        until("its pictures") { later.canvas.previews.keys.containsAll(listOf("image", second)) }
        assertEquals("its crop is saved", CropRect(0.25f, 0f, 0.5f, 0.5f), portCropRectOf(later.canvas.node(), SnapRef.SECOND))
        assertTrue(listOf("image", second).all { later.imageFor(later.canvas.previews.getValue(it).first) != null })
    }
}
