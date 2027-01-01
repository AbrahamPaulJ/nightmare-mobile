package com.abrah.nightmare.canvas

import com.abrah.nightmare.AlsoNarrow
import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.*
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.getOrNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ Back and forward under the output's picture, and the settings windows without an apply button. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-420dpi")
open class LooksRowTest {
    @get:org.junit.Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:org.junit.Rule
    val rule = androidx.compose.ui.test.junit4.createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @org.junit.After fun closeTheFold() = Prefs.setPostOpen(ctx, false)

    private val picture = Bitmap.createBitmap(256, 320, Bitmap.Config.ARGB_8888).also { b ->
        for (y in 0 until 320) for (x in 0 until 256) b.setPixel(x, y, android.graphics.Color.rgb(60 + x / 3, 70 + y / 4, 140 - x / 4))
    }.asImageBitmap()

    private val written = mutableListOf<Map<String, String>>()

    private var opened = 0

    private fun show(nav: LooksNav, params: Map<String, String> = emptyMap(), run: RunLogState? = null, live: Boolean = false) {
        Prefs.setPostOpen(ctx, true)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    NodeInspectorBody(
                        nodeId = "out", node = Node("out", MediaOutputNode.name, params = params), type = NODE_TYPES[MediaOutputNode.name],
                        onSetParam = { _, k, v -> written += mapOf(k to v) }, onSetParams = { _, m -> written += m },
                        onDelete = {}, nodeActions = false, preview = picture, previewLive = live, looks = nav, runFrame = run, onViewFullscreen = { opened++ },
                        // ⭐ Every look against the untouched original; none on the original itself.
                        compareWith = if (nav.at > 0) CompareWith(picture, CropRect(0f, 0f, 1f, 1f)) else null,
                        onSaveImage = {}, onStarImage = {}, onKeepImage = {}, onClearOutput = {}, onUpscale = {}, seed = "1521459070",
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun capture(name: String) = com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name))

    private fun button(name: Int) = rule.onNode(hasContentDescription(ctx.getString(name)))

    @Test
    fun oneLookHasNoButtons() {
        show(LooksNav(0, 1))
        button(R.string.cd_look_back).assertDoesNotExist()
        button(R.string.cd_look_forward).assertDoesNotExist()
        capture("looks-one")
    }

    /** ⭐ A picture from Results is the enlarged one alone: with Upscale off its line says why nothing changed (a tester, 1.6.501). */
    @Test @AlsoNarrow
    fun anEnlargedPictureWithNoOriginalSaysThatItStays() {
        show(LooksNav(0, 1, staysEnlarged = true), mapOf(MediaOutputNode.UPSCALE to "false"))
        rule.onNode(hasText(ctx.getString(R.string.post_stays_enlarged))).assertExists()
        rule.onNode(hasText(ctx.getString(R.string.post_colour_title))).performScrollTo()
        rule.waitForIdle()
        capture("looks-stays-enlarged")
    }

    @Test
    fun withUpscaleOnTheLineIsItsSettings() {
        show(LooksNav(0, 1, staysEnlarged = true), mapOf(MediaOutputNode.UPSCALE to "true"))
        rule.onNode(hasText(ctx.getString(R.string.post_stays_enlarged))).assertDoesNotExist()
    }

    @Test @AlsoNarrow
    fun severalLooksStepBothWays() {
        val steps = mutableListOf<String>()
        show(LooksNav(1, 3, { steps += "back" }, { steps += "forward" }), mapOf(MediaOutputNode.AUTO_COLOR to "true"))
        button(R.string.cd_look_back).performClick()
        button(R.string.cd_look_forward).performClick()
        assertEquals(listOf("back", "forward"), steps)
        capture("looks-several")
    }

