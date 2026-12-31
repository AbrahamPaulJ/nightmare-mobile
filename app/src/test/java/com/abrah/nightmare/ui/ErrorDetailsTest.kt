package com.abrah.nightmare.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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

    /** ⭐ A failure's notice has the same share icon, on the failure's own report; without one, on the app's general one. Its ✕ clears it. */
    @Test
    fun aFailuresNoticeHasTheShareIcon() {
        var failure by androidx.compose.runtime.mutableStateOf<Failure?>(Failure("enhance", "it stopped", "ITS OWN REPORT"))
        rule.setContent {
            CompositionLocalProvider(LocalErrorReport provides { m -> "GENERAL for $m" }, LocalFailure provides FailureNow(failure) { failure = null }) {
                FailureNotice(of = "enhance")
            }
        }
        rule.onNodeWithText("it stopped").assertIsDisplayed()
        rule.onNodeWithContentDescription("Error details").performClick()
        rule.onNodeWithText("ITS OWN REPORT").assertIsDisplayed()
        rule.onNodeWithText("Share").performClick()
        failure = Failure("results", "another action's")
        rule.onNodeWithText("another action's").assertDoesNotExist()
        failure = Failure("enhance", "it failed")
        rule.onNodeWithContentDescription("Error details").performClick()
        rule.onNodeWithText("GENERAL for it failed").assertIsDisplayed()
        rule.onNodeWithText("Share").performClick()
        rule.onNodeWithContentDescription("close").performClick()
        rule.onNodeWithText("it failed").assertDoesNotExist()
    }

    /** ⭐ A tap on the bar's status: a good run is a Full log asked for with no error, a failed one Error details with that run's own log. */
    @Test
    fun aFinishedRunIsAFullLogAndAFailedOneAnError() {
        val asked = mutableListOf<String?>()
        val bad = androidx.compose.runtime.mutableStateOf(false)
        val kept = androidx.compose.runtime.mutableStateOf<String?>("THE FAILED RUN: generate: failed")
        rule.setContent {
            CompositionLocalProvider(LocalErrorReport provides { m -> asked += m; "BODY" }) {
                com.abrah.nightmare.canvas.TestBar(
                    emptyList(), error = "generate: failed".takeIf { bad.value }, failedLog = { kept.value },
                    status = if (bad.value) com.abrah.nightmare.canvas.RunStatus(com.abrah.nightmare.canvas.RunStatus.Kind.FAILED, "Failed", "Failed")
                    else com.abrah.nightmare.canvas.RunStatus(com.abrah.nightmare.canvas.RunStatus.Kind.FINISHED, "Done in 5 s", "Done in 5 s"),
                )
            }
        }
        rule.onNodeWithText("Log").performClick()
        rule.onNodeWithText("Full log").assertIsDisplayed()
        rule.onNodeWithText("Error details").assertDoesNotExist()
        rule.onNodeWithText("Share").performClick()
        assertEquals("nightmare-log", shared())
        bad.value = true
        rule.onNodeWithText("Failed").performClick()
        rule.onNodeWithText("Error details").assertIsDisplayed()
        rule.onNodeWithText("THE FAILED RUN: generate: failed").assertIsDisplayed()
        rule.onNodeWithText("Share").performClick()
        assertEquals("nightmare-error", shared())
        assertEquals(listOf<String?>(null), asked)
        // ⚠ Nothing kept: the report from memory.
        kept.value = null
        rule.onNodeWithText("Failed").performClick()
        rule.onNodeWithText("BODY").assertIsDisplayed()
        assertEquals(listOf(null, "generate: failed"), asked)
    }

    /** ⭐ One share after a failure, the bar's; Diagnose is in its window, and a Run refused since has its own report. */
    @Test
    fun aFailedRunHasOneShare() {
        val blank = "generate: $BLANK_PICTURE_MARK"
        val error = androidx.compose.runtime.mutableStateOf(blank)
        val status = androidx.compose.runtime.mutableStateOf<com.abrah.nightmare.canvas.RunStatus?>(
            com.abrah.nightmare.canvas.RunStatus(com.abrah.nightmare.canvas.RunStatus.Kind.FAILED, "Failed", "Failed"),
        )
        var diagnosed = 0
        rule.setContent {
            CompositionLocalProvider(LocalErrorReport provides { m -> "NOW $m" }, LocalBlankDiagnose provides { diagnosed++ }) {
                com.abrah.nightmare.canvas.TestBar(emptyList(), error = error.value, failedLog = { "KEPT $blank" }, status = status.value)
            }
        }
        rule.onNodeWithContentDescription("Error details").assertDoesNotExist()
        rule.onNodeWithContentDescription("Share log").assertIsDisplayed()
        rule.onNodeWithContentDescription("close").assertIsDisplayed()
        rule.onNodeWithText("Log").performClick()
        rule.onNodeWithText("KEPT $blank").assertIsDisplayed()
        rule.onNodeWithText("Diagnose").performClick()
        assertEquals(1, diagnosed)
        error.value = "not on this phone"
        rule.onNodeWithText("Log").performClick()
        rule.onNodeWithText("NOW not on this phone").assertIsDisplayed()
        rule.onNodeWithText("Diagnose").assertDoesNotExist()
        rule.onNodeWithText("Share").performClick()
        // ⚠ No status, so no Log on the bar: the box has its own again.
        status.value = null
        rule.onNodeWithContentDescription("Error details").assertIsDisplayed()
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
    /** ⭐ The bar's share icon hands the log on at once, a failed run's own after a failure, and opens no window. */
    @Test
    fun theBarsShareNeedsNoWindow() {
        val bad = androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            CompositionLocalProvider(LocalErrorReport provides { "BODY" }) {
                com.abrah.nightmare.canvas.TestBar(
                    emptyList(), failedLog = { "THE FAILED RUN" },
                    status = if (bad.value) com.abrah.nightmare.canvas.RunStatus(com.abrah.nightmare.canvas.RunStatus.Kind.FAILED, "Failed", "Failed")
                    else com.abrah.nightmare.canvas.RunStatus(com.abrah.nightmare.canvas.RunStatus.Kind.FINISHED, "Done in 5 s", "Done in 5 s"),
                )
            }
        }
        rule.onNodeWithContentDescription("Share log").performClick()
        rule.onNodeWithText("Full log").assertDoesNotExist()
        assertEquals("nightmare-log", shared())
        bad.value = true
        rule.onNodeWithContentDescription("Share log").performClick()
        rule.onNodeWithText("Error details").assertDoesNotExist()
        assertEquals("nightmare-error", shared())
        // ⚠ No [error] here: the red message was closed by hand. "Failed" still opens that run's log.
        rule.onNodeWithText("Failed").performClick()
        rule.onNodeWithText("Error details").assertIsDisplayed()
        rule.onNodeWithText("THE FAILED RUN").assertIsDisplayed()
    }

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
