package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ MOSS-Image SFT Fast ([ModelSpec.fasterOf]): the 4-step model with its LoRA in the file. New downloads on the 8 Elite get it; an
 * installed 4-step model stays as it is, on that chip and every other; a flow that names either runs on the one that is here.
 */
@RunWith(RobolectricTestRunner::class)
class MossFastTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val fast get() = ModelCatalog.byId(ModelCatalog.MOSS_FAST)!!
    private val four get() = ModelCatalog.byId("moss_image_4step")!!
    private val sft get() = ModelCatalog.byId("moss_image")!!
    private val elite = DeviceProbe.Caps(79, 8, true, "SM8750", ramBytes = 11L shl 30)
    private val others = listOf("SM8650", "SM8850", "SM8550", "SM8635", "SM8735").map {
        DeviceProbe.Caps(DeviceProbe.SOC_TO_ARCH.getValue(it), 8, true, it, ramBytes = 11L shl 30)
    }

    @Before
    fun clean() {
        ModelCatalog.root(ctx).deleteRecursively()
        ModelCatalog.forgetNotOnServer()
        DeviceProbe.measuredForTest(elite)
    }

    /** ⚠ The only @After: two have no order, and the 8 Elite stayed set for the next class (UseMusicTest, 2026-12-25). */
    @After
    fun back() {
        ModelCatalog.root(ctx).deleteRecursively()
        ModelCatalog.forgetNotOnServer()
        DeviceProbe.measuredForTest(null)
        Prefs.setDownloadBase(ctx, Prefs.HF_ORIGIN)
        org.robolectric.shadows.ShadowStatFs.reset()
    }

    /** A file of the right length that takes no disk. */
    private fun sparse(dir: File, name: String, bytes: Long) {
        dir.mkdirs()
        val f = File(dir, name).apply { delete() }
        java.nio.file.Files.newByteChannel(
            f.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE,
            java.nio.file.StandardOpenOption.SPARSE,
        ).use { it.position(bytes - 1).write(java.nio.ByteBuffer.wrap(byteArrayOf(0))) }
    }

    /** [spec] as Download leaves it: every file no installed model lends. */
    private fun install(spec: ModelSpec) {
        for (f in spec.toFetch(ctx)) sparse(spec.ownDir(ctx), f.name, f.bytes)
        assertTrue("${spec.id} is installed", spec.installed(ctx))
    }

    @Test
    fun itRunsWithoutARunTimeLora() {
        assertNull(fast.ownLora)
        assertEquals(four.steps, fast.steps)
        assertTrue("a file of the 4-step's size must be checked by its bytes", fast.files.first { it.name == "dit.gguf" }.sha256?.length == 64)
        assertEquals("the trap this entry exists for", four.files.first().bytes, fast.files.first().bytes)
        assertEquals("NPU INT8", com.abrah.nightmare.ui.routeOf(fast, elite, RunOn.AUTO))
    }

    @Test
    fun onlyTheMeasuredChipIsOfferedIt() {
        assertNotNull(fast.buildFor(elite))
        assertFalse(fast.hiddenHere(elite, here = false))
        assertEquals("8 Elite", com.abrah.nightmare.ui.modelChipLabel(fast, elite))
        assertTrue("one of the two for a new download", four.hiddenHere(elite, here = false))
        assertFalse("an installed one keeps its card", four.hiddenHere(elite, here = true))
        for (c in others + elite.copy(soc = "SM9999", arch = 81)) {
            assertNull(c.soc, fast.buildFor(c))
            assertTrue(c.soc, fast.hiddenHere(c, here = false))
            assertFalse(c.soc, four.hiddenHere(c, here = false))
            assertSame(c.soc, four, ModelCatalog.toDownload(fast, c))
            assertSame(c.soc, four, ModelCatalog.toDownload(four, c))
        }
        assertSame(fast, ModelCatalog.toDownload(four, elite))
        assertSame("no pair", sft, ModelCatalog.toDownload(sft, elite))
    }

    @Test
    fun anInstalled4StepModelStaysAsItIs() {
        install(four)
        assertTrue(four.installed(ctx))
        assertEquals(ModelCatalog.MOSS_LORA, four.ownLoraFile(four.ownDir(ctx))?.name)
        assertFalse("its weights are not taken for the merged ones", fast.installed(ctx))
        assertFalse(fast.borrows(fast.ownDir(ctx), fast.files.first()))
        assertNull(ModelCatalog.hereInstead(ctx, four.id))
        assertEquals("the changed file alone is downloaded", listOf("dit.gguf"), fast.toFetch(ctx).map { it.name })
    }

    /** ⚠ SFT lends the 4-step model its weights; the merged file is never SFT's. */
    @Test
    fun besideSftItStillFetchesItsOwnWeights() {
        install(sft)
        assertEquals(listOf("dit.gguf"), fast.toFetch(ctx).map { it.name })
        assertEquals(fast.ownDir(ctx), fast.launchDir(fast.ownDir(ctx)))
    }

    @Test
    fun afterTheChangeTheOldOneCanGo() {
        install(four); install(fast)
        assertNull("both here: each flow keeps its own", ModelCatalog.hereInstead(ctx, four.id))
        ModelInstaller.delete(ctx, four)
        assertTrue("encoder, VAE and tokenizer went to it", fast.installed(ctx))
        assertEquals(fast.id, ModelCatalog.hereInstead(ctx, four.id))
        assertNull(ModelCatalog.hereInstead(ctx, fast.id))
        assertNull(ModelCatalog.hereInstead(ctx, "z_image_turbo"))
    }

    /** ⭐ A flow made with the merged file, opened where only the 4-step model is. */
    @Test
    fun aFlowFromAnotherPhoneRunsOnTheOneThatIsHere() {
        DeviceProbe.measuredForTest(others.first())
        install(four)
        assertEquals(four.id, ModelCatalog.hereInstead(ctx, fast.id))
    }

    /** ⭐ The server without the merged file (404): the 4-step model is downloaded in its place, and offered again. */
    @Test
    fun withoutTheFileOnTheServerTheOldOneIsDownloaded() {
        for (n in DeviceProbe.runtimeLibs(QnnPack.FILES.keys.toList())) QnnPack.FILES[n]?.let { sparse(BackendProcess.runtimeDir(ctx), n, it.first) }
        sparse(DitEngine.dir(ctx), DitEngine.FILE, DitEngine.FILE_BYTES)
        File(DitEngine.dir(ctx), ".dit-engine").writeText(DitEngine.URL)
        for (s in listOf(fast, four)) org.robolectric.shadows.ShadowStatFs.registerStats(s.ownDir(ctx).apply { mkdirs() }, 9_000_000, 9_000_000, 9_000_000)
        val asked = CopyOnWriteArrayList<String>()
        val vm = HarnessViewModel(ctx)
        ServerSocket(0, 64, InetAddress.getLoopbackAddress()).use { server ->
            Thread {
                while (!server.isClosed) runCatching {
                    server.accept().use {
                        val r = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        // ⚠ A connection opened and closed without a request asked for nothing (seen once, 2026-12-25).
                        asked += r.readLine()?.takeIf { l -> l.isNotEmpty() } ?: return@use
                        while (!r.readLine().isNullOrEmpty()) Unit
                        it.getOutputStream().write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    }
                }
            }.apply { isDaemon = true }.start()
            Prefs.setDownloadBase(ctx, "http://127.0.0.1:${server.localPort}/")
            ModelInstaller.coldForTest()
            try {
                vm.installModel(fast)
                val until = System.currentTimeMillis() + 20_000
                while ((vm.installing != null || asked.none { "moss-image-sft-q4_0" in it }) && System.currentTimeMillis() < until) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.sleep(10)
                }
                val names = asked.map { it.substringAfterLast("/main/").substringBefore(' ') }.distinct()
                assertEquals(listOf("moss-image-sft-4step-merged-q4_0.gguf", "moss-image-sft-q4_0.gguf"), names)
                assertTrue(vm.downloadQueue.isEmpty())
                assertFalse("offered again", four.hiddenHere(elite, here = false))
                assertTrue(fast.hiddenHere(elite, here = false))
                assertSame(four, ModelCatalog.toDownload(fast, elite))
                assertEquals("moss_image_4step", Recommended.start(elite)!!.quality.id)
            } finally {
                vm.viewModelScope.cancel()
                BackendProcess.runtimeDir(ctx).deleteRecursively()
                DitEngine.dir(ctx).deleteRecursively()
            }
        }
    }
}
