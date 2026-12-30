package com.abrah.nightmare

import android.net.Uri
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowToast

/** ⭐ An upscaler picked on Models is shown while it is copied, can be stopped, and says when it is there. */
@RunWith(RobolectricTestRunner::class)
class UpscalerImportSaidTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val go = CountDownLatch(1)

    @After
    fun stop() {
        go.countDown()
        vm.viewModelScope.cancel()
        ModelCatalog.root(app).deleteRecursively()
        UpscalerCatalog.scanCustom(app)
    }

    /** A pick whose bytes come once [go] is open. */
    private fun pick(): Uri {
        val uri = Uri.parse("content://picked-up/1")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) {
            object : InputStream() {
                private val bytes = ByteArray(64) { 7 }.inputStream()
                override fun read(): Int { go.await(10, TimeUnit.SECONDS); return bytes.read() }
                override fun read(b: ByteArray, off: Int, len: Int): Int { go.await(10, TimeUnit.SECONDS); return bytes.read(b, off, minOf(len, 16)) }
            }
        }
        return uri
    }

    private fun awaitEnd() {
        val until = System.currentTimeMillis() + 10_000
        while (vm.installing != null && System.currentTimeMillis() < until) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertNull("still importing", vm.importing)
        ShadowLooper.idleMainLooper(200, TimeUnit.MILLISECONDS)
        assertFalse("the next start would tell of a crash", File(app.filesDir, "in-flight.txt").exists())
    }

    @Test
    fun itIsShownAndSaid() {
        ShadowToast.reset()
        vm.importUpscaler(pick(), "my_upscaler.bin")
        assertEquals("my_upscaler.bin", vm.importing)
        go.countDown()
        awaitEnd()
        val spec = UpscalerCatalog.byId("my_upscaler")
        assertNotNull(spec)
        assertEquals(app.getString(R.string.model_downloaded_named, spec!!.label), ShadowToast.getTextOfLatestToast())
        assertNull(vm.modelError)
    }

    @Test
    fun aCancelLeavesNothing() {
        vm.importUpscaler(pick(), "my_upscaler.bin")
        vm.cancelModelInstall()
        go.countDown()
        awaitEnd()
        assertNull(UpscalerCatalog.byId("my_upscaler"))
        assertFalse(File(BackendProcess.modelsDir(app), "my_upscaler").exists())
        assertNull("a stop is no failure", vm.modelError)
    }
}
