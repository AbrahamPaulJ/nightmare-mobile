package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import com.abrah.nightmare.ui.StudioTextButton
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.border
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import com.abrah.nightmare.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.activity.compose.BackHandler
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.ui.MeasureTextStyle
import com.abrah.nightmare.ui.NoteTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.waitForUpOrCancellation

// The fullscreen picture viewer: its bands, zoom and chrome. Split out of CanvasScreen.kt along
// top-level declarations (1.6.350, CLAUDE.md: a file past ~2,000 lines).

/**
 * A picture, full screen, dismissed by tapping it.
 *
 * ⚠ Its own Box over everything rather than a Dialog: a Dialog gets its own
 * window and its own insets, and on an edge-to-edge screen that means a picture
 * inset by the status bar with black bars the user did not ask for.
 */
@Composable
internal fun FullscreenImage(
    image: ImageBitmap,
    onDismiss: () -> Unit,
    /**
     * ⭐⭐ The MP4 to PLAY here instead of drawing [image], when this node made
     * a clip.
     *
     * ⚠⚠ [image] is still required and is still the poster: the file can be
     * gone (it lives in `cacheDir`, which Android may clear) and a viewer that
     * then showed nothing would be worse than one showing the first frame.
     * [com.abrah.nightmare.ui.ClipPlayer] draws nothing for a missing file, so
     * the still behind it is what remains.
     *
     * ⚠ Zoom is OFF while a clip is playing — see the gesture block below.
     */
    videoPath: String? = null,
    /** The seed that made it, when a sampler upstream has one. */
    seed: String? = null,
    /** ⚠ Whether a sampler is upstream at all — the row shows either way. */
    hasSampler: Boolean = false,
    /**
     * ⭐⭐ Nothing over the picture at all.
     *
     * ⚠ True for a viewer opened on an INPUT — a photo being framed, or a
     * sampler's framed preview. Every control up there acts on a RESULT, and
     * so does every readout: a seed, a "tap to close" hint and a bin all belong
     * to something the graph produced.
     */
    chromeless: Boolean = false,
    /** Non-null only for a picture the user CHOSE, i.e. a `load_image` node. */
    onPick: (() -> Unit)? = null,
    onClear: (() -> Unit)? = null,
    /** ⭐ Write this picture to the gallery. Non-null for a RENDER. */
    onSave: (() -> Unit)? = null,
    /** ⭐ Hand this picture to another app. Non-null wherever [onSave] is. */
    onShare: (() -> Unit)? = null,
    /** ⭐ Send it into a flow. Non-null wherever [onShare] is. */
    onSendTo: (() -> Unit)? = null,
    /** ⭐ Keep it in Results, with the graph that made it. */
    onKeep: (() -> Unit)? = null,
    /** ⭐ The STAR: keep it AND flag it Favourite. [PictureActions] has the table. */
    onStar: (() -> Unit)? = null,
    favourite: Boolean = false,
    onDisabledAction: ((String) -> Unit)? = null,
    /** ⭐ Whether this picture is already in Results — the star's amber/grey state. */
    kept: Boolean = false,
    /**
     * ⭐ Drop this render from the node that made it.
     *
     * ⚠ Confirmed, because there is no other way to clear an output and no undo
     * once it is gone.
     */
    onDeleteOutput: (() -> Unit)? = null,
    /**
     * ⭐⭐ Pin the seed that made this picture onto the sampler.
     *
     * ⚠ Null when there is nothing to pin, or when it is pinned already — the
     * action and its undo live in the run bar, not here, so that the LOCKED
     * state is visible without opening a picture.
     */
    /** ⭐ The seed's lock toggle ([seedLock]). */
    seedLock: SeedLock? = null,
    onToggleSeedLock: (SeedLock) -> Unit = {},
    /** ⭐⭐ Enlarge this picture — see [PictureActions.onUpscale]. */
    onUpscale: (() -> Unit)? = null,
    /** ⭐⭐ Why it is dimmed — see [PictureActions.upscaleDisabledReason]. */
    upscaleDisabledReason: String? = null,
    /** ⭐ Why the bin is dimmed — see [PictureActions.deleteDisabledReason]. */
    deleteDisabledReason: String? = null,
    /** ⭐⭐ ⓘ — see [PictureActions.onInfo]. */
    onInfo: (() -> Unit)? = null,
    /**
     * ⭐⭐⭐ **The other pictures on this node, to swipe between** — Received
     * then Made on an auto-upscaling output. Asked for 2026-09-22.
     *
     * ⚠ [image] is still the one being shown, and [pageIndex] says where it
     * sits in this list. A swipe calls [onPage], which moves `state.viewing` —
     * so every action above is rebound to the picture that is now on screen
     * rather than to the one the viewer opened on.
     *
     * ⚠⚠ Empty or one long = no pager, and the viewer behaves exactly as it
     * did. The swipe is disabled while zoomed, or a drag meant to pan would
     * flick to the next picture and throw the zoom away.
     */
    pages: List<androidx.compose.ui.graphics.ImageBitmap> = emptyList(),
    pageIndex: Int = 0,
    onPage: (Int) -> Unit = {},
    /** The input behind the output's own picture, on the page [comparePage] ([CompareInViewer]). Null: nothing to compare.
     *  With the buttons hidden ([ViewerBands.hidden]) the picture stands alone, without the line. */
    compare: CompareWith? = null,
    comparePage: Int = 0,
    /** ⭐ The looks tried on this Output's picture ([LooksNav]): with more than one, an edge tap steps through them. */
    looks: LooksNav? = null,
) {
    // ⭐ The player behind a clip, for ⋯ Save this frame ([com.abrah.nightmare.ui.saveClipFrame]).
    val clipHandle = com.abrah.nightmare.ui.rememberClipHandle()
    val frameScope = rememberCoroutineScope()
    val frameCtx = androidx.compose.ui.platform.LocalContext.current
    val frameSaved = androidx.compose.ui.res.stringResource(R.string.clip_frame_saved)
    val frameFailure = com.abrah.nightmare.ui.LocalFailure.current
    val frameFailed = androidx.compose.ui.res.stringResource(R.string.clip_frame_failed)
    // ⚠⚠ BACK CLOSES THE VIEWER. Without this the system back went to the
    // activity, which has no back stack -- so the one gesture every Android user
    // makes to leave a fullscreen picture QUIT THE APP, losing the canvas
    // underneath it. Reported from the phone, 2026-09-09. ⚠ The viewer is a Box
    // in the same window, not a Dialog, so nothing handles it for us.
    BackHandler(onBack = onDismiss)
    // ⚠⚠ Nothing keeps keyboard focus under a picture (GitHub #66): a text field focused before the viewer opened
    // drew its cursor handle OVER it (the handle is a popup, above this Box) and kept the keyboard up.
    val viewerFocus = androidx.compose.ui.platform.LocalFocusManager.current
    val viewerKeyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        viewerFocus.clearFocus(force = true)
        viewerKeyboard?.hide()
    }

    // ⚠⚠ Zoom lives HERE, not in the canvas viewport: this is a picture being
    // looked at, and a 512-square render on a 1080-wide screen is drawn at 2x
    // already -- the detail a person wants to check is under the interpolation
    // until they can push in past it.
    // ⚠⚠ Held as STATE objects rather than read out with `by`: they are
    // handed to [viewerZoom], whose gesture lambda outlives the composition
    // that built it.
    val scaleState = remember { mutableStateOf(1f) }
    val offsetState = remember { mutableStateOf(Offset.Zero) }
    val scale by scaleState
    val offset by offsetState
    var box by remember { mutableStateOf(IntSize.Zero) }
    val bands = rememberViewerBands()
    // ⭐ The before/after line ([CompareLine]) and the strip that moves it. ⚠ The strip's room stays on every page of a
    // node with a comparison, so a swipe between them does not resize the picture; the strip itself only where it acts.
    var shownPage by remember { mutableStateOf(pageIndex) }
    val hasStrip = compare != null && videoPath == null && !chromeless && !bands.hidden
    val comparing = hasStrip && (if (pages.size > 1) shownPage else pageIndex) == comparePage
    // ⚠ Its place is in screen pixels: turned, it would cut another part of the picture.
    val line = remember(compare?.before, viewerSideways()) { CompareLine() }
    // ⚠ The original look has nothing to compare: it keeps the strip's room, or each step would resize the picture.
    val manyLooks = videoPath == null && !chromeless && (looks?.count ?: 0) > 1
    // ⭐ While it is enlarged it keeps the second look's room already, and after: the picture stays where it is when the enlargement
    // lands, fails or is stopped.
    val awaited = remember { booleanArrayOf(false) }
    if (looks?.upscaling == true) awaited[0] = true
    val lookRoom = looks != null && awaited[0] && videoPath == null && !chromeless
    val stripRoom = hasStrip || (manyLooks || lookRoom) && !bands.hidden
    // ⚠ A viewer over an INPUT draws no chrome, so it keeps no room for one.
    val room = if (chromeless) ViewerRoom(VIEWER_SIDE, VIEWER_SIDE) else bands.room()
    val density = LocalDensity.current
    fun frameOf(b: ImageBitmap, sc: Float, off: Offset) = viewerFrame(b.width, b.height, box, room, density, sc, off)
    val span = compareSpan(room, box, density, viewerSideways())
    var viewerLeft by remember { mutableStateOf(0f) }
    val swipe = rememberViewerSwipe()
    val solid = videoPath?.takeIf { com.abrah.nightmare.three.isObjectFile(it) }
    // ⚠ A 3D object fills its room: a drag that starts on it turns it.
    val swipeZone = viewerSwipeZone(bands, if (solid != null) 0f else frameOf(image, 1f, Offset.Zero).top)
    // ⭐ The node's own pictures, one page each; null with a clip or a single picture, whose whole surface closes.
    val pager = if (videoPath != null || pages.size <= 1) null else androidx.compose.foundation.pager.rememberPagerState(
        initialPage = pageIndex.coerceIn(0, pages.size - 1),
        pageCount = { pages.size },
    )
    // ⚠ A new picture starts unzoomed — carrying 3x onto the next one
    // shows a corner of something the user has not seen whole.
    // ⚠ Nor is the phone turned with one, a single picture's or a clip's either: its offset belongs to the other shape and left the
    // picture off the screen.
    LaunchedEffect(pager?.currentPage, box) {
        scaleState.value = 1f
        offsetState.value = Offset.Zero
    }
    // ⚠ The looks are read when the tap comes: the gesture outlives the composition that built it.
    val looksNow = androidx.compose.runtime.rememberUpdatedState(looks)
    val edgeTap = pager?.let { edgeTapPages(it, frameScope) } ?: if (manyLooks) { side: Int -> looksNow.value?.step(side) ?: Unit } else null
    // ⚠ Read inside gestures that outlive a composition.
    val middle = androidx.compose.runtime.rememberUpdatedState(room.centreIn(box, density))
    val stripTop = androidx.compose.runtime.rememberUpdatedState(if (comparing) box.height - with(density) { room.bottom.toPx() } else Float.MAX_VALUE)

    Box(
        Modifier
            .fillMaxSize()
            .viewerBackdrop(swipe, 0.94f)
            .onSizeChanged { box = it }
            .onGloballyPositioned { viewerLeft = it.positionInWindow().x }
            .viewerSwipeDown(swipe, { scaleState.value <= 1.01f }, { swipeZone.value }, onDismiss)
            // ⚠ A clip's gesture is on its own box ABOVE the player (below), so it is not set here.
            //
            // ⚠⚠⚠ [viewerZoom], not `detectTransformGestures`: the latter
            // consumes every pointer event it sees, so the pager below never got
            // a drag and swiping between this node's pictures did nothing at
            // all. The Results viewer learned this on 2026-09-10; the gesture is
            // one function now so the next fix lands on both.
            .then(
                if (videoPath != null) Modifier
                else Modifier.viewerZoom(
                    key = pageIndex,
                    scale = scaleState,
                    offset = offsetState,
                    bounds = { box },
                    onDismiss = onDismiss,
                    onEdgeTap = edgeTap,
                    centre = { middle.value },
                    onPicture = { it.y < stripTop.value },
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxSize().viewerSwiped(swipe), contentAlignment = Alignment.Center) {
        // ⭐⭐ A clip PLAYS here; a picture is drawn. ⚠ Same box, same padding
        // and the same action row underneath, because it is the same viewer —
        // Save, Share, Keep and the seed all mean what they meant, and a
        // second fullscreen built for video would be a second place for them
        // to drift.
        if (solid != null) {
            com.abrah.nightmare.three.ObjectPage(solid, image, room, onDismiss)
        } else if (videoPath != null) {
            // ⭐ A clip zooms like a picture (GitHub #66): the player is a `TextureView`, so [viewerPicture] scales
            // it, and the gesture, the same [viewerZoom] as a picture's, is on the player's PARENT: in the Results
            // pager a box layered above it as a sibling never saw a touch (the player's view won the hit test).
            Box(
                Modifier.fillMaxSize().viewerZoom(
                    key = videoPath,
                    scale = scaleState,
                    offset = offsetState,
                    bounds = { box },
                    onDismiss = onDismiss,
                    centre = { middle.value },
                ),
            ) {
                com.abrah.nightmare.ui.ClipPlayer(
                    path = videoPath,
                    handle = clipHandle,
                    modifier = Modifier.fillMaxSize()
                        .viewerPicture(scale, offset, room),
                )
            }
        } else if (pager != null) {
            // ⭐⭐⭐ **Swipe between this node's pictures** — Received ⇄ Made,
            // the user's call 2026-09-22: *"in fullscreen i want to swipe to
            // upscaled img and backwards when zoomed out"*.
            //
            // ⚠⚠ `userScrollEnabled` is the load-bearing half, exactly as in
            // the Results viewer: a horizontal drag on a ZOOMED picture has to
            // pan it, not flick to the next one, or examining an edge throws
            // away the zoom that was just set up.
            // ⚠⚠ The swipe MOVES `state.viewing`, so the action row above is
            // rebound to the picture now on screen. Without this, Keep and the
            // bin would go on acting on whichever picture the viewer opened on.
            LaunchedEffect(pager.currentPage) { shownPage = pager.currentPage; onPage(pager.currentPage) }
            androidx.compose.foundation.pager.HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxSize(),
                userScrollEnabled = scale <= 1.01f,
            ) { page ->
                if (compare != null && !bands.hidden && page == comparePage) CompareInViewer(
                    after = pages[page],
                    with = compare,
                    line = line,
                    contentDescription = stringResource(R.string.canvas_cd_picture_fullscreen),
                    drawn = if (page == pager.currentPage) frameOf(pages[page], scale, offset) else frameOf(pages[page], 1f, Offset.Zero),
                    room = room,
                    span = span,
                ) else Image(
                    bitmap = pages[page],
                    contentDescription = stringResource(R.string.canvas_cd_picture_fullscreen),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .viewerPicture(
                            // ⚠ Only the page being LOOKED at carries the zoom.
                            // A neighbour peeking in at 3x is a smear.
                            if (page == pager.currentPage) scale else 1f,
                            if (page == pager.currentPage) offset else Offset.Zero,
                            room,
                        ),
                )
            }
        } else if (compare != null && !bands.hidden && comparePage == pageIndex) {
            CompareInViewer(
                after = image,
                with = compare,
                line = line,
                contentDescription = stringResource(R.string.canvas_cd_picture_fullscreen),
                drawn = frameOf(image, scale, offset),
                room = room,
                span = span,
            )
        } else {
        Image(
            bitmap = image,
            contentDescription = stringResource(R.string.canvas_cd_picture_fullscreen),
            // ⚠ Fit, never Crop: this is the one place the whole image must be
            // visible, and cropping here would hide the edges of what was made.
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                // ⚠ Room above for the actions and below for the seed, so
                // neither sits ON the picture (2026-09-17, "seed below image"),
                // and a clip so a ZOOM cannot spend it — [viewerPicture].
                .viewerPicture(scale, offset, room),
        )
        }
        }
        // ⚠⚠ The actions at the TOP, like the Results viewer's — which moved
        // there because the gesture bar and the swipe live along the bottom
        // edge, and that is just as true here. `docs/UI.md` §8.3.
        // ⚠⚠ A COLUMN, not one Row. The seed pill used to sit at the END of the
        // action row, and with five actions in front of it the pill ran off the
        // right edge — its copy and lock buttons were drawn OFF-SCREEN. Seen on
        // the phone 2026-09-15: the pill wrapped to two lines and neither button
        // was there. ⇒ Actions on one line, the seed on its own. There is no
        // shortage of vertical space over a full-screen picture and there is
        // plainly a shortage of horizontal.
        // ⚠⚠⚠ **ONE gate for the whole overlay.** Gating the BUTTONS on "this is
        // an input" and leaving the seed row and the hint ungated is how a
        // sampler's fullscreen still showed `seed random` and `tap to close`
        // after the buttons were removed — reported 2026-09-15, and it was the
        // same half-fix twice. A viewer over an INPUT shows the picture and
        // nothing else.
        // ⭐⭐ CENTRED, and the seed BELOW the picture (the user's call,
        // 2026-09-17): the row leaned right, and the seed sat in the action
        // band where it read as one more button. Sideways: [ViewerChrome].
        // ⭐ The bottom frame is the slider's: a finger that misses the strip neither closes the viewer nor turns the page
        // ([viewerZoom]'s `onPicture` keeps it from panning). ⚠ Under the buttons, which still take theirs.
        if (comparing) Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(room.bottom)
                .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } },
        )
        if (!chromeless) ViewerChrome(
            bands,
            onBack = onDismiss,
            // ⚠ Back and the eye reach 56 dp up, the column under the picture starts at 20.
            pillsAbove = 36.dp,
            actions = {
                // ⚠ White rather than the theme's colours: this row sits on the
                // picture, not on a surface, and a primary-tinted icon over an
                // arbitrary photo is a coin toss for contrast.
                if (onPick != null && onClear != null) {
                    ImageActions(onPick = onPick, onClear = onClear, tint = Color.White)
                }
                // ⭐ The SAME row the inspector draws, in the same order.
                PictureActions(
                    tint = Color.White,
                    deleteTint = Color.White,
                    isClip = videoPath != null,
                    isObject = solid != null,
                    onDelete = onDeleteOutput,
                    // ⚠ The disk KEEPS and the arrow DOWNLOADS since 2026-09-15;
                    // `onSave` was always the gallery write, so it moved rather
                    // than changed. [PictureActions] has the table.
                    onKeep = onKeep,
                    onDownload = onSave,
                    onShare = onShare,
                    onSendTo = onSendTo,
                    onStar = onStar,
                    kept = kept,
                    favourite = favourite,
                    onDisabledAction = onDisabledAction,
                    starKeptTint = com.abrah.nightmare.ui.StarKept,
                    starIdleTint = com.abrah.nightmare.ui.StarIdle,
                    onUpscale = onUpscale,
                    upscaleDisabledReason = upscaleDisabledReason,
                    deleteDisabledReason = deleteDisabledReason,
                    onSaveFrame = videoPath?.let { path ->
                        {
                            val at = clipHandle.positionMs
                            frameScope.launch {
                                val done = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    runCatching { com.abrah.nightmare.ui.saveClipFrame(frameCtx, path, at) }
                                }
                                done.onFailure { frameFailure?.failed?.invoke("save", frameFailed, it) }.onSuccess {
                                    frameFailure?.worked?.invoke("save")
                                    android.widget.Toast.makeText(frameCtx, frameSaved, android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                    onInfo = onInfo,
                    pictureKey = if (pages.size > 1) pages[shownPage] else image,
                )
            },
            // ⭐ A clip's seek bar first, nearest the picture ([com.abrah.nightmare.ui.ClipSeekBar], TG-050); Results the same.
            under = if ((videoPath == null || solid != null) && !stripRoom) null else ({
                if (videoPath != null && solid == null) com.abrah.nightmare.ui.ClipSeekBar(clipHandle, Modifier.fillMaxWidth().padding(horizontal = 12.dp))
                if (comparing) CompareStrip(line, frameOf(if (pages.size > 1) pages[shownPage] else image, scale, offset), box, { viewerLeft }, compare?.choice == true, span = span)
                else if (stripRoom) Spacer(Modifier.height(48.dp))
            }),
            // ⚠ The lock goes INSIDE the seed's own container, not in the
            // loose row: a lock icon beside save and delete has no visible subject.
            // ⚠⚠ Shown whenever a SAMPLER is upstream, not only when a seed is
            // already known. [seedFor] returns null while the sampler still says
            // `0` ("roll a new one each Run") and nothing has rolled yet — so
            // before the first Run the row vanished entirely, and with it the
            // copy button. Reported 2026-09-15 as "seed doesn't have a copy btn
            // in fullscreen": the button was never missing, the whole row was.
            // ⭐⭐ The SIZE first, in its own pill, then the seed in its own —
            // asked for 2026-09-22. Two facts about different things, so two
            // containers ([SizePill]'s note).
            pills = { stacked ->
                // ⭐ An object has no size in pixels: what it is made of stands there.
                if (solid != null) com.abrah.nightmare.three.TrianglesPill(solid, tint = Color.White)
                else {
                    SizePill(image.width, image.height, tint = Color.White)
                    if (videoPath != null) LengthPill(videoPath, tint = Color.White)
                }
                if (seed != null) {
                    SeedRow(
                        seed, tint = Color.White,
                        locked = seedLock?.locked == true,
                        onToggleLock = seedLock?.let { l -> { onToggleSeedLock(l) } },
                        stacked = stacked,
                    )
                } else if (hasSampler) {
                    SeedRow(null, tint = Color.White, stacked = stacked)
                }
            },
            foot = if (onPick != null || seed != null || onSave != null) null else ({
                Text(
                    if (scale > 1.01f) "double tap to fit" else "tap to close",
                    style = NoteTextStyle,
                    color = Color.White.copy(alpha = 0.6f),
                )
            }),
            look = if (manyLooks) ({ LookCountPill(looks!!) }) else if (lookRoom) ({ Box(Modifier.alpha(0f).clearAndSetSemantics {}) { LookCountPill(looks!!) } }) else null,
        )
    }
}

/**
 * ⭐ The band a fullscreen viewer keeps clear above (actions) and below (seed)
 * its picture. ⚠ Shared with `ResultViewer`, so both viewers frame alike.
 */
internal val VIEWER_CHROME = 96.dp

/** The room left and right of the picture, and above and below it where no chrome is drawn. */
internal val VIEWER_SIDE = 12.dp

/**
 * ⭐⭐ Swipe down closes a fullscreen viewer (the user, 2026-12-22): only at 1x, only from ABOVE the picture's top edge
 * ([viewerSwipeZone]). [drag] is how far the picture has come with the finger, px. Both viewers.
 */
@androidx.compose.runtime.Stable
internal class ViewerSwipe {
    var drag by androidx.compose.runtime.mutableFloatStateOf(0f)
    var scope: kotlinx.coroutines.CoroutineScope? = null
    var settling: kotlinx.coroutines.Job? = null
}

@Composable
internal fun rememberViewerSwipe(): ViewerSwipe {
    val scope = rememberCoroutineScope()
    return remember { ViewerSwipe() }.also { it.scope = scope }
}

/** How far down closes it, and how fast a shorter flick must be (dp, dp per second). */
private val SWIPE_CLOSE = 96.dp
private val SWIPE_FLICK = 800.dp

/** The picture going with the finger, fading a little. */
internal fun Modifier.viewerSwiped(swipe: ViewerSwipe): Modifier = graphicsLayer {
    translationY = swipe.drag
    alpha = 1f - 0.4f * (swipe.drag / (SWIPE_CLOSE.toPx() * 3f)).coerceIn(0f, 1f)
}

/** The viewer's black, letting what is behind it through as the picture leaves. */
internal fun Modifier.viewerBackdrop(swipe: ViewerSwipe, alpha: Float): Modifier = drawBehind {
    drawRect(Color.Black.copy(alpha = alpha * (1f - 0.5f * (swipe.drag / (SWIPE_CLOSE.toPx() * 3f)).coerceIn(0f, 1f))))
}

/**
 * ⭐ Where the swipe may start, px from the top: under the system's own edge (the notification shade's), down to the
 * picture's top edge at [pictureTop], and never less than the band of the buttons: a portrait leaves nothing above it.
 */
@Composable
internal fun viewerSwipeZone(bands: ViewerBands, pictureTop: Float): androidx.compose.runtime.State<ClosedFloatingPointRange<Float>> {
    val density = LocalDensity.current
    val edge = maxOf(WindowInsets.statusBars.getTop(density).toFloat(), with(density) { 24.dp.toPx() })
    val floor = maxOf(bands.top.toFloat(), edge + with(density) { VIEWER_CHROME.toPx() })
    return androidx.compose.runtime.rememberUpdatedState(edge..maxOf(floor, pictureTop))
}

/**
 * ⭐ The gesture itself, on the viewer's OUTER box. ⚠ It takes the finger only once it has gone DOWN past the slop, more
 * down than sideways, and nothing else has it: the pager keeps its swipe, the buttons their taps, a second finger its pinch.
 */
internal fun Modifier.viewerSwipeDown(
    swipe: ViewerSwipe,
    atRest: () -> Boolean,
    zone: () -> ClosedFloatingPointRange<Float>,
    onDismiss: () -> Unit,
): Modifier = composed {
    val dismiss = androidx.compose.runtime.rememberUpdatedState(onDismiss)
    val from = androidx.compose.runtime.rememberUpdatedState(zone)
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!atRest() || down.position.y !in from.value()) return@awaitEachGesture
            val speed = androidx.compose.ui.input.pointer.util.VelocityTracker()
            var ours = false
            var closing = false
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (event.changes.count { it.pressed } > 1) break
                    if (!ours && change.isConsumed) break
                    val gone = change.position - down.position
                    speed.addPosition(change.uptimeMillis, change.position)
                    if (!ours) {
                        val slop = viewConfiguration.touchSlop
                        if (gone.y < -slop || kotlin.math.abs(gone.x) > maxOf(slop, gone.y)) break
                        if (gone.y > slop) { ours = true; swipe.settling?.cancel() }
                    }
                    if (!change.pressed) {
                        if (ours) change.consume()
                        closing = ours && gone.y > 0f &&
                            (gone.y > SWIPE_CLOSE.toPx() || speed.calculateVelocity().y > SWIPE_FLICK.toPx())
                        break
                    }
                    if (ours) {
                        change.consume()
                        swipe.drag = (gone.y - viewConfiguration.touchSlop).coerceAtLeast(0f)
                    }
                }
            } finally {
                if (closing) dismiss.value()
                else if (swipe.drag > 0f) swipe.settling = swipe.scope?.launch {
                    androidx.compose.animation.core.animate(swipe.drag, 0f) { v, _ -> swipe.drag = v }
                }
            }
        }
    }
}

