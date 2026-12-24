package com.abrah.nightmare

import android.os.Handler
import android.view.Choreographer
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext

/**
 * ⭐ Compose's main-thread dispatcher (`AndroidUiDispatcher.Main`), one per JVM, for the tests.
 *
 * ⚠⚠ Why it exists (2026-12-24, CI run 51548224302): Robolectric empties the main looper between two tests. A job the dispatcher
 * had just posted goes with it, but the dispatcher still says "already scheduled" and never posts again. From there on
 * nothing in that JVM is drawn after its first frame: 17 goldens of the crop editor, the nodes view and the LoRA browser came
 * out without their photo, bars and results, in two classes, while every test that needs one frame passed. [FastIdle]
 * covers the tests with a Compose rule; a plain `captureRoboImage { }` has none, so [goldenPath] calls [repost].
 */
internal object ComposeMain {
    private val type = Class.forName("androidx.compose.ui.platform.AndroidUiDispatcher")

    val context: CoroutineContext by lazy {
        val companion = type.getDeclaredField("Companion").apply { isAccessible = true }.get(null)
        companion.javaClass.getMethod("getMain").invoke(companion) as CoroutineContext
    }
    private val dispatcher: Any get() = context[ContinuationInterceptor]!!
    private fun field(name: String) = type.getDeclaredField(name).apply { isAccessible = true }
    private val flags = listOf("scheduledTrampolineDispatch", "scheduledFrameDispatch")

    /** ⭐ What the dispatcher says is posted, is posted. ⚠ Taken out first, so nothing is there twice in a healthy JVM. */
    fun repost() {
        val handler = field("handler").get(dispatcher) as Handler
        val choreographer = field("choreographer").get(dispatcher) as Choreographer
        val callback = field("dispatchCallback").get(dispatcher)
        if (field(flags[0]).getBoolean(dispatcher)) {
            handler.removeCallbacks(callback as Runnable)
            handler.post(callback)
        }
        if (field(flags[1]).getBoolean(dispatcher)) {
            choreographer.removeFrameCallback(callback as Choreographer.FrameCallback)
            choreographer.postFrameCallback(callback)
        }
    }

    /** The dispatcher as it is once a looper reset dropped its message: "already scheduled". Put back after. */
    fun whileDead(block: () -> Unit) {
        val f = flags.map(::field)
        val was = f.map { it.getBoolean(dispatcher) }
        f.forEach { it.setBoolean(dispatcher, true) }
        try { block() } finally { f.zip(was).forEach { (x, v) -> x.setBoolean(dispatcher, v) } }
    }
}
