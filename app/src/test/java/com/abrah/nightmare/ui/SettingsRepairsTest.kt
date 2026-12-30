package com.abrah.nightmare.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.R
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

    @Test
    fun anAddressWithoutItsSchemeGetsOne() {
        try {
            for ((typed, kept) in listOf(
                " mirror.example.org " to "https://mirror.example.org/",
                "http://192.168.1.5:8080" to "http://192.168.1.5:8080/",
                "https://hf-mirror.com/" to Prefs.HF_MIRROR,
                "" to Prefs.HF_ORIGIN,
            )) {
                Prefs.setDownloadBase(app, typed)
                assertEquals(typed, kept, Prefs.downloadBase)
            }
        } finally { Prefs.setDownloadBase(app, "") }
    }
}
