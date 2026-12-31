package com.abrah.nightmare.music

import android.content.Context
import com.abrah.nightmare.BackendIdle
import com.abrah.nightmare.BackendKeepAliveService
import com.abrah.nightmare.R
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job

/**
 * ⭐⭐ The background service's hold for a song ([BackendKeepAliveService.SONG]), and what ends the song when the app is closed.
 *
 * ⚠⚠ Why: a song's engine is a process of its own, so the picture engine's hold never covered it, and the room it asks for may stop
 * that engine and end its hold. A song left running while the person was in another app could be frozen or stopped by Android,
 * though the app says it is finished in the background (2026-12-26). One place for every engine: [MusicNode.render] is the only way in.
 *
 * ⭐ Image to 3D holds it too ([com.abrah.nightmare.three.SolidEngine]), with a [during] line of its own: its program is a process as a song's is.
 *
 * ⚠ Taken as the song starts, while the app is still in front: Android 12 and newer refuses it from the background. ⇒ Kept until the
 * RUN is over ([BackendIdle.end]) and not only the song: a batch of songs could not take it again for the second.
 * ⚠ Asked for again at each song: one that was refused is granted once the person is back in the app.
 */
internal object SongHold {
    private val songs: MutableSet<Job> = ConcurrentHashMap.newKeySet()

    /** The app that holds it, null when nobody does. Guarded by this. */
    private var held: Context? = null

    val making: Boolean get() = songs.isNotEmpty()

    /** [block] as a song: held up from before its first line to its end, however it ends, and ended by [stopAll]. */
    suspend fun <T> during(context: Context, line: Int = R.string.notification_making_song, block: suspend () -> T): T {
        val run = currentCoroutineContext().job
        songs += run
        take(context.applicationContext ?: context, line)
        try { return block() } finally {
            songs -= run
            // ⚠ A run still under way gives it back at its own end.
            if (!BackendIdle.inUse()) release()
        }
    }

    private fun take(app: Context, line: Int) = synchronized(this) {
        held = app
        BackendKeepAliveService.hold(app, BackendKeepAliveService.SONG, app.getString(line))
    }

    /** ⭐ Given back, unless a song is being made. Does nothing where nobody holds it. */
    fun release() = synchronized(this) {
        if (making) return@synchronized
        held?.let { held = null; BackendKeepAliveService.release(it, BackendKeepAliveService.SONG) }
    }

    /**
     * ⭐ The app was closed ([BackendIdle.exited]): every song ends, its engine too. True when there was one. ⚠ The canvas's whole
     * run is cancelled before this ([BackendIdle.ownRun]), so there no next song starts.
     */
    fun stopAll(why: String): Boolean {
        val now = songs.toList()
        now.forEach { it.cancel(CancellationException(why)) }
        return now.isNotEmpty()
    }

    /** ⚠ Tests only. */
    internal fun resetForTest() = synchronized(this) { songs.clear(); held = null }
}
