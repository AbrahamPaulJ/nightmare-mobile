package com.abrah.nightmare.ui

import kotlinx.coroutines.launch
import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import com.abrah.nightmare.ui.StudioTextButton
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import com.abrah.nightmare.canvas.ResultGroup
import androidx.compose.material.icons.filled.Info
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import com.abrah.nightmare.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.canvas.Result
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.abrah.nightmare.canvas.rememberViewerBands
import com.abrah.nightmare.canvas.ViewerChrome
import com.abrah.nightmare.canvas.centreIn
import com.abrah.nightmare.canvas.room
import com.abrah.nightmare.canvas.viewerBackdrop
import com.abrah.nightmare.canvas.viewerSwipeDown
import com.abrah.nightmare.canvas.viewerSwiped
import com.abrah.nightmare.canvas.viewerPicture
import com.abrah.nightmare.canvas.viewerZoom
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged

/**
 * ⭐⭐ Pictures the user kept, each with the graph that made it.
 *
 * ⚠⚠ **The point of this tab is the FLOW, not the picture.** The gallery
 * already holds pictures; what it cannot hold is "make another one like this".
 * So every card leads with what would let you do that — the prompt, the model,
 * the seed — and its primary action is **Open the flow**, not "view".
 */
@Composable
fun ResultsScreen(
    /**
     * ⭐⭐ GROUPS, not a flat list. A 10x10 sweep is a hundred cards that bury
     * every other picture in the tab, so a batch is one entry that opens into
     * its items. ⚠ An ordinary render is a group of one, so the list has a
     * single shape and no row has to branch on "is this a batch".
     */
    groups: List<ResultGroup>,
    results: List<Result>,
    /** ⭐ The flow on the canvas keeps every Run by itself ([com.abrah.nightmare.MediaOutputNode.autosaves]): what the empty page says. */
    autosave: Boolean = false,
    /** ⭐ Whether the Favourites chip is the one selected. */
    favouritesOnly: Boolean = false,
    onFavouritesOnly: (Boolean) -> Unit = {},
    /** ⭐ The filter beside it, kept by the caller so it outlives this screen (GitHub #253). */
    filterState: androidx.compose.runtime.MutableState<ResultFilter>,
    /**
     * ⭐⭐ What a result can be filtered by — `HarnessViewModel.resultTags`.
     * Defaulted so a golden and a preview need no view model.
     */
    tagsOf: (Result) -> com.abrah.nightmare.ResultTags = {
        com.abrah.nightmare.ResultTags(emptySet(), "")
    },
    /** ⭐ Reads what [tagsOf] needs off the main thread; the filter opens when it returns. */
    readTags: suspend (List<Result>) -> Unit = {},
    /** ⚠ False while the first listing is still being read: an empty list is then not "nothing kept". */
    read: Boolean = true,
    /** ⭐ …and it could not be read at all ([com.abrah.nightmare.HarnessViewModel.resultsFailed]). */
    readFailed: Boolean = false,
    /**
     * ⭐⭐ Ids the user has long-pressed into a selection. Empty means normal
     * browsing — the mode is the SET being non-empty rather than a flag, so
     * there is no way for "in selection mode with nothing selected" to exist.
     */
    selected: Set<String> = emptySet(),
    onToggleSelect: (Result) -> Unit = {},
    /** ⚠ With the ids the filters SHOW: "All" picked hidden pictures too, and Delete then took them. */
    onSelectAll: (List<String>) -> Unit = {},
    /** ⚠ Drops selected ids a filter change has hidden, so an action never reaches what is off screen. */
    onRetainSelection: (Set<String>) -> Unit = {},
    onClearSelection: () -> Unit = {},
    onDeleteSelected: () -> Unit = {},
    /** ⚠ A batch goes as a whole — see [BatchCard]. */
    onDeleteGroup: (ResultGroup) -> Unit = {},
    /** ⭐ Write the selected pictures into the phone's gallery. */
    onSaveSelected: () -> Unit = {},
    /** ⭐ Save one result to the gallery. */
    onSave: (Result) -> Unit = {},
    /** ⭐ A song as an MP3 in the phone's Music folder (GitHub #254). */
    onSaveMp3: (Result) -> Unit = {},
    /** ⭐ Save every picture in a batch, as ONE action with one message. */
    onSaveGroup: (ResultGroup) -> Unit = {},
    /** ⭐ Hand the FLOW that made it to another app, as importable JSON. */
    onShareFlow: (Result) -> Unit = {},
    /** ⭐ Star or un-star one result — the same flag the canvas's star sets. */
    onToggleFavourite: (Result) -> Unit = {},
    /** ⚠ Thumbnails are decoded lazily by the caller and may not be ready yet. */
    thumbnailFor: (String) -> ImageBitmap?,
    onOpenFlow: (Result) -> Unit,
    /** ⭐ False while a run has the canvas: Open flow is greyed, its hold still says what it is. */
    canOpenFlow: Boolean = true,
    /**
     * ⭐ Open [Result] full screen, with the list the grid shows (Favourites and the filter applied): the one a swipe
     * pages through. GitHub #137: a favourite's swipe ran on into pictures that were not favourites.
     */
    onView: (Result, List<Result>) -> Unit,
    onDelete: (Result) -> Unit,
    onDiskBytes: Long,
    modifier: Modifier = Modifier,
    /** ⭐ The picture at size for the big preview. Falls back to the thumbnail. */
    imageFor: (String) -> ImageBitmap? = thumbnailFor,
    /** ⚠ True once a result's PNG has failed to decode — see [UnreadablePicture]. */
    unreadable: (String) -> Boolean = { false },
    /** ⭐ Info — what made it, from the stored flow. */
    detailsFor: (Result) -> List<Pair<String, String>> = { emptyList() },
    /** ⭐ GitHub #33: what its Info can send to the open flow ([InfoTransfer]); null offers nothing. */
    transferFor: (Result) -> InfoTransfer? = { null },
    /** ⭐ Diagnose from its Info ([ResultInfoDialog]): null where it cannot be. */
    diagnoseFor: (Result) -> DiagnoseOffer? = { null },
    /** ⭐ The report of the run that made it, kept with the result ([com.abrah.nightmare.canvas.ResultsStore.keepLog]). */
    logFor: (Result) -> String? = { null },
    /** ⭐ Upscale with an installed upscaler; the enlarged picture becomes a new item. */
    onUpscale: (Result, String, Int, Int) -> Unit = { _, _, _, _ -> },
    /** ⭐ UltraFix ([com.abrah.nightmare.UltraFix]) from the same chooser; null hides it. */
    onUltraFix: ((Result, com.abrah.nightmare.UltraFix.Params) -> Unit)? = null,
    /** ⭐ Edit face on a kept picture ([com.abrah.nightmare.canvas.FaceEditSheet]), after Upscale in both rows. */
    onEditFace: ((Result, Map<String, String>) -> Boolean)? = null,
    /** ⭐ Saved #8051: true when it asked for the face model (the download popup) instead ([com.abrah.nightmare.HarnessViewModel.askFaceModel]). */
    onEditFaceAsk: ((Result) -> Boolean)? = null,
    upscalers: List<UpscalerRow> = emptyList(),
    onInstallUpscaler: (com.abrah.nightmare.UpscalerSpec) -> Unit = {},
    /** ⭐ Non-null while an upscale runs, naming it. */
    upscaling: String? = null,
    /** ⭐ …and while an Output's own runs too: the buttons wait for that one as well, but its notice and its Cancel are on the canvas. */
    upscalerBusy: String? = upscaling,
    /** ⭐ GitHub #195: Upscale the selection, one picture after another, with the same chooser (id of the button, scale). */
    onUpscaleSelected: (List<Result>, String, Int, Int) -> Unit = { _, _, _, _ -> },
    /** ⭐ GitHub #195: "n of m" while a selection upscales; null otherwise. */
    upscaleBatch: Pair<Int, Int>? = null,
    /** ⭐ Stop the running upscale: one, a selection's (GitHub #195) or UltraFix. */
    onCancelUpscale: () -> Unit = {},
    /** ⭐ GitHub #189: the chooser's dropdown picked a model for a button (the preference Settings writes). */
    onChooseUpscaler: ((com.abrah.nightmare.UpscaleSlot, String) -> Unit)? = null,
    /** ⭐ Share these results as pictures/clips (false) or as their flows (true). */
    onShareResults: (Collection<String>, Boolean) -> Unit = { _, _ -> },
    /** ⭐ A short refusal or notice, as a toast. */
    onToast: (String) -> Unit = {},
    /** ⭐ Star or un-star every selected result — no confirm, it is undoable. */
    onStarSelected: () -> Unit = {},
    /** ⭐ Send the shown picture into a flow ([SendToDialog]). */
    onSendTo: (Result) -> Unit = {},
    /** ⭐ Go through the selection one at a time, keep or delete each ([ReviewSheet], GitHub #101), in grid order. */
    onReviewSelected: (List<String>) -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // ⚠ One dialog for the whole list, not one per card — the same reason the
    // models screen hoists its delete confirm.
    var deleting by remember { mutableStateOf<Result?>(null) }
    // ⚠ Its own flag: deleting a SELECTION is a different question from
    // deleting one picture, and its confirm has to name a count.
    var deletingSelection by remember { mutableStateOf(false) }
    var deletingBatch by remember { mutableStateOf<ResultGroup?>(null) }

    // ⚠ The picture in the big frame, per tab. Null shows the newest.
    var shownId by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<Result?>(null) }
    var upscalingPick by remember { mutableStateOf<Result?>(null) }
    /** ⭐ GitHub #195: the pictures the chooser is asking about, when it was opened from the selection bar. */
    var upscalingBatchPick by remember { mutableStateOf<List<Result>?>(null) }
    var confirmingDownload by remember { mutableStateOf(false) }
    /** ⭐ The ids a Share popup is asking about — one, or the selection. */
    var sharing by remember { mutableStateOf<List<String>?>(null) }
    val onlyPictureToFlow = stringResource(R.string.results_only_picture_to_flow)
    val faceNotClip = stringResource(R.string.face_edit_not_clip)
    val notObject = stringResource(R.string.pictures_only_object)
    var editingFace by remember { mutableStateOf<Result?>(null) }
    editingFace?.let { r -> FaceEditFor(r, imageFor, onEditFace, onToast) { editingFace = null } }

    Column(modifier.fillMaxSize()) {
        if (results.isEmpty()) {
            if (!read || readFailed) {
                // ⚠ The page's own, with no ✕: closed, it said "Loading" with nothing on its way.
                if (readFailed) ErrorNotice(stringResource(R.string.results_not_read), Modifier.padding(top = 16.dp), reportable = true)
                else Text(
                    stringResource(R.string.load_loading),
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp),
                )
                return@Column
            }
            // ⚠⚠ Says HOW to fill it.
            Text(
                stringResource(if (autosave) R.string.results_empty_autosave else R.string.results_empty),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp),
            )
            return@Column
        }
        val all = groups.flatMap { it.items }
        // ⭐⭐⭐ **The filter, beside Favourites**, asked for 2026-09-22; every field since GitHub #117 ([ResultFilter]).
        var filter by filterState
        var filtering by remember { mutableStateOf(false) }
        // ⚠ The FIRST opening waits for the read. A picture kept later is one small flow, read where it is asked for.
        var tagsRead by remember { mutableStateOf(false) }
        if (filtering && !tagsRead) LaunchedEffect(Unit) { readTags(all); tagsRead = true }
        val items = all
            .filter { !favouritesOnly || it.favourite }
            // ⭐ GitHub #117: every filter in one [ResultFilter]; its rules and their reasons live there.
            .filter { r -> !filter.active || filter.matches(r, tagsOf(r)) }
        val selecting = selected.isNotEmpty()
        LaunchedEffect(items, selected) {
            val visible = items.mapTo(HashSet()) { it.id }
            if (selected.any { it !in visible }) onRetainSelection(visible)
        }

        // ⭐⭐ A PERSISTENT notice while an upscale runs — a toast is gone in
        // seconds and an upscale is not (the user's call, 2026-09-17).
        upscaling?.let { UpscalingNotice(it, upscaleBatch, onCancelUpscale) }

        // ⭐ Sideways (GitHub #95): two panes. The picture takes the left half at its full height, and everything else
        // is stacked on the right, so the frame is not the strip left under a portrait layout's rows.
        val sideways = shortWindow()
        // ⭐ All / Favourites — pills you TAP (the user's call, 2026-09-17: the
        // swipe belongs to the picture, which walks between results).
        val filterRow: @Composable () -> Unit = { Column { Row(
            Modifier.fillMaxWidth().padding(top = if (sideways) 0.dp else 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (fav in listOf(false, true)) {
                val on = favouritesOnly == fav
                Surface(
                    onClick = { onFavouritesOnly(fav) },
                    shape = RoundedCornerShape(20.dp),
                    color = if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                    border = if (on) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Text(
                        stringResource(if (fav) R.string.results_favourites else R.string.all),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = if (on) MaterialTheme.colorScheme.onSecondaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            // ⚠ The dot says the list is not showing everything — a filter that
            // is ON and invisible is how someone concludes their pictures were
            // deleted.
            val filtered = filter.active
            HintIconButton(onClick = { filtering = true }, hint = stringResource(R.string.results_cd_filter), modifier = Modifier.size(36.dp)) {
                Icon(
                    FilterIcon,
                    contentDescription = null,
                    tint = if (filtered) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // ⭐⭐⭐ **Clearing a filter takes ONE tap, not three.** Asked for
            // 2026-09-22: *"add a clear btn to the right of filter if filter is
            // active"*.
            //
            // ⚠⚠ Only while something IS filtered — a permanent ✕ beside the
            // funnel would be a control that does nothing most of the time, and
            // the pair then reads as one two-part widget rather than as a state.
            // ⚠ It is the same `onClear` the dialog's own button calls, so the
            // two cannot come to mean different things.
            if (filtered) {
                HintIconButton(
                    onClick = { filter = ResultFilter() },
                    hint = stringResource(R.string.results_cd_clear_filter),
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
            // ⭐ While anything is hidden, how many, and the one way back to every picture: the filter outlives the screen
            // (GitHub #253), so what hides them may be from hours ago, and the funnel's colour alone did not say so.
            if (items.size < all.size) Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.results_filter_shown, items.size, all.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                StudioTextButton(
                    onClick = { filter = ResultFilter(); if (favouritesOnly) onFavouritesOnly(false) },
                    modifier = Modifier.testTag(RESULTS_SHOW_ALL_TAG),
                ) { Text(stringResource(R.string.results_show_all)) }
            }
        } }
        // ⚠ Sideways the row moves into the right pane, unless no picture passed the filter: it holds the way out.
        if (!sideways || items.isEmpty()) filterRow()
        if (filtering && tagsRead) {
            ResultFilterSheet(
                filter = filter,
                options = remember(all) { ResultFilterOptions.of(all, tagsOf) },
                shown = items.size,
                total = all.count { !favouritesOnly || it.favourite },
                onChange = { filter = it },
                onDismiss = { filtering = false },
            )
        }
        if (items.isEmpty()) {
            Text(
                stringResource(emptyResultsText(filtered = filter.active)),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp),
            )
            return@Column
        }

        // ⭐⭐ The big preview FOLDS like a sheet: a handle above the grid hides it, and the grid
        // takes the screen (GitHub #25, 2026-10-15). ⚠ Open, the grid still keeps two full rows
        // and a peek of the third ([RESULT_GRID_ROWS]), smaller thumbnails ([RESULT_THUMB_MIN]):
        // the reporter saw three pictures under a frame that took the rest.
        var previewOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
        val gridRows = resultGridHeight(maxWidth)
        val roomHigh = maxHeight
        // ⭐⭐ The big frame SWIPES between results, and the grid follows it
        // (the user's call, 2026-09-17). ⚠ Two effects, one per direction, each
        // a no-op when the other side already agrees — so they cannot chase.
        // ⚠⚠ A shown picture that is GONE (deleted, filtered away) means the one that took its
        // index, not index 0 (the user, 2026-10-11: after a delete the grid ignored every tap
        // until Favourites and back). 0 sent the pager to page 0 while it settled where it was,
        // and the two effects below wrote over each other forever — `ResultsDeleteTest`.
        var lastShownIndex by remember { androidx.compose.runtime.mutableIntStateOf(0) }
        val shownIndex = items.indexOfFirst { it.id == shownId }
            .takeIf { it >= 0 } ?: lastShownIndex.coerceIn(0, items.lastIndex)
        androidx.compose.runtime.SideEffect { lastShownIndex = shownIndex }
        // ⭐ A new pager for a new LIST (All / Favourites, a filter), opened on the shown picture: the old one's page
        // index belongs to another list (GitHub #119: "switching back and forth between all and favorites" flashed).
        // ⚠⚠ ONE state that the page count AND the page keys read (GitHub #126, #130, Saved #8129/#8203): each lambda
        // captured its own `items`, so after All / Favourites or a filter the pager could count the new list while a
        // key still read the old, shorter one, `IndexOutOfBoundsException: Index 1 out of bounds for length 1`.
        val currentItems by androidx.compose.runtime.rememberUpdatedState(items)
        // ⚠⚠ `remember(keys)`, not a `key(…)` group: a group whose key changed left the grid's lambda below
        // un-recomposed, so Favourites kept showing every picture (GitHub #130's video, `ResultsFavouritesTest`).
        val pager = remember(favouritesOnly, filter) {
            androidx.compose.foundation.pager.PagerState(currentPage = shownIndex, pageCount = { currentItems.size })
        }
        // ⚠⚠ The page the pager SETTLED on, and only when that changes (GitHub #119: "when an image has finished
        // generating while in the gallery page, the image above the tools would flash"). Keyed on `items.size` too, it
        // ran as a picture landed, BEFORE the pager had followed its page to where the list moved it, and wrote the
        // picture now at the old index over the one being looked at. The pager follows its page by key itself.
        LaunchedEffect(pager) {
            androidx.compose.runtime.snapshotFlow { pager.settledPage }.collect { page ->
                currentItems.getOrNull(page)?.let { if (it.id != shownId) shownId = it.id }
            }
        }
        // ⚠⚠ A JUMP, not `animateScrollToPage` (the user, 2026-10-10: a second quick tap on the grid
        // "isnt registered"). A tap during the slide cancelled it, the pager SETTLED where it had
        // stopped, and the effect above wrote that page's id over the second tap — so it took a
        // third. A jump finishes in the frame; a swipe still slides under the finger.
        LaunchedEffect(shownIndex) {
            if (pager.currentPage != shownIndex) pager.scrollToPage(shownIndex)
        }
        // ⚠ The pager's page while a finger moves it, so the tools follow a swipe; else the shown picture, which a
        // list change cannot move for the frame before the pager catches up (GitHub #119).
        val shown = (if (pager.isScrollInProgress) items.getOrNull(pager.currentPage) else null)
            ?: items.getOrNull(shownIndex) ?: items.first()

        val frame: @Composable (Modifier) -> Unit = { frameModifier -> androidx.compose.foundation.pager.HorizontalPager(
            state = pager,
            key = { currentItems.getOrNull(it)?.id ?: "gone-$it" },
            modifier = frameModifier,
        ) { i ->
            val r = currentItems.getOrNull(i) ?: return@HorizontalPager
            Box(
                Modifier
                    .fillMaxSize()
                    // ⭐ Observe-only (Initial pass, nothing consumed): did a touch
                    // reach the big frame at all? With `NmViewer: open` from the
                    // view model it splits "the tap never arrived" from "it
                    // arrived and was not a click" — the fullscreen viewer broke
                    // twice with nothing in any log (2026-09-27, 2026-10-01).
                    .pointerInput(r.id) {
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                e.changes.filter { it.pressed && !it.previousPressed }.forEach {
                                    android.util.Log.i("NmViewer", "down on ${r.id} selecting=$selecting picture=${imageFor(r.id) != null || thumbnailFor(r.id) != null}")
                                }
                                e.changes.filter { !it.pressed && it.previousPressed }.forEach {
                                    android.util.Log.i("NmViewer", "up on ${r.id} consumed=${it.isConsumed}")
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val clip = r.videoPath
                // ⭐⭐ A clip PLAYS in the big frame, looping — the same player the
                // fullscreen viewer uses. ⚠ Only the page in view, so a swipe
                // does not leave players running off-screen.
                if (clip != null && i == pager.currentPage) {
                    // ⚠ Under the box that takes the tap, as the player: a sideways drag here is the pager's, and it turns once by itself.
                    if (r.isObject) com.abrah.nightmare.three.ObjectView(
                        java.io.File(clip), Modifier.fillMaxSize(), still = (imageFor(r.id) ?: thumbnailFor(r.id))?.asAndroidBitmap(),
                    ) else com.abrah.nightmare.ui.ClipPlayer(
                        path = clip,
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)),
                        muted = true,
                    )
                    Box(
                        Modifier.fillMaxSize().clickable {
                            if (selecting) onToggleSelect(r) else onView(r, items)
                        },
                    )
                } else {
                    (imageFor(r.id) ?: thumbnailFor(r.id))?.let { bmp ->
                        Image(
                            bitmap = bmp,
                            contentDescription = stringResource(R.string.cd_open_fullscreen),
                            // ⚠ Fit, not Crop: the honest view, edges included.
                            contentScale = ContentScale.Fit,
                            // ⚠⚠ Sized to the PICTURE's shape before the clip (the user, 2026-10-10:
                            // "add rounded corner for image in focus"): clipping the whole frame
                            // rounded the letterbox, and the picture inside kept square corners.
                            // The fullscreen viewer stays square.
                            modifier = Modifier
                                .aspectRatio(bmp.width.toFloat() / bmp.height.coerceAtLeast(1))
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { if (selecting) onToggleSelect(r) else onView(r, items) },
                        )
                    } ?: run { if (unreadable(r.id)) UnreadablePicture() }
                }
            }
        } }

        // ⭐⭐ ONE action row. While selecting it BECOMES the selection's row —
        // no second bar at the top (the user's call, 2026-09-17).
        // ⭐ Sideways the right pane is half the window: the count, All and the way out get the filters' line, the icons this one.
        val selectionHead: @Composable () -> Unit = { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.results_selected, selected.size), Modifier.weight(1f), style = NoteTextStyle, color = MaterialTheme.colorScheme.primary)
            StudioTextButton(onClick = { onSelectAll(items.map { it.id }) }) { Text(stringResource(R.string.all)) }
            HintIconButton(onClick = onClearSelection, hint = stringResource(R.string.results_cd_stop_selecting), modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
            }
        } }
        val controls: @Composable () -> Unit = { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val onSurface = MaterialTheme.colorScheme.onSurface
            if (selecting) {
                if (!sideways) Text(
                    stringResource(R.string.results_selected, selected.size),
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 8.dp),
                )
                // ⚠⚠ An EQUAL SHARE each, not a fixed 40dp — see the other
                // branch. The share also does the Spacer's old job of pushing
                // the controls away from the count.
                val small = Modifier.weight(1f).height(40.dp)
                // ⚠ A gap from the count: contained, its edge touched "3 selected".
                if (!sideways) StudioTextButton(onClick = { onSelectAll(items.map { it.id }) }, modifier = Modifier.padding(start = 8.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(stringResource(R.string.all))
                }
                // ⭐ Star the selection — no confirm, a star is one tap to undo.
                val allStarred = all.filter { it.id in selected }.let { sel -> sel.isNotEmpty() && sel.all { it.favourite } }
                HintIconButton(onClick = onStarSelected, hint = stringResource(if (allStarred) R.string.results_cd_unstar_selected else R.string.results_cd_star_selected), modifier = small) {
                    Icon(
                        Icons.Filled.Star,
                        contentDescription = null,
                        tint = if (allStarred) StarKept else StarIdle,
                    )
                }
                // ⭐ Review the selection picture by picture (GitHub #101). ⚠ Grid order, what the person sees.
                HintIconButton(onClick = { onReviewSelected(items.map { it.id }.filter { it in selected }) }, hint = stringResource(R.string.results_cd_review_selected), modifier = small) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = onSurface)
                }
                // ⭐ GitHub #195: Upscale the selection, picture after picture. ⚠ Refuses by name while another upscale
                // runs, through the SAME [upscaleRefusal] the single button asks (a clip is skipped inside the batch).
                HintIconButton(onClick = {
                    val no = upscaleRefusal(context, 0, 0, false, upscalerBusy)
                    if (no != null) onToast(no)
                    else upscalingBatchPick = items.filter { it.id in selected }
                }, hint = stringResource(R.string.results_cd_upscale_selected), modifier = small) {
                    Icon(
                        UpscaleIcon, contentDescription = null,
                        tint = onSurface.copy(alpha = if (upscalerBusy == null) 1f else 0.38f),
                    )
                }
                HintIconButton(onClick = { deletingSelection = true }, hint = stringResource(R.string.results_cd_delete_selected), modifier = small) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
                HintIconButton(onClick = { confirmingDownload = true }, hint = stringResource(R.string.results_cd_save_selected), modifier = small) {
                    Icon(
                        DownloadIcon,
                        contentDescription = null,
                        tint = onSurface,
                    )
                }
                HintIconButton(onClick = { sharing = selected.toList() }, hint = stringResource(R.string.results_cd_share_selected), modifier = small) {
                    Icon(ShareIcon, contentDescription = null, tint = onSurface)
                }
                if (!sideways) HintIconButton(onClick = onClearSelection, hint = stringResource(R.string.results_cd_stop_selecting), modifier = small) {
                    Icon(Icons.Filled.Close, contentDescription = null, tint = onSurface)
                }
            } else {
                // ⚠⚠⚠ **An EQUAL SHARE of the row each, not a fixed size.**
                // 40dp was the last fix (seven 48dp icons pushed Open off a 360dp
                // phone, golden `history-360`) and it ran out again: eight 40dp
                // buttons are 320dp, and a 320dp phone has 288dp here, so Open
                // was squeezed to a speck (`NarrowSweep`, 2026-09-23). A share
                // is 36dp there — the 24dp icon still fits — and wider on a
                // wider phone, so the row can never outgrow the screen again.
                val small = Modifier.weight(1f).height(40.dp)
                HintIconButton(onClick = { deleting = shown }, hint = stringResource(R.string.cd_delete_result), modifier = small) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
                HintIconButton(onClick = { onToggleFavourite(shown) }, hint = stringResource(if (shown.favourite) R.string.results_cd_remove_favourite else R.string.results_cd_add_favourite), modifier = small) {
                    Icon(
                        Icons.Filled.Star,
                        contentDescription = null,
                        tint = if (shown.favourite) StarKept else StarIdle,
                    )
                }
                HintIconButton(onClick = { onSave(shown) }, hint = stringResource(if (shown.isObject) R.string.picture_cd_save_object else R.string.results_cd_save_gallery), modifier = small) {
                    Icon(DownloadIcon, contentDescription = null, tint = onSurface)
                }
                // ⭐ A song's own, beside the download that saves it as a clip.
                if (shown.isSong) HintIconButton(onClick = { onSaveMp3(shown) }, hint = stringResource(R.string.results_cd_save_mp3), modifier = small) {
                    Icon(MusicIcon, contentDescription = null, tint = onSurface)
                }
                HintIconButton(onClick = { sharing = listOf(shown.id) }, hint = stringResource(R.string.err_share), modifier = small) {
                    Icon(ShareIcon, contentDescription = null, tint = onSurface)
                }
                // ⭐ Send into a flow, after share. ⚠ Shown on a clip too and
                // refusing by name, as Upscale does beside it.
                HintIconButton(onClick = {
                    if (shown.videoPath != null) onToast(onlyPictureToFlow)
                    else onSendTo(shown)
                }, hint = stringResource(R.string.picture_cd_send_to_flow), modifier = small) {
                    Icon(SendToIcon, contentDescription = null, tint = onSurface)
                }
                // ⚠ Always SHOWN, refusing by name (the user's call, 2026-09-17):
                // a button that vanishes on a clip teaches nothing.
                HintIconButton(onClick = {
                    val no = upscaleRefusal(context, shown.width, shown.height, shown.videoPath != null, upscalerBusy, shown.isObject)
                    if (no != null) onToast(no) else upscalingPick = shown
                }, hint = stringResource(R.string.results_cd_upscale_picture), modifier = small) {
                    Icon(
                        UpscaleIcon, contentDescription = null,
                        tint = onSurface.copy(alpha = if (upscalerBusy == null) 1f else 0.38f),
                    )
                }
                // ⭐ Edit face, after Upscale, refusing a clip by name as Upscale does.
                onEditFace?.let {
                    HintIconButton(onClick = {
                        if (shown.videoPath != null) onToast(if (shown.isObject) notObject else faceNotClip) else if (onEditFaceAsk?.invoke(shown) != true) editingFace = shown
                    }, hint = stringResource(R.string.face_edit_open), modifier = small) {
                        Icon(Icons.Filled.Face, contentDescription = null, tint = onSurface)
                    }
                }
                HintIconButton(onClick = { info = shown }, hint = stringResource(R.string.picture_cd_info_picture), modifier = small) {
                    Icon(Icons.Filled.Info, contentDescription = null, tint = onSurface)
                }
                // ⭐⭐⭐ **A normal icon in the row** — the user's call,
                // 2026-09-22: *"make the open result icon same size and space it
                // properly like the other icon, its a normal item in that row"*.
                //
                // ⚠⚠ It was a filled `Button` pushed to the far right by a
                // `Spacer(weight(1f))`, which made it a different size, a
                // different colour and a different distance from its neighbours
                // than the seven icons before it — for no difference in what it
                // does. ⚠ Still the flow ICON and never the words (the user,
                // 2026-09-17, twice).
                HintIconButton(onClick = { onOpenFlow(shown) }, hint = stringResource(R.string.open_flow), modifier = small, enabled = canOpenFlow) {
                    Icon(
                        ShareFlowIcon,
                        contentDescription = null,
                        tint = if (canOpenFlow) onSurface else onSurface.copy(alpha = 0.38f),
                    )
                }
            }
        }
        Text(
            modifier = Modifier.fillMaxWidth(),
            text = listOfNotNull(
                shown.prompt?.takeIf { it.isNotBlank() },
                stringResource(R.string.results_kept_mb, results.size, onDiskBytes shr 20),
            ).joinToString(" · "),
            style = NoteTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        ) }
        // ⭐ The grid — small previews. Tap shows it above; long-press selects,
        // and while selecting a tap toggles.
        // ⭐⭐ It FOLLOWS the frame: a swipe to a picture whose preview is off
        // screen scrolls that preview into view (the user's ask, 2026-10-06).
        // ⚠ Only when not already fully visible — a tap on a visible preview
        // must not make the grid jump under the finger.
        val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
        LaunchedEffect(shownIndex) {
            val info = grid.layoutInfo
            val seen = info.visibleItemsInfo.firstOrNull { it.index == shownIndex }
            val inside = seen != null && seen.offset.y >= info.viewportStartOffset &&
                seen.offset.y + seen.size.height <= info.viewportEndOffset
            if (!inside) grid.animateScrollToItem(shownIndex)
        }
        val thumbs: @Composable (Modifier, Boolean) -> Unit = { gridModifier, frameShown -> androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            state = grid,
            // ⭐ Four across on most phones with 8dp gutters (Violet Studio), more on a wide screen.
            columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(RESULT_THUMB_MIN),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = LocalSheetTail.current),
            modifier = gridModifier,
        ) {
            items(items.size, key = { items[it].id }) { i ->
                val r = items[i]
                HistoryThumb(
                    thumb = thumbnailFor(r.id),
                    unreadable = unreadable(r.id),
                    inFrame = r.id == shown.id,
                    picked = r.id in selected,
                    favourite = r.favourite,
                    isClip = r.videoPath != null,
                    isObject = r.isObject,
                    label = resultTileLabel(context, r, i + 1, items.size),
                    // ⚠ Folded, there is no frame to show it in: a tap opens it full screen.
                    onClick = {
                        if (selecting) onToggleSelect(r)
                        else { shownId = r.id; if (!frameShown) onView(r, items) }
                    },
                    onLongClick = { onToggleSelect(r) },
                )
            }
        } }
        if (sideways) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            frame(Modifier.weight(1f).fillMaxHeight().padding(bottom = 4.dp))
            Column(Modifier.weight(1f).fillMaxHeight()) {
                if (selecting) selectionHead() else filterRow()
                controls()
                thumbs(Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp), true)
            }
        } else Column(Modifier.fillMaxSize()) {
            if (previewOpen) frame(Modifier.fillMaxWidth().weight(1f).padding(top = 10.dp))
            controls()
            // ⭐ The sheet's handle: a tap folds or opens, a drag up folds and down opens.
            ResultsSheetHandle(open = previewOpen, onOpen = { previewOpen = it })
            thumbs(
                // ⚠ Open: at least [gridRows] tall, at most half the room beyond it is the frame's.
                Modifier.fillMaxWidth().then(
                    if (previewOpen) Modifier.height(maxOf(gridRows, roomHigh * 0.45f)) else Modifier.weight(1f),
                ),
                previewOpen,
            )
        }
        }
    }

    info?.let { r -> ResultInfoDialog(detailsFor(r), onClose = { info = null }, transfer = transferFor(r), onDiagnose = diagnoseFor(r), log = logFor(r)) }

    var ultrafixing by remember { mutableStateOf<Result?>(null) }
    ultrafixing?.let { r -> UltraFixFor(r, onUltraFix) { ultrafixing = null } }
    upscalingPick?.let { r ->
        UpscalePicker(
            upscalers = upscalers,
            onUltraFix = onUltraFix?.let { { upscalingPick = null; ultrafixing = r } },
            onPick = { id, scale, creativity -> upscalingPick = null; onUpscale(r, id, scale, creativity) },
            width = r.width,
            height = r.height,
            onInstall = onInstallUpscaler,
            onChooseUpscaler = onChooseUpscaler,
            onDismiss = { upscalingPick = null },
        )
    }
    // ⭐ GitHub #195: the SAME chooser for the selection; the picture count replaces UltraFix and the size gate.
    upscalingBatchPick?.let { picked ->
        UpscalePicker(
            upscalers = upscalers,
            onPick = { id, scale, creativity -> upscalingBatchPick = null; onUpscaleSelected(picked, id, scale, creativity) },
            onInstall = onInstallUpscaler,
            onChooseUpscaler = onChooseUpscaler,
            onDismiss = { upscalingBatchPick = null },
            batchCount = picked.size,
        )
    }

    // ⭐⭐ Share asks WHAT — the picture or the flow that made it — and, for a
    // selection, says how many (the user's call, 2026-09-17).
    sharing?.let { ids ->
        val n = ids.size
        StudioDialog(
            onDismissRequest = { sharing = null },
            title = { Text(pluralStringResource(R.plurals.results_share_count, n, n)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudioButton(
                        onClick = { sharing = null; onShareResults(ids, false) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(pluralStringResource(R.plurals.results_share_images, n, n)) }
                    StudioOutlinedButton(
                        onClick = { sharing = null; onShareResults(ids, true) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(pluralStringResource(R.plurals.results_share_workflows, n, n)) }
                }
            },
            confirmButton = {},
            dismissButton = { StudioOutlinedButton(onClick = { sharing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (confirmingDownload) {
        StudioDialog(
            onDismissRequest = { confirmingDownload = false },
            title = { Text(stringResource(R.string.results_save_selected_title, selected.size)) },
            text = {
                Text(
                    stringResource(saveSelectedBody(results, selected), com.abrah.nightmare.ImageSaver.FOLDER)
                )
            },
            confirmButton = {
                StudioButton(onClick = { confirmingDownload = false; onSaveSelected() }) {
                    Text(stringResource(R.string.results_save_count, selected.size))
                }
            },
            dismissButton = { StudioOutlinedButton(onClick = { confirmingDownload = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    // ⚠ Every delete here asks through [ConfirmDelete], and says DELETE: it was
    // "Forget" on this screen alone, a fourth verb for the one action (the
    // user's call, 2026-09-15 — one word). `docs/UI.md` §8.2.
    deletingBatch?.let { g ->
        ConfirmDelete(
            title = stringResource(R.string.results_delete_batch_title),
            body = stringResource(R.string.results_delete_batch_body, g.size),
            confirmLabel = stringResource(R.string.results_delete_count, g.size),
            onConfirm = { onDeleteGroup(g) },
            onDismiss = { deletingBatch = null },
        )
    }

    if (deletingSelection) {
        ConfirmDelete(
            title = stringResource(R.string.results_delete_selected_title, selected.size),
            body = stringResource(R.string.results_delete_selected_body),
            confirmLabel = stringResource(R.string.results_delete_count, selected.size),
            onConfirm = onDeleteSelected,
            onDismiss = { deletingSelection = false },
        )
    }

    deleting?.let { r ->
        ConfirmDelete(
            title = stringResource(R.string.results_delete_picture_title),
            body = stringResource(R.string.results_delete_picture_body),
            onConfirm = { onDelete(r) },
            onDismiss = { deleting = null },
        )
    }
}

/**
 * ⭐⭐ A kept picture full screen — **swipeable, with the params behind an ⓘ.**
 *
 * ⚠⚠ The picture gets the screen. The first version stacked every param under
 * it in a scrolling column, so on a phone the thing you opened was a strip at
 * the top with a wall of text below it. Asked for from the phone, 2026-09-10:
 * prioritise going fullscreen, move the params to an info icon.
 *
 * ⚠⚠ **Swiping walks the set you opened from** — the batch when it is a batch,
 * the whole tab otherwise — because comparing two renders means going back and
 * forth between them, and closing and reopening for each is the interaction
 * that makes people stop comparing. Same shape as DreamUI's viewer.
 *
 * ⚠ Params come out of the STORED FLOW, not from fields beside it: the graph is
 * already kept verbatim, so a second copy would be two things to keep in step.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ResultViewer(
    /** ⭐ The set being walked, in order. Never empty. */
    items: List<Result>,
    startIndex: Int,
    imageFor: (String) -> ImageBitmap?,
    /**
     * ⭐ Shown while [imageFor] is still decoding (it loads async and returns
     * null until it's ready) — same fallback shape as the big pager on
     * [ResultsScreen]. Without it, swiping to a picture not yet in the cache
     * showed a BLANK page for as long as the full-size decode took.
     */
    thumbnailFor: (String) -> ImageBitmap? = imageFor,
    /** ⭐ GitHub #237: a picture at its own size, or null when [imageFor]'s has all of it. For the page that has settled. */
    wholeFor: (suspend (String) -> ImageBitmap?)? = null,
    /** ⚠ True once a result's PNG has failed to decode — see [UnreadablePicture]. */
    unreadable: (String) -> Boolean = { false },
    detailsFor: (Result) -> List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onOpenFlow: (Result) -> Unit,
    /** ⭐ False while a run has the canvas: Open flow is greyed, its hold still says what it is. */
    canOpenFlow: Boolean = true,
    /** ⭐ GitHub #33: what its Info can send to the open flow ([InfoTransfer]). */
    transferFor: (Result) -> InfoTransfer? = { null },
    /** ⭐ Diagnose from its Info ([ResultInfoDialog]): null where it cannot be. */
    diagnoseFor: (Result) -> DiagnoseOffer? = { null },
    /** ⭐ The report of the run that made it, kept with the result ([com.abrah.nightmare.canvas.ResultsStore.keepLog]). */
    logFor: (Result) -> String? = { null },
    onDelete: (Result) -> Unit,
    /** ⭐ Write this picture into the phone's gallery. */
    onSave: (Result) -> Unit = {},
    /** ⭐ A song as an MP3, as the Results row's. */
    onSaveMp3: (Result) -> Unit = {},
    /** ⭐ Hand this picture to another app. */
    onShare: (Result) -> Unit = {},
    /** ⭐ Star it from the viewer — where a favourite is usually decided. */
    onToggleFavourite: ((Result) -> Unit)? = null,
    /** ⭐ Send this picture into a flow ([SendToDialog]). */
    onSendTo: ((Result) -> Unit)? = null,
    /**
     * ⭐⭐⭐ **Upscale from HERE too.** Asked for 2026-09-22 — the Results
     * ROW had the button and the fullscreen viewer did not, which is where a
     * person decides a picture is worth enlarging.
     *
     * ⚠ The upscalers and the in-flight name come with it, because this draws
     * the SAME [UpscalePicker] and asks the SAME [upscaleRefusal]; a viewer
     * with its own copy of either would be the N−1-of-N bug again.
     */
    upscalers: List<UpscalerRow> = emptyList(),
    /** ⭐ The upscaler at work, an Output's own too: the button is dimmed and says so. */
    upscaling: String? = null,
    onUpscale: ((Result, String, Int, Int) -> Unit)? = null,
    onInstallUpscaler: (com.abrah.nightmare.UpscalerSpec) -> Unit = {},
    /** ⭐ GitHub #189: the chooser's dropdown picked a model for a button. */
    onChooseUpscaler: ((com.abrah.nightmare.UpscaleSlot, String) -> Unit)? = null,
    onToast: (String) -> Unit = {},
    onUltraFix: ((Result, com.abrah.nightmare.UltraFix.Params) -> Unit)? = null,
    /** ⭐ Edit face on a kept picture ([com.abrah.nightmare.canvas.FaceEditSheet]), after Upscale in both rows. */
    onEditFace: ((Result, Map<String, String>) -> Boolean)? = null,
    /** ⭐ Saved #8051: true when it asked for the face model (the download popup) instead ([com.abrah.nightmare.HarnessViewModel.askFaceModel]). */
    onEditFaceAsk: ((Result) -> Boolean)? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // ⭐ The page in view's player, for Save this frame ([saveClipFrame]).
    val clipHandle = rememberClipHandle()
    val frameScope = androidx.compose.runtime.rememberCoroutineScope()
    var upscalingPick by remember { mutableStateOf<Result?>(null) }
    // ⚠ One state for the count and the pages, as the Results frame's pager (GitHub #126, #130).
    val viewerItems by androidx.compose.runtime.rememberUpdatedState(items)
    val pager = androidx.compose.foundation.pager.rememberPagerState(
        initialPage = startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)),
        pageCount = { viewerItems.size },
    )
    var showInfo by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    // ⭐⭐⭐ **40dp, not the 48dp default** — the same size the Results row
    // uses, and for the same reason.
    //
    // ⚠⚠⚠ This row is EIGHT actions. At 48dp that is 384dp of buttons on a
    // 360dp screen, so the last one was clipped to a sliver — which is what
    // *"the vertical purple line in fullscreen"* was (2026-09-22): the open-flow
    // button's fill, with its icon cut off. `PictureActions` hit exactly this
    // and dropped to 32dp; this row has more width to play with because it has
    // no surrounding sheet padding.
    // ⚠ 36dp since Edit face made it NINE (2026-10-21): 9 × 36 = 324dp fits a 360dp phone; 9 × 40 would not.
    val viewerIcon = Modifier.size(36.dp)
    var editingFace by remember { mutableStateOf<Result?>(null) }
    editingFace?.let { r -> FaceEditFor(r, imageFor, onEditFace, onToast) { editingFace = null } }
    // ⚠⚠ STATE objects, not values: they are handed to [viewerZoom], whose
    // gesture lambda outlives the composition that built it.
    val scaleState = remember { mutableStateOf(1f) }
    val offsetState = remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var scale by scaleState
    var offset by offsetState
    var box by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    // ⭐ The chrome's real height, measured as the canvas viewer does ([com.abrah.nightmare.canvas.ViewerBands]).
    val bands = rememberViewerBands()
    val room = bands.room()
    // ⚠ Swiping to a new picture starts it unzoomed. Carrying a 3x zoom onto
    // the next one shows a corner of something the user has not seen whole.
    // ⚠ Turning the phone ([box]) too: the offset belongs to the other shape.
    LaunchedEffect(pager.currentPage, box) {
        scale = 1f
        offset = androidx.compose.ui.geometry.Offset.Zero
    }
    val current = items.getOrNull(pager.currentPage) ?: items.first()
    // ⭐⭐ GitHub #237: the settled page's picture at its own size, one only. ⚠ After [imageFor]'s, and again when that one changes
    // (a new look, [com.abrah.nightmare.canvas.ResultsStore.replaceLook]); let go as soon as another page settles.
    var whole by remember { mutableStateOf<Pair<String, ImageBitmap>?>(null) }
    val settled = items.getOrNull(pager.settledPage)?.takeIf { it.videoPath == null }?.id
    val quick = settled?.let(imageFor)
    LaunchedEffect(settled, quick) {
        whole = null
        if (settled == null || quick == null || wholeFor == null) return@LaunchedEffect
        // ⚠ A page passed on the way to another is not worth 67 MB.
        kotlinx.coroutines.delay(200)
        whole = wholeFor(settled)?.let { settled to it }
    }
    // ⭐ Swipe down closes, from above the picture ([com.abrah.nightmare.canvas.viewerSwipeDown]), as on the canvas.
    val swipe = com.abrah.nightmare.canvas.rememberViewerSwipe()
    val viewerDensity = androidx.compose.ui.platform.LocalDensity.current
    val swipeZone = com.abrah.nightmare.canvas.viewerSwipeZone(
        bands,
        if (current.width <= 0 || current.height <= 0 || current.isObject) 0f else com.abrah.nightmare.canvas.viewerFrame(
            current.width, current.height, box, room, viewerDensity, 1f, androidx.compose.ui.geometry.Offset.Zero,
        ).top,
    )
    val pictureCentre = androidx.compose.runtime.rememberUpdatedState(room.centreIn(box, viewerDensity))
    // ⚠ One picture has none to turn to, and its edges close it like the middle, as on the canvas.
    val edgeTap = if (items.size > 1) com.abrah.nightmare.canvas.edgeTapPages(pager, frameScope) else null

    Box(
        Modifier
            .fillMaxSize()
            .viewerBackdrop(swipe, 0.96f)
            .viewerSwipeDown(swipe, { scaleState.value <= 1.01f }, { swipeZone.value }, onDismiss)
            // ⚠⚠ The tap-to-close lives on the PICTURE now, not on this Box:
            // a `clickable` here would swallow the pinch before it reached the
            // image. Tapping the letterboxed margin still closes, because the
            // Image fills the Box.
            ,
    ) {
        // ⭐⭐ **Pinch to zoom, and the pager gets out of the way while zoomed.**
        //
        // ⚠⚠ It was a plain `Image` inside the pager, so the one gesture people
        // make on a full-screen picture did nothing at all. Reported from the
        // phone, 2026-09-10.
        //
        // ⚠⚠ `userScrollEnabled` is the load-bearing half: a horizontal drag on
        // a zoomed picture must PAN it, not flick to the next one — otherwise
        // examining detail near an edge throws away the zoom you just set up.
        // The canvas viewer solves the same conflict the same way
        // (`CanvasScreen.FullscreenImage`).
        androidx.compose.foundation.pager.HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize().viewerSwiped(swipe),
            // ⚠ Nor on a 3D object, whose drag turns it: the arrows and the line between them turn the page ([com.abrah.nightmare.three.PagesLine]).
            userScrollEnabled = scale <= 1.01f && !current.isObject,
        ) { page ->
            val item = viewerItems.getOrNull(page) ?: return@HorizontalPager
            // ⭐⭐ A kept CLIP plays, exactly as it does in the canvas viewer, and ZOOMS like a picture (GitHub #66):
            // the player is a `TextureView` now ([com.abrah.nightmare.ui.ClipPlayer]), so [viewerPicture] scales it.
            // ⚠ The gesture is the same [viewerZoom] the pictures use (pinch, double tap, pan, tap to close at 1x), on
            // the player's PARENT (below).
            //
            // ⚠ `videoPath` is the COPY in the results directory
            // ([Result.videoPath]), so a clip starred three launches ago still
            // plays -- the one the graph produced is in `cacheDir`.
            val clip = item.videoPath
            // ⚠ Drawn on the page in view alone: each one holds a drawing thread and its own memory.
            if (clip != null && item.isObject && page == pager.currentPage) {
                com.abrah.nightmare.three.ObjectPage(clip, imageFor(item.id) ?: thumbnailFor(item.id), room, onDismiss)
                return@HorizontalPager
            }
            if (clip != null && !item.isObject) {
                // ⚠⚠ GitHub #66: the gesture box sat ABOVE the player as a sibling, and on the phone it saw no touch at
                // all (a probe at the Initial pass logged nothing while the window got every pinch): in the pager the
                // player's Android view won the hit test. A PARENT gets every touch on its child, whichever wins.
                Box(
                    Modifier
                        .fillMaxSize()
                        .onSizeChanged { box = it }
                        .viewerZoom(
                            key = page,
                            scale = scaleState,
                            offset = offsetState,
                            bounds = { box },
                            onDismiss = onDismiss,
                            onEdgeTap = edgeTap, centre = { pictureCentre.value },
                        ),
                ) {
                    com.abrah.nightmare.ui.ClipPlayer(
                        path = clip,
                        handle = clipHandle.takeIf { page == pager.currentPage },
                        modifier = Modifier
                            .fillMaxSize()
                            .viewerPicture(scale, offset, room),
                    )
                }
                return@HorizontalPager
            }
            (imageFor(item.id) ?: thumbnailFor(item.id))?.let { small ->
                // ⚠ Not while the smaller one covers the screen: thousands of pixels drawn small flicker in fine detail.
                val close = scale > 1.01f || (small.width < box.width && small.height < box.height)
                val bmp = whole?.takeIf { close && it.first == item.id }?.second ?: small
                Image(
                    bitmap = bmp,
                    contentDescription = item.batchLabel.ifBlank { stringResource(R.string.cd_kept_picture) },
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        // ⚠⚠⚠ **[viewerZoom], the same gesture the canvas
                        // viewer answers to.** It consumes ONLY when the
                        // gesture is really ours — two fingers down, or already
                        // zoomed in — so a one-finger drag at 1x falls through
                        // to the pager, which is exactly the swipe.
                        // `detectTransformGestures` consumes everything, and
                        // with it here swiping to the next picture did nothing
                        // at ALL. Reported from the phone 2026-09-10; one
                        // function since 2026-09-22, so the next fix lands on
                        // both viewers.
                        // ⚠ `bounds` is the page's own size, so a pan cannot
                        // fling the picture off screen.
                        .onSizeChanged { box = it }
                        .viewerZoom(
                            key = page,
                            scale = scaleState,
                            offset = offsetState,
                            bounds = { box },
                            onDismiss = onDismiss,
                            onEdgeTap = edgeTap, centre = { pictureCentre.value },
                        )
                        // ⚠⚠ Clear of the actions above and the seed below,
                        // and CLIPPED to that band so a zoom cannot draw over
                        // either — the same function the canvas viewer calls.
                        // ⚠⚠⚠ AFTER [viewerZoom], never before (GitHub #157): a gesture inside the scaled layer
                        // reads its pointer in the layer's coordinates, so a finger moving d px panned d / zoom,
                        // eight times too slow at 8x. The canvas viewer has its gesture on the outer box.
                        .viewerPicture(scale, offset, room),
                )
            } ?: run {
                if (unreadable(item.id)) UnreadablePicture(
                    color = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxSize().pointerInput(page) {
                        detectTapGestures(onTap = { onDismiss() })
                    },
                )
            }
        }

        // ⚠⚠ The actions at the TOP upright: along the bottom edge they sat where the gesture bar and the thumb's swipe are
        // (2026-09-10). The seed WITH its copy button, the size and the count BELOW the picture (2026-09-17).
        // ⚠ Order is the card's order still: destructive, then secondary, then
        // the primary action last. `docs/UI.md` requires the same SET on every
        // surface showing one picture; the same arrangement is what makes
        // muscle memory safe between them. ⭐ Sideways: [com.abrah.nightmare.canvas.ViewerChrome].
        ViewerChrome(
            bands,
            onBack = onDismiss,
            pillsAbove = if (items.size > 1) 8.dp else 36.dp,
            // ⭐ A clip's seek bar first, nearest the picture ([ClipSeekBar], TG-050); the canvas viewer draws the same.
            under = if (current.videoPath == null || current.isObject) null else ({ ClipSeekBar(clipHandle, Modifier.fillMaxWidth().padding(horizontal = 12.dp)) }),
            // ⭐⭐ The SIZE first, in its own pill, then the seed in its own —
            // asked for 2026-09-22, and the same pair the canvas viewer draws.
            pills = { stacked ->
                if (current.width > 0 && !current.isObject) {
                    com.abrah.nightmare.canvas.SizePill(
                        current.width, current.height,
                        tint = androidx.compose.ui.graphics.Color.White,
                    )
                }
                current.videoPath?.let { path ->
                    if (current.isObject) com.abrah.nightmare.three.TrianglesPill(path, current.triangles, tint = androidx.compose.ui.graphics.Color.White)
                    else com.abrah.nightmare.canvas.LengthPill(path, current.clipLength, tint = androidx.compose.ui.graphics.Color.White)
                }
                current.seed?.let { seed ->
                    com.abrah.nightmare.canvas.SeedRow(
                        seed = seed,
                        tint = androidx.compose.ui.graphics.Color.White,
                        stacked = stacked,
                    )
                }
            },
            // ⚠ Position in the set, only when there IS a set. "1 of 1" is noise.
            foot = if (items.size <= 1) null else ({
                val count: @Composable () -> Unit = { Text(
                    "${pager.currentPage + 1} / ${items.size}" +
                        current.batchLabel.let { if (it.isBlank()) "" else "   $it" },
                    style = NoteTextStyle,
                    color = androidx.compose.ui.graphics.Color.White,
                    textAlign = if (current.isObject && !com.abrah.nightmare.canvas.viewerSideways()) androidx.compose.ui.text.style.TextAlign.Center else null,
                    // ⚠ Upright beside the corner of Back and the eye, so a long batch label wraps before it.
                    modifier = Modifier.padding(horizontal = if (com.abrah.nightmare.canvas.viewerSideways()) 0.dp else if (current.isObject) 8.dp else com.abrah.nightmare.canvas.VIEWER_CORNER),
                ) }
                if (current.isObject) com.abrah.nightmare.three.PagesLine(pager.currentPage, items.size, com.abrah.nightmare.canvas.edgeTapPages(pager, frameScope), count) else count()
            }),
            actions = {
                // ⚠⚠ **Behind a confirm, like every other delete in this app.** It
                // was the one destructive control with no confirm — a single tap,
                // full screen, next to the buttons you actually came for, deleting
                // the picture AND its flow with no undo. Careless; reported from the
                // phone, 2026-09-10.
                HintIconButton(onClick = { confirmingDelete = true }, hint = stringResource(R.string.cd_delete_result), modifier = viewerIcon) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
                // ⭐⭐⭐ **STAR before DOWNLOAD, matching the Results row above.**
                //
                // ⚠⚠⚠ Reported 2026-09-22: *"in results tab when i fullscreen img
                // the position of star and download btn get exchanged"*. They were:
                // the row draws delete · star · download · share · upscale · info
                // (`docs/UI.md` §8.11) and this viewer drew delete · download · star.
                // Opening a picture full screen moved two buttons under the thumb
                // that had just been on them.
                // ⚠ N−1 of N again (`docs/ARCHITECTURE.md` §5.6), and the missed
                // place was the one the finger found.
                onToggleFavourite?.let { toggle ->
                    HintIconButton(onClick = { toggle(current) }, hint = if (current.favourite) { stringResource(R.string.results_cd_remove_favourite) } else { stringResource(R.string.results_cd_add_favourite) }, modifier = viewerIcon) {
                        Icon(
                            Icons.Filled.Star,
                            contentDescription = null,
                            tint = if (current.favourite) com.abrah.nightmare.ui.StarKept
                                else androidx.compose.ui.graphics.Color.White,
                        )
                    }
                }
                // ⭐ Save to the phone's gallery. ⚠ Distinct from "keep": keeping is
                // this app remembering the flow, saving is a PNG anyone else can
                // open — and a picture worth looking at full screen is exactly
                // where someone wants that.
                // ⚠ The DOWNLOAD glyph: the floppy means "keep in Results"
                // everywhere since 2026-09-15 and this writes to the gallery.
                HintIconButton(onClick = { onSave(current) }, hint = stringResource(if (current.isObject) R.string.picture_cd_save_object else R.string.results_cd_save_gallery), modifier = viewerIcon) {
                    Icon(
                        com.abrah.nightmare.ui.DownloadIcon,
                        contentDescription = null,
                        tint = androidx.compose.ui.graphics.Color.White,
                    )
                }
                if (current.isSong) HintIconButton(onClick = { onSaveMp3(current) }, hint = stringResource(R.string.results_cd_save_mp3), modifier = viewerIcon) {
                    Icon(MusicIcon, contentDescription = null, tint = androidx.compose.ui.graphics.Color.White)
                }
                // ⚠ The seed is drawn BELOW the picture now — see above. ⚠ Still no
                // `onLock`: locking writes onto the OPEN canvas, and a result in a
                // list is not necessarily from that graph.
                HintIconButton(onClick = { onShare(current) }, hint = stringResource(R.string.picture_cd_share_picture), modifier = viewerIcon) {
                    Icon(
                        ShareIcon,
                        contentDescription = null,
                        tint = androidx.compose.ui.graphics.Color.White,
                    )
                }
                // ⭐ Save this frame of a clip, after share ([PictureActions]' onSaveFrame).
                current.videoPath?.takeIf { !current.isObject }?.let { path ->
                    val saved = stringResource(R.string.clip_frame_saved)
                    val failed = stringResource(R.string.clip_frame_failed)
                    HintIconButton(onClick = {
                        val at = clipHandle.positionMs
                        frameScope.launch {
                            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching { saveClipFrame(context, path, at) }.isSuccess
                            }
                            onToast(if (ok) saved else failed)
                        }
                    }, hint = stringResource(R.string.picture_cd_save_frame), modifier = viewerIcon) {
                        Icon(FrameIcon, contentDescription = null, tint = androidx.compose.ui.graphics.Color.White)
                    }
                }
                // ⭐ Send into a flow, after share — [PictureActions]' order. ⚠ Not
                // on a clip: no flow takes a video as its input.
                onSendTo?.takeIf { current.videoPath == null }?.let { send ->
                    HintIconButton(onClick = { send(current) }, hint = stringResource(R.string.picture_cd_send_to_flow), modifier = viewerIcon) {
                        Icon(
                            SendToIcon,
                            contentDescription = null,
                            tint = androidx.compose.ui.graphics.Color.White,
                        )
                    }
                }
                // ⚠ Before info, matching the Results row's order exactly
                // (`docs/UI.md` §8.11): delete · star · download · share · send ·
                // upscale · info · Open.
                onUpscale?.takeIf { !current.isObject }?.let {
                    HintIconButton(onClick = {
                        val no = upscaleRefusal(
                            context, current.width, current.height, current.videoPath != null, upscaling,
                        )
                        if (no != null) onToast(no) else upscalingPick = current
                    }, hint = stringResource(R.string.results_cd_upscale_picture), modifier = viewerIcon) {
                        Icon(
                            UpscaleIcon,
                            contentDescription = null,
                            tint = androidx.compose.ui.graphics.Color.White
                                .copy(alpha = if (upscaling == null) 1f else 0.38f),
                        )
                    }
                }
                // ⭐ Edit face, after Upscale, as in the Results row.
                onEditFace?.takeIf { !current.isObject }?.let {
                    val notClip = stringResource(R.string.face_edit_not_clip)
                    HintIconButton(onClick = { if (current.videoPath != null) onToast(notClip) else if (onEditFaceAsk?.invoke(current) != true) editingFace = current }, hint = stringResource(R.string.face_edit_open), modifier = viewerIcon) {
                        Icon(Icons.Filled.Face, contentDescription = null, tint = androidx.compose.ui.graphics.Color.White)
                    }
                }
                HintIconButton(onClick = { showInfo = !showInfo }, hint = stringResource(R.string.picture_cd_info_picture), modifier = viewerIcon) {
                    Icon(
                        Icons.Filled.Info,
                        contentDescription = null,
                        tint = androidx.compose.ui.graphics.Color.White,
                    )
                }
                // ⚠⚠ No Close button among the ACTIONS: Back stands beside the eye ([com.abrah.nightmare.canvas.ViewerChrome]), and a tap on the
                // background closes too, in both viewers alike. Two fullscreen viewers in one app must not have two different ways out.
                // ⭐⭐⭐ **A normal icon here too**, same as the Results row.
                //
                // ⚠⚠⚠ As a filled `Button` at the end of eight 48dp icons it did
                // not fit a 360dp screen, and what was actually on the phone was a
                // sliver of its purple background down the right edge — reported
                // 2026-09-22 as *"remove the vertical purple line in fullscreen"*
                // AND as *"show that icon in fullscreen"*, which are the same bug
                // twice: the icon was clipped away and only the fill was left.
                // Exactly the overflow that made the ⓘ a dot on the inspector row
                // (`PictureActions`), which is why the whole row is 32dp now.
                HintIconButton(onClick = { onOpenFlow(current) }, hint = stringResource(R.string.open_flow), modifier = viewerIcon, enabled = canOpenFlow) {
                    Icon(
                        ShareFlowIcon,
                        contentDescription = null,
                        tint = androidx.compose.ui.graphics.Color.White.copy(alpha = if (canOpenFlow) 1f else 0.38f),
                    )
                }
            },
        )

        // ⭐ The SAME info dialog the Results row opens — one function, so the two
        // cannot drift (`docs/ARCHITECTURE.md` §5.6).
        if (showInfo) ResultInfoDialog(detailsFor(current), onClose = { showInfo = false }, transfer = transferFor(current), onDiagnose = diagnoseFor(current), log = logFor(current))

        if (confirmingDelete) {
            // ⚠ The SAME body as the card's confirm — one constant, not two copies.
            ConfirmDelete(
                title = stringResource(R.string.results_delete_picture_title),
                body = stringResource(R.string.results_delete_picture_body),
                onConfirm = { onDelete(current) },
                onDismiss = { confirmingDelete = false },
            )
        }
        // ⚠ The SAME chooser the Results row opens — see [UpscalePicker].
        var ultrafixing by remember { mutableStateOf<Result?>(null) }
        ultrafixing?.let { r -> UltraFixFor(r, onUltraFix) { ultrafixing = null } }
        upscalingPick?.let { r ->
            UpscalePicker(
                upscalers = upscalers,
                onUltraFix = onUltraFix?.let { { upscalingPick = null; ultrafixing = r } },
                onPick = { id, scale, creativity -> upscalingPick = null; onUpscale?.invoke(r, id, scale, creativity) },
                width = r.width,
                height = r.height,
                onInstall = onInstallUpscaler,
                onChooseUpscaler = onChooseUpscaler,
                onDismiss = { upscalingPick = null },
            )
        }
    }
}

// ⚠ `BatchCard`, `ResultCard` and `ResultCardHeader` were deleted: nothing called them since the grid
// replaced the card list ([HistoryThumb]). `onSaveGroup`, `onShareFlow` and `onDeleteGroup` only fed them.

/** ⭐ A grid thumbnail's corners — its clip AND its ring, so the two cannot disagree. */
private val ThumbShape = RoundedCornerShape(8.dp)

/** ⭐ The grid's narrowest thumbnail: four across a 360dp phone (it was 104, three). */
internal val RESULT_THUMB_MIN = 80.dp
private val RESULT_GRID_GAP = 8.dp
/** ⭐ Rows the grid always shows under the open frame: two whole and a peek of a third. */
internal const val RESULT_GRID_ROWS = 2.35f

/** ⭐ The grid's height for [RESULT_GRID_ROWS] rows at this width, as `Adaptive` lays them out. */
internal fun resultGridHeight(width: androidx.compose.ui.unit.Dp): androidx.compose.ui.unit.Dp {
    val cols = ((width + RESULT_GRID_GAP) / (RESULT_THUMB_MIN + RESULT_GRID_GAP)).toInt().coerceAtLeast(1)
    val cell = (width - RESULT_GRID_GAP * (cols - 1)) / cols
    return (cell + RESULT_GRID_GAP) * RESULT_GRID_ROWS
}

/**
 * ⭐ The handle over the grid, a sheet's: the chevron says which way it goes. ⚠ Full width and
 * 24dp tall so it is easy to hit, and a drag works too (up folds the frame away, down brings it).
 */
@Composable
private fun ResultsSheetHandle(open: Boolean, onOpen: (Boolean) -> Unit) {
    var dragged by remember { mutableStateOf(0f) }
    val fold = rememberIconHint(stringResource(if (open) R.string.results_cd_fold_preview else R.string.results_cd_open_preview))
    Box(
        Modifier
            .fillMaxWidth()
            .height(24.dp)
            .iconHint(fold)
            .clickable { onOpen(!open) }
            .pointerInput(open) {
                detectVerticalDragGestures(
                    onDragStart = { dragged = 0f },
                    onDragEnd = {
                        val far = 24.dp.toPx()
                        if (dragged < -far && open) onOpen(false)
                        else if (dragged > far && !open) onOpen(true)
                    },
                ) { _, dy -> dragged += dy }
            },
        contentAlignment = Alignment.Center,
    ) {
        IconHintBubble(fold)
        Icon(
            if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

internal const val RESULT_THUMB_TAG = "result_thumb"
internal const val RESULTS_SHOW_ALL_TAG = "results_show_all"

/**
 * ⭐ What TalkBack says for a tile of the grid (review accessibility-and-small-screens-4, the owner, 2026-12-24): what it is,
 * its place in the list shown (a filter applied) and when it was made, "Picture 3 of 12, today 14:05", then "favourite"
 * when starred. Every tile was an unnamed button before.
 */
internal fun resultTileLabel(
    context: android.content.Context,
    r: Result,
    position: Int,
    of: Int,
    now: Long = System.currentTimeMillis(),
): String {
    val zone = java.time.ZoneId.systemDefault()
    fun day(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    // ⭐ The phone's own 12 or 24 hour clock.
    val time = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(r.savedAt))
    val made = if (day(r.savedAt) == day(now)) context.getString(R.string.results_cd_tile_today, time)
        else day(r.savedAt).format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)) + " " + time
    val kind = when {
        r.videoPath == null -> R.string.results_cd_tile_picture
        r.isObject -> R.string.results_cd_tile_object
        r.isSong -> R.string.results_cd_tile_song
        else -> R.string.results_cd_tile_video
    }
    val said = context.getString(kind, position, of, made)
    return if (r.favourite) context.getString(R.string.results_cd_tile_favourite, said) else said
}

/** ⭐ One small preview in History's grid. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun HistoryThumb(
    thumb: ImageBitmap?,
    unreadable: Boolean = false,
    inFrame: Boolean,
    picked: Boolean,
    favourite: Boolean,
    isClip: Boolean = false,
    /** ⭐ …and it is a 3D object: a cube for the play mark. */
    isObject: Boolean = false,
    /** ⭐ What TalkBack says ([resultTileLabel]). */
    label: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val pickedWord = stringResource(R.string.results_cd_picked)
    // ⚠ A label replaces the words inside the tile, so "can't read this picture" is said with it.
    val said = if (thumb == null && unreadable) stringResource(R.string.results_cd_tile_note, label, stringResource(R.string.results_unreadable)) else label
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(ThumbShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            // ⭐ "In the frame" as `selected`, so a test can see which thumb the frame shows.
            .testTag(RESULT_THUMB_TAG)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            // ⭐ A multi-select pick is said too, as words, so `selected` keeps meaning the frame (review
            // accessibility-and-small-screens-3).
            .semantics {
                contentDescription = said
                selected = inFrame
                if (picked) stateDescription = pickedWord
            },
    ) {
        thumb?.let {
            Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } ?: run { if (unreadable) UnreadablePicture() }
        // ⭐⭐⭐ **The selection ring is drawn OVER the picture** — and that is
        // the fix, not the width.
        //
        // ⚠⚠⚠ It was `.border()` in this Box's own modifier chain, which
        // draws BEFORE the children. The thumbnail is `fillMaxSize` + `Crop`, so
        // it painted straight over the ring and left at most a corner of it
        // showing. Reported 2026-09-22 as *"show a clearer border for selected
        // item"* — the border was there, the picture was on top of it.
        // ⚠⚠ 3dp for a picked item, 2dp for the one merely in the frame: the
        // two mean different things and the thicker one is the one you chose.
        if (picked || inFrame) {
            Box(
                Modifier
                    .matchParentSize()
                    .border(
                        // ⭐ Violet Studio: the picture in the frame wears the accent; a multi-select
                        // pick the filled violet, thicker.
                        width = if (picked) 3.dp else 2.dp,
                        color = if (picked) MaterialTheme.colorScheme.primary else MaterialTheme.studio.accentText,
                        // ⚠ The thumbnail's own shape — a 12dp ring on an 8dp picture left
                        // the corners mismatched (the user, 2026-10-10).
                        shape = ThumbShape,
                    ),
            )
        }
        // ⭐ A clip is a STILL here with a play mark — only the big frame plays.
        if (isClip) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(30.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (isObject) ObjectIcon else androidx.compose.material.icons.Icons.Filled.PlayArrow,
                    // ⚠ The tile's own label says Video or Song.
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (favourite) {
            Icon(
                Icons.Filled.Star,
                contentDescription = null,
                tint = StarKept,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(14.dp),
            )
        }
        if (picked) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)))
        }
    }
}

/**
 * ⭐ A kept result whose PNG will not decode, said in words rather than drawn as
 * an empty square that looks like it is still loading.
 *
 * ⚠ The ONE drawing of it, called by the big frame, the grid and the fullscreen
 * viewer alike — three surfaces that must agree. It stays selectable and
 * deletable like any other card, which is the point: nothing else can repair
 * the file, so the person holding the phone has to be able to find it.
 */
@Composable
internal fun UnreadablePicture(
    modifier: Modifier = Modifier.fillMaxSize(),
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    /** ⭐ [ClipPlayer] says "clip" ([R.string.clip_unreadable]). */
    text: Int = R.string.results_unreadable,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            stringResource(text),
            style = NoteTextStyle,
            color = color,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(6.dp),
        )
    }
}

/**
 * ⭐⭐ What made a result — small type so most flows fit without scrolling, and
 * ONE copy button for the whole text (the user's call, 2026-09-17: a copy per
 * row was clutter; what people paste is the lot).
 */
/** ⭐ The Info dialog's rows as text: what its Copy button copies, and what a share sends with [com.abrah.nightmare.Prefs.shareText]. */
fun infoText(details: List<Pair<String, String>>): String = details.joinToString("\n") { (k, v) -> "$k: $v" }

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ResultInfoDialog(
    details: List<Pair<String, String>>,
    /**
     * ⭐⭐ GitHub #33: the rows that can go to the open flow ([InfoTransfer]). Null on the canvas's
     * own Info, whose pictures are already on the canvas.
     */
    transfer: InfoTransfer? = null,
    /**
     * ⭐ Diagnose this picture ([com.abrah.nightmare.HarnessViewModel.diagnosePicture]): a DiT picture whose model is
     * installed. Null offers nothing. Asks how much first ([DiagnosePictureDialog]).
     */
    onDiagnose: DiagnoseOffer? = null,
    /** ⭐ The run's own report, kept with the result: shown and shared as the run log's share does. Null offers nothing. */
    log: String? = null,
    onClose: () -> Unit,
) {
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    var askingDiagnose by remember { mutableStateOf(false) }
    var showingLog by remember { mutableStateOf(false) }
    if (showingLog && log != null) {
        ErrorDetails(log, com.abrah.nightmare.ErrorReport.Kind.LOG, onDismiss = { showingLog = false })
        return
    }
    if (askingDiagnose && onDiagnose != null) {
        DiagnosePictureDialog(onDiagnose, onDismiss = { askingDiagnose = false }) { askingDiagnose = false; onClose(); onDiagnose.onStart(it) }
        return
    }
    val all = infoText(details)
    // ⭐ Selected rows by index; -1 is the picture row. Empty = not selecting.
    var selected by remember(details) { mutableStateOf(emptySet<Int>()) }
    val words = androidx.compose.ui.platform.LocalContext.current
    val items: Map<Int, TransferItem> = if (transfer == null) emptyMap() else buildMap {
        transfer.picturePath?.let { put(-1, TransferItem.Picture(it)) }
        details.forEachIndexed { i, (k, v) ->
            // ⚠ The FIRST of each kind: a chain repeats Prompt/Seed per sampler, and two of one
            // kind could only go to the same place.
            transferItemOf(k, v, words::getString)?.takeIf { it -> values.none { o -> o::class == it::class } }?.let { put(i, it) }
        }
    }
    fun toggle(i: Int) { selected = if (i in selected) selected - i else selected + i }
    @Composable
    fun Modifier.transferable(i: Int): Modifier {
        if (i !in items) return this
        val on = i in selected
        return this
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = if (on) 0.28f else 0.08f))
            // ⭐ A picked row wears an edge, not only a deeper tint, and says it is picked (review
            // accessibility-and-small-screens-3).
            .then(if (on) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else Modifier)
            .combinedClickable(
                onClick = { if (selected.isNotEmpty()) toggle(i) },
                onLongClick = { toggle(i) },
            )
            .semantics { this.selected = on }
            .padding(horizontal = 4.dp, vertical = 2.dp)
    }
    StudioDialog(
        ownScroll = true,
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.results_info)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (items.isNotEmpty()) {
                    Text(
                        stringResource(R.string.transfer_hint), style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (-1 in items) {
                    Row(
                        Modifier.fillMaxWidth().transferable(-1),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.transfer_picture),
                            fontSize = 11.sp, lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(78.dp),
                        )
                        transfer?.picture?.let {
                            androidx.compose.foundation.Image(
                                bitmap = it, contentDescription = null,
                                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)),
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            )
                        }
                    }
                }
                details.forEachIndexed { i, (k, v) ->
                    Row(Modifier.fillMaxWidth().transferable(i), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            k,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(78.dp),
                        )
                        // ⭐ A score is pages long and wanted whole, alone: its first lines, and Copy.
                        if (k == stringResource(R.string.info_score)) {
                            Text(v, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 6, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            HintIconButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(v)) }, hint = stringResource(R.string.copy)) {
                                Icon(CopyIcon, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        } else Text(v, fontSize = 11.sp, lineHeight = 14.sp)
                    }
                }
            }
        },
        // ⚠ Up to three buttons: stacked ([DialogButtonStack]), never a Row in one slot.
        confirmButton = {
            DialogButtonStack {
                val wide = Modifier.fillMaxWidth()
                if (selected.isNotEmpty() && transfer != null) {
                    StudioButton(onClick = {
                        val chosen = selected.sorted().mapNotNull { items[it] }
                        onClose()
                        transfer.onUse(chosen)
                    }, modifier = wide) { Text(stringResource(R.string.transfer_use_n, selected.size)) }
                }
                if (selected.isEmpty() && onDiagnose != null) {
                    StudioButton(onClick = { askingDiagnose = true }, modifier = wide) { Text(stringResource(R.string.diagnose)) }
                }
                if (selected.isEmpty() && log != null) {
                    StudioOutlinedButton(onClick = { showingLog = true }, modifier = wide) { Text(stringResource(R.string.full_log)) }
                }
                StudioOutlinedButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(all)) }, modifier = wide) {
                    Icon(CopyIcon, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.results_copy_all))
                }
                StudioOutlinedButton(onClick = onClose, modifier = wide) { Text(stringResource(R.string.close)) }
            }
        },
    )
}


