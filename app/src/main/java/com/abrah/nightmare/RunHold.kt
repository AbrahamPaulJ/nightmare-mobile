package com.abrah.nightmare

import android.annotation.SuppressLint
import android.content.Context

/**
 * ⭐ The background service's hold for a whole run ([BackendKeepAliveService.RUN]).
 *
 * ⚠⚠ Why: the engine's own hold ends when the engine is stopped, and a long run stops and starts it between its parts (a clip in
 * parts, a sweep past the RAM gate, a flow of two models). Android 12 and newer refuses a new hold from the background, so from the
 * first restart with the screen off nothing kept the app up, and Android could end it in the middle of the job.
 *
 * ⚠ One place takes it and one gives it back: the first [BackendIdle.begin] that wants it and the last [BackendIdle.end], under that object's lock,
 * so every way in (Run, a sweep, the API, a headless op) and every way out (done, failed, cancelled) is covered.
 * ⚠ Refused at the start, it is asked for again when the app is back in front ([visible]).
 */
@SuppressLint("StaticFieldLeak") // the Application, which lives as long as the process
internal object RunHold {
    @Volatile private var app: Context? = null
    private var held = false

    fun start(context: Context) { app = context.applicationContext ?: context }

    /** ⚠ Nothing when it is held: a graph inside a run begins too. */
    @Synchronized
    fun take() {
        if (held) return
        val ctx = app ?: return
        held = true
        BackendKeepAliveService.hold(ctx, BackendKeepAliveService.RUN)
    }

    @Synchronized
    fun release() {
        if (!held) return
        held = false
        app?.let { BackendKeepAliveService.release(it, BackendKeepAliveService.RUN) }
    }

    /** ⚠ Tests only: as before the Application was made. */
    @Synchronized
    internal fun forgetForTest() { app = null; held = false }

    /** ⚠ On the main thread, so never under [BackendIdle]'s lock, which is held across an engine's stop. */
    @Synchronized
    fun visible() {
        if (held) app?.let(BackendKeepAliveService::askAgain)
    }
}
