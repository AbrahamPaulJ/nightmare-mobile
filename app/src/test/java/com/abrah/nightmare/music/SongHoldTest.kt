package com.abrah.nightmare.music

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.BackendIdle
import com.abrah.nightmare.BackendKeepAliveService
import com.abrah.nightmare.R
import com.abrah.nightmare.RunLock
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ A song holds the background service from before its engine starts until it is over, whichever way it ends, and closing the app ends
 * it (2026-12-26: it held nothing, so Android could stop it while the person was in another app).
 */
@RunWith(RobolectricTestRunner::class)
class SongHoldTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val held get() = BackendKeepAliveService.SONG in BackendKeepAliveService.holdsForTest()

    @Before
    fun fresh() { BackendIdle.resetForTest(); BackendKeepAliveService.resetForTest(); SongHold.resetForTest(); RunLock.release(BackendIdle.CANVAS); RunLock.release("api") }

    @After
    fun stop() { scope.cancel(); fresh() }

    /** A song under way in a run, as the canvas makes one: its engine is waited for. */
    private fun song(started: CompletableDeferred<Boolean>, end: suspend () -> Unit) = scope.async {
        BackendIdle.begin()
        try { SongHold.during(app) { started.complete(held); end() } } finally { BackendIdle.end() }
    }

    private fun outcome(j: kotlinx.coroutines.Deferred<Unit>): Throwable? = runBlocking { withTimeout(5_000) { runCatching { j.await() }.exceptionOrNull() } }

    @Test
    fun aSongThatIsDoneFailedOrCancelledGivesItsHoldBack() {
        for (how in listOf("done", "failed", "cancelled")) {
            val started = CompletableDeferred<Boolean>()
            val go = CompletableDeferred<Unit>()
            val j = song(started) { go.await(); if (how == "failed") throw IllegalStateException("the music engine stopped (exit 137)") }
            assertTrue("$how: held as it starts", runBlocking { withTimeout(5_000) { started.await() } })
            if (how == "cancelled") j.cancel() else go.complete(Unit)
            val end = outcome(j)
            if (how == "cancelled") assertTrue("$end", end is CancellationException)
            else assertEquals(how, if (how == "failed") "the music engine stopped (exit 137)" else null, end?.message)
            assertFalse("$how: given back", held)
        }
    }

    /** ⚠ Android refuses a new hold from the background, so the second song of a batch could not take one. */
    @Test
    fun aBatchKeepsItsHoldBetweenSongsUntilTheRunEnds() = runBlocking {
        BackendIdle.begin()
        SongHold.during(app) { assertTrue(held) }
        assertTrue("between two songs", held)
        SongHold.during(app) { assertTrue(held) }
        BackendIdle.end()
        assertFalse("the run is over", held)
        SongHold.during(app) { assertTrue("a song outside a run", held) }
        assertFalse(held)
    }

    /** ⭐ Each song asks again, with a line of its own: a hold Android refused in the background is granted once the person is back. */
    @Test
    fun everySongAsksForItsHoldAndSaysWhatItIs() = runBlocking {
        val starts = org.robolectric.Shadows.shadowOf(app)
        BackendIdle.begin()
        while (starts.nextStartedService != null) Unit // the run's own hold ([com.abrah.nightmare.RunHold])
        repeat(2) { n ->
            SongHold.during(app) {}
            assertEquals("song ${n + 1}", app.getString(R.string.notification_making_song), starts.nextStartedService?.getStringExtra("text"))
        }
        BackendIdle.end()
        assertFalse(held)
    }

    /** A song no canvas run holds, a headless op's. The canvas's own: [com.abrah.nightmare.AppClosedRunTest]. */
    @Test
    fun closingTheAppEndsTheSong() {
        val started = CompletableDeferred<Boolean>()
        val j = song(started) { awaitCancellation() }
        runBlocking { withTimeout(5_000) { started.await() } }
        BackendIdle.exited("removed from recents")
        assertTrue("ended as a Cancel ends it", outcome(j) is CancellationException)
        assertFalse("and nothing holds the app up", held)
        assertFalse(SongHold.making)
    }

    /** ⚠ As a render of theirs: an API client's song was never the app's to end. */
    @Test
    fun closingTheAppLeavesAnApiClientsSongAlone() {
        RunLock.tryAcquire("api")
        val started = CompletableDeferred<Boolean>()
        val go = CompletableDeferred<Unit>()
        val j = song(started) { go.await() }
        runBlocking { withTimeout(5_000) { started.await() } }
        BackendIdle.exited("removed from recents")
        Thread.sleep(200)
        assertTrue("still being made, still held", SongHold.making && held && j.isActive)
        go.complete(Unit)
        assertEquals(null, outcome(j))
        assertFalse(held)
    }

    /** ⚠ Every engine starts in [MusicNode.runEngine], under [MusicNode.render], the one way in: a real call takes the hold and gives it back. */
    @Test
    fun aSongIsMadeInsideItsHold() {
        val src = File("src/main/java/com/abrah/nightmare/music/MusicNode.kt").readText().replace("\r\n", "\n")
        // ⭐ The hold is around every launch, so a song that takes the next route ([MusicNode.routed]) is never without one.
        assertTrue("render holds", Regex("""making \{\n\s+SongHold\.during\(context\) \{\n\s+routed\(\{ e ->""").containsMatchIn(src))
        assertEquals("one call from inside it, and the song's own second try", 2, Regex("""(?<!fun )renderSong\(context""").findAll(src).count())
        assertEquals("one place starts an engine", 1, Regex("ProcessBuilder\\(").findAll(src).count())
        for (f in listOf("renderSong", "renderYue", "renderFlash", "transcribe", "runEngine")) assertTrue("$f has no other way in", "private suspend fun $f(" in src)
    }
}