/**
 * ⭐ The scale the upscaler chooser last used — kept for the session, so the
 * next upscale starts where the last one was set.
 */
private var upscaleScale by androidx.compose.runtime.mutableIntStateOf(com.abrah.nightmare.UpscaleNode.NATIVE_SCALE)

/** ⭐ …and the creativity (GitHub #235). */
private var upscaleCreativity by androidx.compose.runtime.mutableIntStateOf(com.abrah.nightmare.UpscalerChoice.CREATIVITY)

/**
 * ⭐⭐⭐ **Why this picture cannot be upscaled, in one sentence — or null.**
 *
 * ⚠⚠ ONE function, because three surfaces ask: the Results row, the Results
 * fullscreen viewer, and a node's output. Each had to know that a clip is not a
 * picture and that [UPSCALE_MAX_EDGE] exists, and three copies of a rule are
 * three copies that stop agreeing (`CLAUDE.md`).
 *
 * ⚠ It REFUSES BY NAME rather than hiding the button (the user's call,
 * 2026-09-17): a control that vanishes on a clip teaches nothing.
 */
fun upscaleRefusal(
    context: android.content.Context,
    width: Int,
    height: Int,
    isClip: Boolean,
    busyWith: String?,
    isObject: Boolean = false,
): String? = when {
    busyWith != null -> context.getString(R.string.upscale_already_running, busyWith)
    isObject -> context.getString(R.string.pictures_only_object)
    isClip -> context.getString(R.string.upscale_pictures_only)
    // ⚠ NOT refused when no scale fits [UpscaleNode.MAX_OUT_EDGE] any more: the chooser dims
    // every scale and Use, and still offers UltraFix — the job a picture that large is for.
    else -> null
}

