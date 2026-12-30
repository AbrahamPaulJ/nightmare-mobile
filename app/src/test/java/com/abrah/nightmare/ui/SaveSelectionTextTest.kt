package com.abrah.nightmare.ui

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.R
import com.abrah.nightmare.canvas.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐ Saving a Results selection: the dialog said every item goes to Pictures/Nightmare while clips go to
 * Movies/Nightmare, and the toast built its count in English ("3 + 2 clips") in every language.
 */
@RunWith(RobolectricTestRunner::class)
class SaveSelectionTextTest {
    private val res get() = ApplicationProvider.getApplicationContext<android.content.Context>().resources

    private fun result(id: String, clip: Boolean) =
        Result(id = id, savedAt = 0L, seed = null, model = null, prompt = null, width = 8, height = 8, videoPath = if (clip) "/r/$id.mp4" else null)

    @Test
    fun aSelectionWithAClipNamesMovies() {
        val all = listOf(result("a", clip = false), result("b", clip = true))
        assertEquals(R.string.results_save_selected_body, saveSelectedBody(all, setOf("a")))
        assertEquals(R.string.results_save_selected_body_clips, saveSelectedBody(all, setOf("a", "b")))
        assertEquals("Pictures are written to Pictures/Nightmare and clips to Movies/Nightmare, each as a full-size file. " +
            "A large selection can take a while and a lot of space.", res.getString(saveSelectedBody(all, setOf("b")), "Nightmare"))
    }

    @Test
    fun theCountSaysPicturesAndClips() {
        assertEquals("Saved 3 to the gallery", savedToGallery(res, 3, 0))
        assertEquals("Saved 1 clip to the gallery", savedToGallery(res, 1, 1))
        assertEquals("Saved 3 pictures and 2 clips to the gallery", savedToGallery(res, 5, 2))
    }

    /** ⚠ "Saved 12 to the gallery" of 20 picked said nothing of the 8 that were not. */
    @Test
    fun aSaveThatMissedSomeSaysHowManyAndWhy() {
        assertEquals("Saved 12 of 20 to the gallery. No space left on device", savedToGallery(res, 12, 3, 20, "No space left on device"))
        assertEquals("Saved 3 to the gallery", savedToGallery(res, 3, 0, 3, null))
        val vm = java.io.File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText().substringAfter("fun saveResultsToGallery(").substringBefore(".heldAway()")
        org.junit.Assert.assertTrue("a missing file is counted, and both counts are said", "results.pngFile(id) ?: continue" !in vm && "ok, clips, ids.size, lastError" in vm)
    }

    @Test
    @Config(qualifiers = "ja")
    fun theCountIsInTheLanguageOfThePhone() {
        val text = savedToGallery(res, 5, 2)
        assertFalse(text, "clip" in text)
        assertEquals("3 枚の画像と2 本のクリップ をギャラリーに保存しました", text)
    }
}
