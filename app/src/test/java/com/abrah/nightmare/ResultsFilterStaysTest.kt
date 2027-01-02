package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultGroup
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.RESULTS_SHOW_ALL_TAG
import com.abrah.nightmare.ui.RESULT_THUMB_TAG
import com.abrah.nightmare.ui.ResultFilter
import com.abrah.nightmare.ui.ResultsScreen
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ GitHub #253: a filter was gone as soon as Results was left or the phone was turned; Favourites beside it stayed. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ResultsFilterStaysTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun show(filter: ResultFilter, favourites: Boolean, selected: Set<String> = emptySet()) {
        val results = (0 until 6).map { Result(id = "r$it", savedAt = 100L - it, seed = "$it", model = null, prompt = "picture $it", width = 64, height = 64, favourite = it == 2) }
        val thumb = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3A6EA5.toInt()) }.asImageBitmap()
        val state = mutableStateOf(filter)
        var favs by mutableStateOf(favourites)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                ResultsScreen(
                    groups = results.map { ResultGroup(null, listOf(it)) }, results = results, thumbnailFor = { thumb },
                    onOpenFlow = {}, onView = { _, _ -> }, onDelete = {}, onDiskBytes = 0, favouritesOnly = favs, onFavouritesOnly = { favs = it }, selected = selected,
                    tagsOf = { ResultTags(emptySet(), it.prompt.orEmpty(), it.prompt.orEmpty()) }, filterState = state,
                )
            }
        }
        rule.waitForIdle()
    }

    /** ⭐ What is hidden is counted above the pictures, and one tap brings every picture back. */
    private fun allIsOneTapAway(shown: Int) {
        rule.onAllNodesWithTag(RESULT_THUMB_TAG).assertCountEquals(shown)
        rule.onNodeWithText(app.getString(R.string.results_filter_shown, shown, 6)).assertExists()
        rule.onNodeWithTag(RESULTS_SHOW_ALL_TAG).performClick()
        rule.waitForIdle()
        rule.onAllNodesWithTag(RESULT_THUMB_TAG).assertCountEquals(6)
        rule.onNodeWithTag(RESULTS_SHOW_ALL_TAG).assertDoesNotExist()
    }

    @Test fun aFilterLeftOnSaysWhatItHides() { show(ResultFilter(prompt = "picture 2"), false); allIsOneTapAway(1) }

    @Test fun favouritesLeftOnSaysWhatItHides() { show(ResultFilter(), true); allIsOneTapAway(1) }

    @Test fun bothAtOnceEndTogetherFromTheEmptyPage() { show(ResultFilter(prompt = "picture 4"), true); allIsOneTapAway(0) }

    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun looks() { show(ResultFilter(prompt = "picture"), true); shot("results-hidden") }

    @Test @Config(qualifiers = "ru-w320dp-h640dp-xhdpi") fun looksNarrow() { show(ResultFilter(prompt = "picture 2"), false); shot("results-hidden-320-ru") }

    @Test @Config(qualifiers = "w780dp-h360dp-xhdpi") fun looksSideways() { show(ResultFilter(prompt = "picture 2"), false); shot("results-hidden-sideways") }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun looksWithNothingLeft() { show(ResultFilter(prompt = "nothing"), false); shot("results-hidden-empty-320") }

    @Test @Config(qualifiers = "ru-w320dp-h640dp-xhdpi") fun looksWhileSelecting() { show(ResultFilter(prompt = "picture 2"), false, setOf("r2")); shot("results-hidden-selecting-320-ru") }

    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun looksWhileSelectingUpright() { show(ResultFilter(prompt = "picture 2"), false, setOf("r2")); shot("results-hidden-selecting") }

    private fun shot(name: String) = rule.onRoot().captureRoboImage(goldenPath(this, name))

    @Test
    fun aFilterOutlivesTheScreenAndTheCrossEndsIt() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = HarnessViewModel(app)
        try {
            val results = (0 until 6).map { Result(id = "r$it", savedAt = 100L - it, seed = "$it", model = null, prompt = "picture $it", width = 64, height = 64) }
            val thumb = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).asImageBitmap()
            var open by mutableStateOf(true)
            rule.setContent {
                NightmareTheme(darkTheme = true) {
                    if (open) ResultsScreen(
                        groups = results.map { ResultGroup(null, listOf(it)) }, results = results, thumbnailFor = { thumb },
                        onOpenFlow = {}, onView = { _, _ -> }, onDelete = {}, onDiskBytes = 0,
                        tagsOf = { ResultTags(emptySet(), it.prompt.orEmpty(), it.prompt.orEmpty()) }, filterState = vm.resultFilter,
                    )
                }
            }
            fun thumbs(n: Int) { rule.waitForIdle(); rule.onAllNodesWithTag(RESULT_THUMB_TAG).assertCountEquals(n) }
            thumbs(6)
            rule.runOnUiThread { vm.resultFilter.value = ResultFilter(prompt = "picture 2") }
            thumbs(1)
            rule.runOnUiThread { open = false }
            thumbs(0)
            rule.runOnUiThread { open = true }
            thumbs(1)
            rule.onNodeWithContentDescription(app.getString(R.string.results_cd_clear_filter)).performClick()
            thumbs(6)
            assertEquals("the cross ends the kept one", ResultFilter(), vm.resultFilter.value)
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
