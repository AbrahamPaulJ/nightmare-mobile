package com.abrah.nightmare

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Review round four: Settings showed "NPU for Anima, MOSS and Wan" on every known chip below v73, and the route it
 * switches exists on the 8 Gen 1 and 8+ Gen 1 only ([HexAnima.SOCS]). An 888, a 7+ Gen 2 and a phone known not to be a
 * Snapdragon got a switch that did nothing, under a line that said the three models run on the NPU "on this chip". It is
 * shown where the route exists ([HexAnima.switchShown]): a control that does nothing is not shown.
 * ⚠ ...and a phone that loses the switch runs as it did, whatever it had stored: nothing reads it off the route.
 */
class HexAnimaSwitchTest {

    private fun tabled(soc: String, arch: Int) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = false, soc = soc)

    /** HexAnima's two chips. */
    private val gen1 = listOf(tabled("SM8450", 69), tabled("SM8475", 69))

    /** The phones that lose the switch: an 888, a measured 7+ Gen 2, a chip known not to be a Snapdragon. */
    private val lost = listOf(
        tabled("SM8350", 68),
        DeviceProbe.Caps(arch = 69, vtcmMb = 4, measured = true, soc = "SM7475"),
        DeviceProbe.Caps(arch = DeviceProbe.FLOOR_ARCH, vtcmMb = 2, measured = false, soc = "MT6989", qualcomm = false),
    )

    @After
    fun reset() {
        Prefs.v69Npu = true
        Prefs.hexAnimaForce = false
    }

    @Test
    fun theSwitchIsShownOnlyWhereTheRouteExists() {
        for (c in gen1) assertTrue(c.soc, HexAnima.switchShown(c))
        for (c in lost) {
            // ⚠ The control: these are the phones that were shown it.
            assertTrue("${c.soc} was shown it", BackendProcess.belowDitNpu(c))
            assertFalse(c.soc, HexAnima.switchShown(c))
        }
        // From v73 up and on a chip nobody knows it was never shown, and is not now.
        assertFalse(HexAnima.switchShown(tabled("SM8550", 73)))
        assertFalse(HexAnima.switchShown(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")))
        assertFalse(HexAnima.switchShown(DeviceProbe.Caps(arch = DeviceProbe.FLOOR_ARCH, vtcmMb = 2, measured = false, soc = "")))
    }

    /** ⭐ What "exactly as before" rests on: off the route nothing follows the stored switch, on or off. */
    @Test
    fun aPhoneThatLosesTheSwitchRunsAsItDid() {
        val models = listOf("anima_turbo_1_1", HexAnima.MOSS_ID, HexAnima.WAN_ID).map { ModelCatalog.byId(it)!! }
        for (c in lost) {
            val routes = listOf(true, false).map { stored ->
                Prefs.v69Npu = stored
                assertFalse("${c.soc}, stored $stored", HexAnima.routeOn(c))
                for (m in models) {
                    assertFalse("${m.id} on ${c.soc}, stored $stored", HexAnima.wants(m, c))
                    assertFalse("${m.id} on ${c.soc}, stored $stored", DitRoute.hexAnima(m, c))
                }
                models.map { com.abrah.nightmare.ui.routeOf(it, c) }
            }
            assertEquals("${c.soc}: each model on the same route with the switch stored on or off", routes[0], routes[1])
        }
        // ⚠ The control: where the switch is shown, it decides.
        for (c in gen1) {
            Prefs.v69Npu = true
            assertTrue(c.soc, HexAnima.routeOn(c))
            Prefs.v69Npu = false
            assertFalse(c.soc, HexAnima.routeOn(c))
        }
    }

    /** ⚠ Settings is Compose: that the switch's card is drawn by this rule is read from the source, as `LocaleParityTest` reads that file. */
    @Test
    fun settingsDrawsTheSwitchByThatRule() {
        val ui = File("src/main/java/com/abrah/nightmare/ui/SettingsScreen.kt").readText().replace("\r\n", "\n")
        val row = ui.indexOf("stringResource(R.string.dit_v69_npu)")
        assertTrue("the switch is in Settings", row > 0)
        val card = ui.substring(ui.lastIndexOf("\n", ui.lastIndexOf("StudioCard {", row)) + 1, row)
        assertTrue("its card is drawn where HexAnima.switchShown says: $card", "if (com.abrah.nightmare.HexAnima.switchShown(" in card)
        assertFalse("no second rule for it", "belowDitNpu" in ui)
    }

    /**
     * ⭐ "Runs as it did", kept true for the whole app: every read of the stored switch sits behind the route's chip test
     * ([HexAnima.chip]) or a launch that took the route ([BackendProcess.launchedHexAnima]). ⚠ A new read that a chip
     * without the route reaches makes the switch do something there: Settings then has to show it there again.
     */
    @Test
    fun nothingReadsTheStoredSwitchOffTheRoute() {
        val main = File("src/main/java")
        assertTrue("sources not found from ${File(".").absolutePath}", main.isDirectory)
        val reads = main.walk().filter { it.isFile && it.extension == "kt" }.toList().flatMap { f ->
            f.readLines().map { it.trim() }
                // ⚠ A comment's `[Prefs.v69Npu]` points at it and reads nothing.
                .filter { "Prefs.v69Npu" in it.replace("[Prefs.v69Npu]", "") }
                .map { f.name to it }
        }
        // ⚠ The control: a scan that finds nothing would pass for the wrong reason.
        assertTrue("found only ${reads.size} reads of the switch; is the scan broken?", reads.size >= 5)
        val offTheRoute = reads.filterNot { (file, line) ->
            "chip(caps)" in line || "BackendProcess.launchedHexAnima" in line ||
                // The harness's status line prints it.
                (file == "HarnessOps.kt" && line.startsWith("\"hexanima: switch="))
        }
        assertEquals("a read of the switch that a chip without the route reaches", emptyList<Pair<String, String>>(), offTheRoute)
    }
}
