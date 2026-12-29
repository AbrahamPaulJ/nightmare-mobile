package com.abrah.nightmare.ui

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.File

/**
 * ⭐⭐ An MP4, playing, looping, **inside the app**.
 *
 * ⚠⚠ Until this existed the only way to watch a clip was to find it in
 * Movies/Nightmare with some other app — which is why `video.output`'s `save`
 * switch defaulted to true and apologised for itself in its own hint. A node
 * graph shows you what a node made; leaving the app to find out is not that.
 * Asked for from the phone, 2026-09-12: *"video should play in fullscreen of
 * output node viewer and results tab"*.
 *
 * ⚠ **Not the [com.abrah.nightmare.ClipStore] loop.** That is 384 px wide,
 * thinned to every second frame, in memory, and gone with the process — right
 * for a thumbnail on a node and wrong for a full screen, where it is a soft
 * 1024-wide clip playing at half its frames. This plays the file, at its own
 * resolution and rate, and works for a result kept three launches ago.
 *
 * ⭐⭐ **A [TextureView], not a `VideoView`** (GitHub #66, 2026-10-24: "zoom in on videos in results, just like
 * we can for images"). A `VideoView` is a `SurfaceView`, its own layer that `graphicsLayer` cannot scale, so the
 * viewers turned zoom off for clips. A `TextureView` draws inside the view tree, so the SAME [viewerZoom] /
 * [viewerPicture] the pictures use scales and pans a playing clip. The platform [MediaPlayer] stays: no dependency.
 *
 * ⚠ Letterboxed, not stretched: a `TextureView` fills its bounds, so the view is given the clip's aspect once
 * the player reports the size; until then it draws nothing and the poster behind it shows.
 *
 * ⚠⚠ The source is keyed on the PATH: `AndroidView` runs `update` on every recomposition, and restarting the
 * player there jumped the clip back to frame 0 every time anything on screen changed.
 */
/**
 * ⭐ The player behind a [ClipPlayer], for a viewer's "save this frame" (a tester's wish, 2026-10-24): where the
 * clip is NOW. ⚠ The action lives in the viewer's own row: a button inside the player sat under the Results
 * viewer's tap-to-close layer.
 */
class ClipHandle {
    internal var view: LoopingClipView? = null

    /** The frame on screen, in ms from the start; 0 before the clip plays. */
    val positionMs: Int get() = view?.positionMs ?: 0

    /** ⭐ The clip's length in ms; 0 until the player has prepared it ([ClipSeekBar]). */
    val durationMs: Int get() = view?.durationMs ?: 0

    /** ⭐ Jump to [ms] ([ClipSeekBar]). */
    fun seekTo(ms: Int) { view?.seekTo(ms) }
}

/**
 * ⭐⭐ A seek bar under a clip in a fullscreen viewer: the time, the track, the length. Asked for songs (TG-050, a tester:
 * "we need a seekbar"), and a Music result is a clip, so videos get it too. ⚠ It lives in the VIEWER's own band, not
 * inside [ClipPlayer]: a control in the player sat under the Results viewer's tap-to-close layer ([ClipHandle]).
 * White on the picture, as the viewer's other controls. Polls the player 4 times a second; a drag seeks when the finger lifts.
 */
@Composable
fun ClipSeekBar(handle: ClipHandle, modifier: Modifier = Modifier) {
    var pos by remember(handle) { mutableIntStateOf(0) }
    var dur by remember(handle) { mutableIntStateOf(0) }
    var dragging by remember(handle) { mutableStateOf<Float?>(null) }
    LaunchedEffect(handle) {
        while (true) {
            if (dragging == null) pos = handle.positionMs
            dur = handle.durationMs
            kotlinx.coroutines.delay(250)
        }
    }
    if (dur <= 0) return
    val white = androidx.compose.ui.graphics.Color.White
    val seekLabel = androidx.compose.ui.res.stringResource(com.abrah.nightmare.R.string.clip_cd_seek)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        Text(clipTime(dragging?.toInt() ?: pos), style = MeasureTextStyle, color = white)
        Slider(
            value = (dragging ?: pos.toFloat()).coerceIn(0f, dur.toFloat()),
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { handle.seekTo(it.toInt()); pos = it.toInt() }
                dragging = null
            },
            valueRange = 0f..dur.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = white,
                activeTrackColor = white,
                inactiveTrackColor = white.copy(alpha = 0.35f),
            ),
            modifier = Modifier.weight(1f).semantics { contentDescription = seekLabel },
        )
        Text(clipTime(dur), style = MeasureTextStyle, color = white)
    }
}