/**
 * ⭐⭐ The upscaler chooser — one dialog, wherever an upscale is started.
 *
 * ⚠ Offers every upscaler, installed or not: the not-installed rows carry
 * their download size, so "I have no upscaler" and "I have the wrong one" are
 * the same screen (§8.1's rule, applied to a dialog).
 *
 * ⭐⭐ Exactly TWO rows since GitHub #189, the buttons Realistic and Anime ([UpscalerRow.slot]): each names the
 * model Settings chose for it, and Use passes the BUTTON's id, so the run goes through
 * [com.abrah.nightmare.UpscalerChoice.resolve] like a flow's.
 */
@Composable
fun UpscalePicker(
    upscalers: List<UpscalerRow>,
    /** The upscaler's id, the scale, 2..4, and the creativity, 0..8 ([com.abrah.nightmare.UpscalerChoice.takesCreativity]). */
    onPick: (String, Int, Int) -> Unit,
    onInstall: (com.abrah.nightmare.UpscalerSpec) -> Unit,
    onDismiss: () -> Unit,
    /** ⭐ The picture's size, to dim the scales that would pass the cap; null offers all. */
    width: Int? = null,
    height: Int? = null,
    /** ⭐ UltraFix on this picture instead ([com.abrah.nightmare.UltraFix]); null hides the section. */
    onUltraFix: (() -> Unit)? = null,
    /**
     * ⭐ GitHub #189: the dropdown joined to each button's right side: picks the model behind THAT button, writing the
     * preference Settings writes ([com.abrah.nightmare.HarnessViewModel.chooseUpscaler]). Null draws no dropdown.
     */
    onChooseUpscaler: ((com.abrah.nightmare.UpscaleSlot, String) -> Unit)? = null,
    /** ⭐ GitHub #195: set when the chooser is for a SELECTION of this many pictures; one scale and model for all of them. */
    batchCount: Int? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    StudioDialog(
        ownScroll = true,
        onDismissRequest = onDismiss,
        title = { Text(if (batchCount != null) pluralStringResource(R.plurals.upscale_batch_title, batchCount, batchCount) else stringResource(R.string.upscale_title)) },
        text = {
            // ⚠ Scrolls: an AlertDialog does not scroll its own text slot (as [BatchSheet]).
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(if (batchCount != null) R.string.upscale_batch_body else R.string.upscale_body),
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // ⭐⭐ 2x / 3x / 4x — local-dream's choice (the user's ask,
                // 2026-09-26). ⚠ A scale that would pass
                // [com.abrah.nightmare.UpscaleNode.MAX_OUT_EDGE] is DIMMED and
                // says why when tapped, never hidden (`docs/UI.md` §8.18).
                val fits = { s: Int ->
                    width == null || height == null || maxOf(width, height) * s <= com.abrah.nightmare.UpscaleNode.MAX_OUT_EDGE
                }
                // ⚠ Derived, not written back: a state write in composition forced a second pass, and it
                // overwrote the remembered choice for the NEXT, smaller picture.
                val scale = if (fits(upscaleScale)) upscaleScale else (upscaleScale downTo 2).firstOrNull(fits) ?: 2
                val tooBig = stringResource(R.string.upscale_scale_too_big, com.abrah.nightmare.UpscaleNode.MAX_OUT_EDGE)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (s in 2..com.abrah.nightmare.UpscaleNode.NATIVE_SCALE) {
                        StudioFilterChip(
                            selected = scale == s,
                            onClick = {
                                if (fits(s)) upscaleScale = s
                                else android.widget.Toast.makeText(context, tooBig, android.widget.Toast.LENGTH_SHORT).show()
                            },
                            label = {
                                Text(
                                    "${s}x",
                                    color = if (fits(s)) androidx.compose.ui.graphics.Color.Unspecified
                                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                                )
                            },
                        )
                    }
                }
                for (u in upscalers) {
                    // ⭐ The button's name, then the model behind it (its own about line names it).
                    val shown = u.slot?.let { com.abrah.nightmare.UpscalerChoice.builtIn(it) } ?: u.spec
                    val upscalerLabel = shown.labelRes?.let { stringResource(it) } ?: shown.label
                    val upscalerAbout = u.spec.aboutRes?.let { stringResource(it) } ?: u.spec.about
                    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            NameWithInfo(upscalerLabel, upscalerAbout, column = true)
                            // ⭐ GitHub #189: the model behind the button, as Settings names it.
                            if (u.slot != null) {
                                Text(
                                    stringResource(R.string.upscale_model_using, u.spec.modelName(androidx.compose.ui.platform.LocalContext.current)),
                                    style = NoteTextStyle, color = MaterialTheme.studio.accentText, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                            }
                        }
                        // ⭐ GitHub #189: a SPLIT button ([UpscaleSplitButton], the one the Output node's Upscale
                        // dialog draws too). The main part acts (Use, or the download).
                        UpscaleSplitButton(u, upscalerLabel, filled = u.installed, onChoose = onChooseUpscaler) { shape ->
                            when {
                                u.installed -> StudioButton(
                                    onClick = { onPick(u.slot?.id ?: u.spec.id, scale, upscaleCreativity) }, enabled = fits(scale), shape = shape,
                                ) { Text(stringResource(R.string.use)) }
                                u.progress != null -> Text(stringResource(R.string.results_mb_progress, u.progress.done shr 20, u.progress.total shr 20), style = MeasureTextStyle)
                                u.build != null -> StudioOutlinedButton(
                                    onClick = { onInstall(u.spec) }, shape = shape,
                                ) { Text(stringResource(R.string.device_mb, u.build.bytes shr 20)) }
                                else -> Text(stringResource(R.string.cannot_run_it), style = NoteTextStyle)
                            }
                        }
                    }
                    // ⭐ GitHub #235: the Output node's slider, under the button that runs the upscaler that reads it; one, when both do.
                    if (u === upscalers.lastOrNull { it.installed && it.spec.diffusion }) com.abrah.nightmare.canvas.SliderRow(
                        widget = com.abrah.nightmare.MediaOutputNode.widgets.first { it.name == com.abrah.nightmare.MediaOutputNode.CREATIVITY },
                        current = "$upscaleCreativity",
                        onSet = { v -> v.toIntOrNull()?.let { upscaleCreativity = it } },
                    )
                }
                // ⭐ #189: where the model behind each button is chosen.
                if (upscalers.isNotEmpty()) {
                    Text(stringResource(R.string.upscale_choose_in_settings), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!fits(2)) {
                    Text(stringResource(R.string.upscale_none_fits), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // ⭐⭐ UltraFix — redraw the detail at THIS size (Local Dream's, `UltraFix.kt`).
                onUltraFix?.let { go ->
                    val big = width == null || height == null || minOf(width, height) >= 512
                    androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    NameWithInfo(stringResource(R.string.ultrafix_section), stringResource(R.string.ultrafix_about), style = MaterialTheme.typography.titleSmall)
                    if (!big) Text(
                        stringResource(R.string.ultrafix_needs),
                        style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    StudioOutlinedButton(onClick = go, enabled = big) { Text(stringResource(R.string.ultrafix_open)) }
                }
            }
        },
        confirmButton = { StudioButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * ⭐⭐⭐ **One upscale button, as a SPLIT button** (GitHub #189, the user 2026-12-17): the [main] part acts, and a
 * joined 48dp dropdown ([UpscalerDropdownPart]) on its right lists the models for THIS button and writes the
 * preference Settings writes. ⚠ The one function every surface that offers Realistic or Anime calls: the upscale
 * chooser (Results, the selection bar, the viewer, the canvas) and the Output node's Upscale settings, which
 * differ only in what the main part does (Use, or marks this button the node's) and in [filled] (the dropdown
 * follows the main part's look). [main] gets the shape that joins it to the dropdown. No dropdown when
 * [onChoose] is null or the button has no other model to offer.
 */
@Composable
internal fun UpscaleSplitButton(
    u: UpscalerRow,
    buttonName: String,
    filled: Boolean,
    onChoose: ((com.abrah.nightmare.UpscaleSlot, String) -> Unit)?,
    modifier: Modifier = Modifier,
    main: @Composable androidx.compose.foundation.layout.RowScope.(androidx.compose.ui.graphics.Shape) -> Unit,
) {
    val choose = onChoose?.takeIf { u.slot != null && u.choices.size > 1 }
    val shape = if (choose != null) {
        RoundedCornerShape(topStart = splitCorner(), bottomStart = splitCorner(), topEnd = 4.dp, bottomEnd = 4.dp)
    } else RoundedCornerShape(splitCorner())
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        main(shape)
        if (choose != null) UpscalerDropdownPart(u, buttonName, filled, choose)
    }
}

/** ⭐ The split button's outer corners: Expressive's pill (half of a button's 36dp) with the Material 3 style on. Its 4dp joint is the same in both. */
@Composable
private fun splitCorner() = if (LocalMaterial3.current) 18.dp else Radius.button

/**
 * ⭐⭐ **The dropdown half of an upscale button** (GitHub #189, the user 2026-12-17): joined to the main part's right
 * edge, 48dp wide. It lists [UpscalerRow.choices], the SAME list and names Settings' chooser draws
 * ([upscalerChoiceOptions], [upscalerChoiceName]); a pick calls [onChoose], which writes the preference Settings
 * writes, so the two stay in step.
 */
@Composable
private fun UpscalerDropdownPart(
    u: UpscalerRow,
    buttonName: String,
    filled: Boolean,
    onChoose: (com.abrah.nightmare.UpscaleSlot, String) -> Unit,
) {
    val slot = u.slot ?: return
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = splitCorner(), bottomEnd = splitCorner())
    val pad = PaddingValues(0.dp)
    val icon: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.upscale_cd_choose_model, buttonName))
    }
    Box {
        if (filled) StudioButton(onClick = { open = true }, modifier = Modifier.width(48.dp), shape = shape, contentPadding = pad, content = icon)
        else StudioOutlinedButton(onClick = { open = true }, modifier = Modifier.width(48.dp), shape = shape, contentPadding = pad, content = icon)
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (opt in u.choices) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(upscalerChoiceName(slot, opt)) },
                    onClick = { open = false; onChoose(slot, opt.spec.id) },
                    trailingIcon = if (opt.spec.id == u.spec.id) {
                        { Icon(Icons.Filled.Check, contentDescription = null) }
                    } else null,
                )
            }
        }
    }
}

