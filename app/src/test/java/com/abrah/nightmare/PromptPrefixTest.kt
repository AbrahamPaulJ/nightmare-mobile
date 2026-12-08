package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Test

/** ⭐ A fixed prompt per model, put before the prompt (Saved #8843). */
class PromptPrefixTest {

    @Test
    fun thePrefixGoesFirstWithAComma() {
        assertEquals("90s film photo, grain, a red fox", PromptPrefix.join("90s film photo, grain,", "a red fox"))
    }

    @Test
    fun eitherAloneWhenTheOtherIsBlank() {
        assertEquals("a red fox", PromptPrefix.join("  ", "a red fox"))
        assertEquals("90s film photo", PromptPrefix.join("90s film photo", ""))
    }

    @Test
    fun aPromptThatAlreadyStartsWithItIsNotGivenItTwice() {
        assertEquals("90s film photo, a red fox", PromptPrefix.join("90s film photo", "90s film photo, a red fox"))
    }
}
