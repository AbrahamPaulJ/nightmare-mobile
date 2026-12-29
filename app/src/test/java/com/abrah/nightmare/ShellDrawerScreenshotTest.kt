package com.abrah.nightmare

import androidx.compose.foundation.layout.fillMaxSize
import com.abrah.nightmare.ui.LoadState
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ShellDrawer
import com.abrah.nightmare.ui.ShellLoad
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ The sidebar (`ui/ShellDrawer.kt`, the user's mock 2026-10-09): an unsaved flow on an idle
 * SDXL Swap model, and a saved one while a checkpoint is loaded.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ShellDrawerScreenshotTest {

    private fun shoot(name: String, flow: String, dirty: Boolean, load: ShellLoad?) =
        drawGolden(filePath = goldenPath(this, name)) {
            NightmareTheme(darkTheme = true) {
                androidx.compose.material3.Surface(
                    androidx.compose.ui.Modifier.fillMaxSize(),
                    color = androidx.compose.material3.MaterialTheme.colorScheme.background,
                ) {
                    ShellDrawer(
                        open = true, onClose = {}, version = "0.0.0",
                        onModels = {}, onFlows = {}, onResults = {},
                        flowName = flow, flowDirty = dirty, onSaveFlow = {},
                        load = load, onSettings = {}, onAbout = {},
                    )
                }
            }
        }

    @Test
    fun unsavedAndIdle() = shoot(
        "sidebar", "unsaved flow", dirty = true,
        ShellLoad("Illustrious-XL-v1.0_npuforge_swap", LoadState.IDLE, "5.5", "11.7"),
    )

    @Test
    fun savedAndLoaded() = shoot(
        "sidebar-loaded", "Portrait with LoRA", dirty = false,
        ShellLoad("AbsoluteReality", LoadState.LOADED, "3.9", "11.7"),
    )

    @get:org.junit.Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:org.junit.Rule
    val rule = androidx.compose.ui.test.junit4.createComposeRule()

    /** ⚠ The S25 Ultra as it ships: 1080 x 2340 at 450 dpi is 384 x 832 dp, and its bars take 29 and 48 of that (his screenshot). */
    private fun hisPhone(name: String) {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.abrah.nightmare.ui.LocalSheetBars provides
                        androidx.compose.foundation.layout.PaddingValues(top = 29.dp, bottom = 48.dp),
                ) {
                    ShellDrawer(
                        open = true, onClose = {}, version = "1.6.493",
                        onModels = {}, onFlows = {}, onResults = {},
                        flowName = "unsaved flow", flowDirty = true, onSaveFlow = {},
                        load = ShellLoad("Anima Turbo 1.2b", LoadState.IDLE, "3.8", "11.7", "33", listOf("40", "40", "39")),
                        onSettings = {}, onAbout = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(goldenPath(this, name))
    }

    private fun scrolls(): Float = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue() / rule.density.density

    private val coffee get() = rule.onNodeWithText(
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(R.string.support_coffee),
    )

    @Test
    @Config(qualifiers = "w384dp-h832dp-450dpi")
    fun theWholeMenuShowsWithoutAScroll() {
        hisPhone("sidebar-384")
        println("sidebar: ends at ${coffee.fetchSemanticsNode().boundsInRoot.bottom / rule.density.density} dp of ${832 - 48}")
        assertEquals("dp left to scroll", 0f, scrolls(), 0f)
        coffee.assertIsDisplayed()
    }

    /** ⭐ At the largest font it scrolls, and the last row is reached whole. */
    @Test
    @Config(qualifiers = "w384dp-h832dp-450dpi", fontScale = 2f)
    fun atTheLargestFontItScrolls() {
        hisPhone("sidebar-big-font")
        assertTrue("the control: it is longer than the phone", scrolls() > 0f)
        coffee.performScrollTo().assertIsDisplayed()
        val n = coffee.fetchSemanticsNode()
        assertTrue("${n.boundsInRoot} of ${n.size}", n.boundsInRoot.height >= n.size.height - 1)
    }
}
