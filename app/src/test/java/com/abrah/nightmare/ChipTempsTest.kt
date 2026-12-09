package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ⭐ GitHub #78: the S25's sensor names (the `thermal` harness op, 2026-11-04) sorted into CPU, GPU and NPU. */
class ChipTempsTest {

    @Test
    fun theS25sZonesFallIntoTheirGroups() {
        assertEquals("cpu", ChipTemps.groupOf("cpu-0-3-1"))
        assertEquals("cpu", ChipTemps.groupOf("cpuss-1-0"))
        assertEquals("gpu", ChipTemps.groupOf("gpuss-5"))
        assertEquals("npu", ChipTemps.groupOf("nsphvx-0"))
        assertEquals("npu", ChipTemps.groupOf("nsphmx-3"))
        assertNull(ChipTemps.groupOf("battery"))
        assertNull(ChipTemps.groupOf("pm8550-bcl-lvl0"))
    }

    @Test
    fun aThresholdZoneIsNotAReading() {
        // ⚠ `cpu-hw-trip-0/1` sit at a constant 105 °C on the S25: as a group member they win every max and the readout
        // shows 105 °C whatever the chip does (2026-12-09). Pixel-style `cpu-limit`, `*-cool` and `virt` zones too.
        assertNull(ChipTemps.groupOf("cpu-hw-trip-0"))
        assertNull(ChipTemps.groupOf("cpu-hw-trip-1"))
        assertNull(ChipTemps.groupOf("cpu-limit"))
        assertNull(ChipTemps.groupOf("cpu-cool"))
        assertNull(ChipTemps.groupOf("virt-thermal"))
        assertEquals("cpu", ChipTemps.groupOf("cpu-1-0-1"))
    }

    @Test
    fun aSwitchedOffSensorIsNotAReading() {
        assertEquals(52.9f, ChipTemps.celsius("52900\n")!!, 0.01f)
        assertNull("mmw0 reads -273 when the modem is off", ChipTemps.celsius("-273000"))
        assertNull(ChipTemps.celsius("n/a"))
    }
}
