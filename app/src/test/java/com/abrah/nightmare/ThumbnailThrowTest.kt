package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Audit V2-13: a result deleted under its thumbnail's decode (a throw) is asked for again, and closes nothing. */
@RunWith(RobolectricTestRunner::class)
class ThumbnailThrowTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    @Test
    fun aDecodeThatThrowsIsTriedAgainAtTheNextAsk() {
        var calls = 0
        vm.thumbnailOf = { calls++; throw java.io.FileNotFoundException("deleted under the decode") }
        assertNull(vm.thumbnailFor("r1"))
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (calls > 0) return@repeat
            Thread.sleep(10)
        }
        Thread.sleep(50); shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)

        vm.thumbnailOf = { Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) }
        var got = vm.thumbnailFor("r1")
        repeat(200) {
            if (got != null) return@repeat
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
            got = vm.thumbnailFor("r1")
        }
        assertNotNull("the second ask decodes it", got)
    }
}
