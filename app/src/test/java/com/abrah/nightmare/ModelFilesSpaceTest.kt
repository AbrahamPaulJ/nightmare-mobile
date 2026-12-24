package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ downloads-4: Music and Describe ([ModelFiles]) check free space before the first byte, as every other big
 * download does, and count what a stopped download already left. ⚠ No server: the address refuses, so a check that
 * is missing shows up as a connection error instead of the refusal. ⚠ On Windows a refused loopback connect is retried
 * by the OS, so [aStoppedDownloadAsksOnlyForWhatIsLeft], the one case that reaches the connect, takes about 2 s there.
 */
@RunWith(RobolectricTestRunner::class)
class ModelFilesSpaceTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val size = 1L shl 20
    private val files = ModelFiles("spacetest", "http://127.0.0.1:1/", listOf("a.bin" to size))

    @After fun down() {
        files.dir(ctx).deleteRecursively()
    }

    /** Room in blocks of 4 KB under the models folder. */
    private fun room(blocks: Int) {
        files.dir(ctx).mkdirs()
        org.robolectric.shadows.ShadowStatFs.registerStats(BackendProcess.modelsDir(ctx).absolutePath, blocks, blocks, blocks)
    }

    private fun install(): IOException =
        runCatching { files.install(ctx, "Test", {}, { false }) }.exceptionOrNull() as? IOException
            ?: throw AssertionError("the install should have failed")

    @Test fun aDownloadBiggerThanTheFreeSpaceIsRefusedBeforeItStarts() {
        room(2)
        val e = install()
        assertTrue(e.message, e.message!!.startsWith("not enough free space"))
        assertFalse("nothing was written", ModelInstaller.partialBytes(files.file(ctx, "a.bin")) > 0)
    }

    @Test fun aStoppedDownloadAsksOnlyForWhatIsLeft() {
        room(2)
        val part = File(files.file(ctx, "a.bin").path + ".part")
        part.writeBytes(ByteArray((size - 4096).toInt()))
        val e = install()
        assertFalse("the 4 KB left fit in 8 KB: ${e.message}", e.message.orEmpty().startsWith("not enough free space"))
        assertEquals(size - 4096, part.length())
    }
}
