package com.abrah.nightmare

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Audit V3-10: a photo auto mask could not read was read again for as long as the flow was open. */
class PhotosReadTest {
    @Test
    fun aPhotoThatDidNotReadIsNotTriedAgain() {
        val p = PhotosRead()
        assertTrue(p.start(1)); assertFalse("one read at a time", p.start(1))
        p.done(1, read = false)
        assertFalse(p.start(1))
        assertTrue("another photo is its own", p.start(2))
        p.done(2, read = true)
        assertTrue("one that fell out of the cache is read again", p.start(2))
    }
}
