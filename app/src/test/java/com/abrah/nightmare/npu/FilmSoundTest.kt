package com.abrah.nightmare.npu

import android.media.MediaFormat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowMediaExtractor
import org.robolectric.shadows.util.DataSource

/**
 * ⭐ The sound of a film made of a clip and the one that continues it ([FilmSound]): at 24 pictures a second and 2,400 sound frames a second one
 * picture is 100 of them. The film so far has 12 pictures and the part 5, so the film has 16: the part begins at 1,100 and it ends at 1,600.
 */
@RunWith(RobolectricTestRunner::class)
class FilmSoundTest {
    private val dir = java.nio.file.Files.createTempDirectory("filmsound").toFile()
    private val said = mutableListOf<String>()
    private val out = File(dir, "out.wav")

    @After
    fun clean() { dir.deleteRecursively() }

    private fun us(pictures: Int) = pictures * 1_000_000L / 24

    /** A soundtrack file as the engine writes it: [frames] of [v] (frame, channel). */
    private fun nma1(name: String, frames: Int, rate: Int = 2400, channels: Int = 2, v: (Int, Int) -> Float): File {
        val b = ByteBuffer.allocate(20 + frames * channels * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("NMA1".toByteArray()).putInt(rate).putInt(channels).putLong(frames.toLong())
        for (i in 0 until frames) for (c in 0 until channels) b.putFloat(v(i, c))
        return File(dir, name).apply { writeBytes(b.array()) }
    }

    private fun track(name: String, frames: Int, rate: Int = 2400, channels: Int = 2, v: (Int, Int) -> Float) =
        FilmSound.nma1(nma1(name, frames, rate, channels, v))!!

    private fun lay(old: FilmSound.Track?, next: FilmSound.Track?) = FilmSound.lay(old, next, us(11), us(1), us(16), out)

    private class Heard(val rate: Int, val channels: Int, val samples: ShortArray) {
        val frames get() = samples.size / channels
        fun at(i: Int, c: Int = 0) = samples[i * channels + c] / 32767f
    }

    private fun hear(f: File = out): Heard {
        val t = FilmSound.wav(f)!!
        val b = ByteBuffer.wrap(f.readBytes(), 44, (f.length() - 44).toInt()).slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return Heard(t.rate, t.channels, ShortArray(b.remaining()).also { b.get(it) })
    }

    @Test
    fun bothSoundsAreLaidEachAtItsOwnPictures() {
        assertTrue(lay(track("a", 1200) { i, _ -> 0.5f * i / 1200 }, track("b", 500) { i, _ -> -0.5f * i / 500 }))
        val s = hear()
        assertEquals("as long as the film", 1600, s.frames)
        for (i in listOf(0, 600, 1099)) assertEquals(0.5f * i / 1200, s.at(i), 1e-4f)
        // One picture of both: the old one goes out in a straight line, the new one is whole after 3 ms.
        for (i in listOf(8, 50, 99)) assertEquals(0.5f * (1100 + i) / 1200 * (1 - i / 99f) - 0.5f * i / 500, s.at(1100 + i, 1), 1e-4f)
        for (i in listOf(100, 300, 499)) assertEquals(-0.5f * i / 500, s.at(1100 + i), 1e-4f)
    }

    @Test
    fun onlyTheFirstHasSound() {
        assertTrue(lay(track("a", 1200) { _, _ -> 0.5f }, null))
        val s = hear()
        assertEquals(1600, s.frames)
        assertEquals(0.5f, s.at(1099), 1e-4f)
        assertTrue("silence after it", (1200 until 1600).all { s.at(it) == 0f })
    }

    @Test
    fun onlyTheSecondHasSound() {
        assertTrue(lay(null, track("b", 500) { _, _ -> 0.5f }))
        val s = hear()
        assertEquals(1600, s.frames)
        assertTrue("silence before it", (0 until 1100).all { s.at(it) == 0f })
        assertEquals("whole from its first picture", 0.5f, s.at(1100), 1e-4f)
        assertEquals(0.5f, s.at(1599), 1e-4f)
    }

    @Test
    fun neitherHasSoundMakesNothing() {
        assertFalse(lay(null, null))
        assertFalse(out.exists())
    }

    @Test
    fun aShorterSoundIsFilledAndALongerOneCut() {
        // 8 of 1,200 short, as MiniMax H3's 25 ms steps make it, and 8 too many.
        assertTrue(lay(track("a", 1000) { _, _ -> 0.5f }, track("b", 508) { _, _ -> -0.5f }))
        var s = hear()
        assertEquals(1600, s.frames)
        assertTrue((1000 until 1100).all { s.at(it) == 0f })
        assertEquals("not moved up into the gap", -0.5f, s.at(1100), 1e-4f)
        out.delete()
        // An old sound far past its pictures stops with them.
        assertTrue(lay(track("a", 5000) { _, _ -> 0.5f }, track("b", 100) { _, _ -> 0f }))
        s = hear()
        assertEquals(1600, s.frames)
        assertTrue((1200 until 1600).all { s.at(it) == 0f })
    }

    @Test
    fun differentRatesAndChannelsBecomeOne() {
        assertTrue(lay(track("a", 600, rate = 1200, channels = 1) { i, _ -> i / 1200f }, track("b", 500) { _, c -> if (c == 0) 0.25f else -0.5f }))
        val s = hear()
        assertEquals(2400 to 2, s.rate to s.channels)
        assertEquals(1600, s.frames)
        for (i in listOf(0, 1, 501, 1098)) for (c in 0..1) assertEquals("the same moment, on both sides", i / 2400f, s.at(i, c), 1e-4f)
        assertEquals(0.25f, s.at(1500, 0), 1e-4f)
        assertEquals(-0.5f, s.at(1500, 1), 1e-4f)
        // The other way round: the part is the slower one.
        out.delete()
        assertTrue(lay(track("c", 1200) { _, _ -> 0f }, track("d", 250, rate = 1200, channels = 1) { i, _ -> i / 1200f }))
        assertEquals(301 / 2400f, hear().at(1401, 1), 1e-4f)
    }

    @Test
    fun aLongSoundIsWholeAcrossTheBlocksItIsReadIn() {
        fun v(i: Int, c: Int) = ((i * 7 + c * 3) % 1000) / 1000f
        assertTrue(FilmSound.lay(track("a", 30_000, channels = 2, v = ::v), null, us(300), 0L, us(300), out))
        val s = hear()
        assertEquals(30_000, s.frames)
        for (i in 0 until 30_000) for (c in 0..1) assertEquals(v(i, c), s.at(i, c), 1e-4f)
    }

    /** ⭐ A MiniMax H3 clip begins with near silence: the room from before the join goes on under it ([JoinTone]). */
    @Test
    fun theRoomGoesOnWhereAnH3ClipContinuesTheFilm() {
        val r = java.util.Random(1)
        fun room() = (r.nextGaussian() * 0.003).toFloat()
        val rate = 9600
        val old = track("a", rate / 2, rate) { _, _ -> room() }
        val next = track("b", rate, rate) { i, _ -> if (i < rate / 5) 0f else room() }
        assertTrue(FilmSound.lay(old, next, us(11), us(1), us(35), out))
        val s = hear()
        assertEquals("as long as the film", rate * 35 / 24, s.frames)
        fun level(from: Int) = kotlin.math.sqrt((from until from + 480).sumOf { s.at(it).toDouble().let { v -> v * v } } / 480)
        // The hole after the old sound has gone: 42 to 200 ms after the join.
        for (k in 0..2) assertEquals(0.003, level(rate * 11 / 24 + 410 + k * 480), 0.0009)
        // Alone, without a film before it, its start stays as it is.
        out.delete()
        assertTrue(FilmSound.lay(null, next, us(11), us(1), us(35), out))
        val alone = hear()
        assertTrue((4410 until 4410 + 1900).all { alone.at(it) == 0f })
    }

    private fun joined(film: Int, part: Int) = FilmJoin.Joined(film - 1 + part, true, us(film - 1), us(1), us(film - 1 + part))

    private fun put(
        film: File, prev: File, part: File, j: FilmJoin.Joined = joined(12, 5), stopped: Boolean = false,
        decode: (File, File) -> Boolean = { c, _ -> error("read ${c.name} back from its video") },
        mux: (File, File, (String) -> Unit) -> Boolean = { _, _, _ -> true },
    ) = FilmSound.put(film, prev, part, j, { stopped }, { said += it }, decode, mux)

    private fun clip(name: String, sound: File? = null) = File(dir, name).apply { writeText("pictures"); FilmSound.keep(this, sound) { said += it } }

    /** ⚠ Read back from the MP4 at each join, the first clip's sound came the encoder's start-up later every time. */
    @Test
    fun theFirstClipsSoundStaysWhereItIsThroughALongChain() {
        var film = clip("c0.mp4", nma1("s0", 1200) { i, _ -> if (i == 700) 1f else 0f })
        var pictures = 12
        for (k in 1..5) {
            val part = clip("c$k.mp4", nma1("s$k", 500) { i, _ -> if (i == 300) 1f else 0f })
            val next = File(dir, "f$k.mp4")
            assertTrue(put(next, film, part, joined(pictures, 5)))
            film = next
            pictures += 4
        }
        val s = hear(FilmSound.keptOf(film))
        assertEquals("as long as the pictures", pictures * 100, s.frames)
        assertEquals(listOf(700) + (0 until 5).map { 1100 + 400 * it + 300 }, (0 until s.frames).filter { s.at(it) > 0.5f })
        assertEquals("nothing left over", emptyList<String>(), dir.list()!!.filter { it.startsWith("wan_") })
        assertEquals(emptyList<String>(), said)
    }

    private fun withTrack(f: File) = ShadowMediaExtractor.addTrack(
        DataSource.toDataSource(f.absolutePath), MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 2400, 2), ByteArray(4),
    )

