package com.abrah.nightmare

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ui.NightmareTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowStatFs

/** ⭐ A model that comes as an archive has one bar for all it downloads, and no "0.00 of 0.00 GB" while it unpacks. */
@RunWith(RobolectricTestRunner::class)
class ArchiveBarTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private lateinit var server: ServerSocket
    private val bodies = HashMap<String, ByteArray>()

    @Before
    fun up() {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(79, 8, measured = true, soc = "SM8750"))
        ShadowStatFs.registerStats(ModelCatalog.downloads(app).absolutePath, 1 shl 20, 1 shl 20, 1 shl 20)
        val runtime = BackendProcess.runtimeDir(app).apply { mkdirs() }
        for (n in DeviceProbe.runtimeLibs(QnnPack.FILES.keys.toList())) sparseFile(File(runtime, n), QnnPack.FILES.getValue(n).first)
        server = ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress())
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                Thread { runCatching { serve(s) } }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    @After
    fun down() {
        server.close()
        ShadowStatFs.reset()
        BackendProcess.runtimeDir(app).deleteRecursively()
        ModelCatalog.downloads(app).deleteRecursively()
        ModelCatalog.root(app).deleteRecursively()
        DeviceProbe.measuredForTest(null)
    }

    private fun serve(s: java.net.Socket) = s.use {
        val reader = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val body = bodies.getValue(reader.readLine().split(' ')[1].substringAfterLast('/'))
        while (reader.readLine().orEmpty().isNotEmpty()) Unit
        val out = s.getOutputStream()
        out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(body)
        out.flush()
    }

    private fun zip(vararg names: String): ByteArray = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for (n in names) { z.putNextEntry(ZipEntry(n)); z.write(ByteArray(4096) { it.toByte() }); z.closeEntry() } }
    }.toByteArray()

    @Test
    fun theArchiveAndItsExtrasFillOneBar() {
        val real = ModelCatalog.byId(V1_MODEL)!!
        bodies["main.zip"] = zip(*real.requiredFiles.toTypedArray())
        bodies["extra.zip"] = zip("768.patch")
        val sizes = bodies.mapValues { it.value.size.toLong() }
        val build = real.buildFor(DeviceProbe.caps())!!
            .copy(archive = "main.zip", bytes = sizes.getValue("main.zip"), extras = listOf("extra.zip" to sizes.getValue("extra.zip")))
        val said = java.util.Collections.synchronizedList(mutableListOf<ModelInstaller.Progress>())
        ModelInstaller.install(app, real.copy(baseUrl = "http://127.0.0.1:${server.localPort}/", builds = listOf(build)), build, { said += it })
        val bar = said.filter { it.total > 0 }
        assertEquals("one total", setOf(sizes.values.sum()), bar.map { it.total }.toSet())
        assertEquals("never back", bar.map { it.done }.sorted(), bar.map { it.done })
        assertEquals("to the end", sizes.values.sum(), bar.last().done)
        assertTrue("a control: unpacking has no total", said.any { it.total == 0L })
    }

    /** ⭐ SD 1.5's CPU files, unpacking broken off in any of them: not installed, and the next try needs no second download. */
    @Test
    fun anUnpackingBrokenOffIsNoModelAndTheNextTryWorks() {
        val mali = DeviceProbe.Caps(DeviceProbe.FLOOR_ARCH, 0, measured = true, soc = "MT6989", qualcomm = false)
        val real = ModelCatalog.builtInFor(mali).single { it.id == V1_MODEL }
        bodies["cpu.zip"] = zip(*real.requiredFiles.toTypedArray())
        val build = real.buildFor(mali)!!.copy(archive = "cpu.zip", bytes = bodies.getValue("cpu.zip").size.toLong())
        val spec = real.copy(baseUrl = "http://127.0.0.1:${server.localPort}/", builds = listOf(build))
        assertTrue("a control: the weights beside the networks", "unet.mnn.weight" in real.requiredFiles)
        for (cut in real.requiredFiles) {
            var stop = false
            val e = org.junit.Assert.assertThrows(java.io.IOException::class.java) {
                ModelInstaller.install(app, spec, build, { stop = it.phase == "extracting $cut" }, { if (stop) throw java.io.IOException("ENOSPC") else false })
            }
            assertEquals("ENOSPC", e.message)
            assertTrue("$cut was half written", File(spec.ownDir(app), "$cut.part").isFile)
            assertTrue(cut, !spec.installed(app))
            val body = bodies.remove("cpu.zip")!!
            ModelInstaller.install(app, spec, build, {})
            assertTrue("again after $cut", spec.installed(app))
            assertTrue("no half file stays", spec.ownDir(app).list()!!.none { it.endsWith(".part") })
            bodies["cpu.zip"] = body
            spec.ownDir(app).deleteRecursively()
        }
    }

    /** ⭐ A download that fails with the window open: the window says what is left, not the first sentence with the whole size. */
    @Test
    fun theWindowSaysWhatIsLeftWhenItsDownloadFails() {
        val vm = HarnessViewModel(app)
        try {
            val spec = ModelCatalog.byId(V1_MODEL)!!
            val build = spec.buildFor(DeviceProbe.caps())!!
            val m = HarnessViewModel.MissingModel.Checkpoint(spec.id, spec, substitute = false)
            vm.missingModel = m
            vm.installing = spec.id
            vm.installProgress = ModelInstaller.Progress("downloading", 0, build.bytes)
            rule.setContent { NightmareTheme { MissingModelDialog(m, vm) } }
            rule.waitForIdle()
            sparseFile(File(ModelCatalog.downloads(app).apply { mkdirs() }, build.archive + ".part"), 300_000_000L)
            vm.installProgress = null
            vm.installing = null
            rule.waitForIdle()
            rule.onNodeWithText(app.getString(R.string.model_download_unfinished, spec.label, com.abrah.nightmare.ui.gb2(build.bytes - 300_000_000L))).assertExists()
        } finally {
            vm.viewModelScope.cancel()
            vm.installing = null
        }
    }

    @Test
    fun theWindowSaysThePhaseAloneWhileItUnpacks() {
        val vm = HarnessViewModel(app)
        try {
            val spec = ModelCatalog.byId(V1_MODEL)!!
            val m = HarnessViewModel.MissingModel.Checkpoint(spec.id, spec, substitute = false)
            vm.missingModel = m
            vm.installing = spec.id
            vm.installProgress = ModelInstaller.Progress("extracting unet.bin", 0, 0)
            rule.setContent { NightmareTheme { MissingModelDialog(m, vm) } }
            rule.onNodeWithText(phaseText(app, "extracting unet.bin")).assertExists()
            rule.onNodeWithText("0.00", substring = true).assertDoesNotExist()
        } finally {
            vm.viewModelScope.cancel()
            vm.installing = null
        }
    }
}
