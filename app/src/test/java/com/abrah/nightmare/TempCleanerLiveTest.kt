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
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun aRunsCacheFoldersAreSparedWhileItRunsAndCleanedAfter() {
        val live = listOf("music", "flash-tmp", "videos_in", "hexanima", "hexanima-moss", "rmbg_matte", "video", "api")
            .map { File(ctx.cacheDir, it).apply { mkdirs(); resolve("x").writeText("x") } }
        val other = File(ctx.cacheDir, "old-scratch").apply { mkdirs() }
        val busy = TempCleaner.targets(ctx, busy = true)
        for (d in live) assertFalse("${d.name} is in use", d in busy)
        assertTrue(other in busy)
        val idle = TempCleaner.targets(ctx, busy = false)
        for (d in live) assertTrue("${d.name} is cleaned when nothing runs", d in idle)
    }
}