    /** Keep audio: the sound is only in the video file, so it is decoded. */
    @Test
    fun aSoundThatIsOnlyInTheVideoIsReadFromIt() {
        val prev = clip("motion.mp4").also { withTrack(it) }
        val part = clip("silent.mp4")
        assertTrue(FilmSound.of(prev))
        assertFalse(FilmSound.of(part))
        val film = File(dir, "f.mp4")
        assertTrue(put(film, prev, part, decode = { c, wav ->
            assertEquals(prev, c)
            FilmSound.lay(track("m", 1200) { _, _ -> 0.5f }, null, Long.MAX_VALUE, 0L, us(12), wav)
        }))
        assertEquals(0.5f, hear(FilmSound.keptOf(film)).at(500), 1e-4f)
        assertEquals(1600, hear(FilmSound.keptOf(film)).frames)
    }

    @Test
    fun aSoundThatCannotBeReadNeverCostsTheFilm() {
        val prev = clip("motion.mp4").also { withTrack(it) }
        val film = clip("f.mp4")
        // The other clip's sound is still there.
        assertTrue(put(film, prev, clip("b.mp4", nma1("b", 500) { _, _ -> 0.5f }), decode = { _, _ -> false }))
        assertTrue(said.toString(), said.single().contains("motion.mp4"))
        assertEquals(0.5f, hear(FilmSound.keptOf(film)).at(1500), 1e-4f)
        // Neither: the film as it was, and nothing thrown.
        assertFalse(put(film, prev, clip("silent.mp4"), decode = { _, _ -> false }))
        assertFalse(put(film, prev, clip("silent.mp4"), decode = { _, _ -> throw java.io.IOException("no space left") }))
        assertTrue(said.toString(), said.last().contains("no space left"))
        assertFalse(put(film, clip("a.mp4", nma1("a", 1200) { _, _ -> 0.5f }), clip("silent.mp4"), mux = { _, _, _ -> false }))
        assertEquals("pictures", film.readText())
        assertEquals("nothing left over", emptyList<String>(), dir.list()!!.filter { it.startsWith("wan_") })
    }

