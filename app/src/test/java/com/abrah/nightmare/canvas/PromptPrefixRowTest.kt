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
    @org.junit.After fun forget() = PrefixFold.folded.clear()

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
        // ⭐ Folded by hand it is still folded after another node, another page or another model, until another flow opens.
        model = spec; rule.waitForIdle()
        fields(0)
        again()
        fields(0)
        PrefixFold.folded.clear(); rule.waitForIdle()
        fields(1)
        header().performClick(); header().performClick()
        again()
        fields(1)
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

    private var advancedView by mutableStateOf(false)

    /** ⚠ With swap flows, as every flow of one sampler has them: a prompt has no button of theirs, but its title line is told. */
    private fun page(id: String) = rule.setContent {
        NightmareTheme(darkTheme = true) {
            Surface {
                NodeInspectorBody(
                    nodeId = id, node = com.abrah.nightmare.Node(id, "core.prompt", params = mapOf("prompt" to "a cat on grass")),
                    type = com.abrah.nightmare.NODE_TYPES["core.prompt"], onSetParam = { _, _, _ -> }, onDelete = {},
                    nodeActions = advancedView, prefixModel = spec,
                    swapFlows = RECIPES.take(2).mapIndexed { i, r -> SwapFlow(r, takesPicture = i == 1, current = i == 0) },
                )
            }
        }
    }

    /** ⭐ At the end of its line, whichever line it has: 20dp of gutter from the page's edge. */
    private fun standsAtTheEnd(what: String): androidx.compose.ui.geometry.Rect {
        val at = header().fetchSemanticsNode().boundsInRoot
        assertEquals("$what: $at", rule.onRoot().fetchSemanticsNode().size.width - 20 * rule.density.density, at.right, 1.5f)
        return at
    }

    @Test
    fun atTheEndInBothViewsFoldedAndOpen() {
        PromptPrefix.set(ctx, spec.id, "90s film photo")
        page("prompt")
        for (view in listOf(false, true)) {
            advancedView = view
            rule.waitForIdle()
            standsAtTheEnd("advanced $view, open ${PrefixFold.folded.isEmpty()}")
            header().performClick()
            rule.waitForIdle()
            standsAtTheEnd("advanced $view, open ${PrefixFold.folded.isEmpty()}")
        }
    }

    private fun atTheEnd(id: String, advanced: Boolean, golden: String): androidx.compose.ui.geometry.Rect {
        advancedView = advanced
        page(id)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(goldenPath(this, golden))
        return standsAtTheEnd(id)
    }

    @Test @Config(qualifiers = "ja-w360dp-h400dp-xhdpi") fun atTheEndInJapanese() { atTheEnd("prompt", true, "prefix-360-ja") }
    @Test @Config(qualifiers = "ru-w360dp-h400dp-xhdpi") fun atTheEndInRussian() { atTheEnd("prompt", true, "prefix-360-ru") }
    @Test @Config(qualifiers = "ko-w360dp-h400dp-xhdpi") fun atTheEndInKorean() { atTheEnd("prompt", true, "prefix-360-ko") }

    @Test
    @Config(qualifiers = "w360dp-h400dp-xhdpi")
    fun underALongNameItStandsAtTheEndOfItsOwnLine() {
        val at = atTheEnd("the prompt for the second girl", false, "prefix-360-long-name")
        val name = rule.onNode(hasText("the prompt for the second girl")).fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue("the control, it wraps: $at under $name", at.top >= name.bottom)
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
