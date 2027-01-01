package com.abrah.nightmare

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ⭐⭐ **Heat on a video render** (the user, 2026-10-30: "a proper warning for all video models about heating, it can
 * damage phones"; a tester, Saved #7354: lithium cells wear fast above ~45 °C while the chip itself is fine at 100).
 * A video render keeps the NPU busy for minutes, so the run log says the battery's temperature when it is already
 * warm, and says so again when the clip pushed it high. With [Prefs.heatPause] on, the render WAITS between steps
 * from [Prefs.heatPauseAt] until it cools 5 °C lower ([resumeAt]; backend 051's `/pause`). An app cannot set clocks; waiting is what
 * it can do. The battery's own sensor (`ACTION_BATTERY_CHANGED`, no permission), the one the tester asked for.
 */
object BatteryHeat {

    const val WARN_AT = 40.0
    /** ⭐ The default pause; Settings moves it to 40 or 50 ([Prefs.heatPauseAt]). */
    const val PAUSE_AT = 45.0

    /** It carries on this much cooler, a gap so it never flaps. */
    const val RESUME_GAP = 5.0

    fun resumeAt(pauseAt: Double) = pauseAt - RESUME_GAP
    private const val POLL_MS = 10_000L
    private const val END_TRIES = 3
    private const val END_WAIT_MS = 1_000L

    /** The battery's temperature in °C, or null where the phone does not say. */
    fun celsius(context: Context): Double? = runCatching {
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        if (t == Int.MIN_VALUE || t <= -400) null else t / 10.0
    }.getOrNull()

    /** ⚠ Pure: whether to be paused at [c] °C, given [paused] now (a gap between the two edges, so it never flaps). */
    fun nextPaused(paused: Boolean, c: Double, pauseAt: Double = PAUSE_AT): Boolean =
        if (paused) c > resumeAt(pauseAt) else c >= pauseAt

    fun format(c: Double): String = String.format(java.util.Locale.ROOT, "%.0f", c)

    /** ⭐ The run log's warning before a video render when the battery is already warm; the reading, or null. */
    fun warnIfWarm(context: Context, ctx: NodeCtx): Double? {
        val start = celsius(context)
        if (start != null && start >= WARN_AT) {
            ctx.alert(ctx.text(R.string.run_heat_start,
                "The battery is at %1\$s °C before this clip. Long video renders heat the phone, and heat wears the battery: keep it off the charger and out of the sun, and stop if it gets hot to hold. Settings, Performance can pause a render while the battery is hot",
                format(start)))
        }
        return start
    }

    /** ⭐ The run log's warning after a render that took the battery to [PAUSE_AT] ([peak] the hottest reading). */
    fun warnIfHot(peak: Double?, ctx: NodeCtx, pauseAt: Double = PAUSE_AT) {
        if (peak != null && peak >= pauseAt) {
            ctx.alert(ctx.text(R.string.run_heat_end,
                "The battery reached %1\$s °C during this clip. Let the phone cool before the next one",
                format(peak)))
        }
    }

    /**
     * ⭐ Between two runs of a batch, by count or by time: waits while the battery is at [Prefs.heatPauseAt], until it is 5 °C cooler or
     * [over]. [onPaused]: the reading as it waits, null when it goes on. ⚠ Always, whatever the video's switch says (Abraham, 2026-12-31; every batch since 2027-01-02).
     */
    suspend fun coolDown(
        over: () -> Boolean, onPaused: (Double?) -> Unit, pauseAt: Double = Prefs.heatPauseAt.toDouble(), pollMs: Long = POLL_MS, read: () -> Double?,
    ) {
        var c = read() ?: return
        if (!nextPaused(false, c, pauseAt)) return
        try {
            while (!over()) {
                onPaused(c)
                // ⚠ The phone's own hold ends after an hour with nothing moving.
                RunWakeLock.renew()
                // ⚠ Looks for Stop and the end of the time once a second, at the battery every [pollMs].
                var waited = 0L
                while (waited < pollMs && !over()) { val t = minOf(1_000L, pollMs - waited); delay(t); waited += t }
                c = read() ?: return
                if (!nextPaused(true, c, pauseAt)) return
            }
        } finally { onPaused(null) }
    }

    /**
     * ⭐ Runs [render] (one video clip, all its parts) while watching the battery: a warning before it when the battery
     * is already at [WARN_AT], the pause when [pause] is on, and a warning after it when the clip took the battery
     * to [PAUSE_AT]. [setPaused] is backend 051's `/pause`; it is sent again on every poll while paused, so a part
     * that starts a new request (which clears the pause) is held too. Always left unpaused.
     * ⚠ [setPaused] says whether the engine took it. A release it did not take is sent again on every poll until it does, and
     * [END_TRIES] times at the end: sent once and lost, the clip waited between two steps for ever, on a cool phone.
     */
    suspend fun <T> watch(
        context: Context,
        pause: Boolean,
        ctx: NodeCtx,
        setPaused: suspend (Boolean) -> Boolean,
        pauseAt: Double = Prefs.heatPauseAt.toDouble(),
        pollMs: Long = POLL_MS,
        render: suspend () -> T,
    ): T {
        val start = warnIfWarm(context, ctx)
        var peak = start ?: 0.0
        var paused = false
        // ⚠ The engine may be holding: a pause was sent, taken or not (its answer can be lost), and no release was taken since.
        var held = false
        suspend fun release() { if (runCatching { setPaused(false) }.getOrDefault(false)) held = false }
        return try {
            coroutineScope {
                val watcher = launch {
                    while (true) {
                        delay(pollMs)
                        val c = celsius(context) ?: continue
                        peak = maxOf(peak, c)
                        if (!pause) continue
                        val next = nextPaused(paused, c, pauseAt)
                        if (next && !paused) {
                            ctx.paused(c)
                            ctx.log(ctx.text(R.string.run_heat_paused,
                                "Paused: the battery is at %1\$s °C. The clip carries on when it cools to %2\$s °C",
                                format(c), format(resumeAt(pauseAt))))
                        } else if (!next && paused) {
                            ctx.paused(null)
                            ctx.log("  battery at ${format(c)} °C: carrying on")
                        }
                        if (next) {
                            held = true
                            runCatching { setPaused(true) }
                        } else if (held) release()
                        paused = next
                    }
                }
                try {
                    render()
                } finally {
                    // ⚠ Joined: a pause on its way would land after the release below.
                    withContext(NonCancellable) { watcher.cancelAndJoin() }
                    if (paused) ctx.paused(null)
                }
            }
        } finally {
            // ⚠ NonCancellable: after a Cancel every call that waits throws at once, and nothing was sent at all.
            withContext(NonCancellable) {
                for (i in 1..END_TRIES) {
                    if (!held) break
                    release()
                    if (held && i < END_TRIES) delay(minOf(pollMs, END_WAIT_MS))
                }
            }
            warnIfHot(peak, ctx, pauseAt)
        }
    }
}
