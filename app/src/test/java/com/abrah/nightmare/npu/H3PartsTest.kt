package com.abrah.nightmare.npu

import com.abrah.nightmare.DitEngine
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ MiniMax H3's parts that go on from latents ([WanParts.HELD]): their length, their sound, the marker. No Android in it; the whole run is [ClipRunTest]. */
class H3PartsTest {

    private val rate = 48_000

    /** The engine's sound for [frames]: steps of 25 ms, `lround(frames * 40 / 24)` of them. */
    private fun soundOf(frames: Int) = Math.round(frames * 40.0 / 24).toInt() * rate / 40

    /** [n] parts of [frames] of ONE long sound, each beginning where the engine takes it from: the last 5 frames' step of the part before. */
    private fun parts(n: Int, frames: Int, sound: (Int) -> Float): List<FloatArray> {
        val step = Math.round((frames - WanParts.HELD) * 40.0 / 24).toInt() * rate / 40
        return List(n) { k -> FloatArray(soundOf(frames)) { i -> sound(k * step + i) } }
    }

    private class Film(val dir: File, name: String, val rate: Int, val frames: Int) {
        val into = File(dir, "$name.audio")
        val fmt = File(dir, "$name.fmt")

        fun part(k: Int, v: FloatArray) {
            val b = ByteBuffer.allocate(20 + v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            b.put("NMA1".toByteArray()).putInt(rate).putInt(1).putLong(v.size.toLong())
            v.forEach { b.putFloat(it) }
            val first = if (k == 0) 0 else WanParts.filmFrames(k, frames, goesOn = true) - WanParts.HELD
            AudioMux.appendPart(File(dir, "part.pcm").apply { writeBytes(b.array()) }, into, fmt, first, 24, k, again = if (k == 0) 0 else WanParts.HELD)
        }

        fun samples(): FloatArray = ByteBuffer.wrap(into.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also { b.get(it) } }
    }

    private fun films(run: (File) -> Unit) {
        val dir = java.nio.file.Files.createTempDirectory("h3held").toFile()
        try { run(dir) } finally { dir.deleteRecursively() }
    }

    private fun hum(i: Int) = 0.5f * sin(i * 2 * PI * 220 / rate).toFloat()

    @Test
    fun aLaterPartAddsFiftyOneFramesNotFiftyFive() {
        assertEquals(260, WanParts.filmFrames(5, 56, goesOn = true))
        assertEquals(276, WanParts.filmFrames(5, 56, goesOn = false))
        assertEquals(56, WanParts.filmFrames(1, 56, goesOn = true))
    }

    /** ⭐ Both parts hold the same sound: at a join of the default length nothing is louder, quieter or late. */
    @Test
    fun theSharedSoundIsHeardOnce() = films { dir ->
        val f = Film(dir, "a", rate, 56)
        val ps = parts(5, 56, ::hum)
        ps.forEachIndexed { k, v -> f.part(k, v) }
        val s = f.samples()
        assertEquals("the last part's own end", 4 * 51 * rate / 24 + soundOf(56), s.size)
        for (i in s.indices) assertEquals("sample $i", hum(i), s[i], 2e-6f)
    }

    /** ⭐ The old sound stays until 50 ms before the end of the shorter of sound and pictures, then goes over in a straight line. */
    @Test
    fun theOldSoundStaysUntilFiftyMsBeforeItsEnd() = films { dir ->
        // 56 frames: the sound ends 8.3 ms before the pictures. 73: after them, and what is longer than the pictures is cut.
        for (frames in listOf(56, 73)) {
            val f = Film(dir, "k$frames", rate, frames)
            f.part(0, FloatArray(soundOf(frames)) { 1f })
            f.part(1, FloatArray(soundOf(frames)))
            val s = f.samples()
            val over = minOf(soundOf(frames), frames * rate / 24)
            for (i in 0 until over - 2400) assertEquals("$frames, $i", 1f, s[i], 0f)
            for (i in over - 2400 until over) assertEquals("$frames, $i", 1 - (i - (over - 2400) + 0.5f) / 2400, s[i], 1e-5f)
            for (i in over until s.size) assertEquals("$frames, $i", 0f, s[i], 0f)
        }
    }