/**
 * ⭐⭐ The viewer chrome's REAL height, top row and bottom pills, measured rather than assumed.
 *
 * ⚠⚠ [VIEWER_CHROME] was a guess: the top row is the status-bar inset + 32 dp + an icon row + 8 dp,
 * the bottom the navigation inset + 20 dp + the pills (+ the page count), both past 96 dp on most
 * phones, so a tall narrow picture ran under the buttons and the seed (Telegram #6291, 2026-10-15).
 * Both viewers measure their bands here and keep the picture clear of them; [VIEWER_CHROME] is the
 * floor until the first measure.
 */
@androidx.compose.runtime.Stable
internal class ViewerBands(hidden: androidx.compose.runtime.MutableState<Boolean> = mutableStateOf(false)) {
    var top by androidx.compose.runtime.mutableIntStateOf(0)
    var bottom by androidx.compose.runtime.mutableIntStateOf(0)
    /** Sideways: the information's column and the actions'. */
    var left by androidx.compose.runtime.mutableIntStateOf(0)
    var right by androidx.compose.runtime.mutableIntStateOf(0)

    /** Sideways: what failed here, along the top edge; 0 when nothing did. */
    var notice by androidx.compose.runtime.mutableIntStateOf(0)

    /** ⭐ GitHub #157: every button and pill hidden, the picture alone ([ViewerChrome]). */
    var hidden by hidden
}

