package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.PromptPacks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐ GitHub #225: a long prompt leapt back to the start of the selection while text was being selected. Compose's text field
 * goes there when it is drawn again with the selection it already has, so the page must not make it. These drag the real
 * handle and read the real scroller. ⚠ Native graphics: without them the text has no height and nothing scrolls.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class PromptScrollTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private fun sentences(n: Int) = (1..n).joinToString(" ") { "Sentence number $it of a long prompt." }
    private val long = sentences(40)
    private var node by mutableStateOf(Node("prompt", "core.prompt", params = mapOf("prompt" to long, "negative" to "blurry")))
    private var dice by mutableStateOf<PromptPacks.Dice?>(null)
    private var tick by mutableIntStateOf(0)
    private var writes = 0
    private lateinit var focusOwner: androidx.compose.ui.focus.FocusManager

    @androidx.compose.runtime.Composable
    private fun themed(material3: Boolean?, content: @androidx.compose.runtime.Composable () -> Unit) =
        if (material3 == null) content() else com.abrah.nightmare.ui.NightmareTheme(darkTheme = true, material3 = material3, content = content)

    /** [material3] null: no theme at all; else the app's own, with that switch off or on. */
    private fun show(material3: Boolean? = null, focus: Boolean = true) {
        rule.setContent { themed(material3) {
            focusOwner = androidx.compose.ui.platform.LocalFocusManager.current
            Box(Modifier.height(500.dp)) {
                NodeInspectorBody(
                    nodeId = "prompt",
                    node = node.copy(params = node.params + ("tick" to "$tick")),
                    type = NODE_TYPES["core.prompt"],
                    onSetParam = { _, name, value -> writes++; node = node.copy(params = node.params + (name to value)) },
                    onDelete = {},
                    onReset = {},
                    dice = dice,
                )
            }
        } }
        if (focus) rule.onNode(field).performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
    }

    private var field = hasSetTextAction() and hasText("Sentence number 1 of", substring = true)

    /** How far the text is scrolled inside its box, from the box's own scroller. ⚠ `getChildren$` ends in the name of Compose's module: another in 1.7, 1.12 and 1.13. */
    private fun inside(): Float {
        fun find(n: Any): Any? {
            val mods = (n as androidx.compose.ui.layout.LayoutInfo).getModifierInfo()
            mods.firstOrNull { it.modifier.javaClass.simpleName == "VerticalScrollLayoutModifier" }?.let { m ->
                return m.modifier.javaClass.getDeclaredField("scrollerPosition").apply { isAccessible = true }.get(m.modifier)
            }
            val kids = n.javaClass.methods.first { it.name.startsWith("getChildren\$") }.invoke(n) as List<*>
            return kids.firstNotNullOfOrNull { it?.let(::find) }
        }
        val s = find(rule.onNode(field).fetchSemanticsNode().layoutInfo)!!
        return s.javaClass.methods.first { it.name == "getOffset" }.invoke(s) as Float
    }

    private fun chosen() = rule.onNode(field).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]

    private fun select(a: Int, b: Int) {
        rule.onNode(field).performSemanticsAction(SemanticsActions.SetSelection) { it(a, b, false) }
        rule.waitForIdle()
    }

    private fun redraw() { tick++; rule.waitForIdle() }

    private val endHandle = SemanticsMatcher("the handle at the selection's end") { n ->
        n.config.any { it.key.name == "SelectionHandleInfo" && "SelectionEnd" in it.value.toString() }
    }

    /** ⭐ Two columns make a prompt longer than its box: it showed its last lines, for the caret stood at the end of a box nobody types in. */
    @Test
    fun aLongPromptShowsItsFirstLinesUntilItIsTypedIn() {
        show(focus = false)
        assertEquals("opened", 0f, inside(), 0f)
        node = node.copy(params = node.params + ("prompt" to sentences(50)))
        rule.waitForIdle()
        assertEquals("written from outside", 0f, inside(), 0f)
        rule.onNode(field).performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals("focus without a finger: the end", sentences(50).length, chosen().start)
        assertTrue("and it is in view", inside() > 0f)
        rule.runOnIdle { focusOwner.clearFocus() }
        rule.waitForIdle()
        assertEquals("typed in no more", 0f, inside(), 0f)
        assertEquals("a caret is no edit", 0, writes)
    }

    /** ⭐ The dice shows the first line of what it wrote, wherever the box stood (Abraham, 2027-01-01): scrolled by a finger, typed in at its end or its start. */
    @Test
    fun theDiceShowsTheFirstLine() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        PromptPacks.forget()
        PromptPacks.told(ctx)
        try {
            dice = PromptPacks.Dice("moss", PromptPacks.Pack("moss", listOf(PromptPacks.Entry("a", sentences(45)), PromptPacks.Entry("b", sentences(60)))))
            show(focus = false)
            fun roll(what: String) {
                val before = node.params["prompt"]
                assertTrue("$what: scrolled down", inside() > 300f)
                rule.onNode(hasContentDescription(ctx.getString(com.abrah.nightmare.R.string.roll_action))).performClick()
                rule.waitForIdle()
                assertTrue("$what: another prompt", node.params["prompt"] != before)
                assertEquals(what, 0f, inside(), 0f)
                assertEquals("$what: the cursor", androidx.compose.ui.text.TextRange.Zero, chosen())
            }
            fun swipe() {
                rule.onNode(field).performTouchInput { down(Offset(200f, 300f)); repeat(8) { moveBy(Offset(0f, -60f)) }; up() }
                rule.waitForIdle()
            }
            swipe()
            roll("nobody types in it")
            swipe()
            roll("…and again")
            rule.onNode(field).performSemanticsAction(SemanticsActions.RequestFocus)
            rule.waitForIdle()
            select(node.params.getValue("prompt").length, node.params.getValue("prompt").length)
            roll("typed in, at the end")
            rule.onNode(field).assertIsFocused()
            swipe()
            roll("typed in, at the start, and scrolled")
            rule.onNode(field).assertIsFocused()
        } finally {
            PromptPacks.forget()
            ctx.getSharedPreferences("prompt_packs", 0).edit().clear().commit()
        }
    }

    /** ⚠ …and a finger's caret is where it touched: before the first letter too, where the box is told nothing new. */
    @Test
    fun aTapPutsTheCaretWhereItTouched() {
        show(focus = false)
        rule.onNode(field).performTouchInput { click(Offset(50f, 80f)) }
        rule.waitForIdle()
        rule.onNode(field).assertIsFocused()
        assertEquals("before the first letter", 0, chosen().start)
        assertEquals(0f, inside(), 0f)
        rule.runOnIdle { focusOwner.clearFocus() }
        rule.waitForIdle()
        rule.onNode(field).performTouchInput { click(Offset(400f, 200f)) }
        rule.waitForIdle()
        assertTrue("${chosen()}", chosen().start in 1..200)
        assertEquals(0f, inside(), 0f)
    }

    @Test
    fun aRedrawnPageLeavesTheSelectedTextWhereItIs() {
        show()
        select(10, 900)
        select(10, 1100)
        val at = inside()
        assertTrue("the box shows the end that moved", at > 0f)
        redraw()
        assertEquals(at, inside(), 0f)
    }

    /** ⚠ The page redraws while a run counts, a preview arrives or a flow is saved: here after every movement. */
    @Test
    fun aHandleDraggedThroughALongPromptIsNotThrownBack() = drag(null, 14)

    /** As the app draws it: its type makes the text taller, so the way to the last line is longer. */
    @Test
    fun norInTheAppsOwnTheme() = drag(false, 24)

    /** The "Material 3 style" field takes another shape and other type: given anew each time, they would draw it again. */
    @Test
    fun norWithTheMaterial3Style() = drag(true, 24)

    private fun drag(material3: Boolean?, movements: Int) {
        show(material3)
        select(0, 0)
        rule.onNode(field).performTouchInput {
            down(Offset(120f, 200f)); advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100); up()
        }
        rule.onNode(endHandle).performTouchInput { down(center) }
        var at = 0f
        repeat(movements) { i ->
            rule.onNode(endHandle).performTouchInput { moveBy(Offset(1f, 22f)) }
            redraw()
            assertTrue("movement $i: ${inside()} after $at", inside() >= at)
            at = inside()
        }
        rule.onNode(endHandle).performTouchInput { up() }
        redraw()
        assertEquals("to the last line, and it stays", long.length, chosen().end)
        assertEquals(at, inside(), 0f)
        assertTrue(at > 500f)
    }

    /** A selection is no edit: written as one it saved the flow and asked for new previews, at every movement of a handle. */
    @Test
    fun selectingWritesNothing() {
        show()
        select(10, 900)
        select(20, 700)
        assertEquals(0, writes)
        rule.onNode(field).performTextInput("x")
        rule.waitForIdle()
        assertEquals(1, writes)
    }

    /** ⭐ Turning the phone restarts the screen: what was typed in the full screen editor was gone, and is nowhere else until Done. */
    @Test
    fun theFullScreenEditorKeepsItsTextWhenThePhoneTurns() {
        val turned = androidx.compose.ui.test.junit4.StateRestorationTester(rule)
        turned.setContent {
            Box(Modifier.height(500.dp)) {
                NodeInspectorBody("prompt", node, NODE_TYPES["core.prompt"], onSetParam = { _, _, _ -> writes++ }, onDelete = {}, onReset = {})
            }
        }
        rule.onAllNodes(hasContentDescription("Edit in full screen"))[0].performClick()
        rule.waitForIdle()
        val dialog = SemanticsMatcher("in the dialog") { node -> generateSequence(node) { it.parent }.any { it.config.contains(SemanticsProperties.IsDialog) } }
        rule.onNode(hasSetTextAction() and dialog).performTextInput(" Two more paragraphs.")
        rule.waitForIdle()
        turned.emulateSavedInstanceStateRestore()
        rule.onNode(hasSetTextAction() and dialog and hasText("Two more paragraphs.", substring = true)).assertExists()
        assertEquals("nothing is written before Done", 0, writes)
    }

    /** ⭐ Undo in a long prompt stays at the sentence that came back; it jumped to the last line, and the next ✕ took that one. */
    @Test
    fun undoStaysAtTheSentenceThatCameBack() {
        show()
        val at = long.indexOf("Sentence number 5 of")
        select(at + 3, at + 3)
        rule.onNode(hasContentDescription("Delete this tag")).performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription("Undo")).performClick()
        rule.waitForIdle()
        assertEquals(long, node.params["prompt"])
        val caret = chosen().end
        assertTrue("at $caret, sentence 5 is from $at", caret in at..at + "Sentence number 5 of a long prompt.".length)
    }

    @Test
    fun theFullScreenEditorStaysToo() {
        val far = sentences(150)
        node = node.copy(params = node.params + ("prompt" to far))
        show()
        rule.onAllNodes(hasContentDescription("Edit in full screen"))[0].performClick()
        rule.waitForIdle()
        val n = rule.onAllNodes(field).fetchSemanticsNodes().size
        field = field and SemanticsMatcher("in the dialog") { node -> generateSequence(node) { it.parent }.any { it.config.contains(SemanticsProperties.IsDialog) } }
        assertEquals("the page's box and the dialog's", 2, n)
        select(10, 900)
        select(10, far.length)
        val at = inside()
        assertTrue("it scrolls", at > 0f)
        redraw()
        assertEquals(at, inside(), 0f)
    }
}

/** Robolectric has no surface for the magnifier over a handle. Named in `robolectric.properties`, so every class shares one sandbox. */
@org.robolectric.annotation.Implements(android.widget.Magnifier::class)
class NoMagnifier {
    @org.robolectric.annotation.Implementation fun show(x: Float, y: Float) = Unit
    @org.robolectric.annotation.Implementation fun show(x: Float, y: Float, mx: Float, my: Float) = Unit
    @org.robolectric.annotation.Implementation fun dismiss() = Unit
    @org.robolectric.annotation.Implementation fun update() = Unit
}
