package com.abrah.nightmare.ui

import com.abrah.nightmare.agent.AgentConfig
import com.abrah.nightmare.agent.Provider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Audit A13-3: Save on another cloud provider with no key typed deleted the key that was saved. */
class AgentSetupSaveTest {
    private val saved = AgentConfig(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl, "some/model", hasKey = true)

    @Test
    fun aSavedKeyCountsOnlyForItsOwnProvider() {
        assertTrue(canSaveSetup(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl, "other/model", "", saved))
        assertFalse("another provider needs its own key", canSaveSetup(Provider.OPENAI, Provider.OPENAI.baseUrl, "gpt", "", saved))
        assertTrue(canSaveSetup(Provider.OPENAI, Provider.OPENAI.baseUrl, "gpt", "sk-typed", saved))
        // A local server takes no key, as before.
        assertTrue(canSaveSetup(Provider.CUSTOM, "http://127.0.0.1:8080/v1", "local", "", saved))
        assertFalse(canSaveSetup(Provider.CUSTOM, "", "local", "", saved))
    }
}
