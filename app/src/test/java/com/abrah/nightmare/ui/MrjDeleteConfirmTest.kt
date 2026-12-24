package com.abrah.nightmare.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.MrjCatalog
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐ Audit A13-1: Delete on a Mr.J model asks first, as every other Delete on Models does. It was the one that
 * went on the tap. ⚠ Drives the button, as [VideoDeleteConfirmTest] does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class MrjDeleteConfirmTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val entry = MrjCatalog.Entry(
        repo = "x/y", file = "m.zip", bytes = 900L * 1024 * 1024, kind = MrjCatalog.Kind.SD15, family = null,
        id = "mrj_test", label = "Test model", mature = false,
    )
    private val deleted = mutableListOf<MrjCatalog.Entry>()

    private fun screen() {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                ModelsScreen(
                    rows = emptyList(), busy = false, error = null,
                    onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
                    mrjRows = listOf(HarnessViewModel.MrjRow(entry, installed = true, progress = null)),
                    onDeleteMrj = { deleted += it },
                )
            }
        }
        rule.onNodeWithText("Mr.J").performClick()
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Delete").performClick()
    }

    /** ⭐ A Refresh that failed is said on the tab, over the list it kept; a list that loaded says nothing. */
    @Test
    fun aFailedRefreshIsSaidOverTheKeptList() {
        val stale = androidx.compose.runtime.mutableStateOf(false)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                ModelsScreen(
                    rows = emptyList(), busy = false, error = null,
                    onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
                    mrjRows = listOf(HarnessViewModel.MrjRow(entry, installed = true, progress = null)),
                    mrjStale = stale.value,
                )
            }
        }
        rule.onNodeWithText("Mr.J").performClick()
        val said = "Could not refresh the list, so this is the one loaded last."
        rule.onNodeWithText(said).assertDoesNotExist()
        stale.value = true
        rule.waitForIdle()
        rule.onNodeWithText(said).assertExists()
    }

    /**
     * ⭐ Review round 3, second reading: that sentence stays until a Refresh works or his tab is left. The tab says it is
     * left when another one opens, once, and not while it is on the screen (its header scrolling away is not leaving).
     */
    @Test
    fun leavingHisTabIsToldOnce() {
        var left = 0
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                ModelsScreen(
                    rows = emptyList(), busy = false, error = null,
                    onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
                    mrjRows = listOf(HarnessViewModel.MrjRow(entry, installed = true, progress = null)),
                    mrjStale = true, onLeaveMrj = { left++ },
                )
            }
        }
        rule.onNodeWithText("Mr.J").performClick()
        rule.onNodeWithText("Could not refresh the list, so this is the one loaded last.").assertExists()
        assertEquals("still on his tab", 0, left)
        rule.onNodeWithText("Generate").performClick()
        rule.waitForIdle()
        assertEquals(1, left)
    }

    @Test
    fun deleteAsksRatherThanDeleting() {
        screen()
        assertEquals("Delete must ask, not delete", 0, deleted.size)
        rule.onNodeWithText("Delete Test model?").assertExists()
        rule.onNodeWithText("Frees 900 MB", substring = true).assertExists()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(0, deleted.size)
    }

    @Test
    fun confirmingDeletesOnce() {
        screen()
        rule.onNodeWithText("Delete").performClick()
        assertEquals(listOf(entry), deleted)
    }
}
