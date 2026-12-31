package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * ⭐⭐ The frames a clip loops on a node — a GIF, in the place a picture goes.
 *
 * ⚠⚠ **Not [ImageStore], and it could not be.** That store is bounded at twelve
 * entries because one 1024² render is 2.6 MB and a canvas holds many nodes; a
 * 49-frame clip would evict every other node's picture on its own. This holds
 * whole clips, pre-scaled to thumbnail size, and keeps [LIMIT] of them.
 *
 * ⚠ **Pre-scaled and pre-thinned at the point of production**, never here: the
 * node has the full-size frames in hand for a few milliseconds between
 * rendering and encoding, and that is the only moment they are free. Asking
 * this class to downscale would mean holding 128 MB of originals to build 9 MB
 * of thumbnails.
 *
 * ⚠ In-memory only. A clip's frames do not survive the process, exactly as a
 * node's picture does not — the MP4 on disk is the durable artefact and the
 * loop is a view of it. A restored canvas draws the placeholder until Run.
 */
object ClipStore {

    /**
     * ⚠ Two: the clip being looked at and the one before it, so a re-run can be
     * compared against its predecessor. A third is ~9 MB for a frame nobody is
     * looking at.
     */
    private const val LIMIT = 2

    /** ⚠ Access-ordered, so the least recently *drawn* clip is the one that goes. */
    private val entries = LinkedHashMap<String, List<ImageBitmap>>(4, 0.75f, true)

    /** ⭐ [entries], whose loops go to files while the app is out of sight ([AwayPictures]) and come back when one is drawn. */
    private val loops = ParkingCache(
        entries, LIMIT, split = { l -> l.map { it.asAndroidBitmap() } }, join = { l -> l.map { it.asImageBitmap() } },
    )

    internal fun park(still: () -> Boolean) = loops.park(still)

    /** ⚠ Tests: the loops still in memory. */
    internal val awake: Int get() = loops.awake

    /**
     * ⭐ Every Nth frame, so the loop runs at real speed for half the memory.
     *
     * ⚠⚠ Thinning and the playback rate are ONE decision: 49 frames at 24 fps is
     * a 2.04 s clip, so every 2nd frame at 12 fps is the same 2.04 s. Changing
     * either alone makes the thumbnail play in slow motion or double time, and
     * nothing on screen would say why.
     */
    const val EVERY = 2

    /** ⚠ Paired with [EVERY] — see the note there. */
    const val FPS = 12

    /** ⚠ Thumbnail width. A node is ~200 dp at 1x and the sheet ~360 dp. */
    const val WIDTH = 384

    /**
     * Build the loop for [frames] and keep it under [id].
     *
     * ⚠ The caller passes the FULL-SIZE frames and this thins and scales them,
     * because that is the one moment they exist. It returns immediately after;
     * the originals are the caller's to drop.
     */
    fun put(id: String, frames: List<Bitmap>) {
        if (frames.isEmpty()) return
        val w = WIDTH
        val h = (frames[0].height.toLong() * w / frames[0].width).toInt().coerceAtLeast(1)
        keep(id, frames.filterIndexed { i, _ -> i % EVERY == 0 }.map {
            Bitmap.createScaledBitmap(it, w, h, true).asImageBitmap()
        })
    }

    /** ⭐ The loop at [WIDTH] for one frame of every [EVERY]: what a long clip keeps as it streams by ([thumb]). */
    fun putThinned(id: String, thumbs: List<Bitmap>) {
        if (thumbs.isNotEmpty()) keep(id, thumbs.map { it.asImageBitmap() })
    }

    /** ⭐ One loop frame from a full-size [frame], for [putThinned]. */
    fun thumb(frame: Bitmap): Bitmap =
        Bitmap.createScaledBitmap(
            frame, WIDTH, (frame.height.toLong() * WIDTH / frame.width).toInt().coerceAtLeast(1), true,
        )

    /**
     * ⭐ A FILM's loop ([com.abrah.nightmare.npu.FilmJoin], GitHub #29): the film so far's loop, then
     * the part's without its first frame (the join frame, already the film's last). ⚠ At most
     * [MAX_FILM] frames, taken EVENLY: past ~5 s the canvas loop plays faster than real time, so a
     * long film costs no more than one 5 s clip; the player plays the MP4 at its own speed.
     * Nothing is kept when either loop is gone (a restored canvas): the placeholder shows until Run.
     */
    fun join(id: String, filmId: String, partId: String) {
        val a = get(filmId) ?: return
        val b = get(partId)?.drop(1) ?: return
        keep(id, a + b)
    }

    /** ⚠ A 5 s clip's loop at [EVERY]: the most frames one film keeps. */
    const val MAX_FILM = 61

    /**
     * ⚠⚠ Audit A12-3: one frame of every how many a clip of [count] frames keeps for its loop: [EVERY], and more for
     * a long clip so the loop never passes [MAX_FILM] frames. A 30 s Motion transfer kept a thumbnail of every second
     * frame, 200 MB to 1 GB held through the final encode, where Android has taken the app before. ⚠ The caller
     * thins BEFORE it makes the thumbnails: nothing past the cap is allocated. A long loop then plays faster than
     * real time, as [join]'s does.
     */
    fun everyFor(count: Int): Int = maxOf(EVERY, (count + MAX_FILM - 1) / MAX_FILM)

    private fun keep(id: String, all: List<ImageBitmap>) {
        // ⚠ The belt for [everyFor]: whatever a caller hands over, a loop is at most [MAX_FILM] frames, taken evenly.
        val thumbs = if (all.size <= MAX_FILM) all else List(MAX_FILM) { i -> all[i * all.size / MAX_FILM] }
        loops.put(id, thumbs)
    }

    /** ⚠ A 3D object's file has none ([com.abrah.nightmare.three.isObjectFile]): its node draws the still. */
    fun get(id: String): List<ImageBitmap>? = loops.get(id)

    operator fun contains(id: String): Boolean = id in loops

    /** ⚠ For a readout and for tests; the store is otherwise opaque. */
    val size: Int get() = loops.size

    fun clear() = loops.clear()
}
