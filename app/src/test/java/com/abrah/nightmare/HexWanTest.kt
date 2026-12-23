package com.abrah.nightmare

import com.abrah.nightmare.canvas.I2V
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.T2V
import com.abrah.nightmare.npu.WanVideoNode
import com.abrah.nightmare.ui.GEN1_LABEL
import com.abrah.nightmare.ui.flowChipLabel
import kotlinx.coroutines.CancellationException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** ⭐ Wan 2.2 Turbo on an 8 Gen 1 through HexAnima's kernels ([HexAnima.wantsWan]): who gets it, what it offers, its pack. */
class HexWanTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val gb = 1L shl 30
    private fun caps(soc: String, arch: Int, ram: Long = 12 * gb) =
        DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = false, soc = soc, ramBytes = ram)

    private val gen1 = caps("SM8450", 69)
    private val wan = ModelCatalog.WAN22

    @After
    fun reset() {
        Prefs.hexAnimaForce = false
        Prefs.v69Npu = true
    }

    @Test
    fun onlyWanTurboOnAnEightGenOneWhileTheSwitchIsOn() {
        assertEquals("the id is the catalogue's", wan, ModelCatalog.byId(HexAnima.WAN_ID))
        for (soc in listOf("SM8450", "SM8475")) {
            assertTrue(soc, HexAnima.wants(wan, caps(soc, 69)))
            assertNotNull(soc, wan.buildFor(caps(soc, 69)))
            assertEquals(soc, "NPU", com.abrah.nightmare.ui.routeOf(wan, caps(soc, 69)))
            for (other in ModelCatalog.video - wan) assertNull("${other.id} on $soc", other.buildFor(caps(soc, 69)))
        }
        // The controls: v69 without HexAnima's kernels, and chips that run our own engine.
        assertNull("the 7+ Gen 2", wan.buildFor(caps("SM7475", 69)))
        assertFalse("the 8 Gen 2 runs it on our own engine", HexAnima.wants(wan, caps("SM8550", 73)))
        assertFalse(HexAnima.wants(wan, caps("SM8750", 79)))
        Prefs.v69Npu = false
        assertNull("the switch off: our own engine hangs there", wan.buildFor(gen1))
    }

    @Test
    fun itsTwoFlowsOpenThereAndNowhereNew() {
        val t2v = RECIPES.first { it.id == T2V }
        val i2v = RECIPES.first { it.id == I2V }
        assertTrue(t2v.runsOnDevice(gen1))
        assertEquals(GEN1_LABEL, flowChipLabel(t2v, gen1))
        assertEquals(HexAnima.WAN_I2V, i2v.runsOnDevice(gen1))
        for (f in listOf(t2v, i2v)) assertFalse("${f.id} on the 7+ Gen 2", f.runsOnDevice(caps("SM7475", 69)))
        // The 8 Gen 2 opens them on our own engine, under its own badge.
        for (f in listOf(t2v, i2v)) assertTrue("${f.id} on the 8 Gen 2", f.runsOnDevice(caps("SM8550", 73)) && !f.gen1RunsOn(caps("SM8550", 73)))
        for (soc in listOf("SM8550" to 73, "SM8750" to 79)) assertEquals("8 Gen 2+", flowChipLabel(t2v, caps(soc.first, soc.second)))
        Prefs.v69Npu = false
        assertFalse(t2v.runsOnDevice(gen1))
    }

    /** ⭐ Every size and length it lets through fits `wanrun`'s 6,016 rows. */
    @Test
    fun everyClipItOffersFitsTheRunner() {
        val p = WanVideoNode.turboHere(gen1)
        assertEquals(mapOf("0.4" to 9, "1" to 25, "2" to 49), WanVideoNode.gen1Lengths(gen1))
        assertEquals("8 GB stops at 1 s", listOf(9, 25), WanVideoNode.gen1Lengths(caps("SM8450", 69, 8 * gb)).values.toList())
        for ((asked, frames) in listOf("0.4" to 9, "1" to 25, "2" to 49, "5" to 49, "0" to 9, null to 25, "x" to 25)) {
            assertEquals("$asked s", frames, WanVideoNode.gen1Frames(asked, gen1))
        }
        assertEquals(832 to 480, WanVideoNode.fitArea(832, 480, widthMoved = true, p))
        assertEquals(5_070L, WanVideoNode.tokens(832, 480, 49, p))
        for (w in 320..1280 step 32) {
            val (fw, fh) = WanVideoNode.fitArea(w, 1280, widthMoved = true, p)
            assertTrue("$fw x $fh", WanVideoNode.tokens(fw, fh, 49, p) <= 6_016L)
        }
        assertEquals("elsewhere nothing changes", WanVideoNode.TURBO, WanVideoNode.turboHere(caps("SM8750", 79)))
    }

    /** ⭐ A clip in parts restarted the backend before every part here, and met the 3 GB free-memory check each time. */
    @Test
    fun aClipInPartsKeepsItsBackendOnTheGen1() {
        assertFalse(WanVideoNode.freshBackendPerClip(69, wan, gen1))
        assertTrue("8 Gen 2", WanVideoNode.freshBackendPerClip(73, wan, caps("SM8550", 73)))
        assertTrue("8 Gen 3", WanVideoNode.freshBackendPerClip(75, wan, caps("SM8650", 75)))
        assertFalse("8 Elite", WanVideoNode.freshBackendPerClip(79, wan, caps("SM8750", 79)))
    }

    /** ⭐ A flow made here with the 0.4 s length became a 5 s clip on every other phone. */
    @Test
    fun aShortClipFromAGen1StaysShortElsewhere() {
        for ((asked, frames) in listOf("0.4" to 25, "1" to 25, "2" to 49, "9" to 121, "0" to 1, "x" to 121)) {
            val p = mapOf("seconds" to asked)
            assertEquals("$asked s", frames, WanVideoNode.framesOf(Node("v", WanVideoNode.name, p), p))
        }
    }

    @Test
    fun anEightGigabytePhoneDecodesInTiles() {
        assertEquals(0, WanVideoNode.vaeTileFor(832, 480, WanVideoNode.turboHere(gen1)))
        assertTrue(WanVideoNode.vaeTileFor(832, 480, WanVideoNode.turboHere(caps("SM8450", 69, 8 * gb))) > 0)
        assertTrue(WanVideoNode.vaeTileFor(832, 480, WanVideoNode.turboHere(caps("SM8450", 69, 7_600L shl 20))) > 0)
    }

    private fun pack(model: File, mark: String?) {
        val p = File(model, HexAnima.WAN_PACK).apply { mkdirs() }
        File(p, "glue.bin").writeText("x")
        for (i in 0 until 30) File(p, "blk%02d.bin".format(i)).writeText("x")
        mark?.let { File(p, ".done").writeText(it) }
    }

    @Test
    fun aPackCountsOnlyWholeFinishedAndOfThisModelFile() {
        val model = tmp.newFolder(HexAnima.WAN_ID)
        File(model, "dit.gguf").writeText("12345")
        pack(model, null)
        assertNull("no mark: it died half way", HexAnima.wanPack(model))
        pack(model, "dit.gguf 5\n")
        assertNotNull(HexAnima.wanPack(model))
        File(model, "dit.gguf").writeText("123456")
        assertNull("another dit.gguf since", HexAnima.wanPack(model))
        File(model, "dit.gguf").writeText("12345")
        File(model, "${HexAnima.WAN_PACK}/blk29.bin").delete()
        assertNull("a block short", HexAnima.wanPack(model))
    }

    /** ⭐ Cancel ends the converter at once, not at its next line (the program here says nothing for a minute). */
    @Test
    fun cancelEndsASilentConverter() {
        val quiet = if (File("/bin/sleep").exists()) listOf("sleep", "60") 
            // ⚠ Not `ping`: it prints a line every second, and a Cancel read only between lines passed.
            else listOf("powershell", "-NoProfile", "-Command", "Start-Sleep 60")
        val t0 = System.currentTimeMillis()
        try {
            HexAnima.convert(quiet, cancelled = { System.currentTimeMillis() - t0 > 300 }) {}
            fail("it was not cancelled")
        } catch (_: CancellationException) {
        }
        assertTrue("${System.currentTimeMillis() - t0} ms", System.currentTimeMillis() - t0 < 10_000)
    }

    @Test
    fun aConverterThatFailsSaysItsLastLines() {
        val java = File(System.getProperty("java.home"), "bin/java").path
        try {
            HexAnima.convert(listOf(java, "NoSuchClassHere"), { false }) {}
            fail("exit code ignored")
        } catch (e: IOException) {
            assertTrue(e.message, "NoSuchClassHere" in e.message.orEmpty())
        }
    }

    @Test
    fun theRunnersErrorReachesThePerson() {
        val log = listOf(
            "[ INFO ] [dit] wan extern: wanrun loaded 0.3",
            "[ INFO ] [dit] wan extern: t 1000.0 in 5.42s (done 5400 ms in wanrun)",
        )
        assertNull(HexAnima.wanFailure(log))
        assertEquals(
            "a step failed (wanrun was silent for 90 s (NM_MOSS_TIMEOUT))",
            HexAnima.wanFailure(log + "[ ERROR ] [dit] wan extern: a step failed (wanrun was silent for 90 s (NM_MOSS_TIMEOUT)); its log: /data/x/wanrun.log"),
        )
        // ⚠ Its failure is not Anima's or MOSS's: their switch stays on.
        assertFalse(BackendProcess.hexAnimaFailed(log + "wan extern: a step failed (x); its log: y"))
    }

    /** ⭐ The engine lives on after a runner failed: an older clip's failure is not this one's. */
    @Test
    fun onlyTheNewestClipsFailureIsRead() {
        val failed = "[ ERROR ] [dit] wan extern: a step failed (silent); its log: x"
        assertEquals("a step failed (silent)", HexAnima.wanFailure(listOf("Video Rcvd: P:a", failed)))
        assertNull(HexAnima.wanFailure(listOf("Video Rcvd: P:a", failed, "Video Rcvd: P:b", "generate_video failed")))
    }

    /** ⭐ An update must not make Anima and MOSS download again, and Wan never waits for Anima's decoder. */
    @Test
    fun eachModelAsksOnlyForItsOwnFiles() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = HexAnima.dir(ctx)
        try {
            for (r in HexAnima.RUNNERS - setOf("wanrun", "wanconv")) HexAnima.bin(ctx, r).apply { parentFile!!.mkdirs(); writeText("x") }
            val stamp = File(dir, ".hexanima").apply { writeText(HexAnima.URL_BEFORE_WAN) }
            assertFalse("Anima's decoder is missing", HexAnima.isInstalled(ctx))
            java.io.RandomAccessFile(HexAnima.taeFile(ctx), "rw").use { it.setLength(HexAnima.TAEW21.bytes) }
            assertTrue("the release before Wan's", HexAnima.isInstalled(ctx))
            assertFalse(HexAnima.isInstalled(ctx, wan = true))
            for (r in listOf("wanrun", "wanconv")) HexAnima.bin(ctx, r).writeText("x")
            assertFalse("the stamp is the older one", HexAnima.isInstalled(ctx, wan = true))
            stamp.writeText(HexAnima.URL)
            HexAnima.taeFile(ctx).delete()
            assertTrue(HexAnima.isInstalled(ctx, wan = true))
            HexAnima.bin(ctx, "vaerun").delete()
            java.io.RandomAccessFile(HexAnima.taeFile(ctx), "rw").use { it.setLength(HexAnima.TAEW21.bytes) }
            assertFalse("a runner short", HexAnima.isInstalled(ctx))
        } finally {
            dir.deleteRecursively()
        }
    }

    /** ⭐ Cancel during the downloads: no converter runs yet to be stopped, and the copy of minutes followed. */
    @Test
    fun aCancelDuringTheDownloadsStartsNoConversion() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val moss = tmp.newFolder("moss")
        org.robolectric.shadows.ShadowStatFs.registerStats(moss.path, 1 shl 23, 1 shl 23, 1 shl 23)
        for (f in HexAnima.MOSS_EXTRA) java.io.RandomAccessFile(File(moss, f.file), "rw").use { it.setLength(f.bytes) }
        // ⚠ No download is left on a chip without the NPU decoder, so what is asked here is the converter's own start.
        val quiet = caps("SM8750", 79)
        try {
            HexAnima.prepareMoss(ctx, moss, quiet, cancelled = { true })
            fail("it went on")
        } catch (e: CancellationException) {
            assertNull("nothing half-made stays", File(moss, HexAnima.MOSS_PACK).takeIf { it.exists() })
        }
        assertEquals("cancelled", BackendProcess.routeFailure(ctx, ModelInstaller.Cancelled()).why)
    }

    @Test
    fun freeMemoryIsNeverRoundedUpToWhatIsNeeded() {
        assertEquals("2.9", BackendProcess.freeGb(2_999_999_999L))
        assertEquals("1.0", BackendProcess.freeGb(1_000_000_000L))
    }

    @Test
    fun everyFamilyHasItsOwnKernelFolder() {
        val ids = listOf(HexAnima.WAN_ID, HexAnima.MOSS_ID, "anima_turbo_1_1")
        assertEquals(listOf("wan", "moss", "anima"), ids.map { HexAnima.skelFamily(ModelCatalog.byId(it)) })
        assertTrue("an asset without them is fetched again", HexAnima.RUNNERS.containsAll(listOf("wanrun", "wanconv")))
    }
}