/** ⭐ m:ss for the seek bar ([ClipSeekBar]). */
internal fun clipTime(ms: Int): String {
    val s = (ms.coerceAtLeast(0) + 500) / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun rememberClipHandle(): ClipHandle = remember { ClipHandle() }

/**
 * ⭐ The frame at [positionMs] of the clip at [path] (a file or a `content://` URI), exactly, saved to the gallery
 * ([com.abrah.nightmare.ImageSaver]) as a full-size PNG. ⚠ Blocking: call it off the main thread.
 */
fun saveClipFrame(ctx: android.content.Context, path: String, positionMs: Int): String {
    val r = android.media.MediaMetadataRetriever()
    try {
        if (path.startsWith("content://")) r.setDataSource(ctx, android.net.Uri.parse(path)) else r.setDataSource(path)
        val frame = r.getFrameAtTime(positionMs * 1000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST)
            ?: throw java.io.IOException("no frame at $positionMs ms")
        return com.abrah.nightmare.ImageSaver.saveBitmap(ctx, frame, "frame_${System.currentTimeMillis()}.png")
    } finally {
        r.release()
    }
}

/**
 * ⭐ A [TextureView] that loops one clip with a [MediaPlayer]. The player is made when the texture exists and
 * released when it goes (scrolled away, viewer closed), so no decoder outlives the screen showing it: on this
 * app that would hold one through a 25 s NPU render.
 */
class LoopingClipView(
    ctx: android.content.Context,
    private val onSize: (Int, Int) -> Unit,
    private val onFailed: () -> Unit,
    /** ⭐ An inline preview: silent, its sound in the fullscreen viewer ([ClipPlayer]). */
    private val muted: Boolean = false,
) : TextureView(ctx), TextureView.SurfaceTextureListener {
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var source: String? = null
    private var prepared = false

    /**
     * ⭐⭐ The NEWEST player on screen plays; the ones under it pause until it goes. GitHub #75: the Results page's
     * clip kept playing under the fullscreen viewer, which started its own, so a clip with sound played twice.
     * ⚠ Main thread only, as every [TextureView] callback is.
     */
    private companion object {
        val live = mutableListOf<LoopingClipView>()
    }

    private fun onTop() = live.lastOrNull() === this

    /**
     * ⭐⭐ The app is out of sight ([ClipPlayer]'s lifecycle observer). GitHub #116: a clip opened full screen kept
     * its sound playing after the user left the app, because the viewer's texture outlives ON_STOP and only its
     * loss released the player. Every player pauses on stop; on start only the top one plays again.
     */
    private var backgrounded = false

    private fun pause() {
        if (prepared) runCatching { player?.takeIf { it.isPlaying }?.pause() }
    }

    private fun resume() {
        if (prepared && !backgrounded && !covered) runCatching { player?.start() }
    }

    /** ⭐ ON_STOP (true) / ON_START (false), from [ClipPlayer]. */
    fun setBackgrounded(gone: Boolean) {
        backgrounded = gone
        if (gone) pause() else if (onTop()) resume()
    }

    private var covered = false

    /** ⭐ A sheet hides the canvas this clip is on ([LocalCovered]): its decoder rests until the sheet goes. */
    fun setCovered(under: Boolean) {
        if (covered == under) return
        covered = under
        if (under) pause() else if (onTop()) resume()
    }

    internal val isPlaying: Boolean get() = prepared && runCatching { player?.isPlaying }.getOrNull() == true

    init {
        surfaceTextureListener = this
    }

    val positionMs: Int get() = runCatching { player?.currentPosition }.getOrNull() ?: 0

    val durationMs: Int get() = if (prepared) runCatching { player?.duration }.getOrNull()?.coerceAtLeast(0) ?: 0 else 0

    fun seekTo(ms: Int) {
        if (prepared) runCatching { player?.let { seekClip(it, ms) } }
    }

    fun play(path: String) {
        if (path == source) return
        source = path
        start()
    }

    private fun start() {
        val st = surfaceTexture ?: return
        val src = source ?: return
        release()
        val s = Surface(st).also { surface = it }
        live.forEach { it.pause() }
        live += this
        player = try {
            MediaPlayer().apply {
                if (src.startsWith("content://")) setDataSource(context, android.net.Uri.parse(src)) else setDataSource(src)
                setSurface(s)
                isLooping = true
                setOnPreparedListener {
                    prepared = true
                    if (muted) it.setVolume(0f, 0f)
                    if (onTop() && !backgrounded && !covered) it.start()
                }
                setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) onSize(w, h) }
                // ⚠ True = handled: no platform "Can't play this video" dialog over ours.
                setOnErrorListener { _, _, _ -> onFailed(); true }
                prepareAsync()
            }
        } catch (e: Exception) {
            onFailed()
            null
        }
    }

    fun release() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        prepared = false
        surface?.release()
        surface = null
        if (live.remove(this) && live.isNotEmpty()) live.last().resume()
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) = start()
    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        release()
        return true
    }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
}

