package com.abrah.nightmare.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.abrah.nightmare.ErrorReport
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.R
import com.abrah.nightmare.canvas.FullscreenImage
import com.abrah.nightmare.canvas.TestBar
import com.abrah.nightmare.goldenPath
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ TG-099: whatever fails, wherever the person is, a log can be shared there. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class ShareEverywhereTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun s(id: Int, vararg with: Any) = rule.activity.getString(id, *with)
    private val picture = android.graphics.Bitmap.createBitmap(96, 128, android.graphics.Bitmap.Config.ARGB_8888)
        .apply { eraseColor(android.graphics.Color.rgb(40, 160, 90)) }.asImageBitmap()
    private var now by mutableStateOf<Failure?>(null)

    private fun show(content: @Composable () -> Unit) = rule.setContent {
        NightmareTheme(darkTheme = true) {
            CompositionLocalProvider(LocalErrorReport provides { "THE LOG for $it" }, LocalFailure provides FailureNow(now) { now = null }) { content() }
        }
    }

    /** The notice is there, its share opens the log of just that failure, its ✕ closes it. */
    private fun shares(golden: String) {
        val text = s(R.string.save_failed, "write failed: ENOSPC (No space left on device)")
        now = Failure("save", text)
        rule.onNodeWithText(text).assertIsDisplayed()
        captureScreenRoboImage(goldenPath(this, golden))
        rule.onNodeWithContentDescription(s(R.string.err_details)).performClick()
        rule.onNodeWithText("THE LOG for $text").assertIsDisplayed()
        rule.onNodeWithText(s(R.string.err_share)).assertIsDisplayed().performClick()
        rule.runOnIdle { now = null }
        rule.onNodeWithText(text).assertDoesNotExist()
    }

    private fun bar(golden: String) {
        show { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { TestBar(emptyList(), error = "an older one") } }
        rule.onNodeWithText("an older one").assertIsDisplayed()
        shares(golden)
        rule.onNodeWithText("an older one").assertIsDisplayed()
    }

    @Test fun overTheRunBar() = bar("failure-bar")

    @Test
    fun overTheRunBarNarrow() { RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi"); rule.activityRule.scenario.recreate(); bar("failure-bar-w320") }

    @Test fun onASheet() { show { PullDownSheet(onDismiss = {}) { Text("the sheet's body", Modifier.padding(16.dp), color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface) } }; shares("failure-sheet") }

    @Test
    fun onASheetNarrow() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi"); rule.activityRule.scenario.recreate()
        show { PullDownSheet(onDismiss = {}) { Text("the sheet's body", Modifier.padding(16.dp), color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface) } }; shares("failure-sheet-w320")
    }

    @Test fun inAViewer() { show { FullscreenImage(picture, onDismiss = {}, onSave = {}, hasSampler = false) }; shares("failure-viewer") }

    @Test
    fun inAViewerSideways() {
        RuntimeEnvironment.setQualifiers("w780dp-h360dp-land-xxhdpi"); rule.activityRule.scenario.recreate()
        show { FullscreenImage(picture, onDismiss = {}, onSave = {}, hasSampler = false) }; shares("failure-viewer-sideways")
    }

    /** ⭐ The window at the next start has Share too, and hands on the whole text. */
    @Test
    fun afterACrash() {
        val r = com.abrah.nightmare.CrashReport.Report(1L, "Android closed the app to free memory", "rendering", null)
        show { CrashNotice(r, onDismiss = {}, words = { "ALL OF IT" }) }
        rule.onNodeWithText(s(R.string.err_share)).assertIsDisplayed()
        captureScreenRoboImage(goldenPath(this, "crash-share"))
        rule.onNodeWithText(s(R.string.err_share)).performClick()
        val sent = java.io.File(rule.activity.cacheDir, "share").listFiles()!!.single()
        assertEquals("ALL OF IT", sent.readText().trim())
    }

    /** ⭐ The one function every place calls: the reason reaches the report, the newest is shown, and it goes when the same action works. */
    @Test
    fun theReasonIsKeptAndTheNewestIsShown() {
        val app = rule.activity.application as Application
        val vm = HarnessViewModel(app)
        try {
            vm.failed("save", "Could not save: full", java.io.IOException("the disk said no"))
            assertTrue(ErrorReport.last!!.trace, "the disk said no" in ErrorReport.last!!.trace)
            assertTrue("in what is shared", "the disk said no" in vm.errorReport(vm.failure!!.text))
            vm.failed("share", "Could not share")
            assertEquals("Could not share", vm.failure?.text)
            vm.worked("save")
            assertEquals("another action's success leaves it", "Could not share", vm.failure?.text)
            vm.worked("share")
            assertNull(vm.failure)
        } finally { vm.viewModelScope.cancel() }
    }
}