/**
 * ⭐ A bottom corner's two controls, both viewers. The eye is the one left when the chrome is hidden, where a person finds it again (GitHub #157:
 * "a button that hides all buttons ... in the bottom corner so it's easy to find when invisible"). ⭐ Left of it Back (the user, 2026-12-31: "add a
 * back icon to the left of the eye for fullscreen views"), which goes with the other buttons.
 */
@Composable
private fun ViewerCorner(bands: ViewerBands, onBack: () -> Unit, modifier: Modifier) = Row(modifier) {
    // ⚠ Its place stays when it is hidden: sideways the eye would jump from under the finger.
    if (bands.hidden) Spacer(Modifier.size(48.dp))
    else CornerIcon(com.abrah.nightmare.ui.BackCurvedIcon, R.string.mb_back, onBack)
    CornerIcon(
        if (bands.hidden) com.abrah.nightmare.ui.VisibilityIcon else com.abrah.nightmare.ui.VisibilityOffIcon,
        if (bands.hidden) R.string.viewer_show_buttons else R.string.viewer_hide_buttons,
        onClick = { bands.hidden = !bands.hidden },
        alpha = if (bands.hidden) 0.5f else 0.85f,
    )
}

@Composable
private fun CornerIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, hint: Int, onClick: () -> Unit, alpha: Float = 0.85f) =
    HintIconButton(onClick = onClick, hint = stringResource(hint)) { Icon(icon, contentDescription = null, tint = Color.White.copy(alpha = alpha)) }

