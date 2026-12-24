package com.abrah.nightmare

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import androidx.activity.ComponentActivity

/**
 * ⭐ A screen drawn in the language chosen in Settings ([AppLanguage]) whatever language the phone hands it:
 * [MainActivity]'s base. The language is laid over the screen's configuration when the screen is built, before
 * anything reads its resources, so a screen the phone restarts (a floating window, a rotation, a return from the
 * background, a new process) comes back in the app's language without the phone's help.
 *
 * ⚠⚠ The manifest's `configChanges` belongs to this class: with `locale|layoutDirection|screenLayout` handled, the
 * phone never restarts the screen for a language change, it tells it ([onConfigurationChanged]), and the one
 * restart is the one asked for here. Without it a pick in Settings restarted the screen twice on a phone that
 * applies the per-app language: once here and once by the phone.
 */
abstract class LanguageActivity : ComponentActivity() {

    /** The language this screen was built in ("" = the phone's), and the languages the phone handed it then. */
    private var builtTag = ""
    private var builtLocales: LocaleList = LocaleList.getEmptyLocaleList()

    /** ⚠ One restart per screen: the pick, the phone's own word about it and the next [onStart] may all ask. */
    private var redrawAsked = false

    private val main = Handler(Looper.getMainLooper())

    /**
     * ⚠ Posted, never run inside the pick: whatever the phone already queued for this screen because of the pick
     * (a restart of its own, on a phone that does one after all) runs first, and a screen that is gone by then asks
     * for nothing.
     */
    private val onLanguage: () -> Unit = { main.post { redrawIfStale() } }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        builtTag = AppLanguage.current(newBase)
        val language = AppLanguage.overrideFor(builtTag, newBase)
        // ⚠ Here and nowhere later: Android refuses an override once the screen's resources have been read.
        if (language != null) applyOverrideConfiguration(language)
        builtLocales = newBase.resources.configuration.locales
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLanguage.listen(onLanguage)
    }

    /** ⭐ Back in front: the phone's App languages page may have been used meanwhile ([AppLanguage.current]). */
    override fun onStart() {
        super.onStart()
        redrawIfStale()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        redrawIfStale()
    }

    override fun onDestroy() {
        AppLanguage.forget(onLanguage)
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /**
     * ⭐ Restarts this screen once when it no longer shows what it should: the chosen language changed, or none is
     * chosen and the phone's own language did (the restart Android did by itself before the manifest handled it).
     * ⚠ With a language chosen the phone's languages are not looked at: the screen's are the app's and stay.
     * ⚠ The phone's languages are read from the resources both times, never from the configuration a callback
     * passes: resources put the language the app has first, so the two lists differ on a phone with several.
     */
    private fun redrawIfStale() {
        if (redrawAsked || isFinishing || isDestroyed) return
        val wanted = AppLanguage.current(this)
        if (wanted == builtTag && (builtTag.isNotEmpty() || resources.configuration.locales == builtLocales)) return
        redrawAsked = true
        recreate()
    }
}
