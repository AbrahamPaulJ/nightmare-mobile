package com.abrah.nightmare.vlm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Audit A14-4: Cancel on Describe or Enhance stops that question, and the next one does not bring it back. */
class AsksTest {
    @Test
    fun theNextQuestionDoesNotReviveACancelledOne() {
        val asks = Asks()
        val first = asks.next()
        assertTrue(asks.shows(first))
        asks.cancel()
        val second = asks.next()
        assertTrue(asks.isCancelled(first)); assertFalse(asks.shows(first))
        assertFalse(asks.isCancelled(second)); assertTrue(asks.shows(second))
    }

    @Test
    fun anOlderQuestionNeverWritesOverANewerOne() {
        val asks = Asks()
        val first = asks.next()
        val second = asks.next()
        assertFalse(asks.shows(first)); assertFalse(asks.isCancelled(first)); assertTrue(asks.shows(second))
    }

    @Test
    fun aCancelWithNothingAskedLeavesTheFirstQuestion() {
        val asks = Asks()
        asks.cancel()
        assertFalse(asks.isCancelled(asks.next()))
    }
}