    /** ⚠ The held sound begins at a step of 25 ms, 1,425.0 ms at 39 frames, not at frame 34 (1,416.7 ms). */
    @Test
    fun theSoundIsLaidByTheEnginesStep() = films { dir ->
        assertEquals(1425L * 48, AudioMux.heldStart(34, 24, rate))
        assertEquals(2125L * 48, AudioMux.heldStart(51, 24, rate))
        val f = Film(dir, "a", rate, 39)
        parts(2, 39, ::hum).forEachIndexed { k, v -> f.part(k, v) }
        val s = f.samples()
        for (i in s.indices) assertEquals("sample $i", hum(i), s[i], 2e-6f)
    }

    /** ⚠ Ten parts of every length: each part's sound is within one frame's half of its own pictures, in the last part too. */
    @Test
    fun tenPartsStayInStepWithTheirPictures() = films { dir ->
        for (frames in listOf(22, 39, 56, 73)) {
            val f = Film(dir, "k$frames", rate, frames)
            // A click in each part's 11th frame.
            repeat(10) { k -> f.part(k, FloatArray(soundOf(frames)) { i -> if (i == 10 * rate / 24) 0.7f else 0f }) }
            val s = f.samples()
            val heard = s.indices.filter { s[it] == 0.7f }
            assertEquals(10, heard.size)
            heard.forEachIndexed { k, at ->
                val ms = 1000.0 * at / rate - 1000.0 * (k * (frames - WanParts.HELD) + 10) / 24
                assertTrue("$frames frames, part ${k + 1}: $ms ms", abs(ms) < 12.6)
            }
        }
    }

    @Test
    fun aRunStoppedAnywhereInAJoinGivesTheSameFilm() = films { dir ->
        val ps = List(3) { p -> FloatArray(soundOf(39)) { i -> 0.5f * sin((i + 137 * p) * 0.07f) } }
        val whole = Film(dir, "a", rate, 39).also { f -> ps.forEachIndexed { k, v -> f.part(k, v) } }.samples()
        for (again in 0..2) {
            val f = Film(dir, "b$again", rate, 39)
            ps.forEachIndexed { k, v ->
                val note = f.fmt.takeIf { it.isFile }?.readText()
                f.part(k, v)
                if (k == again) {
                    f.part(k, v)
                    if (note == null) f.fmt.delete() else f.fmt.writeText(note)
                    f.part(k, v)
                }
            }
            assertArrayEquals("part ${again + 1} joined three times", whole, f.samples(), 0f)
        }
    }

    /** ⚠ A part before that had no sound: silence, then the new one from its own start. */
    @Test
    fun aPartAfterASilentOneBeginsAtItsPlace() = films { dir ->
        val f = Film(dir, "a", rate, 56)
        f.part(1, FloatArray(soundOf(56)) { 0.3f })
        val s = f.samples()
        assertEquals(0f, s[2125 * 48 - 1], 0f)
        assertEquals(0.3f, s[2125 * 48], 0f)
    }

    private fun latents(w: Int, h: Int, steps: Int, sound: Int): ByteArray =
        ByteBuffer.allocate(36 + 4 * (w * h * steps * 24 + sound * 64)).order(ByteOrder.LITTLE_ENDIAN)
            .put("NMH3".toByteArray()).putInt(1).putInt(w).putInt(h).putInt(steps).putInt(24).putInt(sound).putInt(56).putInt(24).array()

    @Test
    fun aFileOfLatentsIsWholeOrNothing() = films { dir ->
        val f = File(dir, "x.lat")
        assertFalse("not there", ClipFrames.latentsWhole(f))
        // The two sizes the card measured.
        for ((bytes, size) in listOf(latents(32, 32, 7, 37) to 697_636, latents(60, 34, 7, 36) to 1_380_132)) {
            assertEquals(size, bytes.size)
            f.writeBytes(bytes)
            assertTrue(ClipFrames.latentsWhole(f))
            f.writeBytes(bytes.copyOf(size - 1)); assertFalse("cut", ClipFrames.latentsWhole(f))
            f.writeBytes(bytes.copyOf(size + 4)); assertFalse("too long", ClipFrames.latentsWhole(f))
            f.writeBytes(ByteArray(size)); assertFalse("zeros, as after a power cut", ClipFrames.latentsWhole(f))
        }
        f.writeBytes(ByteArray(10)); assertFalse(ClipFrames.latentsWhole(f))
    }

