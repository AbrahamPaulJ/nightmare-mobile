package com.abrah.nightmare.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⚠⚠⚠ **Every control on the canvas bars is DRAWN on a narrow phone.**
 *
 * Reported from the phone 2026-09-23 with a screenshot: no Settings gear in the
 * header and "+ Node" an empty outlined box. The phone is 1080px at 450dpi —
 * 384dp — and every golden was 411dp, where both rows have just enough room. A
 * golden only fails if somebody looks at it, so this ASSERTS a width: a control
 * squeezed to zero or clipped to nothing is a number, not a picture.
 *
 * ⚠⚠ 384dp is the phone this was found on, but Robolectric's font is
 * NARROWER than the phone's, so the old layout passes at 384dp here. Checked
 * against the old layout 2026-09-23: it fails at 360dp, which is therefore the
 * case that guards this, and 320dp is margin.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NarrowPhoneTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private fun screen() {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                CanvasScreen(
                    state = CanvasState(defaultWorkflow()).withView(null),
                    types = NODE_TYPES,
                    status = emptyMap(),
                    busy = false,
                    image = null,
                    onGesture = {}, onRun = {}, onBack = {},
                    backendUp = true,
                    flowName = "unsaved flow",
                    flowDirty = true,
                    modelLabel = "Absolute Reality",
                )
            }
        }
    }

    private fun assertDrawn() {
        screen()
        val model = rule.onNodeWithText("Absolute Reality").getBoundsInRoot()
        assertTrue("the model squeezed to ${model.width}", model.width >= 40.dp)
        for (cd in listOf("save this flow", "Menu", "Next view", "Results")) {
            val b = rule.onNodeWithContentDescription(cd).getBoundsInRoot()
            assertTrue("$cd squeezed to ${b.width}", b.width >= 24.dp)
        }
        // ⚠ The LABEL's width, not the button's: a clipped label inside a
        // button that kept its min width is exactly the empty box reported.
        val add = rule.onNodeWithText("+ Node").getBoundsInRoot()
        assertTrue("+ Node clipped to ${add.width}", add.width >= 30.dp)
        val run = rule.onNodeWithText("Run").getBoundsInRoot()
        assertTrue("Run clipped to ${run.width}", run.width >= 20.dp)
        // ⭐ (2026-12-30) + Node, the zoom and the locks stand on the canvas, above the flat bar; Run at its right, the seed at its left.
        assertTrue("+ Node beside Run, not above it", add.bottom <= run.top)
        val lock = rule.onNodeWithContentDescription("Lock the zoom").getBoundsInRoot()
        assertTrue("the locks beside Run, not above it", lock.bottom <= run.top)
        val seed = rule.onNodeWithText("seed: random").getBoundsInRoot()
        assertTrue("the seed at $seed, Run at $run", seed.right <= run.left && seed.width >= 40.dp)
        val screen = rule.onRoot().getBoundsInRoot()
        assertTrue("Run at $run does not reach the right edge of $screen", screen.right - run.right <= 20.dp)
    }

    @Test @Config(qualifiers = "w384dp-h832dp-xxhdpi")
    fun theS25UltraDrawsEveryControl() = assertDrawn()

    @Test @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun a360dpPhoneDrawsEveryControl() = assertDrawn()

    @Test @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun a320dpPhoneDrawsEveryControl() = assertDrawn()

    /** ⭐ The first word as large as it can be, the rest under it; then broken anywhere, in one size; always an answer. */
    @Test
    fun theNamesLettersShrinkUntilItFits() {
        assertEquals(NameFit(14f, 12f), fitName(alone = false) { true })
        assertEquals("the rest gives way before the first word", NameFit(11f, 7f), fitName(alone = false) { !it.broken && it.first <= 11f && it.rest <= 7f })
        assertEquals("never as large as the first word", NameFit(10f, 9f), fitName(alone = false) { it.first <= 10f })
        assertEquals(NameFit(9f, 0f), fitName(alone = true) { it.first <= 9f })
        assertEquals(NameFit(8.5f, 0f, broken = true), fitName(alone = true) { it.first <= 8.5f })
        assertEquals(NameFit(5f, 0f, broken = true), fitName(alone = false) { it.broken && it.first <= 5f })
    }

    /** ⭐ A file's name breaks after its own marks, and inside a piece only where the piece alone is too wide. */
    @Test
    fun aLongNamesLines() {
        fun lines(name: String, most: Int) = nameLines(name) { it.length <= most }
        assertEquals(listOf("pony_v6_", "fp16.", "safetensors"), lines("pony_v6_fp16.safetensors", 11))
        assertEquals(listOf("waiIllus", "triousSD", "XL_v160"), lines("waiIllustriousSDXL_v160", 8))
        assertEquals("a space at a line's end is no letter", listOf("Absolute", "Reality"), lines("Absolute Reality", 8))
        assertEquals(listOf("a", "b"), lines("ab", 0))
        // ⭐ (2026-12-31) At 320dp the bar said "AbsoluteR / eality".
        assertEquals(listOf("Absolute", "Reality"), lines("AbsoluteReality", 9))
        assertEquals(listOf("AbsoluteReality"), lines("AbsoluteReality", 15))
        assertFalse(cutsAWord("AbsoluteReality", listOf("Absolute", "Reality")))
        assertTrue(cutsAWord("AbsoluteReality", listOf("AbsoluteR", "eality")))
    }

    private val build = com.abrah.nightmare.ui.AppBuild("1.6.494-ui", "v79")
    private val released = com.abrah.nightmare.ui.AppBuild("1.6.494", "v79")

    private val names = listOf(
        "MOSS-Image Turbo, 8 steps", "Illustrious XL 2.0 Lightning Swap", "AbsoluteReality (not installed)",
        "waiIllustriousSDXL_v160_fp16_pruned_noVAE-lightning8steps.safetensors",
    )

    @androidx.compose.runtime.Composable
    private fun Bar(name: String, view: com.abrah.nightmare.MainView) =
        TopBar(onMenu = {}, onSave = {}, onResults = {}, modelLabel = name, mainView = view, onView = {}, build = if (view == com.abrah.nightmare.MainView.NODES) released else build)

    @androidx.compose.runtime.Composable
    private fun Rows(widths: List<Int>, dark: Boolean = true, font: Float = 1f, shown: List<String> = names, view: com.abrah.nightmare.MainView? = null) {
        val d = androidx.compose.ui.platform.LocalDensity.current
        NightmareTheme(darkTheme = dark) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, font)) {
                androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                    for (w in widths) shown.forEachIndexed { i, name ->
                        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.width(w.dp).background(CanvasColors.background)) {
                            Bar(name, view ?: listOf(com.abrah.nightmare.MainView.NODES, com.abrah.nightmare.MainView.GRAPH)[i % 2])
                        }
                    }
                }
            }
        }
    }

    /** ⭐⭐ Every letter of the name stands in the row, at every width and font size. ⚠ Measured on the drawn text: a picture hid 26 cut names (2026-12-30). */
    private fun assertWholeNames(shown: List<String>, times: Int) {
        for (name in shown.distinct()) {
            val bars = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("the model $name") { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription).orEmpty().any { it.endsWith(": $name") } }, useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals("$name is not in every row", times, bars.size)
            for (bar in bars) {
                // ⚠ At any depth: the name's container is a node of its own in between.
                fun under(n: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> = n.children.flatMap { listOf(it) + under(it) }
                val texts = under(bar).filter { androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult in it.config }
                val drawn = texts.mapNotNull { n ->
                    val out = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    n.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
                    out.singleOrNull()
                }
                val sizes = with(bar.layoutInfo.density) { drawn.map { it.layoutInput.style.fontSize.toDp().value } }
                println("TOPBAR ${(bar.size.width / bar.layoutInfo.density.density).toInt()}dp $sizes $name")
                val room = with(bar.layoutInfo.density) { 38.dp.roundToPx() }
                // ⚠ The width of each line, not where it starts nor [TextLayoutResult.hasVisualOverflow]: a centred text is asked in a box a little wider than its own.
                // The arrows' cell and the name's own sides, as narrow as they get.
                val inner = bar.size.width - with(bar.layoutInfo.density) { 24.dp.toPx() }
                for (d in drawn) for (l in 0 until d.lineCount) assertTrue("$name is cut: line $l of ${d.size} in $inner", d.getLineRight(l) - d.getLineLeft(l) <= inner + 1f)
                assertTrue("$name is ${drawn.map { it.size }}, higher than $room", drawn.sumOf { it.size.height } <= room)
                // At 320dp in Russian "AbsoluteReality" was broken in the middle: only a file's name may be.
                if (name.length < 60) assertTrue("$name is broken inside a word", drawn.all { d -> (0 until d.lineCount - 1).all { l -> d.layoutInput.text.text[d.getLineEnd(l) - 1] in " -" } })
                // ⭐ Each line is a text of its own: it ends where a word does, or where one begins inside it ("Absolute / Reality").
                if (name.length < 60) {
                    var at = 0
                    for (t in drawn.map { it.layoutInput.text.text }.dropLast(1)) {
                        at += t.length
                        assertTrue("$name is broken inside a word after \"$t\"", name[at] == ' ' || name[at - 1] in "_.-" || name[at - 1].isLowerCase() && name[at].isUpperCase())
                        if (name[at] == ' ') at++
                    }
                }
                assertEquals("$name loses letters", name.filter { it != ' ' }, drawn.joinToString("") { it.layoutInput.text.text }.filter { it != ' ' })
                if (name.length >= 60 && bar.size.width / bar.layoutInfo.density.density > 123) assertTrue("$name ends in a stray letter: ${drawn.map { it.layoutInput.text.text }}", drawn.last().layoutInput.text.text.length > 2)
                assertTrue("$name ends in …", drawn.none { d -> (0 until d.lineCount).any { d.isLineEllipsized(it) } })
                val px = bar.layoutInfo.density.density
                val left = texts.minOf { it.positionInRoot.x - bar.positionInRoot.x } / px
                val right = texts.minOf { bar.positionInRoot.x + bar.size.width - it.positionInRoot.x - it.size.width } / px
                assertTrue("$name stands $left dp from the edge and $right from the container's end", left >= 3.5f && right >= 19.5f)
                // ⭐ (the user, 2026-12-30: "stretch and center its text") The same room on both sides of it, up to the arrows.
                assertEquals("$name is not in the middle", 0f, right - left - 16f, 2.5f)
                if (drawn.size == 2 && name.length < 60) assertEquals("$name: its first word on two lines", 1, drawn[0].lineCount)
            }
        }
    }

    /** The catalogue's longest names. */
    private val long = com.abrah.nightmare.ModelCatalog.all.map { it.label }.distinct().sortedByDescending { it.length }.take(6)

    private fun wholeAt(font: Float, widths: List<Int> = listOf(320, 360, 384, 412)) {
        rule.setContent {
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) { Rows(widths, font = font, shown = names + long, view = com.abrah.nightmare.MainView.NODES) }
        }
        assertWholeNames(names + long, widths.size)
    }

    @Test @Config(qualifiers = "w420dp-h900dp-xxhdpi")
    fun theModelsNameIsWhole() = wholeAt(1f)

    /** ⭐ Every name of the catalogue on the narrowest phone, beside the longest view names (Russian). */
    @Test @Config(qualifiers = "ru-w420dp-h900dp-xxhdpi")
    fun noCatalogueNameIsCutInAWord() {
        val all = com.abrah.nightmare.ModelCatalog.all.map { it.label }.distinct()
        assertTrue("AbsoluteReality" in all)
        rule.setContent {
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) { Rows(listOf(320), shown = all, view = com.abrah.nightmare.MainView.GRAPH) }
        }
        assertWholeNames(all, 1)
    }

    @Test @Config(qualifiers = "w420dp-h900dp-xxhdpi")
    fun theModelsNameIsWholeInLargeLetters() = wholeAt(2f)

    @Test @Config(qualifiers = "ru-w420dp-h900dp-xxhdpi")
    fun theModelsNameIsWholeInRussian() = wholeAt(2f)

    /** ⭐ Side by side and as high as the row: a tap just above or below the button counts, the arrows never open the list, and the model's one button takes a tap on its arrows; the logo takes none. */
    @Test @Config(qualifiers = "w384dp-h832dp-xxhdpi")
    fun theViewButtonsTwoTargets() {
        val picked = mutableListOf<com.abrah.nightmare.MainView>()
        var models = 0
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                TopBar(onMenu = {}, onSave = {}, onResults = {}, modelLabel = names[0], mainView = com.abrah.nightmare.MainView.NODES, onView = { picked += it }, onModels = { models++ }, build = build)
            }
        }
        val arrows = rule.onNodeWithContentDescription("Next view").getBoundsInRoot()
        assertEquals(52f, (arrows.bottom - arrows.top).value, 0.5f)
        assertEquals(32f, (arrows.right - arrows.left).value, 0.5f)
        fun tap(x: androidx.compose.ui.unit.Dp, y: androidx.compose.ui.unit.Dp) {
            rule.onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(x.toPx(), y.toPx())) }
            rule.waitForIdle()
        }
        val x = (arrows.left + arrows.right) / 2
        tap(x, arrows.bottom - 1.dp)
        assertEquals(listOf(com.abrah.nightmare.MainView.GRAPH), picked)
        // The button says Advanced now, and no list with the other names is open.
        rule.onAllNodesWithText("Default").assertCountEquals(0)
        tap(arrows.left + 2.dp, arrows.top + 2.dp)
        assertEquals(2, picked.size)
        rule.onAllNodesWithText("Default").assertCountEquals(0)
        val logo = rule.onNodeWithTag("top-logo", useUnmergedTree = true).getBoundsInRoot()
        tap((logo.left + logo.right) / 2, arrows.top + 26.dp)
        assertEquals("the logo is no button", 0, models)
        assertEquals("nor its neighbour's", 2, picked.size)
        rule.onAllNodesWithText("Default").assertCountEquals(0)
        val swap = rule.onNodeWithTag("model-swap", useUnmergedTree = true).getBoundsInRoot()
        tap((swap.left + swap.right) / 2, arrows.top + 30.dp)
        assertEquals(1, models)
        tap(arrows.left - 4.dp, arrows.top + 1.dp)
        assertEquals(2, picked.size)
        rule.onAllNodesWithText("Default").assertCountEquals(1)
    }

    /** ⭐ (the user, 2026-12-31) The logo by itself between ☰ and the view button, on the icons' line, the same in every view; the arrows alone at the container's end. */
    @Test @Config(qualifiers = "w840dp-h900dp-xxhdpi")
    fun theLogoStandsByItself() {
        val rows = listOf(320, 360, 384, 411, 832).flatMap { w -> com.abrah.nightmare.MainView.entries.filter { it.isCanvas }.map { w to it } }
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                androidx.compose.foundation.layout.Column {
                    for ((w, v) in rows) androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.width(w.dp)) { Bar(names[0], v) }
                }
            }
        }
        fun all(m: androidx.compose.ui.test.SemanticsMatcher) = rule.onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes().also { assertEquals(rows.size, it.size) }
        val logos = all(androidx.compose.ui.test.hasTestTag("top-logo"))
        val swaps = all(androidx.compose.ui.test.hasTestTag("model-swap"))
        val saves = all(androidx.compose.ui.test.hasContentDescription("save this flow"))
        val models = all(androidx.compose.ui.test.hasContentDescription(": ${names[0]}", substring = true))
        val choose = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(com.abrah.nightmare.R.string.views_choose_cd)
        val views = all(androidx.compose.ui.test.SemanticsMatcher("the view's name") { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.label == choose })
        val d = logos[0].layoutInfo.density.density
        val room = mutableMapOf<Int, Float>()
        rows.forEachIndexed { i, (w, v) ->
            val (logo, swap, save) = listOf(logos[i], swaps[i], saves[i]).map { it.boundsInRoot }
            val model = models[i].boundsInRoot
            val view = views[i].boundsInRoot
            // ☰ has the first 44 to 46dp, by the row's width; the logo is drawn 3 to 4dp into it, away from the view button.
            assertTrue("$w $v: the logo at $logo, the view button from ${view.left}", logo.left in 40.5f * d..42.5f * d && view.left - logo.right in 2.5f * d..4.5f * d)
            assertTrue("$w $v: the model to ${model.right}, Save from ${save.left}", save.left - model.right in d..3f * d)
            assertEquals("$w $v: on Save's line", save.center.y, logo.center.y, 1f)
            assertEquals("$w $v: the arrows in the middle of the height", model.center.y, swap.center.y, 1f)
            assertTrue("$w $v: the arrows at the end", model.right - swap.right in 0f..3f * d)
            assertTrue("$w $v: no touch and no hint", androidx.compose.ui.semantics.SemanticsActions.OnClick !in logos[i].config && androidx.compose.ui.semantics.SemanticsProperties.ContentDescription !in logos[i].config)
            assertEquals("$w $v: one room for the name in every view", room.getOrPut(w) { swap.left - model.left }, swap.left - model.left, 1f)
        }
    }

    /** ⭐ The build is said once, is never larger with the font, and can be read on both schemes. */
    @Test
    fun theBuildsOwnLines() {
        assertEquals(listOf("1.6.494", "ui", "v79"), build.lines)
        assertEquals("v1.6.494-ui, v79", build.spoken)
        val caps = com.abrah.nightmare.DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")
        assertEquals("v79", com.abrah.nightmare.ui.AppBuild.of("1.6.494", caps).chip)
        assertEquals("MT6989", com.abrah.nightmare.ui.AppBuild.of("1.6.494", caps.copy(soc = "MT6989", qualcomm = false)).chip)
        // ⚠ One scheme after the other: the canvas's colours are one switch for the whole app.
        val dark = androidx.compose.runtime.mutableStateOf(true)
        var seen = 0f
        var arrows = 0f
        rule.setContent {
            NightmareTheme(darkTheme = dark.value) {
                val letters = com.abrah.nightmare.ui.buildColour(androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant, CanvasColors.background)
                val scheme = androidx.compose.material3.MaterialTheme.colorScheme
                androidx.compose.runtime.SideEffect {
                    seen = com.abrah.nightmare.ui.contrast(letters, CanvasColors.background)
                    arrows = com.abrah.nightmare.ui.contrast(scheme.onPrimary, arrowsGround(scheme.primary, scheme.onPrimary))
                }
                Bar(names[0], com.abrah.nightmare.MainView.GRAPH)
            }
        }
        for (d in listOf(true, false)) {
            rule.runOnIdle { dark.value = d }
            rule.waitForIdle()
            assertTrue("dark $d: $seen", seen >= 4.5f)
            assertTrue("dark $d: the arrows $arrows", arrows >= 3f)
        }
        rule.onAllNodesWithContentDescription("v1.6.494-ui, v79", substring = true).assertCountEquals(1)
    }

    private fun picture(name: String, widths: List<Int>, dark: Boolean = true, font: Float = 1f) {
        rule.setContent { Rows(widths, dark, font) }
        rule.onRoot().captureRoboImage("src/test/screenshots/top-bar-$name.png")
    }

    @Test @Config(qualifiers = "w420dp-h900dp-xxhdpi")
    fun theTopBar() = picture("en", listOf(320, 360, 384, 412))

    @Test @Config(qualifiers = "w420dp-h900dp-xxhdpi")
    fun theTopBarInLargeLetters() = picture("font200", listOf(320, 360, 384, 412), font = 2f)

    /** ⭐ Over an open sheet ☰ is drawn again: it and its two lines lie exactly on the bar's own ([com.abrah.nightmare.ui.ShellAnchors]). */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test @Config(qualifiers = "w384dp-h832dp-xxhdpi")
    fun theMenuOverASheetLiesOnTheBarsOwn() {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(CanvasColors.background)) {
                    Bar(names[0], com.abrah.nightmare.MainView.NODES)
                    com.abrah.nightmare.ui.PullDownSheet(onDismiss = {}, onMenu = {}) { androidx.compose.material3.Text("Models") }
                }
            }
        }
        rule.waitForIdle()
        val both = rule.onAllNodesWithContentDescription(released.spoken, useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(2, both.size)
        assertEquals(both[0].positionOnScreen, both[1].positionOnScreen)
        assertEquals(both[0].size, both[1].size)
        com.github.takahirom.roborazzi.captureScreenRoboImage("src/test/screenshots/top-bar-sheet.png")
    }

    @Test @Config(qualifiers = "w420dp-h900dp-xxhdpi")
    fun theCataloguesLongestNames() {
        rule.setContent { androidx.compose.foundation.layout.Column { Rows(listOf(320), shown = long, view = com.abrah.nightmare.MainView.NODES) } }
        rule.onRoot().captureRoboImage("src/test/screenshots/top-bar-catalogue-320.png")
    }

    @Test @Config(qualifiers = "w420dp-h900dp-xxhdpi")
    fun theTopBarInLight() = picture("light", listOf(320, 384), dark = false)

    @Test @Config(qualifiers = "ru-w420dp-h900dp-xxhdpi")
    fun theTopBarInRussian() = picture("ru", listOf(320, 384))

    @Test @Config(qualifiers = "ja-w420dp-h900dp-xxhdpi")
    fun theTopBarInJapanese() = picture("ja", listOf(320, 384))

    @Test @Config(qualifiers = "w832dp-h384dp-xxhdpi")
    fun theTopBarSideways() = picture("sideways", listOf(832))

    /**
     * ⚠⚠⚠ The mask window with BOTH Tap and Auto segment shown. Reported
     * 2026-09-23: seven controls in one Row and the Clear button shrank to a
     * sliver. The row wraps now; every control must keep a real width.
     */
    private fun assertMaskToolbarDrawn() {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize()) {
                    NodeInspectorBody(
                        nodeId = "inpaint",
                        node = com.abrah.nightmare.Node(
                            "inpaint", "sd15.inpaint",
                            params = mapOf(
                                "x" to "0.1", "y" to "0.1", "w" to "0.8", "h" to "0.8",
                                "width" to "512", "height" to "512", "model" to "absolutereality",
                                com.abrah.nightmare.SdSampler.TAP_SELECT to "true",
                                com.abrah.nightmare.SdSampler.PICK_SELECT to "true",
                                com.abrah.nightmare.MaskNode.OPS to "s0.3:0.35,0.6~0,0.09",
                            ),
                            inputs = com.abrah.nightmare.sources("image" to "photo"),
                        ),
                        type = NODE_TYPES["sd15.inpaint"],
                        onSetParam = { _, _, _ -> },
                        onDelete = {},
                        onReset = {},
                        cropSource = stripes(),
                        maskSource = stripes(),
                        inlinePopupTab = 1,
                        segmenterInstalled = true,
                        parserInstalled = true,
                        onPickMask = { _, _, _ -> },
                    )
                }
            }
        }
        for (cd in listOf(
            "Paint", "Erase", "Select an object", "Auto segment",
            "Undo the last stroke", "Invert the mask", "Clear the mask",
        )) {
            val b = rule.onNodeWithContentDescription(cd).getBoundsInRoot()
            assertTrue("$cd squeezed to ${b.width}", b.width >= 24.dp)
        }
    }

    private fun stripes(): androidx.compose.ui.graphics.ImageBitmap {
        val b = android.graphics.Bitmap.createBitmap(300, 220, android.graphics.Bitmap.Config.ARGB_8888)
        b.eraseColor(android.graphics.Color.rgb(60, 110, 170))
        return b.asImageBitmap()
    }

    // ⚠ TALL on purpose: the row wraps, and a second line below the bottom
    // of a short screen reads as zero width — off screen, not squeezed.
    @Test @Config(qualifiers = "w320dp-h1400dp-xhdpi")
    fun theMaskToolbarWrapsAt320dp() = assertMaskToolbarDrawn()

    @Test @Config(qualifiers = "w360dp-h1400dp-xxhdpi")
    fun theMaskToolbarWrapsAt360dp() = assertMaskToolbarDrawn()

    /** ⭐ And the picture, at the width it was reported on. */
    @Test @Config(qualifiers = "w384dp-h832dp-xxhdpi")
    fun screenAt384dp() {
        screen()
        rule.onRoot().captureRoboImage("src/test/screenshots/screen-384dp.png")
    }
}
