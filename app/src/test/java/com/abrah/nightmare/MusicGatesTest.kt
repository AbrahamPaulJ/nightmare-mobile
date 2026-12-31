package com.abrah.nightmare

import com.abrah.nightmare.music.MusicModel
import com.abrah.nightmare.music.MusicNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Three Music fixes of 2026-12-13: the seed rolls (Telegram Saved #8970, #9035), YuE2 asks only for its own files
 * (Saved #8958), and XL is refused before its 5.3 GB download where the NPU cannot map it (GitHub #185).
 */
class MusicGatesTest {

    @Test
    fun anUnlockedMusicSeedRollsAndMissesTheCache() {
        val node = MusicNode.name
        val default = MusicNode.widgets.first { it.name == "seed" }.default
        val a = seedRoll(node, null, default, null, java.util.Random(1))
        val b = seedRoll(node, "0", default, null, java.util.Random(2))
        assertNotNull("seed 0 rolls for Music, as for a sampler", a)
        assertNotNull(b)
        assertNotEquals(a, b)
        assertTrue(a!! > 0 && b!! > 0)
        // Two Runs with their rolled seeds are two cache entries, never the last song again.
        fun key(seed: Int) = cacheKey(node, "1", mapOf("seed" to seed.toString(), MusicNode.MODEL to MusicNode.TURBO), emptyMap())
        assertNotEquals(key(a), key(b!!))
        // A locked seed stays; a resumed run's pin wins.
        assertNull(seedRoll(node, "1234", default, null, java.util.Random()))
        assertEquals(777, seedRoll(node, "0", default, "777", java.util.Random()))
        // Music joined the rolled set only: it is still not a sampler (the picture a run describes, the inpaint ancestor).
        assertFalse(isSampler(node))
        assertNull("a node with no seed widget never rolls", seedRoll("core.prompt", "0", null, null, java.util.Random()))
    }

    @Test
    fun yue2AsksOnlyForItsOwnFiles() {
        val yue = MusicNode.YUE
        assertNull("YuE2 installed, ACE-Step not: nothing to fetch", MusicNode.downloadFor(yue, ace = false, xl = false, yue = true, xlRuns = true))
        assertEquals(NeedsDownload.MUSIC_YUE, MusicNode.downloadFor(yue, ace = true, xl = true, yue = false, xlRuns = true))
        assertEquals(NeedsDownload.MUSIC, MusicNode.downloadFor(MusicNode.TURBO, ace = false, xl = false, yue = true, xlRuns = true))
        assertEquals(NeedsDownload.MUSIC, MusicNode.downloadFor(null, ace = false, xl = false, yue = false, xlRuns = true))
        assertNull(MusicNode.downloadFor(MusicNode.TURBO, ace = true, xl = false, yue = false, xlRuns = true))
    }

    /**
     * ⭐ Review music-4: an imported YuE2 is the backbone itself and reads only the shipped VAE, yet it asked for all of
     * YuE2 3B (4.3 GB, 3.8 GB of it never read), also after YuE2 3B was deleted to free room.
     */
    @Test
    fun anImportedYue2AsksOnlyForTheVae() {
        val before = com.abrah.nightmare.music.MusicImports.kinds
        try {
            com.abrah.nightmare.music.MusicImports.kinds = mapOf("fine.gguf" to com.abrah.nightmare.music.MusicImports.Kind.YUE)
            val imported = com.abrah.nightmare.music.MusicImports.idOf("fine.gguf")
            assertEquals(NeedsDownload.MUSIC_YUE_VAE, MusicNode.downloadFor(imported, ace = true, xl = true, yue = false, xlRuns = true, yueVae = false))
            assertNull("the VAE is here, YuE2 3B is not", MusicNode.downloadFor(imported, ace = true, xl = true, yue = false, xlRuns = true, yueVae = true))
            assertNull("not where YuE2 cannot run", MusicNode.downloadFor(imported, ace = true, xl = true, yue = false, xlRuns = true, yueRuns = false, yueVae = false))
            assertEquals("the shipped YuE2 still needs both files", NeedsDownload.MUSIC_YUE,
                MusicNode.downloadFor(MusicNode.YUE, ace = true, xl = true, yue = false, xlRuns = true, yueVae = true))
        } finally {
            com.abrah.nightmare.music.MusicImports.kinds = before
        }
        assertEquals(NeedsDownload.MUSIC_YUE_VAE, MusicNode.yueDownload(shipped = false, yue = false, yueVae = false))
        assertNull(MusicNode.yueDownload(shipped = true, yue = true, yueVae = true))
        assertEquals("the VAE file alone, 530 MB", listOf(MusicModel.YUE_VAE), MusicModel.YUE_VAE_FILES.files.map { it.first })
        assertEquals(530_497_344L, MusicModel.YUE_VAE_FILES.bytes)
        assertEquals("the same folder and commit, so YuE2 3B's download keeps it", MusicModel.YUE_FILES.base, MusicModel.YUE_VAE_FILES.base)
    }

    @Test
    fun xlRunsFromV73UpNowThatItsWeightsAreMappedInTurns() {
        assertTrue("v75, GitHub #185", MusicModel.xlRuns(75, known = true))
        assertTrue(MusicModel.xlRuns(73, known = true))
        assertFalse("an NPU that gets the sound wrong", MusicModel.xlRuns(73, known = true, noFp16Hmx = true))
        assertTrue("the S25", MusicModel.xlRuns(79, known = true))
        assertTrue(MusicModel.xlRuns(81, known = true))
        assertTrue("an unknown chip is offered everything", MusicModel.xlRuns(68, known = false))
        assertTrue("music runs on the CPU there, nothing is mapped", MusicModel.xlRuns(69, known = true))
        assertNull("no 5.3 GB prompt where it cannot run", MusicNode.downloadFor(MusicNode.XL, ace = true, xl = false, yue = false, xlRuns = false))
        assertEquals(NeedsDownload.MUSIC_XL, MusicNode.downloadFor(MusicNode.XL, ace = false, xl = false, yue = false, xlRuns = true))
    }

    /**
     * ⭐⭐ Songs on a chip whose fp16 read wrong on a real phone (8s Gen 3, 8s Gen 4, 7 Gen 4) or whose self-test failed are made on the CPU
     * ([DeviceProbe.Caps.musicNpuWrong]). Every other chip keeps its route, its key and so its kept songs: the 7+ Gen 3 and 7s Gen 3 too,
     * which only Qualcomm's compiler calls without fp16.
     */
    @Test
    fun aBrokenNpuNeverMakesASong() {
        fun caps(soc: String, arch: Int, measured: Boolean = true) =
            DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = measured, soc = soc)
        for ((soc, name) in listOf("SM8635" to "8s Gen 3", "SM8735" to "8s Gen 4", "SM7750" to "7 Gen 4")) {
            assertEquals(name, "CPU", MusicNode.chipDevice(caps(soc, 73)))
            assertEquals("$name, from the table alone", "CPU", MusicNode.chipDevice(caps(soc, 73, measured = false)))
            assertTrue("YuE2 in INT8 on the $name", caps(soc, 73).let { MusicModel.yueRuns(it.arch, it.musicNpuWrong, it.musicInt8) })
            assertFalse("not in 16-bit", caps(soc, 73).let { MusicModel.yueRuns(it.arch, it.musicNpuWrong) })
            assertFalse("covers are not offered on the $name", caps(soc, 73).let { MusicModel.coversRun(it.arch, it.musicNpuWrong) })
            assertFalse("XL stays blocked on the $name", caps(soc, 73).let { MusicModel.xlRuns(it.arch, it.known, it.musicNpuWrong) })
            assertNotEquals("the noise kept from before is not played again", "", MusicNode.routeKey(caps(soc, 73)))
            assertEquals("not every core for minutes", MusicNode.CPU_THREADS, MusicNode.threadsMost("CPU", caps(soc, 73)))
        }
        for ((soc, arch) in listOf("SM8550" to 73, "SM7675" to 73, "SM7635" to 73, "SM8650" to 75, "SM8750" to 79, "SM8850" to 81)) {
            assertEquals(soc, "HTP0", MusicNode.chipDevice(caps(soc, arch)))
            assertEquals("$soc keeps its kept songs", "", MusicNode.routeKey(caps(soc, arch)))
            assertEquals("$soc keeps its threads", 8, MusicNode.threadsMost("HTP0", caps(soc, arch)))
            // ⚠ The same chip with a failed self-test: the CPU, and neither XL nor Flash (its DiT on the CPU rebooted the S25).
            assertTrue("$soc keeps YuE2 and its covers", caps(soc, arch).let { MusicModel.yueRuns(it.arch, it.musicNpuWrong) && MusicModel.coversRun(it.arch, it.musicNpuWrong) })
            assertEquals("$soc, self-test failed", "CPU", MusicNode.deviceFor(arch, noFp16Hmx = true))
            assertFalse(MusicModel.xlRuns(arch, known = true, noFp16Hmx = true))
            assertFalse(MusicModel.flashRuns(arch, known = true, noFp16Hmx = true))
        }
        // Flash per chip: who gets it, whose card says "experimental", and whose launch asks for the memory first.
        for ((soc, arch, runs) in listOf(Triple("SM8550", 73, true), Triple("QCS8550", 73, true), Triple("SM7675", 73, false), Triple("SM7635", 73, false), Triple("SM8635", 73, false),
            Triple("SM8735", 73, false), Triple("SM8650", 75, true), Triple("SM8750", 79, true), Triple("SM8850", 81, true), Triple("SM8450", 69, false))) {
            val c = caps(soc, arch)
            assertEquals("Flash on the $soc", runs, MusicNode.runsOn(MusicNode.FLASH, c))
            assertEquals("$soc says experimental", runs && arch < 79, MusicModel.flashExperimental(c))
            assertEquals("$soc is asked for the memory", arch < 79, MusicModel.flashChecksRam(arch))
        }
        assertTrue("the S25 keeps XL and Flash", MusicModel.xlRuns(79, true, false) && MusicModel.flashRuns(79, true, false))
        // Below v73 music was on the CPU already: nothing changes there.
        val v69 = caps("SM8450", 69)
        assertTrue(v69.ditNoHmx)
        assertEquals("CPU", MusicNode.chipDevice(v69))
        assertEquals("", MusicNode.routeKey(v69))
        assertTrue(MusicModel.xlRuns(v69.arch, v69.known, v69.musicNpuWrong))
        assertTrue("YuE2 below v73 stays as it was", MusicModel.yueRuns(v69.arch, v69.musicNpuWrong))
        assertNull("no 4.3 GB prompt where it does not run", MusicNode.downloadFor(MusicNode.YUE, ace = true, xl = false, yue = false, xlRuns = false, yueRuns = false))
        assertFalse("no em dash", '\u2014' in MusicNode.YUE_NOT_HERE || '\u2014' in MusicNode.ON_CPU)
        assertEquals("unreadable caps", "CPU", MusicNode.chipDevice(null))
    }

    /**
     * ⭐ Review chip-gates-3 and memory-plans-5: XL is checked wherever it runs on the CPU (an 8 Elite Gen 6, an unknown chip),
     * and where it is not checked the picture model is unloaded below XL's own cost plus the 2 GB floor, not 4 GiB.
     */
    @Test
    fun xlOnTheCpuIsCheckedAndASongUnloadsThePictureModelAtItsOwnCost() {
        val gen6 = DeviceProbe.Caps(arch = 85, vtcmMb = 8, measured = true, soc = "SM8975")
        assertEquals("no v85 music skel: the CPU", "CPU", MusicNode.chipDevice(gen6))
        assertTrue("8 Elite Gen 6", MusicModel.xlChecksRam(gen6.arch, MusicNode.chipDevice(gen6)))
        val unknown = DeviceProbe.Caps(arch = 68, vtcmMb = 2, measured = false, soc = "SM9999")
        assertFalse(unknown.known)
        assertTrue("an unknown chip runs XL on the CPU", MusicModel.xlChecksRam(unknown.arch, MusicNode.chipDevice(unknown)))
        val s25 = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")
        assertFalse("the S25 runs XL on its NPU as before", MusicModel.xlChecksRam(s25.arch, MusicNode.chipDevice(s25)))
        assertTrue("an 8 Gen 1", MusicModel.xlChecksRam(69, "CPU"))
        // XL takes 4.2 to 4.4 GB on v79: with 5 GB free the picture model must go, so the threshold is above 6 GB.
        assertEquals(6_600_000_000L, MusicModel.unloadBelow(MusicModel.XL_RAM))
        assertTrue(MusicModel.unloadBelow(MusicModel.XL_RAM) > 5_000_000_000L)
        // Flash reaches 3.8 GB: the old 5 GiB (5.37 GB) left it 1.6 GB.
        assertEquals(5_800_000_000L, MusicModel.unloadBelow(MusicModel.FLASH_RAM))
        assertTrue(MusicModel.unloadBelow(MusicModel.FLASH_RAM) > (5L shl 30))
    }

    /** ⭐ TG-047: a model that would leave under 2 GB free is refused in one line, before Android closes the app for it. */
    @Test
    fun aModelThatDoesNotFitInMemoryIsRefusedInOneLine() {
        val need = MusicModel.XL_RAM
        assertNull(MusicModel.ramRefusal("X", need, need + 2_000_000_000L))
        assertNull("not read", MusicModel.ramRefusal("X", need, 0L))
        val said = MusicModel.ramRefusal(MusicModel.XL_LABEL, need, 5_200_000_000L)!!
        assertEquals("ACE-Step 1.5 XL needs 6.6 GB of free memory and this phone has 5.2 GB now: close other apps and run it again", said)
        // XL is checked on every chip below v79, the CPU-only ones too (audit A11-7); a v79 runs it as before.
        assertEquals(listOf(69, 73, 75), listOf(69, 73, 75, 79, 81).filter { MusicModel.xlChecksRam(it) })
        // YuE2 by its own file and this song's cache, not the 24576 tokens it used to reserve (2.8 GB).
        assertEquals(2_900_000_000L + 7L, MusicModel.yueRam(3_810_232_064L, 7L))
        assertEquals("an import half the size", 1_750_000_000L, MusicModel.yueRam(1_905_116_032L, 0L))
        // ⭐ No length asks for more than every song took before its memory was sized: 2.9 GB and the full 24576 tokens.
        for (s in listOf(10, 30, 60, 120, 180)) for (planner in listOf(true, false)) {
            val song = com.abrah.nightmare.music.MusicAudio.Request("pop", "la ".repeat(500), s, 1L).copy(planner = planner)
            val now = MusicModel.yueRam(3_810_232_064L, com.abrah.nightmare.music.MusicAudio.yueCacheBytes(song)) + MusicModel.YUE_FLOOR
            val before = MusicModel.yueRam(3_810_232_064L, 24_576 * 114_688L * (if (planner) 1 else 2))
            assertTrue("$s s, score $planner: $now against $before", now <= before)
        }
        // YuE2: 30 s with a score is 6144 tokens; with none there are two sets, of 2048.
        val r = com.abrah.nightmare.music.MusicAudio.Request("pop", "la la", 30, 1L)
        assertEquals(6144 * 114_688L, com.abrah.nightmare.music.MusicAudio.yueCacheBytes(r))
        assertEquals(2 * 2048 * 114_688L, com.abrah.nightmare.music.MusicAudio.yueCacheBytes(r.copy(planner = false)))
    }

    @Test
    fun anNpuMapFailureIsSaidInWords() {
        val iova = listOf(
            "[DiT] loading",
            "ggml_hexagon: HTP0 buffer mapping failed: 1029345280 bytes, possibly out of IOVA space",
            "Aborted",
        )
        val said = MusicNode.stoppedMessage("ace-synth", 134, iova)
        assertTrue(said, "address space" in said && "ACE-Step 1.5" in said)
        assertFalse("no em dash", '—' in said || '—' in MusicNode.XL_NOT_HERE)
        val other = MusicNode.stoppedMessage("ace-synth", 1, listOf("a", "b"))
        assertEquals("the music engine stopped (ace-synth, exit 1): a | b", other)
    }
}
