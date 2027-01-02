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
        assertFalse("not responding" in stoppedWords(decoding = true, quietMs = 95_400))
        assertTrue("decoded, after 95 s without a word" in stoppedWords(decoding = true, quietMs = 95_400))
        assertTrue("not responding" in stoppedWords(decoding = false, quietMs = 95_400))
    }

    /** ⭐ A Cancel in a decode's first half minute leaves the engine at it: said only then, and never of an engine that was stopped. */
    @Test
    fun aDecodeThatGoesOnIsSaid() {
        assertTrue(decodesOn(decoding = true, stopped = false, dit = true))
        assertFalse(decodesOn(decoding = true, stopped = true, dit = true))
        assertFalse(decodesOn(decoding = false, stopped = false, dit = true))
        assertFalse(decodesOn(decoding = true, stopped = false, dit = false))
    }

    /** ⭐ The picture is done and a face is next: until the face has a count, a silent engine is not one that decodes. */
    @Test
    fun aFixThatBeginsEndsThePicturesDecode() {
        val decode = com.abrah.nightmare.canvas.RunLogState(startedAtMs = 1L, lastIsDecode = true, progressKey = "q").counted("n", 8, 9, 8, 50L)
        assertTrue(decode.decoding)
        val face = decode.fixBegins()
        assertFalse(face.decoding)
        assertTrue("nothing to learn of a decode", face.decodeMsAt(90L) == 0L)
        assertTrue("its own last step counts again", face.counted("n", 8, 9, 8, 100L).decoding)
    }
}
