package com.abrah.nightmare

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultGroup
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ResultsScreen
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐ Audit A14-5: the filter waits for its background read. ⚠ One test in this class: the sheet's first composition needs
 * [FastIdle]'s cold allowance, and only a class's first test gets it ([ResultsUnreadTest] had taken it, 2026-12-24).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ResultsFilterOpensTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test
    fun noFlowIsParsedWhileDrawingBeforeTheReadIsDone() {
        val results = List(4) { Result(id = "r$it", savedAt = 9L - it, seed = "1", model = null, prompt = "p", width = 64, height = 64) }
        val gate = CompletableDeferred<Unit>()
        var asked = 0
        var read = 0
        rule.setContent {
            NightmareTheme {
                ResultsScreen(
                    filterState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.abrah.nightmare.ui.ResultFilter()) },
                    groups = results.map { ResultGroup(null, listOf(it)) }, results = results, thumbnailFor = { null },
                    onOpenFlow = {}, onView = { _, _ -> }, onDelete = {}, onDiskBytes = 0,
                    tagsOf = { asked++; ResultTags(emptySet(), "") },
                    readTags = { read = it.size; gate.await() },
                )
            }
        }
        rule.onNodeWithContentDescription(app.getString(R.string.results_cd_filter)).performClick()
        rule.waitForIdle()
        assertEquals("every result is read first", 4, read)
        assertEquals("a flow was parsed while drawing", 0, asked)
        gate.complete(Unit)
        rule.waitForIdle()
        assert(asked >= 4) { "the filter never opened" }
    }
}
