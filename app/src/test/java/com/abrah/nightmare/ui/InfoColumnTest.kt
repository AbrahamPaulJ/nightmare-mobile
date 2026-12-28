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

    /** ⭐ The (i) and the ⋮ of one card stand on one line, and level with the name (1.6.491 on the S25: 8 dp apart). */
    private fun level(name: String) {
        val long = "A tool with a name far too long for one line of its card on any phone this app runs on"
        rule.setContent {
            NightmareTheme(darkTheme = true) { Surface(Modifier.fillMaxSize()) {
                androidx.compose.foundation.layout.Column {
                    for ((title, badges) in listOf("Remacri 4x" to emptyList(), "Wan 2.2" to listOf("NPU", "24 fps"), long to emptyList())) AddonCard(
                        title = title, detail = "What it does", badges = badges, installed = true, sizeBytes = 67_000_000, busy = false, progress = null,
                        onCancel = {}, onInstall = {}, onDelete = {}, onUse = {},
                    )
                    ModelCardV2(ModelRow(moss, installed = true, selected = false), false, {}, {}, {}, {})
                    AddonCard(
                        title = "Not here yet", detail = "What it does", installed = false, sizeBytes = 67_000_000, busy = false, progress = null,
                        onCancel = {}, onInstall = {}, onDelete = {},
                    )
                }
            } }
        }
        rule.waitForIdle()
        val res = ApplicationProvider.getApplicationContext<android.content.Context>()
        fun at(what: String) = rule.onAllNodes(hasContentDescription(what, substring = true), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        fun name(t: String) = rule.onAllNodes(androidx.compose.ui.test.hasText(t), useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
        val infos = at(res.getString(R.string.cd_info_about, "").trim()); val menus = at(res.getString(R.string.mb_more))
        assertEquals(4, infos.size); assertEquals(4, menus.size)
        for (n in 0..2) assertEquals("card $n: (i) and ⋮", infos[n].center.y, menus[n].center.y, 1f)
        val names = listOf("Remacri 4x", "Wan 2.2", long, moss.label).map(::name)
        names.zip(menus).forEachIndexed { n, (t, m) -> assertEquals("card $n: name and ⋮", t.center.y, m.center.y, 1f) }
        assertTrue("the long name wraps", names[2].height > names[0].height * 1.5f)
        // ⚠ The three cards touch: a wrapped name keeps the air over it that a name of one line has.
        val use = rule.onAllNodes(androidx.compose.ui.test.hasText(res.getString(R.string.use)), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals("air over a long name", names[1].top - use[0].bottom, names[2].top - use[1].bottom, 3f)
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name))
    }

    @Test @Config(qualifiers = "w360dp-h1000dp-xhdpi") fun level360() = level("level_360")
    @Test @Config(qualifiers = "w411dp-h1000dp-xhdpi") fun level411() = level("level_411")
}
