package com.abrah.nightmare.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
import com.abrah.nightmare.goldenPath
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

    private fun screen(material3: Boolean = false) {
        rule.setContent {
            NightmareTheme(darkTheme = true, material3 = material3) {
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
                    build = if (material3) released else null,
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

    /** ⭐ A version stays with the word it belongs to (2027-01-02): the bar said "Krea" over "2 Identity Edit". */
    @Test
    fun aVersionStaysWithItsName() {
        assertEquals("Krea 2", nameHead("Krea 2 Identity Edit"))
        assertEquals("Wan 2.2", nameHead("Wan 2.2 Fun Control"))
        assertEquals("nothing would be left for the second line", "Krea", nameHead("Krea 2"))
        assertEquals("FLUX.2", nameHead("FLUX.2 Klein 4B"))
        assertEquals("a size is no version", "Iris", nameHead("Iris 3B Turbo"))
        assertEquals("MOSS-Image", nameHead("MOSS-Image Turbo, 8 steps"))
        assertEquals("AbsoluteReality", nameHead("AbsoluteReality"))
    }

    /** ⭐ …and so it is drawn, on his phone's widths and the narrowest. */
    @Test @Config(qualifiers = "w420dp-h400dp-xxhdpi")
    fun theVersionIsDrawnWithItsName() {
        rule.setContent { Rows(listOf(320, 384, 411), shown = listOf("Krea 2 Identity Edit", "Krea 2 Turbo")) }
        for (line in listOf("Krea 2" to 6, "Identity Edit" to 3, "Turbo" to 3)) assertEquals(line.first, line.second, rule.onAllNodesWithText(line.first, useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onRoot().captureRoboImage(goldenPath(this, "topbar-version-with-name"))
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
                // From the logo's gap to the arrows.
                // ⚠ Not boundsInRoot: that is 0 for a row scrolled out of sight.
                fun part(tag: String) = under(bar).single { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag) == tag }
                    .let { androidx.compose.ui.geometry.Rect(it.positionInRoot, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }
                val inner = part("model-swap").left - part("top-logo").right - with(bar.layoutInfo.density) { 5.dp.toPx() }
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
                if (name.length >= 60 && inner / bar.layoutInfo.density.density > 97) assertTrue("$name ends in a stray letter: ${drawn.map { it.layoutInput.text.text }}", drawn.last().layoutInput.text.text.length > 2)
                assertTrue("$name ends in …", drawn.none { d -> (0 until d.lineCount).any { d.isLineEllipsized(it) } })
                val px = bar.layoutInfo.density.density
                val left = texts.map { (it.positionInRoot.x - part("top-logo").right) / px }
                val right = texts.minOf { part("model-swap").left - it.positionInRoot.x - it.size.width } / px
                // ⭐ (the user's picture, 2026-12-31) Every line starts beside the logo and ends before the arrows.
                assertTrue("$name starts $left dp from the logo and ends $right before the arrows", left.all { it in 4.5f..7.5f } && right >= -0.5f)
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
        // ⚠ A few names at a time: all of them in one draw came close to the 5 s a wait has, and the catalogue grows.
        var some by androidx.compose.runtime.mutableStateOf(emptyList<String>())
        rule.setContent {
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) { Rows(listOf(320), shown = some, view = com.abrah.nightmare.MainView.GRAPH) }
        }
        for (few in all.chunked(12)) { rule.runOnIdle { some = few }; rule.waitForIdle(); assertWholeNames(few, 1) }
    }

    @Test @Config(qualifiers = "w420dp-h900dp-xxhdpi")
    fun theModelsNameIsWholeInLargeLetters() = wholeAt(2f)

    @Test @Config(qualifiers = "ru-w420dp-h900dp-xxhdpi")
    fun theModelsNameIsWholeInRussian() = wholeAt(2f)

    /** ⭐ Side by side and as high as the row: a tap just above or below the button counts, the arrows never open the list, and the model's one button takes a tap on its logo and on its arrows. */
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
        assertEquals(26.5f, (arrows.right - arrows.left).value, 0.5f)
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
        assertEquals("the logo opens Models, as the whole container does", 1, models)
        val swap = rule.onNodeWithTag("model-swap", useUnmergedTree = true).getBoundsInRoot()
        tap((swap.left + swap.right) / 2, arrows.top + 30.dp)
        assertEquals(2, models)
        tap(arrows.left - 4.dp, arrows.top + 1.dp)
        assertEquals(2, picked.size)
        rule.onAllNodesWithText("Default").assertCountEquals(1)
    }

    /**
     * ⭐⭐ (the user, 2026-12-31: "dont u care abt vertical horizontal spcaings or alingmentts") One gap between ☰, the view button and the model, wider ones at Save and Results, one margin at both ends,
     * read off the drawn PIXELS: the touch cells were right while the row looked wrong. In the container: the logo, the name, the arrows, none on another.
     */
    private fun oneGapEverywhere() {
        val widths = listOf(320, 360, 384, 412, 832)
        val rows = widths.flatMap { w -> com.abrah.nightmare.MainView.entries.filter { it.isCanvas }.flatMap { v -> listOf(names[0], names[1], "").map { Triple(w, v, it) } } }
        val shown = androidx.compose.runtime.mutableStateOf(rows[0])
        lateinit var view: android.view.View
        rule.setContent {
            view = androidx.compose.ui.platform.LocalView.current
            val (w, v, name) = shown.value
            NightmareTheme(darkTheme = true) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.width(w.dp).background(CanvasColors.background)) {
                    TopBar(onMenu = {}, onSave = {}, onResults = {}, modelLabel = name, mainView = v, onView = {}, build = released)
                }
            }
        }
        for (row in rows) {
            rule.runOnIdle { shown.value = row }
            rule.waitForIdle()
            val (w, _, name) = row
            val d = view.resources.displayMetrics.density
            val image = rule.runOnIdle {
                android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888).also { view.draw(android.graphics.Canvas(it)) }
            }
            val (wide, high) = (w * d).toInt() to (52 * d).toInt()
            val pixels = IntArray(wide * high).also { image.getPixels(it, 0, wide, 0, 0, wide, high) }
            val ground = pixels[0]
            fun ink(p: Int) = listOf(16, 8, 0).any { kotlin.math.abs((p shr it and 255) - (ground shr it and 255)) > 14 }
            // Each part as it is seen: a run of columns with anything drawn in them.
            val parts = mutableListOf<IntRange>()
            for (x in 0 until wide) if ((0 until high).any { ink(pixels[it * wide + x]) })
                if (parts.isNotEmpty() && parts.last().last == x - 1) parts[parts.lastIndex] = parts.last().first..x else parts += x..x
            assertEquals("$row: ☰, the view button, the model, Save, Results: $parts", 5, parts.size)
            val t = ((w - 320) / 64f).coerceIn(0f, 1f)
            val gaps = parts.zipWithNext { a, b -> (b.first - a.last - 1) / d }
            println("TOPBAR $row gaps $gaps, margins ${parts.first().first / d} and ${(wide - 1 - parts.last().last) / d}")
            for ((g, want) in gaps.zip(listOf(6 + 2 * t, 6 + 2 * t, 6 + 5 * t, 7.5f + 5.5f * t))) assertEquals("$row: the gaps $gaps", want, g, 0.7f)
            for (icon in parts.takeLast(2)) assertEquals("$row: Save and Results", 21 + 2.5f * t, (icon.last - icon.first + 1) / d, 0.7f)
            assertEquals("$row: the left margin", 8 + 4 * t, parts.first().first / d, 0.7f)
            assertEquals("$row: the right margin", 8 + 4 * t, (wide - 1 - parts.last().last) / d, 0.7f)

            fun at(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val (box, logo, swap) = listOf("model-box", "top-logo", "model-swap").map { at(it) }
            // ⭐ The larger icons take nothing from the name: what it had beside the widest view button before them (2027-01-02).
            assertTrue("$row: the container is ${box.width / d}", box.width / d >= w - (192 + 50 * t) - 0.7f)
            assertEquals("$row: the logo from the container's edge", 6 + 2 * t, (logo.left - box.left) / d, 0.7f)
            assertEquals("$row: the logo's size", 22 + 2 * t, logo.width / d, 0.7f)
            assertEquals("$row: the logo in the middle of the height", box.center.y, logo.center.y, 1f)
            assertEquals("$row: the arrows on its line", logo.center.y, swap.center.y, 1f)
            assertEquals("$row: the arrows from the container's end", 4f, (box.right - swap.right) / d, 0.7f)
            if (name.isEmpty()) continue
            val texts = rule.onAllNodes(
                androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("model-box")) and
                    androidx.compose.ui.test.SemanticsMatcher("a text") { androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult in it.config },
                useUnmergedTree = true,
            ).fetchSemanticsNodes().map { it.boundsInRoot }
            assertTrue("$row: no name", texts.isNotEmpty())
            for (n in texts) {
                assertEquals("$row: each line starts beside the logo", 5 + 2 * t, (n.left - logo.right) / d, 0.7f)
                assertTrue("$row: the name $n runs into the arrows $swap", n.right <= swap.left + 1f)
            }
            assertEquals("$row: the name in the middle of the height", box.center.y, (texts.minOf { it.top } + texts.maxOf { it.bottom }) / 2, 1.5f)
        }
    }

    @Test @Config(qualifiers = "w840dp-h900dp-xxhdpi")
    fun oneGapInEnglish() = oneGapEverywhere()

    @Test @Config(qualifiers = "ru-w840dp-h900dp-xxhdpi")
    fun oneGapInRussian() = oneGapEverywhere()

    @Test @Config(qualifiers = "ja-w840dp-h900dp-xxhdpi")
    fun oneGapInJapanese() = oneGapEverywhere()

    /** ⭐ A chip without an NPU version has a longer name: it stays under the menu's lines. */
    @Test @Config(qualifiers = "w384dp-h832dp-xxhdpi")
    fun aLongChipNameStaysUnderTheMenu() {
        val chip = com.abrah.nightmare.ui.AppBuild("1.6.500", "Tensor G5")
        rule.setContent { NightmareTheme(darkTheme = true) { TopBar(onMenu = {}, onSave = {}, onResults = {}, modelLabel = names[0], mainView = com.abrah.nightmare.MainView.NODES, onView = {}, build = chip) } }
        val lines = rule.onNodeWithContentDescription(chip.spoken, useUnmergedTree = true).getBoundsInRoot()
        assertTrue("the build at $lines", lines.left >= 11.dp && lines.right <= 37.dp)
        // Smaller letters down to 5dp, then two lines.
        fun lines(name: String) = com.abrah.nightmare.ui.chipLines(name) { 6f / it.length }.map { it.first }
        assertEquals(listOf("MT6989X"), lines("MT6989X"))
        assertEquals(listOf("Tensor", "G5"), lines("Tensor G5"))
        assertEquals(listOf("MT698", "9Z/CZ"), lines("MT6989Z/CZ"))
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

    /** ⭐ …and with "Material 3 style" on, whose letters and corners are not the app's own: no picture showed the top row so. */
    @Test @Config(qualifiers = "w384dp-h832dp-xxhdpi")
    fun screenInMaterial3() {
        screen(material3 = true)
        rule.onRoot().captureRoboImage("src/test/screenshots/screen-384dp-material3.png")
    }

    @Test @Config(qualifiers = "w832dp-h384dp-xxhdpi")
    fun screenInMaterial3Sideways() {
        screen(material3 = true)
        rule.onRoot().captureRoboImage("src/test/screenshots/screen-sideways-material3.png")
    }
}