/**
 * ⭐⭐ **Everything a fullscreen viewer draws round its picture**, the one layout of both viewers.
 *
 * Upright: the [actions] in a row at the top; [under] (a clip's seek bar, the before/after strip), the [pills] and the [foot]
 * (the count) under the picture. ⭐⭐ Sideways the frame is limited left and right instead (the user, 2026-12-29: "we shouldnt
 * obstruct the frame ... move the icons to one side and bottom info to the other"): what the picture IS on the left with Back and the eye
 * under it, what can be DONE with it on the right, two across in the upright order, and only [under] below the picture.
 * ⚠ Nothing here may lie on the picture: each part measures itself into [bands] and [room] keeps the frame clear of it.
 */
@Composable
internal fun androidx.compose.foundation.layout.BoxScope.ViewerChrome(
    bands: ViewerBands,
    pillsAbove: androidx.compose.ui.unit.Dp,
    actions: @Composable () -> Unit,
    /** ⚠ Null when there is nothing under the picture: an empty slot would keep room for it. */
    under: (@Composable () -> Unit)?,
    /** `true`: a narrow column, so a pill puts its value under its name. */
    pills: @Composable (stacked: Boolean) -> Unit,
    foot: (@Composable () -> Unit)?,
    /** ⭐ Which look this is, directly above the [pills] ([LookCountPill]); null when there is only one. */
    look: (@Composable () -> Unit)? = null,
    /** ⭐ What the phone's Back does here. */
    onBack: () -> Unit,
) {
    com.abrah.nightmare.ui.ViewerBarsAway()
    if (!viewerSideways()) {
        if (!bands.hidden) Column(
            Modifier.align(Alignment.TopCenter).viewerBand(bands, top = true).statusBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                // ⚠ `docs/UI.md` §7.2 — an inset is not padding.
                Modifier.padding(top = 32.dp, end = 8.dp, bottom = 8.dp, start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) { actions() }
            // ⭐ What failed here (a save, a share, an upscale), under the buttons that did it; the picture makes room.
            com.abrah.nightmare.ui.FailureNotice(Modifier.padding(horizontal = 16.dp))
        }
        ViewerCorner(bands, onBack, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 4.dp, bottom = 8.dp))
        if (!bands.hidden) Column(
            Modifier
                .align(Alignment.BottomCenter)
                .viewerBand(bands, top = false)
                .testTag("viewer-bottom")
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            // ⭐ Room between the size / seed pills and the page count under them (the user,
            // 2026-10-09: the pills sat on top of the pagination).
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            under?.invoke()
            look?.invoke()
            ViewerPills(above = pillsAbove) { pills(false) }
            foot?.invoke()
        }
        return
    }
    val room = bands.room()
    // ⭐ As upright; here between the two columns, along the top edge.
    if (!bands.hidden) androidx.compose.foundation.layout.Box(
        Modifier.align(Alignment.TopCenter).padding(start = room.start, end = room.end).onSizeChanged { bands.notice = it.height },
    ) { com.abrah.nightmare.ui.FailureNotice(Modifier.statusBarsPadding().padding(8.dp)) }
    val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    Column(
        Modifier
            .align(Alignment.CenterStart)
            .fillMaxHeight()
            .onSizeChanged { bands.left = it.width }
            .windowInsetsPadding(bars.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
            .padding(start = VIEWER_SIDE, top = VIEWER_SIDE, bottom = 8.dp)
            // ⚠ One width whatever it says, or a longer seed would resize the picture at a swipe.
            .width(VIEWER_INFO),
    ) {
        // ⚠ The scroll only as tall as what it holds, and not there when hidden: a scroll takes every touch on it, and full height
        // it left a strip beside the picture where no tap, swipe or pinch reached the viewer.
        Box(Modifier.weight(1f)) {
            if (!bands.hidden) Column(
                Modifier.testTag("viewer-info").verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) { foot?.invoke(); look?.invoke(); pills(true) }
        }
        ViewerCorner(bands, onBack, Modifier)
    }
    if (bands.hidden) return
    ViewerActionGrid(
        Modifier
            .align(Alignment.CenterEnd)
            .onSizeChanged { bands.right = it.width }
            .windowInsetsPadding(bars.only(WindowInsetsSides.End + WindowInsetsSides.Vertical))
            .padding(end = 8.dp, top = 8.dp, bottom = 8.dp),
        actions,
    )
    if (under != null) {
        androidx.compose.runtime.DisposableEffect(bands) { onDispose { bands.bottom = 0 } }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                // ⚠ Up to the columns, not the picture's own edges: at rest the slider's handle stands ON the picture's right edge.
                .padding(start = room.start - VIEWER_SIDE, end = room.end - VIEWER_SIDE)
                .onSizeChanged { bands.bottom = it.height }
                .testTag("viewer-bottom")
                .windowInsetsPadding(bars.only(WindowInsetsSides.Bottom))
                .padding(bottom = 4.dp)
                // ⚠ A clip's bar comes once the player is ready: its room is there from the start.
                .heightIn(min = 48.dp),
            contentAlignment = Alignment.Center,
        ) { under() }
    }
}

