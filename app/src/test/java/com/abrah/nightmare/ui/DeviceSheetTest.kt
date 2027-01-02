package com.abrah.nightmare.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.DeviceProbe.Caps
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.R
import com.abrah.nightmare.goldenPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ "This device" as the user's drawing has it (2027-01-01), on the phones and in the languages it must fit. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-port-xxhdpi")
class DeviceSheetTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<Context>()
    private val room = DeviceRoom(4_700_000_000, 11_700_000_000, 19_400_000_000, 234_000_000_000)
    private val s25 = Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11_700_000_000)
    private val mediatek = Caps(arch = 68, vtcmMb = 2, measured = false, soc = "MT6989", qualcomm = false)
    private val unknown = Caps(arch = 68, vtcmMb = 2, measured = false, soc = "SM7999")

    private fun runs(c: Caps) = DeviceRuns.on(c, neodragonNo = false, chatEngine = true, mature = false)

    private fun show(c: Caps, dark: Boolean = true, black: Boolean = false, accent: Prefs.Accent = Prefs.Accent.VIOLET, onShare: (String) -> Unit = {}) {
        rule.setContent {
            NightmareTheme(darkTheme = dark, black = black, accent = accent) { DeviceSheet(c, {}, given = room, runs = runs(c), onShare = onShare) }
        }
        rule.waitForIdle()
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun shot(name: String) = com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, "device-$name"))

    @Test fun asDrawn() { show(s25, black = true, accent = Prefs.Accent.BLUE); shot("black-blue") }
    @Test fun dark() { show(s25); shot("dark") }
    @Test fun light() { show(s25, dark = false); shot("light") }
    @Test fun mediatek() { show(mediatek); shot("mediatek") }
    @Test fun unknownChip() { show(unknown); shot("unknown") }
    @Test @Config(qualifiers = "w780dp-h360dp-land-xxhdpi") fun sideways() { show(s25); shot("sideways") }
    @Test @Config(qualifiers = "w320dp-h640dp-port-xhdpi") fun narrow() { show(s25); shot("narrow") }
    @Test @Config(qualifiers = "ru-w411dp-h891dp-port-xxhdpi") fun russian() { show(s25); shot("ru") }
    @Test @Config(qualifiers = "zh-rCN-w411dp-h891dp-port-xxhdpi") fun chinese() { show(s25); shot("zh") }
    @Test @Config(qualifiers = "ja-w411dp-h891dp-port-xxhdpi") fun japanese() { show(s25); shot("ja") }
    @Test @Config(qualifiers = "ko-w411dp-h891dp-port-xxhdpi") fun korean() { show(s25); shot("ko") }

    @Test
    // ⚠ The phone's own setting: a dialog reads it from the resources, not from the density around it.
    @Config(qualifiers = "w320dp-h640dp-port-xhdpi", fontScale = 2f)
    fun atFontScaleTwoEverythingIsReachable() {
        show(s25)
        shot("font2")
        rule.onNodeWithText(app.getString(R.string.err_share)).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.close)).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.device_chat_model)).performScrollTo().assertIsDisplayed()
    }

    /** ⭐ A phone whose check refused Anima on the GPU is not promised it; [mediatek]'s picture has the other sentence. */
    @Test
    fun animaIsNamedOnlyWhereItIsOffered() {
        val before = com.abrah.nightmare.GpuSteps.verdict
        try {
            com.abrah.nightmare.GpuSteps.verdictForTest(com.abrah.nightmare.GpuSteps.Verdict.WRONG)
            show(mediatek)
            rule.onNodeWithText(app.getString(R.string.device_no_snapdragon, "MT6989")).assertExists()
            rule.onNodeWithText(app.getString(R.string.device_no_snapdragon_anima, "MT6989")).assertDoesNotExist()
        } finally { com.abrah.nightmare.GpuSteps.verdictForTest(before) }
    }

    @Test
    fun animaIsNamedWhereItIsOffered() {
        show(mediatek)
        rule.onNodeWithText(app.getString(R.string.device_no_snapdragon_anima, "MT6989")).assertExists()
    }

    @Test
    fun theChipHasItsNameAndNeverAGuess() {
        assertEquals("Snapdragon 8 Elite", DeviceProbe.title("SM8750"))
        assertEquals("Snapdragon 8 Gen 2", DeviceProbe.title("SM8550-AC"))
        for (code in listOf("SM7999", "MT6989", "Tensor G3", "QCS8550", "")) assertEquals(code, DeviceProbe.title(code))
        assertTrue("every chip with an arch has a name", DeviceProbe.CHIP_NAMES.keys.containsAll(DeviceProbe.SOC_TO_ARCH.keys))
        assertEquals("SM8750 · NPU · MB", chipLine(s25, "NPU", "MB"))
        // ⚠ The floor's numbers are nobody's, and a code that is the title is not said twice.
        for (c in listOf(mediatek, unknown)) assertEquals(c.soc, "", chipLine(c, "NPU", "MB"))
        assertEquals("NPU · MB", chipLine(unknown.copy(arch = 73, measured = true), "NPU", "MB"))
    }

    @Test
    fun eachKindFollowsItsOwnRule() {
        val all = runs(s25)
        assertEquals(listOf(true, true, true, true, true), listOf(all.pictures, all.videos, all.music, all.objects, all.chat))
        val none = runs(mediatek)
        assertTrue("SD 1.5 runs on its CPU and GPU", none.pictures && none.models in 1 until none.total)
        assertFalse("no Hexagon, no video", none.videos)
        assertTrue("ACE-Step runs on every processor", none.music)
        assertFalse("no Hexagon, no 3D", none.objects)
        assertFalse(none.chat)
        assertFalse("the Chat needs the 8 Gen 3's two sessions", runs(Caps(73, 8, true, "SM8550", 11_700_000_000)).chat)
        assertFalse("...and the engine's cores and RAM", DeviceRuns.on(s25, neodragonNo = false, chatEngine = false).chat)
        show(mediatek)
        val no = app.getString(R.string.cannot_run_it)
        rule.onNode(hasText(app.getString(R.string.device_videos)) and hasStateDescription(no)).assertExists()
        rule.onNode(hasText(app.getString(R.string.mb_kind_music)) and hasStateDescription(app.getString(R.string.device_supported))).assertExists()
    }

    /** ⚠ Neodragon's own check failed on this phone: Wan is still a video, and it counts. Neither on a chip below both. */
    @Test
    fun wanIsAVideoWithoutNeodragon() {
        fun on(c: Caps, neodragonNo: Boolean = true, mature: Boolean = false) = DeviceRuns.on(c, neodragonNo, chatEngine = true, mature = mature)
        assertTrue(on(s25).videos)
        assertFalse("no Wan and no Neodragon", on(Caps(68, 4, true, "SM8350", 7_500_000_000)).videos)
        val video = com.abrah.nightmare.ModelCatalog.video.filter { !it.hiddenHere(s25, here = false) }
        val pictures = com.abrah.nightmare.ModelCatalog.builtInFor(s25).filter { !it.hiddenHere(s25, here = false) && com.abrah.nightmare.MossModes.counts(it.id, s25) }
        assertTrue("a control: there is an adult one of each", video.any { it.mature } && pictures.any { it.mature })
        assertEquals("as Models lists them", (pictures + video).count { !it.mature }, on(s25).total)
        assertEquals("...and with Show mature content on", (pictures + video).size, on(s25, mature = true).total)
    }

    @Test
    fun shareHandsOnTheFactsAndNothingOfThePerson() {
        var said = ""
        show(s25) { said = it }
        rule.onNodeWithText(app.getString(R.string.err_share)).performClick()
        for (w in listOf("Snapdragon 8 Elite", "SM8750", "v79 (measured)", "4.7 GB free of 11.7 GB", "19.4 GB free of 234 GB", "Android ", com.abrah.nightmare.BuildConfig.VERSION_NAME, "3D: yes", "chat model: yes"))
            assertTrue("$w in\n$said", w in said)
        assertTrue("(from the chip table)" in deviceWords(s25.copy(measured = false), room, runs(s25)))
        assertFalse("no phone's name", android.os.Build.MODEL in said)
    }
}
