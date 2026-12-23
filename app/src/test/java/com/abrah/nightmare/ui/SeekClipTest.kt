package com.abrah.nightmare.ui

import android.media.MediaPlayer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit A13-8: the seek asks for the frame, not the key frame before it. ⚠ Where it lands needs a phone. */
@RunWith(RobolectricTestRunner::class)
class SeekClipTest {
    @Test
    fun theSeekIsToTheClosestFrame() {
        val asked = mutableListOf<Pair<Long, Int>>()
        val player = object : MediaPlayer() {
            override fun seekTo(msec: Long, mode: Int) { asked += msec to mode }
            override fun seekTo(msec: Int) { asked += msec.toLong() to SEEK_PREVIOUS_SYNC }
        }
        seekClip(player, 2_700)
        assertEquals(listOf(2_700L to MediaPlayer.SEEK_CLOSEST), asked)
    }
}
