package com.abrah.nightmare

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ResultsScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ Audit V2-10: a list that is not read yet is not an empty one. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ResultsUnreadTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()

    /** ⭐ Not read and not being read: the page says so by itself, and never "Loading" or "nothing kept". */
    @Test
    fun aListThatCouldNotBeReadSaysSo() {
        // ⚠ Also when an earlier reading had found the folder empty: "Every picture you make is kept here" stood over pictures it could not list.
        val read = mutableStateOf(false)
        rule.setContent {
            NightmareTheme {
                ResultsScreen(
                    filterState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.abrah.nightmare.ui.ResultFilter()) },
                    groups = emptyList(), results = emptyList(), thumbnailFor = { null },
                    onOpenFlow = {}, onView = { _, _ -> }, onDelete = {}, onDiskBytes = 0, read = read.value, readFailed = true,
                )
            }
        }
        for (before in listOf(false, true)) {
            rule.runOnUiThread { read.value = before }
            rule.onNodeWithText(app.getString(R.string.results_not_read)).assertExists()
            rule.onNodeWithText(app.getString(R.string.load_loading)).assertDoesNotExist()
            rule.onNodeWithText(app.getString(R.string.results_empty)).assertDoesNotExist()
        }
    }

    @Test
    fun anUnreadListDoesNotSayNothingIsKept() {
        val read = mutableStateOf(false)
        val autosave = mutableStateOf(false)
        rule.setContent {
            NightmareTheme {
                ResultsScreen(
                    filterState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.abrah.nightmare.ui.ResultFilter()) },
                    groups = emptyList(), results = emptyList(), thumbnailFor = { null },
                    onOpenFlow = {}, onView = { _, _ -> }, onDelete = {}, onDiskBytes = 0, read = read.value, autosave = autosave.value,
                )
            }
        }
        rule.onNodeWithText(app.getString(R.string.results_empty)).assertDoesNotExist()
        rule.onNodeWithText(app.getString(R.string.load_loading)).assertExists()
        rule.runOnUiThread { read.value = true }
        rule.onNodeWithText(app.getString(R.string.load_loading)).assertDoesNotExist()
        rule.onNodeWithText(app.getString(R.string.results_empty)).assertExists()
        // ⭐ "Every picture you make is kept" only where that is so: with Autosave off it was not.
        rule.onNodeWithText(app.getString(R.string.results_empty_autosave)).assertDoesNotExist()
        rule.runOnUiThread { autosave.value = true }
        rule.onNodeWithText(app.getString(R.string.results_empty_autosave)).assertExists()
        rule.onNodeWithText(app.getString(R.string.results_empty)).assertDoesNotExist()
    }
}
