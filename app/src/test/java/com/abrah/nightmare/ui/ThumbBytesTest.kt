package com.abrah.nightmare.ui

import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Audit A13-10: a small picture in the LoRA browser downloaded the repo's whole sample file, whatever it was. */
class ThumbBytesTest {
    private var read = 0L

    private fun body(size: Long) = object : InputStream() {
        private var left = size
        override fun read(): Int = if (left-- > 0) { read++; 7 } else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = minOf(len.toLong(), left).toInt()
            b.fill(7, off, off + n)
            left -= n
            read += n
            return n
        }
    }

    @Test
    fun aPictureOfAnOrdinarySizeIsRead() {
        assertArrayEquals(ByteArray(1000) { 7 }, thumbBytes("image/webp", 1000, body(1000)))
        assertArrayEquals(ByteArray(10) { 7 }, thumbBytes("application/octet-stream", -1, body(10)))
        assertArrayEquals(ByteArray(10) { 7 }, thumbBytes(null, -1, body(10)))
    }

    @Test
    fun aClipOrAHugeFileIsNotFetched() {
        assertNull(thumbBytes("video/mp4", 1000, body(1000)))
        assertNull(thumbBytes("text/html", 1000, body(1000)))
        assertNull(thumbBytes("image/png", 40L shl 20, body(40L shl 20)))
        assertEquals("not a byte of any of them", 0L, read)
        assertNull("no length given", thumbBytes("image/png", -1, body(40L shl 20)))
        assertTrue("stopped at the limit", read <= THUMB_MAX + (16 shl 10))
    }
}
