package com.abrah.nightmare.music

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ downloads-5: deleting Music XL or the YuE2 covers takes a stopped download's bytes with it (`.part`, `.mt` and
 * `.mt.ranges`), as YuE2's Delete already did. A plain delete left gigabytes in the model folder.
 */
@RunWith(RobolectricTestRunner::class)
class MusicDeleteTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @After fun down() {
        MusicModel.XL_FILES.dir(ctx).deleteRecursively()
        MusicModel.COVER_FILES.dir(ctx).deleteRecursively()
    }

    /** The final name and the three partial names beside it, a few bytes each. */
    private fun leftovers(f: File): List<File> {
        f.parentFile!!.mkdirs()
        return listOf(f, File(f.path + ".part"), File(f.path + ".mt"), File(f.path + ".mt.ranges"))
            .onEach { it.writeBytes(ByteArray(16)) }
    }

    @Test fun deletingXlTakesItsStoppedDownloadWithIt() {
        val left = leftovers(MusicModel.XL_FILES.file(ctx, MusicModel.XL_DIT))
        MusicModel.deleteXl(ctx)
        left.forEach { assertFalse("${it.name} stays", it.exists()) }
    }

    /** ⚠ The base's Delete took the whole folder, 5.3 GB of XL included, and its question never said so. */
    @Test fun deletingTheBaseLeavesXl() {
        val base = MusicModel.FILES.files.flatMap { (p, _) -> leftovers(MusicModel.FILES.file(ctx, p)) }
        val xl = MusicModel.XL_FILES.file(ctx, MusicModel.XL_DIT).apply { writeBytes(ByteArray(99)) }
        org.junit.Assert.assertEquals("what the base's Delete frees", 16L * MusicModel.FILES.files.size, MusicModel.bytesOnDisk(ctx))
        MusicModel.delete(ctx)
        base.forEach { assertFalse("${it.name} stays", it.exists()) }
        org.junit.Assert.assertTrue("XL is gone", xl.exists())
        org.junit.Assert.assertTrue("XL's card offers its own Delete", MusicModel.isXlPartial(ctx))
        MusicModel.deleteXl(ctx)
        MusicModel.delete(ctx)
        assertFalse("an empty folder stays", MusicModel.dir(ctx).exists())
    }

    @Test fun deletingTheCoversTakesTheirStoppedDownloadsWithThem() {
        val left = MusicModel.COVER_FILES.files.flatMap { (p, _) -> leftovers(MusicModel.COVER_FILES.file(ctx, p)) }
        MusicModel.deleteCover(ctx)
        left.forEach { assertFalse("${it.name} stays", it.exists()) }
    }
}
