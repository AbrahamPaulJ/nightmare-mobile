package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐ Review error-paths-5: an empty describe answer says what happened and what to try. The toast read
 * "Could not describe the picture: Qwen3-VL 4B", the model's name given as the reason.
 */
@RunWith(RobolectricTestRunner::class)
class DescribedNothingTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test
    fun anEmptyDescribeSaysWhatHappenedAndWhatToTry() {
        val why = describedNothing(app)
        assertEquals(app.getString(R.string.describe_empty), why.message)
        val toast = app.getString(R.string.describe_failed, why.message)
        for (model in listOf("Qwen3-VL", "WD ViT", "Florence")) assertFalse(toast, model in toast)
    }

    /** ⭐ Review of 20a150fd: the way out names the describe sheet's own control, Write, in every language. */
    private fun theWayOutNamesWrite() {
        val why = app.getString(R.string.describe_empty)
        assertTrue(why, app.getString(R.string.describe_length) in why)
    }

    @Test fun theWayOutNamesWriteInEnglish() = theWayOutNamesWrite()
    @Test @Config(qualifiers = "ja") fun theWayOutNamesWriteInJapanese() = theWayOutNamesWrite()
    @Test @Config(qualifiers = "ko") fun theWayOutNamesWriteInKorean() = theWayOutNamesWrite()
    @Test @Config(qualifiers = "ru") fun theWayOutNamesWriteInRussian() = theWayOutNamesWrite()
    @Test @Config(qualifiers = "zh") fun theWayOutNamesWriteInChinese() = theWayOutNamesWrite()
}
