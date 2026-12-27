package com.abrah.nightmare

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch

/**
 * ⭐ TG-078: "Finish now", beside Cancel. The engine (`dit/300`) ends the picture it is drawing after the step that runs now and
 * decodes that step's own estimate of the finished picture. It ends one picture only: a batch goes on, Cancel ends everything.
 *
 * ⚠ Offered by the backend itself, frame by frame (`can_finish`), while a whole step would be saved: an older engine, the
 * MOSS runner on the NPU, SD 1.5, SDXL's own graphs and video never offer it, so no button is drawn there.
 */
object FinishNow {
    /** This picture has offered it: the button is drawn, and stays until the picture ends, so Cancel never moves under a thumb. */
    var shown by mutableStateOf(false)
        private set

    /** A tap does something now: not asked yet, and not in the last step. */
    var enabled by mutableStateOf(false)
        private set

    @Volatile private var asked = false

    /** The step a drawing beside the picture ends after, 0 for its last; null while the picture itself is drawn ([aside]). */
    @Volatile private var aside: Int? = null

    /** ⭐ [draw] makes a picture nobody is shown ([OwnBody]): no button in it, and with [stopAfter] it ends after that step by itself. */
    suspend fun <T> aside(stopAfter: Int = 0, draw: suspend () -> T): T {
        aside = stopAfter
        try { return draw() } finally { aside = null }
    }

    /** ⚠ Harness only (`finish_at`): asks by itself in the picture's [harnessAt]th step, so the phone's screen is not touched. 0 = off. */
    @Volatile var harnessAt = 0

    /** A picture starts or has ended. */
    fun reset() {
        asked = false
        shown = false
        enabled = false
    }

    /** A progress frame of the picture being drawn. */
    fun frame(offered: Boolean, step: Int = 0) {
        aside?.let { last ->
            if (offered && !asked && last > 0 && step + 1 >= last) { asked = true; harness.launch { if (!post()) asked = false } }
            return
        }
        if (offered) shown = true
        enabled = offered && !asked
        // [step] steps are done, so the next one is running: the picture ends after that one.
        if (enabled && harnessAt > 0 && step + 1 >= harnessAt) harness.launch { ask() }
    }

    private val harness = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)

    private suspend fun post(): Boolean = Backend.post("/finish", "{}").let { it.code == 200 && it.body.contains("true") }

    /** The tap. ⚠ [post] is its own request: the drawing's stream stays open and brings the picture. */
    suspend fun ask(post: suspend () -> Boolean = ::post) {
        if (!enabled) return
        asked = true
        enabled = false
        // ⚠ Not taken (the picture ended in between, or the request failed): the next frame may offer it again.
        if (!post()) asked = false
    }

    /** ⭐ What a finished-early run leaves beside where sampler [id] ran ([com.abrah.nightmare.canvas.Result.ranOn]): "5/8". */
    fun mark(id: String): String = "$id#finished"

    /** ⚠ Pure: the step sampler [id]'s picture ended after, of how many; null for one that ran whole. */
    fun read(ranOn: Map<String, String>, id: String): Pair<Int, Int>? {
        val (at, of) = ranOn[mark(id)]?.split('/')?.map { it.toIntOrNull() ?: 0 }?.takeIf { it.size == 2 } ?: return null
        return (at to of).takeIf { at in 1 until of }
    }
}
