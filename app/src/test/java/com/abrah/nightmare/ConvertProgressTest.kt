package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ The download bar while a file is converted on the phone ([ModelInstaller.convertedShare]). It multiplied two byte counts, which
 * passes 2^63 for a source of several GB: Anima 2.9B's card read "-2358 of 6573 MB", its bar empty, from half way through the conversion.
 * ⚠ The converter counts what it WRITES (3.2 GB for Anima 2.9B), the bar counts the download (5.8 GB).
 */
@RunWith(RobolectricTestRunner::class)
class ConvertProgressTest {

    private val converted = ModelCatalog.all.flatMap { spec -> spec.files.filter { it.convert != null }.map { spec.id to it } }

    @Test
    fun theReportedMoment() {
        // 1,736 MB of 3,013 written: what gave -2358 MB.
        assertEquals(3_210L, ModelInstaller.convertedShare(1_820_100_000L, 3_159_131_808L, 5_843_204_206L) shr 20)
    }

    @Test
    fun everyConvertedDownloadGoesFromNothingToItsWholeSource() {
        assertTrue("Anima, Anima 2.9B and Iris are converted: ${converted.map { it.first }}", converted.size >= 4)
        for ((id, f) in converted) {
            var last = 0L
            for (i in 0..200) {
                val at = ModelInstaller.convertedShare(f.bytes / 200 * i, f.bytes, f.sourceBytes)
                assertTrue("$id at $i of 200: $at after $last, of ${f.sourceBytes}", at in last..f.sourceBytes)
                last = at
            }
            assertEquals(id, f.sourceBytes, ModelInstaller.convertedShare(f.bytes, f.bytes, f.sourceBytes))
        }
    }

    @Test
    fun aTotalOfNothingAndACountPastTheTotalStayInside() {
        assertEquals(0L, ModelInstaller.convertedShare(0L, 0L, 5_843_204_206L))
        assertEquals(5_843_204_206L, ModelInstaller.convertedShare(3_200_000_000L, 3_159_131_808L, 5_843_204_206L))
    }
}
