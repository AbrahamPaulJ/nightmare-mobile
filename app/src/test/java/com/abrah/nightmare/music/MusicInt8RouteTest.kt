package com.abrah.nightmare.music

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.music.MusicNode.Route
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ ACE-Step and YuE2 on the chips whose fp16 matrix unit is wrong (8s Gen 3, 8s Gen 4, 7 Gen 4, a failed self-test) is made on the NPU's INT8 unit,
 * and ACE-Step on the processor when that fails (`docs/MUSIC.md` §13; YuE2's two halves: [YueNotesTest]). A real 8s Gen 3 took 15 minutes for a 90 s song. Every other chip's launch
 * stays what it was.
 */
@RunWith(RobolectricTestRunner::class)
class MusicInt8RouteTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    private fun caps(soc: String, arch: Int, measured: Boolean = true) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = measured, soc = soc)
    private val gen8s = listOf(caps("SM8635", 73), caps("SM8735", 73), caps("SM7750", 73), caps("SM8635", 73, measured = false))
    private val good = listOf("SM8550" to 73, "SM7675" to 73, "SM7635" to 73, "SM8650" to 75, "SM8750" to 79, "SM8850" to 81).map { (s, a) -> caps(s, a) }
    private val import = MusicImports.idOf("my-ace.gguf")

    @After fun reset() {
        DeviceProbe.musicBadForTest(fp16 = false, int8 = false)
        DeviceProbe.hmxBadForTest(false)
        DeviceProbe.hmxI8BadForTest(false)
        app.getSharedPreferences("device_probe", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun aChipWithoutFp16MakesAceStepAndYue2InInt8AndNothingElse() {
        for (c in gen8s) {
            for (m in listOf(MusicNode.TURBO, MusicNode.YUE, import, null)) {
                assertTrue("$m on ${c.soc}", MusicNode.runsOn(m, c))
                assertEquals("$m on ${c.soc}", Route.INT8, MusicNode.routeOf(m, c))
            }
            assertFalse("covers have no INT8 kernels", MusicNode.coversOn(c))
            for (m in listOf(MusicNode.XL, MusicNode.FLASH)) {
                assertFalse("$m has not run in INT8: not offered on ${c.soc}", MusicNode.runsOn(m, c))
                assertEquals("$m on ${c.soc}", Route.CPU, MusicNode.routeOf(m, c))
            }
        }
    }

    @Test fun everyOtherChipKeepsItsLaunchAndItsKeptSongs() {
        for (c in good) {
            assertEquals(c.soc, Route.NPU, MusicNode.aceRoute(c))
            assertEquals("${c.soc}: its key", "", MusicNode.routeKey(c, MusicNode.aceRoute(c)))
        }
        assertEquals("nothing is added to its launch", emptyMap<String, String>(), MusicNode.routeEnv(int8 = false))
        assertEquals(mapOf("GGML_HEXAGON_HMX_I8ONLY" to "1"), MusicNode.routeEnv(int8 = true))
        for (c in listOf(caps("SM8975", 85), caps("SM8450", 69), null)) assertEquals("no skel, no v69 unit, unreadable", Route.CPU, MusicNode.aceRoute(c))
    }

    @Test fun aFailedTestTakesTheNextRoute() {
        val c = gen8s.first()
        DeviceProbe.musicBadForTest(fp16 = false, int8 = true)
        assertEquals("the music engine's INT8 test failed", Route.CPU, MusicNode.aceRoute(c))
        assertFalse("YuE2 is not made wholly on such a phone's processor: minutes for 10 s", MusicNode.runsOn(MusicNode.YUE, c))
        DeviceProbe.musicBadForTest(fp16 = false, int8 = false)
        DeviceProbe.hmxI8BadForTest(true)
        assertEquals("the picture engine's did", Route.CPU, MusicNode.aceRoute(c))
        DeviceProbe.hmxI8BadForTest(false)
        for (g in good) {
            DeviceProbe.musicBadForTest(fp16 = true, int8 = false)
            assertEquals("${g.soc}, fp16 wrong at the music engine's own test", Route.INT8, MusicNode.aceRoute(g))
            assertEquals("${g.soc}: YuE2 too", Route.INT8, MusicNode.routeOf(MusicNode.YUE, g))
            assertFalse("${g.soc}: its covers would be noise", MusicNode.coversOn(g))
            assertFalse("${g.soc}: a picture model keeps its NPU", g.ditNoHmx)
            DeviceProbe.musicBadForTest(fp16 = true, int8 = true)
            assertEquals(g.soc, Route.CPU, MusicNode.aceRoute(g))
        }
    }

    @Test fun theThreeRoutesKeepTheirSongsApart() {
        val c = gen8s.first()
        assertEquals(3, setOf("", MusicNode.routeKey(c, Route.INT8), MusicNode.routeKey(c, Route.CPU)).size)
        assertEquals("a song made on the processor before keeps its key's ending", "\u0000cpu", MusicNode.routeKey(c))
    }

    /** ⚠ The first five are the engine's own lines, from an S25 (2026-12-26, `LocalDream/music-int8-kit/out`). */
    @Test fun theEnginesOwnTestIsRead() {
        fun line(s: String) = "ggml-hex: HTP0 HMX $s"
        val ok8 = line("int8 self-test: ok, rel-err 0.0059, out/ref 1.000, max-err 0.132, q4_0 0.0059, q8_0 0.0058")
        val zeros = line("self-test: WRONG (zeros), rel-err 1.0000, out/ref 0.000, max-err 22")
        for (l in listOf(ok8, line("self-test: skipped (HMX_I8ONLY)"), "[DiT] Step 1/8", "ggml-hex: Hexagon Arch version v73, DMA64 disabled")) assertNull(l, MusicNode.wrongUnit(l, int8 = true))
        assertNull(MusicNode.wrongUnit(line("self-test: ok, rel-err 0.0003, out/ref 1.000, max-err 0.0102"), int8 = false))
        MusicNode.wrongUnit(zeros, int8 = false)!!.let { assertTrue(!it.int8 && it.remember) }
        assertNull("INT8 does not use that unit", MusicNode.wrongUnit(zeros, int8 = true))
        for (bad in listOf("WRONG, rel-err 0.0512", "NOT ROUTED")) MusicNode.wrongUnit(line("int8 self-test: $bad"), int8 = true)!!.let { assertTrue(bad, it.int8 && it.remember) }
        for (once in listOf("FAILED (compute)", "no buffer")) {
            assertFalse("$once: this song only", MusicNode.wrongUnit(line("int8 self-test: $once"), int8 = true)!!.remember)
            assertNull("$once: a normal launch goes on as it always did", MusicNode.wrongUnit(line("self-test: $once"), int8 = false))
        }
    }

    @Test fun aWrongUnitIsRememberedForMusicAlone() {
        val c = caps("SM8999", 81)
        DeviceProbe.recordMusicSelfTest(app, int8 = false, verdict = "WRONG (zeros)")
        assertEquals(Route.INT8, MusicNode.aceRoute(c))
        DeviceProbe.recordMusicSelfTest(app, int8 = true, verdict = "WRONG")
        DeviceProbe.musicBadForTest(fp16 = false, int8 = false)
        DeviceProbe.loadHmxVerdict(app)
        assertTrue("both are read back at the next start", DeviceProbe.musicHmxBad && DeviceProbe.musicI8Bad)
        assertFalse("the picture models' verdicts are their own", DeviceProbe.hmxBad || DeviceProbe.hmxI8Bad)
    }

    @Test fun theSongIsMadeWhateverTheTestsSay() = runBlocking {
        fun wrong(int8: Boolean) = MusicNode.UnitWrong(int8, "WRONG", true)
        suspend fun run(vararg stops: Exception?): Pair<List<Boolean>, Int> {
            val forced = ArrayList<Boolean>(); var told = 0
            assertEquals("song", MusicNode.routed({ told++ }) { cpu -> forced += cpu; stops.getOrNull(forced.size - 1)?.let { throw it }; "song" })
            return forced to told
        }
        assertEquals("a good phone launches once", listOf(false) to 0, run())
        assertEquals("fp16 wrong, then INT8", listOf(false, false) to 1, run(wrong(false)))
        assertEquals("INT8 wrong, then the processor", listOf(false, true) to 1, run(wrong(true)))
        assertEquals("both", listOf(false, false, true) to 2, run(wrong(false), wrong(true)))
        for (e in listOf(CancellationException("stop"), IllegalStateException("exit 1"))) {
            try { run(e); fail("$e was swallowed") } catch (x: IllegalStateException) { assertEquals(e.message, x.message) }
        }
    }

    @Test fun aCrashInInt8StillGivesTheSongButNotAfterAndroidEndedIt() {
        assertTrue(MusicNode.cpuRetry(Route.INT8, "the music engine stopped (ace-synth, exit 134): abort"))
        assertFalse("memory: the processor needs as much", MusicNode.cpuRetry(Route.INT8, "the music engine stopped (ace-synth, exit 137): "))
        for (r in listOf(Route.NPU, Route.CPU)) assertFalse("$r fails as it always did", MusicNode.cpuRetry(r, "exit 134"))
    }

    @Test fun theRunLogNamesTheRoute() {
        assertEquals("NPU INT8", MusicLog.where("HTP0", int8 = true))
        assertEquals("NPU", MusicLog.where("HTP0"))
        assertEquals("CPU", MusicLog.where("CPU", int8 = true))
        assertNotNull(MusicNode.INT8_STOPPED.takeIf { '\u2014' !in it })
    }
}
