package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ Back and forward under the output's picture, and the settings windows without an apply button. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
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

    private fun show(nav: LooksNav, params: Map<String, String> = emptyMap(), run: RunLogState? = null) {
        Prefs.setPostOpen(ctx, true)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface(Modifier.fillMaxSize()) {
                    NodeInspectorBody(
                        nodeId = "out", node = Node("out", MediaOutputNode.name, params = params), type = NODE_TYPES[MediaOutputNode.name],
                        onSetParam = { _, k, v -> written += mapOf(k to v) }, onSetParams = { _, m -> written += m },
                        onDelete = {}, nodeActions = false, preview = picture, looks = nav, runFrame = run,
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

    @Test
    fun severalLooksStepBothWays() {
        val steps = mutableListOf<String>()
        show(LooksNav(1, 3, { steps += "back" }, { steps += "forward" }), mapOf(MediaOutputNode.AUTO_COLOR to "true"))
        button(R.string.cd_look_back).performClick()
        button(R.string.cd_look_forward).performClick()
        assertEquals(listOf("back", "forward"), steps)
        capture("looks-several")
    }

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

    @Test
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
