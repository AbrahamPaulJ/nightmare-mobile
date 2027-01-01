package com.abrah.nightmare.agent

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.agent.WebSearch.WebProvider
import com.abrah.nightmare.ui.canSaveSearch
import com.abrah.nightmare.ui.canSaveSetup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review round 2, saved-state-and-upgrades-2: with Custom at a new address the key box still said the key was
 * saved, so the person left it empty; Save then deleted the key (it was bound to the old address) and every Send went
 * out with no key. "Saved" now follows the same provider and address rule as the key that is sent.
 */
@RunWith(RobolectricTestRunner::class)
class AgentKeySavedForTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val prefs get() = ctx.getSharedPreferences("nightmare_agent", Context.MODE_PRIVATE)

    @Before @After
    fun clean() { prefs.edit().clear().commit() }

    /** ⚠ Written by hand: the sealed key needs the Android keystore, and only its presence is read here. */
    private fun stored(provider: Provider, base: String, keyFor: String?) {
        val e = prefs.edit().putString("provider", provider.name).putString("base", base).putString("key", "sealed")
        if (keyFor != null) e.putString("key_for", keyFor)
        e.commit()
    }

    @Test
    fun aCustomKeyIsSavedOnlyForItsOwnAddress() {
        stored(Provider.CUSTOM, "http://192.168.7.10:8080/v1", "CUSTOM|http://192.168.7.10:8080/v1")
        val config = AgentConfig.load(ctx)
        assertTrue(config.keySavedFor(Provider.CUSTOM, "http://192.168.7.10:8080/v1"))
        assertTrue("a trailing slash is the same address", config.keySavedFor(Provider.CUSTOM, "http://192.168.7.10:8080/v1/"))
        assertFalse(config.keySavedFor(Provider.CUSTOM, "http://192.168.7.20:8080/v1"))
        assertFalse(config.keySavedFor(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl))
    }

    @Test
    fun aKeySavedBeforeTheBindingBelongsToTheStoredSetup() {
        stored(Provider.CUSTOM, "http://10.0.0.5:1234/v1", keyFor = null)
        val config = AgentConfig.load(ctx)
        assertTrue(config.keySavedFor(Provider.CUSTOM, "http://10.0.0.5:1234/v1"))
        assertFalse(config.keySavedFor(Provider.CUSTOM, "http://10.0.0.6:1234/v1"))
    }

    /** ⭐ An address saved without its "http://" is completed, and its key stays its key; never another host's. */
    @Test
    fun aKeyStaysWithItsAddressWhenThatIsCompleted() {
        for (keyFor in listOf("CUSTOM|192.168.7.10:8080/v1", null)) {
            clean()
            stored(Provider.CUSTOM, "192.168.7.10:8080/v1", keyFor)
            val config = AgentConfig.load(ctx)
            assertTrue("$keyFor", config.keySavedFor(Provider.CUSTOM, "http://192.168.7.10:8080/v1"))
            assertTrue("$keyFor", config.keySavedFor(Provider.CUSTOM, "192.168.7.10:8080/v1"))
            assertFalse("$keyFor", config.keySavedFor(Provider.CUSTOM, "https://192.168.7.10:8080/v1"))
            assertFalse("$keyFor", config.keySavedFor(Provider.CUSTOM, "192.168.7.20:8080/v1"))
            assertFalse("$keyFor", config.keySavedFor(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl))
            // Saving the setup again with the key box empty keeps the key.
            AgentConfig.save(ctx, Provider.CUSTOM, "http://192.168.7.10:8080/v1", "m", null, "")
            assertTrue("$keyFor", AgentConfig.load(ctx).hasKey)
            AgentConfig.save(ctx, Provider.CUSTOM, "http://192.168.7.20:8080/v1", "m", null, "")
            assertFalse("$keyFor", AgentConfig.load(ctx).hasKey)
        }
    }

    @Test
    fun aCloudKeyBoundElsewhereDoesNotLetSaveThrough() {
        // A key bound to another OpenRouter address: Save with the box empty would delete it.
        stored(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl, "OPENROUTER|https://old.example/api/v1")
        val config = AgentConfig.load(ctx).copy(model = "some/model")
        assertFalse(config.keySavedFor(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl))
        assertFalse(canSaveSetup(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl, "other/model", "", config))
        assertTrue(canSaveSetup(Provider.OPENROUTER, Provider.OPENROUTER.baseUrl, "other/model", "sk-typed", config))
    }

    @Test
    fun noStoredKeyIsNeverSaved() {
        val config = AgentConfig.load(ctx)
        assertFalse(config.keySavedFor(config.provider, config.baseUrl))
    }

    /** ⭐ Web search is off until it is switched on, and only ever for a provider's model with a key for the service. */
    @Test
    fun webSearchIsOffUntilSwitchedOnAndNeverForThePhonesModel() {
        assertFalse(AgentConfig.load(ctx).webSearch)
        assertNull(AgentConfig.load(ctx).searchNow)
        AgentConfig.save(ctx, Provider.CUSTOM, "http://10.0.0.5:1234/v1", "m", null, "")
        AgentConfig.saveSearch(ctx, true, WebProvider.EXA, null)
        assertNull("no key for it", AgentConfig.load(ctx).searchNow)
        prefs.edit().putString("search_key_EXA", "sealed").commit()
        assertEquals(WebProvider.EXA, AgentConfig.load(ctx).searchNow)
        AgentConfig.save(ctx, Provider.PHONE, "", "", null, "")
        assertNull("the model on this phone", AgentConfig.load(ctx).searchNow)
        AgentConfig.save(ctx, Provider.CUSTOM, "http://10.0.0.5:1234/v1", "m", null, "")
        assertEquals("and back: as it was", WebProvider.EXA, AgentConfig.load(ctx).searchNow)
    }

    /** ⭐ Each service has its own key and its own "saved"; one removed takes no other along. */
    @Test
    fun aSearchKeyIsItsServicesAlone() {
        prefs.edit().putString("search_key_EXA", "sealed").putString("search_key_TAVILY", "sealed").commit()
        AgentConfig.saveSearch(ctx, true, WebProvider.EXA, null)
        val c = AgentConfig.load(ctx)
        assertEquals(setOf(WebProvider.EXA, WebProvider.TAVILY), c.searchKeys)
        assertTrue(canSaveSearch(true, WebProvider.TAVILY, "", c))
        assertFalse("none for this one", canSaveSearch(true, WebProvider.BRAVE, "", c))
        assertTrue(canSaveSearch(true, WebProvider.BRAVE, "typed", c))
        assertTrue("off needs none", canSaveSearch(false, WebProvider.BRAVE, "", c))
        AgentConfig.removeSearchKey(ctx, WebProvider.TAVILY)
        assertEquals("another's: this one goes on", WebProvider.EXA, AgentConfig.load(ctx).searchNow)
        AgentConfig.removeSearchKey(ctx, WebProvider.EXA)
        assertFalse(AgentConfig.load(ctx).webSearch)
        assertEquals(emptySet<WebProvider>(), AgentConfig.load(ctx).searchKeys)
    }

    /** ⭐ A named setup neither holds the web search nor changes it. */
    @Test
    fun aNamedSetupLeavesTheWebSearchAlone() {
        AgentConfig.save(ctx, Provider.CUSTOM, "http://10.0.0.5:1234/v1", "m", null, "")
        prefs.edit().putString("search_key_EXA", "sealed").commit()
        AgentConfig.saveSearch(ctx, true, WebProvider.EXA, null)
        AgentConfig.saveProfile(ctx, "home")
        assertFalse("search" in prefs.getString("profiles", "")!!)
        AgentConfig.saveSearch(ctx, false, WebProvider.EXA, null)
        AgentConfig.useProfile(ctx, "home")
        assertFalse(AgentConfig.load(ctx).webSearch)
    }
}
