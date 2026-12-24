package com.abrah.nightmare

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.music.MusicImports
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver

/**
 * ⭐ Review round 3: the Models "+" popup lists music models, and an ACE-Step or YuE2 GGUF picked there was asked which
 * picture family it was, then refused whatever the answer.
 */
@RunWith(RobolectricTestRunner::class)
class MusicImportRoutedTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val picked = File(app.cacheDir, "picked.gguf")

    @Before
    fun up() {
        MusicImports.dir(app).deleteRecursively()
        MusicImports.refresh(app)
    }

    @After
    fun stop() {
        vm.viewModelScope.cancel()
        picked.delete()
        MusicImports.dir(app).deleteRecursively()
        MusicImports.refresh(app)
    }

    /** A GGUF of one tensor whose name says nothing, with [arch] as its `general.architecture`. */
    private fun gguf(arch: String): ByteArray {
        val b = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN)
        fun str(s: String) { val x = s.toByteArray(); b.putLong(x.size.toLong()).put(x) }
        b.put("GGUF".toByteArray()).putInt(3).putLong(1).putLong(1)
        str("general.architecture"); b.putInt(8); str(arch)
        str("blocks.0.w"); b.putInt(1).putLong(4).putInt(0).putLong(0)
        return b.array().copyOf(b.position()) + ByteArray(64)
    }

    private fun pick(name: String, bytes: ByteArray): Uri {
        picked.writeBytes(bytes)
        ShadowContentResolver.registerProviderInternal("picked-music", object : ContentProvider() {
            override fun onCreate() = true
            override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) =
                MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(name)) }
            override fun openFile(u: Uri, mode: String) = ParcelFileDescriptor.open(picked, ParcelFileDescriptor.MODE_READ_ONLY)
            override fun getType(u: Uri): String? = null
            override fun insert(u: Uri, v: ContentValues?): Uri? = null
            override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
            override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
        })
        val uri = Uri.parse("content://picked-music/1")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { picked.inputStream() }
        return uri
    }

    @Test
    fun aMusicModelGoesToMusicNotToTheFamilyQuestion() {
        vm.importAny(pick("my-song.gguf", gguf("acestep-dit")), "")
        val until = System.currentTimeMillis() + 20_000
        while (MusicImports.kinds.isEmpty() && vm.familyAsk == null && vm.modelError == null && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertNull("not asked for a picture family", vm.familyAsk)
        assertNull(vm.modelError)
        assertEquals(mapOf("my-song.gguf" to MusicImports.Kind.ACE_DIT), MusicImports.kinds)
    }

    @Test
    fun onlyMusicsOwnArchitecturesAreMusic() {
        fun kind(arch: String) = CustomModels.sniffImport("x.gguf") { gguf(arch).inputStream() }
        assertEquals(CustomModels.ImportKind.Music, kind("yue2"))
        assertEquals(CustomModels.ImportKind.Checkpoint(null), kind("flux"))
    }
}
