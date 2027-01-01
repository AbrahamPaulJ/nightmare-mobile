package com.abrah.nightmare.agent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.abrah.nightmare.agent.WebSearch.WebProvider
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * ⭐ The agent's provider, address, model, key and the person's own [instructions]
 * (`docs/AGENT-API.md` §5). [hasKey] only — the key itself is read by [key] when a client is
 * built, never held in UI state.
 */
data class AgentConfig(
    val provider: Provider,
    val baseUrl: String,
    val model: String,
    val hasKey: Boolean,
    /** ⭐ Added to the agent's own instructions — style, language, what to allow. */
    val instructions: String = "",
    /** ⭐ The Chat may search the web: off until the person switches it on. */
    val webSearch: Boolean = false,
    val searchProvider: WebProvider = WebProvider.TAVILY,
    /** ⭐ The search services a key is stored for; a key itself is read only when a search runs ([searchKey]). */
    val searchKeys: Set<WebProvider> = emptySet(),
    /** ⚠ The provider and address the stored key was saved for ([KEY_FOR]); null with [hasKey] is this setup's own. */
    internal val keyBinding: String? = null,
    /** ⭐ With [Provider.PHONE]: the provider's setup it was picked over, so going back finds its address and model too. */
    val before: Cloud? = null,
) {
    /** ⚠ A local server may take no key; a cloud provider always does. */
    val ready get() = provider == Provider.PHONE || baseUrl.isNotBlank() && model.isNotBlank() && (hasKey || provider == Provider.CUSTOM)

    /**
     * ⭐ The stored key would be kept and sent for [provider] at [baseUrl] ([keyFor]'s rule, read without decrypting).
     * ⚠ The key box said "saved" for any Custom address, but Save at a new address deletes the key ([save]).
     */
    fun keySavedFor(provider: Provider, baseUrl: String): Boolean =
        hasKey && (keyBinding ?: binding(this.provider, this.baseUrl)) ==
            binding(provider, addressOf(provider, baseUrl))

    /**
     * ⭐⭐ The service the Chat searches the web with now; null = it does not.
     * ⚠ Never for the model on this phone (Abraham, 2027-01-02: "just for the online api llms").
     */
    val searchNow: WebProvider? get() = searchProvider.takeIf { webSearch && provider != Provider.PHONE && it in searchKeys }

    /** ⭐ This setup whatever its web search is: switching that starts no new conversation, and clears nothing typed in the setup. */
    fun withoutSearch(): AgentConfig = copy(webSearch = false, searchProvider = WebProvider.TAVILY, searchKeys = emptySet())

    /** A provider's setup, without its key. */
    data class Cloud(val provider: Provider, val baseUrl: String, val model: String)

    companion object {
        private const val FILE = "nightmare_agent"

        /**
         * ⭐ Pure: the address [provider] is asked at. [typed] is Other's, and one without "http://" gets it: "192.168.1.20:8080/v1"
         * could be saved and then only said "bad provider address". ⚠ "https://" for all that is on the internet, an address in numbers too:
         * the key goes with it ([com.abrah.nightmare.LocalNetwork.isNear]).
         */
        internal fun addressOf(provider: Provider, typed: String): String {
            if (provider != Provider.CUSTOM) return provider.baseUrl
            val plain = com.abrah.nightmare.Prefs.withScheme(typed, "http")
            return if (com.abrah.nightmare.LocalNetwork.isNear(plain)) plain else com.abrah.nightmare.Prefs.withScheme(typed)
        }

        private fun prefs(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

        fun load(ctx: Context): AgentConfig {
            val p = prefs(ctx)
            val provider = Provider.of(p.getString("provider", null))
            return AgentConfig(
                provider = provider,
                // ⚠ One saved without its "http://", before Save completed it, is completed here.
                baseUrl = p.getString("base", null)?.takeIf { it.isNotBlank() }?.let { if (provider == Provider.CUSTOM) addressOf(provider, it) else it } ?: provider.baseUrl,
                model = p.getString("model", "").orEmpty(),
                hasKey = p.contains("key"),
                instructions = p.getString("instructions", "").orEmpty(),
                webSearch = p.getBoolean("web_search", false),
                searchProvider = WebProvider.of(p.getString("search_provider", null)),
                searchKeys = WebProvider.entries.filter { p.contains(searchKeyName(it)) }.toSet(),
                keyBinding = boundTo(p),
                before = p.getString("before_provider", null)?.takeIf { provider == Provider.PHONE }
                    ?.let { Cloud(Provider.of(it), p.getString("before_base", "").orEmpty(), p.getString("before_model", "").orEmpty()) },
            )
        }

        private fun searchKeyName(provider: WebProvider) = "search_key_" + provider.name

        /**
         * ⭐ The web search of the Chat. [key] null keeps what [provider] has; each service keeps its own.
         * ⚠ One for the whole Chat, in no named setup ([saveProfile]) on purpose: the key is another service's than the model's, and a
         * setup picked from the list must not switch on what sends words to somebody else.
         */
        fun saveSearch(ctx: Context, on: Boolean, provider: WebProvider, key: String?) {
            val e = prefs(ctx).edit().putBoolean("web_search", on).putString("search_provider", provider.name)
            if (!key.isNullOrBlank()) e.putString(searchKeyName(provider), KeyVault.seal(key.trim()))
            e.apply()
        }

        /** ⭐ The key of [provider] goes, and the search is off when it was the one in use. */
        fun removeSearchKey(ctx: Context, provider: WebProvider) {
            val e = prefs(ctx).edit().remove(searchKeyName(provider))
            if (load(ctx).searchProvider == provider) e.putBoolean("web_search", false)
            e.apply()
        }

        /** ⭐ The API key of [provider] for web_search, unsealed ("" when none is saved). ⚠ Never logged. */
        fun searchKey(ctx: Context, provider: WebProvider): String {
            val sealed = prefs(ctx).getString(searchKeyName(provider), null) ?: return ""
            return runCatching { KeyVault.open(sealed) }.getOrNull().orEmpty()
        }

        /**
         * [key] null keeps the stored one; blank deletes it.
         * ⚠⚠ A kept key stays only with the provider AND address it was typed for ([KEY_FOR]): switching
         * OpenRouter to a test `http://` server used to send the OpenRouter key there, in the clear.
         */
        fun save(ctx: Context, provider: Provider, baseUrl: String, model: String, key: String?, instructions: String) {
            val p = prefs(ctx)
            val base = addressOf(provider, baseUrl)
            val e = p.edit()
                .putString("provider", provider.name)
                .putString("base", base)
                .putString("model", model.trim())
                .putString("instructions", instructions.trim())
            when {
                provider == Provider.PHONE -> e.keepProviders(p)
                key == null -> if (boundTo(p) != binding(provider, base)) e.remove("key").remove(KEY_FOR)
                key.isBlank() -> e.remove("key").remove(KEY_FOR)
                else -> e.putString("key", KeyVault.seal(key.trim())).putString(KEY_FOR, binding(provider, base))
            }
            e.apply()
        }

        /**
         * ⭐⭐ Picking the phone's model never deletes or replaces a provider's key, by any path ([save], [useProfile]): it is sent none, and
         * some providers show one once. The key stays under its provider's name, with that setup's address and model ([before]).
         */
        private fun android.content.SharedPreferences.Editor.keepProviders(p: android.content.SharedPreferences) {
            boundTo(p)?.let { putString(KEY_FOR, it) }
            val now = Provider.of(p.getString("provider", null))
            if (now != Provider.PHONE) putString("before_provider", now.name).putString("before_base", p.getString("base", "")).putString("before_model", p.getString("model", ""))
        }

        fun key(ctx: Context): String {
            val p = prefs(ctx)
            val provider = Provider.of(p.getString("provider", null))
            return keyFor(ctx, provider, p.getString("base", null)?.takeIf { it.isNotBlank() } ?: provider.baseUrl)
        }

        /** ⭐ The stored key, only when it was saved for [provider] at [baseUrl]; else "". */
        fun keyFor(ctx: Context, provider: Provider, baseUrl: String): String {
            val p = prefs(ctx)
            val base = addressOf(provider, baseUrl)
            if (boundTo(p) != binding(provider, base)) return ""
            return p.getString("key", null)?.let { runCatching { KeyVault.open(it) }.getOrNull() }.orEmpty()
        }

        private const val KEY_FOR = "key_for"

        private fun binding(provider: Provider, base: String) = provider.name + "|" + base.trim().trimEnd('/')

        /**
         * ⭐ The [binding] stored for an Other's address without its "http://", completed as the address itself is ([addressOf]): the key
         * stayed behind with the short one. ⚠ Another provider's is left as it is.
         */
        private fun completed(stored: String): String {
            val own = Provider.CUSTOM.name + "|"
            return if (stored.startsWith(own)) binding(Provider.CUSTOM, addressOf(Provider.CUSTOM, stored.removePrefix(own))) else stored
        }

        /** ⚠ A key saved before [KEY_FOR] existed belongs to the setup it was saved with: the one stored now. */
        private fun boundTo(p: android.content.SharedPreferences): String? {
            if (!p.contains("key")) return null
            p.getString(KEY_FOR, null)?.let { return completed(it) }
            val provider = Provider.of(p.getString("provider", null))
            return completed(binding(provider, p.getString("base", null)?.takeIf { it.isNotBlank() } ?: provider.baseUrl))
        }

        // ---- named setups (the user's choice, 2026-10-08) --------------------------------

        /** ⭐ The saved setups' names, in the order saved. */
        fun profiles(ctx: Context): List<String> = profileArray(ctx).let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("name") } }

        /** ⭐ The CURRENT setup saved under [name] — its sealed key copied, never decrypted. ⚠ Without the web search ([saveSearch]). */
        fun saveProfile(ctx: Context, name: String) {
            val p = prefs(ctx)
            // ⚠ The phone's setup carries no key: the one stored is another provider's.
            val phone = p.getString("provider", null) == Provider.PHONE.name
            val entry = JSONObject()
                .put("name", name.trim())
                .put("provider", p.getString("provider", Provider.OPENROUTER.name))
                .put("base", p.getString("base", ""))
                .put("model", p.getString("model", ""))
                .put("instructions", p.getString("instructions", ""))
                .put("key", p.getString("key", null)?.takeUnless { phone } ?: JSONObject.NULL)
                .put(KEY_FOR, boundTo(p)?.takeUnless { phone } ?: JSONObject.NULL)
            val kept = profileArray(ctx).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
                .filter { it.getString("name") != name.trim() }
            p.edit().putString("profiles", JSONArray(kept + entry).toString()).apply()
        }

        /** ⭐ Makes the setup [name] the current one. */
        fun useProfile(ctx: Context, name: String) {
            val a = profileArray(ctx)
            val o = (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.getString("name") == name } ?: return
            val e = prefs(ctx).edit()
                .putString("provider", o.optString("provider"))
                .putString("base", o.optString("base"))
                .putString("model", o.optString("model"))
                .putString("instructions", o.optString("instructions"))
            if (o.optString("provider") == Provider.PHONE.name) {
                e.keepProviders(prefs(ctx))
            } else if (o.isNull("key")) {
                e.remove("key").remove(KEY_FOR)
            } else {
                // ⚠ A setup saved before [KEY_FOR] existed: its key is its own provider's and address's.
                val provider = Provider.of(o.optString("provider"))
                val bound = o.optString(KEY_FOR).takeIf { it.isNotBlank() }
                    ?: binding(provider, o.optString("base").takeIf { it.isNotBlank() } ?: provider.baseUrl)
                e.putString("key", o.getString("key")).putString(KEY_FOR, bound)
            }
            e.apply()
        }

        fun deleteProfile(ctx: Context, name: String) {
            val kept = profileArray(ctx).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.filter { it.getString("name") != name }
            prefs(ctx).edit().putString("profiles", JSONArray(kept).toString()).apply()
        }

        private fun profileArray(ctx: Context): JSONArray =
            runCatching { JSONArray(prefs(ctx).getString("profiles", "[]")) }.getOrDefault(JSONArray())
    }
}

/** ⭐ What the setup card hands back on Save. [profileName] set = also kept as a named setup. */
data class SetupInput(
    val provider: Provider,
    val baseUrl: String,
    val model: String,
    val key: String?,
    val instructions: String,
    val profileName: String?,
    /** ⭐ The web search of the form; null leaves it as it is (the model on this phone, which has none). */
    val search: SearchInput? = null,
)

/** ⭐ [key]: a newly typed one; null keeps the saved one. */
data class SearchInput(val on: Boolean, val provider: WebProvider, val key: String?)

/**
 * ⭐⭐ The provider key, sealed with an AES-GCM key that lives in the Android Keystore and never
 * leaves it — the prefs file holds only ciphertext (`docs/AGENT-API.md` §4).
 */
object KeyVault {
    private const val ALIAS = "nightmare-agent-key"
    private const val STORE = "AndroidKeyStore"

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance(STORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return g.generateKey()
    }

    fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secret())
        val sealed = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    fun open(sealed: String): String {
        val b = Base64.decode(sealed, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, b, 0, 12))
        return String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
    }
}
