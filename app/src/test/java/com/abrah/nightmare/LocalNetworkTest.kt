package com.abrah.nightmare

import com.abrah.nightmare.agent.LlmClient
import com.abrah.nightmare.agent.LlmError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Which addresses need Android 17's local network permission: a miss there is a 20 s time-out with no reason given. */
class LocalNetworkTest {

    @Test
    fun aDeviceOnTheWifiNeedsIt() {
        for (u in listOf(
            "http://192.168.7.10:8080/v1", "http://10.0.0.5:1234/v1", "http://172.16.4.2", "http://169.254.1.1",
            "http://my-pc:8080/v1", "http://studio.local:1234/v1", "http://[fe80::1]:8080/v1", "http://[fd12::1]/v1",
        )) assertTrue(u, LocalNetwork.isLan(u))
    }

    @Test
    fun theInternetLoopbackAndATailnetDoNot() {
        for (u in listOf(
            Prefs.HF_ORIGIN, Prefs.HF_MIRROR, "https://openrouter.ai/api/v1", "http://127.0.0.1:8081", "http://localhost:11434/v1",
            "http://[::1]:8080", "http://100.101.102.103:8080/v1", "http://172.32.0.1", "http://8.8.8.8", "", "not a url",
        )) assertFalse(u, LocalNetwork.isLan(u))
    }

    /** ⚠ Said before the call: the call itself would wait out its time-out. */
    @Test
    fun theAgentSaysWhyAtOnce() {
        val said = runCatching { LlmClient("http://192.168.7.10:1/v1", "", "m", refusal = { "allow it first" }).models() }.exceptionOrNull()
        assertTrue(said is LlmError)
        assertEquals("allow it first", said?.message)
    }

    /** ⭐ Review round 2, network-clients-2: asked at every request, so allowing Nearby devices works on the next message. */
    @Test
    fun aGrantInSettingsIsSeenByTheSameClient() {
        var blocked = true
        val client = LlmClient("http://127.0.0.1:1/v1", "", "m", refusal = { if (blocked) "allow it first" else null })
        assertEquals("allow it first", runCatching { client.models() }.exceptionOrNull()?.message)
        blocked = false
        val said = runCatching { client.models() }.exceptionOrNull()
        assertTrue("$said", said is LlmError && said.message.orEmpty().startsWith("could not reach"))
    }
}
