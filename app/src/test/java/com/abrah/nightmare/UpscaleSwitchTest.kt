package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Upscale switched off on an Output while its Run goes (a tester, 1.6.501): the Run leaves it out, or ends it, and keeps the plain picture. */
@RunWith(RobolectricTestRunner::class)
class UpscaleSwitchTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val switch = UpscaleSwitch()
    private val on = mapOf(MediaOutputNode.UPSCALE to "true", MediaOutputNode.UPSCALER to "none_such")

    private fun graph() = Graph(listOf(
        Node("s", "sd15.sample"), Node("o", MediaOutputNode.name, params = on, inputs = mapOf("media" to Source("s", "image"))),
    ))

    /** ⚠ The upscaler is one nobody has, so asking for it at all fails the node. */
    @Test
    fun switchedOffWhileThePictureIsDrawnTheRunLeavesItOut() = runBlocking {
        val images = ImageStore()
        val drawn = Value.Image(images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)), 8, 8)
        fun ctx() = NodeCtx(WholeRenderHost(), images, app, onProgress = {}, upscaleSwitch = switch)
        val node = graph().byId.getValue("o")
        suspend fun ran(c: NodeCtx) = runCatching { MediaOutputNode.run(c, node, mapOf("media" to drawn)) }
        assertTrue("left on, it is asked for", "none_such" in ran(ctx()).exceptionOrNull()?.message.orEmpty())
        switch.turned("o", false)
        val c = ctx()
        assertSame("the picture as it was drawn", drawn, ran(c).getOrThrow())
        assertTrue("never served for a flow that says enlarged", c.uncacheable)
        assertFalse("kept as what it is", MediaOutputNode.autoUpscales(switch.asMade(graph()).byId.getValue("o")))
        switch.turned("o", true)
        assertTrue("on again before it came to that", "none_such" in ran(ctx()).exceptionOrNull()?.message.orEmpty())
    }

    @Test
    fun switchedOffWhileItEnlargesOnlyTheEnlargingEnds() = runBlocking {
        withTimeout(20_000) {
            val began = CompletableDeferred<Unit>()
            val never = CompletableDeferred<String>()
            var hungUp = 0
            val made = async(Dispatchers.Default) { switch.unlessOff("o", { hungUp++ }) { began.complete(Unit); never.await() } }
            began.await()
            switch.turned("another", false)
            assertFalse(made.isCompleted)
            switch.turned("o", false)
            assertNull(made.await())
            assertEquals("the engine is let go of", 1, hungUp)
            assertFalse(MediaOutputNode.autoUpscales(switch.asMade(graph()).byId.getValue("o")))
        }
    }

    /** ⚠ The engine's broken request comes back as a failure, not as a cancel. */
    @Test
    fun aRequestThatBreaksOffIsNoFailureThen() = runBlocking {
        withTimeout(20_000) {
            val began = CompletableDeferred<Unit>()
            val cut = CompletableDeferred<String>()
            val made = async(Dispatchers.Default) {
                switch.unlessOff("o", { cut.completeExceptionally(java.io.IOException("closed")) }) { began.complete(Unit); cut.await() }
            }
            began.await()
            switch.turned("o", false)
            assertNull(made.await())
        }
    }

    @Test
    fun whatFailsOrIsCancelledEndsAsItAlwaysDid() = runBlocking {
        withTimeout(20_000) {
            assertEquals("big", switch.unlessOff("o", {}) { "big" })
            assertEquals("no memory", runCatching { switch.unlessOff<String>("o", {}) { error("no memory") } }.exceptionOrNull()?.message)
            val began = CompletableDeferred<Unit>()
            var end: Throwable? = null
            val run = launch(Dispatchers.Default) {
                try { switch.unlessOff("o", {}) { began.complete(Unit); CompletableDeferred<String>().await() } } catch (e: Throwable) { end = e; throw e }
            }
            began.await()
            run.cancelAndJoin()
            assertTrue("$end", end is CancellationException)
            assertEquals("nothing was left out", graph(), switch.asMade(graph()))
        }
    }

    /** ⭐ The tap on the page reaches the Run that goes, and no other one. */
    @Test
    fun aTapReachesTheRunThatGoes() {
        val vm = HarnessViewModel(app)
        try {
            vm.openRecipe(RECIPES.first { it.id == "txt2img" })
            val out = vm.canvas.workflow.graph.nodes.first { it.type == MediaOutputNode.name }.id
            fun tap(v: Boolean) = vm.editCanvas { it.setParam(out, MediaOutputNode.UPSCALE, "$v") }
            suspend fun enlarged() = vm.ops.upscaleSwitch.unlessOff(out, {}) { "big" }
            fun until(what: String, ok: () -> Boolean) {
                repeat(400) { shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS); if (ok()) return; Thread.sleep(5) }
                throw AssertionError("never: $what")
            }
            until("free") { !vm.busy }
            tap(true); tap(false); tap(true)
            val told = mutableListOf<String?>()
            val refused = vm.run("canvas") {
                told += enlarged()
                tap(false); told += enlarged()
                tap(true); told += enlarged()
                tap(false)
            }
            assertNull(refused)
            until("run") { !vm.busy }
            assertEquals(listOf("big", null, "big"), told)
            told.clear()
            tap(true)
            vm.run("canvas") { told += enlarged() }
            until("the next Run") { !vm.busy && told.isNotEmpty() }
            assertEquals("the next Run has its own settings", listOf<String?>("big"), told)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    /** ⚠ Both flows have the same node ids: a tap in one does not reach the Run of the other. */
    @Test
    fun aTapInTheOtherFlowReachesNoRun() {
        val vm = HarnessViewModel(app)
        try {
            vm.openRecipe(RECIPES.first { it.id == "txt2img" })
            val out = vm.canvas.workflow.graph.nodes.first { it.type == MediaOutputNode.name }.id
            vm.chatDesk.canvas = vm.chatDesk.canvas.copy(workflow = vm.canvas.workflow)
            fun tap(v: Boolean) = vm.editCanvas { it.setParam(out, MediaOutputNode.UPSCALE, "$v") }
            fun until(what: String, ok: () -> Boolean) {
                repeat(400) { shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS); if (ok()) return; Thread.sleep(5) }
                throw AssertionError("never: $what")
            }
            until("free") { !vm.busy }
            tap(true); vm.on(vm.chatDesk) { tap(true) }
            val told = mutableListOf<String?>()
            assertNull(vm.run("canvas") {
                vm.on(vm.chatDesk) { tap(false) }
                told += vm.ops.upscaleSwitch.unlessOff(out, {}) { "big" }
                tap(false)
                told += vm.ops.upscaleSwitch.unlessOff(out, {}) { "big" }
            })
            until("run") { !vm.busy && told.size == 2 }
            assertEquals(listOf("big", null), told)
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