/** The width of the information beside a picture held sideways: a seed of ten digits and its two buttons. */
private val VIEWER_INFO = 124.dp

/** ⭐ A viewer's actions sideways: cells of 48 dp, read across, as few columns as the height allows and two from five on. */
@Composable
private fun ViewerActionGrid(modifier: Modifier, actions: @Composable () -> Unit) =
    androidx.compose.ui.layout.Layout(actions, modifier.testTag("viewer-actions")) { all, c ->
        val cell = 48.dp.roundToPx()
        val high = (c.maxHeight / cell).coerceAtLeast(1)
        val across = maxOf(if (all.size > 4) 2 else 1, (all.size + high - 1) / high)
        val down = (all.size + across - 1) / across
        val placed = all.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(cell, cell)) }
        layout(across * cell, down * cell) { placed.forEachIndexed { i, p -> p.place(i % across * cell, i / across * cell) } }
    }

/** The bottom corner that is [ViewerCorner]'s alone: twice 48 dp and the 4 beside them. */
internal val VIEWER_CORNER = 100.dp

/**
 * ⭐ The size and the seed under a fullscreen picture, both viewers: centred on the SCREEN (the user, 2026-12-22). The
 * bottom corner is Back's and the eye's: pills too wide to stay beside it go [above] it, on two lines where one is too narrow.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ViewerPills(above: androidx.compose.ui.unit.Dp, tag: String = "viewer-pills", content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content = {
        androidx.compose.foundation.layout.FlowRow(
            Modifier.testTag(tag),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) { content() }
    }, modifier = Modifier.fillMaxWidth()) { measurables, c ->
        val p = measurables.first().measure(c.copy(minWidth = 0, minHeight = 0, maxWidth = c.maxWidth - 8.dp.roundToPx()))
        val lift = if (p.width + 2 * VIEWER_CORNER.roundToPx() <= c.maxWidth) 0 else above.roundToPx()
        layout(c.maxWidth, p.height + lift) { p.place((c.maxWidth - p.width) / 2, 0) }
    }
}

@Composable
internal fun rememberViewerBands(): ViewerBands {
    val hidden = remember { mutableStateOf(false) }
    // ⚠ Fresh ones for the other way round: a row's height says nothing about a column.
    val sideways = viewerSideways()
    return remember(sideways) { ViewerBands(hidden) }
}

/** ⚠ FIRST in a band's chain, before its insets and padding, so it measures all of it. */
internal fun Modifier.viewerBand(bands: ViewerBands, top: Boolean): Modifier =
    onSizeChanged { if (top) bands.top = it.height else bands.bottom = it.height }

