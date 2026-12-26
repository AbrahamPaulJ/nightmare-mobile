package com.abrah.nightmare.music

import android.content.Context
import android.os.Looper
import java.util.concurrent.atomic.AtomicReference
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.Graph
import com.abrah.nightmare.HarnessOps
import com.abrah.nightmare.Node
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ Review error-paths-2: a Music Run starts no backend. It launched an upscale-only server it never called, which
 * fetched the QNN runtime first, so offline a song was refused for a download it did not need.
 */
@RunWith(RobolectricTestRunner::class)
class MusicNeedsNoServerTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ops = HarnessOps(ctx, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} })

    @After
    fun stop() {
        scope.cancel()
        BackendProcess.lastRefusal = null
    }

    private fun until(ok: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (ok()) return
            Thread.sleep(10)
        }
    }

    @Test
    fun theMusicFlowRunsWithNoBackend() {
        val graph = com.abrah.nightmare.canvas.musicWorkflow().graph
        // ⚠ [HarnessOps.ensureBackend]'s first line clears the last refusal: that is where a launch begins.
        BackendProcess.lastRefusal = "not reached"
        val ready = AtomicReference<Boolean?>(null)
        scope.launch { ready.set(ops.ensureBackendFor(graph)) }
        until { ready.get() != null || BackendProcess.lastRefusal != "not reached" }
        assertEquals("no backend launch was begun", "not reached", BackendProcess.lastRefusal)
        assertEquals("Run goes ahead", true, ready.get())
        assertFalse(BackendProcess.isRunning)
    }

    @Test
    fun onlyASongAndWhatItNeedsSkipTheServer() {
        assertTrue(ops.needsNoServer(com.abrah.nightmare.canvas.musicWorkflow().graph))
        assertFalse(
            "a graph with no song keeps the upscale-only server",
            ops.needsNoServer(Graph(listOf(Node("p", "core.prompt", mapOf("prompt" to "a fox"))))),
        )
        val withMore = Graph(com.abrah.nightmare.canvas.musicWorkflow().graph.nodes + Node("img", "core.image"))
        assertFalse("any other node keeps it too", ops.needsNoServer(withMore))
    }

    /** ⭐ BiRefNet runs in the app: Remove background works offline, unless its Output enlarges too. */
    @Test
    fun removeBackgroundNeedsNoServerEither() {
        val cut = com.abrah.nightmare.canvas.removeBgWorkflow(rmbg = false).graph
        assertTrue(ops.needsNoServer(cut))
        val enlarged = Graph(cut.nodes.map { if (it.id == "output") it.copy(params = it.params + ("auto_upscale" to "true")) else it })
        assertFalse("the engine enlarges", ops.needsNoServer(enlarged))
        assertFalse("RMBG 3.0 is a model of the engine", ops.needsNoServer(com.abrah.nightmare.canvas.removeBgWorkflow(rmbg = true).graph))
    }
}
