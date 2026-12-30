package com.abrah.nightmare

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ui.ModelsScreen
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The "Importing" banner on Models has the Cancel a download's row has. */
@RunWith(RobolectricTestRunner::class)
class ImportCancelTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule val rule = createComposeRule()

    @Test
    fun theBannerStopsTheImport() {
        var cancelled = 0
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                ModelsScreen(
                    rows = emptyList(), busy = true, error = null, onInstall = {}, onCancel = { cancelled++ }, onDelete = {}, onSelect = {},
                    importing = "the_wrong_file", importProgress = ModelInstaller.Progress("importing", 1, 6),
                )
            }
        }
        rule.onNodeWithText(ApplicationProvider.getApplicationContext<android.app.Application>().getString(R.string.cancel)).performClick()
        assertEquals(1, cancelled)
    }
}
