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
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultGroup
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.RESULT_THUMB_TAG
import com.abrah.nightmare.ui.ResultFilter
import com.abrah.nightmare.ui.ResultsScreen
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ GitHub #253: a filter was gone as soon as Results was left or the phone was turned; Favourites beside it stayed. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ResultsFilterStaysTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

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
                        tagsOf = { com.abrah.nightmare.ui.ResultTags(emptySet(), it.prompt.orEmpty(), it.prompt.orEmpty()) }, filterState = vm.resultFilter,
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
