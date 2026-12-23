package com.abrah.nightmare

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Audit A03-3: a picture that was not enlarged (no upscaler installed) is not the fix's base for the next Run. */
class FixBaseMemoTest {

    @After fun clean() = SdSampler.forgetBases()

    @Test
    fun aPictureTheRunWouldNotCacheIsNotRemembered() {
        SdSampler.remember("plain", Value.Image("a", 8, 8), uncacheable = true)
        assertFalse(SdSampler.remembers("plain"))
        SdSampler.remember("whole", Value.Image("b", 8, 8), uncacheable = false)
        assertTrue(SdSampler.remembers("whole"))
    }
}
