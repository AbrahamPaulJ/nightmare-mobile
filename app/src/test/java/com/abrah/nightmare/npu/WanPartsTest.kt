package com.abrah.nightmare.npu

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ [WanParts]: each part's prompt, and which clips Keep colours holds. */
class WanPartsTest {

    @Test fun aBlankOrMissingLineRepeatsThePartBefore() {
        assertEquals(listOf("a", "b", "b", "c"), WanParts.promptsFor("a", "b\n\nc", 4))
        assertEquals(listOf("a", "a", "a"), WanParts.promptsFor("a", "", 3))
        assertEquals(listOf("a", "x"), WanParts.promptsFor("a", "  x  \ny\nz", 2))
        assertEquals(listOf("a"), WanParts.promptsFor("a", "b", 1))
    }

    @Test fun theCountIsOneToTen() {
        assertEquals(1, WanParts.countOf(emptyMap()))
        assertEquals(10, WanParts.countOf(mapOf(WanParts.PARTS to "40")))
        assertEquals(1, WanParts.countOf(mapOf(WanParts.PARTS to "0")))
    }

    private fun frame(r: Int, g: Int, b: Int, n: Int = 4096): ByteArray =
        ByteArray(n * 3) { i -> val v = when (i % 3) { 0 -> r; 1 -> g; else -> b } + ((i / 3) % 17 - 8) * 3; v.coerceIn(0, 255).toByte() }

    /** ⭐ Turbo from a picture darkens within ONE part too; from words it does not, and no other model was measured. */
    @Test fun onePartIsHeldOnTheFiveBFromAPictureOnly() {
        assertTrue(WanParts.holds(WanVideoNode.name, 1, picture = true))
        assertFalse("from words", WanParts.holds(WanVideoNode.name, 1, picture = false))
        for (other in listOf(WanA14Node.name, WanNsfw13Node.name, H3Node.name, WanFunNode.name))
            assertFalse(other, WanParts.holds(other, 1, picture = true))
        for (type in listOf(WanVideoNode.name, WanA14Node.name)) for (picture in listOf(true, false))
            assertTrue("$type in parts", WanParts.holds(type, 2, picture))
    }

    /** ⭐ A one-part clip's file, held in place as its frames would be one by one, the header and what follows untouched. */
    @Test fun aFrameFileIsHeldInPlace() {
        val frames = (0 until 12).map { k -> frame(140 - 5 * k, 120 - 6 * k, 100 - 5 * k, 64 * 64) }
        val f = java.io.File.createTempFile("hold", ".nmv")
        try {
            val head = ByteArray(20) { it.toByte() }
            f.writeBytes(head + frames.reduce { a, b -> a + b } + byteArrayOf(7))
            var asked = 0
            WanParts.holdFile(f, 20, 64, 64, frames.size) { asked++ }
            val hold = WanHold(64, 64)
            val want = frames.map { fr -> fr.copyOf().also(hold::apply) }.reduce { a, b -> a + b }
            assertArrayEquals(head + want + byteArrayOf(7), f.readBytes())
            assertEquals("a Cancel is asked for at every frame", frames.size, asked)
        } finally { f.delete() }
    }

    /** ⭐ The hint is one text for a clip of one part and of several. */
    @Test fun theHintNamesNoParts() {
        for ((dir, word) in listOf("" to "part", "-ja" to "パート", "-ko" to "구간", "-ru" to "част", "-zh" to "段")) {
            val hint = java.io.File("src/main/res/values$dir/strings.xml").readLines().single { "\"hint_wan_keep_colours\"" in it }
            assertFalse("$dir: $hint", word in hint)
        }
    }

    /** ⚠ Motion transfer makes its own parts: the knobs stay off its page. */
    @Test fun motionTransferHasNoPartKnobs() {
        assertTrue(WanFunNode.widgets.none { it.name in WanParts.KNOBS })
        assertTrue(WanVideoNode.widgets.map { it.name }.containsAll(WanParts.KNOBS))
        assertTrue(WanA14Node.widgets.map { it.name }.containsAll(WanParts.KNOBS))
    }
}
