package com.abrah.nightmare

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Security review, 2026-12-24: `dit_diagnose` adds the `KEY=VALUE` pairs of its argument to the engine's launch, and
 * the harness answers every holder of the DUMP permission, not the shell alone. A pair that named the loader's
 * variables, or a program or folder for the engine to start or load from, ran another app's code as this one. A fault
 * for a control is a switch ([injectable]): a number or a word.
 */
class InjectedSwitchTest {

    @Test
    fun aSwitchIsInjected() {
        assertTrue(injectable("NM_ANIMA_FFN_FUSED", "1"))
        assertTrue(injectable("GGML_HEXAGON_OPFUSION", "0"))
        assertTrue(injectable("NM_DIT_FLOW_SHIFT", "3.0"))
        assertTrue(injectable("GGML_HEXAGON_OPFILTER", "MUL_MAT,ADD"))
        // What the Diagnose legs themselves set is a switch too.
        assertTrue(injectable("NM_DIT_BACKEND", BlankDiagnosis.CPU_ALL))
    }

    @Test
    fun theLoadersVariablesAreRefused() {
        assertFalse(injectable("LD_PRELOAD", "libother.so"))
        assertFalse(injectable("LD_LIBRARY_PATH", "lib"))
        assertFalse(injectable("LD_PRELOAD", "/data/app/another.app/lib/arm64/libother.so"))
    }

    @Test
    fun aValueWithAPathInItIsRefused() {
        // A program the engine starts, the linker it starts it through, a folder it loads from, a file it writes.
        assertFalse(injectable("NM_ANIMA_EXTERN", "/data/app/another.app/lib/arm64/libother.so"))
        assertFalse(injectable("NM_MOSS_LINKER", "/system/bin/linker64"))
        assertFalse(injectable("NM_MOSS_QNN_DIR", "/sdcard/Download"))
        assertFalse(injectable("SD_DUMP_LATENT", "/sdcard/Download/latent.bin"))
        assertFalse(injectable("NM_WAN_EXTERN", "../wanrun"))
    }

    @Test
    fun aNameThatIsNoSwitchIsRefused() {
        assertFalse(injectable("", "1"))
        assertFalse(injectable("nm_lower", "1"))
        assertFalse(injectable("NM ANIMA", "1"))
        assertFalse(injectable("1NM", "1"))
    }
}
