package com.abrah.nightmare

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import android.util.Log
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

/**
 * ⭐ The app's language when it is not the phone's (Settings, Appearance): kept in the app's own settings and applied
 * by the app to everything a person reads. The screen is [LanguageActivity]; toasts, the run and download
 * notifications and the view model's messages come from the Application ([NightmareApp]); the services' own
 * notifications are [LanguageService].
 *
 * ⚠⚠ Why the app applies it itself. Through 1.6.485 the choice lived only in Android's per-app language
 * (`LocaleManager`, Android 13+) and Android was trusted to hand it to every new screen. On one phone the app came
 * back in the phone's own language after every restart of the screen (a floating window, a return after a while,
 * closing and opening) while Settings still showed the chosen one: the phone kept the value and did not apply it.
 * The value is still written to `LocaleManager`, so the phone's App languages page agrees, but nothing here waits
 * for the phone to apply it.
 *
 * ⚠ The phone's page can change the value while the app is closed. [seen] is what `LocaleManager` held when the app
 * last wrote or read it: a different value now was put there by a person outside the app, so it is adopted, the
 * empty one (the phone's language) included. While the two are equal the app's own [tag] stands, whatever the screen
 * was handed. The first start with this code is the same rule: nothing was seen yet, so a language already chosen on
 * an older version is adopted.
 *
 * ⚠ Only the language is overridden ([overrideFor]): night mode, font size, density and the window's size keep
 * coming from the phone.
 */
object AppLanguage {

    private const val TAG = "AppLanguage"
    private const val FILE = "nightmare.prefs"
    private const val KEY_TAG = "app_language"
    private const val KEY_SEEN = "app_language_phone"

    /** ⭐ The chosen language as a tag ("en", "ru", "zh", "ja", "ko"); "" is the phone's language. */
    @Volatile var tag: String = ""
        private set

    /** What `LocaleManager` held for this app when the app last wrote or read it: its language tags, "" for none. */
    @Volatile private var seen: String = ""

    /** The Application's and the services' resources in [tag], made once per language ([resources]). */
    @Volatile private var localized: Pair<String, Resources>? = null

    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    /**
     * ⭐ At process start ([NightmareApp.onCreate]), before anything is drawn: the stored choice, then whatever the
     * phone's page changed while the app was closed, then the default locale.
     * ⚠ Also what each test's new Application gets: nothing is left over from the test before it.
     */
    @Synchronized
    fun start(context: Context) {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        tag = clean(p.getString(KEY_TAG, null))
        seen = p.getString(KEY_SEEN, null).orEmpty()
        localized = null
        listeners.clear()
        adopt(context)
        // ⚠ Nothing chosen: the default locale is left as Android set it.
        if (tag.isNotEmpty()) applyDefault(context)
    }

    /** ⭐ [tag], after asking the phone whether its page changed it (the class note's rule). One call to the system. */
    fun current(context: Context): String {
        if (synchronized(this) { adopt(context) }) tell()
        return tag
    }

