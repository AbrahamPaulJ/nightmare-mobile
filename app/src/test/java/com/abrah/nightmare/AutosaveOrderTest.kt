package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.SaveOrder
import com.abrah.nightmare.canvas.WorkflowStore
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** ⭐ The last change is what the closed app comes back with: a slow autosave that ended after a newer one put the older canvas back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AutosaveOrderTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** The first save is held at its last step, as a slow disk does. A change follows, the app is left ([HarnessViewModel.flushAutosave]), and the first save goes on. */
    private fun onDisk(held: Boolean): String {
        java.io.File(app.filesDir, "workflows").deleteRecursively()
        val vm = HarnessViewModel(app)
        try {
            val field = HarnessViewModel::class.java.getDeclaredField("store\$delegate").apply { isAccessible = true }
            val store = (field.get(vm) as Lazy<*>).value as WorkflowStore
            val real = store.replace
            val there = CountDownLatch(1)
            val go = CountDownLatch(if (held) 1 else 0)
            val over = CountDownLatch(1)
            val first = AtomicBoolean(true)
            store.replace = { from, to ->
                // ⚠ The autosave alone: a flow kept under a name is written on the main thread, and held here it would hold the test.
                if (to.name == "current.json" && first.getAndSet(false)) { there.countDown(); go.await(); real(from, to); over.countDown() } else real(from, to)
            }
            vm.openRecipe(RECIPES.first { it.id == "img2img" })
            val prompt = vm.canvas.workflow.graph.nodes.first { it.type == "core.prompt" }.id
            assertTrue("the first save is on its way", there.await(20, TimeUnit.SECONDS))
            vm.editCanvas { it.setParams(prompt, mapOf("prompt" to "the last change")) }
            // ⚠ Let go once the newer save is through, or after a second: in order, the newer one waits for this one.
            val left = CountDownLatch(1)
            val release = thread { left.await(1, TimeUnit.SECONDS); go.countDown() }
            vm.flushAutosave()
            left.countDown()
            release.join()
            assertTrue("the first save ended", over.await(20, TimeUnit.SECONDS))
            return store.file("current").readText()
        } finally { vm.viewModelScope.cancel() }
    }

    @Test
    fun aSlowSaveDoesNotPutTheOlderCanvasBack() {
        assertTrue("the control: nothing is slow", "the last change" in onDisk(held = false))
        assertTrue("the last change", "the last change" in onDisk(held = true))
    }

    @Test
    fun anOlderSaveIsLeftOutOnlyAfterANewerOneLanded() {
        val order = SaveOrder()
        val disk = mutableListOf<String>()
        val (a, b, c) = List(3) { order.ticket() }
        runCatching { order.write(b) { error("the disk is full") } }
        order.write(a) { disk += "a" }
        order.write(c) { disk += "c" }
        order.write(b) { disk += "b" }
        assertEquals("an older one is better than none, and never over a newer", listOf("a", "c"), disk)
    }
}
