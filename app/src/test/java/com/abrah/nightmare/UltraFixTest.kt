package com.abrah.nightmare

import androidx.compose.foundation.layout.fillMaxSize
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.UltraFixDialog
import com.abrah.nightmare.ui.UpscalePicker
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ UltraFix (`UltraFix.kt`): Local Dream's numbers, the size rules, and the two surfaces. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class UltraFixTest {

    /** ⚠ Local Dream's `ultrafixDenoiseStrength`, exactly: (denoise − 0.5) / steps, clamped. */
    @Test
    fun theStrengthIsLocalDreams() {
        assertEquals(0.35, UltraFix.strength(4, 10), 1e-9)
        assertEquals(0.0, UltraFix.strength(0, 10), 1e-9)
        assertEquals(0.95, UltraFix.strength(20, 10), 1e-9)
        assertEquals(0.0, UltraFix.strength(3, 0), 1e-9)
    }

    @Test
    fun sizesSnapToEightAndTilesFollowTheFamily() {
        assertEquals(2048 to 1528, UltraFix.snap(2050, 1535))
        assertEquals(512, UltraFix.tileFor(Family.SD15))
        assertEquals(1024, UltraFix.tileFor(Family.SDXL))
        assertNull(UltraFix.tileFor(Family.ZIMAGE))
        assertNull(UltraFix.tileFor(Family.SD15_SWAP))
    }

    @get:org.junit.Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:org.junit.Rule
    val rule = androidx.compose.ui.test.junit4.createComposeRule()

    /**
     * ⚠⚠ The WHOLE SCREEN, dialogs included: an `AlertDialog` is a window of its own, and the
     * composable capture recorded a blank page for both of these — a golden that passed while
     * showing nothing (2026-10-09).
     */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    /** ⭐ Hires fix ([SdSampler.HIRES]) is offered where UltraFix can run: SD 1.5 / SDXL, not inpaint, not Swap. */
    @Test
    fun hiresFixIsOnTheSd15AndSdxlSamplersOnly() {
        fun has(t: String) = NODE_TYPES[t]!!.widgets.any { it.name == SdSampler.HIRES }
        assertEquals(true, has("sd15.sample"))
        assertEquals(true, has("sdxl.sample"))
        for (t in listOf("sd15.inpaint", "sdxl.inpaint", "sd15swap.sample", "sdxlswap.sample", "anima.sample")) {
            assertEquals(t, false, has(t))
        }
    }

    /** ⭐ Enlarge ×2 ([SdSampler.ENLARGE]) is on every sampler Hires fix is not — one of the two, never both. */
    @Test
    fun everySamplerHasHiresFixOrEnlargeNeverBoth() {
        for (t in NODE_TYPES.values.filterIsInstance<SdSampler>()) {
            val names = t.widgets.map { it.name }
            assertEquals(t.name, 1, names.count { it == SdSampler.HIRES || it == SdSampler.ENLARGE })
        }
        assertEquals(true, NODE_TYPES["sd15.inpaint"]!!.widgets.any { it.name == SdSampler.ENLARGE })
    }

    private fun shoot(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize()) { content() }
            }
        }
        rule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name))
    }

    @Test
    fun theDialog() = shoot("ultrafix-dialog") {
        UltraFixDialog(UltraFix.Params(), onConfirm = {}, onDismiss = {})
    }

    /** ⭐ A 4096² picture: no scale fits, Use is dimmed — and UltraFix is still offered. */
    @Test
    fun theChooserOffersUltraFixOnAPictureTooBigToEnlarge() = shoot("upscale-picker-ultrafix") {
        UpscalePicker(upscalers = emptyList(), onPick = { _, _, _ -> }, onInstall = {}, onDismiss = {}, width = 4096, height = 4096, onUltraFix = {})
    }

    private fun buttonRows() = testUpscaleButtonRows()

    /**
     * ⭐ GitHub #189: exactly the two buttons, each a split button (Use or the download, then a joined dropdown).
     * Realistic runs Remacri (installed, chosen in Settings), Anime its built-in, not downloaded yet: its row offers the
     * download. Each names its model.
     */
    @Test
    fun theChooserShowsTheTwoButtons() = shoot("upscale-picker-buttons") {
        UpscalePicker(
            upscalers = buttonRows(),
            onPick = { _, _, _ -> }, onInstall = {}, onDismiss = {}, width = 512, height = 512,
            onChooseUpscaler = { _, _ -> },
        )
    }

    /** ⭐ GitHub #235: Creativity, where a button runs Kandinsky; Use hands it over, and it starts at the model's own 4. */
    @Test
    fun theChooserAsksHowCreativeKandinskyMayBe() {
        val kandinsky = com.abrah.nightmare.UpscalerCatalog.byId("upscaler_kandinsky")!!
        val used = mutableListOf<Triple<String, Int, Int>>()
        shoot("upscale-picker-creativity") {
            UpscalePicker(
                upscalers = buttonRows().map { if (it.slot == UpscaleSlot.REALISTIC) it.copy(spec = kandinsky, installed = true) else it },
                onPick = { id, s, c -> used += Triple(id, s, c) }, onInstall = {}, onDismiss = {}, width = 512, height = 512,
                onChooseUpscaler = { _, _ -> },
            )
        }
        rule.onAllNodes(androidx.compose.ui.test.hasText("Creativity", substring = true)).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        rule.onAllNodes(androidx.compose.ui.test.hasText("Use") and androidx.compose.ui.test.hasClickAction())[0].performClick()
        assertEquals(4, used.single().third)
    }

    /** ⭐ Where the slider is left is what Use hands over, both ends included. ⚠ The value outlives the chooser: put back to 4. */
    @Test
    fun useHandsOverWhereTheCreativitySliderIsLeft() {
        val kandinsky = com.abrah.nightmare.UpscalerCatalog.byId("upscaler_kandinsky")!!
        val used = mutableListOf<Int>()
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                UpscalePicker(
                    upscalers = buttonRows().map { if (it.slot == UpscaleSlot.REALISTIC) it.copy(spec = kandinsky, installed = true) else it },
                    onPick = { _, _, c -> used += c }, onInstall = {}, onDismiss = {}, width = 512, height = 512,
                )
            }
        }
        val slider = androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.SetProgress)
        for ((at, sent) in listOf(0f to 0, 8f to 8, 6.6f to 7, 4f to 4)) {
            rule.onNode(slider).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(at) }
            rule.waitForIdle()
            rule.onAllNodes(androidx.compose.ui.test.hasText("Use") and androidx.compose.ui.test.hasClickAction())[0].performClick()
            assertEquals(sent, used.last())
        }
    }

    /** ⚠ Both buttons can be set to it: one value, so one slider. */
    @Test
    fun bothButtonsOnKandinskyShareOneCreativity() {
        val kandinsky = com.abrah.nightmare.UpscalerCatalog.byId("upscaler_kandinsky")!!
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                UpscalePicker(upscalers = buttonRows().map { it.copy(spec = kandinsky, installed = true) }, onPick = { _, _, _ -> }, onInstall = {}, onDismiss = {})
            }
        }
        rule.waitForIdle()
        val slider = androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo)
        assertEquals(1, rule.onAllNodes(slider).fetchSemanticsNodes().size)
    }

    /** ⭐ …and no such slider over upscalers that would not read it. */
    @Test
    fun theOtherUpscalersHaveNoCreativity() {
        rule.setContent {
            NightmareTheme(darkTheme = true) { UpscalePicker(upscalers = buttonRows(), onPick = { _, _, _ -> }, onInstall = {}, onDismiss = {}) }
        }
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodes(androidx.compose.ui.test.hasText("Creativity", substring = true)).fetchSemanticsNodes().size)
    }

    /** ⭐ GitHub #195: the same chooser for a selection says how many pictures, and offers no UltraFix. */
    @Test
    fun theChooserForASelectionNamesTheCount() = shoot("upscale-picker-batch") {
        UpscalePicker(
            upscalers = buttonRows(),
            onPick = { _, _, _ -> }, onInstall = {}, onDismiss = {},
            onChooseUpscaler = { _, _ -> }, batchCount = 12,
        )
    }

    /**
     * ⭐ GitHub #189: the joined dropdown opens the models of THAT button and a pick writes the preference through
     * [onChooseUpscaler] (the one Settings writes); the main part still upscales with the BUTTON's id.
     */
    @Test
    fun theDropdownPicksAModelForItsButton() {
        val picked = mutableListOf<Pair<UpscaleSlot, String>>()
        val used = mutableListOf<Pair<String, Int>>()
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                UpscalePicker(
                    upscalers = buttonRows(), onPick = { id, s, _ -> used += id to s }, onInstall = {}, onDismiss = {},
                    onChooseUpscaler = { slot, id -> picked += slot to id },
                )
            }
        }
        rule.waitForIdle()
        // One dropdown per button: Anime (built-in, UltraSharp) and Realistic (built-in, Remacri, UltraSharp).
        val parts = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("choose the model for", substring = true))
        assertEquals(2, parts.fetchSemanticsNodes().size)
        // The dropdown part is 48dp wide and as high as every button (36dp); a tap reaches past its edge.
        parts[0].assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(36.dp)
        // The second dropdown belongs to the Realistic button: pick UltraSharp from it.
        parts[1].performClick()
        rule.waitForIdle()
        rule.onNode(androidx.compose.ui.test.hasText("UltraSharp 4x", substring = true) and androidx.compose.ui.test.hasClickAction()).performClick()
        assertEquals(listOf(UpscaleSlot.REALISTIC to "upscaler_ultrasharp"), picked)
        // The main part of the Realistic button still uses the button id.
        rule.onAllNodes(androidx.compose.ui.test.hasText("Use") and androidx.compose.ui.test.hasClickAction())[0].performClick()
        assertEquals(listOf("upscaler_realistic" to com.abrah.nightmare.UpscaleNode.NATIVE_SCALE), used)
    }

    /**
     * ⭐ GitHub #195: long-press selects, the new action opens the chooser for the SELECTION (in grid order) and Use
     * hands those pictures, the button and the scale to [onUpscaleSelected]. While a batch runs, the notice says
     * "n of m" and Cancel stops it, as it does for one picture.
     */
    @Test
    fun upscaleSelectedAsksOnceAndHandsOverTheSelection() {
        val items = (0 until 4).map { Result(id = "r$it", savedAt = 100L - it, seed = "$it", model = null, prompt = "p$it", width = 512, height = 512) }
        val thumb = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
        val got = mutableListOf<Triple<List<String>, String, Int>>()
        var cancelled = 0
        var what by androidx.compose.runtime.mutableStateOf<String?>(null)
        var batch by androidx.compose.runtime.mutableStateOf<Pair<Int, Int>?>(null)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                com.abrah.nightmare.ui.ResultsScreen(
                    filterState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.abrah.nightmare.ui.ResultFilter()) },
                    groups = items.map { ResultGroup(null, listOf(it)) }, results = items,
                    thumbnailFor = { thumb }, onOpenFlow = {}, onView = { _, _ -> }, onDelete = {}, onDiskBytes = 0,
                    selected = setOf("r2", "r0"),
                    upscalers = buttonRows(),
                    onUpscaleSelected = { picked, id, s, _ -> got += Triple(picked.map { it.id }, id, s) },
                    upscaling = what, upscaleBatch = batch, onCancelUpscale = { cancelled++ },
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("upscale the selected pictures").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Upscale 2 pictures").assertExists()
        rule.onAllNodes(androidx.compose.ui.test.hasText("Use") and androidx.compose.ui.test.hasClickAction())[0].performClick()
        // Grid order (r0 before r2), the Anime row is first and not installed, so the first Use is Realistic's.
        assertEquals(listOf(Triple(listOf("r0", "r2"), "upscaler_realistic", com.abrah.nightmare.UpscaleNode.NATIVE_SCALE)), got)
        batch = 3 to 12; what = "Remacri 4x"
        rule.waitForIdle()
        rule.onNodeWithText("Upscaling 3 of 12 with Remacri 4x", substring = true).assertExists()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(1, cancelled)
        // ⭐ One picture, and UltraFix, are stopped from the same place.
        batch = null; what = "Kandinsky 4x"
        rule.waitForIdle()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(2, cancelled)
    }

    /** ⭐ An Output's own upscale at work: Results' Upscale and its full screen's say so at the tap, never after the choice. ⚠ No notice: that is the canvas's. */
    @Test
    fun upscaleWaitsForAnOutputsOwn() {
        val items = (0 until 2).map { Result(id = "r$it", savedAt = 100L - it, seed = "$it", model = null, prompt = "p$it", width = 512, height = 512) }
        val thumb = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
        val said = mutableListOf<String>()
        var at by androidx.compose.runtime.mutableStateOf(0)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                if (at < 2) com.abrah.nightmare.ui.ResultsScreen(
                    filterState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.abrah.nightmare.ui.ResultFilter()) },
                    groups = items.map { ResultGroup(null, listOf(it)) }, results = items,
                    thumbnailFor = { thumb }, onOpenFlow = {}, onView = { _, _ -> }, onDelete = {}, onDiskBytes = 0,
                    selected = if (at == 0) emptySet() else setOf("r0"), upscalers = buttonRows(), upscalerBusy = "Remacri 4x", onToast = { said += it },
                ) else com.abrah.nightmare.ui.ResultViewer(
                    items = items, startIndex = 0, imageFor = { thumb }, detailsFor = { emptyList() }, onDismiss = {}, onOpenFlow = {}, onDelete = {},
                    upscalers = buttonRows(), upscaling = "Remacri 4x", onUpscale = { _, _, _, _ -> }, onToast = { said += it },
                )
            }
        }
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val refusal = ctx.getString(R.string.upscale_already_running, "Remacri 4x")
        for (n in 0..2) {
            at = n; said.clear()
            rule.waitForIdle()
            rule.onNodeWithContentDescription(ctx.getString(if (n == 1) R.string.results_cd_upscale_selected else R.string.results_cd_upscale_picture)).performClick()
            rule.waitForIdle()
            assertEquals("place $n", listOf(refusal), said)
            assertEquals("no chooser, place $n", 0, rule.onAllNodes(androidx.compose.ui.test.hasText("Use") and androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes().size)
            assertEquals("no notice, place $n", 0, rule.onAllNodes(androidx.compose.ui.test.hasText("Upscaling", substring = true)).fetchSemanticsNodes().size)
        }
    }
}

