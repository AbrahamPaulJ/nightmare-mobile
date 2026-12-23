package com.abrah.nightmare

import android.graphics.Bitmap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit A12-3: a long clip's loop is capped; it kept a thumbnail of every second frame, up to 1 GB. */
@RunWith(RobolectricTestRunner::class)
class ClipStoreCapTest {

    @After fun clean() = ClipStore.clear()

    @Test
    fun aLongClipKeepsFewerOfItsFrames() {
        // A 5 s clip is thinned as it always was.
        assertEquals(ClipStore.EVERY, ClipStore.everyFor(121))
        assertEquals(ClipStore.EVERY, ClipStore.everyFor(49))
        // 30 s at 24 fps: 721 frames, at most MAX_FILM thumbnails.
        for (count in listOf(122, 241, 721, 1441)) {
            val every = ClipStore.everyFor(count)
            val kept = (0 until count).count { it % every == 0 }
            assertTrue("$count frames keep $kept", kept <= ClipStore.MAX_FILM)
        }
    }

    @Test
    fun aLoopHandedOverWholeIsStillCapped() {
        val thumbs = List(600) { Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) }
        ClipStore.putThinned("long", thumbs)
        assertEquals(ClipStore.MAX_FILM, ClipStore.get("long")!!.size)
        ClipStore.putThinned("short", thumbs.take(40))
        assertEquals(40, ClipStore.get("short")!!.size)
    }
}
