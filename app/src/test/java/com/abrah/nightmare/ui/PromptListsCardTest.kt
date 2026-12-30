package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.PromptListRow
import com.abrah.nightmare.R
import com.abrah.nightmare.goldenPath
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The dice's lists in Models, Tools: a card per model, the one every tool there has. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h500dp-xhdpi")
class PromptListsCardTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val anima = PromptListRow("anima", "Anima", 360, 245_107, installed = true)
    private val moss = PromptListRow("moss", "MOSS-Image", 300, 220_857, installed = false)
    private var rows by mutableStateOf(listOf(anima, moss))
    private val did = mutableListOf<String>()

    private fun slot() = PromptListsSlot(rows, { did += "get $it" }, { did += "cancel" }, { did += "delete $it" }, { did += "look" })
    private fun s(id: Int, vararg a: Any) = app.getString(id, *a)

    private fun page(dark: Boolean = true) {
        rule.setContent { NightmareTheme(darkTheme = dark) { Surface(color = MaterialTheme.colorScheme.background) { ModelsScreen(
            // ⚠ A model's download goes on: the lists do not wait for it.
            rows = emptyList(), busy = true, error = null, onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
            modifier = Modifier.padding(horizontal = 12.dp), initialKind = ModelKind.TOOLS, promptLists = slot(),
            describe = mapOf(com.abrah.nightmare.ImageTagger to ToolRow("Tags (WD ViT v3)", 380L shl 20, true, onDisk = 380L shl 20)),
        ) } } }
        rule.waitForIdle()
    }

    private val title = { name: String -> s(R.string.prompt_list_of, name) }
    private fun tap(id: Int) { rule.onNodeWithText(s(id)).performClick(); rule.waitForIdle() }
    /** ⋮ of the last installed card: the list's, under the tags'. */
    private fun menu() { rule.onAllNodesWithContentDescription(s(R.string.mb_more)).onLast().performClick(); rule.waitForIdle() }

    /** ⭐ (the user, 2026-12-31) A card each, as the ones above: its name, its size at the dot, Download or ⋮, and an (i) that has the number. */
    @Test
    fun eachListIsACardLikeItsNeighbours() {
        page()
        rule.onNodeWithText(title("Anima")).assertExists()
        rule.onNodeWithText(title("MOSS-Image")).assertExists()
        rule.onNodeWithText(s(R.string.mb_status_installed) + " · 239 kB").assertExists()
        rule.onNodeWithText(s(R.string.mb_status_not_installed) + " · 216 kB").assertExists()
        rule.onAllNodesWithContentDescription(s(R.string.mb_more)).assertCountEquals(2)
        rule.onAllNodesWithText(s(R.string.delete)).assertCountEquals(0)
        rule.onNodeWithContentDescription(s(R.string.cd_info_about, title("Anima"))).performClick()
        rule.onNodeWithText(s(R.string.prompt_list_about, "Anima") + " " + s(R.string.prompt_list_count, 360)).assertExists()
    }

    @Test
    fun downloadAndUpdateAreTheListsOwn() {
        page()
        tap(R.string.download)
        rule.onAllNodesWithText(s(R.string.update)).assertCountEquals(0)
        rows = listOf(anima.copy(update = true), moss)
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.prompt_list_update)).assertExists()
        tap(R.string.update)
        assertEquals(listOf("look", "get moss", "get anima"), did)
    }

    /** ⚠ Nothing goes before the question is answered. */
    @Test
    fun deleteAsksFirst() {
        page()
        menu()
        tap(R.string.delete)
        rule.onNodeWithText(s(R.string.models_delete_title, title("Anima"))).assertExists()
        rule.onNodeWithText(s(R.string.prompt_list_delete_body, "239 kB")).assertExists()
        assertEquals(listOf("look"), did)
        rule.onAllNodesWithText(s(R.string.delete)).onLast().performClick()
        rule.waitForIdle()
        assertEquals(listOf("look", "delete anima"), did)
    }

    @Test
    fun oneListAtATime() {
        rows = listOf(anima.copy(installed = false, progress = ModelInstaller.Progress("downloading", 100_000, 245_107)), moss)
        page()
        rule.onNodeWithText(s(R.string.download)).assertIsNotEnabled()
        tap(R.string.cancel)
        assertEquals(listOf("look", "cancel"), did)
    }

    /** ⚠ No index was ever read: the name and the button, no "0 kB" and no number. */
    @Test
    fun withoutAnIndexTheButtonIsStillThere() {
        rows = listOf(anima.copy(count = null, bytes = null, installed = false))
        page()
        rule.onNodeWithText(s(R.string.mb_status_not_installed)).assertExists()
        rule.onNodeWithContentDescription(s(R.string.cd_info_about, title("Anima"))).performClick()
        rule.onNodeWithText(s(R.string.prompt_list_about, "Anima")).assertExists()
    }

    /** ⭐ Once as Tools opens, and not again when a row changes. */
    @Test
    fun theToolsPageLooksForNewerListsOnce() {
        page()
        rows = listOf(anima.copy(update = true), moss)
        rule.waitForIdle()
        assertEquals(listOf("look"), did)
    }

    // ---- the pictures ----

    private fun shoot(name: String) = rule.onRoot().captureRoboImage(goldenPath(this, name))

    @Test @Config(qualifiers = "w384dp-h600dp-xhdpi")
    fun inTools384() { page(); shoot("models-prompt-lists-w384") }

    @Test @Config(qualifiers = "w320dp-h600dp-xhdpi")
    fun inTools320() { rows = listOf(anima.copy(update = true), moss); page(); shoot("models-prompt-lists-w320") }

    @Test @Config(qualifiers = "w320dp-h600dp-xhdpi")
    fun downloading320() {
        rows = listOf(anima.copy(installed = false, progress = ModelInstaller.Progress("downloading", 100_000, 245_107)), moss)
        page(dark = false); shoot("models-prompt-lists-w320-light-downloading")
    }

    @Test @Config(qualifiers = "ru-w320dp-h700dp-xhdpi", fontScale = 1.3f)
    fun russian320() { rows = listOf(anima.copy(update = true), moss.copy(installed = true)); page(); shoot("models-prompt-lists-w320-ru-font130") }
}
