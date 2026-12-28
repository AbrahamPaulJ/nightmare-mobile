package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.SwapFlow
import com.abrah.nightmare.canvas.SwapFlowDialog
import com.abrah.nightmare.canvas.runsOn
import com.abrah.nightmare.goldenPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The (i)s of a list's rows stand in one column (Abraham, 2026-12-28), and a tap on one chooses nothing. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InfoColumnTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule val rule = createComposeRule()

    private val moss = ModelCatalog.byId("moss_image_4step")!!
    private var chosen = 0

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun check(name: String, least: Int, content: @Composable () -> Unit) {
        rule.setContent { NightmareTheme(darkTheme = true) { Surface(Modifier.fillMaxSize()) { content() } } }
        rule.waitForIdle()
        // "About Text to image" without the name in it.
        val about = ApplicationProvider.getApplicationContext<android.content.Context>().getString(R.string.cd_info_about, "").trim()
        val all = rule.onAllNodes(hasContentDescription(about, substring = true), useUnmergedTree = true)
        val at = all.fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.width > 0 } // a card scrolled out of the window has none
        assertTrue("${at.size} of $least", at.size >= least)
        assertEquals("one column: ${at.map { it.left }}", 1, at.map { it.left }.toSet().size)
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name + "_" + RuntimeEnvironment.getApplication().resources.configuration.screenWidthDp))
        all[0].performClick()
        rule.waitForIdle()
        assertEquals("the (i) chose nothing", 0, chosen)
    }

    @Composable private fun Use() = ModelsScreen(
        rows = emptyList(), busy = false, error = null, onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
        pendingUse = HarnessViewModel.PendingUse(moss, "Use MOSS-Image SFT", RECIPES.filter { it.runsOn(moss) }, false),
        onConfirmUse = { _, _ -> chosen++ }, onCancelUse = {},
    )
    @Composable private fun Swap() = RECIPES.filter { it.runsOn(moss) }.let { l -> SwapFlowDialog(l.map { SwapFlow(it, false, it === l[1]) }, { chosen++ }, {}) }
    @Composable private fun Flows() = WorkflowsScreen(
        recipes = RECIPES, saved = emptyList(), error = null, onOpenRecipe = { chosen++ }, onOpenSaved = {}, onDeleteSaved = {},
    )

    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun use360() = check("use", 4) { Use() }
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun use411() = check("use", 4) { Use() }
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun swap360() = check("swap", 4) { Swap() }
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun swap411() = check("swap", 4) { Swap() }
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun flows360() = check("flows", 4) { Flows() }
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun flows411() = check("flows", 4) { Flows() }
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun import360() = check("import", 4) { ImportKinds() }
    @Test @Config(qualifiers = "w411dp-h891dp-xhdpi") fun import411() = check("import", 4) { ImportKinds() }
}