    @Test
    fun aCancelIsACancel() {
        val a = clip("a.mp4", nma1("a", 1200) { _, _ -> 0.5f })
        assertThrows(CancellationException::class.java) { put(File(dir, "f.mp4"), a, clip("b.mp4"), stopped = true) }
        assertEquals(emptyList<String>(), dir.list()!!.filter { it.startsWith("wan_") })
    }

    @Test
    fun aClipMadeAgainWithoutSoundKeepsNoneOfTheOldOne() {
        val a = clip("a.mp4", nma1("a", 1200) { _, _ -> 0.5f })
        assertTrue(FilmSound.of(a))
        FilmSound.keep(a, null) { said += it }
        assertFalse(FilmSound.of(a))
        FilmSound.keep(a, File(dir, "junk").apply { writeText("not a soundtrack at all, only text") }) { said += it }
        assertFalse(FilmSound.of(a))
    }

    @Test
    fun aSilentFilmKeepsItsNameAndOneWithSoundGetsANewOne() {
        val a = File(dir, "a.mp4")
        val b = File(dir, "b.mp4")
        assertEquals("a.mp4\u0000b.mp4", FilmSound.keyOf(a, b, sound = false))
        assertNotEquals(FilmSound.keyOf(a, b, sound = false), FilmSound.keyOf(a, b, sound = true))
        // ⭐ A silent one whose pictures had another rate played at the wrong speed: made again too.
        assertEquals(3, listOf(FilmSound.keyOf(a, b, false), FilmSound.keyOf(a, b, true), FilmSound.keyOf(a, b, false, otherRate = true)).toSet().size)
    }

    /** ⚠ Encoded again at 32 a second, a film of 24 played a third too fast: its sound could not have stayed with it. */
    @Test
    fun aFilmEncodedAgainAtAnotherRateKeepsItsSpeed() {
        val at24 = List(49) { it * 1_000_000L / 24 }
        assertArrayEquals("its own rate: every picture once, without the last", IntArray(48) { it }, FilmJoin.pictures(at24, 24))
        val at32 = FilmJoin.pictures(at24, 32)
        assertEquals("two seconds stay two seconds", 64, at32.size)
        assertEquals(listOf(0, 0, 1, 2, 3, 3, 4, 5), at32.take(8))
        assertEquals(47, at32.last())
    }
}
