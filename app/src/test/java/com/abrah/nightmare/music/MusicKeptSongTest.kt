package com.abrah.nightmare.music

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.Graph
import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.RunFacts
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowMediaMetadataRetriever

/** ⭐ A song made before is used again, and "Also save as MP3" on it makes the file and not the song. */
@RunWith(RobolectricTestRunner::class)
class MusicKeptSongTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val row = Uri.parse("content://media/external/audio/media/7")
    private val said = mutableListOf<String>()
    private val saved = ByteArrayOutputStream()
    private var there = false
    private var made = 0

    private fun request(vararg p: Pair<String, String>) = MusicNode.requestOf(mapOf("lyrics" to "la", "seed" to "5") + p, "pop")

    private fun clip() = File(app.cacheDir, "music_abcdef0123456789.mp4").apply {
        writeBytes(ByteArray(8) { 3 })
        ShadowMediaMetadataRetriever.addFrame(absolutePath, 0, Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
    }

    private fun media() {
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, object : ContentProvider() {
            override fun onCreate() = true
            override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) =
                MatrixCursor(arrayOf("_id")).apply { if (there && a?.single() == "song_abcdef012345.mp3") addRow(arrayOf(7)) }
            override fun getType(u: Uri): String? = null
            override fun insert(u: Uri, v: ContentValues?): Uri = row
            override fun delete(u: Uri, s: String?, a: Array<String>?) = 1
            override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 1
        })
        shadowOf(app.contentResolver).registerOutputStreamSupplier(row) { saved }
    }

    private fun kept(r: MusicAudio.Request, out: File, encoded: ByteArray? = byteArrayOf(1, 2, 3)) = runBlocking {
        MusicNode.keptSong(app, r, "abcdef0123456789", out, ImageStore(), { said += it }, {}) { made++; encoded }
    }

    @Test
    fun theSwitchLeavesTheSongTheSameAndEverySettingOfTheSongDoesNot() {
        fun acestep(r: MusicAudio.Request) = MusicAudio.requestJson(MusicNode.sameSong(r), "dit", null)
        fun yue(r: MusicAudio.Request) = MusicAudio.yueRequestJson(MusicNode.sameSong(r))
        val plain = request()
        assertEquals("a song from before is still found", MusicAudio.requestJson(plain, "dit", null), acestep(plain))
        for (id in listOf<(MusicAudio.Request) -> String>(::acestep, ::yue)) {
            assertEquals(id(plain), id(request("mp3" to "true")))
            assertNotEquals("another seed", id(plain), id(request("seed" to "6", "mp3" to "true")))
            assertNotEquals("other words", id(plain), id(request("lyrics" to "lu", "mp3" to "true")))
        }
    }

    @Test
    fun theMp3OfAKeptSongIsMadeFromItAndOnlyOnce() {
        media()
        val out = clip()
        assertEquals(out.absolutePath, kept(request("mp3" to "true"), out)!!.path)
        assertArrayEquals(byteArrayOf(1, 2, 3), saved.toByteArray())
        assertTrue("$said", said.any { "MP3 saved" in it })
        there = true
        kept(request("mp3" to "true"), out)
        assertEquals("it is in the Music folder already", 1, made)
        kept(request(), out)
        assertEquals("the switch is off", 1, made)
    }

    /** ⭐ The score could be read once only: the Run that used the kept song said nothing of it. */
    @Test
    fun theScoreOfAKeptSongIsSaidAgain() {
        val out = clip()
        MusicNode.scoreOf(out).writeText("X:1\nK:C\nCDEF|\n")
        repeat(2) {
            said.clear()
            RunFacts.begin(Graph(emptyList()))
            kept(request(), out)
            assertTrue("$said", said.any { "the score YuE2 wrote" in it } && "  CDEF|" in said)
            assertEquals("for its Info", "X:1\nK:C\nCDEF|", RunFacts.score)
        }
        MusicNode.scoreOf(out).delete()
        said.clear()
        kept(request(), out)
        assertEquals("a song from before has none", listOf(MusicLog.KEPT), said)
    }

    @Test
    fun aKeptSongStaysWhenItsMp3CannotBeMade() {
        media()
        val out = clip()
        assertEquals(out.absolutePath, kept(request("mp3" to "true"), out, encoded = null)!!.path)
        assertTrue("$said", said.any { "the MP3 could not be saved" in it })
        assertNull("no song, no clip", kept(request("mp3" to "true"), File(app.cacheDir, "none.mp4")))
    }
}
