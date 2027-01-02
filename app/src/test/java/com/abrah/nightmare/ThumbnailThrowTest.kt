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

    private fun until(what: String, ok: () -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (ok()) return
            Thread.sleep(10)
        }
        throw AssertionError("never: $what")
    }

    /** ⭐ A picture on screen is asked for when it is drawn, and nothing draws it again: the one ask must bring it. */
    @Test
    fun oneAskIsEnoughWhenADecodeThrewOnce() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        vm.thumbnailOf = {
            if (calls.incrementAndGet() == 1) throw java.io.IOException("no free file handle")
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        }
        assertNull(vm.thumbnailFor("r1"))
        until("decoded again") { calls.get() == 2 }
        until("shown") { vm.thumbnailFor("r1") != null }
        org.junit.Assert.assertEquals("asked for once, decoded twice", 2, calls.get())
        org.junit.Assert.assertFalse(vm.resultUnreadable("r1"))
    }

    /** ⭐ The same when the decoder gave no picture and threw nothing, as it does with memory short. */
    @Test
    fun oneAskIsEnoughWhenADecodeGaveNothingOnce() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        vm.thumbnailOf = { if (calls.incrementAndGet() == 1) null else Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) }
        assertNull(vm.thumbnailFor("r1"))
        until("decoded again") { calls.get() == 2 }
        until("shown") { vm.thumbnailFor("r1") != null }
        org.junit.Assert.assertEquals(2, calls.get())
        org.junit.Assert.assertFalse(vm.resultUnreadable("r1"))
    }

    /** ⭐ …and one that throws both times says so, in place of an empty square. */
    @Test
    fun aDecodeThatThrowsTwiceIsUnreadable() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        vm.thumbnailOf = { calls.incrementAndGet(); throw java.io.IOException("no free file handle") }
        assertNull(vm.thumbnailFor("r1"))
        until("said") { vm.resultUnreadable("r1") }
        org.junit.Assert.assertEquals(2, calls.get())
    }

    /** ⭐ …until it decodes: the mark went on inviting a person to delete a good picture each time the small ones were dropped. */
    @Test
    fun theMarkGoesWithTheFirstDecodeThatWorks() {
        vm.thumbnailOf = { throw java.io.IOException("no free file handle") }
        assertNull(vm.thumbnailFor("r1"))
        until("said") { vm.resultUnreadable("r1") }
        vm.thumbnailOf = { Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) }
        until("shown") { vm.thumbnailFor("r1") != null }
        org.junit.Assert.assertFalse(vm.resultUnreadable("r1"))
    }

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
