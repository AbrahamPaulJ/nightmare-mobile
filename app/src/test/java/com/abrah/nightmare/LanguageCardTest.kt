package com.abrah.nightmare

import android.app.Application
import android.app.LocaleManager
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.SettingsScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ The language card in Settings: a tap picks through [AppLanguage], and the dot stands on what the app keeps. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class LanguageCardTest {

    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun show() = rule.setContent {
        NightmareTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize()) { SettingsScreen(theme = Prefs.Theme.SYSTEM, onTheme = {}) }
        }
    }

    /** ⚠ Unmerged: the row is one button to a screen reader, and its dot and its name are two nodes inside it. */
    private fun assertTheDotIsOn(name: String) {
        rule.onNode(isSelected() and hasAnySibling(hasText(name)), useUnmergedTree = true).assertExists()
    }

    @After
    fun backToThePhonesLanguage() = AppLanguage.choose(app, "")

    @Test
    fun aTapPicksTheLanguage() {
        show()
        assertTheDotIsOn(app.getString(R.string.language_system))
        rule.onNodeWithText("한국어").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("ko", AppLanguage.tag)
        assertEquals("ko", app.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags())
        assertTheDotIsOn("한국어")
    }

    /** ⭐ The app's own pick, also on a phone whose App languages page was never told. */
    @Test
    fun theDotStandsOnWhatTheAppKeeps() {
        AppLanguage.choose(app, "ko", tellPhone = false)
        show()
        assertTheDotIsOn("한국어")
    }
}
