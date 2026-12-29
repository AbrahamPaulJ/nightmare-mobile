package com.abrah.nightmare

import java.util.concurrent.atomic.AtomicReference

/**
 * ⭐⭐ One render at a time in this process — the canvas's Run (`HarnessViewModel.run`) and the
 * API's `/run` (`api/NightmareApi.kt`) share one backend with one generation mutex, and a
 * second graph landing mid-render would also relaunch it for another checkpoint.
 *
 * ⚠ A try-lock, never a wait: whoever loses is told who holds it ("the API is rendering"),
 * which beats a Run button that sits there for a minute for no visible reason.
 */
object RunLock {
    private class Held(val who: String, val picture: Boolean)

    private val holder = AtomicReference<Held?>(null)

    /** Who holds it ("canvas", "api"), or null. */
    val heldBy: String? get() = holder.get()?.who

    /** ⭐ Held by a run, not by a check or an update that is over in seconds: "a picture is rendering" is true. */
    val rendering: Boolean get() = holder.get()?.picture == true

    /**
     * ⚠ [reentrant] for the canvas only: its own `busy` flag already stops a second Run, and a
     * view model whose run job never finished (a JVM test) must not lock out the next one.
     * The API and the agent are NOT reentrant — two `/run`s at once must be refused.
     */
    fun tryAcquire(who: String, reentrant: Boolean = false, picture: Boolean = true): Boolean {
        val mine = Held(who, picture)
        if (holder.compareAndSet(null, mine)) return true
        val now = holder.get()
        if (!reentrant || now?.who != who) return false
        // ⚠ A check never takes a running picture's mark away; a run after a check sets it.
        return !picture || now.picture || holder.compareAndSet(now, mine)
    }

    fun release(who: String) {
        val now = holder.get()
        if (now?.who == who) holder.compareAndSet(now, null)
    }
}
