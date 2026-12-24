package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Audit V2-2: Draw's Done on a node whose name holds a `/` saves the drawing; it closed the app. */
@RunWith(RobolectricTestRunner::class)
class DrawingSaveTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    @Test
    fun aNodeNamedWithASlashKeepsItsDrawing() {
        vm.openRecipe(RECIPES.first { it.id == "img2img" })
        val image = vm.canvas.workflow.graph.nodes.single { it.type == LoadImageNode.name }.id
        // ⚠ In the graph itself: a rename refuses a "/" now ([badNodeId]), and the save must hold for one that got in anyway.
        fun named(id: String) = if (id == image) "face/ref" else id
        vm.editCanvas { s ->
            val w = s.workflow
            s.copy(workflow = w.copy(
                graph = Graph(w.graph.nodes.map { n ->
                    n.copy(id = named(n.id), inputs = n.inputs.mapValues { (_, from) -> from.copy(node = named(from.node)) })
                }),
                positions = w.positions.mapKeys { named(it.key) },
            ))
        }
        assertTrue(vm.canvas.workflow.graph.byId["face/ref"] != null)

        vm.saveDrawing("face/ref", Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        fun drawing() = vm.canvas.workflow.graph.byId["face/ref"]!!.params[LoadImageNode.DRAWING].orEmpty()
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (drawing().isNotEmpty()) return@repeat
            Thread.sleep(10)
        }
        val f = File(drawing())
        assertTrue("the drawing is a file that reads", f.isFile && f.length() > 0)
        assertEquals("…directly in the drawings folder", File(app.filesDir, "drawings"), f.parentFile)
    }

    /**
     * ⭐ Audit A09-4: Clear drawing pressed while an autosave is still encoding ends with NO drawing. The slow save
     * landed last and put the drawing back; its file is not left behind either.
     */
    @Test
    fun aClearAfterASlowSaveStaysCleared() {
        vm.openRecipe(RECIPES.first { it.id == "img2img" })
        val image = vm.canvas.workflow.graph.nodes.single { it.type == LoadImageNode.name }.id
        fun drawing() = vm.canvas.workflow.graph.byId[image]!!.params[LoadImageNode.DRAWING].orEmpty()
        val gate = java.util.concurrent.CountDownLatch(1)
        val written = java.util.concurrent.CopyOnWriteArrayList<File>()
        val done = java.util.concurrent.CountDownLatch(1)
        vm.drawingEncoder = { f, _ ->
            gate.await(10, TimeUnit.SECONDS)
            f.parentFile?.mkdirs(); f.writeText("png"); written += f
            done.countDown()
        }
        vm.saveDrawing(image, Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        vm.saveDrawing(image, null)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("", drawing())
        gate.countDown()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        repeat(40) { shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS); Thread.sleep(10) }
        assertEquals("the older save came back", "", drawing())
        assertTrue("its file was left behind", written.none { it.exists() })
    }
}
