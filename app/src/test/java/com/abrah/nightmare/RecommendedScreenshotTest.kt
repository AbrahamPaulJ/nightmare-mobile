package com.abrah.nightmare

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.abrah.nightmare.ui.LibraryScreen
import com.abrah.nightmare.ui.LibraryTab
import com.abrah.nightmare.ui.ModelKind
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.ModelsScreen
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ToolRow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ Recommended, Music in All and in the Family menu, and the first launch's second step, drawn whole and tapped. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
open class RecommendedScreenshotTest {
    @get:org.junit.Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:org.junit.Rule
    val rule = androidx.compose.ui.test.junit4.createComposeRule()

    private val ctx get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private val elite = DeviceProbe.Caps(79, 8, true, "SM8750", ramBytes = 11L shl 30)

    @org.junit.After
    fun reset() { DitGpu.openClForTest = null }

    private fun show(content: @Composable () -> Unit) {
        rule.setContent {
            NightmareTheme(darkTheme = true) { androidx.compose.material3.Surface(Modifier.fillMaxSize()) { content() } }
        }
        rule.waitForIdle()
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun capture(name: String) {
        rule.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name))
    }

    private fun row(s: ModelSpec, installed: Set<String>) =
        ModelRow(s, s.buildFor(elite), s.id in installed, s.id == V1_MODEL && s.id in installed, onDisk = 1_054_661_172L)

    private fun models(installed: Set<String> = setOf(V1_MODEL), kind: ModelKind? = null) = show {
        LibraryScreen(tab = LibraryTab.MODELS, onTab = {}, flows = {}, models = {
            ModelsScreen(
                rows = ModelCatalog.builtIn.filterNot { it.hexOnly }.map { row(it, installed) }, busy = false, error = null,
                onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
                wans = ModelCatalog.video.map { row(it, installed) },
                music = ToolRow("ACE-Step 1.5", 4_380_940_544L, installed = false),
                musicFlash = ToolRow("ACE-Music V1 Flash", 4_889_678_528L, installed = false),
                initialKind = kind, recommended = Recommended.picks(elite), caps = elite,
            )
        })
    }

    private fun text(id: Int, vararg a: Any) = ctx.getString(id, *a)
    private fun count(t: String) = rule.onAllNodesWithText(t).fetchSemanticsNodes().size
    /** ⚠ To the whole list row that holds [t], not to the words alone: Compose's tests (1.13, not 1.7) stop at the words. */
    private fun scrollTo(t: String) {
        val row = androidx.compose.ui.test.hasParent(hasScrollToNodeAction()) and androidx.compose.ui.test.hasAnyDescendant(hasText(t))
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(row or hasText(t))
    }

    @Test
    @Config(qualifiers = "+h2300dp")
    fun theSectionSitsBetweenInstalledAndAvailable() {
        models()
        val why = text(R.string.rec_why)
        assertEquals("AbsoluteReality is installed, so five cards", 5, count(why))
        assertEquals("closed by default", 0, count(text(R.string.rec_what_quality)))
        rule.onAllNodesWithText(why).onFirst().performClick()
        capture("models-recommended")
        fun top(t: String) = rule.onAllNodesWithText(t).onFirst().fetchSemanticsNode().positionInRoot.y
        val rec = top(text(R.string.mb_section_recommended))
        assert(top(text(R.string.mb_section_installed, 1)) < rec)
        assertEquals("not in Available as well", 1, count("DreamShaper XL"))
    }

    /** ⭐ Built-in MOSS as an 8 Gen 2 shows it: MOSS-Image SFT, one card for its modes, and Base, each with the plain line, none of them recommended. */
    @Test
    @Config(qualifiers = "+h1500dp")
    fun mossOnAn8Gen2SaysItIsExperimental() {
        val g2 = DeviceProbe.Caps(73, 8, true, "SM8550", ramBytes = 11L shl 30)
        try {
            DeviceProbe.measuredForTest(g2)
            val moss = MossModes.oneCard(ModelCatalog.builtIn.filter { it.family == Family.MOSS && !it.hiddenHere(g2, here = false) }.map { ModelRow(it, it.buildFor(g2), false, false, noHmx = it.noHmxOn(g2)) }, g2)
            assertEquals(listOf(MossModes.FOUR, "moss_image_base"), moss.map { it.spec.id })
            show {
                LibraryScreen(tab = LibraryTab.MODELS, onTab = {}, flows = {}, models = {
                    ModelsScreen(
                        rows = moss,
                        busy = false, error = null,
                        onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
                        recommended = Recommended.picks(g2), caps = g2,
                    )
                })
            }
            assertEquals(2, count(text(R.string.moss_experimental, "8 Gen 2")))
            assertEquals("Z-Image stays the pick", 0, count(text(R.string.rec_why)))
            capture("models-moss-8gen2")
        } finally {
            DeviceProbe.measuredForTest(null)
        }
    }

    /** ⭐ Wan 2.2 as an 8s Gen 3 shows it (1.6.471): Turbo and Fun Control offered with one plain line, the 14B dimmed as before. */
    @Test
    @Config(qualifiers = "+h1500dp")
    fun wanOnAnSChipSaysItIsExperimental() {
        val s8 = DeviceProbe.Caps(73, 4, true, "SM8635", ramBytes = 11L shl 30)
        try {
            DeviceProbe.measuredForTest(s8)
            show {
                LibraryScreen(tab = LibraryTab.MODELS, onTab = {}, flows = {}, models = {
                    ModelsScreen(
                        rows = emptyList(), busy = false, error = null,
                        onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
                        wans = ModelCatalog.video.map { ModelRow(it, it.buildFor(s8), false, false, noHmx = it.noHmxOn(s8)) },
                        initialKind = ModelKind.VIDEO, caps = s8,
                    )
                })
            }
            assertEquals(2, count(text(R.string.wan_int8_experimental, "8s Gen 3")))
            assertEquals(0, count(text(R.string.dit_i8_hmx_short, "8s Gen 3")))
            capture("models-video-8s")
        } finally {
            DeviceProbe.measuredForTest(null)
        }
    }

    /** ⭐ ...and as an 8 Gen 2 shows it: the same two with the plain line, no word of the 8-bit mode. */
    @Test
    @Config(qualifiers = "+h1500dp")
    fun wanOnAn8Gen2SaysItIsExperimental() {
        val g2 = DeviceProbe.Caps(73, 8, true, "SM8550", ramBytes = 11L shl 30)
        try {
            DeviceProbe.measuredForTest(g2)
            show {
                LibraryScreen(tab = LibraryTab.MODELS, onTab = {}, flows = {}, models = {
                    ModelsScreen(
                        rows = emptyList(), busy = false, error = null,
                        onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
                        wans = ModelCatalog.video.map { ModelRow(it, it.buildFor(g2), false, false, noHmx = it.noHmxOn(g2)) },
                        initialKind = ModelKind.VIDEO, caps = g2,
                    )
                })
            }
            assertEquals(2, count(text(R.string.moss_experimental, "8 Gen 2")))
            assertEquals(0, count(text(R.string.wan_int8_experimental, "8 Gen 2")))
            capture("models-video-8gen2")
        } finally {
            DeviceProbe.measuredForTest(null)
        }
    }

    /** ⭐ GitHub #226: on an 8s Gen 3 Qwen Image 2.1 Turbo is offered as experimental; the base, under "Not for this phone", names that chip and says nothing of how it runs. */
    @Test
    @Config(qualifiers = "+h1500dp")
    fun qwenOnAnSChipOffersTurboAlone() {
        val s8 = DeviceProbe.Caps(73, 4, true, "SM8635", ramBytes = 11L shl 30)
        try {
            DeviceProbe.measuredForTest(s8)
            val qwen = ModelCatalog.builtIn.filter { it.family == Family.QWEN21 }
            assertEquals(2, qwen.size)
            show {
                LibraryScreen(tab = LibraryTab.MODELS, onTab = {}, flows = {}, models = {
                    ModelsScreen(
                        rows = qwen.map { ModelRow(it, it.buildFor(s8), false, false, noHmx = it.noHmxOn(s8), needsRam = it.ramNeeded(s8)) },
                        busy = false, error = null,
                        onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {}, caps = s8,
                    )
                })
            }
            // One tap, one turn: open, shut, open.
            for (shown in listOf(1, 0, 1)) {
                rule.onNodeWithText(text(R.string.mb_section_unsupported, 1)).performClick()
                rule.waitForIdle()
                assertEquals(shown, count(text(R.string.not_on_chip, "8s Gen 3")))
            }
            assertEquals(1, count(text(R.string.wan_int8_experimental, "8s Gen 3")))
            assertEquals(0, count(text(R.string.dit_i8_hmx_short, "8s Gen 3")))
            assertEquals(1, count("8 Gen 2+"))
            capture("models-qwen-8s")
        } finally {
            DeviceProbe.measuredForTest(null)
        }
    }

    /** ⚠ With the 8-bit mode off the two cards said only "this device cannot run it": the reason was dropped. */
    @Test
    @Config(qualifiers = "+h1500dp")
    fun wanWithoutTheEightBitModeSaysWhy() {
        val s8 = DeviceProbe.Caps(73, 4, true, "SM8635", ramBytes = 11L shl 30)
        try {
            DeviceProbe.measuredForTest(s8)
            DeviceProbe.hmxI8BadForTest(true)
            show {
                LibraryScreen(tab = LibraryTab.MODELS, onTab = {}, flows = {}, models = {
                    ModelsScreen(
                        rows = emptyList(), busy = false, error = null,
                        onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
                        wans = listOf(ModelCatalog.WAN22, ModelCatalog.WAN22_FUN, ModelCatalog.WAN22_A14B_I2V).map { ModelRow(it, it.buildFor(s8), false, false) },
                        initialKind = ModelKind.VIDEO, caps = s8,
                    )
                })
            }
            assertEquals(2, count(text(R.string.wan_int8_blocked, "8s Gen 3")))
            assertEquals("the 14B's own refusal stays", 1, count(text(R.string.cannot_run_it)))
        } finally {
            DeviceProbe.hmxI8BadForTest(false)
            DeviceProbe.measuredForTest(null)
        }
    }

    @Test
    fun itIsOnlyInAllWithNoSearch() {
        models(kind = ModelKind.GENERATE)
        assertEquals(0, count(text(R.string.mb_section_recommended)))
        rule.onNode(hasText(text(R.string.mb_kind_all)) and hasClickAction()).performClick()
        rule.waitForIdle()
        scrollTo(text(R.string.mb_section_recommended))
        assertEquals(1, count(text(R.string.mb_section_recommended)))
    }

    @Test
    fun itGoesWhenAllAreInstalled() {
        models(installed = Recommended.picks(elite).map { it.spec.id }.toSet())
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("AnythingV5"))
        assertEquals(0, count(text(R.string.mb_section_recommended)))
    }

    /** ⭐ Music: a section of All, a row in the Family menu, and a page whose Back comes back to All. */
    @Test
    fun musicIsInAllAndInTheFamilyMenu() {
        models()
        scrollTo("ACE-Music V1 Flash")
        capture("models-all-music")
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text(R.string.mb_family, text(R.string.mb_all_families))))
        rule.onNode(hasText(text(R.string.mb_family, text(R.string.mb_all_families)))).performClick()
        rule.waitForIdle()
        val item = hasText(text(R.string.mb_kind_music)) and hasText("2")
        rule.onNode(item).performClickAfterScroll()
        capture("models-music-page")
        assertEquals(1, count("ACE-Step 1.5"))
        // ⚠ On the arrow: the row's middle is the (i) beside the name on a 320dp phone.
        rule.onNode(androidx.compose.ui.test.hasContentDescription(text(R.string.mb_back))).performTouchInput { click(centerLeft + androidx.compose.ui.geometry.Offset(28.dp.toPx(), 0f)) }
        rule.waitForIdle()
        assertEquals(1, count(text(R.string.mb_family, text(R.string.mb_all_families))))
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performClickAfterScroll() {
        performScrollTo()
        capture("models-family-menu-music")
        performClick()
    }

    /** ⭐ A chip we never timed says the picture's size alone. */
    @Test
    fun theStartCardsSayNoTimeWhereThereIsNone() {
        val gen3 = DeviceProbe.Caps(75, 8, true, "SM8650", ramBytes = 11L shl 30)
        show { com.abrah.nightmare.ui.StartModelDialog(Recommended.start(gen3)!!, gen3, {}) }
        capture("dialog-start-model-no-time")
        assertEquals(1, count(text(R.string.start_model_picture, "1024x1024")))
    }

    /** ⭐ With no usable NPU it is one model, with a way past it. */
    @Test
    fun aPhoneWithNoNpuIsOfferedOneModel() {
        val mtk = DeviceProbe.Caps(DeviceProbe.FLOOR_ARCH, 0, true, "MT6989", ramBytes = 11L shl 30, qualcomm = false)
        var picked: String? = null; var notNow = false
        show { com.abrah.nightmare.ui.StartModelDialog(Recommended.start(mtk)!!, mtk, { picked = it.id }) { notNow = true } }
        capture("dialog-start-model-no-npu")
        assertEquals(1, count("AbsoluteReality"))
        rule.onNodeWithText(text(R.string.model_not_now)).performClick()
        assertEquals(true, notNow)
        rule.onNode(hasText("AbsoluteReality") and hasClickAction()).performClick()
        assertEquals(V1_MODEL, picked)
    }

    @Test
    fun theFirstLaunchAsksForAModelInOneTap() {
        var picked: String? = null
        show { com.abrah.nightmare.ui.StartModelDialog(Recommended.start(elite)!!, elite, { picked = it.id }) }
        capture("dialog-start-model")
        assertEquals(1, count(text(R.string.start_model_picture_time, "512x512", 3)))
        rule.onNode(hasText(text(R.string.start_model_quality)) and hasClickAction()).performClick()
        assertEquals(MossModes.FOUR, picked)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xxhdpi")
class Narrow384Recommended : RecommendedScreenshotTest()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class Narrow360Recommended : RecommendedScreenshotTest()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h690dp-xxhdpi")
class Narrow320Recommended : RecommendedScreenshotTest()