/** ⭐ The UltraFix dialog for [r], seeded with the last settings; confirm runs it. */
@Composable
private fun UltraFixFor(r: Result, onUltraFix: ((Result, com.abrah.nightmare.UltraFix.Params) -> Unit)?, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    UltraFixDialog(
        start = remember { com.abrah.nightmare.UltraFix.load(ctx) },
        onConfirm = { p -> onClose(); onUltraFix?.invoke(r, p) },
        onDismiss = onClose,
    )
}

/** ⭐ Results' Edit face: the SAME viewer as the node's ([com.abrah.nightmare.canvas.FaceEditSheet]), on the kept picture. */
@Composable
internal fun FaceEditFor(
    r: Result,
    imageFor: (String) -> ImageBitmap?,
    onEditFace: ((Result, Map<String, String>) -> Boolean)?,
    onToast: (String) -> Unit,
    onClose: () -> Unit,
) {
    val src = imageFor(r.id)
    val loading = stringResource(R.string.face_edit_loading)
    if (src == null || onEditFace == null) {
        LaunchedEffect(r.id) { onToast(loading); onClose() }
        return
    }
    com.abrah.nightmare.canvas.FaceEditSheet(
        source = src,
        start = emptyMap(),
        // ⚠ Open until it was taken: refused while a run or a download goes, it stays with its sliders.
        onDone = { values -> if (onEditFace(r, values)) onClose() },
        onCancel = onClose,
    )
}

