package com.abrah.nightmare.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.R
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultGroup
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐ Review accessibility-and-small-screens-3: the app's own selectors showed the choice only as colour, so TalkBack
 * never said which pill, tab, picked picture or Info row was on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class SelectionSpokenTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun aPillSaysWhetherItIsOn() {
        rule.setContent {
            NightmareTheme {
                Row {
                    Pill("Checkpoints", selected = true, onClick = {})
                    Pill("LoRAs", selected = false, onClick = {})
                }
            }
        }
        rule.onNodeWithText("Checkpoints").assertIsSelected()
        rule.onNodeWithText("LoRAs").assertIsNotSelected()
    }

    @Test
    fun theOpenTabIsATabAndSelected() {
        rule.setContent {
            NightmareTheme {
                Box(Modifier.size(400.dp, 600.dp)) {
                    SwipeTabs(labels = listOf("Alpha", "Beta"), fillHeight = true, initialPage = 1) { i -> Text("page $i") }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Beta").assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        rule.onNodeWithText("Alpha").assertIsNotSelected()
    }

    @Test
    fun aPickedPictureSaysItIsInTheSelection() {
        val results = List(3) { i -> Result(id = "r$i", savedAt = 100L - i, seed = "$i", model = null, prompt = "p$i", width = 64, height = 64) }
        val thumb = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).asImageBitmap()
        var picks by mutableStateOf(emptySet<String>())
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                ResultsScreen(
                    filterState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.abrah.nightmare.ui.ResultFilter()) },
                    groups = results.map { ResultGroup(null, listOf(it)) },
                    results = results,
                    selected = picks,
                    onToggleSelect = { r -> picks = if (r.id in picks) picks - r.id else picks + r.id },
                    thumbnailFor = { thumb },
                    onOpenFlow = {},
                    onView = { _, _ -> },
                    onDelete = {},
                    onDiskBytes = 0,
                )
            }
        }
        val picked = app.getString(R.string.results_cd_picked)
        fun thumbs() = rule.onAllNodesWithTag(RESULT_THUMB_TAG)
        thumbs()[1].performTouchInput { longClick() }
        rule.waitForIdle()
        thumbs()[1].assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, picked))
        thumbs()[2].assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun aPickedInfoRowSaysItIsPicked() {
        rule.setContent {
            NightmareTheme {
                ResultInfoDialog(
                    listOf("Prompt" to "a cat", "Seed" to "42"),
                    transfer = InfoTransfer(picture = null, picturePath = null, onUse = {}),
                ) {}
            }
        }
        val seed = hasText("Seed") and hasClickAction()
        rule.onNode(seed).assertIsNotSelected()
        rule.onNode(seed).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNode(seed).assertIsSelected()
        rule.onNode(hasText("Prompt") and hasClickAction()).assertIsNotSelected()
    }
}
