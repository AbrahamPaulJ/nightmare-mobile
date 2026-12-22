package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ A tiny decoder whose download failed once was never fetched again until the engine changed ([DitGpu.launchTinyDecoder]). */
@RunWith(RobolectricTestRunner::class)
class TinyDecoderRetryTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val s8g3 = DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = false, soc = "SM8635")
    private val s25 = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")
    private val anima = ModelCatalog.all.first { it.family == Family.ANIMA_DIT }
    private val asked = mutableListOf<String>()
    private val queued = mutableListOf<() -> Unit>()

    private fun launch(spec: ModelSpec = anima, caps: DeviceProbe.Caps = s8g3, now: Long = 0, fetch: (DitGpu.Tae) -> Unit = {}) =
        DitGpu.launchTinyDecoder(ctx, spec, caps, now, background = { queued += it }) { asked += it.file; fetch(it) }

    private fun runQueued() = queued.toList().also { queued.clear() }.forEach { it() }

    @Before
    @After
    fun reset() {
        DitGpu.taeTried.clear()
        for (t in listOf(HexAnima.TAEW21, DitGpu.TAEF1)) DitGpu.taeFile(ctx, t).delete()
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_TAESD, true)
    }

    @Test
    fun aMissingOneIsFetchedBesideTheLaunchAndUsedByTheNext() {
        assertNull("this launch does not wait", launch { t -> DitGpu.taeFile(ctx, t).let { it.parentFile!!.mkdirs(); java.io.RandomAccessFile(it, "rw").use { f -> f.setLength(t.bytes) } } })
        assertEquals("nothing ran on the launch's own thread", emptyList<String>(), asked)
        runQueued()
        assertEquals(listOf(HexAnima.TAEW21.file), asked)
        assertEquals(DitGpu.taeFile(ctx, HexAnima.TAEW21).absolutePath, launch(now = 1))
        assertEquals("present: not asked for again", 0, queued.size)
    }

    @Test
    fun aFailedFetchWaitsBeforeTheNextTry() {
        launch { throw IOException("offline") }
        runQueued()  // ⚠ must not throw
        launch(now = DitGpu.TAE_RETRY_MS - 1)
        assertEquals(0, queued.size)
        launch(now = DitGpu.TAE_RETRY_MS)
        assertEquals(1, queued.size)
    }

    @Test
    fun onlyWhereTheLaunchWouldUseIt() {
        launch(caps = s25)
        launch(spec = ModelCatalog.all.first { it.family == Family.FLUX2 })
        Prefs.setLowRam(ctx, Prefs.KEY_DIT_TAESD, false)
        launch()
        assertEquals("an S25, another family, the tiny decoder turned off", 0, queued.size)
    }
}
