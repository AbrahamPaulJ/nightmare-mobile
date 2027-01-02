package com.abrah.nightmare

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ CHECK-A, missed 1: Cancel on a run that holds no stream (an Output's enlargement, a launch) is not a stuck engine.
 * The last stream's clock never stops, so half a minute after any picture such a Cancel stopped the engine, and on an
 * 8 Gen 1 switched "NPU for Anima and MOSS" off.
 */
class EngineStuckTest {
    @Test
    fun withNoStreamOpenTheEngineIsNeverStuck() {
        assertFalse(engineStuck(streaming = false, quietMs = 31_000))
        assertFalse(engineStuck(streaming = false, quietMs = 3_600_000))
    }

    @Test
    fun aSilentOpenStreamIsStuckAndATalkingOneIsNot() {
        assertTrue(engineStuck(streaming = true, quietMs = 31_000))
        assertFalse(engineStuck(streaming = true, quietMs = 2_000))
    }

    /** ⭐ A decode is silent work: a Cancel in it stops the engine, and does not call it unresponsive. */
    @Test
    fun aCancelDuringADecodeDoesNotBlameTheEngine() {
        assertFalse("not responding" in stoppedWords(decoding = true))
        assertTrue("decoded" in stoppedWords(decoding = true))
        assertTrue("not responding" in stoppedWords(decoding = false))
    }
}
