package com.abrah.nightmare.npu

import com.abrah.nightmare.Node
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ A killed Motion transfer's seeds come back for the SAME flow only ([RunResume]). */
class RunResumeTest {

    private val motion = Node("motion", WanFunNode.name, mapOf("seed" to "0", "seconds" to "10"))

    @Test
    fun parseKeepsSeedsAndDropsJunk() {
        assertEquals(
            mapOf("motion" to mapOf("seed" to "42"), "b" to mapOf("seed" to "7")),
            RunResume.parse("motion=42,b=7,bad,c=0,d=x"),
        )
        assertTrue(RunResume.parse(null).isEmpty())
    }

    /** ⚠ A changed knob is a different run, so its parts are not the killed run's. Order does not matter. */
    @Test
    fun theKeyIsTheFlow() {
        val other = Node("image", "core.image")
        assertEquals(RunResume.keyOf(listOf(motion, other)), RunResume.keyOf(listOf(other, motion)))
        assertNotEquals(
            RunResume.keyOf(listOf(motion)),
            RunResume.keyOf(listOf(motion.copy(params = motion.params + ("seconds" to "5")))),
        )
        assertTrue(RunResume.resumable(listOf(other, motion)))
        assertTrue(!RunResume.resumable(listOf(other)))
    }

    /** ⭐ Audit A12-4: a Wan clip made in parts keeps its rolled seed across a kill; a one-part clip does not need to. */
    @Test
    fun aClipInPartsIsResumable() {
        fun wan(params: Map<String, String>) = listOf(com.abrah.nightmare.Node("v", WanVideoNode.name, params))
        org.junit.Assert.assertTrue(RunResume.resumable(wan(mapOf(WanParts.PARTS to "3"))))
        org.junit.Assert.assertFalse(RunResume.resumable(wan(emptyMap())))
        org.junit.Assert.assertFalse(RunResume.resumable(wan(mapOf(WanParts.PARTS to "1"))))
        org.junit.Assert.assertTrue(RunResume.resumable(listOf(com.abrah.nightmare.Node("m", WanFunNode.name))))
        // Another node's knob of that name is not a clip in parts.
        org.junit.Assert.assertFalse(RunResume.resumable(listOf(com.abrah.nightmare.Node("x", "text.prompt", mapOf(WanParts.PARTS to "3")))))
    }
}
