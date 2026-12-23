package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.music.MusicModel
import java.io.File
import java.io.RandomAccessFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit V2-1: YuE2 3B and YuE2 covers share a folder; deleting the first took the second's 1.0 GB. */
@RunWith(RobolectricTestRunner::class)
class YueDeleteTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val dir get() = MusicModel.YUE_FILES.dir(ctx)

    @After
    fun clean() { dir.deleteRecursively() }

    @Test
    fun deletingYueLeavesTheCovers() {
        dir.mkdirs()
        // ⚠ Small stand-ins: a file set to its real length is not sparse on Windows.
        for ((p, _) in MusicModel.YUE_FILES.files + MusicModel.COVER_FILES.files) {
            RandomAccessFile(File(dir, p), "rw").use { it.setLength(10) }
        }
        val half = File(dir, MusicModel.YUE_LM + ".mt").apply { writeText("x") }
        assertEquals("the card counts YuE2's own two files", 20L, MusicModel.yueOnDisk(ctx))
        MusicModel.deleteYue(ctx)
        assertEquals(0L, MusicModel.yueOnDisk(ctx))
        assertFalse("a part-download of it goes too", half.exists())
        assertEquals("the covers' files stay", 20L, MusicModel.coverOnDisk(ctx))
        MusicModel.deleteCover(ctx)
        MusicModel.deleteYue(ctx)
        assertFalse("and the empty folder goes with the last of them", dir.exists())
        assertTrue(dir.parentFile!!.isDirectory)
    }
}
