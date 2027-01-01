package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.HintIconButton
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.ConfirmDelete

/** ⚠ Long enough to swallow a double tap, short enough not to block a retry. */
private const val DOWNLOAD_COOLDOWN_MS = 1200L

/**
 * ⭐⭐⭐ The actions on ONE rendered picture — bin · keep · download · share ·
 * star — and the only thing that draws them, on the canvas and in Results.
 *
 * ⚠⚠⚠ **The disk and the star swapped jobs, 2026-09-15.** Reported from the
 * phone: *"the save icon is confusing. what it currently does is a download."*
 * It was exactly that — a floppy that wrote a PNG to the gallery, while the
 * star did the keeping. Two glyphs, both meaning "save", neither meaning what
 * it looked like.
 *
 * | | before | now |
 * |---|---|---|
 * | 💾 [onKeep] | wrote to the gallery | **keeps in Results** |
 * | ⬇ [onDownload] | — | **writes to the gallery** |
 * | ⭐ [onStar] | kept in Results | **keeps in Results AND flags it Favourite** |
 *
 * ⚠ Two buttons that both keep is deliberate, not an oversight: the star is the
 * one-tap way to keep something you already know you want back, and Results
 * filters on the flag it sets. Starring a picture that is already kept just
 * toggles the flag.
 *
 * ⚠ Each action is nullable so a surface offers only what applies; the ORDER of
 * whatever is offered never changes — destructive first, then keep, download,
 * share, star. The caller puts the seed or a primary action AFTER this.
 */
