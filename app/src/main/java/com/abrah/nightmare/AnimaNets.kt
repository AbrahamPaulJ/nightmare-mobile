package com.abrah.nightmare

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * ⭐ Anima's two small control nets on this phone: the scene net of [InpaintFix] and the pose net of [AnimaPose]. Each is a download of its
 * own, the author's file as published and kept, so adding the second fetches nothing twice. The engine reads ONE file, made here from
 * whichever are installed ([AnimaPosePack]).
 *
 * ⚠ The engine opens that file at launch, so what is in it is part of the launch key ([ContextKey.nets]): a net added or deleted is a relaunch.
 */
object AnimaNets {
    const val SCENE = 1
    const val POSE = 2

    /** ⚠ A request for a net sent to an engine launched without this fails; with it and no request a render is what it was. */
    const val ENV = "NM_ANIMA_LLLITE"
    private const val TAG = "AnimaNets"
    private val IDS = mapOf(InpaintFix.ID to SCENE, AnimaPose.ID to POSE)

    /** ⭐ Which the engine can be given: those in a made [file], not only downloaded. ⚠ Held in memory: a launch key is made without a Context. */
    @Volatile
    var here: Int = 0
        private set

    /** ⚠ What the engine was last launched with: it opens that file again at every picture, so it stays while another replaces it. */
    @Volatile
    private var served = 0

    /** ⚠ Short work only, for the main thread waits on it: never while [make] packs. */
    private val files = Any()

    fun installed(context: Context): Int = IDS.entries.sumOf { (id, part) -> if (ControlNetCatalog.isInstalled(context, id)) part else 0 }

    /**
     * ⭐ Reads [here] at start and after every change, and drops the files nothing reads any more. ⚠ Both downloaded and not made into one (a full
     * disk): the one made before goes on, so the fix is never why a run is refused.
     */
    fun refresh(context: Context) = synchronized(files) {
        val all = installed(context)
        here = listOf(SCENE or POSE, SCENE, POSE).firstOrNull { it and all == it && file(context, it).isFile } ?: 0
        for (p in 1..(SCENE or POSE)) if (p != here && p != served) file(context, p).delete()
    }

    /** What the engine reads for [parts]. ⚠ Named by what is in it, and put in place whole, so one that exists is right. */
    fun file(context: Context, parts: Int): File = SwapInputs.controlnetFile(context, "anima_nets_$parts")

    /** ⭐ [id] came or went: the engine's file is made now rather than at the next Run. ⚠ Blocking, seconds. */
    fun changed(context: Context, id: String, onProgress: (ModelInstaller.Progress) -> Unit = {}, isCancelled: () -> Boolean = { false }) {
        if (id !in IDS) return
        prepare(context, onProgress, isCancelled)?.let { Log.w(TAG, "not made yet: $it") }
    }

    /** ⭐ Makes the engine's file where it is missing. ⚠ Never throws: what went wrong is returned, and every Run tries again. ⚠ Blocking, seconds. */
    fun prepare(context: Context, onProgress: (ModelInstaller.Progress) -> Unit = {}, isCancelled: () -> Boolean = { false }): String? {
        refresh(context)
        if (here == installed(context)) return null
        return try {
            make(context, { a, b -> onProgress(ModelInstaller.Progress("preparing", a, b)) }, isCancelled); null
        } catch (e: Exception) { e.message ?: e.toString() }
    }

    /** What [id] takes besides its own file: the engine's, counted once, with the pose where there is one. */
    fun extraBytes(context: Context, id: String): Long {
        val part = IDS[id] ?: return 0L
        return if (here and part != 0 && (part == POSE || here and POSE == 0)) file(context, here).length() else 0L
    }

    /** The engine's file of all that is installed. ⚠ Throws where it cannot be made. */
    @Synchronized
    private fun make(context: Context, onProgress: (Long, Long) -> Unit, isCancelled: () -> Boolean) {
        val parts = installed(context)
        if (parts == 0) return
        val out = file(context, parts)
        if (out.isFile) return refresh(context)
        val made = File(out.parentFile, "${out.name}.part")
        try {
            fun of(part: Int, id: String) = if (parts and part != 0) SwapInputs.controlnetFile(context, id) else null
            val bytes = AnimaPosePack.pack(of(SCENE, InpaintFix.ID), of(POSE, AnimaPose.ID), made, onProgress, isCancelled)
            if (made.length() != bytes) throw IOException("Anima: made ${made.length()} bytes, expected $bytes")
            // ⚠ One step with [refresh]: one that began before the rename would delete the new file as nobody's.
            synchronized(files) {
                if (!made.renameTo(out)) throw IOException("Anima: could not be put in place")
                refresh(context)
            }
        } finally { made.delete() }
    }

    /** ⭐ What a launch with [nets] adds to the engine's environment. ⚠ Only a pose that cannot be had fails it: a run with one asked for it. */
    fun env(context: Context, nets: Int): Map<String, String> {
        if (nets and POSE != 0 && here and POSE == 0) make(context, { _, _ -> }, { false })
        return synchronized(files) {
            served = here
            if (served == 0) emptyMap() else mapOf(ENV to file(context, served).absolutePath)
        }
    }

    /** ⭐ …and one without them reads no file. */
    fun idle() = synchronized(files) { served = 0 }

    /** ⭐ Whether a run of [node] would use one of them, ready or not: a file is made for no other. */
    fun usedBy(node: Node): Boolean = AnimaPose.on(node) || InpaintFix.asked(node)
}
