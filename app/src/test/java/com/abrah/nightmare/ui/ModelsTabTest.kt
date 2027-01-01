package com.abrah.nightmare.ui

import com.abrah.nightmare.AlsoNarrow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.ContentFilter
import com.abrah.nightmare.Family
import com.abrah.nightmare.ImageCaption
import com.abrah.nightmare.ImageTagger
import com.abrah.nightmare.IpAdapter
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.MossSnapRef
import com.abrah.nightmare.SnapRef
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.vlm.VisionDescriber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ The Models tab of 1.6.489 (the user, 2026-12-28): descriptions behind the (i), a category chooser for the tools, and the
 * tools on this phone under Installed. ⚠ Through [ModelsScreen] and the words on it only, so each test also runs, and fails,
 * on the screen as it was.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
open class ModelsTabTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private var deleted = 0

    /** ⚠ State, as the view model's: a delete takes the row off the screen that is open. */
    private val poseHere = mutableStateOf(true)

    private fun tool(label: String, mb: Long, here: Boolean = false) = ToolRow(label, mb shl 20, installed = here, onDisk = if (here) mb shl 20 else 0L)

    private fun video(spec: com.abrah.nightmare.ModelSpec, here: Boolean = false) = ModelRow(
        spec = spec, build = spec.best, installed = here, selected = false, fetchBytes = spec.best!!.bytes, onDisk = if (here) spec.best!!.bytes else 0L,
    )

    /** Every tool there is; [here]: a pose detector and a ControlNet are on the phone. */
    private fun models(kind: ModelKind? = null, here: Boolean = false, rows: List<ModelRow> = emptyList(), wans: List<ModelRow> = emptyList(), extras: Boolean = false, music: ToolRow? = null, trellis: ToolRow? = null, allTools: Boolean = false) {
        fun tool(label: String, mb: Long, installed: Boolean = false) = this@ModelsTabTest.tool(label, mb, installed || allTools)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    ModelsScreen(
                        rows = rows, wans = wans, busy = false, error = null,
                        onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
                        modifier = Modifier.padding(horizontal = 12.dp),
                        initialKind = kind,
                        music = music, objects = trellis?.let { ObjectModel(it, {}, {}, {}) },
                        livePortrait = if (extras) tool("LivePortrait", 500, true) else null,
                        upscalers = com.abrah.nightmare.UpscalerCatalog.ALL.take(if (extras) 2 else 0).mapIndexed { i, s ->
                            UpscalerRow(s, s.builds.first(), installed = i == 0, onDisk = if (i == 0) 67L shl 20 else 0L)
                        },
                        segmenter = tool("Segment Anything 2.1", 89),
                        parser = tool("Auto Segmenter (ATR)", 105),
                        pose = tool("Pose Detector (MoveNet)", 12, here && poseHere.value), onDeletePose = { deleted++; poseHere.value = false },
                        interp = tool("Smooth motion (IFRNet)", 21),
                        wholeBody = tool("Whole-body pose (DWPose)", 165),
                        cutout = tool("Background Remover (BiRefNet)", 180),
                        snapRef = tool(SnapRef.LABEL, 900),
                        mossSnapRef = tool(MossSnapRef.LABEL, 900),
                        detailer = tool("Face and hand detector (ADetailer)", 24),
                        filter = tool(ContentFilter.LABEL, 23),
                        depth = tool("Depth Estimator (Depth Anything V2 Small)", 95),
                        describe = mapOf(
                            ImageCaption to tool("Describe (Florence-2 PromptGen)", 270),
                            ImageTagger to tool("Tags (WD ViT v3)", 380),
                            VisionDescriber to tool("Smart describe (Qwen3-VL 4B)", 2700),
                        ),
                        controlnets = mapOf(
                            "canny" to tool("Canny ControlNet", 354, here), "depth" to tool("Depth ControlNet", 354), "openpose" to tool("Openpose ControlNet", 354),
                            "sdxl_canny" to tool("SDXL Canny ControlNet", 1200), "sdxl_depth" to tool("SDXL Depth ControlNet", 1200),
                            "sdxl_openpose" to tool("SDXL Openpose ControlNet", 1200), "anima_vace" to tool("Anima ControlNet", 568),
                        ) + IpAdapter.ADAPTERS.associate { IpAdapter.rowKey(it) to tool(IpAdapter.label(it), 900) },
                    )
                }
            }
        }
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun capture(name: String) {
        rule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name))
    }

    /** A: twelve lines off the card, all of them in the bubble, and what a person must read before Download still in sight. */
    @Test @AlsoNarrow
    fun aDescriptionIsBehindTheInfoButton() {
        models(ModelKind.VIDEO, wans = listOf(video(ModelCatalog.MINIMAX_H3), video(ModelCatalog.MINIMAX_H3_REF)))
        rule.onAllNodesWithText("Video with sound", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("Powered by MiniMax H3").assertCountEquals(2)
        rule.onAllNodesWithText("Not for use in the EU, the UK, South Korea or the US.").assertCountEquals(2)
        val info = rule.onNodeWithContentDescription("About MiniMax H3 Reference")
        info.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        info.performClick()
        rule.onNodeWithText("Video with sound that keeps the subject", substring = true).assertExists()
        capture("models-tab-info-open")
    }

    /** A: a card that is installed has nothing left to accept. */
    @Test
    fun theLicenceLineGoesOnceItIsInstalled() {
        models(ModelKind.VIDEO, wans = listOf(video(ModelCatalog.MINIMAX_H3, here = true)))
        rule.onNodeWithContentDescription("About MiniMax H3").assertExists()
        rule.onAllNodesWithText("Not for use in the EU", substring = true).assertCountEquals(0)
    }

    private val anima = ModelCatalog.all.first { it.family == Family.ANIMA_DIT && it.builds.isNotEmpty() }
    private val flux = ModelCatalog.all.first { it.family == Family.FLUX2 && it.builds.isNotEmpty() }

    private fun pick(button: String, choice: String) {
        rule.onNodeWithText(button).performClick()
        rule.onNode(androidx.compose.ui.test.hasText(choice) and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isPopup())).performClick()
        rule.waitForIdle()
    }

    /** ⭐ The user, 2026-12-31: a family filters the page in place, and what it is stands behind the (i) beside the list. */
    @Test
    fun aFamilyFiltersThePageInPlace() {
        models(rows = listOf(video(anima), video(flux)))
        rule.onAllNodesWithText(flux.label).assertCountEquals(1)
        rule.onAllNodesWithText("About 3.2 GB.", substring = true).assertCountEquals(0)
        pick("Family: All families", "Anima")
        rule.onNodeWithText("Family: Anima").assertExists()
        rule.onNodeWithText("Available (1)").assertExists()
        // ⚠ The control for the row of tools: none is on the phone, so there is none.
        rule.onAllNodesWithText("Installed tools", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText(flux.label).assertCountEquals(0)
        capture("models-tab-family")
        rule.onNodeWithContentDescription("About Anima").performClick()
        rule.onNodeWithText("About 3.2 GB.", substring = true).assertExists()
    }

    /** ⭐ Another chip sets the list back to All; the same chip again does not. */
    @Test
    fun anotherChipSetsTheListBack() {
        models(rows = listOf(video(anima), video(flux)))
        pick("Family: All families", "FLUX.2")
        rule.onNodeWithText("All").performClick()
        rule.onNodeWithText("Family: FLUX.2").assertExists()
        rule.onNodeWithText("Generate").performClick()
        rule.onNodeWithText("Family: All families").assertExists()
        // …and Edit has one family here: the search alone.
        rule.onNodeWithText("Edit").performClick()
        rule.onAllNodesWithText("Family:", substring = true).assertCountEquals(0)
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).assertExists()
    }

    /** ⭐ Search and list work together, on the Video chip too, which had neither. */
    @Test
    fun theVideoChipHasBoth() {
        models(ModelKind.VIDEO, wans = listOf(video(ModelCatalog.MINIMAX_H3), video(ModelCatalog.WAN22_FUN)))
        rule.onNodeWithText("Available (2)").assertExists()
        pick("Family: All families", "Wan")
        rule.onAllNodesWithText(ModelCatalog.WAN22_FUN.label).assertCountEquals(1)
        rule.onAllNodesWithText(ModelCatalog.MINIMAX_H3.label).assertCountEquals(0)
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("minimax")
        rule.onNodeWithText("No models match.").assertExists()
    }

    /** ⭐ Tools has the headings of the other chips, and the sort once two are here. */
    @Test
    fun toolsHaveTheSections() {
        poseHere.value = true
        models(ModelKind.TOOLS, here = true)
        rule.onNodeWithText("Installed (", substring = true).assertExists()
        rule.onNodeWithText("Recently used first").assertExists()
    }

    /** ⭐ The chip that is chosen is whole on the screen when the tab opens, on the narrowest phone too. */
    @Test @Config(qualifiers = "w320dp-h700dp-xxhdpi")
    fun theChosenChipIsInSight() {
        models(ModelKind.TOOLS, rows = listOf(video(anima), video(flux), video(ModelCatalog.all.first { it.isInpaintModel() })), wans = listOf(video(ModelCatalog.WAN22)))
        rule.waitForIdle()
        val chip = rule.onNode(androidx.compose.ui.test.isSelected() and androidx.compose.ui.test.hasText("Tools")).fetchSemanticsNode()
        assertEquals("not cut", chip.size.width.toFloat(), chip.boundsInRoot.width, 1f)
        val all = rule.onNodeWithText("All").fetchSemanticsNode()
        assertTrue("the control: the row is longer than the screen", all.boundsInRoot.width < all.size.width)
    }

    /** ⭐ The gaps he measures: one in a row, and the same left and right edge for the search and the line under it. */
    private fun edges() {
        models(rows = listOf(video(anima), video(flux)))
        pick("Family: All families", "Anima")
        fun box(n: androidx.compose.ui.test.SemanticsNodeInteraction) = n.fetchSemanticsNode().boundsInRoot
        val search = box(rule.onNode(androidx.compose.ui.test.hasSetTextAction()))
        val list = box(rule.onNodeWithText("Family: Anima"))
        val info = box(rule.onNodeWithContentDescription("About Anima"))
        val dp = rule.density.density
        assertEquals("left", search.left, list.left, 1f)
        assertEquals("right", search.right, info.right, 1f)
        assertEquals("beside the list", 8f * dp, info.left - list.right, 1.5f)
        assertEquals("under the search", 8f * dp, list.top - search.bottom, 1.5f)
        assertEquals("as high as the list", list.height, info.height, 1f)
    }

    @Test @Config(qualifiers = "w320dp-h700dp-xxhdpi") fun edgesAt320() = edges()
    @Test @Config(qualifiers = "w384dp-h832dp-xxhdpi") fun edgesAt384() = edges()
    @Test @Config(qualifiers = "w832dp-h891dp-xxhdpi") fun edgesAt832() = edges()

    /** B: the chooser counts each category and leaves only its tools on the list. */
    @Test @AlsoNarrow
    fun aCategoryLeavesOnlyItsTools() {
        models(ModelKind.TOOLS)
        rule.onNodeWithText("Category: All tools").performClick()
        capture("models-tab-tools-menu")
        rule.onNodeWithText("Masks and cutouts").performClick()
        rule.onNodeWithText("Category: Masks and cutouts").assertExists()
        for (l in listOf("Segment Anything 2.1", "Auto Segmenter (ATR)", "Background Remover (BiRefNet)")) rule.onNodeWithText(l).assertExists()
        rule.onAllNodesWithText("Pose Detector (MoveNet)").assertCountEquals(0)
    }

    /** C: closed at first, how many and how much on its header; open, the same cards with the same Delete, which asks. */
    @Test @AlsoNarrow
    fun toolsOnThePhoneAreListedUnderInstalled() {
        models(rows = listOf(video(ModelCatalog.all.first { it.builds.isNotEmpty() }, here = true)), here = true)
        rule.onNodeWithText("Installed (1)").assertExists()
        rule.onAllNodesWithText("Pose Detector (MoveNet)").assertCountEquals(0)
        openTools()
        rule.onNodeWithText("Canny ControlNet").assertExists()
        rule.onAllNodesWithText("Smooth motion (IFRNet)").assertCountEquals(0)
        rule.onNodeWithText("Installed · 12 MB").assertExists()
        capture("models-tab-installed-tools-open")
        rule.onAllNodes(hasContentDescription("More"))[1].performClick()
        rule.onNodeWithText("Delete").performClick()
        assertEquals("it asks first", 0, deleted)
        rule.onNodeWithText("Delete Pose Detector (MoveNet)?").assertExists()
        rule.onAllNodesWithText("Delete").onFirst().performClick()
        assertEquals(1, deleted)
        // ⭐ Still open, and the header counts what is left.
        rule.onNodeWithText("Installed tools (1)").assertExists()
        rule.onNodeWithText("Canny ControlNet").assertExists()
        rule.onAllNodesWithText("Pose Detector (MoveNet)").assertCountEquals(0)
    }

    /** ⚠ A tap on the name itself: with the list open, its sort stands in the same row. */
    private fun closeTools() = rule.onNodeWithText("Installed tools (2)", useUnmergedTree = true).performClick()

    private fun openTools() = rule.onNodeWithText("Installed tools (2) · 366 MB", useUnmergedTree = true).performClick()

    private fun box(text: String, n: Int = 0) = rule.onAllNodesWithText(text, useUnmergedTree = true)[n].fetchSemanticsNode().boundsInRoot

    private fun top(text: String) = rule.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y

    /** ⭐ The user, 2026-12-28 and 2027-01-01: the models are sorted by one choice, video models among them, the tools under them by their own. */
    @Test
    fun installedModelsAndToolsBySize() {
        val (a, b) = ModelCatalog.all.filter { it.builds.isNotEmpty() && it.family == Family.ANIMA_DIT }.take(2)
        models(
            rows = listOf(video(a, here = true).copy(selected = true, onDisk = 1L shl 30), video(b, here = true).copy(onDisk = 3L shl 30)),
            wans = listOf(video(ModelCatalog.WAN22_FUN, here = true).copy(onDisk = 2L shl 30)), here = true,
        )
        val video = ModelCatalog.WAN22_FUN.label
        assertEquals("none has run: the one in use first, video after the others", listOf(a.label, b.label, video), listOf(a.label, b.label, video).sortedBy { top(it) })
        capture("models-tab-sort")
        rule.onAllNodesWithText("Recently used first").onFirst().performClick()
        rule.onNodeWithText("Largest first").performClick()
        assertEquals(listOf(b.label, video, a.label), listOf(a.label, b.label, video).sortedBy { top(it) })
        rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(androidx.compose.ui.test.hasText("Installed tools (2) · 366 MB"))
        rule.onNodeWithText("Installed tools (2) · 366 MB").performClick()
        // ⚠ The control: the models' choice left the tools alone.
        rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(androidx.compose.ui.test.hasText("Canny ControlNet"))
        assertEquals(true, top("Pose Detector (MoveNet)") < top("Canny ControlNet"))
        rule.onNodeWithText("Recently used first").performClick()
        rule.onNode(androidx.compose.ui.test.hasText("Largest first") and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isPopup())).performClick()
        assertEquals(true, top("Canny ControlNet") < top("Pose Detector (MoveNet)"))
    }

    /** ⭐ The tools' own menu, only with their list open, at the right as the models' one (Abraham, 2027-01-02); the tool that ran last is first, without a tap. */
    @Test @AlsoNarrow
    fun theToolThatRanLastIsFirst() = toolsSort("models-tab-tools-sort")

    @Test @Config(qualifiers = "w384dp-h832dp-xxhdpi") fun theToolsSortAt384() = toolsSort("models-tab-tools-sort-w384")

    /** ⭐ A phone with every tool on it: closed the heading says how much they take, open it is one line beside its sort, as the models' is. */
    @Test @AlsoNarrow fun manyToolsHeading() = manyTools("models-tab-many-tools")

    @Test @Config(qualifiers = "w384dp-h832dp-xxhdpi") fun manyToolsHeadingAt384() = manyTools("models-tab-many-tools-w384")

    private fun manyTools(shot: String) {
        val rows = ModelCatalog.all.filter { it.builds.isNotEmpty() }.take(2).mapIndexed { i, s -> video(s, here = true).copy(selected = i == 0) }
        models(rows = rows, here = true, allTools = true)
        capture("$shot-closed")
        rule.onAllNodesWithText("Installed tools (", substring = true, useUnmergedTree = true).onFirst().performClick()
        capture("$shot-open")
        val name = rule.onAllNodesWithText("Installed tools (", substring = true, useUnmergedTree = true).onFirst().fetchSemanticsNode()
        val said = name.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { it.text }
        assertTrue(said, Regex("Installed tools \\(\\d\\d\\)").matches(said))
        val lines = name.boundsInRoot.height / box("Installed (2)").height
        val wide = rule.onRoot().fetchSemanticsNode().boundsInRoot.width / rule.density.density >= 380
        assertTrue("$lines lines", lines < (if (wide) 1.5f else 2.5f))
    }

    private fun toolsSort(shot: String) {
        com.abrah.nightmare.LastUse.mark(app, com.abrah.nightmare.pose.PoseDetector.ID, 1_000L)
        com.abrah.nightmare.LastUse.mark(app, "canny", 9_000L)
        val rows = ModelCatalog.all.filter { it.builds.isNotEmpty() }.take(2).mapIndexed { i, s -> video(s, here = true).copy(selected = i == 0) }
        models(rows = rows, here = true)
        rule.onAllNodesWithText("Recently used first").assertCountEquals(1)
        openTools()
        rule.onAllNodesWithText("Recently used first").assertCountEquals(2)
        val (models, tools) = box("Recently used first") to box("Recently used first", 1)
        val name = box("Installed tools (2)")
        assertTrue("beside the name, not under it: $name, $tools", tools.left >= name.right && tools.center.y in name.top..name.bottom)
        // ⚠ The tools' heading has its arrow at the edge, the models' has none.
        assertTrue("at the right: $models, $tools", models.right - tools.right in 0f..(40 * rule.density.density))
        assertTrue(top("Canny ControlNet") < top("Pose Detector (MoveNet)"))
        capture(shot)
        closeTools()
        rule.onAllNodesWithText("Recently used first").assertCountEquals(1)
    }

    /** ⭐ The model that ran last is first, whatever it makes; the one in use has not run and comes after them. */
    @Test
    fun theModelThatRanLastIsFirst() {
        val (a, b) = ModelCatalog.all.filter { it.builds.isNotEmpty() && it.family == Family.ANIMA_DIT }.take(2)
        com.abrah.nightmare.LastUse.mark(app, b.id, 1_000L)
        com.abrah.nightmare.LastUse.mark(app, com.abrah.nightmare.music.MusicNode.lastUseId(com.abrah.nightmare.music.MusicNode.TURBO), 9_000L)
        models(rows = listOf(video(a, here = true).copy(selected = true), video(b, here = true)), music = tool("ACE-Step 1.5", 4000, true))
        assertEquals(listOf("ACE-Step 1.5", b.label, a.label), top3(a.label, b.label, "ACE-Step 1.5"))
    }

    @org.junit.Before fun nothingRanYet() = com.abrah.nightmare.LastUse.forget()

    private fun top3(a: String, b: String, c: String) = listOf(a, b, c).sortedBy { top(it) }

    /** ⭐ The user, 2027-01-01: "Trellis doesnt show up in Installed". What is on the phone is under Installed, a song's model too, and no heading stays over nothing. */
    @Test @AlsoNarrow
    fun theSongAnd3dModelsAreUnderInstalled() {
        val row = video(ModelCatalog.all.first { it.builds.isNotEmpty() }, here = true).copy(selected = true, onDisk = 1L shl 30)
        models(rows = listOf(row), here = true, music = tool("ACE-Step 1.5", 4000, true), trellis = tool("TRELLIS.2", 9000, true))
        rule.onNodeWithText("Installed (3)").assertExists()
        // ⚠ The chip alone; the control below has the heading too.
        rule.onAllNodesWithText("Music").assertCountEquals(1)
        rule.onAllNodesWithText("3D").assertCountEquals(1)
        val name = row.spec.label
        assertEquals(listOf(name, "ACE-Step 1.5", "TRELLIS.2"), top3("TRELLIS.2", "ACE-Step 1.5", name))
        rule.onAllNodesWithText("Recently used first").onFirst().performClick()
        rule.onNodeWithText("Largest first").performClick()
        assertEquals(listOf("TRELLIS.2", "ACE-Step 1.5", name), top3(name, "ACE-Step 1.5", "TRELLIS.2"))
        capture("models-tab-installed-songs-3d")
    }

    /** ⚠ The control: not here, each keeps its own heading, and one that is coming is under Downloading. */
    @Test
    fun aSongModelThatIsComingIsUnderDownloading() {
        models(music = tool("ACE-Step 1.5", 4000), trellis = tool("TRELLIS.2", 9000).copy(progress = com.abrah.nightmare.ModelInstaller.Progress("x", 1, 2)))
        rule.onAllNodesWithText("Installed (", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("Music").assertCountEquals(2)
        rule.onAllNodesWithText("3D").assertCountEquals(1)
        assertTrue(top("Downloading") < top("TRELLIS.2"))
        assertTrue(top("TRELLIS.2") < top("ACE-Step 1.5"))
    }

    /** ⚠ With one model and one tool there is nothing to sort; the tools have a choice of their own. */
    @Test @AlsoNarrow
    fun theSortIsThereWhenThereIsSomethingToSort() {
        val row = video(ModelCatalog.all.first { it.builds.isNotEmpty() }, here = true)
        models(rows = listOf(row))
        rule.onNodeWithText("Installed (1)").assertExists()
        rule.onAllNodesWithText("Recently used first").assertCountEquals(0)
    }

    /** C: a search and a chosen family are about something else: the row is in neither. */
    @Test
    fun aSearchAndAFamilyDoNotShowTheRow() {
        models(rows = listOf(video(anima, here = true), video(flux)), here = true)
        rule.onNodeWithText("Installed tools (2) · 366 MB").assertExists()
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("anima")
        rule.onAllNodesWithText("Installed tools", substring = true).assertCountEquals(0)
        rule.onNodeWithContentDescription("Clear the search").performClick()
        rule.onNodeWithText("Installed tools (2) · 366 MB").assertExists()
        pick("Family: All families", "Anima")
        rule.onNodeWithContentDescription("About Anima").assertExists()
        rule.onAllNodesWithText("Installed tools", substring = true).assertCountEquals(0)
    }

    /** ⚠ Auto Segmenter's card had Segment Anything's words, Smart describe's Florence's: every tool explains itself. */
    @Test
    fun autoSegmenterHasItsOwnText() {
        models(ModelKind.TOOLS)
        rule.onNodeWithContentDescription("About Auto Segmenter (ATR)").performClick()
        rule.onNodeWithText("Enable auto mask", substring = true).assertExists()
    }

    @Test
    fun smartDescribeHasItsOwnText() {
        models(ModelKind.TOOLS)
        rule.onNodeWithText("Category: All tools").performClick()
        rule.onNodeWithText("Prompt").performClick()
        rule.onNodeWithContentDescription("About Smart describe (Qwen3-VL 4B)").performClick()
        rule.onNodeWithText("Qwen3-VL 4B (Apache 2.0)", substring = true).assertExists()
    }

    /** C: every model deleted, the tools left behind: that is when nobody saw them. */
    @Test
    fun theyShowWithNoModelInstalled() {
        models(rows = listOf(video(ModelCatalog.all.first { it.builds.isNotEmpty() })), here = true)
        rule.onAllNodesWithText("Installed (", substring = true).assertCountEquals(0)
        rule.onNodeWithText("Installed tools (2) · 366 MB").assertExists()
        rule.onNodeWithText("Recently used first").assertDoesNotExist()
        openTools()
        rule.onNodeWithText("Recently used first").assertExists()
    }

    /** ⭐ An upscaler and LivePortrait on the phone take space too: both in the row, each counted once. */
    @Test
    fun upscalersAndLivePortraitAreInTheRow() {
        models(rows = listOf(video(ModelCatalog.all.first { it.builds.isNotEmpty() }, here = true)), here = true, extras = true)
        rule.onNodeWithText("Installed tools (4) · 933 MB").performClick()
        rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(androidx.compose.ui.test.hasText("LivePortrait"))
        rule.onNodeWithText("LivePortrait").assertExists()
    }
}
