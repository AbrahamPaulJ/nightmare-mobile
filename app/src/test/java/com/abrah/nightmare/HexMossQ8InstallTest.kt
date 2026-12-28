package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ GitHub #217: Download on the Q8_0 entry, through the app's own [ModelInstaller.install], from a local server and beside an
 * installed MOSS-Image SFT (sparse files of the right sizes). Only the picture model may be fetched; the rest is SFT's.
 */
@RunWith(RobolectricTestRunner::class)
class HexMossQ8InstallTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val q4 get() = ModelCatalog.byId(HexAnima.MOSS_ID)!!
    private val body = ByteArray(300_007) { (it * 31 + it / 7).toByte() }
    private val asked = CopyOnWriteArrayList<String>()
    private lateinit var server: ServerSocket

    /** The catalogue's entry with its picture model small and on the local server; every other file as shipped. */
    private val q8: ModelSpec
        get() = ModelCatalog.byId(HexAnima.MOSS_Q8_ID)!!.let { s ->
            val dit = s.files.first().copy(
                url = "http://127.0.0.1:${server.localPort}/q8.gguf", bytes = body.size.toLong(), fallbackUrl = null,
                sha256 = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) },
            )
            s.copy(files = listOf(dit) + s.files.drop(1))
        }

    @Before
    fun up() {
        ModelCatalog.root(ctx).deleteRecursively()
        Prefs.v69Npu = true
        DeviceProbe.measuredForTest(DeviceProbe.Caps(69, 8, true, "SM8450", ramBytes = 11L shl 30))
        server = ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress())
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                s.use {
                    val r = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    asked += r.readLine().orEmpty()
                    while (!r.readLine().isNullOrEmpty()) Unit
                    it.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(body)
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true }.start()
        // The engine and the QNN runtime are other downloads, with tests of their own: here they are on the phone.
        for (n in DeviceProbe.runtimeLibs(QnnPack.FILES.keys.toList())) QnnPack.FILES[n]?.let { sparse(BackendProcess.runtimeDir(ctx), n, it.first) }
        sparse(DitEngine.dir(ctx), DitEngine.FILE, DitEngine.FILE_BYTES)
        File(DitEngine.dir(ctx), ".dit-engine").writeText(DitEngine.URL)
        q8.ownDir(ctx).let { d -> org.robolectric.shadows.ShadowStatFs.registerStats(d, 1_000_000, 500_000, 500_000) }
        for (f in q4.active) sparse(q4.ownDir(ctx), f.name, f.bytes)
    }

    @After
    fun down() {
        server.close()
        ModelCatalog.root(ctx).deleteRecursively()
        BackendProcess.runtimeDir(ctx).deleteRecursively()
        DeviceProbe.measuredForTest(null)
        org.robolectric.shadows.ShadowStatFs.reset()
    }

    private fun sparse(dir: File, name: String, bytes: Long) {
        dir.mkdirs()
        val f = File(dir, name).apply { delete() }
        java.nio.file.Files.newByteChannel(
            f.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE,
            java.nio.file.StandardOpenOption.SPARSE,
        ).use { it.position(bytes - 1).write(java.nio.ByteBuffer.wrap(byteArrayOf(0))) }
    }

    private fun install(s: ModelSpec) = ModelInstaller.install(ctx, s, s.buildFor(DeviceProbe.caps())!!, onProgress = {})

    @Test
    fun onlyThePictureModelIsFetchedAndTheRestIsBorrowed() {
        assertTrue("the test's own SFT is whole: ${q4.missing(ctx)}", q4.installed(ctx))
        val s = q8
        install(s)
        assertEquals("one request, for the one file", 1, asked.size)
        assertTrue(asked.single(), "/q8.gguf" in asked.single())
        assertEquals(listOf("dit.gguf"), s.ownDir(ctx).list()!!.toList())
        assertTrue(File(s.ownDir(ctx), "dit.gguf").readBytes().contentEquals(body))
        assertTrue(s.installed(ctx))
        for (f in s.files.drop(1)) assertEquals(File(q4.ownDir(ctx), f.name), s.lenderOf(s.ownDir(ctx), f))
        assertEquals("SFT keeps its files", q4.files.map { it.name }.toSet(), q4.ownDir(ctx).list()!!.toSet())
    }

    /** ⚠ Fails when `install` stops asking [ModelInstaller.checked], which HexMossQ8Test calls by itself. */
    @Test
    fun aFileThatIsNotOursIsNotInstalled() {
        val s = q8.let { it.copy(files = listOf(it.files.first().copy(sha256 = "0".repeat(64))) + it.files.drop(1)) }
        val e = assertThrows(IOException::class.java) { install(s) }
        assertTrue(e.message, "damaged" in e.message!!)
        assertFalse(File(s.ownDir(ctx), "dit.gguf").exists())
        assertFalse(s.installed(ctx))
    }

    /** ⚠ Its partial is `dit.gguf.unchecked.part`: a stop at 5 GB asked for all 5.7 GB of free space again. */
    @Test
    fun aStoppedDownloadIsNotAskedForTwice() {
        val f = q8.files.first()
        val out = File(q8.ownDir(ctx).apply { mkdirs() }, f.name)
        assertEquals(f.bytes, ModelInstaller.toFetch(f, out))
        File(ModelInstaller.unchecked(out).path + ".part").writeBytes(body.copyOf(100_000))
        assertEquals(f.bytes - 100_000, ModelInstaller.toFetch(f, out))
        assertEquals("a file with no check never lands there", f.bytes, ModelInstaller.toFetch(f.copy(sha256 = null), out))
    }
}
