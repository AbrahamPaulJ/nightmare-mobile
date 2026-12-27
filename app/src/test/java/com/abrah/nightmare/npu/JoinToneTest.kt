package com.abrah.nightmare.npu

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ The room tone under the silent start of a MiniMax H3 part ([JoinTone]), with made-up rooms in stereo and one real join. */
class JoinToneTest {

    /** [ms] of a room at [db], the same every time. */
    private fun room(ms: Int, db: Double, seed: Long, rate: Int = 32_000): FloatArray {
        val r = Random(seed)
        val a = 10.0.pow(db / 20)
        return FloatArray(rate / 100 * ms / 10 * 2) { (r.nextGaussian() * a).toFloat() }
    }

    private fun silence(ms: Int, rate: Int = 32_000) = FloatArray(rate / 100 * ms / 10 * 2)

    private fun voice(ms: Int, rate: Int = 32_000) = FloatArray(rate / 100 * ms / 10 * 2) { i -> 0.3f * sin(i / 2 * 2 * PI * 220 / rate).toFloat() }

    private fun FloatArray.quietedTo(db: Double): FloatArray {
        val by = (10.0.pow(db / 20) / kotlin.math.sqrt(sumOf { it.toDouble() * it } / size)).toFloat()
        return FloatArray(size) { this[it] * by }
    }

    private fun tone(past: FloatArray, next: FloatArray, rate: Int = 32_000) =
        JoinTone.of(past.takeLast(JoinTone.before(rate) * 2).toFloatArray(), next.take(JoinTone.after(rate) * 2).toFloatArray(), rate, 2)

    /** The film with its tone, as the callers add it. */
    private fun filled(past: FloatArray, next: FloatArray, t: JoinTone.Tone?): FloatArray {
        val film = past + next
        if (t != null) for (i in film.indices) film[i] += t.at((i / 2 - past.size / 2).toLong(), i % 2)
        return film
    }

    /** Levels of 10 ms blocks, from [from] ms on. */
    private fun levels(s: FloatArray, from: Int, n: Int, rate: Int = 32_000): List<Double> {
        val b = rate / 100 * 2
        return List(n) { k -> val at = (from / 10 + k) * b; 10 * log10((at until at + b).sumOf { s[it].toDouble() * s[it] } / b + 1e-12) }
    }

    private fun jump(s: FloatArray) = (2 until s.size).maxOf { abs(s[it] - s[it - 2]) }

    @Test
    fun theHoleIsFilledWithTheRoomFromBeforeTheJoin() {
        for (rate in listOf(32_000, 48_000)) {
            val past = room(2000, -55.0, 1, rate)
            val next = silence(200, rate) + room(1000, -55.0, 2, rate)
            val t = tone(past, next, rate)!!
            val film = filled(past, next, t)
            assertEquals("nothing longer or shorter", past.size + next.size, film.size)
            for (l in levels(film, 2000, 20, rate)) assertEquals("$rate Hz: the room goes on", -55.0, l, 3.0)
            // Two rooms at once for a moment, never more than that.
            assertTrue(levels(film, 1900, 60, rate).all { it < -51.0 })
            // It begins and ends at nothing, and has no step the room itself does not have.
            assertEquals(0f, t.at(-t.lead.toLong(), 0), 0f)
            assertEquals(0f, t.at((t.frames - t.lead - 1).toLong(), 1), 1e-7f)
            assertTrue("no click", jump(t.samples) <= jump(past))
            assertEquals("30 ms before the join", rate * 30 / 1000, t.lead)
            assertEquals("out 80 ms after the new room came", rate * 310 / 1000, t.frames)
            for (i in 0 until (past.size / 2 - t.lead) * 2) assertEquals(past[i], film[i], 0f)
            for (i in t.frames - t.lead until next.size / 2) assertEquals(next[i * 2], film[past.size + i * 2], 0f)
        }
    }

