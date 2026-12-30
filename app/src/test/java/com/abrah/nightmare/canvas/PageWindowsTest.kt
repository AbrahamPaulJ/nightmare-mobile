package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.DescribeMode
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.Graph
import com.abrah.nightmare.HexAnima
import com.abrah.nightmare.ImageCaption
import com.abrah.nightmare.ImageTagger
import com.abrah.nightmare.MainView
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.PromptPacks
import com.abrah.nightmare.R
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.sources
import com.abrah.nightmare.ui.DefaultZoom
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.vlm.VisionDescriber
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * ⭐⭐ Every window that opens from the two-column page and takes a keyboard stays open when it comes (Abraham, 2026-12-31: "all of em have
 * glitches, some even infinite animation glitch", "opening keyboard to type force closes the window").
 *
 * ⚠ The test plays Android's part ([android]): a focused field in a window brings the keyboard, which the PAGE's window is told of too, and
 * without such a field it goes. A page that answers the keyboard by closing the window, and opens it again without one, never comes to rest.
 * Turned sideways and back it stays too, with the letter typed in it: the page is then built of other rows ([PageWindows]).
 * On 1.6.494b's page most of these closed. ⚠ The endless one was NOT seen there, also not from a page being typed in: no line proves it is gone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xhdpi")
class PageWindowsTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val loras = (1..8).map { "window-test-$it.safetensors" }
    private var state by mutableStateOf(flow(moss = false))
    private var zoom by mutableStateOf(DefaultZoom.TWO80)
    /** A page made new for each line of the table, so that one window lost takes nothing from the next. */
    private var page by mutableIntStateOf(0)
    private var keys = 0
    private val made = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).asImageBitmap()
    private val undo = mutableListOf<() -> Unit>()

    private fun loraDir() = BackendProcess.lorasDir(rule.activity).apply { mkdirs() }

    @Before
    fun up() {
        // ⭐ As on his phone: the vision model is offered, whose instructions are what one types in Describe.
        lazily(VisionDescriber, "offered", true)
        lazily(DescribeMode, "models", listOf(ImageCaption, ImageTagger, VisionDescriber))
        val more = Prefs.moreOptionsOpen
        Prefs.setMoreOptionsOpen(rule.activity, true)
        val negative = Prefs.negativeOpen
        undo += { Prefs.setMoreOptionsOpen(rule.activity, more); Prefs.setNegativeOpen(rule.activity, negative) }
        for (n in loras) File(loraDir(), n).writeText(n)
        for (f in listOf("anima", "moss")) PromptPacks.put(f, PromptPacks.Pack(f, listOf(PromptPacks.Entry("a", "a small bakery at dawn"), PromptPacks.Entry("b", "a lighthouse in a storm"))))
    }

    @After
    fun down() {
        undo.asReversed().forEach { it() }
        for (n in loras) File(loraDir(), n).delete()
        PromptPacks.forget()
        rule.activity.getSharedPreferences("prompt_packs", 0).edit().clear().commit()
        rule.activity.getSharedPreferences("vlm", 0).edit().clear().commit()
    }

    /** A `by lazy` answered for this test: what it had, or that it had nothing yet, comes back after it. */
    private fun lazily(owner: Any, name: String, value: Any) {
        val at = generateSequence<Class<*>>(owner.javaClass) { it.enclosingClass }
            .flatMap { it.declaredFields.asSequence() }.first { it.name == "$name\$delegate" }.apply { isAccessible = true }
        val lazy = at.get(owner)
        val held = lazy.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        val was = held.get(lazy)
        held.set(lazy, value)
        undo += { held.set(lazy, was) }
    }

    private fun flow(moss: Boolean): CanvasState {
        val type = if (moss) SdSampler.MOSS else SdSampler.ANIMA_DIT
        val nodes = listOf(
            Node("prompt", "core.prompt", params = mapOf("prompt" to "a cat on grass", "negative" to "blurry hands")),
            Node(
                "generate", type.name, inputs = sources("prompt" to "prompt"),
                params = if (moss) mapOf("model" to HexAnima.MOSS_ID, com.abrah.nightmare.MossLayout.PARAM to com.abrah.nightmare.MossLayout.write(com.abrah.nightmare.MossLayout.Layout(listOf(com.abrah.nightmare.MossLayout.Box("text", "a title", "EXPLORE", 0.1, 0.1, 0.9, 0.3)))))
                else mapOf("model" to "anima_turbo_1_1", "loras" to "${loras[0]}@0.8"),
            ),
            Node("output", "core.output", inputs = sources("media" to "generate")),
        )
        return CanvasState(Workflow(Graph(nodes), nodes.withIndex().associate { (i, n) -> n.id to Pt(i * 400f, 0f) })).withView(null)
            .copy(previews = mapOf("output" to ("p" to 1f)), rendered = mapOf("output" to "p"))
    }

    private fun show(set: (@androidx.compose.runtime.Composable () -> Unit) -> Unit = { rule.setContent(it) }) {
        set {
            val now = com.abrah.nightmare.ui.shortWindow()
            androidx.compose.runtime.SideEffect { short = now }
            NightmareTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize()) {
                    key(page) {
                        CanvasScreen(
                            state = state, types = NODE_TYPES, status = emptyMap(), busy = false, image = null, onGesture = { state = it }, onEdit = { e -> state = e(state) },
                            imageFor = { made }, onRun = {}, onBack = {}, mainView = MainView.NODES, nodesVertical = true, zoom = zoom, onZoom = {},
                            onDescribe = { _, _, _, _ -> }, onEnhance = { _, _, _, _, _ -> }, onTranslate = { _, _, _ -> }, onImportLora = {}, onBrowseLoras = {}, onDeleteLora = {},
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun text(id: Int, vararg a: Any) = rule.activity.getString(id, *a)
    private val inWindow = SemanticsMatcher("in a window") { n -> generateSequence(n) { it.parent }.any { it.config.contains(SemanticsProperties.IsDialog) } }
    private fun dialogs() = rule.onAllNodes(isDialog()).fetchSemanticsNodes().size
    private val fields get() = rule.onAllNodes(hasSetTextAction() and inWindow)

    private fun keyboard(dp: Int) {
        keys = dp
        rule.runOnUiThread {
            val px = (dp * rule.activity.resources.displayMetrics.density).toInt()
            ViewCompat.dispatchApplyWindowInsets(
                rule.activity.window.decorView,
                WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px)).build(),
            )
        }
        rule.waitForIdle()
    }

    private var isCovered = false
    private fun covered(on: Boolean) {
        isCovered = on
        rule.runOnUiThread {
            android.view.ViewTreeObserver::class.java.getDeclaredMethod("dispatchOnWindowFocusChange", Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(rule.activity.window.decorView.viewTreeObserver, !on)
        }
        rule.waitForIdle()
    }

    /** ⭐ What Android does by itself, until there is nothing left to do: how often the keyboard came or went, [ROUNDS] when it has no end. */
    private fun android(): Int {
        repeat(ROUNDS) { n ->
            if (isCovered != dialogs() > 0) covered(!isCovered)
            val typing = hasSetTextAction() and isFocused()
            // ⚠ With no window over it, the page's own field that is still being typed in.
            val want = if (rule.onAllNodes(if (isCovered) typing and inWindow else typing).fetchSemanticsNodes().isNotEmpty()) KEYS else 0
            if (want == keys) return n
            keyboard(want)
        }
        return ROUNDS
    }

    /** One line of the table. [taps]: from the page's icon to the window with the field, each tap a real one; [then]: a window over that one. */
    private inner class Line(val name: String, val taps: List<() -> Unit>, val moss: Boolean = false, val types: Boolean = true, val then: (() -> Unit)? = null)

    private fun tap(what: SemanticsMatcher, nth: Int = 0): () -> Unit = {
        // ⚠ The LoRA list and its notes are read off the main thread: its window comes with them.
        rule.waitUntil(5_000) { rule.onAllNodes(what).fetchSemanticsNodes().size > nth }
        rule.onAllNodes(what)[nth].let { n -> runCatching { n.performScrollTo() }; n.performClick() }
        rule.waitForIdle()
    }
    private fun icon(id: Int, nth: Int = 0) = tap(hasContentDescription(text(id)), nth)
    private fun word(id: Int) = tap(hasText(text(id)) and inWindow)

    private fun table(): List<Line> {
        val others = word(R.string.prompts_others)
        val new = word(R.string.prompts_new)
        val leave = word(R.string.cancel)
        val qwen = arrayOf(tap(hasText(text(R.string.enhance_model)) and inWindow), tap(hasText(text(R.string.describe_vlm))))
        val list = tap(hasText("LoRAs"))
        return listOf(
            Line("Expand, prompt", listOf(icon(R.string.prompt_expand))),
            Line("Expand, negative", listOf(icon(R.string.prompt_expand, 1))),
            Line("Prompt list", listOf(icon(R.string.inspector_sweep_this))),
            Line("Describe", listOf(icon(R.string.describe_action), *qwen)),
            Line("Describe, new prompt", listOf(icon(R.string.describe_action), *qwen, others, new), then = leave),
            Line("Describe, negative", listOf(icon(R.string.describe_action, 1))),
            Line("Describe, negative, new prompt", listOf(icon(R.string.describe_action, 1), others, new), then = leave),
            Line("Enhance", listOf(icon(R.string.enhance_action))),
            Line("Enhance, new prompt", listOf(icon(R.string.enhance_action), others, new), then = leave),
            Line("Dice", listOf(icon(R.string.roll_action)), types = false),
            Line("LoRA search", listOf(list)),
            Line("LoRA weight", listOf(list, tap(hasText("0.8") and inWindow))),
            Line("LoRA note", listOf(list, tap(hasContentDescription(text(R.string.lora_cd_note, loras[0]))))),
            Line("LoRA folder", listOf(list, tap(hasContentDescription(text(R.string.lora_cd_note, loras[0]))), word(R.string.lora_folder_new))),
            Line("MOSS Layout", listOf(tap(hasText(text(R.string.layout_tab)))), moss = true),
        )
    }

    /** The page's own view of the phone, so that a turn it did not see is no proof. */
    private var short = false

    /** ⭐ The phone turned, as `configChanges` has it: the same screen, and every window is told. */
    private fun turn(sideways: Boolean) {
        turnPhone(rule.activity, sideways)
        rule.waitForIdle()
        check(short == sideways) { "the page was not turned" }
        checkTurned(rule.activity, sideways)
    }

    /** There and back; [left]: what is still there. */
    private fun turned(left: () -> Boolean): String? {
        for (sideways in listOf(true, false)) {
            turn(sideways)
            if (android() == ROUNDS) return "no end, turned"
            if (!left()) return if (sideways) "lost as the phone was turned" else "lost as the phone was turned back"
        }
        return null
    }

    /** What is wrong with [l], or null. */
    private fun walk(l: Line, turns: Boolean): String? {
        for (t in l.taps) t()
        val open = dialogs()
        if (open == 0) return "did not open"
        if (!l.types) {
            android().let { if (it == ROUNDS) return "no end" }
            if (dialogs() != open) return "closed"
            return if (turns) turned { dialogs() == open } else null
        }
        val last = { fields.fetchSemanticsNodes().lastIndex }
        if (last() < 0) return "has no field"
        // ⚠ In sight first: a tap on a field below a sheet's end is a tap outside it.
        fields[last()].let { f -> runCatching { f.performScrollTo() }; f.performClick() }
        android().let { n -> if (n == ROUNDS) return "no end: the keyboard comes and goes $n times" else if (dialogs() != open) return "closed by its keyboard, ${dialogs()} of $open left" }
        fields[last()].performTextInput("7")
        val typed = { fields.fetchSemanticsNodes().lastOrNull()?.config?.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty() }
        if ("7" !in typed()) return "the letter is not there: ${typed()}"
        repeat(2) { n ->
            keyboard(0)
            if (dialogs() != open || "7" !in typed()) return "closed as the keyboard went, time ${n + 1}"
            keyboard(KEYS)
            if (dialogs() != open || "7" !in typed()) return "closed as the keyboard came, time ${n + 1}"
        }
        if (turns) turned { dialogs() == open && "7" in typed() }?.let { return it }
        l.then?.let { t ->
            t()
            android().let { if (it == ROUNDS) return "no end with its popup" }
            if (dialogs() != open + 1) return "its popup: ${dialogs()} windows, not ${open + 1}"
        }
        // ⭐ At rest: nothing measures the page any more.
        val was = NodePagePolicy.passes
        repeat(20) { rule.mainClock.advanceTimeByFrame() }
        rule.waitForIdle()
        return "the page goes on: ${NodePagePolicy.passes - was} times".takeIf { NodePagePolicy.passes != was }
    }

    @Test
    fun everyWindowKeepsItsKeyboard() {
        show()
        covered(false)
        val wrong = mutableListOf<String>()
        for (l in table()) for (z in DefaultZoom.entries.filter { it.columns }) {
            rule.runOnIdle { page++; zoom = z; state = flow(l.moss) }
            rule.waitForIdle()
            // ⚠ What the line before typed into the app's instructions is a prompt of the person's own.
            rule.activity.getSharedPreferences("vlm", 0).edit().clear().commit()
            covered(false)
            // ⭐ Every other step from a page being typed in: its own keyboard goes as the window comes.
            if (z == DefaultZoom.TWO70 || z == DefaultZoom.TWO50) {
                rule.onAllNodes(hasSetTextAction())[0].performClick()
                android()
            }
            val said = runCatching { walk(l, turns = z == DefaultZoom.TWO60) }.getOrElse { e -> "${e.javaClass.simpleName}: ${e.message.orEmpty().lines().first().take(160)}" }
            println("PageWindows ${z.name} ${l.name}: ${said ?: "stays"}")
            if (short) turn(false)
            if (said != null) wrong += "${z.name} ${l.name}: $said"
            keyboard(0)
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    private val slider = SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.SetProgress) and inWindow
    private fun move(to: Float) {
        rule.onAllNodes(slider)[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(to) }
        rule.waitForIdle()
    }
    private fun param(node: String, name: String) = state.workflow.graph.byId.getValue(node).params[name]
    /** From the page, scrolled to. [end]: what stands after the words in the row and is no part of them (dp of the page). */
    private fun row(what: SemanticsMatcher, end: Float = 0f) {
        runCatching { rule.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())[0].performScrollToNode(what) }
        rule.waitUntil(5_000) { rule.onAllNodes(what).fetchSemanticsNodes().isNotEmpty() }
        // ⭐ In the middle of the whole row, where a finger lands: the (i) was there, which only explains.
        val after = end * rule.activity.resources.displayMetrics.density * zoom.scale
        rule.onAllNodes(what)[0].performTouchInput { click(androidx.compose.ui.geometry.Offset((width + after) / 2, centerY)) }
        rule.waitForIdle()
        assertEquals("the window is open", 1, dialogs())
        covered(true)
    }

    private fun words(id: Int) = hasText(text(id)) and androidx.compose.ui.test.hasClickAction()
    private fun openTheFolds() {
        val was = Prefs.postOpen
        undo += { Prefs.setPostOpen(rule.activity, was) }
        Prefs.setPostOpen(rule.activity, true)
        rule.runOnIdle { page++; state = flow(false).setParams("generate", mapOf("fix_faces" to "true")) }
        rule.waitForIdle()
    }

    /** ⭐ A finger in the middle of a row that opens a window gets the window, never the explanation behind its (i). */
    @Test
    fun theMiddleOfARowOpensItsWindow() {
        show()
        for (z in listOf(DefaultZoom.NORMAL, DefaultZoom.TWO60, DefaultZoom.TWO50)) for (id in listOf(R.string.detect_settings, R.string.post_upscale_title, R.string.post_adjust_title)) {
            zoom = z
            openTheFolds()
            covered(false)
            row(words(id), if (id == R.string.detect_settings) 0f else com.abrah.nightmare.ui.ROW_END.value)
            // A bubble is no dialog, and it would be open beside none.
            rule.onNode(hasText(text(if (id == R.string.detect_settings) R.string.detect_settings_sub else if (id == R.string.post_upscale_title) R.string.post_upscale_desc else R.string.post_adjust_desc))).assertDoesNotExist()
        }
    }

    /** The (i) of the rows [ids], scrolled to: each stands in one line with the others, and its name ends before it. */
    private fun inOneLine(vararg ids: Int) {
        val at = ids.map { id ->
            val info = hasContentDescription(text(R.string.cd_info_about, text(id)))
            runCatching { rule.onAllNodes(androidx.compose.ui.test.hasScrollToNodeAction())[0].performScrollToNode(info) }
            val i = rule.onNode(info).fetchSemanticsNode().boundsInRoot
            val name = rule.onAllNodes(hasText(text(id)), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.first { it.center.y in i.top..i.bottom }
            // ⚠ The button is 48dp in a place of 40: 4dp of it reach over the name's end.
            org.junit.Assert.assertTrue("$zoom ${text(id)}: $name under $i", name.right <= i.left + 5f * rule.activity.resources.displayMetrics.density)
            i.center.x
        }
        for (x in at) assertEquals("$zoom ${ids.map { text(it) }}: $at", at.first(), x, 1.01f)
    }

    private fun everyInfoInOneLine() {
        show()
        for (z in DefaultZoom.entries) {
            zoom = z
            openTheFolds()
            inOneLine(R.string.knob_fix_faces, R.string.detect_settings, R.string.knob_fix_hands)
            inOneLine(R.string.post_upscale_title, R.string.post_colour_title, R.string.post_adjust_title)
        }
    }

    /** ⭐ The (i)s of a list stand under each other, where one row ends in an arrow and the next in a switch too. */
    @Test fun theInfosStandInOneLine() = everyInfoInOneLine()
    @Test @Config(qualifiers = "ru-w384dp-h832dp-xhdpi", fontScale = 1.3f) fun theInfosStandInOneLineInRussianWithLargeText() = everyInfoInOneLine()

    /** ⭐ Fix faces' settings are written as they move: what was moved shows after the turn, and a slider moved sideways is written too. */
    @Test
    fun theDetectionSettingsStay() {
        zoom = DefaultZoom.TWO60
        show()
        rule.runOnIdle { state = state.setParams("generate", mapOf("fix_faces" to "true")) }
        rule.waitForIdle()
        row(hasText(text(R.string.detect_settings)) and androidx.compose.ui.test.hasClickAction())
        val (conf) = com.abrah.nightmare.detail.Detailer.keys(com.abrah.nightmare.detail.PartDetector.Part.FACE)
        val range = com.abrah.nightmare.detail.Detailer.CONF_RANGE
        move(range.endInclusive)
        val high = param("generate", conf)!!.toFloat()
        turn(true)
        assertEquals("open, turned", 1, dialogs())
        val shown = rule.onAllNodes(slider)[0].fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertEquals("what was moved shows", high, shown, 0.02f)
        move(range.start)
        org.junit.Assert.assertTrue("moved sideways", param("generate", conf)!!.toFloat() < high)
        turn(false)
        assertEquals("open, turned back", 1, dialogs())
    }

    /** ⭐ The colours land when their window closes: until then what was moved is only in it. */
    @Test
    fun theColourSettingsStay() {
        val was = Prefs.postOpen
        undo += { Prefs.setPostOpen(rule.activity, was) }
        Prefs.setPostOpen(rule.activity, true)
        zoom = DefaultZoom.TWO60
        show()
        row(words(R.string.post_adjust_title), com.abrah.nightmare.ui.ROW_END.value)
        move(1f)
        for (sideways in listOf(true, false)) { turn(sideways); assertEquals("open, sideways $sideways", 1, dialogs()) }
        word(R.string.crop_done)()
        assertEquals(0, dialogs())
        val moved = param("output", com.abrah.nightmare.MediaOutputNode.BRIGHTNESS)?.toFloatOrNull() ?: 0f
        org.junit.Assert.assertTrue("moved before the turn: $moved", moved > 0f)
    }

    /** ⭐ …and a screen drawn anew (another text size, dark mode) has the window again, with what was typed: its knob hands it over a step later. */
    @Test
    fun aWindowOutlivesANewScreen() {
        val tester = androidx.compose.ui.test.junit4.StateRestorationTester(rule)
        zoom = DefaultZoom.TWO60
        show(tester::setContent)
        icon(R.string.enhance_action)()
        word(R.string.prompts_others)()
        word(R.string.prompts_new)()
        fields[0].performTextInput("Hat")
        val open = dialogs()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals(open, dialogs())
        rule.onNode(hasText("Hat") and hasSetTextAction() and inWindow).assertExists()
    }

    private companion object {
        const val KEYS = 300
        const val ROUNDS = 12
    }
}
