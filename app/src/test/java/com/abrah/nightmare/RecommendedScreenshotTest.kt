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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.abrah.nightmare.ui.LibraryScreen
import com.abrah.nightmare.ui.LibraryTab
import com.abrah.nightmare.ui.ModelKind
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.ModelsScreen
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ToolRow
import com.abrah.nightmare.ui.UpscalerRow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ Recommended, Music in All and in the Family list, and the first launch's second step, drawn whole and tapped. */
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

    @Test @AlsoNarrow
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
            // ⭐ None of the three runs here: closed, as on the picture models' chips.
            rule.onNode(hasText(text(R.string.mb_section_unsupported, 3))).performClick()
            rule.waitForIdle()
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

    /**
     * ⭐ All (Abraham, 2027-01-01): a music model this phone cannot run is under "Not for this phone" with the picture and video
     * models, closed and counted with them, its reason on its card. One that runs stays in Music, one that is here too, with its ⋮.
     */
    @Test @AlsoNarrow
    @Config(qualifiers = "+h1700dp")
    fun aMusicModelThatCannotRunIsNotForThisPhone() {
        val s8 = DeviceProbe.Caps(73, 4, true, "SM8635", ramBytes = 11L shl 30)
        try {
            DeviceProbe.measuredForTest(s8)
            val qwen = ModelCatalog.builtIn.filter { it.family == Family.QWEN21 }
            assertEquals("the control: one of the two does not run here", 1, qwen.count { it.buildFor(s8) == null })
            show {
                LibraryScreen(tab = LibraryTab.MODELS, onTab = {}, flows = {}, models = {
                    ModelsScreen(
                        rows = qwen.map { ModelRow(it, it.buildFor(s8), false, false, noHmx = it.noHmxOn(s8), needsRam = it.ramNeeded(s8)) },
                        busy = false, error = null,
                        onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {}, caps = s8,
                        music = ToolRow("ACE-Step 1.5", 4_380_940_544L, installed = false, onCpu = true),
                        musicXl = ToolRow("ACE-Step 1.5 XL", 5_305_828_736L, installed = false, supported = false),
                        musicYue = ToolRow("YuE2 3B", 4_340_729_408L, installed = true, onDisk = 4_340_729_408L, supported = false, npuWrong = true),
                        musicFlash = ToolRow("ACE-Music V1 Flash", 4_889_678_528L, installed = false, supported = false, npuWrong = true),
                    )
                })
            }
            fun cards() = listOf("ACE-Step 1.5", "YuE2 3B", "ACE-Step 1.5 XL", "ACE-Music V1 Flash").map { count(it) }
            val shut = text(R.string.mb_section_unsupported, 3)
            assertEquals("shut, and counted together", 1, count(shut))
            assertEquals(listOf(1, 1, 0, 0), cards())
            rule.onNodeWithText(shut).performClick()
            rule.waitForIdle()
            assertEquals(listOf(1, 1, 1, 1), cards())
            assertEquals("XL says so", 1, count(text(R.string.cannot_run_it)))
            assertEquals("Flash its reason, and the YuE2 that is here", 2, count(text(R.string.music_not_here)))
            fun top(t: String) = rule.onNodeWithText(t).fetchSemanticsNode().positionInRoot.y
            for (no in listOf("ACE-Step 1.5 XL", "ACE-Music V1 Flash")) org.junit.Assert.assertTrue(no, top(no) > top(shut))
            for (yes in listOf("ACE-Step 1.5", "YuE2 3B")) org.junit.Assert.assertTrue(yes, top(yes) < top(shut))
            capture("models-all-not-for-this-phone")
        } finally {
            DeviceProbe.measuredForTest(null)
        }
    }

    private fun mrj(name: String, fit: MrjCatalog.Fit, resumes: Boolean = false) = HarnessViewModel.MrjRow(
        MrjCatalog.Entry("Mr-J-369/$name", "$name.gguf", 6_837_000_000L, MrjCatalog.Kind.DIT, MrjCatalog.familyOfName(name), "mrj_$name", name, false, fit = fit),
        installed = false, progress = null, resumes = resumes,
    )

    private fun mrjTab(asked: MutableList<String>, kind: ModelKind) = show {
        LibraryScreen(tab = LibraryTab.MODELS, onTab = {}, flows = {}, models = {
            ModelsScreen(
                rows = emptyList(), busy = false, error = null,
                onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
                mrjRows = listOf(
                    mrj("moss-runs", MrjCatalog.Fit.OK), mrj("odd-name", MrjCatalog.Fit.UNSURE), mrj("krea2-stopped", MrjCatalog.Fit.UNLIKELY, resumes = true),
                    mrj("krea2-kromafine", MrjCatalog.Fit.UNLIKELY), mrj("sdxl-other-chip", MrjCatalog.Fit.NO),
                ),
                onInstallMrj = { asked += it.label },
                initialKind = kind, caps = elite,
            )
        })
    }

    /** ⭐ Abraham, 2027-01-01: his models that probably won't run are under "Not for this phone", and Download there asks first. */
    @Test @AlsoNarrow
    @Config(qualifiers = "+h1700dp")
    fun mrJsModelNotForThisPhoneAsksFirst() {
        val asked = mutableListOf<String>()
        mrjTab(asked, ModelKind.MRJ)
        val download = text(R.string.download)
        assertEquals("three above, none of the two below", 3, count(download))
        rule.onNodeWithText(text(R.string.mb_section_unsupported, 2)).performClick()
        rule.waitForIdle()
        assertEquals("on its card, and on the stopped one's above", 2, count(text(R.string.mrj_unlikely)))
        capture("models-mrj-not-for-this-phone")
        val names = listOf("moss-runs", "odd-name", "krea2-stopped", "krea2-kromafine", "sdxl-other-chip").sortedBy { rule.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        fun tap(name: String) { rule.onAllNodesWithText(download)[names.indexOf(name)].performClick(); rule.waitForIdle() }
        for (n in listOf("moss-runs", "odd-name", "krea2-stopped")) tap(n)
        assertEquals("no question above the heading, nor to go on with a stopped one", listOf("moss-runs", "odd-name", "krea2-stopped"), asked)
        asked.clear()
        tap("krea2-kromafine")
        assertEquals("nothing before the answer", emptyList<String>(), asked)
        assertEquals(1, count(text(R.string.mrj_ask_unlikely)))
        capture("models-mrj-ask")
        rule.onNodeWithText(text(R.string.cancel)).performClick()
        rule.waitForIdle()
        assertEquals("Cancel is no", emptyList<String>(), asked)
        assertEquals(0, count(text(R.string.mrj_ask_unlikely)))
        tap("sdxl-other-chip")
        assertEquals("its own reason", 1, count(text(R.string.mrj_ask_no_fit)))
        rule.onNode(hasText(download) and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog())).performClick()
        rule.waitForIdle()
        assertEquals(listOf("sdxl-other-chip"), asked)
        assertEquals("and it is gone", 0, count(text(R.string.mrj_ask_no_fit)))
    }

    /** ⭐ …and a search in All has them in the same section: the one of his that no zip fits was left out of it. */
    @Test
    @Config(qualifiers = "+h1700dp")
    fun aSearchInAllHasMrJsUnderTheSameHeading() {
        mrjTab(mutableListOf(), ModelKind.ALL)
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("mrj")
        rule.waitForIdle()
        assertEquals(1, count("moss-runs"))
        assertEquals(0, count("sdxl-other-chip"))
        rule.onNodeWithText(text(R.string.mb_section_unsupported, 2)).performClick()
        rule.waitForIdle()
        assertEquals(listOf(1, 1), listOf("krea2-kromafine", "sdxl-other-chip").map { count(it) })
    }

    /** ⭐ The same on the Upscale tab: one with no build for this chip is under that heading, not among the others. */
    @Test
    fun anUpscalerThatCannotRunIsNotForThisPhone() {
        val (a, b) = UpscalerCatalog.ALL
        show {
            ModelsScreen(
                rows = emptyList(), busy = false, error = null,
                onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {},
                upscalers = listOf(UpscalerRow(a, null, installed = false), UpscalerRow(b, b.builds.first(), installed = false)),
                initialKind = ModelKind.UPSCALE, caps = elite,
            )
        }
        assertEquals(0, count(text(R.string.cannot_run_it)))
        rule.onNodeWithText(text(R.string.mb_section_unsupported, 1)).performClick()
        rule.waitForIdle()
        assertEquals(1, count(text(R.string.cannot_run_it)))
    }

    /** ⭐ Music: a section of All, and its families in All's list under a heading of their own. */
    @Test @AlsoNarrow
    fun musicIsInAllAndInTheFamilyList() {
        models()
        scrollTo("ACE-Music V1 Flash")
        capture("models-all-music")
        val button = text(R.string.mb_family, text(R.string.mb_all_families))
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(button))
        rule.onNode(hasText(button)).performClick()
        rule.waitForIdle()
        rule.onNode(hasText("ACE-Step") and hasClickAction()).performScrollTo()
        capture("models-family-menu-music")
        rule.onNode(hasText("ACE-Step") and hasClickAction()).performClick()
        rule.waitForIdle()
        capture("models-music-family")
        assertEquals(1, count("ACE-Step 1.5"))
        assertEquals(0, count("ACE-Music V1 Flash"))
        assertEquals(1, count(text(R.string.mb_family, "ACE-Step")))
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

    @Test @AlsoNarrow
    fun theFirstLaunchAsksForAModelInOneTap() {
        var picked: String? = null
        show { com.abrah.nightmare.ui.StartModelDialog(Recommended.start(elite)!!, elite, { picked = it.id }) }
        capture("dialog-start-model")
        assertEquals(1, count(text(R.string.start_model_picture_time, "512x512", 3)))
        rule.onNode(hasText(text(R.string.start_model_quality)) and hasClickAction()).performClick()
        assertEquals(MossModes.FOUR, picked)
    }
}

@RunWith(NarrowRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h690dp-xxhdpi")
class Narrow320Recommended : RecommendedScreenshotTest()
