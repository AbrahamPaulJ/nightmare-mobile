package com.abrah.nightmare

import android.content.Context
import android.os.PowerManager

/**
 * ⭐ Keeps the CPU awake while a graph runs, so a render does not PAUSE when the screen goes off, and while a model
 * downloads ([HarnessViewModel.installing]).
 *
 * ⚠⚠ Why (a tester, 2026-10-13, an Anima DiT render on a tablet): "took over 10 minutes, it says
 * 4 mins". The foreground service keeps the process alive but not the CPU awake, so with the
 * screen off the phone slept and the render waited. A PARTIAL lock: the screen still turns off.
 * ⚠ Counted, so a nested run (a batch calling [HarnessOps.runWorkflow] per item) holds one lock;
 * ⚠ capped at [MAX_MS] so a hung run cannot drain the battery overnight.
 * ⚠ A download needs it most between two tries ([ModelInstaller]): the pause is slept on a clock that stops with the CPU,
 * and with the connection gone no packet comes in to wake it.
 */
object RunWakeLock {
    private const val MAX_MS = 60 * 60 * 1000L
    private var lock: PowerManager.WakeLock? = null
    private var holders = 0

    @Synchronized
    fun begin(context: Context) {
        holders++
        // ⚠⚠ A nested begin RENEWS the timeout. Acquired once, a 100-render grid or a Wan seed
        // sweep past an hour lost the lock while still counted as held, and the screen-off pause
        // this exists to stop came back mid-batch. The cap is now per item, not per batch.
        lock?.let { held -> runCatching { held.acquire(MAX_MS) }; return }
        runCatching {
            val pm = context.getSystemService(PowerManager::class.java) ?: return
            lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nightmare:run").apply {
                setReferenceCounted(false)
                acquire(MAX_MS)
            }
        }
    }

    /** ⭐ [MAX_MS] from now again, for a job that still moves: a long download keeps the lock, one that hangs loses it. */
    @Synchronized
    fun renew() {
        lock?.let { held -> runCatching { held.acquire(MAX_MS) } }
    }

    @Synchronized
    fun end() {
        if (holders == 0) return
        holders--
        if (holders > 0) return
        runCatching { lock?.takeIf { it.isHeld }?.release() }
        lock = null
    }

    /** ⚠ Tests only. */
    @Synchronized
    internal fun heldForTest(): Boolean = lock?.isHeld == true

    /** ⚠ Tests only: a run another class left under way still counts as a holder. */
    @Synchronized
    internal fun resetForTest() {
        holders = 0
        runCatching { lock?.takeIf { it.isHeld }?.release() }
        lock = null
    }
}
