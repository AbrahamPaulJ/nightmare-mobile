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
