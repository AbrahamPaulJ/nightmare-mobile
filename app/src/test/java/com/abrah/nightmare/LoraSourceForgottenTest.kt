package com.abrah.nightmare

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver

/** ⭐ The address a downloaded LoRA came from goes with the file: a person's own file of that name read "Installed" in the browser. */
@RunWith(RobolectricTestRunner::class)
class LoraSourceForgottenTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val name = "pytorch_lora_weights.safetensors"
    private val file = File(BackendProcess.lorasDir(app).apply { mkdirs() }, name)
    private val beside = File(file.parentFile, "pytorch_lora_weights_2.safetensors")

    init {
        file.writeText("downloaded")
        app.getSharedPreferences("lora_sources", Context.MODE_PRIVATE).edit().putString(name, "https://example.org/$name").apply()
        assertEquals(setOf(name), LoraInstall.sources(app).keys)
    }

    @After
    fun stop() {
        vm.viewModelScope.cancel()
        file.delete()
        beside.delete()
    }

    @Test
    fun aDeletedLoraForgetsIt() {
        vm.deleteLora(name)
        assertEquals(emptyMap<String, String>(), LoraInstall.sources(app))
    }

    /**
     * ⭐ The owner's answer to the review (2026-12-24, keep both, add _2): another file picked under its name lands
     * beside it, so the downloaded one keeps its bytes AND the address it came from. It used to be replaced.
     */
    @Test
    fun aFileImportedUnderItsNameLandsBesideItAndTheDownloadedOneKeepsItsAddress() {
        val mine = File(app.cacheDir, "mine").apply { writeText("my own") }
        ShadowContentResolver.registerProviderInternal("picked", object : ContentProvider() {
            override fun onCreate() = true
            override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) =
                MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(name)) }
            override fun openFile(u: Uri, mode: String) = ParcelFileDescriptor.open(mine, ParcelFileDescriptor.MODE_READ_ONLY)
            override fun getType(u: Uri): String? = null
            override fun insert(u: Uri, v: ContentValues?): Uri? = null
            override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
            override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
        })
        val uri = Uri.parse("content://picked/1")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { mine.inputStream() }
        vm.importLora(uri)
        val until = System.currentTimeMillis() + 10_000
        while (!beside.isFile && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEquals("import error: ${vm.modelError}", "my own", beside.takeIf { it.isFile }?.readText())
        assertEquals("downloaded", file.readText())
        assertEquals(mapOf(name to "https://example.org/$name"), LoraInstall.sources(app))
    }
}
