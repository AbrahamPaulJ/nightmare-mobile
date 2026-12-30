package com.abrah.nightmare

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.canvas.LoraPicker
import com.abrah.nightmare.canvas.NodeInspectorBody
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐⭐ Dialog FOOTERS, drawn whole: the buttons are what broke. Three contained buttons in one row
 * crushed the last to an empty sliver (Open flow, 2026-10-23), and no golden drew a dialog's buttons.
 * ⚠ The whole screen ([com.github.takahirom.roborazzi.captureScreenRoboImage]): a dialog is its own
 * window, and a composable capture records a blank page (`UltraFixTest`).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class DialogGoldenTest {
    @get:org.junit.Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:org.junit.Rule
    val rule = androidx.compose.ui.test.junit4.createComposeRule()

    /** ⚠ The Post-processing fold's open state is an app pref: opened for the card tests, put back after. */
    @org.junit.After
    fun closeTheFold() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Prefs.setPostOpen(ctx, false)
    }

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Prefs.setPostOpen(ctx, true)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize()) { content() }
            }
        }
        rule.waitForIdle()
    }

    /** ⭐ A post-processing row's settings open from its NAME. ⚠ Tapped at its left: the middle of the row is the (i)'s. */
    private fun openSettings(title: Int) {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        rule.onNode(hasText(ctx.getString(title)) and hasClickAction())
            .performTouchInput { click(androidx.compose.ui.geometry.Offset(20f, centerY)) }
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun capture(name: String) = com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name))

    /**
     * ⭐ Review (GitHub #101): Delete and Keep walk the pictures; nothing goes until the one confirm at the end, which
     * names the count and deletes exactly the marked ones.
     */
    @Test
    fun aReviewDeletesOnlyWhatWasMarkedAfterOneConfirm() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val picture = androidx.compose.ui.graphics.ImageBitmap(300, 400).also { bmp ->
            androidx.compose.ui.graphics.Canvas(bmp).drawRect(
                0f, 0f, 300f, 400f, androidx.compose.ui.graphics.Paint().apply { color = androidx.compose.ui.graphics.Color(0xFF6A7FA8) },
            )
        }
        var deleted: List<String>? = null
        var closed = false
        show {
            com.abrah.nightmare.ui.ReviewSheet(
                ids = listOf("a", "b", "c"), imageFor = { picture },
                onDelete = { deleted = it }, onClose = { closed = true },
            )
        }
        val deleteButton = hasText(ctx.getString(R.string.delete)) and hasClickAction()
        val keepButton = hasText(ctx.getString(R.string.review_keep)) and hasClickAction()
        rule.onNode(deleteButton).performClick()
        rule.onNode(keepButton).performClick()
        rule.waitForIdle()
        capture("dialog-review")
        assert(deleted == null) { "deleted before the confirm" }
        rule.onNode(deleteButton).performClick()
        rule.waitForIdle()
        rule.onNode(hasText(ctx.getString(R.string.results_delete_count, 2)) and hasClickAction()).performClick()
        rule.waitForIdle()
        org.junit.Assert.assertEquals(listOf("a", "c"), deleted)
        assert(closed)
    }

    /**
     * ⭐ GitHub #103: every family listed outgrew an S25 Ultra's screen and the menu could not scroll. Capped at 60 % of
     * the screen, the last family is reached by scrolling.
     */
    @Test
    fun theFamilyMenuFitsTheScreenAndScrollsToItsLastFamily() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val counts = Family.values().filter { it != Family.WAN }.map { it to 1 }
        show { com.abrah.nightmare.ui.FamilyMenu(counts) {} }
        rule.onNode(hasText(ctx.getString(R.string.mb_family, ctx.getString(R.string.mb_all_families)))).performClick()
        rule.waitForIdle()
        capture("dialog-family-menu")
        val last = com.abrah.nightmare.ui.pageLabel(counts.last { it.first.dit }.first)
        val menu = rule.onNode(androidx.compose.ui.test.hasScrollAction()).fetchSemanticsNode().boundsInRoot
        val screenPx = ctx.resources.displayMetrics.heightPixels
        assert(menu.height <= screenPx * 0.61f) { "the menu is ${menu.height} px on a $screenPx px screen" }
        rule.onNode(hasText(last)).performScrollTo().assertIsDisplayed()
    }

    /** ⭐ The MiniMax H3 page holds two video models and the picture model: the menu and the page's title say both. */
    @Test
    fun theH3PageIsNamedForItsVideoModelsToo() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        show {
            androidx.compose.foundation.layout.Column {
                com.abrah.nightmare.ui.FamilyHeader(Family.H3IMAGE, 3, "", null) {}
                com.abrah.nightmare.ui.FamilyMenu(listOf(Family.H3IMAGE to 3, Family.WAN to 4)) {}
            }
        }
        rule.onNode(hasText("MiniMax H3 video, image")).assertIsDisplayed()
        rule.onNode(hasText(ctx.getString(R.string.mb_family, ctx.getString(R.string.mb_all_families)))).performClick()
        rule.waitForIdle()
        // ⚠ Two: the title is its own Back button, and the menu's row under it.
        val both = rule.onAllNodes(hasText("MiniMax H3 video, image", substring = true) and hasClickAction())
        org.junit.Assert.assertEquals(2, both.fetchSemanticsNodes().size)
        both[1].assertIsDisplayed()
    }

    /** ⚠ Only the picture model imports: "video" there would promise what the app refuses. */
    @Test
    fun theImportWindowNamesTheH3PictureModel() {
        show { com.abrah.nightmare.ui.FamilyAskDialog {} }
        rule.onNode(hasText("MiniMax H3 Image")).performScrollTo().assertIsDisplayed()
    }

    /**
     * ⭐ The doodle's colour picker (our own since 1.6.449): the hue strip on top, the field under it, the old colour beside
     * the new one. Opened and confirmed untouched, it gives back the colour it was opened with.
     */
    @Test
    fun theColourPickerGivesBackItsColourUntouched() {
        val start = android.graphics.Color.rgb(51, 102, 204)
        var picked: Int? = null
        show { com.abrah.nightmare.canvas.ColorPickerDialog(start, onPick = { picked = it }, onDismiss = {}) }
        capture("colour_picker")
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        rule.onNode(hasText(ctx.getString(R.string.draw_use_color)) and hasClickAction()).performClick()
        rule.waitForIdle()
        val got = picked ?: error("no colour picked")
        for (shift in listOf(16, 8, 0)) {
            val d = Math.abs((got shr shift and 0xFF) - (start shr shift and 0xFF))
            org.junit.Assert.assertTrue("channel at bit $shift off by $d", d <= 1)
        }
    }

    /** ⭐ Files and Search online as two contained halves, Done under them. */
    @Test
    fun theLoraPickersFooter() {
        show {
            LoraPicker(
                installed = listOf("film-grain.safetensors" to 42L * 1024 * 1024),
                spec = "", onSet = {}, onDismiss = {}, onImport = {}, onBrowse = {},
            )
        }
        capture("dialog-lora-picker")
    }

    /**
     * ⭐ The Output's Upscale button opens its settings: the upscaler and scale live here, not on the page. ⭐ GitHub #189:
     * the upscaler row is the chooser's two SPLIT buttons (the button, a joined arrow, "Using <model>").
     */
    @Test
    fun theUpscaleCardOpensItsSettings() {
        show { outputInspector(upscaleButtons = com.abrah.nightmare.ui.UpscaleButtons(testUpscaleButtonRows()) { _, _ -> }) }
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        openSettings(R.string.post_upscale_title)
        rule.waitForIdle()
        capture("dialog-output-upscale")
    }

    /** ⭐ With a picture there the window has two ways out: Done saves, "Upscale now" saves, switches it on and asks for it (Abraham, 2026-12-30). */
    @Test
    fun theUpscaleWindowSavesOrUpscalesNow() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val said = mutableListOf<String>()
        show { outputInspector({ k, v -> said += "$k=$v" }, com.abrah.nightmare.ui.UpscaleButtons(testUpscaleButtonRows()) { _, _ -> }, com.abrah.nightmare.canvas.LooksNav(0, 1, onEnlarge = { said += "now" }), upscale = false) }
        fun press(id: Int) { rule.onNode(hasText(ctx.getString(id)) and hasClickAction()).performClick(); rule.waitForIdle() }
        openSettings(R.string.post_upscale_title); rule.waitForIdle()
        capture("dialog-output-upscale-now")
        press(R.string.crop_done)
        org.junit.Assert.assertEquals("nothing moved, nothing said", emptyList<String>(), said)
        openSettings(R.string.post_upscale_title); rule.waitForIdle()
        rule.onNode(hasText("Realistic 4x") and hasClickAction()).performClick()
        press(R.string.crop_done)
        org.junit.Assert.assertEquals(listOf("${MediaOutputNode.UPSCALER}=${UpscaleSlot.REALISTIC.id}"), said)
        said.clear()
        openSettings(R.string.post_upscale_title); rule.waitForIdle()
        press(R.string.post_upscale_now)
        org.junit.Assert.assertEquals("saved first, then asked", listOf("${MediaOutputNode.UPSCALE}=true", "now"), said)
    }

    /** ⭐ Both buttons whole on the narrowest phone with the largest text. */
    @Test
    @org.robolectric.annotation.Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun theUpscaleWindowsButtonsFitASmallPhone() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        show { outputInspector(upscaleButtons = com.abrah.nightmare.ui.UpscaleButtons(testUpscaleButtonRows()) { _, _ -> }, looks = com.abrah.nightmare.canvas.LooksNav(0, 1, onEnlarge = {})) }
        openSettings(R.string.post_upscale_title); rule.waitForIdle()
        for (id in listOf(R.string.crop_done, R.string.post_upscale_now)) rule.onNode(hasText(ctx.getString(id)) and hasClickAction()).assertIsDisplayed()
        capture("dialog-output-upscale-now-320-font2")
    }

    @androidx.compose.runtime.Composable
    private fun outputInspector(
        onSet: (String, String) -> Unit = { _, _ -> },
        upscaleButtons: com.abrah.nightmare.ui.UpscaleButtons? = null,
        looks: com.abrah.nightmare.canvas.LooksNav? = null,
        upscale: Boolean = true,
    ) = NodeInspectorBody(
        nodeId = "out",
        node = Node("out", MediaOutputNode.name, params = mapOf(MediaOutputNode.UPSCALE to "$upscale")),
        looks = looks,
        type = NODE_TYPES[MediaOutputNode.name],
        onSetParam = { _, k, v -> onSet(k, v) },
        onSetParams = { _, m -> m.forEach { (k, v) -> onSet(k, v) } },
        onDelete = {},
        upscaleButtons = upscaleButtons,
    )

    /**
     * ⭐ GitHub #189: the Output's Upscale dialog calls the SAME split button as the upscale chooser. Each button has a
     * 48dp arrow; a pick from it writes the preference Settings writes and leaves the node's own choice alone, while
     * the main part is what chooses which button this node uses.
     */
    @Test
    fun theOutputUpscaleDialogHasTheArrowsAndAPickWritesThePreference() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        Prefs.setUpscalerForTest(UpscaleSlot.REALISTIC, null)
        try {
            val written = mutableListOf<Pair<String, String>>()
            show {
                outputInspector(
                    onSet = { k, v -> written += k to v },
                    upscaleButtons = com.abrah.nightmare.ui.UpscaleButtons(testUpscaleButtonRows()) { slot, id -> Prefs.setUpscalerFor(ctx, slot, id) },
                )
            }
            openSettings(R.string.post_upscale_title)
            rule.waitForIdle()
            val arrows = rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("choose the model for", substring = true))
            org.junit.Assert.assertEquals(2, arrows.fetchSemanticsNodes().size)
            for (i in 0..1) arrows[i].assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(36.dp)
            // Each button names its model.
            rule.onNode(hasText("Using Remacri 4x", substring = true)).assertExists()
            // The second arrow is Realistic's: pick UltraSharp from it.
            arrows[1].performClick()
            rule.waitForIdle()
            rule.onNode(hasText("UltraSharp 4x", substring = true) and hasClickAction()).performClick()
            rule.waitForIdle()
            org.junit.Assert.assertEquals("upscaler_ultrasharp", Prefs.upscalerFor(UpscaleSlot.REALISTIC))
            org.junit.Assert.assertEquals("upscaler_ultrasharp", UpscalerChoice.chosen(UpscaleSlot.REALISTIC))
            // The arrow never touched the node's own choice ...
            org.junit.Assert.assertTrue(written.toString(), written.none { it.first == MediaOutputNode.UPSCALER })
            // ... the main part does.
            rule.onNode(hasText("Realistic 4x") and hasClickAction()).performClick()
            org.junit.Assert.assertTrue("lands when the window closes", written.isEmpty())
            rule.onNode(hasText(ctx.getString(R.string.crop_done)) and hasClickAction()).performClick()
            org.junit.Assert.assertEquals(listOf(MediaOutputNode.UPSCALER to UpscaleSlot.REALISTIC.id), written)
        } finally {
            Prefs.setUpscalerForTest(UpscaleSlot.REALISTIC, null)
        }
    }

    /** ⭐ The library sheet's head: Models and Flows as two cards (Flows open), and the Flows "+" after them. */
    @Test
    fun theLibraryTogglesModelsAndFlows() {
        show {
            com.abrah.nightmare.ui.LibraryScreen(
                tab = com.abrah.nightmare.ui.LibraryTab.FLOWS, onTab = {}, showTabs = false,
                models = {}, flows = {},
                flowsAction = { com.abrah.nightmare.ui.ImportButton(enabled = true) {} },
            )
        }
        capture("library-toggle")
    }

    /** ⭐ …and Adjust colours' four sliders the same way. */
    @Test
    fun theAdjustCardOpensItsSliders() {
        show {
            NodeInspectorBody(
                nodeId = "out",
                node = Node("out", MediaOutputNode.name, params = mapOf(MediaOutputNode.BRIGHTNESS to "0.2")),
                type = NODE_TYPES[MediaOutputNode.name],
                onSetParam = { _, _, _ -> },
                onDelete = {},
            )
        }
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        openSettings(R.string.post_adjust_title)
        rule.waitForIdle()
        capture("dialog-output-adjust")
    }
}
