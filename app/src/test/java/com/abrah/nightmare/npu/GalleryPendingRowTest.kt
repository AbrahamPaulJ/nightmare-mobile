package com.abrah.nightmare.npu

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.music.MusicAudio
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver

/**
 * ⭐ A clip or MP3 save whose copy fails (a full disk part way through) deletes its pending gallery row, as
 * ImageSaver.insert does. It stayed behind: hidden from every gallery, its partial bytes kept for about a week.
 */
@RunWith(RobolectricTestRunner::class)
class GalleryPendingRowTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val row = Uri.parse("content://${MediaStore.AUTHORITY}/external/row/7")
    private val deleted = mutableListOf<Uri>()
    private val updated = mutableListOf<Uri>()

    /** A MediaStore whose insert gives [row] and whose stream for it is [stream]. */
    private fun media(stream: () -> OutputStream) {
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, object : ContentProvider() {
            override fun onCreate() = true
            override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
            override fun getType(u: Uri): String? = null
            override fun insert(u: Uri, v: ContentValues?): Uri = row
            override fun delete(u: Uri, s: String?, a: Array<String>?): Int { deleted += u; return 1 }
            override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?): Int { updated += u; return 1 }
            override fun openFile(u: Uri, mode: String): ParcelFileDescriptor =
                throw java.io.FileNotFoundException("no stream in this test")
        })
        shadowOf(app.contentResolver).registerOutputStreamSupplier(row) { stream() }
    }

    private val full: () -> OutputStream = {
        object : OutputStream() {
            override fun write(b: Int) { throw IOException("No space left on device") }
        }
    }

    private fun source(name: String) = File(app.cacheDir, name).apply { writeBytes(ByteArray(4096) { 1 }) }

    @Test
    fun aClipWhoseCopyFailsLeavesNoPendingRow() {
        media(full)
        val failed = runCatching { VideoWriter.publish(app, source("clip.mp4"), "clip.mp4") }
        assertTrue(failed.isFailure)
        assertEquals(listOf(row), deleted)
        assertTrue(updated.isEmpty())
    }

    @Test
    fun anMp3WhoseCopyFailsLeavesNoPendingRow() {
        media(full)
        val failed = runCatching { MusicAudio.publishMp3(app, source("song.mp3"), "song.mp3") {} }
        assertTrue(failed.isFailure)
        assertEquals(listOf(row), deleted)
        assertTrue(updated.isEmpty())
    }

    @Test
    fun aCopyThatSucceedsKeepsItsRowAndShowsIt() {
        val out = ByteArrayOutputStream()
        media { out }
        VideoWriter.publish(app, source("clip.mp4"), "clip.mp4")
        assertEquals(4096, out.size())
        assertTrue(deleted.isEmpty())
        assertEquals(listOf(row), updated)
    }
}
