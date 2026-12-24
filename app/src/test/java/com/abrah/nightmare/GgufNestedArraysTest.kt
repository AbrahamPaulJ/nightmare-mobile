package com.abrah.nightmare

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

/**
 * ⭐ Security review, 2026-12-24: a GGUF's key-value table may hold arrays of arrays, and the reader followed them one
 * call a level. A file somebody sends, with some hundred KB of them (12 bytes a level), overflowed the stack: an Error,
 * not an exception, so the reader's own catch did not see it and only a caller that catches everything refused the
 * file. No model nests arrays at all; past a few levels the header is refused as unreadable ([GgufHeader.skipValue]).
 */
class GgufNestedArraysTest {

    private fun buf(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)

    /** A header whose one key holds [arrays] arrays, each inside the last, around a single byte; then one F32 [8] tensor. */
    private fun nested(arrays: Int): ByteArray {
        val out = ByteArrayOutputStream()
        fun str(s: String) { val b = s.toByteArray(); out.write(buf(8).putLong(b.size.toLong()).array()); out.write(b) }
        out.write(GgufHeader.MAGIC)
        out.write(buf(4).putInt(3).array())
        out.write(buf(8).putLong(1).array())
        out.write(buf(8).putLong(1).array())
        str("general.tags")
        out.write(buf(4).putInt(9).array())
        // Each array: its elements' type, and how many. All but the innermost hold one array (type 9).
        repeat(arrays - 1) { out.write(buf(12).putInt(9).putLong(1).array()) }
        out.write(buf(12).putInt(0).putLong(1).array())
        out.write(0)
        str("a.weight")
        out.write(buf(4).putInt(1).array())
        out.write(buf(8).putLong(8).array())
        out.write(buf(4).putInt(0).array())
        out.write(buf(8).putLong(0).array())
        return out.toByteArray()
    }

    private fun refused(head: ByteArray) {
        try {
            GgufHeader.parse(head)
            fail("a header nested this deep is refused")
        } catch (e: IOException) {
            assertEquals("this GGUF's header is not readable", e.message)
        }
    }

    @Test
    fun anArrayOfArraysIsRead() {
        // The control: the table after the arrays is found, so they were skipped whole.
        assertEquals(1, GgufHeader.parse(nested(1)).tensors)
        assertEquals(1, GgufHeader.parse(nested(2)).tensors)
        assertEquals(1, GgufHeader.parse(nested(4)).tensors)
    }

    @Test
    fun arraysNestedPastAFewLevelsAreRefused() {
        refused(nested(5))
    }

    /** ⚠ 2.4 MB of them: this ran out of stack. Refused at the fifth level, it is never followed. */
    @Test
    fun arraysNestedWithoutEndAreRefusedNotFollowed() {
        val head = nested(200_000)
        refused(head)
        assertNull(GgufHeader.dataEnd(head))
        assertNull(GgufHeader.dataStart(head))
        assertNull(com.abrah.nightmare.music.MusicImports.architecture(head))
    }
}
