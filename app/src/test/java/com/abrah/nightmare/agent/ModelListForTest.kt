package com.abrah.nightmare.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Review round 2, network-clients-5: the setup's model suggestions belong to one address and one key. */
class ModelListForTest {

    @Test
    fun anotherAddressIsAnotherList() {
        assertNotEquals(
            AgentSession.listFor("http://192.168.7.10:1234/v1", null),
            AgentSession.listFor("http://192.168.7.20:8080/v1", null),
        )
    }

    @Test
    fun anotherTypedKeyIsAnotherList() {
        assertNotEquals(AgentSession.listFor(Provider.OPENROUTER.baseUrl, "sk-old"), AgentSession.listFor(Provider.OPENROUTER.baseUrl, "sk-new"))
        assertNotEquals(AgentSession.listFor(Provider.OPENROUTER.baseUrl, "sk-new"), AgentSession.listFor(Provider.OPENROUTER.baseUrl, null))
    }

    @Test
    fun theSameAddressAndKeyKeepTheList() {
        assertEquals(AgentSession.listFor("http://my-pc:8080/v1/", "k"), AgentSession.listFor("http://my-pc:8080/v1", "k"))
        assertEquals(AgentSession.listFor(Provider.OPENAI.baseUrl, ""), AgentSession.listFor(Provider.OPENAI.baseUrl, null))
    }

    /** ⚠ Only a hash of the key is kept with the list, never the key. */
    @Test
    fun theKeyItselfIsNotKept() {
        val tag = AgentSession.listFor(Provider.OPENROUTER.baseUrl, "sk-or-v1-secret")
        assertFalse(tag, "secret" in tag)
        assertTrue(tag, tag.startsWith(Provider.OPENROUTER.baseUrl))
    }
}
