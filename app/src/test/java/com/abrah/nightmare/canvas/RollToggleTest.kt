package com.abrah.nightmare.canvas

import android.content.Context
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.Node
import com.abrah.nightmare.PromptPacks
import com.abrah.nightmare.PromptTokens
import com.abrah.nightmare.R
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The dice on the prompt box (Abraham, 2026-12-30): each tap replaces the text, Undo under the box brings back his own. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h500dp-xhdpi")
class RollToggleTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val one = "a small bakery at dawn seen from across a wet street, warm light in the windows, a bicycle leaning on the wall, light rain"
    private val two = "a lighthouse on a cliff in a storm, waves breaking far below, one lit window"
    private var params by mutableStateOf(mapOf("prompt" to "my own words", "negative" to "blurry"))
    private var shown by mutableStateOf(true)
    private var hasDice by mutableStateOf(true)
    private var hasList by mutableStateOf(true)
    private var rolls: PromptRolls? = null
    private val prompt get() = params.getValue("prompt")

    @Before
    @After
    fun clean() {
        PromptPacks.forget()
        ctx.getSharedPreferences("prompt_packs", 0).edit().clear().commit()
    }

    private fun dice() = rule.onNodeWithContentDescription(ctx.getString(R.string.roll_action))
    private fun undo() = rule.onNodeWithText(ctx.getString(R.string.tag_undo))
    private fun noUndo() = rule.onAllNodesWithText(ctx.getString(R.string.tag_undo)).assertCountEquals(0)
    private fun roll(): String { dice().performClick(); rule.waitForIdle(); return prompt }

    /** ⚠ With all the row can hold: a page without Describe and Enhance is two icons shorter than the real one. */
    private fun page(family: String = "moss", advanced: Boolean = false, dark: Boolean = true, budget: PromptTokens.Budget? = null) {
        val pack = PromptPacks.Pack(family, listOf(PromptPacks.Entry("a", one), PromptPacks.Entry("b", two)))
        rule.setContent {
            NightmareTheme(darkTheme = dark) { androidx.compose.runtime.CompositionLocalProvider(LocalPromptRolls provides rolls) { Surface { if (shown) NodeInspectorBody(
                nodeId = "prompt", node = Node("prompt", "core.prompt", params = params), type = com.abrah.nightmare.NODE_TYPES["core.prompt"],
                onSetParam = { _, k, v -> params = params + (k to v) }, onDelete = {}, nodeActions = advanced,
                promptBudget = budget, dice = PromptPacks.Dice(family, pack.takeIf { hasList }).takeIf { hasDice }, canSweep = true,
                onDescribe = { _, _, _, _ -> }, onEnhance = { _, _, _, _, _ -> }, onTranslate = { _, _, _ -> },
            ) } } }
        }
        rule.waitForIdle()
    }

    @Test
    fun aTapReplacesAndUndoBringsHisOwnWordsBack() {
        page()
        noUndo()
        val first = roll()
        val second = roll()
        assertEquals(setOf(one, two), setOf(first, second))
        assertEquals("nothing but the prompt changes", "blurry", params["negative"])
        undo().performClick()
        rule.waitForIdle()
        assertEquals("my own words", prompt)
        noUndo()
        rule.onNode(hasSetTextAction() and hasText("my own words")).assertExists()
    }

    @Test
    fun undoOutlivesTheClosedPageAndEndsWithAnEdit() {
        page()
        val rolled = roll()
        shown = false; rule.waitForIdle(); shown = true; rule.waitForIdle()
        undo().assertExists()
        rule.onNode(hasSetTextAction() and hasText(rolled)).performTextReplacement("$rolled, at night")
        rule.waitForIdle()
        noUndo()
        // ⚠ …and his edit is what the next roll keeps.
        assertEquals("$rolled, at night", prompt)
        roll()
        assertEquals("$rolled, at night", PromptPacks.undoOf("prompt", prompt))
    }

    /** ⭐ The usual case: type, then tap the dice. The box is still being edited, and one tap brings his words back from any number of rolls. */
    @Test
    fun undoIsThereWhileTheBoxIsEdited() {
        page()
        rule.onNode(hasSetTextAction() and hasText("my own words")).performTextReplacement("words I just typed")
        rule.waitForIdle()
        rule.onNodeWithContentDescription(ctx.getString(R.string.tag_heavier)).assertExists()
        roll(); roll(); rollToTwo()
        rule.onNodeWithContentDescription(ctx.getString(R.string.tag_heavier)).assertExists()
        rule.onRoot().captureRoboImage(goldenPath(this, "inspector-prompt-dice-editing"))
        undo().performClick()
        rule.waitForIdle()
        assertEquals("words I just typed", prompt)
        noUndo()
    }

    /** ⚠ A photo wired in since, or another model: the dice goes, the rolled text stays, and so does the way back. */
    @Test
    fun undoStaysWhenTheDiceGoes() {
        page()
        roll()
        hasDice = false; rule.waitForIdle()
        rule.onAllNodesWithContentDescription(ctx.getString(R.string.roll_action)).assertCountEquals(0)
        undo().performClick()
        rule.waitForIdle()
        assertEquals("my own words", prompt)
    }

    /** ⭐ No list for this model yet: the dice asks for it and changes nothing; the first prompt goes into the box as it is by then. */
    @Test
    fun withoutAListItAsksForIt() {
        hasList = false
        val asked = mutableListOf<Pair<String, String>>()
        var land: (String) -> Unit = {}
        rolls = PromptRolls({ node, family, done -> asked += node to family; land = done }, {})
        page()
        roll()
        assertEquals(listOf("prompt" to "moss"), asked)
        assertEquals("my own words", prompt)
        noUndo()
        PromptPacks.note(ctx, "prompt", "my own words", one)
        rule.runOnIdle { land(one) }
        rule.waitForIdle()
        assertEquals(one, prompt)
        undo().performClick()
        rule.waitForIdle()
        assertEquals("my own words", prompt)
    }

    @Test
    fun aHoldOnlyShowsTheName() {
        page()
        dice().performTouchInput { longClick() }
        rule.waitForIdle()
        assertEquals("my own words", prompt)
    }

    /** ⚠ Enhance and Translate come and go with the text: tap, tap, tap must meet the dice every time. */
    @Test
    fun theDiceNeverMoves() {
        params = params + ("prompt" to "")
        page()
        fun at() = dice().fetchSemanticsNode().boundsInRoot
        val before = at()
        roll()
        assertEquals(before, at())
        params = params + ("prompt" to "кот на траве")
        rule.waitForIdle()
        assertEquals(before, at())
    }

    // ---- the pictures ----

    /** ⚠ The dice is random, a picture is not: rolls on until [two] stands there. Two prompts and no repeat, so one more roll is enough. */
    private fun rollToTwo() { if (roll() != two) assertEquals(two, roll()) }

    private fun shoot(name: String, text: String? = null) {
        if (text != null) { params = params + ("prompt" to text); rule.waitForIdle() } else rollToTwo()
        rule.onRoot().captureRoboImage(goldenPath(this, name))
    }

    /** ⚠ The count beside the box's name, as with Anima's vocabulary on the phone: put where [PromptTokens] keeps what it counted. */
    private fun counted(vararg texts: String, used: Int = 128) {
        val cache = PromptTokens::class.java.getDeclaredField("cache").apply { isAccessible = true }.get(PromptTokens)
        @Suppress("UNCHECKED_CAST") texts.forEach { (cache as MutableMap<String, Int>)["ANIMA:$it"] = used }
    }

    private fun at(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    /** The prompt's own icons: the negative box under it has the first one too. */
    private fun row() = rule.onAllNodesWithContentDescription(ctx.getString(R.string.prompt_expand)).onFirst().fetchSemanticsNode().boundsInRoot

    /** ⭐ The name with its count and the row of icons do not touch. */
    private fun apart() {
        assertTrue("${at("  128/512")} runs into ${row()}", at("  128/512").right <= row().left)
        rule.onAllNodesWithText("128/512", useUnmergedTree = true).assertCountEquals(0)
    }

    /** ⭐ No room for the count: it is whole, once, on the right of [line] under the box, and the name stays free of the icons. */
    private fun under(line: String) {
        rule.onAllNodesWithText("  128/512", useUnmergedTree = true).assertCountEquals(0)
        val count = at("128/512")
        val beside = at(line)
        val name = at(ctx.getString(R.string.knob_prompt))
        assertTrue("$name runs into ${row()}", name.right <= row().left)
        assertTrue("$count is under the icons ${row()}", count.top >= row().bottom)
        assertTrue("$count beside $beside", count.left >= beside.right && count.center.y in beside.top - 8f..beside.bottom + 8f)
    }

    @Test fun own() { page(); shoot("inspector-prompt-dice-own", "my own prompt: a cat on grass") }
    @Test fun rolled() { page(); shoot("inspector-prompt-dice") }
    @Test fun light() { page(dark = false); shoot("inspector-prompt-dice-light") }
    @Test fun advanced() { page(advanced = true); shoot("inspector-prompt-dice-advanced") }

    @Test @Config(qualifiers = "w360dp-h500dp-xhdpi")
    fun anima360() { counted(one, two); page("anima", budget = PromptTokens.Budget.ANIMA); shoot("inspector-prompt-dice-w360-anima"); apart() }

    @Test @Config(qualifiers = "w360dp-h500dp-xhdpi")
    fun animaRussianText360() {
        val ru = "кот на траве, солнечный день"
        counted(ru); page("anima", budget = PromptTokens.Budget.ANIMA); shoot("inspector-prompt-dice-w360-anima-translate", ru)
        under(ctx.getString(R.string.hint_what_draw))
    }

    /** ⚠ While he types the toolbar has that line's place: the count stays above, and the name gives way. */
    @Test @Config(qualifiers = "w360dp-h500dp-xhdpi")
    fun animaRussianTextEditing360() {
        val ru = "кот на траве, солнечный день"
        counted(ru); page("anima", budget = PromptTokens.Budget.ANIMA)
        rule.onNode(hasSetTextAction() and hasText("my own words")).performTextReplacement(ru); rule.waitForIdle()
        apart()
        rule.onRoot().captureRoboImage(goldenPath(this, "inspector-prompt-dice-w360-anima-editing"))
    }

    /** ⭐ Over the limit it is red under the box too. */
    @Test @Config(qualifiers = "w320dp-h500dp-xhdpi")
    fun overTheLimit320() {
        counted(one, two, used = 700); page("anima", budget = PromptTokens.Budget.ANIMA); shoot("inspector-prompt-dice-w320-anima-over")
        at("700/512")
    }

    @Test @Config(qualifiers = "w360dp-h500dp-xhdpi", fontScale = 1.3f)
    fun largeFont360() { counted(one, two); page("anima", budget = PromptTokens.Budget.ANIMA); shoot("inspector-prompt-dice-w360-font130"); whole() }

    /** ⭐ Wherever it stands: once, and not under the icons. */
    private fun whole() {
        val above = rule.onAllNodesWithText("  128/512", useUnmergedTree = true).fetchSemanticsNodes()
        if (above.isEmpty()) under(ctx.getString(R.string.tag_undo)) else apart()
    }

    @Test @Config(qualifiers = "w320dp-h500dp-xhdpi")
    fun moss320() { page(); shoot("inspector-prompt-dice-w320-moss") }

    @Test @Config(qualifiers = "w320dp-h500dp-xhdpi")
    fun anima320() { counted(one, two); page("anima", budget = PromptTokens.Budget.ANIMA); shoot("inspector-prompt-dice-w320-anima"); under(ctx.getString(R.string.tag_undo)) }

    @Test @Config(qualifiers = "ru-w320dp-h500dp-xhdpi")
    fun russian320() { counted(one, two); page("anima", budget = PromptTokens.Budget.ANIMA); shoot("inspector-prompt-dice-w320-ru"); under(ctx.getString(R.string.tag_undo)) }
}