/**
 * ⭐ What an empty list says. ⚠ Audit A14-7: a filter that matches nothing said "Nothing starred yet" on the All tab,
 * to a person with hundreds of pictures. The filter is named when it is what emptied the list.
 */
internal fun emptyResultsText(filtered: Boolean): Int =
    if (filtered) R.string.results_no_match else R.string.results_no_favourites

/** ⭐ The Save dialog's text: a selection holding a clip also names Movies, where [com.abrah.nightmare.npu.VideoWriter] writes clips. */
internal fun saveSelectedBody(results: List<Result>, selected: Set<String>): Int =
    if (results.any { it.id in selected && it.isObject }) R.string.results_save_selected_body_objects
    else if (results.any { it.id in selected && it.videoPath != null }) R.string.results_save_selected_body_clips
    else R.string.results_save_selected_body

/** ⭐ What a gallery save of [ok] items, [clips] of them clips, says it saved, in the person's language. ⚠ Fewer than were asked for ([of]): both counts and [why]. */
internal fun savedToGallery(res: android.content.res.Resources, ok: Int, clips: Int, of: Int = ok, why: String? = null, objects: Int = 0): String {
    if (ok < of) return res.getString(R.string.save_count_some, ok, of, why.orEmpty()).trim()
    // ⭐ 3D objects go to Downloads, not to the gallery: said on their own.
    if (objects > 0) {
        val solid = if (ok == 1) res.getString(R.string.save_object_downloads) else res.getString(R.string.save_objects_downloads, objects)
        return if (objects == ok) solid else savedToGallery(res, ok - objects, clips) + ". " + solid
    }
    val pictures = ok - clips
    val clipText = res.getQuantityString(R.plurals.save_count_clips, clips, clips)
    val what = when {
        clips == 0 -> "" + ok
        pictures == 0 -> clipText
        else -> res.getString(R.string.save_count_mixed, res.getQuantityString(R.plurals.results_pictures, pictures, pictures), clipText)
    }
    return res.getString(R.string.save_count_gallery, what)
}

/**
 * ⭐ What Results is enlarging with, "3 of 12" for a selection ([batch], GitHub #195), and its Cancel: it holds every Run up, and Kandinsky takes minutes (the user,
 * 2026-12-29). ⚠ The button's 48 dp are the notice's height; padding above and below it made the notice taller.
 */
@Composable
internal fun UpscalingNotice(what: String, batch: Pair<Int, Int>?, onCancel: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Row(
            // ⚠ Its own least height, not the button's: the same with every name and language.
            Modifier.heightIn(min = 48.dp).padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StudioCircularProgress(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                batch?.let { (n, of) -> stringResource(R.string.upscale_batch_notice, n, of, what) } ?: stringResource(R.string.results_upscaling_notice, what),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                // ⚠ Two lines at most, or a long name beside the button makes the notice taller; what is cut is the sentence's end, not the name.
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(vertical = 6.dp),
            )
            StudioTextButton(onClick = onCancel) { Text(stringResource(R.string.cancel), maxLines = 1) }
        }
    }
}
