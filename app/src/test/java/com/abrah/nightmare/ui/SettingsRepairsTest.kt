package com.abrah.nightmare.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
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
