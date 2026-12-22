package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The folded Post-processing header names a switch as its own row does ("On: Auto colour" over "Colour correction", 1.6.464). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PostNamesTest {
    @Test fun theColourSwitchHasOneNameInEveryLanguage() {
        for (lang in listOf("en", "ru", "zh", "ja", "ko")) {
            RuntimeEnvironment.setQualifiers(lang)
            val c = RuntimeEnvironment.getApplication()
            assertEquals(lang, c.getString(R.string.post_colour_title), c.getString(R.string.knob_auto_colour))
        }
    }
}
