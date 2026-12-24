package com.abrah.nightmare

import android.net.Uri
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ Security review, 2026-12-24: pictures shared into the app are copied before anything is asked, by any app in
 * front, into a folder nothing cleans and no screen shows. A picture over the cap left the part already written
 * (128 MB a picture, eight a share), and a share that was cancelled, or followed by another one, left its copies for
 * good. A copy stays only while its question is open or once a flow has taken it ([copyShared],
 * [HarnessViewModel.SendChoices.discard]).
 */
@RunWith(RobolectricTestRunner::class)
class SharedPictureCopiesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val sent = File(app.filesDir, "sent")
    private var made: HarnessViewModel? = null

    private fun vm(): HarnessViewModel = made ?: HarnessViewModel(app).also { made = it }

    @After
    fun stop() {
        made?.viewModelScope?.cancel()
    }

    /** One red pixel, a real PNG: the share's own check reads the picture's size from the file. */
    private val png = java.util.Base64.getDecoder()
        .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR42mP4z8AAAAMBAQD3A0FDAAAAAElFTkSuQmCC")

    /** A picture another app shares: an address whose stream is the PNG. */
    private fun shared(name: String): Uri {
        val uri = Uri.parse("content://another.app/$name")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(png) }
        return uri
    }

    private fun await(what: String, done: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!done() && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue(what, done())
    }

    private fun copies(): List<String> = sent.list().orEmpty().sorted()

    @Test
    fun aPictureOverTheCapLeavesNothing() {
        val to = File(tmp.root, "shared.img")
        assertFalse(copyShared(ByteArrayInputStream(ByteArray(1001)), to, 1000))
        assertFalse(to.exists())
    }

    @Test
    fun aPictureAtTheCapIsCopiedWhole() {
        val to = File(tmp.root, "shared.img")
        val bytes = ByteArray(1000) { it.toByte() }
        assertTrue(copyShared(ByteArrayInputStream(bytes), to, 1000))
        assertArrayEquals(bytes, to.readBytes())
    }

    @Test
    fun aReadThatFailsLeavesNothing() {
        val to = File(tmp.root, "shared.img")
        // The other app's stream gives 100 bytes, then breaks.
        val breaking = object : InputStream() {
            private var calls = 0
            override fun read(): Int = throw IOException("not read a byte at a time")
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                if (calls++ == 0) 100 else throw IOException("the other app went away")
        }
        assertFalse(copyShared(breaking, to, 1000))
        assertFalse(to.exists())
    }

    @Test
    fun aCancelledShareLeavesNoCopy() {
        val vm = vm()
        vm.receiveShared(listOf(shared("one.png"), shared("two.png")))
        await("the Send to question") { vm.pendingSend != null }
        // The control: the copies are there while the question is open.
        assertEquals(2, copies().size)

        vm.cancelSend()

        assertNull(vm.pendingSend)
        assertEquals(emptyList<String>(), copies())
    }

    @Test
    fun aShareOverAnotherLeavesOnlyItsOwnCopies() {
        val vm = vm()
        vm.receiveShared(listOf(shared("one.png"), shared("two.png")))
        await("the first share's question") { vm.pendingSend != null }
        val first = vm.pendingSend!!.all

        vm.receiveShared(listOf(shared("three.png")))
        await("the second share's question") { vm.pendingSend?.all?.let { it != first } == true }

        assertEquals(vm.pendingSend!!.all.map { File(it).name }, copies())
        assertEquals(1, copies().size)
    }
}
