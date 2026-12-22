package com.abrah.nightmare.canvas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * ⭐ Audit A09-2: the inspector's kept tiles. The two reference tiles were rendered at the region's own pixels (46 MiB
 * for a camera photo) into a cache that counted entries, not bytes, and was never cleared: up to 1.1 GiB.
 */
class KeptPicturesTest {

    @Test
    fun aReferenceTileIsAThumbnailOfTheRegionsShape() {
        assertEquals(384 to 288, thumbSize(4000f, 3000f))
        // A 0.6 crop of the same photo: the same shape, the same long edge.
        assertEquals(384 to 288, thumbSize(0.6f * 4000, 0.6f * 3000))
        assertEquals(288 to 384, thumbSize(3000f, 4000f))
        // Never enlarged, never empty.
        assertEquals(200 to 100, thumbSize(200f, 100f))
        assertEquals(1 to 1, thumbSize(0f, 0f))
    }

    @Test
    fun theCacheIsBoundedByBytes() {
        val mib = 1024L * 1024
        val c = KeptPictures<String>(24, 32 * mib) { (it as Long) }
        c.put("a", 20 * mib)
        c.put("b", 20 * mib)
        c.put("c", 20 * mib)
        assertEquals(1, c.size)
        assertNotNull("the newest stays", c["c"])
        // Small ones live together, and the least recently USED goes first.
        val d = KeptPictures<String>(24, 32 * mib) { (it as Long) }
        d.put("a", 10 * mib); d.put("b", 10 * mib); d.put("c", 10 * mib)
        assertEquals(3, d.size)
        d["a"]
        d.put("e", 10 * mib)
        assertNull(d["b"])
        assertNotNull(d["a"])
        // One entry over the cap alone is still kept: it is the one on screen.
        val e = KeptPictures<String>(24, 32 * mib) { (it as Long) }
        e.put("big", 64 * mib)
        assertEquals(1, e.size)
    }

    @Test
    fun theCacheIsBoundedByEntriesAndCanBeCleared() {
        val c = KeptPictures<Int>(3, Long.MAX_VALUE) { 1L }
        for (i in 1..5) c.put(i, i)
        assertEquals(3, c.size)
        assertNull(c[1]); assertNotNull(c[5])
        c.clear()
        assertEquals(0, c.size)
    }
}
