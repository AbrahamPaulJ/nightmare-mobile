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
     * Any other end keeps them. ⚠ A Cancel between two parts keeps a typed seed's: the next Run goes on after them.
     */
    fun keep(done: Boolean, cancelled: Boolean): Boolean = !done && !cancelled

    /**
     * ⚠ The marker's resume point, only when the frame file really holds that many frames.
     * ⭐ A film whose parts go on from latents ([WanParts.HELD]) has a third number, the part whose latents are kept, and [latents] says whether
     * that part's are there and whole. ⚠ Without them it starts over: the next part would join the old way in the middle of the film, and
     * making the last part again needs the latents of the one before it, which are gone. With all parts made none are needed.
     */
    fun resume(marker: File, raw: File, parts: Int, frameBytes: Long, header: Int, latents: ((part: Int) -> Boolean)? = null): Pair<Int, Int>? {
        val said = marker.takeIf { raw.isFile }?.let { runCatching { it.readText().trim() }.getOrNull() } ?: return null
        val at = WanFun.resumeFrom(if (latents == null) said else said.substringBeforeLast(' '), parts)
            ?.takeIf { raw.length() >= header + it.second * frameBytes } ?: return null
        if (latents == null) return at
        return at.takeIf { said.substringAfterLast(' ').toIntOrNull() == it.first && (it.first == parts || latents(it.first)) }
    }

    /** ⭐ Where part [part] (from 1, as in the marker) of the film [key] leaves its last latents (the engine's `dit/301`). */
    fun latentsOf(dir: File, key: String, part: Int): File = File(dir, "wan_${key}_p$part.lat")

    /** ⭐ The latents of the film [key] go, all but part [but]'s. ⚠ After the marker names [but], never before. */
    fun dropLatents(dir: File, key: String, but: Int = 0) {
        val stays = latentsOf(dir, key, but).name
        dir.listFiles().orEmpty().filter { it.name.startsWith("wan_${key}_p") && LATENTS.containsMatchIn(it.name) && it.name != stays }.forEach { it.delete() }
    }

    /**
     * ⚠ Pure: whether [f] is a whole file of latents: "NMH3", int32 LE version 1, latent width, height, steps, channels, sound steps, frames,
     * fps, then float32 of the picture and of the sound (2 x 32 a step), and nothing after them (`dit/301`'s `nm_held_latents.hpp`).
     */
    fun latentsWhole(f: File): Boolean = runCatching {
        val head = ByteArray(LATENTS_HEAD)
        java.io.DataInputStream(f.inputStream()).use { it.readFully(head) }
        val b = java.nio.ByteBuffer.wrap(head, 4, LATENTS_HEAD - 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val (version, w, h, steps, channels) = List(5) { b.int }
        val sound = b.int
        String(head, 0, 4, Charsets.US_ASCII) == "NMH3" && version == 1 && listOf(w, h, steps, channels, sound).all { it in 1..4096 } &&
            f.length() == LATENTS_HEAD + 4 * (w.toLong() * h * steps * channels + sound * 64L)
    }.getOrDefault(false)

    private const val LATENTS_HEAD = 36
    private val LATENTS = Regex("""\.lat(\.part)?$""")

    /**
     * ⚠ Pure but for the dates: frame files of clips nobody came back to, older than [RunResume]'s day. Never this
     * clip's ([keys]), and never a younger one: another node of the flow may still resume from it.
     */
    fun stale(files: List<File>, now: Long, vararg keys: String): List<File> = files.filter {
        LEFTOVER.matches(it.name) && keys.none { k -> k in it.name } && now - it.lastModified() > DAY_MS
    }

    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private val LEFTOVER = Regex("""(wan_.+\.(nmv|parts|audio|audio\.fmt|audio\.tail(\.tmp)?|nmv\.pcm|lat(\.part)?)|control_.+\.nmv|parts_.+\.mp4)""")
}
