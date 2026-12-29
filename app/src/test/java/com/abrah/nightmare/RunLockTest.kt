package com.abrah.nightmare

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ [RunLock.rendering]: what Enhance, Describe and the Chat go by before they say that a picture is rendering. */
class RunLockTest {
    @After fun free() { RunLock.release("canvas"); RunLock.release("update") }

    @Test
    fun aRunAfterAHealthCheckIsARender() {
        assertTrue(RunLock.tryAcquire("canvas", reentrant = true, picture = false))
        assertEquals("canvas", RunLock.heldBy)
        assertFalse(RunLock.rendering)
        assertTrue(RunLock.tryAcquire("canvas", reentrant = true))
        assertTrue(RunLock.rendering)
    }

    @Test
    fun aHealthCheckLeavesARunningPictureRendering() {
        assertTrue(RunLock.tryAcquire("canvas", reentrant = true))
        assertTrue(RunLock.tryAcquire("canvas", reentrant = true, picture = false))
        assertTrue(RunLock.rendering)
        RunLock.release("canvas")
        assertFalse(RunLock.rendering)
        assertEquals(null, RunLock.heldBy)
    }

    @Test
    fun nobodyElseGetsInAndOnlyTheHolderLetsGo() {
        assertTrue(RunLock.tryAcquire("update", picture = false))
        assertFalse(RunLock.tryAcquire("canvas", reentrant = true))
        assertFalse(RunLock.tryAcquire("update"))
        assertFalse("a refused run marks nothing", RunLock.rendering)
        RunLock.release("canvas")
        assertEquals("update", RunLock.heldBy)
    }
}