/** ⭐ Sideways, for a viewer: every window wider than high, a tablet's too. */
@Composable
@androidx.compose.runtime.ReadOnlyComposable
internal fun viewerSideways(): Boolean =
    androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

/** ⭐ The room a viewer keeps on each side of its picture ([ViewerBands.room]). */
internal data class ViewerRoom(
    val top: androidx.compose.ui.unit.Dp,
    val bottom: androidx.compose.ui.unit.Dp,
    val start: androidx.compose.ui.unit.Dp = VIEWER_SIDE,
    val end: androidx.compose.ui.unit.Dp = VIEWER_SIDE,
)

/**
 * ⭐ The room the picture keeps: upright above and below it, the band plus a gap and never less than [VIEWER_CHROME];
 * sideways at its left and right, and below it only what [ViewerChrome] draws there. None with the chrome hidden (GitHub #157).
 * ⚠⚠ Until 1.6.492 sideways had none and the buttons lay on the picture: the two bands left a stamp-sized picture,
 * and the answer was columns, not an unlimited frame.
 */
@Composable
internal fun ViewerBands.room(): ViewerRoom {
    if (hidden) return ViewerRoom(VIEWER_SIDE, VIEWER_SIDE)
    val sideways = viewerSideways()
    // A tablet keeps its bars, and a phone its gesture handle ([com.abrah.nightmare.ui.ViewerBarsAway]).
    val bars = WindowInsets.systemBars
    val above = bars.getTop(LocalDensity.current)
    val below = bars.getBottom(LocalDensity.current)
    return with(LocalDensity.current) {
        if (sideways) ViewerRoom(
            top = if (notice == 0) VIEWER_SIDE + above.toDp() else notice.toDp(),
            bottom = if (bottom == 0) VIEWER_SIDE + below.toDp() else bottom.toDp(),
            start = maxOf(VIEWER_CHROME, left.toDp() + VIEWER_SIDE),
            end = maxOf(VIEWER_CHROME.takeIf { right == 0 } ?: 0.dp, right.toDp() + VIEWER_SIDE),
        ) else ViewerRoom(maxOf(VIEWER_CHROME, top.toDp() + 8.dp), maxOf(VIEWER_CHROME, bottom.toDp() + 8.dp))
    }
}

