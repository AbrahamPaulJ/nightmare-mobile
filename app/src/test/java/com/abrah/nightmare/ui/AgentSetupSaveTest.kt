package com.abrah.nightmare.ui

import com.abrah.nightmare.agent.AgentConfig
import com.abrah.nightmare.agent.Provider
import org.junit.Assert.assertEquals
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

    /** ⭐ A look at another provider and back: the setup in use stands in the form again, a server at home with its own address. */
    @Test
    fun theWayBackFindsTheSetupInUse() {
        val home = AgentConfig(Provider.CUSTOM, "http://192.168.1.20:8080/v1", "qwen", hasKey = false)
        val away = setupOf(Provider.DEEPSEEK, home, home.baseUrl)
        assertEquals(AgentConfig.Cloud(Provider.DEEPSEEK, Provider.DEEPSEEK.baseUrl, ""), away)
        assertEquals(AgentConfig.Cloud(Provider.CUSTOM, home.baseUrl, "qwen"), setupOf(Provider.CUSTOM, home, away.baseUrl))
        assertEquals("some/model", setupOf(Provider.OPENROUTER, saved, Provider.OPENAI.baseUrl).model)
        // The phone's model in use: the way back is the setup it took the place of.
        val phone = AgentConfig(Provider.PHONE, "", "Qwen3.5", hasKey = true, before = AgentConfig.Cloud(Provider.CUSTOM, home.baseUrl, "qwen"))
        assertEquals(phone.before, setupOf(Provider.CUSTOM, phone, ""))
    }
}
