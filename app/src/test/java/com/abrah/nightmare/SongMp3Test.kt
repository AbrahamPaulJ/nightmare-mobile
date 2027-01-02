package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.ClipLength
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.musicWorkflow
import com.abrah.nightmare.music.MusicNode
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/** ⭐ GitHub #254: a song in Results saves as an MP3, whether or not "Also save as MP3" was on when it was made. */
@RunWith(RobolectricTestRunner::class)
class SongMp3Test {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val was = ClipLength.reader
    private val vm = HarnessViewModel(app)
    private val name = MediaStore.MediaColumns.DISPLAY_NAME

    @After fun stop() {
        vm.viewModelScope.cancel()
        ClipLength.reader = was
    }

    private fun until(what: String, done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(10)
        }
        throw AssertionError("never: $what")
    }

    private fun song(): Result {
        ClipLength.reader = { ClipLength(30_000, 120) }
        val clip = File(app.cacheDir, "made.mp4").apply { writeBytes(ByteArray(16) { 7 }) }
        val id = vm.ops.images.put(Bitmap.createBitmap(MusicNode.SIDE, MusicNode.SIDE, Bitmap.Config.ARGB_8888))
        vm.keepResult(id, flow = musicWorkflow(), video = clip)
        until("the song is in Results") { vm.kept.any { it.imageId == id } }
        return vm.kept.first { it.imageId == id }
    }

    private fun inserted() = shadowOf(app.contentResolver).insertStatements.filter { it.uri == MediaStore.Audio.Media.EXTERNAL_CONTENT_URI }

    @Test
    fun aKeptSongGoesToTheMusicFolderOnce() {
        val song = song()
        assertTrue(song.isSong)
        val read = mutableListOf<ByteArray>()
        vm.songToMp3 = { f -> synchronized(read) { read += f.readBytes() }; Thread.sleep(100); byteArrayOf(1, 2, 3) }
        val before = inserted().size
        vm.saveSongAsMp3(song.id)
        vm.saveSongAsMp3(song.id)
        until("it is said") { ShadowToast.getTextOfLatestToast() == app.getString(R.string.song_mp3_saved) }
        assertEquals("a second tap meanwhile", 1, read.size)
        assertArrayEquals("its own clip", ByteArray(16) { 7 }, read.single())
        val rows = inserted().drop(before)
        assertEquals(1, rows.size)
        assertEquals("nightmare-${song.id}.mp3", rows.single().contentValues.getAsString(name))
        assertEquals("audio/mpeg", rows.single().contentValues.getAsString(MediaStore.MediaColumns.MIME_TYPE))
        assertNull(vm.failure)
        assertTrue("nothing is left behind", app.cacheDir.listFiles().orEmpty().none { it.extension == "mp3" })
    }

    @Test
    fun aSongThatCannotBeReadSaysSoAndCanBeTriedAgain() {
        val song = song()
        vm.songToMp3 = { null }
        vm.saveSongAsMp3(song.id)
        until("it is said") { vm.failure != null }
        assertTrue(vm.failure!!.text, app.getString(R.string.song_mp3_unreadable) in vm.failure!!.text)
        assertTrue("the song stays", vm.kept.any { it.id == song.id })
        vm.songToMp3 = { byteArrayOf(1) }
        vm.saveSongAsMp3(song.id)
        until("the second try") { ShadowToast.getTextOfLatestToast() == app.getString(R.string.song_mp3_saved) }
        assertNull("the failure is over", vm.failure)
    }
}
