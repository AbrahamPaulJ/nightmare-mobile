package com.abrah.nightmare.npu

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.sparseFile
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit A12-1: a half-downloaded video graph (`<name>_v79.bin.mt`, full size from its first byte) is not installed. */
@RunWith(RobolectricTestRunner::class)
class NpuFilesPartTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val dir get() = NpuFiles.ctxDir(ctx)

    @After fun clean() { dir.listFiles()?.forEach { it.delete() } }

    @Test
    fun aDownloadInProgressIsNotTheGraph() {
        val bytes = 1_402_277_416L   // the published size of clipg
        sparseFile(File(dir, "clipg_v79.bin.mt"), bytes)
        File(dir, "clipg_v79.bin.mt.ranges").writeText("0-1048576")
        assertFalse(NpuFiles.isReady(ctx, "clipg"))
        assertTrue("clipg" in VideoInstaller.missing(ctx))
    }

    @Test
    fun theGraphWinsOverANewerDownloadOfIt() {
        val bin = File(dir, "clipg_v79.bin").apply { writeText("graph"); setLastModified(1_000_000L) }
        File(dir, "clipg_v79.bin.mt").apply { writeText("part of the next one"); setLastModified(2_000_000L) }
        assertEquals(bin, NpuFiles.contextFile(ctx, "clipg"))
        // A rebuilt graph for another chip still matches by its prefix.
        val v75 = File(dir, "clipg_v75.bin").apply { writeText("graph"); setLastModified(3_000_000L) }
        assertEquals(v75, NpuFiles.contextFile(ctx, "clipg"))
    }
}
