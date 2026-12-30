package com.abrah.nightmare

import android.os.Build
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ui.DeviceSheet
import com.abrah.nightmare.ui.NightmareTheme
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowStatFs
import org.robolectric.util.ReflectionHelpers

/** ⭐ A chip no table knows is measured when Models or Device opens. The runtime that needs is a download with a bar and a Cancel. */
@RunWith(RobolectricTestRunner::class)
class ChipCheckBannerTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val runtime get() = BackendProcess.runtimeDir(app)
    private val model = Build.SOC_MODEL
    private val base = Prefs.downloadBase
    private val libs = app.applicationInfo.nativeLibraryDir
    private lateinit var server: ServerSocket
    private lateinit var vm: HarnessViewModel

    @Before
    fun up() {
        // A slow address: the whole file promised, a few bytes at a time.
        server = ServerSocket(0, 16, InetAddress.getLoopbackAddress())
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                Thread {
                    runCatching {
                        s.use {
                            val r = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                            val name = r.readLine().split(' ')[1].substringAfterLast('/')
                            while (r.readLine().orEmpty().isNotEmpty()) Unit
                            val out = it.getOutputStream()
                            out.write("HTTP/1.1 200 OK\r\nContent-Length: ${QnnPack.FILES.getValue(name).first}\r\nConnection: close\r\n\r\n".toByteArray())
                            while (!server.isClosed) { out.write(ByteArray(64)); out.flush(); Thread.sleep(10) }
                        }
                    }
                }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
        Prefs.setDownloadBase(app, "http://127.0.0.1:${server.localPort}/")
        ReflectionHelpers.setStaticField(Build::class.java, "SOC_MODEL", "SM9999")
        DeviceProbe.measuredForTest(null)
        val dir = File(app.cacheDir, "chip-libs").apply { mkdirs() }
        File(dir, BackendProcess.EXECUTABLE).writeText("not a program")
        app.applicationInfo.nativeLibraryDir = dir.absolutePath
        runtime.deleteRecursively()
        ShadowStatFs.registerStats(ModelCatalog.downloads(app).absolutePath, 1 shl 20, 1 shl 20, 1 shl 20)
        vm = HarnessViewModel(app)
    }

    @After
    fun down() {
        vm.cancelModelInstall()
        runCatching { until("the end") { vm.installing == null } }
        vm.viewModelScope.cancel()
        server.close()
        Prefs.setDownloadBase(app, base)
        ReflectionHelpers.setStaticField(Build::class.java, "SOC_MODEL", model)
        app.applicationInfo.nativeLibraryDir = libs
        runtime.deleteRecursively()
        ShadowStatFs.reset()
        DeviceProbe.measuredForTest(null)
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!done()) {
            assertTrue("never: $what", System.currentTimeMillis() < end)
            // ⚠ The test clock has to move: a download tells how far it is every 150 ms, by that clock.
            shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }

    @Test
    fun modelsShowsTheDownloadAndACancelAsksAgainNextTime() {
        assertTrue("a control: this chip is not known", DeviceProbe.needsMeasuring())
        val need = BackendProcess.runtimeMissing(app)
        vm.setModelsVisible(true)
        until("the bar") { (vm.chipCheck?.done ?: 0L) > 0L }
        assertEquals("the whole of it", need, vm.chipCheck!!.total)
        assertEquals("not called an import", null, vm.importing)
        vm.cancelModelInstall()
        until("cancelled") { vm.installing == null }
        assertEquals(null, vm.chipCheck)
        assertTrue("still not known", DeviceProbe.needsMeasuring())
        assertEquals("a cancel is no error", null, vm.modelError)
        vm.closeLibrary()
        vm.setModelsVisible(true)
        until("asked again") { vm.chipCheck != null }
    }

    @Test
    fun anotherDownloadIsNotDisturbedAndItsEndAsks() {
        vm.installing = "a_model"
        vm.setDeviceInfoVisible(true)
        val end = System.currentTimeMillis() + 300
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertEquals("a_model", vm.installing)
        assertFalse("nothing fetched beside it", runtime.list().orEmpty().isNotEmpty())
        vm.installing = null
        until("then the check") { vm.chipCheck != null }
    }

    @Test
    fun theDevicePageHasTheSameBannerWithItsCancel() {
        var cancelled = 0
        rule.setContent {
            NightmareTheme {
                DeviceSheet(DeviceProbe.caps(), {}, chipCheck = ModelInstaller.Progress("downloading", 50L shl 20, 204L shl 20), onCancel = { cancelled++ })
            }
        }
        rule.onNodeWithText(app.getString(R.string.chip_checking)).assertIsDisplayed()
        rule.onNodeWithText("204", substring = true).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.cancel)).performClick()
        assertEquals(1, cancelled)
    }
}
