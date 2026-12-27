package com.abrah.nightmare

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RunButton
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ TG-078: Finish now is there only while the engine offers it, and one tap asks once. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h640dp-xxhdpi")
class FinishNowTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private fun finish() = rule.onNodeWithText(app.getString(R.string.finish_now))
    private fun cancel() = rule.onNodeWithText(app.getString(R.string.cancel_run))

    @Before @After fun fresh() = FinishNow.reset()

    @Test
    fun oneTapAsksOnce() = runBlocking {
        var asked = 0
        FinishNow.frame(false)
        FinishNow.ask { asked++; true }
        assertEquals("not offered", 0, asked)
        FinishNow.frame(true)
        FinishNow.ask { asked++; true }
        FinishNow.frame(true)
        FinishNow.ask { asked++; true }
        assertEquals(1, asked)
        assertTrue("it stays in its place until the picture ends", FinishNow.shown)
        FinishNow.reset()
        assertFalse(FinishNow.shown)
    }

    @Test
    fun aRequestThatFailedIsOfferedAgain() = runBlocking {
        FinishNow.frame(true)
        FinishNow.ask { false }
        FinishNow.frame(true)
        assertTrue(FinishNow.enabled)
    }

    @Test
    fun theMarkIsReadBack() {
        assertEquals(5 to 8, FinishNow.read(mapOf("a" to "NPU", FinishNow.mark("a") to "5/8"), "a"))
        for (bad in listOf("8/8", "0/8", "x", "5/")) assertNull(bad, FinishNow.read(mapOf(FinishNow.mark("a") to bad), "a"))
        assertNull(FinishNow.read(mapOf("a" to "NPU"), "a"))
    }

    @Test
    fun theButtonStandsBesideCancelOnlyWhenOffered() {
        var cancelled = 0
        rule.setContent { NightmareTheme(darkTheme = true) { RunButton(true, {}, { cancelled++ }, Modifier.fillMaxWidth()) } }
        finish().assertDoesNotExist()
        cancel().assertExists()
        rule.runOnIdle { FinishNow.frame(true) }
        rule.waitForIdle()
        finish().assertIsEnabled()
        rule.onRoot().captureRoboImage(goldenPath(this, "run-bar-finish-now"))
        rule.runOnIdle { FinishNow.frame(false) }
        rule.waitForIdle()
        finish().assertIsNotEnabled()
        cancel().performClick()
        assertEquals(1, cancelled)
    }

    /** ⚠ Nothing is running: no button, whatever a picture left behind. */
    @Test
    fun itIsNeverBesideRun() {
        FinishNow.frame(true)
        rule.setContent { NightmareTheme(darkTheme = true) { RunButton(false, {}, {}, Modifier.fillMaxWidth()) } }
        finish().assertDoesNotExist()
    }
}
