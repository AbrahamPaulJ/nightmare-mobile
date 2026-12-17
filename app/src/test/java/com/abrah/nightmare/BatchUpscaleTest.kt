package com.abrah.nightmare

import com.abrah.nightmare.BatchUpscale.Item
import com.abrah.nightmare.BatchUpscale.Skip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ GitHub #195: the loop that upscales a selection. Plain JVM, no phone: the per-picture work is a lambda. */
class BatchUpscaleTest {

    private fun pic(id: String, w: Int = 1024, h: Int = 1024) = Item(id, w, h, isClip = false)

    @Test
    fun everyPictureRunsInOrderAndProgressCountsRealWork() = runBlocking {
        val ran = mutableListOf<String>()
        val progress = mutableListOf<Pair<Int, Int>>()
        val t = BatchUpscale.run(listOf(pic("a"), pic("b"), pic("c")), 4, onStart = { n, of -> progress += n to of }) { ran += it.id; null }
        assertEquals(listOf("a", "b", "c"), ran)
        assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), progress)
        assertEquals(3, t.done)
        assertTrue(t.clean)
    }

    /** ⚠ A clip or a picture too big for the scale is skipped BEFORE any model work, and "n of m" leaves it out. */
    @Test
    fun clipsAndTooBigPicturesAreSkippedAndCounted() = runBlocking {
        val ran = mutableListOf<String>()
        val progress = mutableListOf<Pair<Int, Int>>()
        val items = listOf(
            pic("ok1"), Item("clip", 512, 512, isClip = true), pic("huge", 2048, 1024),
            // 1024 x 4 = 4096 is exactly the cap: it runs. 1025 x 4 is over it.
            pic("edge", 1024, 512), pic("over", 1025, 64), pic("ok2"),
        )
        val t = BatchUpscale.run(items, 4, onStart = { n, of -> progress += n to of }) { ran += it.id; null }
        assertEquals(listOf("ok1", "edge", "ok2"), ran)
        assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), progress)
        assertEquals(3, t.done)
        assertEquals(3, t.skipped)
        assertEquals(0, t.failed)
        assertEquals(Skip.CLIP, BatchUpscale.skipReason(items[1], 2))
        assertEquals(Skip.TOO_BIG, BatchUpscale.skipReason(items[2], 4))
        assertNull(BatchUpscale.skipReason(items[2], 2))
    }

    /** ⚠ One failure never stops the batch (the reporter's idle gaps are the whole problem), and the first reason is kept. */
    @Test
    fun aFailureIsCountedAndTheBatchGoesOn() = runBlocking {
        val ran = mutableListOf<String>()
        val t = BatchUpscale.run(listOf(pic("a"), pic("b"), pic("c"), pic("d")), 2) {
            ran += it.id
            when (it.id) { "b" -> "no picture"; "c" -> "backend gone"; else -> null }
        }
        assertEquals(listOf("a", "b", "c", "d"), ran)
        assertEquals(2, t.done)
        assertEquals(2, t.failed)
        assertEquals("no picture", t.firstFailure)
        assertTrue(!t.clean)
    }

    /** ⭐ Cancel: the third picture never starts, and the tally still says 2 done so the toast can. */
    @Test
    fun cancellingStopsBeforeTheNextPictureAndKeepsTheCounts() = runBlocking {
        val ran = mutableListOf<String>()
        val tally = BatchUpscale.Tally(5)
        lateinit var job: Job
        job = launch {
            try {
                BatchUpscale.run((1..5).map { pic("p$it") }, 2, tally) {
                    ran += it.id
                    if (it.id == "p2") job.cancel()
                    null
                }
            } catch (e: CancellationException) {
                // the view model toasts "stopped after n" here, from the tally
                assertEquals(2, tally.done)
                throw e
            }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(listOf("p1", "p2"), ran)
        assertEquals(2, tally.done)
    }

    @Test
    fun anEmptySelectionDoesNothing() = runBlocking {
        val t = BatchUpscale.run(emptyList(), 4) { error("never") }
        assertEquals(0, t.done + t.failed + t.skipped)
        assertTrue(t.clean)
    }
}
