package com.abrah.nightmare

import android.app.Service
import android.content.res.Resources

/**
 * ⭐ A service whose notification texts are in the language chosen in Settings ([AppLanguage]). A service is a
 * context of its own, apart from the screen and from the Application, and Android hands it the phone's language.
 *
 * ⚠ Every service of the app's main process extends this (`AppLanguageTest` reads the list from the manifest). The
 * vision model's service runs in a process of its own and reads no text.
 */
abstract class LanguageService : Service() {
    override fun getResources(): Resources = AppLanguage.resources(baseContext, super.getResources())
}
