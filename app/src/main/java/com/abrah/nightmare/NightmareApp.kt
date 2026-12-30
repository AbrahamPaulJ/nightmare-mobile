package com.abrah.nightmare

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources

/**
 * ⭐ The process's Application, here for its texts in the language chosen in Settings ([AppLanguage]).
 * Toasts, the run and download notifications and every message the view model builds are read from THIS context,
 * not from the screen, so the screen's own override ([LanguageActivity]) does not reach them.
 *
 * ⚠ `getResources`, not a wrapped base context: the base is fixed when the process starts, and a pick in Settings
 * must reach the next toast without restarting the process.
 *
 * ⭐ And Android makes it first in EVERY process of the app, before any provider, service or activity: [Onnx.telemetryOff].
 */
class NightmareApp : Application() {

    /**
     * ⚠ False until [onCreate] has read the stored language, and for ever in the vision model's process (`:vlm`),
     * which shows no text and must never write the settings file (two processes writing one file lose each other's
     * values).
     * ⚠ Kept per Application, not in [AppLanguage]: a test's new Application is asked for its resources before its
     * `onCreate`, while [AppLanguage] still holds what the test before it chose.
     */
    @Volatile private var started = false

    /**
     * ⚠⚠ The objects whose Compose state a background thread can be the first to touch (the vocabulary's own thread, a Run), made here, before any page:
     * state born while a page is being drawn cannot be read by that page, and the app closes with "Reading a state that was created after the snapshot
     * was taken" (`StateBeforeThePageTest`). A new one of that kind joins this list.
     */
    private val composeStates by lazy { listOf<Any>(PromptTokens, PromptPacks, FinishNow, OwnBody) }

    override fun attachBaseContext(base: Context) {
        Onnx.telemetryOff()
        super.attachBaseContext(base)
    }

    override fun onCreate() {
        super.onCreate()
        if (Application.getProcessName()?.contains(':') == true) return
        AppLanguage.start(this)
        RunHold.start(this)
        SharedFiles.start(this)
        composeStates.size
        com.abrah.nightmare.vlm.VlmEngine.clearTrial(this)
        started = true
    }

    override fun getResources(): Resources {
        val plain = super.getResources()
        return if (started) AppLanguage.resources(baseContext, plain) else plain
    }

    /** ⭐ The phone's App languages page can change the language under a running app: asked at each change. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (started) AppLanguage.current(this)
    }
}
