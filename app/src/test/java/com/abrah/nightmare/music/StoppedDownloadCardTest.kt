package com.abrah.nightmare.music

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DescribeModel
import com.abrah.nightmare.ImageCaption
import com.abrah.nightmare.ImageTagger
import com.abrah.nightmare.ModelFiles
import com.abrah.nightmare.vlm.VisionDescriber
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ downloads-5: a Music or Describe card whose download was stopped (a `.part` or `.mt`, or some of its files) shows
 * "Incomplete" with Repair and Delete, as a half-present catalogue model does; with nothing there it stays "Not
 * installed", and with every file whole it is installed. Delete takes the leftover bytes with it.
 * ⚠ The real cards' files are gigabytes, so "all files" is checked on a small set of the same class ([ModelFiles]);
 * each real card is checked with nothing, only a `.part`, and some files (short ones under their final names).
 */
@RunWith(RobolectricTestRunner::class)
class StoppedDownloadCardTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val small = ModelFiles("cardtest", "http://127.0.0.1:1/", listOf("a.bin" to 64L, "b.bin" to 32L))
    private val m = MusicModel

    @After fun down() {
        listOf(small, m.FILES, m.XL_FILES, m.FLASH_FILES, m.YUE_FILES, m.COVER_FILES, ImageCaption.FILES, ImageTagger.FILES, VisionDescriber.FILES)
            .forEach { it.dir(ctx).deleteRecursively() }
    }

    private fun write(f: File, n: Int) {
        f.parentFile!!.mkdirs()
        f.writeBytes(ByteArray(n))
    }

    private fun part(files: ModelFiles, i: Int = 0) = File(files.file(ctx, files.files[i].first).path + ".part")

    @Test fun theStateFunctionOverItsFourCases() {
        assertFalse("nothing there", small.partial(ctx))
        write(part(small), 10)
        assertTrue("only a .part", small.partial(ctx))
        assertEquals(10L, small.leftBytes(ctx))
        part(small).delete()
        write(small.file(ctx, "a.bin"), 64)
        assertTrue("some files", small.partial(ctx))
        write(small.file(ctx, "b.bin"), 32)
        assertTrue(small.isInstalled(ctx))
        assertFalse("all files: installed, not incomplete", small.partial(ctx))
        assertFalse(ModelFiles.incomplete(installed = true, leftBytes = 96L))
        assertFalse(ModelFiles.incomplete(installed = false, leftBytes = 0L))
        assertTrue(ModelFiles.incomplete(installed = false, leftBytes = 1L))
    }

    /** A parallel download's `.mt` counts by what its `.mt.ranges` says was written. */
    @Test fun aParallelPartCounts() {
        val f = small.file(ctx, "a.bin")
        write(File(f.path + ".mt"), 64)
        File(f.path + ".mt.ranges").writeText("8 0 0 0")
        assertTrue(small.partial(ctx))
        assertEquals(8L, small.leftBytes(ctx))
    }

    /** Each card's own files, by the function its row reads. */
    private fun cards(): List<Pair<ModelFiles, () -> Boolean>> = listOf(
        m.FILES to { m.FILES.partial(ctx) },
        m.XL_FILES to { m.isXlPartial(ctx) },
        m.FLASH_FILES to { m.FLASH_FILES.partial(ctx) },
        m.YUE_FILES to { m.YUE_FILES.partial(ctx) },
        m.COVER_FILES to { m.COVER_FILES.partial(ctx) },
    ) + listOf<Pair<ModelFiles, DescribeModel>>(
        ImageCaption.FILES to ImageCaption, ImageTagger.FILES to ImageTagger, VisionDescriber.FILES to VisionDescriber,
    ).map { (files, d) -> files to { ModelFiles.incomplete(d.isInstalled(ctx), d.leftBytes(ctx)) } }

    @Test fun eachCardIsIncompleteOnlyWithAStoppedDownloadsBytes() {
        for ((files, partial) in cards()) {
            files.dir(ctx).deleteRecursively()
            assertFalse("${files.dirName}: nothing there", partial())
            write(part(files), 16)
            assertTrue("${files.dirName}: only a .part", partial())
            part(files).delete()
            write(files.file(ctx, files.files[0].first), 16)
            assertTrue("${files.dirName}: some files", partial())
            files.dir(ctx).deleteRecursively()
        }
    }

    /** ⭐ A file of YuE2's covers does not make YuE2's card incomplete: they share a folder, not a card. */
    @Test fun theCoversLeftoversAreNotYuE2s() {
        write(part(m.COVER_FILES), 16)
        assertTrue(m.COVER_FILES.partial(ctx))
        assertFalse(m.YUE_FILES.partial(ctx))
    }

    /** ⭐ Delete on an Incomplete card frees the `.part` files: every card's Delete, as its row's Delete calls it. */
    @Test fun deleteRemovesTheParts() {
        val deletes: List<Pair<ModelFiles, () -> Unit>> = listOf(
            m.FILES to { m.delete(ctx) },
            m.XL_FILES to { m.deleteXl(ctx) },
            m.FLASH_FILES to { m.deleteFlash(ctx) },
            m.YUE_FILES to { m.deleteYue(ctx) },
            m.COVER_FILES to { m.deleteCover(ctx) },
            ImageCaption.FILES to { ImageCaption.delete(ctx) },
            ImageTagger.FILES to { ImageTagger.delete(ctx) },
        )
        for ((files, delete) in deletes) {
            val parts = files.files.indices.map { part(files, it) }.onEach { write(it, 16) }
            assertTrue(files.partial(ctx))
            delete()
            parts.forEach { assertFalse("${files.dirName}: ${it.name} stays", it.exists()) }
            assertFalse("${files.dirName}: still incomplete", files.partial(ctx))
        }
    }
}
