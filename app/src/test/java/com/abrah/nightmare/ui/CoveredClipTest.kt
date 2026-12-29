package com.abrah.nightmare.ui

import android.graphics.SurfaceTexture
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.FastIdle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource
import java.io.File

/** ⭐ A clip on the canvas rests under a sheet: its player is not Compose's, so `CoveredCanvasTest` cannot see it. */
@RunWith(RobolectricTestRunner::class)
class CoveredClipTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun clip(name: String) = File(app.cacheDir, name).apply { writeText("x") }.path.also {
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(it), ShadowMediaPlayer.MediaInfo(5_000, 0))
    }

    private fun view(path: String) = LoopingClipView(app, { _, _ -> }, {}).apply {
        setSurfaceTexture(SurfaceTexture(1))
        play(path)
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun itRestsUnderASheetAndGoesOnAfterIt() {
        val v = view(clip("a.mp4"))
        try {
            assertTrue("plays", v.isPlaying)
            v.setCovered(true); assertFalse("under a sheet", v.isPlaying)
            v.setBackgrounded(true); v.setBackgrounded(false)
            assertFalse("back in the app, the sheet still up", v.isPlaying)
            v.setCovered(false); assertTrue("the sheet is gone", v.isPlaying)
        } finally { v.release() }
    }

    /** ⚠ The Results clip in the sheet plays meanwhile, and closing it must not wake the one below too early or never. */
    @Test
    fun aClipInTheSheetPlaysAndTheOneBelowComesBack() {
        val below = view(clip("a.mp4"))
        below.setCovered(true)
        val inSheet = view(clip("b.mp4"))
        try {
            assertTrue("in the sheet", inSheet.isPlaying)
            inSheet.release()
            assertFalse("the sheet is still up", below.isPlaying)
            below.setCovered(false)
            assertTrue("the sheet is gone", below.isPlaying)
        } finally { inSheet.release(); below.release() }
    }

    @Test
    fun aClipOnTheCanvasHearsOfTheSheet() {
        var covered by mutableStateOf(false)
        val handle = ClipHandle()
        val path = clip("c.mp4")
        rule.setContent { CompositionLocalProvider(LocalCovered provides covered) { ClipPlayer(path, Modifier.size(100.dp), handle) } }
        rule.waitForIdle()
        val v = handle.view!!
        rule.runOnUiThread { v.release(); v.setSurfaceTexture(SurfaceTexture(1)); v.play(clip("d.mp4")) }
        ShadowLooper.idleMainLooper()
        assertTrue("plays", v.isPlaying)
        covered = true; rule.waitForIdle()
        assertFalse("under a sheet", v.isPlaying)
        covered = false; rule.waitForIdle()
        assertTrue("the sheet is gone", v.isPlaying)
    }
}
