package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.RunLogState
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowToast

/**
 * ⭐ A picture sent to another flow (Share, or Send to a flow). During a render the window closed, the picture was gone and the
 * reason stood in the Flows list alone; and a picture shared in over an open Settings landed on the canvas behind it.
 */
@RunWith(RobolectricTestRunner::class)
class SendWhileRenderingTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @Before fun quiet() = ShadowToast.reset()
    @After fun stop() = vm.viewModelScope.cancel()

    private fun offered(): HarnessViewModel.SendChoices {
        vm.offerSendImage(vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)))
        val end = System.nanoTime() + 15_000_000_000L
        while (vm.pendingSend == null) {
            assertTrue("never offered", System.nanoTime() < end)
            ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
        return vm.pendingSend!!
    }

    private val takesPicture = RECIPES.first { it.id == "img2img" }

    private fun picture() = vm.canvas.workflow.graph.nodes.firstOrNull { it.type == "core.image" }?.params?.get("uri")

    @Test
    fun duringARenderTheWindowAndItsPictureStayAndTheReasonIsSaid() {
        vm.openRecipe(takesPicture)
        vm.saveWorkflowAs("harbour")
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val before = vm.canvas.workflow.graph
        val s = offered()
        vm.runLog = RunLogState(startedAtMs = 1L)
        for (send in listOf<() -> Unit>({ vm.sendToRecipe(takesPicture) }, { vm.sendToSaved("harbour") })) {
            ShadowToast.reset()
            send()
            assertEquals("the window stays, with the same picture", s, vm.pendingSend)
            assertTrue(s.file.exists())
            assertEquals(app.getString(R.string.flow_busy_rendering), ShadowToast.getTextOfLatestToast())
            assertEquals("the flow that renders stays", before, vm.canvas.workflow.graph)
        }
        // The render ends: the same window sends the same picture.
        vm.runLog = RunLogState()
        vm.sendToRecipe(takesPicture)
        assertNull(vm.pendingSend)
        assertFalse(picture().isNullOrBlank())
    }

    @Test
    fun whereverItIsSentTheCanvasComesToTheFront() {
        vm.openRecipe(takesPicture)
        vm.saveWorkflowAs("harbour")
        val ways = mapOf<String, () -> Unit>(
            "this flow" to { vm.sendToCurrent(vm.pendingSend!!.current.first()) },
            "a starter flow" to { vm.sendToRecipe(takesPicture) },
            "a saved flow" to { vm.sendToSaved("harbour") },
        )
        for ((name, send) in ways) {
            vm.setCanvasVisible(false)
            assertTrue(vm.canvasCovered)
            assertNotNull(offered())
            send()
            assertFalse("$name: Settings is no longer in front", vm.canvasCovered)
            assertFalse(name, picture().isNullOrBlank())
        }
    }
}
