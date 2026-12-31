package com.abrah.nightmare

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowStatFs
import org.robolectric.shadows.ShadowToast

/**
 * ⭐ The LoRA and embedding imports refuse a picked checkpoint before a byte is copied ([ImportGuard]): they copied
 * any `.safetensors` whole, gigabytes included, and listed it as a LoRA.
 */
@RunWith(RobolectricTestRunner::class)
class AdapterImportRefusedTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val picked = File(app.cacheDir, "picked.bin")

    @Before
    fun quiet() {
        ShadowToast.reset()
        // ⚠ Robolectric's phone has 0 bytes free: 4 GB here, so that a good file fits.
        ShadowStatFs.registerStats(BackendProcess.lorasDir(app).apply { mkdirs() }.absolutePath, 1 shl 20, 1 shl 20, 1 shl 20)
    }

    @After
    fun stop() {
        vm.viewModelScope.cancel()
        picked.delete()
        BackendProcess.lorasDir(app).deleteRecursively()
        ShadowStatFs.reset()
    }

    private fun safetensors(json: String): ByteArray {
        val body = json.toByteArray()
        val head = ByteArray(8)
        var n = body.size.toLong()
        for (i in 0 until 8) { head[i] = (n and 0xFF).toByte(); n = n shr 8 }
        return head + body + ByteArray(64)
    }

    /** A picker document named [name] holding [bytes], whose provider says its SIZE is [size] (null: no SIZE column). */
    private fun pick(authority: String, name: String, bytes: ByteArray, size: Long?): Uri {
        picked.writeBytes(bytes)
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) =
                if (size == null) MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(name)) }
                else MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf<Any?>(name, size)) }
            override fun openFile(u: Uri, mode: String) = ParcelFileDescriptor.open(picked, ParcelFileDescriptor.MODE_READ_ONLY)
            override fun getType(u: Uri): String? = null
            override fun insert(u: Uri, v: ContentValues?): Uri? = null
            override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
            override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
        }
        // ⚠ Attached under its authority, as Android does: without it the import cannot open the document's descriptor, and takes every pick for another file.
        provider.attachInfo(app, ProviderInfo().also { it.authority = authority; it.exported = true })
        ShadowContentResolver.registerProviderInternal(authority, provider)
        val uri = Uri.parse("content://$authority/1")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { picked.inputStream() }
        return uri
    }

    /** What the import told the person: the notice of a failure, or the toast of one that worked. */
    private fun awaitError(close: Boolean = true): String {
        val until = System.currentTimeMillis() + 10_000
        while (ShadowToast.shownToastCount() == 0 && vm.failure == null && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        return (vm.failure?.text ?: ShadowToast.getTextOfLatestToast()).orEmpty().also { if (close) vm.dismissFailure() }
    }

    /** What stands in the notifications as failed, by its whole text. */
    private fun shade() = app.getSystemService(android.app.NotificationManager::class.java).activeNotifications
        .filter { it.id == DownloadNotice.FAILED_ID }.associate { it.tag to it.notification.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT).toString() }

    /** ⭐ A long reason is cut off in a toast: it is whole on Models and in the notifications, until the import works. */
    @Test
    fun aReasonCanBeReadWholeUntilTheImportWorks() {
        val name = "style.safetensors"
        vm.importLora(pick("picked-bad", name, safetensors("""{"model.diffusion_model.input_blocks.0.0.weight":{}}"""), null))
        val why = awaitError(close = false)
        assertEquals(why, vm.modelError)
        assertEquals(mapOf(name to why), shade())
        ShadowToast.reset()
        val lora = safetensors("""{"lora_unet_x.lora_down.weight":{}}""")
        vm.importLora(pick("picked-good-now", name, lora, lora.size.toLong()))
        // ⚠ The failure stands until this one has worked, and [awaitError] would read it.
        repeat(1_000) { if (vm.failure != null) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) } }
        assertEquals(app.getString(R.string.adapter_imported, name), awaitError())
        assertEquals(null, vm.modelError)
        assertEquals("and the notice went with it", null, vm.failure)
        assertTrue(shade().isEmpty())
    }

    /** ⭐ The phone fills up during the copy: said in the app's words, not "write failed: ENOSPC". */
    @Test
    fun aFullPhoneIsSaidInTheAppsWords() {
        val name = "full.safetensors"
        val uri = Uri.parse("content://picked-full/1")
        pick("picked-full", name, ByteArray(8), null)
        val head = safetensors("""{"lora_unet_x.lora_down.weight":{}}""").inputStream()
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) {
            object : java.io.InputStream() {
                override fun read(): Int = head.read().also { if (it < 0) throw java.io.IOException("write failed: ENOSPC (No space left on device)") }
            }
        }
        vm.importLora(uri)
        assertEquals(app.getString(R.string.models_import_failed, app.getString(R.string.import_full_new, name)), awaitError())
    }

    /** ⭐ A LoRA import said nothing on any screen when it worked, and left a red line on Models when it did not. */
    @Test
    fun aGoodLoraAndTheSameOneAgainAreSaid() {
        // ⚠ From the phone's own Downloads: only there can a pick be the file the app already has (LoraImport.LOCAL_PROVIDERS).
        val name = "style.safetensors"
        val lora = safetensors("""{"lora_unet_x.lora_down.weight":{}}""")
        val uri = pick(LoraImport.DOWNLOADS, name, lora, lora.size.toLong())
        vm.importLora(uri)
        assertEquals(app.getString(R.string.adapter_imported, name), awaitError())
        assertTrue(File(BackendProcess.lorasDir(app), name).isFile)
        ShadowToast.reset()
        vm.importLora(uri)
        assertEquals(app.getString(R.string.adapter_already, name), awaitError())
        assertFalse(File(BackendProcess.lorasDir(app), "style_2.safetensors").exists())
    }

    /** From anywhere else (a cloud drive) the same pick lands beside the first, and its new name is said. */
    @Test
    fun theSameLoraFromACloudDriveIsSaidUnderItsNewName() {
        val lora = safetensors("""{"lora_unet_x.lora_down.weight":{}}""")
        val uri = pick("picked-cloud", "style.safetensors", lora, lora.size.toLong())
        vm.importLora(uri)
        assertEquals(app.getString(R.string.adapter_imported, "style.safetensors"), awaitError())
        ShadowToast.reset()
        vm.importLora(uri)
        assertEquals(app.getString(R.string.adapter_imported, "style_2.safetensors"), awaitError())
    }

    /** ⭐ The engine cuts a prompt at commas and brackets: "mystyle (1)" could not be written in one. */
    @Test
    fun anEmbeddingIsKeptUnderANameAPromptCanHold() {
        val uri = pick("picked-brackets", "my,style (1)[v2].safetensors", safetensors("""{"emb_params":{}}"""), null)
        vm.importEmbedding(uri)
        assertEquals(app.getString(R.string.adapter_imported, "my_style _1__v2_.safetensors"), awaitError())
        assertTrue(File(BackendProcess.embeddingsDir(app), "my_style _1__v2_.safetensors").isFile)
    }

    /** ⭐ With a locked seed a Run gave back the picture made before the embedding was there. */
    @Test
    fun anImportedEmbeddingDropsTheKeptResults() {
        val name = "mystyle.safetensors"
        val before = RenderSettings.version
        vm.importEmbedding(pick("picked-emb", name, safetensors("""{"emb_params":{}}"""), null))
        assertEquals(app.getString(R.string.adapter_imported, name), awaitError())
        assertTrue(File(BackendProcess.embeddingsDir(app), name).isFile)
        org.junit.Assert.assertNotEquals(before, RenderSettings.version)
    }

    @Test
    fun aWrongFileIsSaidForBoth() {
        val said = app.getString(R.string.models_import_failed, app.getString(R.string.adapter_only_safetensors))
        val uri = pick("picked-zip", "photos.zip", ByteArray(64), 64L)
        vm.importLora(uri)
        assertEquals(said, awaitError())
        ShadowToast.reset()
        vm.importEmbedding(uri)
        assertEquals(said, awaitError())
    }

    @Test
    fun aLoraPickOverTheCapIsRefusedAndNotCopied() {
        val name = "sdxl_checkpoint.safetensors"
        val uri = pick("picked-big", name, safetensors("""{"lora_unet_x.lora_down.weight":{}}"""), 6L shl 30)
        vm.importLora(uri)
        val error = awaitError()
        assertTrue(error, error.contains(app.getString(R.string.import_too_large_for_adapter, 6144L)))
        assertFalse(File(BackendProcess.lorasDir(app), name).exists())
    }

    @Test
    fun anEmbeddingPickThatIsAnSd15CheckpointIsRefusedAndNotCopied() {
        val name = "v1-5-pruned.safetensors"
        val sd15 = safetensors("""{"model.diffusion_model.input_blocks.0.0.weight":{}}""")
        vm.importEmbedding(pick("picked-sd15", name, sd15, null))
        val error = awaitError()
        // ⚠ The Models import's sentence (convert it first), not "import it in Models": Models refuses it too.
        assertTrue(error, error.contains(app.getString(R.string.import_needs_converting, "an SD 1.5 or SDXL checkpoint")))
        assertFalse(File(BackendProcess.embeddingsDir(app), name).exists())
    }

    @Test
    fun aLoraThatDoesNotFitIsRefusedBeforeTheCopy() {
        val name = "fits_not.safetensors"
        val dir = BackendProcess.lorasDir(app).apply { mkdirs() }
        // ⚠ 4 KB blocks: 16 free, 64 KB, for a LoRA the provider says is 100 MB.
        ShadowStatFs.registerStats(dir.absolutePath, 1 shl 20, 16, 16)
        val uri = pick("picked-full", name, safetensors("""{"lora_unet_x.lora_down.weight":{}}"""), 100L shl 20)
        vm.importLora(uri)
        val error = awaitError()
        // ⭐ In the person's language now.
        assertTrue(error, error.contains(app.getString(R.string.import_full_new, name)))
        assertFalse(File(dir, name).exists())
    }
}
