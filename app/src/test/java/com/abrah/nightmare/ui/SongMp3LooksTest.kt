package com.abrah.nightmare.ui

import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.R
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultGroup
import com.abrah.nightmare.goldenPath
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ GitHub #254: "save as MP3" beside the download, in the list and full screen, for a song and for nothing else. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SongMp3LooksTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createComposeRule()

    private val hint = ApplicationProvider.getApplicationContext<android.app.Application>().getString(R.string.results_cd_save_mp3)
    private val asked = mutableListOf<String>()
    private val cover = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2A2140.toInt()) }.asImageBitmap()
    private fun item(id: String, clip: Boolean, song: Boolean) = Result(
        id = id, savedAt = 1_798_000_000_000L, seed = "1", model = null, prompt = "a quiet piano", width = 512, height = 512,
        videoPath = if (clip) "/none/$id.mp4" else null, isSong = song,
    )

    private fun list(r: Result) = rule.setContent {
        NightmareTheme(darkTheme = true) {
            ResultsScreen(
                groups = listOf(ResultGroup(null, listOf(r))), results = listOf(r), filterState = remember { mutableStateOf(ResultFilter()) },
                onSaveMp3 = { asked += it.id }, thumbnailFor = { cover }, onOpenFlow = {}, onView = { _, _ -> }, onDelete = {}, onDiskBytes = 0,
            )
        }
    }

    private fun tapped() {
        rule.onNodeWithContentDescription(hint).performClick()
        rule.waitForIdle()
        assertEquals(listOf("song"), asked)
    }

    @Test fun aSongInTheList() {
        list(item("song", clip = true, song = true))
        tapped()
        rule.onRoot().captureRoboImage(goldenPath(this, "results-song-mp3"))
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun aSongOnANarrowPhone() {
        list(item("song", clip = true, song = true))
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(goldenPath(this, "results-song-mp3-320"))
    }

    @Test fun aVideoHasNone() {
        list(item("clip", clip = true, song = false))
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithContentDescription(hint).fetchSemanticsNodes().size)
    }

    @Test fun aSongFullScreen() {
        val r = item("song", clip = true, song = true)
        rule.setContent { NightmareTheme(darkTheme = true) { ResultViewer(items = listOf(r), startIndex = 0, imageFor = { cover }, detailsFor = { emptyList() }, onDismiss = {}, onOpenFlow = {}, onDelete = {},
            onToggleFavourite = {}, onUpscale = { _, _, _, _ -> }, onEditFace = { _, _ -> true }, onSaveMp3 = { asked += it.id }) } }
        tapped()
        rule.onRoot().captureRoboImage(goldenPath(this, "results-song-mp3-full"))
    }
}