    /** ⭐ The first look tried leaves the picture where it was: the slider's room is there from the start. */
    @Test
    fun theFirstLookDoesNotResizeThePicture() {
        var count by androidx.compose.runtime.mutableIntStateOf(1)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    NodeInspectorBody(
                        nodeId = "out", node = Node("out", MediaOutputNode.name), type = NODE_TYPES[MediaOutputNode.name],
                        onSetParam = { _, _, _ -> }, onDelete = {}, nodeActions = false, preview = picture,
                        looks = LooksNav(count - 1, count, original = picture),
                        compareWith = if (count == 1) null else CompareWith(picture, CropRect(0f, 0f, 1f, 1f)),
                        onSaveImage = {}, onStarImage = {}, onKeepImage = {}, onClearOutput = {}, onUpscale = {},
                    )
                }
            }
        }
        fun frame() = button(R.string.inspector_cd_node_image).fetchSemanticsNode().boundsInRoot
        rule.waitForIdle()
        val before = frame()
        count = 2
        rule.waitForIdle()
        assertEquals(before, frame())
    }

    /** ⭐⭐ From the press on Upscale to the result nothing moves, far down the page, the bar under it folding its line meanwhile. */
    @Test
    @Config(qualifiers = "+h640dp")
    fun pressingUpscaleMovesNothing() {
        Prefs.setPostOpen(ctx, true)
        var phase by androidx.compose.runtime.mutableIntStateOf(0)
        var asked by androidx.compose.runtime.mutableIntStateOf(0)
        val run = RunLogState(startedAtMs = android.os.SystemClock.elapsedRealtime().coerceAtLeast(1), now = "RealESRGAN x4plus anime 6B")
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    androidx.compose.foundation.layout.Column {
                        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                            NodeInspectorBody(
                                nodeId = "out", node = Node("out", MediaOutputNode.name, params = mapOf(MediaOutputNode.UPSCALE to "${phase > 0}")),
                                type = NODE_TYPES[MediaOutputNode.name],
                                onSetParam = { _, _, _ -> }, onDelete = {}, nodeActions = false, preview = picture,
                                looks = LooksNav(if (phase == 2) 1 else 0, if (phase == 2) 2 else 1, upscaling = phase == 1, original = picture, asked = asked),
                                compareWith = if (phase == 2) CompareWith(picture, CropRect(0f, 0f, 1f, 1f)) else null, runFrame = if (phase == 1) run else null,
                                onSaveImage = {}, onStarImage = {}, onKeepImage = {}, onClearOutput = {}, onUpscale = {}, seed = "1521459070",
                            )
                        }
                        androidx.compose.foundation.layout.Box(Modifier.width(50.dp).height(if (phase == 1) 60.dp else 130.dp))
                    }
                }
            }
        }
        rule.waitForIdle()
        val scroller = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("scrolls") {
            (it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0f
        })[0]
        fun where() = scroller.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
        scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 99999f) }
        rule.waitForIdle()
        fun row() = rule.onNode(hasText(ctx.getString(R.string.post_colour_title))).fetchSemanticsNode().positionInRoot
        val start = where(); val at = row()
        assertTrue("scrolled: $start", start > 0f)
        for (p in listOf(1, 2)) {
            phase = p
            rule.waitForIdle()
            assertEquals("phase $p: the page", start, where(), 0f)
            assertEquals("phase $p: a row on it", at, row())
        }
        // ⭐ The switch itself brings the page to the picture, once.
        asked = 1
        rule.waitForIdle()
        assertEquals("at the picture", 0f, where(), 0f)
    }

    /** ⭐⭐ Ten taps on the arrows and the page has not moved (the user, 2026-12-22), nor the arrows under the finger. */
    private fun tenTaps(advanced: Boolean, toTheEnd: Boolean) {
        Prefs.setPostOpen(ctx, true)
        val big = Bitmap.createScaledBitmap(picture.asAndroidBitmap(), 1023, 1279, true).asImageBitmap()
        val off = mapOf(MediaOutputNode.UPSCALE to "false", MediaOutputNode.AUTO_COLOR to "false", MediaOutputNode.ADJUST to "false")
        val each = listOf(off, off + (MediaOutputNode.AUTO_COLOR to "true"), off + (MediaOutputNode.UPSCALE to "true") + (MediaOutputNode.ADJUST to "true"))
        var at by androidx.compose.runtime.mutableIntStateOf(1)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    NodeInspectorBody(
                        nodeId = "out", node = Node("out", MediaOutputNode.name, params = each[at]), type = NODE_TYPES[MediaOutputNode.name],
                        onSetParam = { _, _, _ -> }, onDelete = {}, nodeActions = advanced, preview = if (at == 2) big else picture,
                        looks = LooksNav(at, 3, { at-- }, { at++ }, original = picture, sizeRoom = 9),
                        compareWith = if (at == 0) null else CompareWith(picture, CropRect(0f, 0f, 1f, 1f)),
                        onSaveImage = {}, onStarImage = {}, onKeepImage = {}, onClearOutput = {}, onUpscale = {}, seed = "1521459070",
                    )
                }
            }
        }
        rule.waitForIdle()
        val scroller = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("scrolls") {
            (it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0f
        })[0]
        fun range() = scroller.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange]
        fun where() = range().value()
        button(R.string.cd_look_back).performScrollTo()
        rule.waitForIdle()
        // ⚠ The arrows only just on the screen, so the page is as far down as it goes with them in reach.
        if (toTheEnd) {
            val top = button(R.string.cd_look_back).fetchSemanticsNode().boundsInRoot.top
            scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, minOf(top - 8f, range().maxValue() - range().value())) }
            rule.waitForIdle()
        }
        val start = where()
        val row = button(R.string.cd_look_back).fetchSemanticsNode().boundsInRoot
        assertTrue("the page is scrolled: $start", !toTheEnd || start > 0f)
        for ((i, step) in listOf(1, -1, -1, 1, 1, -1, -1, 1, 1, -1).withIndex()) {
            button(if (step > 0) R.string.cd_look_forward else R.string.cd_look_back).performTouchInput { click() }
            rule.waitForIdle()
            assertEquals("tap ${i + 1}: the page", start, where(), 0f)
            assertEquals("tap ${i + 1}: the arrows", row, button(R.string.cd_look_back).fetchSemanticsNode().boundsInRoot)
        }
        assertEquals(1, at)
    }

    /** ⭐ A look whose page is shorter does not pull the page up; ⚠ without the hold it does, or this checks nothing. */
    @Test
    fun aShorterLookHoldsThePage() {
        var at by androidx.compose.runtime.mutableIntStateOf(0)
        lateinit var held: androidx.compose.foundation.ScrollState
        lateinit var loose: androidx.compose.foundation.ScrollState
        rule.setContent {
            held = androidx.compose.foundation.rememberScrollState(); loose = androidx.compose.foundation.rememberScrollState()
            androidx.compose.foundation.layout.Row(Modifier.height(400.dp)) {
                for ((state, holds) in listOf(held to true, loose to false)) androidx.compose.foundation.layout.Column(
                    Modifier.width(50.dp).then(if (holds) Modifier.verticalScrollThatStays(state, "out", at) else Modifier.verticalScroll(state)),
                ) { androidx.compose.foundation.layout.Box(Modifier.width(50.dp).height(if (at == 0) 1000.dp else 500.dp)) }
            }
        }
        rule.runOnIdle { held.dispatchRawDelta(9999f); loose.dispatchRawDelta(9999f) }
        rule.waitForIdle()
        val start = held.value
        assertEquals(start, loose.value)
        repeat(10) { i ->
            rule.runOnIdle { at = 1 - at }
            rule.waitForIdle()
            assertEquals("tap ${i + 1}", start, held.value)
        }
        assertTrue("the control moved: ${loose.value}", loose.value < start)
    }

    @Test @AlsoNarrow @Config(qualifiers = "+h640dp") fun tenTapsInDefaultMoveNothing() = tenTaps(advanced = false, toTheEnd = false)
    @Test @Config(qualifiers = "+h640dp") fun tenTapsInDefaultFarDownMoveNothing() = tenTaps(advanced = false, toTheEnd = true)
    @Test @Config(qualifiers = "+h640dp") fun tenTapsInAdvancedMoveNothing() = tenTaps(advanced = true, toTheEnd = false)
    @Test @Config(qualifiers = "+h640dp") fun tenTapsInAdvancedFarDownMoveNothing() = tenTaps(advanced = true, toTheEnd = true)

    @Test
    fun theLastLookHasNothingAhead() {
        show(LooksNav(2, 3))
        button(R.string.cd_look_forward).assertIsNotEnabled()
    }

    @Test
    fun enlargingKeepsThePictureInTheFrame() {
        show(
            LooksNav(0, 1, upscaling = true), mapOf(MediaOutputNode.UPSCALE to "true"),
            RunLogState(startedAtMs = android.os.SystemClock.elapsedRealtime().coerceAtLeast(1), now = "RealESRGAN x4plus anime 6B"),
        )
        capture("looks-enlarging")
    }

    /** ⭐ "during kandinsky upscale i cant go into fullscreen view of output" (Abraham, 2026-12-31): the picture opens it, the run's line does not. */
    @Test
    fun thePictureBeingEnlargedOpensTheFullScreen() {
        val run = RunLogState(startedAtMs = android.os.SystemClock.elapsedRealtime().coerceAtLeast(1), now = "Kandinsky 4x")
        show(LooksNav(0, 1, upscaling = true), mapOf(MediaOutputNode.UPSCALE to "true"), run)
        val frame = rule.onNode(androidx.compose.ui.test.hasTestTag("run-frame"))
        frame.performScrollTo().performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX, bottom - 8f)) }
        assertEquals("the run's line", 0, opened)
        frame.performTouchInput { click(center) }
        assertEquals(1, opened)
    }

    /** ⚠ A picture still being made is not one to look at. */
    @Test
    fun aPictureFormingOpensNothing() {
        val run = RunLogState(startedAtMs = android.os.SystemClock.elapsedRealtime().coerceAtLeast(1), now = "generate")
        show(LooksNav(0, 1), run = run, live = true)
        rule.onNode(androidx.compose.ui.test.hasTestTag("run-frame")).performScrollTo().performTouchInput { click(center) }
        assertEquals(0, opened)
    }

    @Test @AlsoNarrow
    fun theColoursShowInTheWindowAndLandOnceWhenItCloses() {
        show(LooksNav(0, 1, original = picture))
        rule.onNode(hasText(ctx.getString(R.string.post_adjust_title)) and hasClickAction()).performScrollTo().performTouchInput { click(androidx.compose.ui.geometry.Offset(20f, centerY)) }
        rule.waitForIdle()
        val sliders = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        sliders[0].performSemanticsAction(SemanticsActions.SetProgress) { it(0.2f) }
        sliders[3].performSemanticsAction(SemanticsActions.SetProgress) { it(0.6f) }
        rule.waitForIdle()
        assertEquals("nothing is written while they move", emptyList<Any>(), written)
        capture("looks-adjust-window")
        rule.onNode(hasText(ctx.getString(R.string.crop_done))).performClick()
        rule.waitForIdle()
        assertEquals(1, written.size)
        assertEquals("true", written[0][MediaOutputNode.ADJUST])
        assertEquals(setOf(MediaOutputNode.ADJUST, MediaOutputNode.BRIGHTNESS, MediaOutputNode.WARMTH), written[0].keys)
    }
}