@Composable
fun PictureActions(
    /** ⚠ White over a picture, the theme's colour on a surface. */
    tint: Color,
    deleteTint: Color,
    /** ⚠ A clip downloads and shares as the MP4, so the labels must not promise a picture. */
    isClip: Boolean,
    /** ⭐ Of the files behind a still ([isClip]), a 3D object and not a clip: the labels say so. */
    isObject: Boolean = false,
    onDelete: (() -> Unit)?,
    /** ⭐ 💾 — keep it in Results, unflagged. Null when it cannot be kept. */
    onKeep: (() -> Unit)?,
    /** ⭐ ⬇ — export to the gallery. */
    onDownload: (() -> Unit)?,
    onShare: (() -> Unit)?,
    /** ⭐ ⭐ — keep it AND flag it. */
    onStar: (() -> Unit)?,
    /** Whether this is already in Results at all — the disk's tick state. */
    kept: Boolean,
    /** Whether it is flagged — the star's amber/grey state. */
    favourite: Boolean,
    starKeptTint: Color,
    starIdleTint: Color,
    /**
     * ⭐⭐ **Why an icon is dimmed — said out loud when it is tapped.**
     *
     * ⚠ One for every icon of the row ([upscaleDisabledReason], [deleteDisabledReason]): a second callback with a second
     * name would be the second copy `docs/UI.md` §8 exists to stop.
     */
    onDisabledAction: ((String) -> Unit)? = null,
    /**
     * ⭐⭐⭐ **Why the upscale button is dimmed, or null when it is live.**
     *
     * ⚠⚠⚠ The button is DIMMED, never removed. Asked for as *"if auto
     * upscale enabled disable upscale btn"* and then, once it had been removed
     * outright, as *"where is upscale btn in the output node after enabling
     * autoupscale"* — both on 2026-09-22. Disabling is not hiding: a row that
     * changes length depending on a checkbox two inches above it leaves the
     * user hunting for a button that was there a moment ago.
     */
    upscaleDisabledReason: String? = null,
    /** ⭐ Why the bin is dimmed, said as the others are: its picture is being enlarged, and the enlargement would come to nothing. */
    deleteDisabledReason: String? = null,
    /**
     * ⭐ SEND TO a flow ([com.abrah.nightmare.ui.SendToDialog]), after share.
     * ⚠ Null on a clip: no flow takes a video as its input.
     */
    onSendTo: (() -> Unit)? = null,
    /**
     * ⭐⭐⭐ **Enlarge what this node made**, by putting an upscale node into
     * the flow behind it — `HarnessViewModel.upscaleFromNode`.
     *
     * ⚠ Null on anything that is not an output holding a picture: a clip
     * cannot be upscaled, and a node with nothing on it has nothing to enlarge.
     * ⚠⚠ AFTER the star, so the row's first five never move — every golden
     * and every thumb position for them stays where it was.
     */
    onUpscale: (() -> Unit)? = null,
    /**
     * ⭐ SAVE THIS FRAME of the clip on screen to the gallery (a tester's wish, 2026-10-24). ⚠ Clips only, in
     * Upscale's place (a clip has no upscale), so the row's first actions never move.
     */
    onSaveFrame: (() -> Unit)? = null,
    /**
     * ⭐⭐ ⓘ — the same dialog Results opens
     * ([com.abrah.nightmare.ui.ResultInfoDialog]), over the live graph.
     *
     * ⚠⚠ Asked for 2026-09-22: *"theres no info icon in output viewer
     * (inspector and fullscreen), add it, same as in results"*. N−1 of N
     * (`docs/ARCHITECTURE.md` §5.6) — Results had it on the row AND in its
     * viewer, and the canvas had it in neither.
     * ⚠ LAST, which is where Results puts it too.
     */
    onInfo: (() -> Unit)? = null,
    /** ⭐ The flow that made it, as in Results, where it stands last too. Null on the canvas: that flow is open. */
    onOpenFlow: (() -> Unit)? = null,
    /**
     * ⭐⭐ What the bin's confirm SAYS, when it does not empty the node.
     *
     * ⚠⚠ The default body promises "the node goes back to empty", and on an
     * auto-upscaling output neither bin does that any more — one drops the
     * enlargement and leaves the original, the other the reverse. A confirm
     * that names the wrong outcome is worse than none (`docs/UI.md` §8.2 asks
     * the body to name the COST).
     */
    deleteTitle: String? = null,
    deleteBody: String? = null,
    /**
     * ⚠⚠ Audit A10-5: WHICH picture the row acts on, where one row stays while its picture changes (the viewer's
     * swipe between the original and the enlargement, the Output page's looks). "You saved it to the gallery" was
     * remembered for the row, so it was said about a picture that was never saved.
     */
    pictureKey: Any? = null,
    /**
     * ⭐ The picture is being enlarged: the row rests in its place ([Resting]), all but 💾 (Abraham, 2026-12-31: "we should still offer the save
     * icon for the intermediates and first output").
     */
    resting: Boolean = false,
) {
    val rest: @Composable (@Composable () -> Unit) -> Unit = { icon -> if (resting) Resting(content = icon) else icon() }
    // ⭐⭐⭐ **32dp buttons, not the 48dp default**, and this is a bug fix.
    //
    // ⚠⚠⚠ Reported 2026-09-22: *"theres just some shitty dot or line
    // artefact on right edge of row"*. That WAS the info button. The row is a
    // plain `Row` with no scroll and no wrap, so the two actions added that day
    // took it to eight 48dp targets — 384dp of icons plus gaps on a 360dp
    // sheet — and the last ones were clipped to a sliver. An action you cannot
    // see is worse than one that is not there, because it looks like damage.
    //
    // ⚠⚠ The Results ROW already drew its icons small for exactly this
    // reason and this row did not, which is the N−1-of-N shape again
    // (`docs/ARCHITECTURE.md` §5.6). Eight fit on a 360dp screen at this size.
    val small = Modifier.size(32.dp)
    var downloaded by remember(pictureKey) { mutableStateOf(false) }
    // ⚠ Survives recomposition, resets with the surface — which is right: a new
    // viewer on a new picture is a new download.
    var lastDownload by remember(pictureKey) { mutableStateOf(0L) }
    var confirming by remember { mutableStateOf(false) }
    IconAreas {
    // ⚠⚠ **CLEAR, not delete** (the user's call, 2026-09-17): on a node this
    // empties the node; the picture is gone only if nothing else holds it. An
    // AUTOSAVED History copy goes with it; a hand-kept one stays.
    onDelete?.let { rest {
        HintIconButton(onClick = { if (deleteDisabledReason != null) onDisabledAction?.invoke(deleteDisabledReason) else confirming = true }, hint = deleteDisabledReason ?: stringResource(if (isClip) R.string.picture_cd_clear_clip else R.string.picture_cd_clear_picture), modifier = small) {
            Icon(
                Icons.Filled.Delete,
                contentDescription = null,
                tint = if (deleteDisabledReason != null) deleteTint.copy(alpha = 0.38f) else deleteTint,
            )
        }
    } }
    // ⭐ 💾 Keep — into Results, with the flow that made it.
    onKeep?.let { keep ->
        HintIconButton(
            onClick = keep,
            hint = when {
                kept -> stringResource(R.string.picture_cd_kept)
                else -> stringResource(if (isObject) R.string.picture_cd_keep_object else if (isClip) R.string.picture_cd_keep_clip else R.string.picture_cd_keep_picture)
            },
            modifier = small,
        ) {
            Icon(
                if (kept) Icons.Filled.Check else com.abrah.nightmare.ui.SaveIcon,
                contentDescription = null,
                tint = tint,
            )
        }
    }
    onShare?.let { share -> rest {
        HintIconButton(onClick = share, hint = stringResource(if (isObject) R.string.picture_cd_share_object else if (isClip) R.string.picture_cd_share_clip else R.string.picture_cd_share_picture), modifier = small) {
            Icon(
                com.abrah.nightmare.ui.ShareIcon,
                contentDescription = null,
                tint = tint,
            )
        }
    } }
    onSendTo?.takeIf { !isClip }?.let { send -> rest {
        HintIconButton(onClick = send, hint = stringResource(R.string.picture_cd_send_to_flow), modifier = small) {
            Icon(
                com.abrah.nightmare.ui.SendToIcon,
                contentDescription = null,
                tint = tint,
            )
        }
    } }
    onStar?.let { star -> rest {
        HintIconButton(onClick = star, hint = stringResource(if (favourite) R.string.results_cd_remove_favourite else R.string.picture_cd_keep_favourite), modifier = small) {
            Icon(
                Icons.Filled.Star,
                contentDescription = null,
                // ⚠⚠ The TINT carries the state, and it follows FAVOURITE rather
                // than kept: the star's own job is the flag now, and one that lit
                // up because the disk had been tapped would say the wrong thing.
                tint = if (favourite) starKeptTint else starIdleTint,
            )
        }
    } }

    // ⭐ GitHub #73 (a tester with big hands, the user's pick 2026-10-30): Download sits away from Keep, after the
    // star. Beside Keep it took taps meant for Keep and wrote to the gallery with no confirmation; Keep's neighbours
    // now are Clear (it asks) and Share (a sheet you can back out of).
    // ⭐ ⬇ Download — the export, and the only thing that touches the gallery.
    //
    // ⚠⚠ **It does NOT turn into a tick.** The user's call, 2026-09-15: a
    // download is repeatable, and a button that becomes a tick reads as done —
    // so a second copy, or a copy after deleting the first from the gallery,
    // looked impossible. ⇒ The glyph never changes and the toast is the
    // feedback. ⚠ The KEEP button still ticks, because being in Results is a
    // STATE with two values, not an action you can repeat.
    onDownload?.let { download -> rest {
        HintIconButton(
            onClick = {
                // ⚠⚠ A COOLDOWN, not a one-shot. The glyph never becomes a tick
                // — a download is repeatable — but an unresponsive moment makes
                // people tap twice, and two taps must not mean two files in the
                // gallery. ⇒ Repeats are allowed; repeats WITHIN a second are
                // the same tap. The user's call, 2026-09-15.
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastDownload > DOWNLOAD_COOLDOWN_MS) {
                    lastDownload = now
                    downloaded = true
                    download()
                }
            },
            hint = stringResource(if (isObject) R.string.picture_cd_save_object else if (isClip) R.string.picture_cd_save_clip else R.string.picture_cd_save_picture),
            modifier = small,
        ) {
            Icon(
                com.abrah.nightmare.ui.DownloadIcon,
                contentDescription = null,
                tint = tint,
            )
        }
    } }
    // ⚠ Upscale then info — the same tail the Results row ends with
    // (`docs/UI.md` §8.11), so the two surfaces read the same way at the end
    // even though they order the first few differently.
    onUpscale?.takeIf { !isClip }?.let { up -> rest {
        HintIconButton(
            onClick = {
                if (upscaleDisabledReason != null) onDisabledAction?.invoke(upscaleDisabledReason)
                else up()
            },
            hint = upscaleDisabledReason ?: stringResource(R.string.results_cd_upscale_picture),
            modifier = small,
        ) {
            Icon(
                com.abrah.nightmare.ui.UpscaleIcon,
                contentDescription = null,
                // ⚠ Dimmed rather than hidden — see [upscaleDisabledReason].
                tint = if (upscaleDisabledReason != null) tint.copy(alpha = 0.38f) else tint,
            )
        }
    } }
    onSaveFrame?.takeIf { isClip && !isObject }?.let { save ->
        HintIconButton(onClick = save, hint = stringResource(R.string.picture_cd_save_frame), modifier = small) {
            Icon(com.abrah.nightmare.ui.FrameIcon, contentDescription = null, tint = tint)
        }
    }
    onInfo?.let { info -> rest {
        HintIconButton(onClick = info, hint = stringResource(if (isObject) R.string.picture_cd_info_object else if (isClip) R.string.picture_cd_info_clip else R.string.picture_cd_info_picture), modifier = small) {
            Icon(
                Icons.Filled.Info,
                contentDescription = null,
                tint = tint,
            )
        }
    } }
    onOpenFlow?.let { open -> rest {
        HintIconButton(onClick = open, hint = stringResource(R.string.open_flow), modifier = small) {
            Icon(com.abrah.nightmare.ui.ShareFlowIcon, contentDescription = null, tint = tint)
        }
    } }
    }

    if (confirming && onDelete != null) {
        ConfirmDelete(
            title = deleteTitle ?: stringResource(
                if (isObject) R.string.picture_clear_object_title else if (isClip) R.string.picture_clear_clip_title else R.string.picture_clear_picture_title,
            ),
            confirmLabel = stringResource(R.string.picture_clear),
            // ⚠ Says whether there is another copy — the render is often the only one.
            body = deleteBody ?: stringResource(when {
                downloaded -> R.string.picture_clear_saved_body
                kept -> R.string.picture_clear_kept_body
                else -> R.string.picture_clear_unsaved_body
            }),
            onConfirm = onDelete,
            onDismiss = { confirming = false },
        )
    }
}

/**
 * ⭐ Side by side, an icon takes the taps of its own width and of the gap beside it. ⚠ Each asked for 48dp: the areas lay over one another, and
 * Android was told only what the next icon left of each, so a tool that taps the middle of it hit the one before (at half size, 2027-01-02).
 * Up and down it stays 48dp.
 */
@Composable
internal fun IconAreas(content: @Composable () -> Unit) {
    val of = androidx.compose.ui.platform.LocalViewConfiguration.current
    val narrow = remember(of) {
        object : androidx.compose.ui.platform.ViewConfiguration by of {
            override val minimumTouchTargetSize get() = androidx.compose.ui.unit.DpSize(ICON_STEP, of.minimumTouchTargetSize.height)
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalViewConfiguration provides narrow, content = content)
}

/** An icon and the gap to the next. */
private val ICON_STEP = 34.dp
