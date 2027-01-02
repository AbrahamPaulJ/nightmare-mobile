package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.music.SongHold
import java.io.IOException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ Closing the app ends the canvas's whole run, whatever it is doing at that second (2026-12-26). Only the node under way failed, and
 * the run went on: a song for minutes in a closed app, then the "failed" sound and an English reason. The real [Executor], with
 * nodes that stand in for the engines.
 */
@RunWith(RobolectricTestRunner::class)
class AppClosedRunTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    @Volatile private var waiting = false
    private val songs = java.util.concurrent.atomic.AtomicInteger()

    private abstract class Maker(override val name: String) : NodeType {
        override val version = "1"
        override val category = "test"
        override val inputs = emptyList<Port>()
        override val outputs = listOf(Port("prompt", "PROMPT"))
        override val cacheable = false
        override fun contextKey(node: Node): ContextKey? = null
    }

    /** A picture whose engine is stopped under it: its read fails with the engine's error, not with a cancel. */
    private val picture = object : Maker("test.picture") {
        override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value {
            waiting = true
            try { awaitCancellation() } catch (e: kotlinx.coroutines.CancellationException) { throw IOException("unexpected end of stream") }
        }
    }

    private val song = object : Maker("test.song") {
        override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value = SongHold.during(app) {
            songs.incrementAndGet()
            if (node.params["long"] == "true") { waiting = true; awaitCancellation() }
            Value.Prompt("la", "")
        }
    }

    @org.junit.Before fun fresh() {
        BackendIdle.resetForTest(); BackendKeepAliveService.resetForTest(); SongHold.resetForTest(); RunWakeLock.resetForTest()
        RunLock.release(BackendIdle.CANVAS)
    }

    @org.junit.After fun stop() { vm.viewModelScope.cancel(); fresh() }

    private fun until(what: String, done: () -> Boolean) {
        repeat(800) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(5)
        }
        throw AssertionError("never: $what")
    }

    private fun closedDuring(label: String, vararg nodes: Node) {
        val types = NODE_TYPES + mapOf(picture.name to picture, song.name to song)
        assertNull(vm.run(label) { Executor(types = types).run(Graph(nodes.toList())) })
        until("the run is under way") { waiting }
        BackendIdle.exited("removed from recents")
        until("the run is over") { !vm.busy }
        assertEquals("it ended as a Cancel ends it, in the person's language", app.getString(R.string.run_cancelled), vm.runError)
        assertFalse("nothing holds the app up", BackendKeepAliveService.SONG in BackendKeepAliveService.holdsForTest())
    }

    @Test
    fun noSongFollowsAPictureInAClosedApp() {
        closedDuring("canvas", Node("a", picture.name), Node("b", song.name))
        assertEquals(0, songs.get())
    }

    /** No song is being made at that second, and one was: its hold is still there, and nothing is loaded. */
    @Test
    fun noSecondSongAfterTheAppWasClosedBetweenTwo() {
        closedDuring("batch", Node("a", song.name), Node("b", picture.name), Node("c", song.name))
        assertEquals(1, songs.get())
    }

    @Test
    fun aSongAndTheOneBehindItEndTogether() {
        closedDuring("canvas", Node("a", song.name, mapOf("long" to "true")), Node("b", song.name))
        assertEquals(1, songs.get())
    }

    /** ⚠ Closed while the run is still taking the engine: it ends before its first line, and nothing stays taken. */
    @Test
    fun aRunClosedBeforeItsFirstLineEndsWhole() {
        val hop = java.util.concurrent.LinkedBlockingQueue<Runnable>()
        vm.startsOn = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { hop += block }
        }
        var ran = false
        assertNull(vm.run("canvas") { ran = true })
        val job = vm.runJobNow()!!
        BackendIdle.exited("removed from recents")
        until("the run was told") { job.isCancelled }
        assertEquals("the control: it waits in its first hop", 1, hop.size)
        hop.take().run()
        until("the run is over") { !vm.busy }
        assertFalse("its own work never began", ran)
        assertNull("the engine is free", RunLock.heldBy)
        assertEquals(app.getString(R.string.run_cancelled), vm.runError)
    }

    private fun started() {
        waiting = false
        assertNull(vm.run("canvas") { waiting = true; awaitCancellation() })
        until("the new run is under way") { waiting }
    }

    /** Whether the run is still going once everything asked of [BackendIdle] so far is done. */
    private fun goesOn(): Boolean {
        val done = java.util.concurrent.CountDownLatch(1)
        BackendIdle.onItsThreadForTest { done.countDown() }
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS))
        repeat(40) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        return vm.busy
    }

    /** ⚠ A swipe asks twice, and the engine takes seconds to go: the request still waiting met the next run. */
    @Test
    fun aRunStartedAfterTheAppIsBackIsNotEndedByTheOldClose() {
        val stop = java.util.concurrent.CountDownLatch(1)
        BackendIdle.onItsThreadForTest { stop.await() }
        BackendIdle.exited("removed from recents")
        BackendIdle.exited("the app was closed")
        BackendIdle.visible()
        started()
        stop.countDown()
        assertTrue(goesOn())
    }

    /** ⚠ And a second real close still counts, while the first one's stop is under way. */
    @Test
    fun aSecondCloseEndsTheNewRun() {
        val stop = java.util.concurrent.CountDownLatch(1)
        BackendIdle.onItsThreadForTest { stop.await() }
        BackendIdle.exited("removed from recents")
        BackendIdle.visible()
        started()
        BackendIdle.exited("removed from recents")
        stop.countDown()
        until("the run is over") { !vm.busy }
    }

    private fun cards(vararg idAndActivities: Pair<Int, Int>) =
        shadowOf(app.getSystemService(android.app.ActivityManager::class.java)).setAppTasks(idAndActivities.map { (id, n) ->
            org.robolectric.shadows.ShadowAppTask.newInstance().also { t ->
                shadowOf(t).setTaskInfo(android.app.ActivityManager.RecentTaskInfo().apply { taskId = id; numActivities = n })
            }
        })

    /** ⚠ A picture shared to the app opens a second card of it, over the same run. */
    @Test
    fun aSecondCardSwipedAwayLeavesTheRunOfTheFirst() {
        started()
        val service = org.robolectric.Robolectric.buildService(BackendKeepAliveService::class.java).get()
        // The card that goes is out of the list on a swipe, and still in it when its activity ends.
        cards(1 to 1)
        service.onTaskRemoved(null)
        cards(1 to 1, 2 to 1)
        BackendIdle.closed(app, "the app was closed", task = 2)
        assertTrue(goesOn())
        // The last one, with an empty card left in recents, is the app closed.
        cards(1 to 1, 3 to 0)
        BackendIdle.closed(app, "the app was closed", task = 1)
        until("the run is over") { !vm.busy }
    }

    /** ⚠ A health check or an enlargement takes the same latch and is not the canvas's run. */
    @Test
    fun otherWorkIsNotCancelled() {
        for (label in listOf("health", "upscale")) {
            waiting = false
            assertNull(vm.run(label) { waiting = true; awaitCancellation() })
            until("$label is under way") { waiting }
            BackendIdle.exited("removed from recents")
            repeat(40) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
            assertTrue(label, vm.busy)
            vm.cancelRun()
            until("$label ended") { !vm.busy }
        }
    }
}
