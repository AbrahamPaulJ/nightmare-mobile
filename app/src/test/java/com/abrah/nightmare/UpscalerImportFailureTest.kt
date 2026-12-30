package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit A07-2: an upscaler import that fails deleted the whole folder of that name, an earlier import or another model. */
@RunWith(RobolectricTestRunner::class)
class UpscalerImportFailureTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val root get() = BackendProcess.modelsDir(ctx)

    @After fun tearDown() { root.deleteRecursively(); UpscalerCatalog.refresh(ctx) }

    /** A stream that breaks after a few bytes, as a cloud document does when the connection drops. */
    private fun broken(): InputStream = object : InputStream() {
        private var n = 0
        override fun read(): Int = if (n++ < 4) 9 else throw IOException("the connection dropped")
    }

    private fun fails(name: String, open: () -> InputStream) =
        assertTrue(runCatching { UpscalerCatalog.importCustom(ctx, name, "pth", open = open) }.isFailure)

    @Test
    fun aFailedImportLeavesTheUpscalerThatHadThatName() {
        val first = ByteArray(32) { 3 }
        UpscalerCatalog.importCustom(ctx, "4x-AnimeSharp", "pth") { ByteArrayInputStream(first) }
        fails("4x-AnimeSharp") { broken() }
        val dir = File(root, "4x-AnimeSharp")
        assertArrayEquals(first, File(dir, "upscaler.pth").readBytes())
        assertEquals("no part file is left", listOf("upscaler.pth"), dir.list()!!.toList())
        assertTrue(UpscalerCatalog.byId("4x-AnimeSharp") != null)
    }

    /** ⭐ The same name with another extension replaces it too: the old file was the one that ran. */
    @Test
    fun anImportWithAnotherExtensionReplacesTheOldFile() {
        UpscalerCatalog.importCustom(ctx, "x4plus", "bin") { ByteArrayInputStream(ByteArray(32) { 3 }) }
        UpscalerCatalog.importCustom(ctx, "x4plus", "pth") { ByteArrayInputStream(ByteArray(16) { 4 }) }
        assertEquals(listOf("upscaler.pth"), File(root, "x4plus").list()!!.toList())
        fails("x4plus") { broken() }
        assertEquals("a failed one takes nothing", listOf("upscaler.pth"), File(root, "x4plus").list()!!.toList())
    }

    @Test
    fun aFolderThatIsNotAnUpscalerIsRefusedAndKept() {
        val lora = File(root, "_loras").apply { mkdirs() }.resolve("style.safetensors").apply { writeBytes(ByteArray(8) { 5 }) }
        fails("_loras") { ByteArrayInputStream(ByteArray(16) { 1 }) }
        fails("_loras") { broken() }
        assertTrue("the folder and what it holds are still there", lora.isFile)
        assertFalse(File(root, "_loras/upscaler.pth").exists())
    }

    @Test
    fun aFailedFirstImportLeavesNoFolder() {
        fails("fresh-one") { broken() }
        assertFalse(File(root, "fresh-one").exists())
    }

    /** ⭐ CK-B5: a built-in's name in other capitals is the built-in's folder on shared storage: its file was replaced. */
    @Test
    fun aBuiltInsNameInOtherCapitalsIsRefused() {
        val builtIn = UpscalerCatalog.ALL.first().id
        val e = runCatching { UpscalerCatalog.importCustom(ctx, builtIn.uppercase(), "pth") { ByteArrayInputStream(ByteArray(16) { 1 }) } }
        assertTrue(e.exceptionOrNull() is IllegalArgumentException)
        assertFalse(File(root, builtIn.uppercase()).exists())
    }
}
