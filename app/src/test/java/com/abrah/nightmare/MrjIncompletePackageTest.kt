package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ Review round 3: a Mr.J zip without one of the model's files was announced as installed, and Use on it failed. It says
 * what is missing, as an import from a file does. ⚠ A bare [ServerSocket], as [ParallelFetchTest].
 */
@RunWith(RobolectricTestRunner::class)
class MrjIncompletePackageTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private lateinit var server: ServerSocket
    @Volatile private var zip = ByteArray(0)

    @Before
    fun up() {
        ModelCatalog.root(app).deleteRecursively()
        CustomModels.scan(app)
        server = ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress())
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                runCatching { serve(s) }
            }
        }.apply { isDaemon = true }.start()
        Prefs.setDownloadBase(app, "http://127.0.0.1:${server.localPort}/")
    }

    /** ⚠ The whole zip to every request, ranges ignored: a streamed and a saved download both take it. */
    private fun serve(s: java.net.Socket) = s.use {
        val reader = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        while (true) if (reader.readLine().isNullOrEmpty()) break
        val out = s.getOutputStream()
        out.write("HTTP/1.1 200 OK\r\nContent-Length: ${zip.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(zip)
        out.flush()
    }

    @After
    fun down() {
        Prefs.setDownloadBase(app, Prefs.HF_ORIGIN)
        server.close()
        vm.viewModelScope.cancel()
        ModelCatalog.root(app).deleteRecursively()
        ModelCatalog.downloads(app).deleteRecursively()
        CustomModels.scan(app)
    }

    /** Downloads a package holding [files] and returns its entry once the install has ended. */
    private fun install(files: List<String>): MrjCatalog.Entry {
        zip = ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { z -> for (f in files) { z.putNextEntry(ZipEntry(f)); z.write("x".toByteArray()); z.closeEntry() } }
        }.toByteArray()
        val e = MrjCatalog.Entry(
            repo = "x/y", file = "m.zip", bytes = zip.size.toLong(), kind = MrjCatalog.Kind.SD15, family = null,
            id = "mrj_pack", label = "Pack", mature = false,
        )
        vm.mrjEntries = listOf(e)
        vm.installMrj(e)
        val until = System.currentTimeMillis() + 20_000
        while (vm.installing != null && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertNull("the install ended", vm.installing)
        return e
    }

    @Test
    fun aPackageWithoutAFileSaysWhatIsMissing() {
        install(ModelCatalog.SD15_REQUIRED - "vae_decoder.bin")
        val said = vm.modelError.orEmpty()
        assertTrue(said, "vae_decoder.bin" in said)
        assertFalse(vm.mrjRows.single().installed)
        assertTrue(vm.mrjRows.single().partial)
    }

    @Test
    fun aWholePackageIsInstalled() {
        install(ModelCatalog.SD15_REQUIRED)
        assertNull(vm.modelError)
        assertEquals(true, vm.mrjRows.single().installed)
    }
}
