package com.abrah.nightmare.three

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ⭐⭐ The object in [file], to be turned with a finger. It turns once by itself, slowly, until it is touched. [fullScreen]: one finger turns and tilts,
 * two zoom and move. Otherwise a sideways drag turns it, and up and down stay the page's. A tap is the caller's.
 *
 * [still] stands there until the object is drawn, and for good where the phone refuses ([onFailed], once). There is nothing behind the object.
 * ⚠ Everything on the GPU goes when this leaves the screen, and while the app is not in front: a run needs the memory.
 */
@Composable
fun ObjectView(file: File, modifier: Modifier = Modifier, still: Bitmap? = null, fullScreen: Boolean = false, onFailed: () -> Unit = {}) = key(file.path) {
    var inFront by remember { mutableStateOf(true) }
    var drawn by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf(false) }
    val failed by rememberUpdatedState(onFailed)
    val turn = remember { ObjectTurn() }
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val watch = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_START) inFront = true
            if (e == Lifecycle.Event.ON_STOP) { inFront = false; drawn = false }
        }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }
    Box(modifier.pointerInput(fullScreen) { if (fullScreen) turnZoomMove(turn) else turnSideways(turn) }) {
        if (LIVE && inFront && !refused) AndroidView(
            factory = { ObjectTexture(it, file, turn, onDrawn = { drawn = true }, onRefused = { refused = true; drawn = false; failed() }) },
            modifier = Modifier.fillMaxSize(),
        )
        if (!drawn && still != null) {
            val picture = remember(still) { still.asImageBitmap() }
            Image(picture, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
    }
}

/** ⚠ False in the picture tests: Robolectric cannot draw a [TextureView] and throws, so the still picture stands there. */
private val LIVE = android.os.Build.FINGERPRINT != "robolectric"

/** ⭐ How the object is held now, for the finger and the drawing thread alike. */
internal class ObjectTurn {
    @Volatile var look = ObjectLook()
        private set
    /** The slow turn goes on: true until it went round once, or a finger came. */
    @Volatile var byItself = true
        private set
    @Volatile var onChange: () -> Unit = {}

    fun touched() { byItself = false }
    fun set(to: ObjectLook) { look = to; onChange() }

    /** The slow turn, [degrees] further from its start; it ends where it began. */
    fun slowly(degrees: Float) {
        if (!byItself) return
        if (degrees >= 360f) byItself = false
        look = look.copy(yaw = if (degrees >= 360f) 0f else degrees)
    }
}

/** Degrees the object turns when a finger crosses the whole view. */
private const val ACROSS = 200f

private suspend fun PointerInputScope.turnSideways(turn: ObjectTurn) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    turn.touched()
    fun by(x: Float) = turn.set(turn.look.turned(-x / size.width * ACROSS))
    // ⚠ Up and down is left to the page, and a tap to the caller: nothing is taken before the finger went sideways.
    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over -> change.consume(); by(over) } ?: return@awaitEachGesture
    horizontalDrag(drag.id) { by(it.positionChange().x); it.consume() }
}

private suspend fun PointerInputScope.turnZoomMove(turn: ObjectTurn) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false)
    turn.touched()
    // ⚠ Nothing is taken before the finger has moved a little, or the viewer's own tap would never come.
    var gone = Offset.Zero
    var moving = false
    do {
        val event = awaitPointerEvent()
        val fingers = event.changes.count { it.pressed }
        val by = event.calculatePan()
        gone += by
        if (fingers > 1 || gone.getDistance() > viewConfiguration.touchSlop) moving = true
        if (moving && fingers > 0) {
            val half = Offset(size.width / 2f, size.height / 2f)
            turn.set(
                if (fingers == 1) turn.look.turned(-by.x / size.width * ACROSS, by.y / size.width * ACROSS)
                else event.calculateCentroid().let { c -> turn.look.pinched(event.calculateZoom(), c.x / half.x - 1, 1 - c.y / half.y, by.x / half.x, -by.y / half.y) },
            )
            event.changes.forEach { if (it.positionChanged()) it.consume() }
        }
    } while (event.changes.any { it.pressed })
}

