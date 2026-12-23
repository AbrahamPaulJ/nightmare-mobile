package com.abrah.nightmare.npu

import java.io.File

/**
 * ⭐⭐ A clip's finished frames, kept until the MP4 exists (audit A12-5, CK-F1).
 *
 * ⚠⚠ The render is minutes, the encode seconds. A failure after the render (smoothing, the encoder, a full disk) used
 * to delete the frame file, and a clip in parts deleted its marker BEFORE the encode, so a kill there rendered every
 * part again beside the finished frames. Now the marker says "all parts made" until the clip is out, and
 * the next Run of the same clip goes straight to the encode.
 */
internal object ClipFrames {

    /** What to do when the encode of a clip threw. */
    enum class Next { ENCODE_PLAIN, FAIL }

    /**
     * ⚠ Pure: a smoothed clip that failed is encoded once more without smoothing. Not after a Cancel, not when both
     * encoders gave up ([VideoWriter.EncoderStalled]: smoothing was not the cause), and not a part continuing a smoothed
     * film: at half that film's rate it would play at double speed ([FilmJoin] times both pieces at one fps).
     */
    fun afterFailure(smoothing: Boolean, cancelled: Boolean, stalled: Boolean, continuesFilm: Boolean): Next =
        if (smoothing && !cancelled && !stalled && !continuesFilm) Next.ENCODE_PLAIN else Next.FAIL

    /**
     * ⚠ Pure: the frames are deleted once the clip is out, and on a Cancel (which rolls a fresh seed, [RunResume]).
     * Any other end keeps them.
     */
    fun keep(done: Boolean, cancelled: Boolean): Boolean = !done && !cancelled

    /** ⚠ The marker's resume point, only when the frame file really holds that many frames. */
    fun resume(marker: File, raw: File, parts: Int, frameBytes: Long, header: Int): Pair<Int, Int>? =
        WanFun.resumeFrom(marker.takeIf { raw.isFile }?.let { runCatching { it.readText() }.getOrNull() }, parts)
            ?.takeIf { raw.length() >= header + it.second * frameBytes }

    /**
     * ⚠ Pure but for the dates: frame files of clips nobody came back to, older than [RunResume]'s day. Never this
     * clip's ([key]), and never a younger one: another node of the flow may still resume from it.
     */
    fun stale(files: List<File>, now: Long, key: String): List<File> = files.filter {
        LEFTOVER.matches(it.name) && key !in it.name && now - it.lastModified() > DAY_MS
    }

    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private val LEFTOVER = Regex("""(wan_.+\.(nmv|parts|audio|audio\.fmt|nmv\.pcm)|control_.+\.nmv|parts_.+\.mp4)""")
}
