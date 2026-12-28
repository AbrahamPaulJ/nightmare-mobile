package com.abrah.nightmare.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐⭐ The share icon on a FAILED notice opens the report — and a refusal has
 * none. A dialog is its own window, so this asserts on the tree, not a golden
 * (`docs/UI.md` §8.9).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ErrorDetailsTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun theIconOpensTheReportForThatMessage() {
        var asked: String? = null
        rule.setContent {
            CompositionLocalProvider(LocalErrorReport provides { m -> asked = m; "REPORT BODY for $m" }) {
                ErrorNotice("generate failed", reportable = true)
            }
        }
        rule.onNodeWithContentDescription("Error details").performClick()
        assertEquals("generate failed", asked)
        rule.onNodeWithText("REPORT BODY for generate failed").assertIsDisplayed()
        rule.onNodeWithText("Share").assertIsDisplayed()
        rule.onNodeWithText("Copy").assertIsDisplayed()
    }

    /** ⭐ The run log's share: a good run is a Full log asked for with no error, a failed one Error details with its error. */
    @Test
    fun aFinishedRunIsAFullLogAndAFailedOneAnError() {
        val asked = mutableListOf<String?>()
        val bad = androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            CompositionLocalProvider(LocalErrorReport provides { m -> asked += m; "BODY" }) {
                com.abrah.nightmare.canvas.RunLogPanel(
                    com.abrah.nightmare.canvas.RunLogState(
                        lines = listOf(com.abrah.nightmare.canvas.RunLine("generate", "failed", bad.value)), totalMs = 5,
                    ),
                )
            }
        }
        rule.onNodeWithContentDescription("Share a report of this run").performClick()
        rule.onNodeWithText("Full log").assertIsDisplayed()
        rule.onNodeWithText("Error details").assertDoesNotExist()
        rule.onNodeWithText("Share").performClick()
        assertEquals("nightmare-log", shared())
        rule.onNodeWithContentDescription("Share a report of this run").performClick()
        rule.onNodeWithText("Close").performClick()
        bad.value = true
        rule.onNodeWithContentDescription("Share a report of this run").performClick()
        rule.onNodeWithText("Error details").assertIsDisplayed()
        rule.onNodeWithText("Share").performClick()
        assertEquals("nightmare-error", shared())
        assertEquals(listOf(null, null, "generate: failed"), asked)
    }

    /** The kind in the name of the file the tap wrote ([com.abrah.nightmare.Share.report]). */
    private fun shared(): String = java.io.File(
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "share",
    ).list()!!.single().split('-').take(2).joinToString("-")

    /** ⭐ Results > Info: its button and the window it opens have one name. */
    @Test
    fun theInfoDialogsLogIsAFullLog() {
        rule.setContent { ResultInfoDialog(listOf("Seed" to "1"), log = "BODY") {} }
        rule.onNodeWithText("Full log").performClick()
        rule.onNodeWithText("BODY").assertIsDisplayed()
        rule.onNodeWithText("Full log").assertIsDisplayed()
        rule.onNodeWithText("Error details").assertDoesNotExist()
    }

    /** ⚠ "That would make a loop" is a rule being learned, not a bug to report. */
    @Test
    fun aRefusalHasNoIcon() {
        rule.setContent {
            CompositionLocalProvider(LocalErrorReport provides { "x" }) {
                ErrorNotice("that would make a loop")
            }
        }
        rule.onNodeWithContentDescription("Error details").assertDoesNotExist()
    }
}