    /**
     * ⭐ A pick in Settings (and the harness op `language`): stored, written to the phone's page on Android 13+, and
     * every live screen told, which redraws once ([LanguageActivity]).
     *
     * ⚠ [seen] is READ BACK after the write, never assumed: a phone that keeps the tag in another form, or refuses it,
     * would otherwise look like an outside change at the next start and undo the pick.
     * ⚠ [tellPhone] false leaves the phone's page as it is: the state of a phone that does not hand the per-app
     * language to a restarted screen, for the harness to prove the app does not need it.
     */
    fun choose(context: Context, pick: String, tellPhone: Boolean = true) {
        val moved = synchronized(this) {
            // ⚠ Stored first: a screen the phone restarts because of the write below must already find the new value.
            val changed = store(context, clean(pick), seen)
            if (tellPhone && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                try {
                    context.getSystemService(LocaleManager::class.java)?.applicationLocales =
                        if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "the phone refused the app language: $e")
                }
            }
            val phone = phoneChoice(context)
            if (phone != null) store(context, tag, phone.toLanguageTags())
            changed
        }
        if (moved) tell()
    }

    /**
     * ⭐ The whole override: a `Configuration` with nothing set but the locales (a new one is fully unset, and
     * `setLocales` adds only the layout direction that belongs to the language), so everything else keeps following
     * the phone. Null for the phone's language: there is nothing to override.
     */
    fun overrideFor(tag: String, context: Context): Configuration? {
        if (tag.isEmpty()) return null
        return Configuration().apply { setLocales(localesFor(tag, phoneLocales(context))) }
    }

    /**
     * ⭐ [plain] for the phone's language, or the same app-wide resources in the chosen one: what the Application and
     * the services return from `getResources`. Android keeps the result in step with night mode, font size and density
     * like any other resources; only its locales are ours.
     * ⚠ A language that cannot be applied must never stop the app opening: the phone's language is the fallback.
     */
    fun resources(base: Context, plain: Resources): Resources {
        val want = tag
        if (want.isEmpty()) return plain
        localized?.let { if (it.first == want) return it.second }
        return try {
            val config = overrideFor(want, base) ?: return plain
            base.createConfigurationContext(config).resources.also { localized = want to it }
        } catch (e: RuntimeException) {
            Log.w(TAG, "the app language $want could not be applied: $e")
            plain
        }
    }

    /** ⭐ The app's texts in English whatever is chosen: for what a FILE says and other programs read ([PngInfo]), never for a screen. */
    fun english(context: Context): Context =
        context.createConfigurationContext(Configuration().apply { setLocale(Locale.ENGLISH) })

    /** A live screen asks to be told when the language changes. ⚠ It is told on the thread that changed it. */
    fun listen(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun forget(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun tell() {
        for (listener in listeners) listener()
    }

    /** ⚠ A stored value nobody recognises is the phone's language: the settings file survives a downgrade. */
    private fun clean(raw: String?): String =
        raw?.takeIf { Locale.forLanguageTag(it).language.isNotEmpty() }.orEmpty()

    /** The outside-change rule of the class note. True when [tag] changed. ⚠ The caller holds the lock. */
    private fun adopt(context: Context): Boolean {
        val phone = phoneChoice(context) ?: return false
        val now = phone.toLanguageTags()
        if (now == seen) return false
        // ⚠ The language alone ("en" of "en-US"): the app is written in five languages, not in regions.
        return store(context, if (phone.isEmpty) "" else phone[0].language, now)
    }

    /** Both values, in memory and on disk. True when the language itself changed. ⚠ The caller holds the lock. */
    private fun store(context: Context, newTag: String, newSeen: String): Boolean {
        val moved = newTag != tag
        if (!moved && newSeen == seen) return false
        tag = newTag
        seen = newSeen
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY_TAG, newTag).putString(KEY_SEEN, newSeen).apply()
        if (moved) {
            localized = null
            applyDefault(context)
        }
        return moved
    }

    /** What the phone's App languages page holds for this app; null where there is no such page (below Android 13). */
    private fun phoneChoice(context: Context): LocaleList? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return try {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales
        } catch (e: RuntimeException) {
            Log.w(TAG, "the phone's app language could not be read: $e")
            null
        }
    }

    /** The phone's own languages, with no app language on top. */
    private fun phoneLocales(context: Context): LocaleList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val own = try {
                context.getSystemService(LocaleManager::class.java)?.systemLocales
            } catch (e: RuntimeException) {
                null
            }
            if (own != null && !own.isEmpty) return own
        }
        return Resources.getSystem().configuration.locales
    }

    /** [tag] first, then the phone's languages: the list Android itself gives an app with a language of its own. */
    private fun localesFor(tag: String, phone: LocaleList): LocaleList {
        val all = ArrayList<Locale>(phone.size() + 1)
        all.add(Locale.forLanguageTag(tag))
        // ⚠ `LocaleList` throws on a locale listed twice.
        for (i in 0 until phone.size()) {
            val locale = phone[i]
            if (locale !in all) all.add(locale)
        }
        return LocaleList(*all.toTypedArray())
    }

    /**
     * ⭐ `Locale.getDefault()` follows the choice, as it already does on a phone that applies the per-app language
     * itself (the process starts with it there). Dates, Compose's text layout and a `format` with no locale read it.
     * ⚠ Android sets it from the Application's resources at every configuration change anyway
     * (`ConfigurationController.updateLocaleListFromAppContext`); leaving it alone would only move the change to a
     * later, random moment.
     * ⚠ So, as on any phone in another language: a number meant for the engine, a file name or JSON names its locale
     * (`Locale.US` or `ROOT`), never the default one.
     */
    private fun applyDefault(context: Context) {
        val phone = phoneLocales(context)
        val want = if (tag.isEmpty()) phone else localesFor(tag, phone)
        if (!want.isEmpty) LocaleList.setDefault(want)
    }
}
