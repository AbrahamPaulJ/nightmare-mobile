package com.abrah.nightmare

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.CanvasState
import kotlinx.coroutines.cancel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ The executor's pictures are trimmed to their budget between runs and under real memory pressure, but never what
 * the canvas draws: an Output's original and the look before the one shown included, which the looks row and Compare
 * read from the store alone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageTrimKeepsLooksTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun pic(c: Int) = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(c) }

    private fun look(id: String, auto: Boolean) =
        Look(id, 1000, 1000, mapOf(MediaOutputNode.AUTO_COLOR to "$auto"), if (auto) "auto" else "")

    /** ⚠ A budget of nothing: every picture the store holds is past it, so only the kept ones stay. */
    private fun noBudget(vm: HarnessViewModel) {
        HarnessViewModel::class.java.getDeclaredField("imageStoreBudget\$delegate").apply { isAccessible = true }
            .set(vm, lazyOf(0L))
    }

    /** The Output shows "now", with "orig" its original and "mid" the look before; "loose" is drawn by nothing. */
    private fun threeLooks(vm: HarnessViewModel) {
        val out = vm.canvas.workflow.graph.nodes.first { it.type == MediaOutputNode.name }.id
        for ((i, id) in listOf("orig", "mid", "now", "loose").withIndex()) vm.ops.images.put(pic(0xFF102030.toInt() + i), id = id)
        @Suppress("UNCHECKED_CAST")
        val canvas = HarnessViewModel::class.java.getDeclaredField("canvas\$delegate").apply { isAccessible = true }
            .get(vm) as androidx.compose.runtime.MutableState<CanvasState>
        canvas.value = canvas.value.copy(
            previews = canvas.value.previews + (out to ("now" to 1f)),
            rendered = canvas.value.rendered + (out to "now"),
        )
        @Suppress("UNCHECKED_CAST")
        val looks = PostLooks::class.java.getDeclaredField("looks\$delegate").apply { isAccessible = true }
            .get(vm.postLooks) as androidx.compose.runtime.MutableState<Map<String, Looks>>
        looks.value = mapOf(out to Looks(listOf(look("orig", false), look("mid", true), look("now", true)), at = 2))
    }

    private fun assertKept(vm: HarnessViewModel) {
        assertFalse("the control: the trim ran", "loose" in vm.ops.images)
        assertTrue("shown", "now" in vm.ops.images)
        assertTrue("the original", "orig" in vm.ops.images)
        assertTrue("the look before", "mid" in vm.ops.images)
    }

    @Test
    fun aTrimKeepsAnOutputsOriginalAndTheLookBefore() {
        val vm = HarnessViewModel(app)
        try {
            noBudget(vm)
            threeLooks(vm)
            vm.trimImagesForMemory()
            assertKept(vm)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    /**
     * ⚠ Leaving the screen (the photo picker, the share sheet) is not memory pressure: the store is trimmed only at
     * MODERATE or higher, RUNNING_LOW and RUNNING_CRITICAL.
     */
    @Test
    fun leavingTheScreenDoesNotTrimTheStore() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).get()
        val vm = androidx.lifecycle.ViewModelProvider(
            AppViewModels, androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.getInstance(app),
        )[HarnessViewModel::class.java]
        try {
            noBudget(vm)
            threeLooks(vm)
            for (level in listOf(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)) {
                activity.onTrimMemory(level)
                assertTrue("level $level", "loose" in vm.ops.images)
            }
            activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            assertKept(vm)
        } finally {
            AppViewModels.viewModelStore.clear()
        }
    }
}