/** ⭐ The two upscale buttons as the app builds them ([HarnessViewModel.upscaleButtonRows]), Realistic on Remacri; shared by the dialog tests. */
internal fun testUpscaleButtonRows(): List<com.abrah.nightmare.ui.UpscalerRow> {
    val remacri = UpscalerCatalog.byId("upscaler_remacri")!!
    val anime = UpscalerCatalog.byId("upscaler_anime")!!
    // ⭐ What Settings' chooser offers behind each button ([com.abrah.nightmare.ui.upscalerChoiceOptions]): installed
    // ones and the ones this phone has a build of.
    val all = UpscalerCatalog.ALL.map { com.abrah.nightmare.ui.UpscalerRow(it, it.builds.first(), installed = it.id == remacri.id || it.id == "upscaler_realistic") }
    return listOf(
        com.abrah.nightmare.ui.UpscalerRow(anime, anime.builds.first(), installed = false, slot = UpscaleSlot.ANIME,
            choices = com.abrah.nightmare.ui.upscalerChoiceOptions(UpscaleSlot.ANIME, all)),
        com.abrah.nightmare.ui.UpscalerRow(remacri, remacri.builds.first(), installed = true, slot = UpscaleSlot.REALISTIC,
            choices = com.abrah.nightmare.ui.upscalerChoiceOptions(UpscaleSlot.REALISTIC, all)),
    )
}
