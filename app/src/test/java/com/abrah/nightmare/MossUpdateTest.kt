package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ MOSS-Image SFT's newer weights through the real installer on a local server, as [H3UpdateTest]: a stopped, damaged or waiting update leaves the older file at work. */
@RunWith(RobolectricTestRunner::class)
class MossUpdateTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val body = ByteArray(300_007) { (it * 31 + it / 7).toByte() }
    private val asked = CopyOnWriteArrayList<String>()
    private lateinit var server: ServerSocket
    private val four get() = ModelCatalog.byId(MossModes.FOUR)!!
    private val old get() = four.builds[1].files
    private val dit get() = File(four.ownDir(ctx), "dit.gguf")

    /** The catalogue's entry with its newer DiT small and on the local server. ⚠ Smaller than the older one, as the real one is. */
    private fun small(sha: String = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }): ModelSpec {
        val f = four.files.map {
            if (it.name != "dit.gguf") it
            else it.copy(url = "http://127.0.0.1:${server.localPort}/new.gguf", bytes = body.size.toLong(), sha256 = sha)
        }
        return four.copy(files = f, builds = listOf(four.builds[0].copy(files = f), four.builds[1]))
    }

    @Before
    fun up() {
        ModelCatalog.root(ctx).deleteRecursively()
        DeviceProbe.measuredForTest(DeviceProbe.Caps(79, 8, true, "SM8750", ramBytes = 12L shl 30))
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
        for (n in DeviceProbe.runtimeLibs(QnnPack.FILES.keys.toList())) QnnPack.FILES[n]?.let { sparse(BackendProcess.runtimeDir(ctx), n, it.first) }
        sparse(DitEngine.dir(ctx), DitEngine.FILE, DitEngine.FILE_BYTES)
        File(DitEngine.dir(ctx), ".dit-engine").writeText(DitEngine.URL)
        for (f in old) sparse(four.ownDir(ctx), f.name, f.bytes)
        room(500_000)
    }

    @After
    fun down() {
        server.close()
        RunLock.release("canvas")
        ModelCatalog.root(ctx).deleteRecursively()
        BackendProcess.runtimeDir(ctx).deleteRecursively()
        DeviceProbe.measuredForTest(null)
        org.robolectric.shadows.ShadowStatFs.reset()
    }

    private fun room(blocks: Int) = org.robolectric.shadows.ShadowStatFs.registerStats(four.ownDir(ctx), 1_000_000, blocks, blocks)

    private fun sparse(dir: File, name: String, bytes: Long) {
        dir.mkdirs()
        val f = File(dir, name).apply { delete() }
        java.nio.file.Files.newByteChannel(
            f.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE,
            java.nio.file.StandardOpenOption.SPARSE,
        ).use { it.position(bytes - 1).write(java.nio.ByteBuffer.wrap(byteArrayOf(0))) }
    }

    private fun install(s: ModelSpec, update: Boolean = true, onProgress: (ModelInstaller.Progress) -> Unit = {}) =
        ModelInstaller.install(ctx, s, s.buildFor(DeviceProbe.caps())!!, onProgress, update = update)

    @Test
    fun updateFetchesTheOneFileAndAnInstallDoesNot() {
        val s = small()
        install(s, update = false)
        assertEquals("never without the person's tap", emptyList<String>(), asked.toList())
        assertEquals(old.first { it.name == "dit.gguf" }.bytes, dit.length())
        // What a stopped download of the older file left: another file's bytes.
        val stale = File(dit.path + ".part").apply { writeBytes(ByteArray(1000)) }
        val last = CopyOnWriteArrayList<ModelInstaller.Progress>()
        install(s) { last += it }
        assertEquals(1, asked.size)
        assertTrue(dit.readBytes().contentEquals(body))
        assertEquals("the bar counts the one file", setOf(body.size.toLong()), last.map { it.total }.toSet())
        assertFalse(stale.exists())
        assertEquals(old.map { it.name }.toSet(), four.ownDir(ctx).list()!!.toSet())
        assertEquals(0L, s.updateBytes(ctx))
    }

    @Test
    fun aDamagedDownloadLeavesTheOldFile() {
        assertThrows(IOException::class.java) { install(small(sha = "0".repeat(64))) }
        assertEquals(old.first { it.name == "dit.gguf" }.bytes, dit.length())
        assertTrue(four.installed(ctx))
    }

    /** ⚠ The older file is the larger one: counted as a part of the newer, the update asked for no room at all. */
    @Test
    fun theRoomForTheWholeFileIsAskedFor() {
        room(2)
        val e = assertThrows(IOException::class.java) { install(small()) }
        assertTrue(e.message, e.message!!.startsWith("not enough free space"))
        assertEquals(emptyList<String>(), asked.toList())
    }

    /** ⭐ 1.6.491 on the S25: an update stopped at 0.52 of 3.03 GB, and the whole older file was refused until the app was killed. */
    @Test
    fun aRunGoesOnWithTheOldFileWhileTheNewOneDownloads() {
        val whole = four.bytesOnDisk(ctx)
        // The newer file on its way, as a parallel download reserves it.
        File(dit.path + ".unchecked.mt").writeBytes(ByteArray(9_000))
        File(dit.path + ".unchecked.mt.ranges").writeText("1 2 3 4")
        val vm = HarnessViewModel(ctx.applicationContext as android.app.Application)
        try {
            fun runs(downloading: String, used: String) = vm.runsBesideDownload(downloading) { listOf(used) }
            assertTrue(runs(MossModes.FOUR, MossModes.FOUR))
            assertEquals("the size on the card, and what a launch loads", whole, four.bytesOnDisk(ctx))
            assertFalse("Full has no file to go on with", runs(MossModes.FULL, MossModes.FULL))
            assertFalse("a mode that was never whole is no update", runs(MossModes.SIX, MossModes.SIX))
            File(four.ownDir(ctx), "vae.safetensors").delete()
            assertFalse("a part is missing: it is a repair", runs(MossModes.FOUR, MossModes.FOUR))
        } finally { vm.viewModelScope.cancel() }
    }

    /** ⭐ The seconds of the swap itself: a Run then is told of the download, not of a render nobody started. */
    @Test
    fun aRunDuringTheSwapIsToldOfTheDownload() {
        val vm = HarnessViewModel(ctx.applicationContext as android.app.Application)
        assertTrue(RunLock.tryAcquire(ModelInstaller.UPDATE))
        try {
            assertEquals(ctx.getString(R.string.run_download_other), vm.run("canvas") {})
        } finally { RunLock.release(ModelInstaller.UPDATE); vm.viewModelScope.cancel() }
    }

    /** ⚠ The engine reads its weights off that name while a clip runs, and the clip's schedule is the old file's. */
    @Test
    fun theFileIsNotSwappedUnderARender() {
        assertTrue(RunLock.tryAcquire("canvas"))
        val s = small()
        val waited = CopyOnWriteArrayList<Long>()
        install(s) { p ->
            if (p.phase == "waiting for the render to end") {
                waited += dit.length()
                if (waited.size == 2) RunLock.release("canvas")
            }
        }
        assertEquals("the old file, both times", List(2) { old.first { it.name == "dit.gguf" }.bytes }, waited.toList())
        assertEquals(body.size.toLong(), dit.length())
        assertNull(RunLock.heldBy)
    }
}
