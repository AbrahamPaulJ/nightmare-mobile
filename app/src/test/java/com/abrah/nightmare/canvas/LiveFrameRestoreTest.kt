package com.abrah.nightmare.canvas

import org.junit.Assert.assertEquals
import org.junit.Test

/** ⭐ Audit V3-4: after a Cancel, an Output that showed the picture forming shows what it had before, never the frame. */
class LiveFrameRestoreTest {
    private val live = "${LIVE_FRAME_PREFIX}generate_1" to 1f
    private val before = "img_before" to 1.5f
    private val real = "img_real" to 1f

    @Test
    fun aLiveFrameBecomesWhatTheNodeShowedBefore() {
        assertEquals(mapOf("out" to before), restoreLiveFrames(mapOf("out" to live), mapOf("out" to before)))
    }

    @Test
    fun aLiveFrameOnANodeThatShowedNothingIsRemoved() {
        assertEquals(mapOf("other" to real), restoreLiveFrames(mapOf("out" to live, "other" to real), mapOf("out" to null)))
    }

    @Test
    fun aRealPictureThatLandedBeforeTheCancelStays() {
        assertEquals(mapOf("out" to real), restoreLiveFrames(mapOf("out" to real), mapOf("out" to before)))
    }
}
