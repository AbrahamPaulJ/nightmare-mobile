package com.abrah.nightmare.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.height
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.R
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ Settings, one switch or field after another (the walk of 2026-12-30): what each did not do. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class SettingsRepairsTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun show(content: @Composable () -> Unit) = rule.setContent {
        NightmareTheme { androidx.compose.material3.Surface { content() } }
    }

    /** ⭐ The caret stood in front of the "https://" the field opens with: "mirror.example.orghttps://" was saved. */
    @Test
    fun aCustomDownloadAddressIsTypedBehindItsHttps() {
        val saved = mutableListOf<String>()
        show { SettingsScreen(theme = Prefs.Theme.DARK, onTheme = {}, initialPage = 2, onDownloadBase = { saved += it }) }
        rule.onNodeWithText(app.getString(R.string.source_custom)).performScrollTo().performClick()
        val field = rule.onNode(hasSetTextAction() and hasText("https://"))
        field.performTextInput("mirror.example.org")
        rule.onNode(hasSetTextAction() and hasText("https://mirror.example.org")).performImeAction()
        assertEquals("https://mirror.example.org", saved.first())
    }

    /** ⭐ Stop in the API's notification, over an open Settings: the switch stayed on, and the next tap turned it off instead of on. */
    @Test
    fun theApisSwitchFollowsTheNotificationsStop() {
        var on by androidx.compose.runtime.mutableStateOf(true)
        var stored = true
        show { SettingsScreen(theme = Prefs.Theme.DARK, onTheme = {}, initialPage = 3, api = ApiState(on, "", emptyList()), onApiLook = { on = stored }) }
        rule.onNodeWithText(app.getString(R.string.api_token_label)).assertExists()
        stored = false   // the notification's Stop
        rule.mainClock.advanceTimeBy(2_500)
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.api_token_label)).assertDoesNotExist()
    }

    /** ⭐ Back from the zoom mode, the page is where it was: the row at the same height, and in a lower window still in sight. */
    @Test @Config(qualifiers = "w411dp-h500dp-xhdpi")
    fun theZoomsRowIsWhereItWasLeft() = rowIsWhereItWasLeft(R.string.zoom_adjust, SettingsFocus.ZOOM, 0)

    /** ⭐ …and the text size's, under it. */
    @Test @Config(qualifiers = "w411dp-h500dp-xhdpi")
    fun theTextSizesRowIsWhereItWasLeft() = rowIsWhereItWasLeft(R.string.text_size_adjust, SettingsFocus.TEXT_SIZE, 1)

    private fun rowIsWhereItWasLeft(name: Int, mine: SettingsFocus, button: Int) {
        var gone by androidx.compose.runtime.mutableStateOf(false)
        var focus by androidx.compose.runtime.mutableStateOf<SettingsFocus?>(null)
        var high by androidx.compose.runtime.mutableStateOf(500)
        var at = -1
        show {
            if (!gone) androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.height(high.dp)) {
                SettingsScreen(theme = Prefs.Theme.DARK, onTheme = {}, zoom = DefaultZoom.P84, onAdjustZoom = { at = it; gone = mine == SettingsFocus.ZOOM }, onAdjustTextSize = { at = it; gone = mine == SettingsFocus.TEXT_SIZE }, focus = focus, zoomRowAt = at, onFocusShown = { focus = null })
            }
        }
        val row = { rule.onNodeWithText(app.getString(name)) }
        rule.onNodeWithText("84%").assertExists()
        row().performScrollTo()
        // ⚠ Not at the window's edge, where a plain "bring into view" would put it too.
        rule.onRoot().performTouchInput { swipe(center, center.copy(y = center.y - 200f), 1_000) }
        rule.waitForIdle()
        val before = row().getBoundsInRoot()
        rule.onAllNodes(hasText(app.getString(R.string.flows_open)))[button].performClick()
        rule.waitForIdle()
        assertEquals(true, gone)
        rule.runOnIdle { focus = mine; gone = false }
        rule.waitForIdle()
        assertEquals(before.top.value, row().getBoundsInRoot().top.value, 1f)
        assertEquals("told once", null, focus)
        rule.runOnIdle { gone = true }
        rule.waitForIdle()
        rule.runOnIdle { at = 5_000; high = 300; focus = mine; gone = false }
        rule.waitForIdle()
        row().assertIsDisplayed()
    }

    /** ⭐ With Material 3 style on, a tapped colour got the ring and its name, and the app kept the wallpaper's. */
    @Test
    fun theAccentColoursAreLockedWhileMaterial3TakesTheWallpapers() {
        val picked = mutableListOf<Prefs.Accent>()
        var material3 by androidx.compose.runtime.mutableStateOf(true)
        show { SettingsScreen(theme = Prefs.Theme.DARK, onTheme = {}, accent = Prefs.Accent.TEAL, onAccent = { picked += it }, material3 = material3) }
        val orange = rule.onNodeWithContentDescription(app.getString(R.string.accent_orange))
        rule.onNodeWithText(app.getString(R.string.accent_wallpaper)).assertExists()
        orange.performScrollTo().assertIsNotEnabled().performClick()
        assertEquals(emptyList<Prefs.Accent>(), picked)
        material3 = false
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.accent_teal)).assertExists()
        orange.assertIsEnabled().performClick()
        assertEquals(listOf(Prefs.Accent.ORANGE), picked)
    }

    /** ⭐ Two switches on, and no picture forming: the filter shows no unfinished frame, and only the guide said so. */
    @Test
    fun thePictureFormingIsLockedWhileTheContentFilterIsOn() {
        var filter by androidx.compose.runtime.mutableStateOf(true)
        val before = Prefs.ditLivePreview
        show {
            SettingsScreen(
                theme = Prefs.Theme.DARK, onTheme = {}, initialPage = 3, lowRam = Prefs.LowRam(sdxl = true, anima = true, animaSeqDit = false),
                contentFilter = filter, contentFilterRow = ToolRow("Filter", 1L shl 20, installed = true, onDisk = 1L shl 20),
            )
        }
        val note = app.getString(R.string.live_preview_filtered)
        rule.onNodeWithText(note).performScrollTo().performClick()
        assertEquals("the pick is kept", before, Prefs.ditLivePreview)
        filter = false
        rule.waitForIdle()
        rule.onNodeWithText(note).assertDoesNotExist()
    }

    /** ⭐ Most embeddings are some KB, and each read "installed · 0 MB". */
    @Test
    fun aSmallEmbeddingShowsItsSize() {
        show { SettingsScreen(theme = Prefs.Theme.DARK, onTheme = {}, initialPage = 1, embeddings = listOf(EmbeddingRow("easy.safetensors", 24L shl 10)), onImportEmbedding = {}) }
        rule.onNodeWithText(app.getString(R.string.installed_kb, 24L)).assertExists()
    }

    /** ⭐ A phone without a Hexagon was shown the floor's arch and VTCM as if they were its own. */
    @Test
    fun aPhoneThatIsNoSnapdragonShowsNoHexagonRows() {
        val pixel = com.abrah.nightmare.DeviceProbe.Caps(arch = 68, vtcmMb = 2, measured = false, soc = "Tensor G3", qualcomm = false)
        var caps by androidx.compose.runtime.mutableStateOf(pixel)
        assertEquals("the control: not a Snapdragon", false, pixel.qualcomm)
        val note = app.getString(R.string.device_measure_note)
        show { DeviceSheet(caps, onDismiss = {}) }
        rule.onNodeWithText("NPU v68", substring = true).assertDoesNotExist()
        rule.onNodeWithText(note).assertDoesNotExist()
        caps = com.abrah.nightmare.DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")
        rule.waitForIdle()
        rule.onNodeWithText("SM8750 · NPU v79 · 8 MB").assertExists()
        rule.onNodeWithText(note).assertDoesNotExist()
        caps = caps.copy(measured = false)
        rule.waitForIdle()
        rule.onNodeWithText(note).assertExists()
    }

    /** ⭐ The side menu's Model card spoke English in every language. */
    @Test
    @Config(qualifiers = "ru")
    fun theModelCardSpeaksTheAppsLanguage() {
        fun card(graphs: Int) = com.abrah.nightmare.shellLoadOf(
            com.abrah.nightmare.HarnessViewModel.CanvasLoad(1L, 2L, null, 0L, npuGraphs = graphs, graphNeedsCheckpoint = false), "x", app.resources,
        ).model
        assertEquals("чекпойнт не нужен", card(0))
        assertEquals("2 графа", card(2).substringAfter(" · "))
        assertEquals("5 графов", card(5).substringAfter(" · "))
    }

    /** ⭐ An emptied CivitAI key said "Key saved". */
    @Test
    fun anEmptiedKeyIsSaidToBeRemoved() {
        val vm = com.abrah.nightmare.HarnessViewModel(app)
        try {
            for ((key, said) in listOf("abc" to R.string.lb_key_saved, "" to R.string.lb_key_removed)) {
                org.robolectric.shadows.ShadowToast.reset()
                vm.chooseCivitaiKey(key)
                assertEquals(app.getString(said), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
            }
        } finally { vm.viewModelScope.cancel() }
    }

    @Test
    fun anAddressWithoutItsSchemeGetsOne() {
        try {
            for ((typed, kept) in listOf(
                " mirror.example.org " to "https://mirror.example.org/",
                "http://192.168.1.5:8080" to "http://192.168.1.5:8080/",
                "https://hf-mirror.com/" to Prefs.HF_MIRROR,
                // Pasted whole, behind the "https://" that stands in the field.
                "https://https://mirror.example.org" to "https://mirror.example.org/",
                "https://http://192.168.1.5:8080" to "http://192.168.1.5:8080/",
                "" to Prefs.HF_ORIGIN,
            )) {
                Prefs.setDownloadBase(app, typed)
                assertEquals(typed, kept, Prefs.downloadBase)
            }
        } finally { Prefs.setDownloadBase(app, "") }
    }
}
