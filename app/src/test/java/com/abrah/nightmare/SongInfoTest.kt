package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.ClipLength
import com.abrah.nightmare.canvas.MUSIC_LYRICS
import com.abrah.nightmare.canvas.MUSIC_PROMPT
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.knobLabel
import com.abrah.nightmare.canvas.musicWorkflow
import com.abrah.nightmare.music.MusicModel
import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.ui.TransferItem
import com.abrah.nightmare.ui.transferItemOf
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ The owner, 2026-12-24 ("Yes, show the song's settings"): a song's Info shows Model, Seconds, BPM, Key, Lyrics and
 * the song's own time as a picture's shows its settings, only the knobs its model's page shows, and no 512x512 cover size.
 */
@RunWith(RobolectricTestRunner::class)
class SongInfoTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val was = ClipLength.reader
    private val vm = HarnessViewModel(app)

    @After fun stop() {
        vm.viewModelScope.cancel()
        ClipLength.reader = was
    }

    private var covers = 1

    private fun label(knob: String) = knob.knobLabel(app)

    private fun until(done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(10)
        }
    }

    /** The Music flow with [params] on its node, kept as a 30 s song that took 1m12s to make (1m15s in all). */
    private fun song(params: Map<String, String> = emptyMap(), prompt: Map<String, String> = emptyMap()): Result {
        val w = musicWorkflow()
        val flow = w.copy(graph = w.graph.withParams("music", params).withParams("prompt", prompt))
        ClipLength.reader = { ClipLength(30_000, 120) }
        val clip = File(app.cacheDir, "song-${System.nanoTime()}.mp4").apply { writeBytes(ByteArray(16)) }
        // ⚠ A picture's id is its pixels: two songs under the same blank cover would be one.
        val cover = Bitmap.createBitmap(MusicNode.SIDE, MusicNode.SIDE, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt() + covers++) }
        val id = vm.ops.images.put(cover)
        vm.keepResult(id, flow = flow, video = clip, times = mapOf("music" to 72_000L, "@@total" to 75_000L))
        until { vm.kept.any { it.imageId == id } }
        return vm.kept.first { it.imageId == id }
    }

    @Test
    fun aSongShowsItsSettings() {
        val info = vm.detailsOf(song())
        val rows = info.toMap()
        assertEquals("Music", rows["Node"])
        assertEquals(MUSIC_PROMPT, rows["Prompt"])
        assertEquals(MusicModel.LABEL, rows["Model"])
        assertEquals(MUSIC_LYRICS, rows[label(MusicNode.LYRICS)])
        assertEquals("30", rows[label(MusicNode.SECONDS)])
        // ⭐ Tempo 0 and Key auto are the model's own choice, and the MP3 copy was off: not applied, so no row.
        assertFalse(label(MusicNode.BPM) in rows)
        assertFalse(label(MusicNode.KEY) in rows)
        assertFalse(label(MusicNode.MP3) in rows)
        // ⭐ A switch in words, never "true".
        assertEquals(app.getString(R.string.info_on), rows[label(MusicNode.PLANNER)])
        assertEquals("the steps that ran, not the 0 that asks for them", "8", rows[label(MusicNode.STEPS)])
        assertEquals("1m12s", rows["Time · music"])
        assertEquals("1m15s", rows["Time · whole flow"])
        assertEquals("30.0 s", rows[app.getString(R.string.info_length)])
        // ⚠ The cover's size is not the song's.
        assertFalse("Output" in rows)
        assertFalse("Size" in rows)
        assertFalse("Nodes" in rows)
        // ⚠ A rolled seed is not kept for a song: no "Seed: 0".
        assertFalse("Seed" in rows)
        // ⚠ Only YuE2 shows a Score and a Cover; nothing is listed that was left empty.
        assertFalse(label(MusicNode.SCORE) in rows)
        assertFalse(label(SdSampler.LORAS) in rows)
        // ⭐ Copy all and the shared message are the same rows.
        val text = com.abrah.nightmare.ui.infoText(info)
        assertTrue(text.contains("Model: ${MusicModel.LABEL}"))
        assertTrue(text.contains("${label(MusicNode.LYRICS)}: [Verse]\n"))
    }

    /**
     * ⭐ The owner, 2026-12-24 ("no need to show in info as False, just omit"): the Planner turned off keeps its row, as
     * "off", because the song depended on it; the MP3 copy turned on reads "on"; a tempo and key that were set are shown.
     */
    @Test
    fun aSwitchReadsOnOrOffAndSetValuesShow() {
        val rows = vm.detailsOf(
            song(mapOf(MusicNode.PLANNER to "false", MusicNode.MP3 to "true", MusicNode.BPM to "120", MusicNode.KEY to "C major")),
        ).toMap()
        assertEquals(app.getString(R.string.info_off), rows[label(MusicNode.PLANNER)])
        assertEquals(app.getString(R.string.info_on), rows[label(MusicNode.MP3)])
        assertEquals("120", rows[label(MusicNode.BPM)])
        assertEquals("C major", rows[label(MusicNode.KEY)])
        assertFalse(rows.values.any { it == "true" || it == "false" })
    }

    /** ⭐ YuE2 reads no tempo or key: its page hides them, so its Info does too. */
    @Test
    fun yueShowsNoTempoOrKey() {
        val rows = vm.detailsOf(song(mapOf(MusicNode.MODEL to MusicNode.YUE, MusicNode.SCORE to "X:1"))).toMap()
        assertEquals(MusicModel.YUE_LABEL, rows["Model"])
        assertFalse(label(MusicNode.BPM) in rows)
        assertFalse(label(MusicNode.KEY) in rows)
        assertEquals("32", rows[label(MusicNode.STEPS)])
        assertEquals("X:1", rows[label(MusicNode.SCORE)])
    }

    /** ⭐ ACE-Music V1 Flash plans tempo, key and structure itself and takes no LoRA. */
    @Test
    fun flashShowsOnlyWhatItReads() {
        val rows = vm.detailsOf(
            song(mapOf(MusicNode.MODEL to MusicNode.FLASH, SdSampler.LORAS to "mine:0.8", MusicNode.SCORE to "X:1")),
        ).toMap()
        assertEquals(MusicModel.FLASH_LABEL, rows["Model"])
        for (k in listOf(MusicNode.BPM, MusicNode.KEY, MusicNode.PLANNER, SdSampler.LORAS, MusicNode.SCORE)) {
            assertFalse("$k is hidden for Flash", label(k) in rows)
        }
        assertEquals("15", rows[label(MusicNode.STEPS)])
        assertEquals("30", rows[label(MusicNode.SECONDS)])
    }

    @Test
    fun xlTakesNoLoraAndListsNone() {
        val rows = vm.detailsOf(song(mapOf(MusicNode.MODEL to MusicNode.XL, SdSampler.LORAS to "mine:0.8"))).toMap()
        assertEquals(MusicModel.XL_LABEL, rows["Model"])
        // ⭐ XL sends no LoRA ([MusicNode.unusedKnobs]), so a kept one is not listed as used; the 2B's is.
        assertFalse("a LoRA XL never got", label(SdSampler.LORAS) in rows)
        val small = vm.detailsOf(song(mapOf(MusicNode.MODEL to MusicNode.TURBO, SdSampler.LORAS to "mine:0.8"))).toMap()
        assertEquals("mine:0.8", small[label(SdSampler.LORAS)])
        assertFalse("Tempo 0 is the model's own", label(MusicNode.BPM) in rows)
    }

    /**
     * ⚠ What Use can take from a song's Info: the lyrics never (they are no prompt); the description is a Prompt row, as a
     * clip's is; a seed only when it was fixed, and a Music node takes it.
     */
    @Test
    fun aSongsRowsTransferSensibly() {
        assertNull(transferItemOf(label(MusicNode.LYRICS), MUSIC_LYRICS, app::getString))
        val rows = vm.detailsOf(song(mapOf("seed" to "1234"))).toMap()
        assertEquals("1234", rows["Seed"])
        assertEquals(TransferItem.Prompt(MUSIC_PROMPT), transferItemOf("Prompt", rows.getValue("Prompt"), app::getString))
        vm.updateCanvas(vm.canvas.copy(workflow = musicWorkflow()))
        assertEquals(listOf("music"), vm.transferTargets(TransferItem.Seed("1234")).map { it.nodeId })
        assertEquals(listOf("prompt"), vm.transferTargets(TransferItem.Prompt(MUSIC_PROMPT)).map { it.nodeId })
    }

    /**
     * ⚠ Music reads no negative ("not used by Music" on its box): a song's Info lists none, so Use cannot offer it. ⭐ YuE2's
     * Cover is named as its page names it, in the person's language, and shown by its file name.
     */
    @Test
    fun aSongListsNoNegativeAndNamesItsCover() {
        val rows = vm.detailsOf(
            song(
                mapOf(MusicNode.MODEL to MusicNode.YUE, MusicNode.COVER to "content://downloads/my/Song%20one.mp3"),
                prompt = mapOf("negative" to "noise"),
            ),
        ).toMap()
        assertFalse("Negative" in rows)
        assertEquals("Song one.mp3", rows[app.getString(R.string.music_cover_title)])
        assertFalse("Cover" in rows)
    }

    /** ⚠ A picture is described as before: its sampler, and its size as "Output". */
    @Test
    fun aPictureStillShowsItsOutputSize() {
        vm.openRecipe(com.abrah.nightmare.canvas.RECIPES.first { it.id == "txt2img" })
        val w = vm.canvas.workflow
        val out = w.graph.nodes.first { it.type == MediaOutputNode.name }.id
        val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        vm.keepLanded(mapOf(out to Value.Image(id, 8, 8)), w)
        until { vm.kept.any { it.imageId == id } }
        assertEquals("8x8", vm.detailsOf(vm.kept.first { it.imageId == id }).toMap()["Output"])
    }
}
