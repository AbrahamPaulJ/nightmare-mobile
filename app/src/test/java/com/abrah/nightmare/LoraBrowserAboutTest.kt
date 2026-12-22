package com.abrah.nightmare

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.unit.height
import com.abrah.nightmare.ui.LoraBrowserContent
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ Get checkpoints: the description is a fold, closed on open (1.6.408). A tree test for its state, role and 48dp
 * touch target, and the golden of it OPEN (`lora-browser-checkpoints` is the closed one).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class LoraBrowserAboutTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private fun show() {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                    LoraBrowserContent(
                        kind = LoraSources.Kind.CHECKPOINT, initialTarget = LoraSources.Target.ZIMAGE,
                        installed = emptySet(), fetch = null, fetchError = null, busy = false,
                        civitaiKey = "k", mature = false, onSaveKey = {}, onDownload = { _, _ -> }, onCancel = {},
                        search = { _, t, _, _, _ ->
                            val json = javaClass.classLoader!!.getResourceAsStream("lora/civitai_checkpoints.json")!!.readBytes().decodeToString()
                            LoraSources.Page(
                                LoraSources.parseCivitaiItems(JSONObject(json).getJSONArray("items"), t, mature = false, kind = LoraSources.Kind.CHECKPOINT)
                                    .map { it.copy(thumb = null) },
                                null,
                            )
                        },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private val about = "About these checkpoints"
    private val disclaimer = "These are community checkpoints, not models the app ships or tests"

    private fun stateIs(s: String) = SemanticsMatcher("stateDescription = $s") {
        it.config.getOrNull(SemanticsProperties.StateDescription) == s
    }

    @Test
    fun closedByDefaultThenOpens() {
        show()
        rule.onNodeWithText(about).assertIsDisplayed()
        rule.onNodeWithText(disclaimer, substring = true).assertDoesNotExist()
        rule.onNodeWithText(about).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        // The click lands on the fold's own node (the text merges into it).
        rule.onNodeWithText(about).performClick()
        rule.onNodeWithText(disclaimer, substring = true).assertIsDisplayed()
        rule.onNodeWithText(about).performClick()
        rule.onNodeWithText(disclaimer, substring = true).assertDoesNotExist()
    }

    @Test
    fun foldIsAButtonWithAStateAndA48dpTarget() {
        show()
        val node = rule.onNodeWithText(about)
        node.assert(stateIs("Collapsed"))
        assertTrue("touch target >= 48dp", node.getUnclippedBoundsInRoot().height >= 48.dp)
        node.performClick()
        rule.onNodeWithText(about).assert(stateIs("Expanded"))
    }

    @Test
    fun openGolden() {
        show()
        rule.onNodeWithText(about).performClick()
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(goldenPath(this, "lora-browser-checkpoints-about-open"))
    }
}