    @Test
    fun aLoudSceneIsLeftAlone() {
        assertNull("a loud room", tone(room(2000, -30.0, 1), silence(200) + room(1000, -30.0, 2)))
        assertNull("music or speech to the end", tone(voice(2000), silence(200) + voice(1000)))
        // ⚠ Measured on real clips: the quietest stretch before a join was a voice at -41 and -45 dB, and it would come again as the room.
        assertNull("a quiet voice to the end", tone(voice(2000).quietedTo(-43.0), silence(200) + room(1000, -55.0, 2)))
        assertNotNull("the same as quiet as a room", tone(voice(2000).quietedTo(-56.0), silence(200) + room(1000, -55.0, 2)))
        assertNull("no room at all", tone(silence(2000), silence(200) + voice(1000)))
        assertNull("too little to take from", tone(room(100, -55.0, 1), silence(1000)))
    }

    @Test
    fun aWordRightBeforeTheJoinIsNotRepeated() {
        val past = room(1500, -55.0, 1) + voice(500)
        val film = filled(past, silence(200) + room(1000, -55.0, 2), tone(past, silence(200) + room(1000, -55.0, 2)))
        for (l in levels(film, 2000, 20)) assertEquals(-55.0, l, 3.0)
    }

    @Test
    fun theSilentStartOfThePartBeforeIsNotTheRoom() {
        val past = room(800, -55.0, 1) + silence(200) + room(500, -55.0, 3)
        val film = filled(past, silence(300) + room(1000, -55.0, 2), tone(past, silence(300) + room(1000, -55.0, 2)))
        for (l in levels(film, 1500, 30)) assertEquals(-55.0, l, 3.0)
    }

    @Test
    fun aShortHoleOrNoneIsLeftAlone() {
        val past = room(2000, -55.0, 1)
        assertNull(tone(past, room(1000, -55.0, 2)))
        assertNull(tone(past, silence(10) + room(1000, -55.0, 2)))
        assertNotNull(tone(past, silence(20) + room(1000, -55.0, 2)))
        assertNotNull("a click in the hole is not the room", tone(past, silence(20) + voice(10) + silence(200) + room(1000, -55.0, 2)))
    }

    @Test
    fun aQuieterPlaceIsReachedSlowly() {
        val past = room(2000, -55.0, 1)
        val t = tone(past, room(2000, -75.0, 2))!!
        assertEquals("over all of the 800 ms", 32_000 * 830 / 1000, t.frames)
        val l = levels(filled(past, room(2000, -75.0, 2), t), 2000, 80)
        assertEquals(-55.0, l[0], 3.0)
        assertTrue("halfway down", l[40] < l[0] - 1.5 && l[40] > l[79])
        assertEquals(-75.0, l[79], 3.0)
    }

    @Test
    fun aPartShorterThanTheLookGetsAToneThatEndsWithIt() {
        val past = room(2000, -55.0, 1)
        for (next in listOf(silence(210), silence(100) + room(110, -55.0, 2))) {
            val t = tone(past, next)!!
            assertTrue("inside the part", t.frames - t.lead <= next.size / 2)
            assertEquals("out before its end", 0f, t.at((t.frames - t.lead - 1).toLong(), 0), 1e-7f)
        }
        assertNull("nothing to look at", tone(past, FloatArray(0)))
    }

    @Test
    fun aFilledJoinIsNotFilledAgain() {
        val past = room(2000, -55.0, 1)
        val next = silence(200) + room(1000, -55.0, 2)
        val film = filled(past, next, tone(past, next))
        assertNull(tone(film.copyOf(past.size), film.copyOfRange(past.size, film.size)))
    }

    @Test
    fun theRoomKeepsItsPlaceBetweenTheEars() {
        val past = room(2000, -55.0, 1).also { s -> for (i in 1 until s.size step 2) s[i] = s[i - 1] / 2 }
        val t = tone(past, silence(1000))!!
        for (i in 0 until t.frames) assertEquals(t.samples[i * 2] / 2, t.samples[i * 2 + 1], 1e-8f)
    }