    @Test
    fun theMarkerNamesThePartWhoseLatentsAreKept() = films { dir ->
        val marker = File(dir, "wan_k.parts")
        val raw = File(dir, "wan_k.nmv").apply { writeBytes(ByteArray(20 + 100 * 20)) }
        fun at(text: String, there: Set<Int>?) =
            ClipFrames.resume(marker.apply { writeText(text) }, raw, 3, 20, 20, there?.let { t -> { part: Int -> part in t } })
        assertEquals(2 to 90, at("2 90 2", setOf(2)))
        assertNull("its latents are gone", at("2 90 2", setOf(1)))
        assertNull("they are another part's", at("2 90 1", setOf(1, 2)))
        assertNull("too few frames", at("2 101 2", setOf(2)))
        assertEquals("only the encode is left", 3 to 100, at("3 100 3", emptySet()))
        // The two ways never read each other's.
        assertNull(at("2 90", setOf(2)))
        assertNull(at("2 90 2", null))
        assertEquals(2 to 90, at("2 90", null))
    }

    @Test
    fun onlyTheNamedPartsLatentsStay() = films { dir ->
        for (n in listOf("wan_k_p1.lat", "wan_k_p2.lat", "wan_k_p3.lat.part", "wan_k_p2.nmv", "wan_other_p1.lat")) File(dir, n).writeText("x")
        ClipFrames.dropLatents(dir, "k", but = 2)
        assertEquals(listOf("wan_k_p2.lat", "wan_k_p2.nmv", "wan_other_p1.lat"), dir.list()!!.sorted())
        ClipFrames.dropLatents(dir, "k")
        assertEquals(listOf("wan_k_p2.nmv", "wan_other_p1.lat"), dir.list()!!.sorted())
    }

    /** ⭐ Keep colours has something to do in parts, but not where they go on from latents. */
    @Test
    fun keepColoursHasNothingToDoWhereAPartGoesOn() {
        assertFalse(WanParts.holds(H3Node.name, 3, picture = true, goesOn = true))
        assertTrue(WanParts.holds(H3Node.name, 3, picture = true, goesOn = false))
        assertTrue(WanParts.goesOn(H3Node.name, engine = 113))
        assertFalse(WanParts.goesOn(H3Node.name, engine = 112))
        assertFalse(WanParts.goesOn(WanVideoNode.name, engine = 113))
    }

    /** ⚠ The page reads the engine's interface off the pinned release's name: a name without it would bring the switch back. */
    @Test
    fun everyPinnedEngineNamesItsInterface() {
        val urls = Regex("https://[^\"]+/dit-engine-[^\"]+\\.zip").findAll(File("src/main/java/com/abrah/nightmare/DitEngine.kt").readText()).map { it.value }.toList()
        assertEquals("$urls", 4, urls.size)
        // ⚠ Not one number for all: `dit/301` is in the NPU engine alone, and the backend asks for its own interface, then for the oldest.
        val header = File("../backend/src/DitEngine.h").readText()
        fun said(name: String) = Regex("#define $name (\\d+)").find(header)!!.groupValues[1].toInt()
        val newest = said("DIT_ENGINE_ABI_VERSION")
        val spoken = said("DIT_ENGINE_ABI_OLDEST")..newest
        urls.forEach { assertTrue("$it: the backend speaks $spoken", DitEngine.interfaceOf(it) in spoken) }
        assertEquals("the NPU engine and its build for older cores are the backend's own", listOf(newest, newest), urls.filter { "-gpu" !in it }.map { DitEngine.interfaceOf(it) })
    }
}
