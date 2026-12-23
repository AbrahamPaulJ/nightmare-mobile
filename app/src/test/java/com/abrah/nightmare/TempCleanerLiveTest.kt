package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit A11-3: Clean temp files during a run leaves what the run is using (a Music run's song was deleted). */
@RunWith(RobolectricTestRunner::class)
class TempCleanerLiveTest {
    /** ⚠ These tests are about "nothing runs": another class's unfinished run in this JVM is not theirs. */
    @org.junit.Before fun nothingRuns() { RunLock.heldBy?.let { RunLock.release(it) } }

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun aRunsCacheFoldersAreSparedWhileItRunsAndCleanedAfter() {
        val live = listOf("music", "flash-tmp", "videos_in", "hexanima", "hexanima-moss", "rmbg_matte", "video", "api")
            .map { File(ctx.cacheDir, it).apply { mkdirs(); resolve("x").writeText("x") } }
        val other = File(ctx.cacheDir, "aspect_i2i_src.png").apply { writeText("x") }
        val busy = TempCleaner.targets(ctx, busy = true)
        for (d in live) assertFalse("${d.name} is in use", d in busy)
        assertTrue(other in busy)
        val idle = TempCleaner.targets(ctx, busy = false)
        for (d in live + other) assertTrue("${d.name} is cleaned when nothing runs", d in idle)
    }

    /** ⭐ The rule itself: a folder a later model adds is safe without anyone remembering this list. */
    @Test
    fun aCacheFolderNobodyListedIsKeptWhileAnythingRuns() {
        val new = File(ctx.cacheDir, "a-model-of-next-year").apply { mkdirs(); resolve("x").writeText("x") }
        assertFalse(new in TempCleaner.targets(ctx, busy = true))
        TempCleaner.clean(ctx, busy = true)
        assertTrue(new.resolve("x").isFile)
        assertTrue(new in TempCleaner.targets(ctx, busy = false))
    }

    /** ⚠ An API render sets no `busy` in the view model: the cleaner asks the lock itself. */
    @Test
    fun anApiRenderCountsAsRunningWithoutBeingTold() {
        val clip = File(ctx.cacheDir, "video").apply { mkdirs() }
        assertTrue(RunLock.tryAcquire("api"))
        try {
            assertFalse(clip in TempCleaner.targets(ctx))
        } finally { RunLock.release("api") }
        assertTrue(clip in TempCleaner.targets(ctx))
    }
}
