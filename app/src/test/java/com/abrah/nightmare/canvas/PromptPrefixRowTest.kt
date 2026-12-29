package com.abrah.nightmare.canvas

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.PromptPrefix
import com.abrah.nightmare.R
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The prompt's prefix is folded until this model has one (the user, 2026-12-22). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h400dp-xhdpi")
class PromptPrefixRowTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val spec = ModelCatalog.builtIn.first()
    private val other = ModelCatalog.builtIn[1]
    private var shown by mutableStateOf(true)
    private var model by mutableStateOf(spec)

    private fun fields(n: Int) = rule.onAllNodes(hasSetTextAction()).assertCountEquals(n)
    private fun header() = rule.onNode(hasText(ctx.getString(R.string.prompt_prefix_title)))
    private fun again() { shown = false; rule.waitForIdle(); shown = true; rule.waitForIdle() }

    private fun show() {
        rule.setContent {
            NightmareTheme(darkTheme = true) { Surface { if (shown) Column(Modifier.padding(12.dp)) {
                val fold = rememberPrefixFold(com.abrah.nightmare.Node("prompt", com.abrah.nightmare.PromptNode.name), model)!!
                PrefixToggle(fold)
                PromptPrefixField(fold)
            } } }
        }
        rule.waitForIdle()
    }

    @Test
    fun closedUntilFilledOpenWhileItIsAndClosedAgainOnceCleared() {
        show()
        fields(0)
        rule.onRoot().captureRoboImage(goldenPath(this, "prefix-closed"))
        header().performClick()
        fields(1)
        rule.onNode(hasSetTextAction()).performTextInput("90s film photo")
        assertEquals("90s film photo", PromptPrefix.get(ctx, spec.id))
        again()
        fields(1)
        rule.onRoot().captureRoboImage(goldenPath(this, "prefix-open"))
        // ⭐ Folded by hand over a prefix that is still set: the toggle says so, with a dot and to TalkBack.
        header().performClick()
        fields(0)
        header().assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.StateDescription, ctx.getString(R.string.fold_collapsed) + ", 90s film photo",
        ))
        rule.onRoot().captureRoboImage(goldenPath(this, "prefix-closed-set"))
        model = other; rule.waitForIdle()
        fields(0)
        model = spec; rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextClearance()
        fields(1)
        again()
        fields(0)
    }

    @Test
    fun aModelThatAlreadyHasOneShowsIt() {
        PromptPrefix.set(ctx, spec.id, "grain")
        show()
        fields(1)
    }

    /** ⭐ On its page: folded over a prefix that is set, the dot beside the word is the one sign of it in the picture. */
    @Test
    fun foldedOverASetPrefixOnThePage() {
        PromptPrefix.set(ctx, spec.id, "90s film photo")
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface {
                    NodeInspectorBody(
                        nodeId = "prompt", node = com.abrah.nightmare.Node("prompt", "core.prompt", params = mapOf("prompt" to "a cat on grass")),
                        type = com.abrah.nightmare.NODE_TYPES["core.prompt"], onSetParam = { _, _, _ -> }, onDelete = {},
                        nodeActions = false, prefixModel = spec,
                    )
                }
            }
        }
        rule.waitForIdle()
        header().performClick()
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(goldenPath(this, "prefix-closed-set-page"))
    }
}