/** ⭐ The middle of the picture's room, px, in a viewer of [box]: what it is centred on and zooms about. */
internal fun ViewerRoom.centreIn(box: IntSize, density: androidx.compose.ui.unit.Density): Offset = with(density) {
    val l = start.toPx(); val t = top.toPx()
    Offset(l + (box.width - l - end.toPx()) / 2f, t + (box.height - t - bottom.toPx()) / 2f)
}

/**
 * ⭐⭐⭐ **The picture inside a fullscreen viewer** — the chrome band, the
 * zoom, and the CLIP that keeps the second inside the first.
 *
 * ⚠⚠⚠ Asked for 2026-09-22: *"in zoom views dont allow zoom to leak
 * towards the top and bottom icons/text, pls set boundary for it."* Both viewers
 * already reserved [VIEWER_CHROME] with `padding`, but `graphicsLayer` scales
 * the drawing AFTER layout — at 3x the picture simply drew over the action row
 * and the seed pill, which are the two things a person is reading while they
 * zoom. `clipToBounds` before the layer is what confines it; the padding alone
 * never could.
 *
 * ⚠⚠ ONE function, both viewers (`FullscreenImage` here and
 * `ResultViewer`). They had two copies of the same four lines and the comment in
 * the second already claimed it matched the first — the horizontal inset did
 * not (8 vs 12), so they were unified here rather than left to drift again.
 */
/**
 * ⭐⭐⭐ **The zoom gesture a fullscreen viewer answers to** — one definition,
 * both viewers.
 *
 * Pinch to zoom about the point under the fingers, drag to pan once zoomed,
 * double tap in and out, single tap to close at 1x only.
 *
 * ⚠⚠⚠ **It consumes ONLY when the gesture is really ours** — two fingers
 * down, or already zoomed in. `detectTransformGestures` consumes every event it
 * sees, so a one-finger drag at 1x never reached the pager underneath and
 * swiping between pictures did nothing at all. Reported from the phone
 * 2026-09-10 against the Results viewer, and the canvas viewer had the same
 * `detectTransformGestures` until a pager was put under it too (2026-09-22).
 *
 * ⚠⚠ [scale] and [offset] are passed as STATE, not as values: the gesture
 * lambda outlives the composition that created it (`pointerInput` is keyed on
 * [key]), so a captured `Float` would be the zoom level from whenever the
 * pointer handler last restarted.
 *
 * @param bounds the viewer's size, for [clampOffset]. `IntSize.Zero` disables
 *   clamping — measure the box and pass it, or a fling puts the picture off
 *   screen with no way back but closing the viewer.
 */
