package com.abrah.nightmare

import android.os.Looper
import androidx.compose.runtime.withFrameNanos
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ A golden still gets its second frame after a looper reset dropped Compose's message ([ComposeMain]). */
@RunWith(RobolectricTestRunner::class)
class ComposeMainTest {
    private fun drawn(): Boolean {
        var frame = false
        val scope = CoroutineScope(ComposeMain.context + Job())
        scope.launch { withFrameNanos { frame = true } }
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32)) }
        scope.cancel()
        return frame
    }

    @Test
    fun aFrameComesAfterTheMessageWasDropped() {
        // ⚠ The class before this one in the JVM may have left it dead for real (CI run 51565418751): repaired as a golden does.
        goldenPath(this, "none")
        assertTrue("a healthy dispatcher", drawn())
        ComposeMain.whileDead {
            assertFalse("the control: nothing is drawn any more", drawn())
            goldenPath(this, "none")
            assertTrue("posted again", drawn())
        }
        assertTrue("and healthy after", drawn())
    }
}