@Composable
fun ClipPlayer(
    path: String,
    modifier: Modifier = Modifier,
    handle: ClipHandle? = null,
    /**
     * ⭐⭐ An inline preview plays silently; a tap opens the fullscreen viewer, which has the sound. A clip with sound
     * looped aloud at full volume the moment it was selected or finished, with nothing asked for: the H3 clip woke the
     * user at night (2026-11-08).
     */
    muted: Boolean = false,
) {
    val isUri = path.startsWith("content://")
    if (!isUri && !File(path).isFile) return
    // ⚠⚠ A clip that will not decode SAYS so, as a picture does ([UnreadablePicture]): the error listener
    // below used to swallow it and leave the black rectangle its own comment promised it would not.
    var failed by remember(path) { mutableStateOf(false) }
    if (failed) {
        UnreadablePicture(modifier, text = com.abrah.nightmare.R.string.clip_unreadable)
        return
    }
    var aspect by remember(path) { mutableStateOf<Float?>(null) }
    var view by remember { mutableStateOf<LoopingClipView?>(null) }
    // ⭐ GitHub #116: pause with the app, not only with the texture ([LoopingClipView.setBackgrounded]).
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, view) {
        val v = view
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> v?.setBackgrounded(true)
                Lifecycle.Event.ON_START -> v?.setBackgrounded(false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val covered = LocalCovered.current
    Box(modifier, contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { ctx ->
                LoopingClipView(ctx, onSize = { w, h -> aspect = w.toFloat() / h }, onFailed = { failed = true }, muted = muted)
                    .also { handle?.view = it; view = it }
            },
            update = { v ->
                handle?.view = v
                v.setCovered(covered)
                v.play(path)
            },
            onRelease = { if (handle?.view === it) handle.view = null; it.release() },
            modifier = aspect?.let { Modifier.aspectRatio(it) } ?: Modifier.fillMaxSize(),
        )
    }
}

/**
 * ⭐ Audit A13-8: the frame AT [ms]. ⚠ `seekTo(int)` lands on the key frame before it, up to a second early in the app's
 * own clips (`VideoWriter`: one a second), so the thumb jumped back and "save this frame" saved another frame.
 */
internal fun seekClip(player: android.media.MediaPlayer, ms: Int) =
    player.seekTo(ms.toLong(), android.media.MediaPlayer.SEEK_CLOSEST)