/** ⭐ How smooth it was, for the log alone. Only frames that follow each other count: between two touches nothing is drawn. */
internal class FrameCount {
    private var count = 0
    private var first = 0L
    private var last = 0L
    private var time = 0L
    private var steps = 0
    private var slow = 0

    fun shown(now: Long, sinceStart: Long) {
        if (count++ == 0) first = sinceStart
        val gap = now - last
        if (last != 0L && gap in 1..PAUSE) { time += gap; steps++; if (gap > SLOW) slow++ }
        last = now
    }

    override fun toString() = "$count frames, the first after $first ms" + if (steps == 0) "" else ", ${Math.round(steps * 1e9 / time)} a second, $slow over 34 ms"

    private companion object {
        const val PAUSE = 250_000_000L
        const val SLOW = 34_000_000L
    }
}

/** ⭐ The view an object is drawn in. Its own thread reads the file and draws, and only when something changed; the thread ends with the surface. */
private class ObjectTexture(context: Context, private val file: File, private val turn: ObjectTurn, private val onDrawn: () -> Unit, private val onRefused: () -> Unit) :
    TextureView(context), TextureView.SurfaceTextureListener {
    private val main = Handler(Looper.getMainLooper())
    private var painter: Painter? = null
    private var first = true

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        painter = Painter(surface, width, height).also { turn.onChange = it::wake }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) { painter?.size(width, height) }
    /** ⭐ A frame is really on the screen: only now may the still picture go. */
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        if (first) { first = false; onDrawn() }
    }

    /** ⚠ False: the drawing thread may be in the middle of a frame, so it lets the surface go itself. */
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        turn.onChange = {}
        painter?.end()
        painter = null
        return false
    }

    private inner class Painter(private val surface: SurfaceTexture, private var width: Int, private var height: Int) {
        private val thread = HandlerThread("object-3d").apply { start() }
        private val on = Handler(thread.looper)
        private val asked = AtomicBoolean()
        @Volatile private var over = false
        private var screen: ObjectScreen? = null
        private var drawing: ObjectDrawing? = null
        private var since = 0L
        private val began = SystemClock.uptimeMillis()
        private val frames = FrameCount()

        init { on.post { guarded { screen = ObjectScreen(surface); drawing = ObjectDrawing(Glb.read(file)) }; wake() } }

        fun size(w: Int, h: Int) { on.post { width = w; height = h }; wake() }

        /** Any number of calls before the next frame draw it once. */
        fun wake() {
            if (!over && asked.compareAndSet(false, true)) on.post { Choreographer.getInstance().postFrameCallback(::frame) }
        }

        fun end() {
            over = true
            on.post {
                Log.i(OBJECT_TAG, "${file.name}: ${width}x$height, $frames")
                screen?.close()
                surface.release()
                thread.quitSafely()
            }
        }

        private fun frame(now: Long) {
            asked.set(false)
            val d = drawing
            val s = screen
            if (over || d == null || s == null) return
            if (turn.byItself) {
                // ⚠ With the phone's animations off it stands still from the start.
                if (since == 0L) since = now
                if (ValueAnimator.areAnimatorsEnabled()) turn.slowly((now - since) / 1e9f * 360f / ROUND_SECONDS) else turn.touched()
            }
            guarded {
                d.draw(width, height, turn.look)
                check(s.show() || over) { "OpenGL stopped: ${android.opengl.EGL14.eglGetError()}" }
                frames.shown(now, SystemClock.uptimeMillis() - began)
            }
            if (turn.byItself) wake()
        }

        private fun guarded(work: () -> Unit) {
            if (over) return
            runCatching(work).onFailure {
                Log.w(OBJECT_TAG, "cannot show ${file.name}", it)
                drawing = null
                main.post { if (!over) onRefused() }
            }
        }
    }

    private companion object {
        const val ROUND_SECONDS = 14f
    }
}