internal fun Modifier.viewerZoom(
    key: Any?,
    scale: androidx.compose.runtime.MutableState<Float>,
    offset: androidx.compose.runtime.MutableState<Offset>,
    bounds: () -> IntSize,
    onDismiss: () -> Unit,
    /**
     * ⭐ A tap on the left or right [EDGE_TAP] of the viewer at 1x: -1 or +1, at once, with no slide (a tester,
     * Saved #7314: "switch with one press on the left/right side without an animation, like in Telegram").
     * Null: the whole picture is the tap that closes.
     */
    onEdgeTap: ((Int) -> Unit)? = null,
    /** ⭐ The middle of the picture's room, what [viewerPicture] scales about: the bands above and below are not alike. */
    centre: () -> Offset = { Offset(bounds().width / 2f, bounds().height / 2f) },
    /** ⭐ False where a finger is not on the picture's side of the viewer: the slider's frame. */
    onPicture: (Offset) -> Boolean = { true },
): Modifier {
    fun clampOffset(o: Offset, sc: Float): Offset {
        val b = bounds()
        if (b.width == 0 || b.height == 0) return o
        return Offset(
            o.x.coerceIn(-b.width * (sc - 1f) / 2f, b.width * (sc - 1f) / 2f),
            o.y.coerceIn(-b.height * (sc - 1f) / 2f, b.height * (sc - 1f) / 2f),
        )
    }
    // ⚠⚠ `detectTapGestures` calls a finger that wandered and came up a TAP, so any drag down the picture at 1x closed the
    // viewer (found with [viewerSwipeDown], 2026-12-22). Set by the first gesture below, read by the second.
    val wandered = java.util.concurrent.atomic.AtomicBoolean(false)
    return this
        .pointerInput(key) {
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false)
                wandered.set(false)
                if (!onPicture(first.position)) return@awaitEachGesture
                val before = scale.value
                do {
                    val event = awaitPointerEvent()
                    val fingers = event.changes.count { it.pressed }
                    if (event.changes.any { it.id == first.id && (it.position - first.position).getDistance() > viewConfiguration.touchSlop }) wandered.set(true)
                    if (fingers > 1 || scale.value > 1.01f) {
                        val next = (scale.value * event.calculateZoom()).coerceIn(1f, 8f)
                        val pan = event.calculatePan()
                        val centroid = event.calculateCentroid(useCurrent = false)
                        val b = bounds()
                        // ⚠⚠ The point under the fingers STAYS under the fingers.
                        // `graphicsLayer` scales about the centre, so zooming
                        // about a centroid means moving the layer by the
                        // difference — without it the picture zooms towards its
                        // middle and the detail being examined slides away.
                        val v = centroid - centre()
                        val moved =
                            if (next != scale.value && b.width > 0) {
                                v - (v - offset.value) * (next / scale.value) + pan
                            } else {
                                offset.value + pan
                            }
                        scale.value = next
                        // ⚠ Snapping home at 1x: a pan that leaves the picture
                        // off-centre at rest is a viewer needing tidying before
                        // it can be read.
                        offset.value = if (next <= 1.01f) Offset.Zero else clampOffset(moved, next)
                        // ⚠ Only the changes that actually MOVED. Consuming a
                        // bare down would eat the tap that closes the viewer.
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (event.changes.any { it.pressed })
                // ⭐ GitHub #66 (a Results clip will not zoom, the canvas one does): once per gesture,
                // so the phone tells "the pinch never arrived" from "it arrived and the clip did not scale".
                if (scale.value != before) android.util.Log.i("NmViewer", "zoom $before -> ${scale.value} on $key")
            }
        }
        .pointerInput(key) {
            detectTapGestures(
                // ⚠ Double tap is the fast way in and the fast way out. A pinch
                // on a phone held one-handed is awkward, and this is the gesture
                // every photo viewer already answers to.
                onDoubleTap = { at ->
                    android.util.Log.i("NmViewer", "double tap at ${scale.value} on $key")
                    if (scale.value > 1.01f) {
                        scale.value = 1f
                        offset.value = Offset.Zero
                    } else {
                        scale.value = 3f
                        val v = at - centre()
                        offset.value = clampOffset(v - v * 3f, 3f)
                    }
                },
                // ⚠⚠ A single tap closes ONLY at 1x. While zoomed a tap is the
                // end of a pan that moved less than the slop, and closing on it
                // would throw away the zoom the user just set up — the way out
                // is back, or double tap out first.
                onTap = { if (scale.value <= 1.01f && !wandered.get()) onDismiss() },
            )
        }
        // ⚠⚠ AFTER the tap detector, so it sees the Main pass first: it consumes the up of an edge tap, which
        // cancels the detector's close, and fires on the up instead of after the double-tap wait. A drag is
        // consumed by the pager, so `waitForUpOrCancellation` gives null and the swipe stays a swipe.
        .then(
            if (onEdgeTap == null) Modifier else Modifier.pointerInput(key) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (scale.value > 1.01f || !onPicture(down.position)) return@awaitEachGesture
                    val side = when {
                        down.position.x < size.width * EDGE_TAP -> -1
                        down.position.x > size.width * (1f - EDGE_TAP) -> 1
                        else -> return@awaitEachGesture
                    }
                    val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                    if ((up.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
                    up.consume()
                    onEdgeTap(side)
                }
            },
        )
}

/** ⭐ How much of the viewer's width, on each side, is a tap to the previous or next picture ([viewerZoom]). */
internal const val EDGE_TAP = 0.3f

/**
 * ⭐ What an edge tap does in both viewers: the picture before or after, and nothing at the first and the last.
 * ⚠ A JUMP, not `animateScrollToPage`: the tester asked for no animation (Saved #7314), and a jump cannot be
 * cancelled half way by the next quick tap (the Results grid's lesson, 2026-10-10).
 */
internal fun edgeTapPages(pager: androidx.compose.foundation.pager.PagerState, scope: kotlinx.coroutines.CoroutineScope): (Int) -> Unit = { side ->
    val to = pager.currentPage + side
    if (to in 0 until pager.pageCount) scope.launch { pager.scrollToPage(to) }
}

internal fun Modifier.viewerPicture(
    scale: Float,
    offset: Offset,
    /** ⭐ From [ViewerBands.room]: what the chrome really takes. */
    room: ViewerRoom,
): Modifier = this
    .padding(
        start = room.start,
        end = room.end,
        top = room.top,
        bottom = room.bottom,
    )
    .clipToBounds()
    .graphicsLayer {
        scaleX = scale
        scaleY = scale
        translationX = offset.x
        translationY = offset.y
    }
