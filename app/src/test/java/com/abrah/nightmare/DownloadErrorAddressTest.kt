package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Security review, 2026-12-24: a failed download said its whole address ("HTTP 403 for ..."), and a CivitAI download's
 * address is signed in its query: whoever holds it can fetch that file until it expires, a day later. The message goes
 * into the app's log and the error report, which people post in public. It names the host and the path only.
 * ⚠ A bare [ServerSocket], as [ParallelFetchTest]: the unit-test classpath has no HTTP server.
 */
@RunWith(RobolectricTestRunner::class)
class DownloadErrorAddressTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var server: ServerSocket

    @Before
    fun up() {
        server = ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress())
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                Thread { runCatching { refuse(s) } }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    @After
    fun down() {
        server.close()
    }

    /** Every request is refused, as storage refuses a signed address that has expired. */
    private fun refuse(s: java.net.Socket) {
        s.use {
            val reader = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            while (true) {
                val line = reader.readLine() ?: return
                if (line.isEmpty()) break
            }
            val out = s.getOutputStream()
            out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            out.flush()
        }
    }

    @Test
    fun aRefusedDownloadNamesItsAddressWithoutTheSignature() {
        val file = "http://127.0.0.1:${server.localPort}/model/12345/detail.safetensors"
        val dest = File(ctx.cacheDir, "signed-${System.nanoTime()}.bin")
        try {
            ModelInstaller.fetch("$file?X-Amz-Expires=86400&X-Amz-Signature=0123abcd", dest, 1_000L, "downloading", {})
            fail("a 403 is a failure")
        } catch (e: IOException) {
            assertEquals("HTTP 403 for $file", e.message)
        }
    }

    @Test
    fun anAddressIsShownWithoutItsQuery() {
        assertEquals(
            "https://example.com/model/a.safetensors",
            ModelInstaller.shown("https://example.com/model/a.safetensors?X-Amz-Signature=0123abcd&X-Amz-Expires=86400"),
        )
        assertEquals("https://example.com/a.bin", ModelInstaller.shown("https://example.com/a.bin#part"))
        // ⚠ An address with neither is said whole: the host and the path are what a reader needs.
        assertEquals(
            "https://huggingface.co/a/b/resolve/main/c.gguf",
            ModelInstaller.shown("https://huggingface.co/a/b/resolve/main/c.gguf"),
        )
    }
}
