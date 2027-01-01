package com.abrah.nightmare.vlm

import org.junit.Assert.assertEquals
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

    /** ⭐ A step of several questions ends with a Cancel at any time, before its first one too; the next step does not. */
    @Test
    fun aCancelEndsTheWholeStep() {
        val asks = Asks()
        val first = asks.chain()
        assertFalse(first())
        asks.cancel()
        assertTrue(first())
        val next = asks.chain()
        asks.next()
        assertTrue(first()); assertFalse(next())
    }

    @Test
    fun anOlderQuestionNeverWritesOverANewerOne() {
        val asks = Asks()
        val first = asks.next()
        val second = asks.next()
        assertFalse(asks.shows(first)); assertFalse(asks.isCancelled(first)); assertTrue(asks.shows(second))
    }

    /** ⭐ A question cancelled while the next one waits: the process does not end behind that next one, under the one after it. */
    @Test
    fun theProcessEndsOnlyWhenNoQuestionIsLeft() {
        val timers = LinkedHashSet<Runnable>()
        val worker = ArrayDeque<Runnable>()
        var ended = 0
        val idle = IdleExit({ timers += it }, { timers -= it }, { worker += it }, 95_000, { 0L }) { ended++ }
        fun ninetySeconds() { val due = timers.toList(); timers.clear(); due.forEach { it.run() } }
        fun work() { while (worker.isNotEmpty()) worker.removeFirst().run() }

        idle.asked()
        idle.asked()
        // The first is given up; the second is written for over 90 s, and a third is asked before it ends.
        idle.answered()
        ninetySeconds()
        idle.asked()
        idle.answered()
        work()
        assertEquals("ended under a question", 0, ended)
        idle.answered()
        // One more asked just as the time is up is still answered.
        ninetySeconds()
        idle.asked()
        work()
        assertEquals(0, ended)
        idle.answered()
        ninetySeconds()
        work()
        assertEquals("idle, it ends", 1, ended)
    }

    /**
     * ⭐⭐ Android froze the process after an answer, and the question that woke it found the timer long run out: it fired first, and the
     * process went with the question (the Chat on an S25, 2027-01-02). A late timer waits once more; one on time still ends it.
     */
    @Test
    fun aTimerThatRanOutInAFrozenProcessDoesNotEndItUnderTheQuestionThatWokeIt() {
        val timers = LinkedHashSet<Runnable>()
        var clock = 1_000L
        var ended = 0
        val idle = IdleExit({ timers += it }, { timers -= it }, { it.run() }, 95_000, { clock }) { ended++ }
        fun fires() { val due = timers.toList(); timers.clear(); due.forEach { it.run() } }

        idle.asked()
        idle.answered()
        clock += 105_000
        fires()
        assertEquals("ended as it woke", 0, ended)
        idle.asked()
        assertEquals("no timer under a question", 0, timers.size)
        idle.answered()
        // Woken by something else: it waits its time again, and then it ends.
        clock += 500_000
        fires()
        assertEquals(0, ended)
        clock += 90_000
        fires()
        assertEquals(1, ended)
    }

    @Test
    fun aCancelWithNothingAskedLeavesTheFirstQuestion() {
        val asks = Asks()
        asks.cancel()
        assertFalse(asks.isCancelled(asks.next()))
    }
}
