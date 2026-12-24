package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * ⭐ Security review, 2026-12-24: the harness's two sideload ops install native code (the DiT engine, the 8 Gen 1 route's
 * runners) from a zip named by the op's argument. With `../` in the name the zip came from wherever the app can read,
 * the public folders included, where any app can put a file; and the harness answers every holder of the DUMP
 * permission, not the shell alone. The name is a plain file name in the app's own external files folder ([sideloadName]).
 */
class SideloadNameTest {

    @Test
    fun aSideloadTakesAPlainNameOrTheOpsOwn() {
        assertEquals("hexanima-test.zip", sideloadName(null, "hexanima-test.zip"))
        assertEquals("hexanima-test.zip", sideloadName("  ", "hexanima-test.zip"))
        assertEquals("hexanima-orig.zip", sideloadName("hexanima-orig.zip", "hexanima-test.zip"))
        assertEquals("dit engine 2.zip", sideloadName(" dit engine 2.zip ", "dit-engine-test.zip"))
    }

    @Test
    fun aNameWithAFolderInItIsRefused() {
        val refused = listOf(
            "../../../Download/x.zip", "../x.zip", "sub/x.zip", "/sdcard/Download/x.zip", "..", ".", "a\\b.zip", "x.zip\u0000.png",
        )
        for (name in refused) assertNull(name, sideloadName(name, "dit-engine-test.zip"))
    }
}
