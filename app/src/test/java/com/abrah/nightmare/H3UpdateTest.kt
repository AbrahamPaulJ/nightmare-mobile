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
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ MiniMax H3's newer DiT over an installed FastH3 ([ModelSpec.updateBytes]): offered and never forced, one file fetched, the old one
 * working until the new one is whole, and never swapped under a render. The real installer on a local server.
 */
@RunWith(RobolectricTestRunner::class)
class H3UpdateTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val body = ByteArray(300_007) { (it * 31 + it / 7).toByte() }
    private val asked = CopyOnWriteArrayList<String>()
    private lateinit var server: ServerSocket
    private val h3 get() = ModelCatalog.MINIMAX_H3
    private val old get() = h3.builds[1].files
    private val dit get() = File(h3.ownDir(ctx), "dit.gguf")

    /** The catalogue's entry with its newer DiT small and on the local server. ⚠ Smaller than the older one, as the real one is. */
    private fun small(sha: String = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }): ModelSpec {
        val f = h3.files.map {
            if (it.name != "dit.gguf") it
            else it.copy(url = "http://127.0.0.1:${server.localPort}/new.gguf", bytes = body.size.toLong(), sha256 = sha)
        }
        return h3.copy(files = f, builds = listOf(h3.builds[0].copy(files = f), h3.builds[1]))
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
        for (f in old) sparse(h3.ownDir(ctx), f.name, f.bytes)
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

    private fun room(blocks: Int) = org.robolectric.shadows.ShadowStatFs.registerStats(h3.ownDir(ctx), 1_000_000, blocks, blocks)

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
    fun anInstalledFastH3GoesOnWorkingAndIsOfferedTheNewerFile() {
        assertTrue("no Repair: ${h3.missing(ctx)}", h3.installed(ctx))
        assertEquals("the size its button names", ModelCatalog.H3_TURBO_DIT_BYTES, h3.updateBytes(ctx))
        assertNull(ModelCatalog.videoShift(h3, h3.dir(ctx)))
        assertFalse("FastH3 has not run with fused blocks", ModelCatalog.isH3Turbo(h3, h3.dir(ctx)))
        sparse(h3.ownDir(ctx), "dit.gguf", ModelCatalog.H3_TURBO_DIT_BYTES)
        assertTrue(h3.installed(ctx))
        assertEquals("nothing newer", 0L, h3.updateBytes(ctx))
        assertEquals(6.0, ModelCatalog.videoShift(h3, h3.dir(ctx))!!, 0.0)
        assertTrue(ModelCatalog.isH3Turbo(h3, h3.dir(ctx)))
        for (m in ModelCatalog.all + ModelCatalog.video) if (m.id != h3.id) assertFalse(m.id, ModelCatalog.isH3Turbo(m, h3.dir(ctx)))
        assertFalse(ModelCatalog.isH3Turbo(null, h3.dir(ctx)))
        dit.delete()
        assertFalse(h3.installed(ctx))
        assertEquals("a download, not an update", 0L, h3.updateBytes(ctx))
    }

    /** ⚠ Its two LoRAs are of one size and want two shifts: the wrong pair is a wrong picture and no error. */
    @Test
    fun h3ReferenceGoesOnWithItsOldLoraAndEachHasItsOwnShift() {
        val ref = ModelCatalog.MINIMAX_H3_REF
        val own = ref.ownDir(ctx)
        val new = ref.files.first { it.name == ModelCatalog.H3_REF_LORA }
        for (f in ref.builds.last().files) sparse(own, f.name, f.bytes)
        assertTrue("no Repair: ${ref.missing(ctx)}", ref.installed(ctx))
        assertEquals(ModelCatalog.H3_REF_LORA_OLD, ref.ownLoraFile(own)?.name)
        assertNull("v0.1 keeps the engine's", ModelCatalog.videoShift(ref, own))
        assertEquals("the one file", new.bytes, ref.updateBytes(ctx))
        sparse(own, new.name, new.bytes / 2)
        assertEquals("half a download changes nothing", ModelCatalog.H3_REF_LORA_OLD, ref.ownLoraFile(own)?.name)
        assertNull(ModelCatalog.videoShift(ref, own))
        assertFalse(ModelCatalog.reclaimOldH3RefLora(own, ref.missingPreferred(ctx).isEmpty()))
        sparse(own, new.name, new.bytes)
        assertEquals(new.name, ref.ownLoraFile(own)?.name)
        assertEquals(6.0, ModelCatalog.videoShift(ref, own)!!, 0.0)
        assertEquals("nothing newer", 0L, ref.updateBytes(ctx))
        assertTrue(ModelCatalog.reclaimOldH3RefLora(own, ref.missingPreferred(ctx).isEmpty()))
        assertTrue("still whole: ${ref.missing(ctx)}", ref.installed(ctx))
        assertFalse(File(own, ModelCatalog.H3_REF_LORA_OLD).exists())
    }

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
        assertEquals(old.map { it.name }.toSet(), h3.ownDir(ctx).list()!!.toSet())
        assertEquals(0L, s.updateBytes(ctx))
    }

    @Test
    fun aDamagedDownloadLeavesTheOldFile() {
        assertThrows(IOException::class.java) { install(small(sha = "0".repeat(64))) }
        assertEquals(old.first { it.name == "dit.gguf" }.bytes, dit.length())
        assertTrue(h3.installed(ctx))
    }

    /** ⚠ The older file is the larger one: counted as a part of the newer, the update asked for no room at all. */
    @Test
    fun theRoomForTheWholeFileIsAskedFor() {
        room(2)
        val e = assertThrows(IOException::class.java) { install(small()) }
        assertTrue(e.message, e.message!!.startsWith("not enough free space"))
        assertEquals(emptyList<String>(), asked.toList())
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
