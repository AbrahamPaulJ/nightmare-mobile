package com.abrah.nightmare

import com.abrah.nightmare.canvas.I2V
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.T2V
import com.abrah.nightmare.npu.WanVideoNode
import com.abrah.nightmare.ui.GEN1_LABEL
import com.abrah.nightmare.ui.flowChipLabel
import com.abrah.nightmare.ui.modelChipLabel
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
        for (soc in listOf("SM8550" to 73, "SM8750" to 79)) for (f in listOf(t2v, i2v)) assertEquals("8 Gen 1+", flowChipLabel(f, caps(soc.first, soc.second)))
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
        // The CPU decode there: 1 s (7 latent frames) in one tile in time; a phone with less RAM, and every other route, keep tiles of 6.
        assertTrue("temporal_tile_frames=8," in WanVideoNode.turboHere(gen1).tiling)
        assertEquals(WanVideoNode.TILING, WanVideoNode.turboHere(caps("SM8450", 69, 8 * gb)).tiling)
        assertEquals(WanVideoNode.TILING, WanVideoNode.TURBO.tiling)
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

    /** ⭐ Wan's NPU decoder (engine `dit/232`): the chip's own context, offered to the engine only when both files are whole. */
    @Test
    fun theNpuDecoderIsOfferedOnlyWhole() {
        val gen1 = caps("SM8450", 69)
        assertEquals(HexAnima.WAN_VAE, HexAnima.wanVaeFor(gen1))
        assertEquals(HexAnima.WAN_VAE_V79, HexAnima.wanVaeFor(caps("SM8750", 79)))
        assertNull("no context for its arch", HexAnima.wanVaeFor(caps("SM8550", 73)))
        for (f in listOf(HexAnima.WAN_VAE, HexAnima.WAN_VAE_V79, HexAnima.WAN_VAERUN)) {
            assertTrue(f.file, f.bytes > 100_000 && Regex("[0-9a-f]{64}").matches(f.sha256))
        }
        val dir = tmp.newFolder("route")
        val lib = tmp.newFolder("lib")
        fun put(f: HexAnima.WanFile, short: Long = 0) = sparseFile(File(dir, f.file), f.bytes - short)
        assertTrue("nothing here: the CPU", HexAnima.wanVaeEnv(dir, lib, gen1).isEmpty())
        put(HexAnima.WAN_VAE)
        assertTrue("no runner", HexAnima.wanVaeEnv(dir, lib, gen1).isEmpty())
        put(HexAnima.WAN_VAERUN, short = 1)
        assertTrue("half a runner", HexAnima.wanVaeEnv(dir, lib, gen1).isEmpty())
        put(HexAnima.WAN_VAERUN)
        assertEquals(
            mapOf(
                "NM_WAN_VAERUN" to File(dir, HexAnima.WAN_VAERUN.file).absolutePath,
                "NM_WAN_VAE_CTX" to File(dir, HexAnima.WAN_VAE.file).absolutePath,
                "NM_WAN_QNN_DIR" to lib.absolutePath,
            ),
            HexAnima.wanVaeEnv(dir, lib, gen1),
        )
        assertTrue("another chip's context", HexAnima.wanVaeEnv(dir, lib, caps("SM8750", 79)).isEmpty())
        try {
            HexAnima.animaVaeOff = true
            assertTrue("switched off for an A/B", HexAnima.wanVaeEnv(dir, lib, gen1).isEmpty())
        } finally {
            HexAnima.animaVaeOff = false
        }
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

    /** ⭐ Turbo's clips keep their names on every chip; the models that shared a length with it are named. */
    @Test
    fun turbosClipKeyNamesNoModel() {
        val wan = com.abrah.nightmare.npu.WanVideoNode
        for (t in listOf(wan.name, "wanfun.sample")) assertEquals(t, null, wan.modelInKey(t, "wan22_ti2v_turbo"))
        for (t in listOf("wan14.sample", "wan13.sample", "h3.sample")) assertEquals("model=x", wan.modelInKey(t, "x"))
    }

    /** ⭐ A flow's card says what is true on this phone: no Neodragon where it is not offered. */
    @Test
    fun theFlowsSayWhatThisPhoneRuns() {
        // ⚠ Every screen asks [aboutOn]: the Flows tab read `aboutRes` and kept the other phones' advice.
        val ui = java.io.File("src/main/java/com/abrah/nightmare/ui/WorkflowsScreen.kt").readText()
        assertTrue("aboutOn(caps)" in ui && ".aboutRes" !in ui)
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

    /** ⭐ Off the NPU the GPU or CPU pill says how it runs: no badge naming a chip above this one. */
    @Test
    fun aModelThatRunsOffTheNpuHasNoChipBadge() {
        val klein = ModelCatalog.byId("flux2_klein_4b")!!
        val anima = ModelCatalog.byId("anima_turbo_1_1")!!
        DitGpu.openClForTest = true
        try {
            val s888 = caps("SM8350", 68)
            for (spec in listOf(klein, anima)) {
                assertNotNull(spec.id, spec.buildFor(s888))
                assertTrue(com.abrah.nightmare.ui.routeOf(spec, s888) in listOf("GPU", "CPU"))
                org.junit.Assert.assertNull(spec.id, modelChipLabel(spec, s888))
            }
            // On the NPU, and where it cannot run at all, the badge stays: it says which phones can.
            assertEquals("8 Gen 2+", modelChipLabel(klein, caps("SM8750", 79)))
            val i2v14 = ModelCatalog.WAN22_A14B_I2V
            org.junit.Assert.assertNull(i2v14.buildFor(s888))
            assertNotNull(modelChipLabel(i2v14, s888))
        } finally {
            DitGpu.openClForTest = null
        }
    }

    /**
     * ⭐ A model row's chip badge says "8 Gen 1" where only that route runs it, like its flow's ([flowChipLabel]):
     * MOSS-Image SFT and Wan Turbo read "8 Gen 2+" on the 8 Gen 1 that ran them.
     */
    @Test
    fun aModelOnlyTheEightGenOneRouteRunsReadsEightGenOne() {
        val moss = ModelCatalog.byId(HexAnima.MOSS_ID)!!
        for (spec in listOf(moss, wan)) {
            assertNotNull(spec.id, spec.buildFor(gen1))
            assertEquals(spec.id, GEN1_LABEL, modelChipLabel(spec, gen1))
            // The chips that run it on our own engine count the 8 Gen 1 in.
            for (soc in listOf("SM8550" to 73, "SM8735" to 73, "SM8750" to 79)) assertEquals("${spec.id} on ${soc.first}", "8 Gen 1+", modelChipLabel(spec, caps(soc.first, soc.second)))
        }
        Prefs.v69Npu = false
        assertEquals("the switch off: no route", "8 Gen 2+", modelChipLabel(moss, gen1))
    }

    /** ⭐ On a newer phone "8 Gen 1+" is on what has the 8 Gen 1 route and on nothing else; its flows say what its cards do. */
    @Test
    fun aNewerPhoneCountsTheEightGenOneInWhereItHasARoute() {
        val card = MossModes.all(ModelCatalog.byId(HexAnima.MOSS_ID)!!)
        assertTrue("$card", card.size >= 3)
        for ((soc, arch) in listOf("SM8750" to 79, "SM8550" to 73, "SM8735" to 73)) {
            val c = caps(soc, arch)
            for (mode in card) assertEquals("the one card, standing for ${mode.id} on $soc", "8 Gen 1+", modelChipLabel(mode, c, oneOfModes = true))
            val said = (ModelCatalog.all + ModelCatalog.video).distinctBy { it.id }.filter { modelChipLabel(it, c) == "8 Gen 1+" }.map { it.id }.toSet()
            assertEquals(soc, setOf(HexAnima.MOSS_ID, HexAnima.WAN_ID, "anima_turbo_1_1", "anima_turbo_1_2b", "anima_29b_preview"), said)
            assertEquals(soc, setOf(T2V, I2V), RECIPES.filter { flowChipLabel(it, c) == "8 Gen 1+" }.map { it.id }.toSet())
        }
        // ⚠ The 8 Gen 1 itself keeps its own words, and a v69 chip with no route is not counted in.
        for (mode in card.filter { it.id == HexAnima.MOSS_ID }) assertEquals(GEN1_LABEL, modelChipLabel(mode, gen1, oneOfModes = true))
        for (r in listOf(T2V, I2V)) assertEquals("8 Gen 2+", flowChipLabel(RECIPES.first { it.id == r }, caps("SM7475", 69)))
        assertEquals("8 Gen 2+", modelChipLabel(wan, caps("SM7475", 69)))
    }
}