    /**
     * ⭐ A join of a clip our engine made on the PC, cut to 1,000 sound frames a second, and what `fill.py`, the measured rule, added to it:
     * int32 rate, channels, frames before, frames after, those as 16-bit samples, then the tone at 16 times their scale.
     */
    @Test
    fun theSameAsTheMeasuredRuleOnARealJoin() {
        val b = ByteBuffer.wrap(java.util.zip.GZIPInputStream(javaClass.getResourceAsStream("/jointone/fill_1khz.gz")!!).readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val (rate, channels, before, after) = List(4) { b.int }
        fun read(n: Int, scale: Float) = FloatArray(n) { b.short / scale }
        val past = read(before * channels, 32767f)
        val next = read(after * channels, 32767f)
        val wanted = read(b.remaining() / 2, 32767f * 16)
        val t = JoinTone.of(past, next, rate, channels)!!
        assertEquals("a 90 ms hole, 30 ms before it and 80 after", 200, t.frames)
        // ⚠ The file leaves out the last frame, which is nothing.
        assertArrayEquals(wanted, t.samples.copyOf(wanted.size), 2f / 32767 / 16)
        assertTrue(t.samples.drop(wanted.size).all { abs(it) < 1e-6f })
    }

    // The parts of one clip on disk: 24 pictures a second at 3,200 sound frames, 25 pictures and a silent start of 200 ms a part.

    private val each = List(3) { k -> (if (k == 0) FloatArray(0) else silence(200, 3200)) + room(if (k == 0) 1050 else 850, -55.0, 10L + k, 3200) }

    private class Clip(val dir: File, name: String) {
        val into = File(dir, "$name.audio")
        val fmt = File(dir, "$name.fmt")

        fun part(k: Int, v: FloatArray) {
            val b = ByteBuffer.allocate(20 + v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            b.put("NMA1".toByteArray()).putInt(3200).putInt(2).putLong((v.size / 2).toLong())
            v.forEach { b.putFloat(it) }
            AudioMux.appendPart(File(dir, "part.pcm").apply { writeBytes(b.array()) }, into, fmt, firstFrame = k * 24, fps = 24, part = k)
        }

        fun samples(): FloatArray = ByteBuffer.wrap(into.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also { b.get(it) } }
    }

    private fun clips(run: (File) -> Unit) {
        val dir = java.nio.file.Files.createTempDirectory("jointone").toFile()
        try { run(dir) } finally { dir.deleteRecursively() }
    }

    @Test
    fun thePartsOfAClipKeepTheRoom() = clips { dir ->
        val c = Clip(dir, "a")
        each.forEachIndexed { k, v -> c.part(k, v) }
        val s = c.samples()
        assertEquals("as long as it was", (2 * 3200 + 3360) * 2, s.size)
        for (join in listOf(1000, 2000)) for (l in levels(s, join + 50, 15, 3200)) assertEquals("the hole at $join ms", -55.0, l, 3.0)
        // What the tone does not reach is each part's own.
        for (i in 3200 * 4 / 10 until 3200 * 9 / 10) assertEquals(each[1][i * 2], s[(3200 + i) * 2], 0f)
    }

    @Test
    fun aRunStoppedInAJoinGivesTheSameRoom() = clips { dir ->
        val whole = Clip(dir, "a").also { c -> each.forEachIndexed { k, v -> c.part(k, v) } }.samples()
        for (again in 1..2) {
            // Joined, but not yet marked as done.
            val done = Clip(dir, "b$again")
            each.forEachIndexed { k, v -> done.part(k, v); if (k == again) repeat(2) { done.part(k, v) } }
            assertArrayEquals("part $again made again", whole, done.samples(), 0f)
            // Stopped with the sound mixed and the note not written.
            val broken = Clip(dir, "c$again")
            each.forEachIndexed { k, v ->
                val note = broken.fmt.takeIf { it.isFile }?.readText()
                broken.part(k, v)
                if (k == again) { broken.fmt.writeText(note!!); broken.part(k, v) }
            }
            assertArrayEquals("stopped inside the join of part $again", whole, broken.samples(), 0f)
        }
    }

    /** ⚠ An update between the kill and the next Run: the kept end is the older version's, without the 30 ms before the join. */
    @Test
    fun aJoinAnOlderVersionWasStoppedInIsMadeWhole() = clips { dir ->
        val whole = Clip(dir, "a").also { c -> c.part(0, each[0]); c.part(1, each[1]) }.samples()
        val c = Clip(dir, "b")
        c.part(0, each[0])
        val first = c.into.readBytes()
        val held = first.size / 8
        val end = first.copyOfRange(3200 * 8, first.size)
        AudioMux.tailOf(c.into).writeBytes(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(held.toLong()).array() + end)
        c.into.writeBytes(first.copyOf(3200 * 8) + ByteArray(end.size) { 1 } + ByteArray(800))
        c.part(1, each[1])
        assertArrayEquals(whole, c.samples(), 0f)
    }
}
