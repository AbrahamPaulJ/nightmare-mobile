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

    @Test
    fun xlIsRefusedBelowV79BeforeItsDownload() {
        assertFalse("v75, GitHub #185", MusicModel.xlRuns(75, known = true))
        assertFalse(MusicModel.xlRuns(73, known = true))
        assertTrue("the S25", MusicModel.xlRuns(79, known = true))
        assertTrue(MusicModel.xlRuns(81, known = true))
        assertTrue("an unknown chip is offered everything", MusicModel.xlRuns(68, known = false))
        assertTrue("music runs on the CPU there, nothing is mapped", MusicModel.xlRuns(69, known = true))
        assertNull("no 5.3 GB prompt where it cannot run", MusicNode.downloadFor(MusicNode.XL, ace = true, xl = false, yue = false, xlRuns = false))
        assertEquals(NeedsDownload.MUSIC_XL, MusicNode.downloadFor(MusicNode.XL, ace = false, xl = false, yue = false, xlRuns = true))
    }

    /**
     * ⭐⭐ Songs on a chip whose fp16 HMX returns zeros (8s Gen 3, 8s Gen 4) or whose self-test failed are made on the CPU, by the
     * picture engine's own test; every other chip keeps its route, its key and so its kept songs.
     */
    @Test
    fun aBrokenNpuNeverMakesASong() {
        fun caps(soc: String, arch: Int, measured: Boolean = true) =
            DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = measured, soc = soc)
        for ((soc, name) in listOf("SM8635" to "8s Gen 3", "SM8735" to "8s Gen 4")) {
            assertEquals(name, "CPU", MusicNode.chipDevice(caps(soc, 73)))
            assertEquals("$name, from the table alone", "CPU", MusicNode.chipDevice(caps(soc, 73, measured = false)))
            assertFalse("YuE2 and covers are not offered on the $name", caps(soc, 73).let { MusicModel.yueRuns(it.arch, it.ditNoHmx) })
            assertFalse("XL stays blocked on the $name", caps(soc, 73).let { MusicModel.xlRuns(it.arch, it.known, it.ditNoHmx) })
            assertNotEquals("the noise kept from before is not played again", "", MusicNode.routeKey(caps(soc, 73)))
            assertEquals("not every core for minutes", MusicNode.CPU_THREADS, MusicNode.threadsMost("CPU", caps(soc, 73)))
        }
        for ((soc, arch) in listOf("SM8550" to 73, "SM8650" to 75, "SM8750" to 79, "SM8850" to 81)) {
            assertEquals(soc, "HTP0", MusicNode.chipDevice(caps(soc, arch)))
            assertEquals("$soc keeps its kept songs", "", MusicNode.routeKey(caps(soc, arch)))
            assertEquals("$soc keeps its threads", 8, MusicNode.threadsMost("HTP0", caps(soc, arch)))
            // ⚠ The same chip with a failed self-test: the CPU, and neither XL nor Flash (its DiT on the CPU rebooted the S25).
            assertTrue("$soc keeps YuE2", caps(soc, arch).let { MusicModel.yueRuns(it.arch, it.ditNoHmx) })
            assertEquals("$soc, self-test failed", "CPU", MusicNode.deviceFor(arch, noFp16Hmx = true))
            assertFalse(MusicModel.xlRuns(arch, known = true, noFp16Hmx = true))
            assertFalse(MusicModel.flashRuns(arch, known = true, noFp16Hmx = true))
        }
        assertTrue("the S25 keeps XL and Flash", MusicModel.xlRuns(79, true, false) && MusicModel.flashRuns(79, true, false))
        // Below v73 music was on the CPU already: nothing changes there.
        val v69 = caps("SM8450", 69)
        assertTrue(v69.ditNoHmx)
        assertEquals("CPU", MusicNode.chipDevice(v69))
        assertEquals("", MusicNode.routeKey(v69))
        assertTrue(MusicModel.xlRuns(v69.arch, v69.known, v69.ditNoHmx))
        assertTrue("YuE2 below v73 stays as it was", MusicModel.yueRuns(v69.arch, v69.ditNoHmx))
        assertNull("no 4.3 GB prompt where it does not run", MusicNode.downloadFor(MusicNode.YUE, ace = true, xl = false, yue = false, xlRuns = false, yueRuns = false))
        assertFalse("no em dash", '\u2014' in MusicNode.YUE_NOT_HERE || '\u2014' in MusicNode.ON_CPU)
        assertEquals("unreadable caps", "CPU", MusicNode.chipDevice(null))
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
        assertFalse("no em dash", '—' in said || '—' in MusicNode.XL_TOO_BIG)
        val other = MusicNode.stoppedMessage("ace-synth", 1, listOf("a", "b"))
        assertEquals("the music engine stopped (ace-synth, exit 1): a | b", other)
    }
}
