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
        vm.editCanvas { s -> s.renameNode(image, "face/ref") }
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
}
