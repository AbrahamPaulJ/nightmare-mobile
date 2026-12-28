package com.abrah.nightmare

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ [DitDecoder]: the small decoder by itself, Full per model, and the old "Fast decoder" switch forgotten (TG-085). */
@RunWith(RobolectricTestRunner::class)
class DitDecoderTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private fun caps(soc: String, arch: Int) = DeviceProbe.Caps(arch, 8, measured = true, soc = soc, ramBytes = 11L shl 30)
    private val sChips = listOf(caps("SM8635", 73), caps("SM8735", 73), caps("SM7750", 73))
    private val npus = listOf(caps("SM8550", 73), caps("SM8650", 75), caps("SM8750", 79), caps("SM8850", 81))
    private val qwen = ModelCatalog.byId("qwen_image_2_1_turbo")!!
    private val klein = ModelCatalog.byId("flux2_klein_4b")!!
    private val zimage = ModelCatalog.byId("z_image_turbo")!!
    private val anima = ModelCatalog.byId("anima_turbo_1_2b")!!
    private val moss = ModelCatalog.byId("moss_image")!!

    @Before
    @After
    fun reset() {
        DitGpu.openClForTest = true
        for (m in listOf(qwen, klein, zimage, anima, moss)) { DitDecoder.set(ctx, m.id, false); DitRoute.set(ctx, m.id, RunOn.AUTO) }
        DitGpu.taeFile(ctx, DitGpu.TAEF1).delete()
        DitGpu.taeTried.clear()
    }

    @After
    fun closeCl() { DitGpu.openClForTest = null }

    @Test
    fun anOldOffIsForgottenAndARestoredOneToo() {
        val p = ctx.getSharedPreferences("nightmare.prefs", Context.MODE_PRIVATE)
        repeat(2) {
            p.edit().putBoolean(Prefs.OLD_KEY_FAST_DECODER, false).commit()
            Prefs.load(ctx)
            assertFalse(Prefs.OLD_KEY_FAST_DECODER in p.all)
        }
        val tae = DitGpu.taeFile(ctx, DitGpu.TAEF1).also { sparseFile(it, DitGpu.TAEF1.bytes) }
        assertEquals(tae.absolutePath, DitGpu.smallNow(ctx, zimage, sChips[0]))
    }

    /** ⭐ The old hint's table: Z-Image, Anima and Qwen Turbo on the 8s Gen 3, 8s Gen 4 and 7 Gen 4; the GPU's models on the GPU. */
    @Test
    fun theChoiceIsThereWhereASmallDecoderIs() {
        for (c in sChips) {
            assertEquals(c.soc, DitGpu.TAEQI21, DitGpu.smallTae(qwen, c))
            assertEquals(c.soc, DitGpu.TAEF1, DitGpu.smallTae(zimage, c))
            assertEquals(c.soc, HexAnima.TAEW21, DitGpu.smallTae(anima, c))
            assertNull("${c.soc}: its NPU runs MOSS's own", DitGpu.smallTae(moss, c))
            assertNull("${c.soc}: and Klein's", DitGpu.smallTae(klein, c, RunOn.NPU))
        }
        for (c in sChips + npus) assertEquals("${c.soc}, on the GPU", DitGpu.TAEF2, DitGpu.smallTae(klein, c, RunOn.GPU))
        for (c in npus) for (m in listOf(qwen, zimage, anima, moss, klein)) assertNull("${m.id} on ${c.soc}'s NPU", DitGpu.smallTae(m, c, RunOn.NPU))
        for (m in listOf(qwen, zimage, anima, moss, klein)) assertNull("${m.id}, Auto on an 8 Elite", DitGpu.smallTae(m, npus[2], RunOn.AUTO))
        assertNull("no clip", DitGpu.smallTae(ModelCatalog.WAN22, sChips[0]))
    }

    /** ⭐ Full is one model's, survives a restart, and a Run after the change does not use the engine that decodes the other way. */
    @Test
    fun fullIsPerModelAndMovesTheNextRun() {
        val c = sChips[0]
        assertNull("not here yet", DitGpu.smallNow(ctx, zimage, c))
        val before = DitGpu.smallNow(ctx, zimage, c)
        sparseFile(DitGpu.taeFile(ctx, DitGpu.TAEF1), DitGpu.TAEF1.bytes)
        val auto = DitGpu.smallNow(ctx, zimage, c)
        assertTrue("the file came in", BackendProcess.decoderStale(before, auto))
        assertFalse(BackendProcess.decoderStale(auto, DitGpu.smallNow(ctx, zimage, c)))
        val stamp = RenderSettings.version
        DitDecoder.set(ctx, zimage.id, true)
        assertNotEquals("a locked seed renders again", stamp, RenderSettings.version)
        assertTrue(BackendProcess.decoderStale(auto, DitGpu.smallNow(ctx, zimage, c)))
        DitDecoder.load(ctx)
        assertTrue(DitDecoder.full(zimage.id))
        assertFalse("no other model's", DitDecoder.full(anima.id))
        assertNull("nothing is fetched for Full", DitGpu.launchTinyDecoder(ctx, zimage, c) { error("fetched") })
    }
}
