package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.IconHintBubble
import com.abrah.nightmare.ui.StudioTextField
import com.abrah.nightmare.ui.iconHint
import com.abrah.nightmare.ui.rememberIconHint
import com.abrah.nightmare.ui.studio
import com.abrah.nightmare.ui.StudioTextButton
import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.async
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Surface
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.math.roundToInt
import kotlin.math.sqrt
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.CropGeometry
import com.abrah.nightmare.CropNode
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.MaskRaster
import com.abrah.nightmare.Widget
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.items
import com.abrah.nightmare.ui.MeasureTextStyle
import com.abrah.nightmare.ui.fadingEdges
import com.abrah.nightmare.ui.NoteTextStyle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Card

// The node sheet's panels: inpaint editors, describe and enhance, the batch dialog, the draw panel, the
// off-main helpers. Split out of NodeInspector.kt along top-level declarations (1.6.350).

internal data class EditorTile(
    val label: String,
    /** ⚠ Null while it is still being drawn off the main thread. */
    val thumb: ImageBitmap?,
    /**
     * ⭐ Nothing to show YET because nothing is chosen — drawn as a centred +,
     * not a grey slot that reads as broken (the user's call, 2026-10-01). ⚠ Not
     * the same as a null [thumb], which is also "still drawing".
     */
    val empty: Boolean = false,
    /** ⭐ Nothing to show until something is downloaded, which its tab offers: the download arrow, not a grey slot that reads as still drawing. */
    val waits: Boolean = false,
    /** ⭐ Its picture's own shape, narrower or flatter than the row's ([tileShape]); null: the row's. */
    val aspect: Float? = null,
    /**
     * ⭐ Why this model cannot use it ([com.abrah.nightmare.ModelFeatures.missingReason]):
     * the tile is drawn dimmed and its tab shows this sentence instead of [panel].
     */
    val unavailable: String? = null,
    /** ⭐ What a tap does instead of opening the popup, which then has no tab for it: choosing the first picture. */
    val onTap: (() -> Unit)? = null,
    val panel: @Composable () -> Unit,
)

/**
 * ⭐⭐ A node's PICTURE EDITORS: CROP, MASK and REFERENCE as small previews
 * under their names, each opening ONE popup with them as side-by-side tabs and
 * a close button. The user's call, 2026-09-17.
 *
 * ⚠⚠ A `Dialog`, not more of the sheet: the sheet scrolls and drags, and every
 * drag on a picture-sized editor inside it was a fight over who owns the finger.
 * A dialog is its own window with nothing under it to steal a gesture.
 *
 * ⚠ The popup is a FIXED height, so switching tabs does not resize it under the
 * finger — the same bug the Add node sheet had.
 *
 * ⚠ The previews are the same draws the editors make: the framed picture, that
 * picture with the mask over it ([MaskFraming], taps from the cache), and the
 * reference's chosen region.
 *
 * ⭐⭐⭐ **Which tiles appear is data, not three branches.** It was two fixed
 * ones until 2026-09-20, which is how the reference ended up outside the
 * mechanism entirely — a third picture on the same node, drawn a fourth way.
 * A tile is now `(label, thumbnail, panel)` and the list decides the tabs, the
 * order and the indices together, so a fourth picture is one entry rather than
 * another special case.
 */
@Composable
internal fun InpaintEditors(
    node: com.abrah.nightmare.Node,
    type: NodeType?,
    /** ⚠ Null on a node with a reference and no base: the Crop tile is absent. */
    photo: ImageBitmap?,
    refPhoto: ImageBitmap?,
    cropPanel: @Composable () -> Unit,
    maskPanel: @Composable () -> Unit,
    refPanel: @Composable () -> Unit,
    inlineTab: Int? = null,
    /** ⚠ False on image-to-image: the Crop editor alone, no Mask tab. */
    paints: Boolean = true,
    /** ⭐ The picture wired into `mask`, for the Mask tile ([rememberMaskPicture]). */
    maskWired: ImageBitmap? = null,
    /** ⭐ A request to open the popup ([CanvasState.cropRequest]'s count). */
    openCrop: Int? = null,
    /** ⭐ …on this tab — 1 (Mask) only where there is one. */
    openTab: Int = 0,
    /** ⭐ SD 1.5 Swap's ControlNet tile, then its IP-Adapter tile, last in the row. */
    control: EditorTile? = null,
    ip: EditorTile? = null,
    /** ⭐ An inpaint node's Draw tab, after Mask ([drawTile]). */
    draw: EditorTile? = null,
    /** ⭐ Anima's two characters, in place of the one Reference tile ([characterTiles]). */
    pair: List<EditorTile>? = null,
) {
    // ⚠⚠ Keyed on the NODE: the inspector can now switch node under this
    // composable ([NodeStrip]), and an unkeyed `remember` would leave the
    // popup open on the node you just left, showing the new node's picture.
    var open by remember(node.id) { mutableStateOf<Int?>(inlineTab) }
    // ⚠ Keyed on the COUNT: fires once per request, not on every recomposition.
    // ⚠⚠ …and once per request across the page leaving composition too. The request stays in the
    // state after it is honoured, and the Nodes list and the pager compose a page afresh when it
    // scrolls back in: folding the Output's Post-processing pulled the inpaint page back into view
    // and reopened Crop/Mask (reported 2026-10-23). Saveable, so the lazy page's state holder keeps
    // it; the count never repeats (`HarnessViewModel.cropSerial`).
    var honoured by androidx.compose.runtime.saveable.rememberSaveable(node.id) { mutableStateOf(0) }
    if (openCrop != null) LaunchedEffect(openCrop) {
        if (openCrop != honoured) {
            honoured = openCrop
            open = if (paints) openTab else 0
        }
    }
    val rect = cropRectOf(node)
    val ops = com.abrah.nightmare.MaskNode.opsOf(node.type, node.params).orEmpty()
    val grow = node.params["grow"]
    val feather = node.params["feather"]
    val (outW0, outH0) = framingOutSize(node, type)
    val pad = effectivePad(node, type)
    // ⚠⚠ Keyed on the render SIZE and the padding too — keyed on the photo and
    // rect alone, a resolution change left both previews at the old shape.
    // ⭐⭐ Placed objects, on the photo BEFORE it is framed and their bands in
    // the mask — the tiles show what will render ([rememberObjectCuts]).
    val objectCuts = rememberObjectCuts(node, type)
    val stored0 = com.abrah.nightmare.MaskNode.stateOf(node)
    val live = com.abrah.nightmare.applyDefaults(type?.widgets.orEmpty(), node)
    val objectsRaw = live[com.abrah.nightmare.AddObjects.PARAM]
    // ⭐ OUTPAINT padding — the same test the sampler and the editor use.
    val padding = if (!paints) null
    else com.abrah.nightmare.CropGeometry.photoInFrame(rect.x, rect.y, rect.w, rect.h)
    // ⚠ Read so these redraw when a parse or a tap lands in its cache.
    val parsed = com.abrah.nightmare.segment.Parser.epoch
    val tapped = com.abrah.nightmare.segment.Segmenter.epoch
    // ⭐ The mask PICTURE, drawn as the mask window draws it.
    val picture = rememberMaskPicture(node, maskWired)
    // ⚠⚠⚠ **Rendered at THUMBNAIL size, and OFF the main thread.** These
    // tiles are a third of a phone wide, and they were built on the main thread
    // in the frame that opens the sheet: the objects composited onto the full
    // photo, the crop, every object's ring and the mask raster — the lag
    // reported switching to an inpaint node (2026-09-21, again 2026-09-24).
    // ⚠⚠ The SHAPE is kept exactly — drawn at `outAspect`, framing maths
    // unchanged; only the pixel count drops, and a small output is left alone.
    // The Mask tile: [base] with every layer of the mask over it, as the editor draws them.
    fun maskTileOver(base: android.graphics.Bitmap, photoBmp: android.graphics.Bitmap?): ImageBitmap {
        // ⭐ The rings drawn where their objects sit — the sampler's own
        // mask ([com.abrah.nightmare.AddObjects.resolveRings]).
        val stored = if (photoBmp == null) stored0 else com.abrah.nightmare.AddObjects.resolveRings(
            stored0, com.abrah.nightmare.AddObjects.of(live), objectCuts, photoBmp.width, photoBmp.height,
        )
        if (stored.isEmpty && picture == null && padding == null) return base.asImageBitmap()
        val out = base.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
        val canvas = android.graphics.Canvas(out)
        if (!stored.isEmpty || picture != null) {
            val state = com.abrah.nightmare.MaskFraming.toFrame(
                // ⚠⚠⚠ `pick =` too — it was missing HERE once, and an auto mask
                // drew as nothing on this thumbnail (2026-09-23). Cache only.
                com.abrah.nightmare.MaskTaps.resolve(
                    stored,
                    pick = { t -> photoBmp?.let { com.abrah.nightmare.segment.Parser.cachedPick(it, t) } },
                    subject = { photoBmp?.let { com.abrah.nightmare.segment.SubjectMatte.cached(null, it) } },
                ) { x, y ->
                    photoBmp?.let { com.abrah.nightmare.segment.Segmenter.cached(it, x, y)?.candidates }
                }.withMaskPicture(picture),
                rect.x, rect.y, rect.w, rect.h,
            )
            val overlay = com.abrah.nightmare.MaskRaster.overlay(state, out.width, out.height, com.abrah.nightmare.MaskRaster.OVERLAY_RGB)
            canvas.drawBitmap(
                overlay, 0f, 0f,
                android.graphics.Paint().apply { alpha = com.abrah.nightmare.MaskRaster.OVERLAY_ALPHA },
            )
        }
        // ⚠ The padding as the editor draws it: blue bands over what is not photo.
        padding?.let { com.abrah.nightmare.MaskRaster.paintPadding(out, it, PADDING_ALPHA) }
        return out.asImageBitmap()
    }
    val keep = keptRectOf(node, type)
    val keptW = if (outW0 > 0) keep.w / rect.w * outW0 else keep.w * (photo?.width ?: 1)
    val keptH = if (outH0 > 0) keep.h / rect.h * outH0 else keep.h * (photo?.height ?: 1)
    // ⭐ The shape of what comes back, where that is not the frame's: the Crop tile's, and the ControlNet one's cut like it.
    val keptAspect = if (photo == null || keep == rect) null else keptW / keptH.coerceAtLeast(1f)
    // ⚠ ONE pass for both tiles: the mask is drawn over the crop, and two
    // passes chained through state landed a frame apart.
    val tiles2 = rememberOffMain(
        node.id, "tiles", photo, objectCuts, rect, keep, outW0, outH0, pad,
        ops, grow, feather, parsed, tapped, objectsRaw, picture,
    ) {
        val src = photo?.asAndroidBitmap() ?: return@rememberOffMain null
        val shown = if (objectCuts.isEmpty()) src else com.abrah.nightmare.AddObjects.composite(src, objectCuts)
        val scale = (THUMB_MAX_EDGE.toFloat() / maxOf(outW0, outH0, 1)).coerceAtMost(1f)
        val outW = (outW0 * scale).toInt().coerceAtLeast(1)
        val outH = (outH0 * scale).toInt().coerceAtLeast(1)
        // ⭐ Where the bars are cut from the result the preview has none either ([keptRectOf]).
        if (keep != rect) {
            val (tw, th) = thumbSize(keptW, keptH)
            val part = CropNode.render(shown, keep.x, keep.y, keep.w, keep.h, tw, th, pad).first
            return@rememberOffMain part to part.asImageBitmap()
        }
        val crop = CropNode.render(shown, rect.x, rect.y, rect.w, rect.h, outW, outH, pad).first
        crop to maskTileOver(crop, src)
    }
    val framed = tiles2?.first
    val masked = tiles2?.second
    // ⭐⭐ The REFERENCE tile, drawn by the same [CropNode.render] its editor
    // moves. ⚠ The region's own SHAPE, so the thumbnail keeps the shape the model
    // is handed and cannot imply a crop to the canvas ([SdSampler.runDit]).
    // ⚠⚠ Audit A09-2: at thumbnail size ([thumbSize]), as its sibling above. It was the
    // region at its own pixels, kept ([rememberOffMain]'s cache): 46 MiB for each camera photo picked.
    val refRect = refCropRectOf(node)
    val refFramed = rememberOffMain(node.id, "tile reference", refPhoto, refRect, keep = true) {
        val src = refPhoto ?: return@rememberOffMain null
        val (tw, th) = thumbSize(refRect.w * src.width, refRect.h * src.height)
        CropNode.render(
            src.asAndroidBitmap(),
            refRect.x, refRect.y, refRect.w, refRect.h,
            tw, th, CropNode.PAD_BLACK,
        ).first.asImageBitmap()
    }
    // ⭐⭐⭐ The tiles, in the order they are drawn AND tabbed. ONE list, so
    // the thumbnail row, the tab row and the index [open] holds cannot disagree
    // — they were hardcoded pairs until 2026-09-20, which is how a third
    // picture on the node ended up outside this mechanism altogether.
    // ⚠⚠ A tile EXISTS by its input, never by whether its thumbnail is ready:
    // the thumbnails arrive off the main thread, one by one, and a list built
    // from the finished ones would shift the tab indices under [open].
    val outAspect =
        if (outW0 > 0 && outH0 > 0) outW0.toFloat() / outH0
        else framed?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: 1f
    val tiles = buildList {
        if (photo != null) add(EditorTile(stringResource(R.string.crop), framed?.asImageBitmap(), aspect = keptAspect, panel = cropPanel))
        if (paints && photo != null) add(EditorTile(stringResource(R.string.inspector_mask), masked, panel = maskPanel))
        if (paints && photo != null) draw?.let { add(it) }
        // ⚠⚠ Not on SD 1.5 Swap: there the `reference` picture is IP-Adapter's,
        // and its tile crops it (the same `ref_*` region) — two tiles showing
        // one picture read as two inputs (reported 2026-10-01).
        if (pair != null) addAll(pair)
        else if (refPhoto != null && ip == null) add(EditorTile(stringResource(R.string.inspector_reference), refFramed, panel = refPanel))
        control?.let { add(it.copy(aspect = keptAspect)) }
        ip?.let { add(it) }
    }
    if (tiles.isEmpty()) return
    val tabs = tiles.filter { it.onTap == null }
    val labels = tabs.map { it.label }
    // ⭐⭐ A tile with a picture is as tall as its picture; one still EMPTY is a line of one control's height (the user, 2026-12-28:
    // "dont use up all this height"). Beside pictures the empty ones share one column, so the row grows no taller for them.
    val (empty, filled) = tiles.partition { it.thumb == null && it.empty }
    val openTile: (EditorTile) -> Unit = { tile -> tile.onTap?.invoke() ?: run { open = tabs.indexOf(tile) } }
    val emptyLines: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            empty.chunked(2).forEach { two ->
                Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    two.forEach { EmptyPictureRow(it.label, Modifier.weight(1f).fillMaxHeight(), it.unavailable != null) { openTile(it) } }
                }
            }
        }
    }
    if (filled.isEmpty()) emptyLines()
    else androidx.compose.foundation.layout.BoxWithConstraints { val wide = maxWidth; Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    // ⚠ Every picture keeps the width of its own name ("ControlNet" broke in two at 320 dp). Where a whole line beside them leaves less,
    // the empty ones take a picture's own share, name above a plus; where even that is too narrow they go below.
    val lines = filled.size <= empty.size || wide >= 80.dp * filled.size + 12.dp * filled.size + 120.dp
    val beside = lines || (wide - 12.dp * filled.size) / (filled.size + 1) >= 78.dp
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        filled.forEach { tile ->
            Column(
                // ⚠ Dimmed, never removed (`docs/UI.md` §8.18): still tappable — it opens on the reason.
                // ⭐ A narrow picture takes only its own width: the next one stands right beside it, no hole between them.
                Modifier.weight(1f, fill = tile.aspect == null).then(if (tile.unavailable != null) Modifier.alpha(0.38f) else Modifier),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(tile.label, style = MaterialTheme.typography.titleSmall)
                // ⚠ An empty slot of the SAME shape while the thumbnail is
                // drawn, so the row does not jump when it lands.
                val thumbModifier = Modifier
                        // ⭐ The RESOLUTION's shape, not a fixed strip (2026-09-17),
                        // and the SAME shape for every tile in the row.
                        //
                        // ⚠⚠ A reference keeps its own aspect on the wire, and
                        // giving its TILE that aspect was the first attempt here:
                        // a portrait reference beside a square canvas made one
                        // thumbnail twice the height of the other and the row
                        // read as broken — the opposite of the consistency this
                        // was changed for. The shape it is sent at is stated in
                        // its own editor, which is where that promise belongs;
                        // `ContentScale.Fit` letterboxes it here.
                        .tileShape(outAspect, tile.aspect)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { openTile(tile) }
                val thumb = tile.thumb
                if (thumb == null) Box(thumbModifier, contentAlignment = Alignment.Center) {
                    if (tile.waits) Icon(com.abrah.nightmare.ui.DownloadIcon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
                }
                else androidx.compose.foundation.Image(
                    bitmap = thumb,
                    contentDescription = stringResource(R.string.inspector_cd_edit_tile, tile.label.lowercase()),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = thumbModifier,
                )
            }
        }
        if (empty.isNotEmpty() && beside) Column(
            // ⚠ Never narrower than "IP-Adapter" and its plus: beside three pictures an equal share was 45 dp on a small phone.
            if (filled.size <= empty.size) Modifier.weight(empty.size.toFloat()) else if (lines) Modifier.width(120.dp) else Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            empty.forEach { EmptyPictureRow(it.label, Modifier.fillMaxWidth(), it.unavailable != null, stacked = !lines) { openTile(it) } }
        }
        // ⚠⚠ The SAME half width when there is only one tile. Drawn full
        // width, a lone Crop preview looked exactly like the inline crop editor
        // it replaced, and read as "no popup" on the phone (2026-09-17).
        if (tiles.size == 1) Spacer(Modifier.weight(1f))
    }
    if (empty.isNotEmpty() && !beside) emptyLines()
    } }
    // ⚠ Clamped: the tile list shrinks the moment a wire is pulled, and an
    // index kept across that would open a tab that is no longer there.
    if (tabs.isEmpty()) return
    val tab = (open ?: return).coerceIn(0, tabs.lastIndex)
    val body: @Composable () -> Unit = {
        val t = tabs[tab]
        InpaintPopupBody(tab, labels, onTab = { open = it }, t.unavailable?.let { why -> { UnavailableNotice(why) } } ?: t.panel)
    }
    if (inlineTab != null) {
        Box(Modifier.fillMaxWidth().height(760.dp)) { body() }
        return
    }
    // ⭐⭐ A PULL-DOWN sheet over the node sheet, closed like it — the user's
    // call, 2026-09-26, replacing the ✕ ([com.abrah.nightmare.ui.PullDownSheet]).
    // ⚠⚠ 92% of the window's REAL frame, not of the display — a dialog asked
    // for 2153 px, got 2109 and lost its bottom 44 ([rememberDialogHeight]).
    val dialogH = rememberDialogHeight()
    com.abrah.nightmare.ui.PullDownSheet(onDismiss = { open = null }) {
        // Sideways every line counts: the sheet takes all the height there is.
        Box(Modifier.fillMaxWidth().height(if (com.abrah.nightmare.ui.shortWindow()) dialogH else dialogH * 0.92f)) { body() }
    }
}

/**
 * ⭐ A tile of the [row]'s shape, as wide as its place; one with a shape of its [own] fits inside that, so it is never taller than its
 * neighbours. ⚠ From the numbers, not the picture, so nothing moves when the picture lands. Never narrower than a finger.
 */
private fun Modifier.tileShape(row: Float, own: Float?): Modifier =
    if (own == null) fillMaxWidth().aspectRatio(row) else layout { m, c ->
        val tall = c.maxWidth / row
        val w = if (own < row) (tall * own).coerceAtLeast(48.dp.toPx()).coerceAtMost(c.maxWidth.toFloat()) else c.maxWidth.toFloat()
        val h = if (own < row) tall else w / own
        val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(Math.round(w), Math.round(h).coerceAtLeast(1)))
        layout(p.width, p.height) { p.place(0, 0) }
    }

/**
 * ⭐⭐ A picture input with no picture yet: its name and a plus on one line, the whole of it the target. ONE function for every such
 * place (the tiles above, a DiT edit's [ReferencesRow]). [dim] is an input this model cannot use, still tappable for the reason.
 */
@Composable
internal fun EmptyPictureRow(
    label: String, modifier: Modifier = Modifier, dim: Boolean = false,
    /** ⭐ The name above the plus, as a picture's stands above it: for a place too narrow for both on one line. */
    stacked: Boolean = false,
    onClick: () -> Unit,
) {
    val choose = rememberIconHint(stringResource(R.string.inspector_cd_choose_tile, label))
    Box(modifier.alpha(if (dim) 0.38f else 1f).iconHint(choose)) {
        IconHintBubble(choose)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (stacked) Text(label, style = MaterialTheme.typography.titleSmall)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(com.abrah.nightmare.ui.Radius.control))
                .border(1.dp, MaterialTheme.studio.controlBorder, RoundedCornerShape(com.abrah.nightmare.ui.Radius.control))
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!stacked) Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
        }
    }
}

/**
 * ⭐ Two characters on Anima, first left and second right, each what the one Reference tile is: the part the model reads, and a tap
 * opens the editor on its own tab. ⚠ A slot with no picture yet has nothing to crop, so its tap picks one.
 */
@Composable
internal fun characterTiles(
    node: com.abrah.nightmare.Node,
    slots: List<ReferenceSlot>,
    onPicked: (sourceNode: String, uri: String) -> Unit,
    panel: @Composable (slot: ReferenceSlot) -> Unit,
): List<EditorTile> {
    // ⚠ Saveable: the picker is another activity, and a recreation while it is open dropped the chosen photo.
    var picking by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberImagePick { uri -> picking?.let { onPicked(it, uri) }; picking = null }
    val name = stringResource(R.string.inspector_reference)
    return slots.mapIndexed { i, s ->
        val rect = portCropRectOf(node, s.port)
        val framed = rememberOffMain(node.id, "tile ${s.port}", s.picture, rect, keep = true) {
            val src = s.picture ?: return@rememberOffMain null
            // ⚠ Audit A09-2: a thumbnail, not the region at its own pixels ([thumbSize]).
            val (tw, th) = thumbSize(rect.w * src.width, rect.h * src.height)
            CropNode.render(src.asAndroidBitmap(), rect.x, rect.y, rect.w, rect.h, tw, th, CropNode.PAD_BLACK).first.asImageBitmap()
        }
        EditorTile(
            "$name ${i + 1}", framed.takeIf { s.picture != null }, empty = s.picture == null,
            onTap = if (s.picture != null) null else ({ if (s.pickable) { picking = s.sourceNode; pick() } }),
            panel = { panel(s) },
        )
    }
}

/**
 * ⭐ A tile's tab when the model cannot use it ([EditorTile.unavailable]): the reason, in
 * ordinary hint grey — information, not a failure (`docs/UI.md` §8.5).
 */
@Composable
private fun UnavailableNotice(why: String) {
    Text(
        why,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(16.dp),
    )
}

/**
 * ⭐ The popup's content: the two tabs side by side and the tab's panel — its
 * picture CENTRED in the width, the controls under it.
 */
@Composable
internal fun InpaintPopupBody(
    tab: Int,
    labels: List<String>,
    onTab: (Int) -> Unit,
    /** ⚠ The SELECTED tab's panel — the caller's tile list owns which. */
    panel: @Composable () -> Unit,
) {
    // ⚠⚠⚠ **Rule changed AGAIN 2026-09-26, at the user's ask: no ✕ — the
    // window is a pull-down sheet like every other** (the caller). On
    // 2026-09-23 it had gone the other way, because its own hand-built drag
    // closed it while scrolling to the checkboxes; a real sheet only pulls
    // once the content is at its top (`docs/LEGACY.md`).
    Column(
        Modifier.fillMaxSize()
            // ⭐ Kept: every touch-down in this window, seen FIRST and consumed
            // never (`Initial` pass). With `NmMaskTouch` in [MaskEditor] it
            // says whether a touch that did nothing reached the window at all
            // (reported 2026-09-23: drags on the frame's sides register nothing).
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        e.changes.filter { it.pressed && !it.previousPressed }.forEach {
                            android.util.Log.i(
                                "NmPopupTouch",
                                "down x=${it.position.x.toInt()} y=${it.position.y.toInt()} " +
                                    "window=${size.width}x${size.height}",
                            )
                        }
                    }
                }
            }
            // ⚠⚠ VERTICAL padding only here — the side gutters live INSIDE the
            // scrolling column below. They sat out here, so a drag beside the
            // picture belonged to nothing and the window could not be scrolled
            // at all while the picture filled the width (reported 2026-09-23:
            // *"how am i supposed to scroll this"*).
            .padding(vertical = if (com.abrah.nightmare.ui.shortWindow()) 8.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ⭐ ControlNet alone gets no bar (Abraham, 2026-12-27); a lone Crop or Layout keeps its own.
        if (labels != listOf(stringResource(R.string.cn_label))) Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            // ⭐ Two tabs SIDE BY SIDE, each half the row, in the pill style
            // of [com.abrah.nightmare.ui.SwipeTabs]. ⚠ Three on a narrow phone or with large text: a second line, all pills as
            // tall. Cut to one, "Reference 1" and "Reference 2" both read "Reference" (2026-12-27).
            // ⚠ Only then: filled always, every popup's pills grow from 40 dp to the 48 dp of their touch area.
            var wrapped by remember(labels, androidx.compose.ui.platform.LocalConfiguration.current) { mutableStateOf(false) }
            Row(Modifier.weight(1f).height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.forEachIndexed { i, label ->
                    val on = tab == i
                    androidx.compose.material3.Surface(
                        onClick = { onTab(i) },
                        shape = RoundedCornerShape(20.dp),
                        color = if (on) MaterialTheme.colorScheme.secondaryContainer
                        else androidx.compose.ui.graphics.Color.Transparent,
                        border = if (on) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.weight(1f).then(if (wrapped) Modifier.fillMaxHeight() else Modifier),
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (on) MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            maxLines = 2,
                            onTextLayout = { if (it.lineCount > 1) wrapped = true },
                            modifier = (if (wrapped) Modifier.fillMaxSize().wrapContentHeight() else Modifier.fillMaxWidth()).padding(vertical = 10.dp),
                        )
                    }
                }
            }
        }
        Column(
            // ⚠ The gutter is INSIDE the scroll (padding after verticalScroll),
            // 24dp so a thumb fits beside the picture and scrolls the window.
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            // ⚠ The EDITORS centre themselves (window-fit, [CropEditor]); the
            // text under them stays left-aligned like every other sheet.
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            panel()
        }
    }
}

/**
 * ⭐⭐⭐ **How tall a picture may be in the sheet** — ONE number, asked by
 * every surface that draws one.
 *
 * ⚠⚠ It was `min(240.dp, 40% of the window)` for the node's own picture and
 * `min(180.dp, 30%)` for the Received one above it, written out at two call
 * sites. Two pictures meant to be COMPARED drawn at two different caps makes
 * the smaller one read as the worse render, and 240dp on a 900dp window left
 * most of the sheet empty — *"dont u see all the free space vertically"*,
 * 2026-09-22.
 *
 * ⚠ Bounded by the WINDOW, not a flat dp: in landscape the whole window is
 * ~360dp tall, so a flat cap is the entire screen.
 *
 * @param pair true when a Received/Made stack is being drawn, so the two
 *   together plus their labels and icon rows still fit a scroll's worth.
 */
@Composable
internal fun pictureCap(pair: Boolean = false): androidx.compose.ui.unit.Dp {
    val window = LocalConfiguration.current.screenHeightDp.dp
    return if (pair) minOf(280.dp, window * 0.32f) else minOf(420.dp, window * 0.52f)
}

/**
 * ⭐ The little BAT toggle beside a sweepable knob.
 *
 * ⚠ It shows ARMED state by colour, not by a second label: the row is already
 * a name, a value and a slider, and a fourth element would wrap on a phone.
 */
/** ⭐ An ARMED knob's row: its name, what it will sweep, and the toggle. ONE function for the choice and the range. */
@Composable
internal fun ArmedSweepRow(label: String, values: List<String>, armed: String, shown: String = values.joinToString(", "), onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.inspector_batching_values, values.size, shown),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        BatchToggle(armed = armed, onClick = onClick)
    }
}

/** ⭐ [BatchToggle] on a prose box's top border, in the sheet's colour, as [TranslateToggle] sits there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BorderBatchToggle(armed: String?, onClick: () -> Unit) {
    Surface(
        color = androidx.compose.material3.BottomSheetDefaults.ContainerColor,
        shape = CircleShape,
        modifier = Modifier.padding(end = 8.dp).offset(y = (-8).dp),
    ) { BatchToggle(armed = armed, onClick = onClick) }
}

@Composable
internal fun BatchToggle(armed: String?, onClick: () -> Unit) {
    HintIconButton(onClick = onClick, hint = if (armed == null) stringResource(R.string.inspector_sweep_this) else stringResource(R.string.inspector_sweeping, armed), modifier = Modifier.size(32.dp)) {
        Icon(
            com.abrah.nightmare.ui.BatchIcon,
            contentDescription = null,
            tint = if (armed != null) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * ⭐⭐ The prompt box's tag toolbar, shown while the box is being edited — local-dream's
 * (`PromptTagTextField`), the user's ask 2026-10-08. ↑ / ↓ the weight of the tag
 * under the caret, ✕ delete it, + a new one after it, then undo / redo. The edits
 * are [com.abrah.nightmare.PromptTags]; 32dp buttons, [PictureActions]' size.
 */
@Composable
internal fun PromptToolbar(
    canUndo: Boolean,
    canRedo: Boolean,
    onHeavier: () -> Unit,
    onLighter: () -> Unit,
    onDelete: () -> Unit,
    onAdd: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
) {
    @Composable
    fun B(icon: androidx.compose.ui.graphics.vector.ImageVector, what: Int, enabled: Boolean = true, onClick: () -> Unit) =
        HintIconButton(onClick = onClick, hint = stringResource(what), enabled = enabled, modifier = Modifier.size(32.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        }
    Row(verticalAlignment = Alignment.CenterVertically) {
        B(androidx.compose.material.icons.Icons.Filled.KeyboardArrowUp, R.string.tag_heavier, onClick = onHeavier)
        B(androidx.compose.material.icons.Icons.Filled.KeyboardArrowDown, R.string.tag_lighter, onClick = onLighter)
        B(androidx.compose.material.icons.Icons.Filled.Close, R.string.tag_delete, onClick = onDelete)
        B(androidx.compose.material.icons.Icons.Filled.Add, R.string.tag_add, onClick = onAdd)
        Spacer(Modifier.width(12.dp))
        B(com.abrah.nightmare.ui.UndoIcon, R.string.tag_undo, enabled = canUndo, onClick = onUndo)
        B(com.abrah.nightmare.ui.RedoIcon, R.string.tag_redo, enabled = canRedo, onClick = onRedo)
    }
}

/** A picture on the canvas the describe button can read — its node's name, its image id. */
internal data class DescribePicture(val label: String, val imageId: String, val bitmap: ImageBitmap?)

/**
 * ⭐ Every picture on the canvas a person would mean by "this one": what an IMAGE
 * node holds (the i2i photo, a reference) and what an OUTPUT node made. ⚠ Not the
 * samplers' own previews — those are the output's picture a second time.
 */
internal fun describePictures(
    state: CanvasState,
    types: Map<String, com.abrah.nightmare.NodeType>,
    imageFor: (String) -> ImageBitmap?,
): List<DescribePicture> =
    state.workflow.graph.nodes
        .filter { it.type == "core.image" || it.type == com.abrah.nightmare.MediaOutputNode.name }
        .mapNotNull { n ->
            val id = state.previews[n.id]?.first ?: return@mapNotNull null
            DescribePicture(com.abrah.nightmare.nodeNameOf(n, types).primary, id, imageFor(id))
        }
        .distinctBy { it.imageId }

/**
 * ⭐⭐ The prompt's describe button (`docs/FLORENCE.md`) — [TranslateToggle]'s
 * look, and ONE dialog that walks three steps: pick a picture, wait, then (when
 * the prompt already has text) add or replace.
 *
 * ⚠ The decisions are the user's, 2026-10-08: a button with a picker and NO wire
 * (the prompt node stays a source, and a port here would read like the sampler's
 * `reference`, which copies a look, not words); ask before touching text already
 * there; sentences now, booru tags later.
 *
 * ⚠⚠ The photo picker is registered HERE, unconditionally — not inside the
 * dialog's `if`, which flips while the picker is up ([rememberImagePick]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DescribeToggle(
    prompt: String,
    pictures: List<DescribePicture>,
    defaultMode: com.abrah.nightmare.DescribeMode,
    /** ⭐ The vision chip's first style for this prompt, or null for no vision chip. */
    visionMode: com.abrah.nightmare.DescribeMode?,
    onDescribe: (picture: String, mode: com.abrah.nightmare.DescribeMode, done: (String?) -> Unit) -> Unit,
    onWrite: (String) -> Unit,
    /** ⚠ Read at the TAP — whether "Describing…" is true, or a download popup is coming. */
    isReady: (com.abrah.nightmare.DescribeMode) -> Boolean,
    /** ⭐ The negative box's button: one mode ([com.abrah.nightmare.DescribeMode.VLM_FLAWS]), no choosers. */
    negative: Boolean = false,
    /** ⭐ TG-009: the shipped prompt model's download, from [PromptModelLine]. */
    onGetPromptModel: ((forEnhance: Boolean) -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    // ⭐ Opens on the checkpoint's kind (tags for an anime model) — the user's call, 2026-10-08.
    var mode by androidx.compose.runtime.saveable.rememberSaveable(defaultMode) { mutableStateOf(defaultMode) }
    // ⚠ A layout is a MOSS-Image prompt only (GitHub #158: an Anima prompt got the layout's JSON, "label" and "bbox"
    // and all). Kept from an earlier MOSS prompt, it falls back to the style this checkpoint reads.
    if (mode == com.abrah.nightmare.DescribeMode.VLM_LAYOUT && visionMode != com.abrah.nightmare.DescribeMode.VLM_LAYOUT) {
        mode = visionMode ?: defaultMode
    }
    var working by remember { mutableStateOf(false) }
    var offer by remember { mutableStateOf<String?>(null) }
    // ⚠ The text as it is when the caption LANDS, not when the tap happened.
    val latest = androidx.compose.runtime.rememberUpdatedState(prompt)
    // ⚠ A dialog closed while describing must not write when the caption lands.
    var ticket by remember { mutableStateOf(0) }
    val start: (String) -> Unit = { picture ->
        // ⚠⚠ A missing model is NOT "Describing…". Reported from the phone,
        // 2026-10-08: the spinner sat over the download popup, so it read as
        // working while nothing would happen until the person pressed Download.
        // ⇒ Step aside for the popup; the caption, when the download lands, opens
        // the dialog again at the add/replace question (or fills an empty prompt).
        val ready = isReady(mode)
        working = ready
        if (!ready) open = false
        val mine = ++ticket
        onDescribe(picture, mode) { caption ->
            if (mine != ticket) return@onDescribe
            working = false
            when {
                caption.isNullOrBlank() -> open = false
                latest.value.isBlank() -> { onWrite(caption); open = false }
                else -> { offer = caption; open = true }
            }
        }
    }
    val pick = rememberImagePick { uri -> start(uri) }
    val close: () -> Unit = {
        // ⚠ Audit A14-4: the model stops too, or the next describe waited for this answer to its end.
        if (working) com.abrah.nightmare.vlm.VisionDescriber.cancel()
        open = false; working = false; offer = null; ticket += 1
    }

    Surface(
        color = androidx.compose.material3.BottomSheetDefaults.ContainerColor,
        shape = CircleShape,
        modifier = Modifier.padding(end = 8.dp).offset(y = (-8).dp),
    ) {
        HintIconButton(onClick = { open = true }, hint = stringResource(R.string.describe_action), modifier = Modifier.size(32.dp)) {
            Icon(
                com.abrah.nightmare.ui.DescribeIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
    if (!open) return
    val caption = offer
    when {
        // ⭐ §8.10's ALTERNATIVES shape: tappable rows, one Cancel — choosing is
        // the confirmation. ⚠ The caption is SHOWN, so nothing is written unread.
        caption != null -> com.abrah.nightmare.ui.StudioDialog(
            ownScroll = true,
            onDismissRequest = close,
            title = { Text(stringResource(R.string.describe_offer_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // ⚠ Bounded and scrolled, as the enhancer's answer is: a long description pushed Add and Replace
                    // below the dialog, leaving only Cancel (GitHub #158).
                    Text(
                        caption, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    )
                    Spacer(Modifier.height(8.dp))
                    StudioTextButton(onClick = {
                        onWrite(com.abrah.nightmare.ImageCaption.appended(latest.value, caption)); close()
                    }) { Text(stringResource(R.string.describe_add)) }
                    StudioTextButton(onClick = { onWrite(caption); close() }) {
                        Text(stringResource(R.string.describe_replace))
                    }
                }
            },
            confirmButton = {},
            dismissButton = { StudioOutlinedButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
        )
        working -> com.abrah.nightmare.ui.StudioDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.describe_action)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        com.abrah.nightmare.ui.StudioCircularProgress(Modifier.size(24.dp))
                        Text(stringResource(R.string.describe_working), style = MaterialTheme.typography.bodyMedium)
                    }
                    // ⭐ The vision model's answer as it is written (GitHub #120): tens of seconds of a bare spinner read as a hang.
                    if (mode.vision != null) {
                        val live by com.abrah.nightmare.vlm.VisionDescriber.live.collectAsState()
                        if (live.isNotBlank()) {
                            Text(
                                live.trim(),
                                style = NoteTextStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 8,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { StudioOutlinedButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
        )
        else -> com.abrah.nightmare.ui.StudioDialog(
            ownScroll = true,
            onDismissRequest = close,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.describe_action), modifier = Modifier.weight(1f, fill = false))
                    if (negative) com.abrah.nightmare.ui.InfoBubble(stringResource(R.string.describe_action), stringResource(R.string.describe_flaws_hint))
                }
            },
            text = {
                // ⚠ Scrolls: an AlertDialog does not scroll its own text slot (as [BatchSheet]).
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!negative) {
                    val words = mapOf(
                        com.abrah.nightmare.DescribeMode.SHORT to stringResource(R.string.describe_short),
                        com.abrah.nightmare.DescribeMode.DETAILED to stringResource(R.string.describe_detailed),
                        com.abrah.nightmare.DescribeMode.TAGS to stringResource(R.string.describe_tags),
                    )
                    // ⭐ The vision model is ONE chip (GitHub #120); what it writes is the row under it.
                    val vlmWord = stringResource(R.string.describe_vlm)
                    val vision = mode.vision != null
                    Chooser(
                        label = stringResource(R.string.describe_length),
                        hint = stringResource(R.string.describe_vlm_hint).takeIf { vision },
                        note = stringResource(
                            when {
                                vision -> R.string.describe_vlm_hint_short
                                mode == com.abrah.nightmare.DescribeMode.TAGS -> R.string.describe_tags_hint
                                else -> R.string.describe_words_hint
                            },
                        ),
                        options = words.values.toList() + listOfNotNull(vlmWord.takeIf { visionMode != null }),
                        current = if (vision) vlmWord else words.getValue(mode),
                        onPick = { w ->
                            mode = if (w == vlmWord) {
                                if (vision) mode else visionMode ?: mode
                            } else words.entries.first { it.value == w }.key
                        },
                    )
                    if (vision) {
                        val forms = listOfNotNull(
                            com.abrah.nightmare.DescribeMode.VLM_PROSE to stringResource(R.string.describe_vlm_prose),
                            com.abrah.nightmare.DescribeMode.VLM_TAGS to stringResource(R.string.describe_tags),
                            (com.abrah.nightmare.DescribeMode.VLM_LAYOUT to stringResource(R.string.layout_tab))
                                .takeIf { visionMode == com.abrah.nightmare.DescribeMode.VLM_LAYOUT },
                        ).toMap()
                        Chooser(
                            label = stringResource(R.string.describe_vlm_form),
                            hint = null,
                            options = forms.values.toList(),
                            current = forms.getValue(mode),
                            onPick = { w -> mode = forms.entries.first { it.value == w }.key },
                        )
                    }
                    }
                    // ⭐ TG-009: which model reads the picture, named.
                    if (mode.vision != null) PromptModelLine(picture = true, onGetPromptModel = onGetPromptModel, beforeOffer = close)
                    Text(stringResource(R.string.describe_on_canvas), style = MaterialTheme.typography.labelLarge)
                    if (pictures.isEmpty()) {
                        Text(
                            stringResource(R.string.describe_none_on_canvas),
                            style = NoteTextStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (p in pictures) {
                                Column(
                                    Modifier.width(72.dp).clickable { start(p.imageId) },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box(
                                        Modifier.size(72.dp).clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant),
                                    ) {
                                        p.bitmap?.let {
                                            Image(it, contentDescription = p.label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                        }
                                    }
                                    Text(p.label, style = NoteTextStyle, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    com.abrah.nightmare.ui.StudioOutlinedButton(onClick = pick, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.describe_from_phone))
                    }
                }
            },
            confirmButton = {},
            dismissButton = { StudioOutlinedButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * ⭐⭐ The prompt's translate button, and its undo — [BatchToggle]'s size and
 * tint, the knob-row icon beside it.
 *
 * ⚠ Painted in the SHEET's colour so it cuts the field's top border the way
 * the label does on the other side. ⚠ Raised 8dp to sit ON that border (the
 * outlined field's label inset); the top 8dp of it is outside its parent and
 * takes no touches, which leaves 24 of its 32dp.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TranslateToggle(undo: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = androidx.compose.material3.BottomSheetDefaults.ContainerColor,
        shape = CircleShape,
        modifier = modifier.padding(end = 8.dp).offset(y = (-8).dp),
    ) {
        HintIconButton(onClick = onClick, hint = stringResource(if (undo) R.string.translate_undo else R.string.translate_action), modifier = Modifier.size(32.dp)) {
            Icon(
                if (undo) com.abrah.nightmare.ui.UndoIcon else com.abrah.nightmare.ui.TranslateIcon,
                contentDescription = null,
                tint = if (undo) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * ⭐ TG-009 (the owner, 2026-12-24): the model Enhance or Describe runs on, named; when it is an image model's text encoder,
 * the shipped model's download is one tap away ([beforeOffer] closes the dialog under the popup). Nothing when no model is
 * on the phone: the tap itself asks for the download.
 */
@Composable
internal fun PromptModelLine(picture: Boolean, onGetPromptModel: ((forEnhance: Boolean) -> Unit)?, beforeOffer: () -> Unit) {
    val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val source = remember(picture) { com.abrah.nightmare.vlm.VisionDescriber.source(appCtx, picture) } ?: return
    val shippedLabel = stringResource(R.string.describe_vlm_label)
    val (name, from) = com.abrah.nightmare.vlm.PromptSources.shown(source, shippedLabel)
    Text(
        if (from == null) stringResource(R.string.prompt_model_used, name) else stringResource(R.string.prompt_model_from, name, from),
        style = NoteTextStyle,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (!source.shipped) ShippedModelLink(picture, onGetPromptModel, beforeOffer)
}

/** ⭐ The shipped prompt model's download. ⚠ None once it is on the phone: an encoder can then be the person's own pick ([EnhanceWindow]). */
@Composable
private fun ShippedModelLink(picture: Boolean, onGetPromptModel: ((forEnhance: Boolean) -> Unit)?, beforeOffer: () -> Unit) {
    val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    if (onGetPromptModel == null || remember { com.abrah.nightmare.vlm.VisionDescriber.isInstalled(appCtx) }) return
    StudioTextButton(onClick = { beforeOffer(); onGetPromptModel(!picture) }) {
        Text(stringResource(R.string.prompt_model_download, stringResource(R.string.describe_vlm_label)))
    }
}

/**
 * ⭐⭐ What a hold on the sparkle opens (the user, 2026-12-21: "a window showing the model and can we include a system prompt",
 * 2026-12-27): the model that writes, a choice when the phone has more than one, and the instructions for [family], the
 * person's to change. ⚠ Kept as they are typed ([com.abrah.nightmare.vlm.EnhanceSettings]), so a plain tap uses them too.
 */
@Composable
private fun EnhanceWindow(
    family: com.abrah.nightmare.vlm.PromptEnhance.Instructions,
    onGetPromptModel: ((forEnhance: Boolean) -> Unit)?,
    onWrite: () -> Unit,
    onClose: () -> Unit,
) {
    val settings = com.abrah.nightmare.vlm.EnhanceSettings
    val vd = com.abrah.nightmare.vlm.VisionDescriber
    val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val builtIn = remember(family) { com.abrah.nightmare.vlm.PromptEnhance.builtIn(family) }
    var text by remember(family) { mutableStateOf(settings.own(appCtx, family) ?: builtIn) }
    val set: (String) -> Unit = { text = it; settings.setOwn(appCtx, family, it) }
    com.abrah.nightmare.ui.StudioDialog(
        ownScroll = true,
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.enhance_action)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val models = remember { vd.enhanceChoices(appCtx) }
                val shippedLabel = stringResource(R.string.describe_vlm_label)
                val names = models.map { m ->
                    val (name, from) = com.abrah.nightmare.vlm.PromptSources.shown(m, shippedLabel)
                    if (from == null) name else stringResource(R.string.prompt_model_option, name, from)
                }
                var picked by remember { mutableStateOf(vd.source(appCtx, picture = false)?.kind) }
                if (picked == null && models.isNotEmpty()) {
                    // ⭐ One NPU session (the 8 Gen 2): a big encoder runs only when picked, so none is shown as in use.
                    models.forEachIndexed { i, m ->
                        StudioTextButton(onClick = { picked = m.kind; settings.setModel(appCtx, m.kind) }) {
                            Text(stringResource(R.string.prompt_model_use, names[i]))
                        }
                    }
                    ShippedModelLink(picture = false, onGetPromptModel, beforeOffer = onClose)
                } else if (models.size > 1) {
                    Chooser(
                        stringResource(R.string.enhance_model), null, names,
                        names[models.indexOfFirst { it.kind == picked }.coerceAtLeast(0)],
                        onPick = { n -> models[names.indexOf(n)].kind.let { picked = it; settings.setModel(appCtx, it) } },
                        variesInLength = true,
                    )
                    ShippedModelLink(picture = false, onGetPromptModel, beforeOffer = onClose)
                } else {
                    PromptModelLine(picture = false, onGetPromptModel = onGetPromptModel, beforeOffer = onClose)
                }
                StudioTextField(
                    value = text,
                    onValueChange = set,
                    label = { Text(stringResource(family.label)) },
                    textStyle = MaterialTheme.typography.bodySmall,
                    minLines = 4,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (text != builtIn) {
                    StudioTextButton(onClick = { set(builtIn) }) { Text(stringResource(R.string.enhance_default)) }
                }
            }
        },
        confirmButton = { com.abrah.nightmare.ui.StudioButton(onClick = onWrite) { Text(stringResource(R.string.enhance_write)) } },
        dismissButton = { StudioOutlinedButton(onClick = onClose) { Text(stringResource(R.string.close)) } },
    )
}

private val com.abrah.nightmare.vlm.PromptEnhance.Instructions.label: Int
    get() = when (this) {
        com.abrah.nightmare.vlm.PromptEnhance.Instructions.MOSS -> R.string.enhance_rules_moss
        com.abrah.nightmare.vlm.PromptEnhance.Instructions.H3 -> R.string.enhance_rules_h3
        com.abrah.nightmare.vlm.PromptEnhance.Instructions.TAGS -> R.string.enhance_rules_tags
        com.abrah.nightmare.vlm.PromptEnhance.Instructions.PROSE -> R.string.enhance_rules_prose
    }

/**
 * ⭐⭐ The prompt enhancer's button (`docs/FLORENCE.md` §7): Qwen3-VL rewrites the prompt into what the wired checkpoint
 * reads, the answer streaming in a dialog as the describe button's does; the result is SHOWN with Use it, Try again (a
 * new seed) and Cancel, never written unread. Once used, the slot is Undo while the box still holds the result.
 * ⭐ A hold opens [EnhanceWindow], on Undo too: that is when a person has read an answer and wants other instructions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EnhanceToggle(
    prompt: String,
    onEnhance: (seed: Int, done: (String?) -> Unit) -> Unit,
    onWrite: (String) -> Unit,
    /** ⭐ TG-009: the shipped prompt model's download, from [PromptModelLine]. */
    onGetPromptModel: ((forEnhance: Boolean) -> Unit)? = null,
    /** ⭐ Whose instructions the hold's window edits: the family this prompt feeds. */
    family: com.abrah.nightmare.vlm.PromptEnhance.Instructions = com.abrah.nightmare.vlm.PromptEnhance.Instructions.PROSE,
) {
    var window by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    var offer by remember { mutableStateOf<String?>(null) }
    // (the text before, the text written): Undo while the box holds the second.
    var undo by remember { mutableStateOf<Pair<String, String>?>(null) }
    var ticket by remember { mutableStateOf(0) }
    // ⭐ A tap still owed its answer: the model popup closed the dialog, and what is chosen or downloaded there writes on.
    var owed by remember { mutableStateOf(false) }
    val rewriting by com.abrah.nightmare.vlm.VisionDescriber.rewriting.collectAsState()
    val latest = androidx.compose.runtime.rememberUpdatedState(prompt)
    val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val start: () -> Unit = {
        offer = null
        owed = true
        // ⚠⚠ GitHub #151: with the model missing, the download popup opened UNDER this dialog's spinner and showed only
        // after Cancel ("waits for several minutes"). [DescribeToggle]'s rule: step aside for the popup; the answer,
        // when the download lands, opens the dialog again.
        // ⭐ TG-009: an image model's encoder counts ([com.abrah.nightmare.vlm.VisionDescriber.canEnhance]).
        open = com.abrah.nightmare.vlm.VisionDescriber.canEnhance(appCtx)
        val mine = ++ticket
        onEnhance(kotlin.random.Random.nextInt(1, Int.MAX_VALUE)) { text ->
            if (mine != ticket) return@onEnhance
            if (text.isNullOrBlank()) open = false else { offer = text; open = true; owed = false }
        }
    }
    val close: () -> Unit = {
        if (offer == null) com.abrah.nightmare.vlm.VisionDescriber.cancel()
        open = false; offer = null; owed = false; ticket += 1
    }
    val undoing = undo?.takeIf { it.second == prompt }
    Surface(
        color = androidx.compose.material3.BottomSheetDefaults.ContainerColor,
        shape = CircleShape,
        modifier = Modifier.padding(end = 8.dp).offset(y = (-8).dp),
    ) {
        HintIconButton(
            onClick = {
                if (undoing != null) { onWrite(undoing.first); undo = null } else start()
            },
            hint = stringResource(if (undoing != null) R.string.enhance_undo else R.string.enhance_action),
            modifier = Modifier.size(32.dp),
            onHold = { window = true },
            holdLabel = stringResource(R.string.enhance_window),
        ) {
            Icon(
                if (undoing != null) com.abrah.nightmare.ui.UndoIcon else com.abrah.nightmare.ui.SparkleIcon,
                contentDescription = null,
                tint = if (undoing != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
    if (window) EnhanceWindow(family, onGetPromptModel, onWrite = { window = false; start() }, onClose = { window = false })
    if (!open && !(owed && rewriting)) return
    val text = offer
    com.abrah.nightmare.ui.StudioDialog(
        ownScroll = true,
        onDismissRequest = close,
        title = { Text(stringResource(R.string.enhance_action)) },
        text = {
            Column(
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (text == null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        com.abrah.nightmare.ui.StudioCircularProgress(Modifier.size(24.dp))
                        Text(stringResource(R.string.enhance_working), style = MaterialTheme.typography.bodyMedium)
                    }
                    val live by com.abrah.nightmare.vlm.VisionDescriber.live.collectAsState()
                    if (live.isNotBlank()) {
                        Text(live.trim(), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Text(text, style = MaterialTheme.typography.bodyMedium)
                }
                // ⭐ TG-009: the model that writes it, named.
                PromptModelLine(picture = false, onGetPromptModel = onGetPromptModel, beforeOffer = close)
            }
        },
        confirmButton = {
            if (text != null) {
                com.abrah.nightmare.ui.DialogButtonStack {
                    com.abrah.nightmare.ui.StudioButton(
                        onClick = { undo = latest.value to text; onWrite(text); close() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.enhance_use)) }
                    StudioOutlinedButton(onClick = start, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.enhance_again))
                    }
                    StudioOutlinedButton(onClick = close, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
        },
        dismissButton = if (text == null) {
            { StudioOutlinedButton(onClick = close) { Text(stringResource(R.string.cancel)) } }
        } else null,
    )
}

/**
 * ⭐⭐ Arm a knob for a sweep — **with sliders, never a text box.**
 *
 * ⚠⚠⚠ The first version asked people to type `1..20 by 2`. That is a grammar to
 * learn, on a phone keyboard, where a typo is silent until the count reads zero
 * — and the person typing it has a slider for every other number in this app.
 * Reported bluntly from the phone, 2026-09-10.
 *
 * ⇒ Three shapes, one per kind of knob:
 *  - a **range** (`steps`, `cfg`, `denoise`): from, to, and a step that can only
 *    grow, in multiples of the knob's own increment
 *  - a **set** (`scheduler`): multi-select over its declared options
 *  - a **count** (`seed`): how many, because a seed is an identifier rather than
 *    a magnitude and "seeds 1000..1009" is nobody's intent
 *
 * ⚠⚠ **The step only gets COARSER.** `cfg` moves in 0.1; allowing finer makes
 * 1..20 into 1900 renders, and the cap would then refuse after the work of
 * setting it up rather than before. ⚠ And `to` is SNAPPED to the last value the
 * step actually reaches — otherwise the slider shows a bound the sweep never
 * produces, which is a control lying about its own state.
 */
@Composable
internal fun BatchDialog(
    node: com.abrah.nightmare.Node,
    widget: Widget,
    alreadyArmed: Int,
    onDismiss: () -> Unit,
    onSet: (String) -> Unit,
) {
    val stored = com.abrah.nightmare.BatchParams.armed(node, widget.name).orEmpty()
    val sweep = remember(widget) {
        com.abrah.nightmare.BatchParams.sweepFor(
            widget.name, widget.min, widget.max, widget.type == "int",
        )
    }
    val isRange = com.abrah.nightmare.BatchParams.isRange(widget.name)

    // ⚠ Seeded from what is already armed, so reopening an armed knob shows
    // where it is instead of resetting it.
    val parsed = remember(stored) { com.abrah.nightmare.BatchValues.parse(stored) }
    var from by remember {
        mutableStateOf((parsed.firstOrNull()?.toFloatOrNull() ?: sweep.min.toFloat()).let { if (widget.cutsPastMax) it.coerceIn(sweep.min.toFloat(), sweep.max.toFloat()) else it })
    }
    var to by remember {
        mutableStateOf((parsed.lastOrNull()?.toFloatOrNull() ?: sweep.max.toFloat()).let { if (widget.cutsPastMax) it.coerceIn(sweep.min.toFloat(), sweep.max.toFloat()) else it })
    }
    // How many of the knob's natural increments one sweep step is.
    var mult by remember {
        mutableStateOf(
            if (parsed.size > 1) {
                val d = (parsed[1].toFloatOrNull() ?: 0f) - (parsed[0].toFloatOrNull() ?: 0f)
                (d / sweep.step).roundToInt().coerceAtLeast(1)
            } else {
                1
            }
        )
    }
    var chosen by remember {
        mutableStateOf(stored.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet())
    }
    // ⭐ The SEED is swept by COUNT ([com.abrah.nightmare.BatchParams.isCount]): one "how many" slider. ⚠ From/to
    // sliders over 1..10 read as seeds 1, 2, 3, while `rollSeeds` swaps them for random ones at the start.
    val isCount = com.abrah.nightmare.BatchParams.isCount(widget.name)
    // ⭐ A PROMPT batch (#137): whole prompts, one per line, the node's own prompt as the first when nothing is armed.
    val isList = com.abrah.nightmare.BatchParams.isList(widget.name)
    var listText by remember {
        mutableStateOf(stored.ifBlank { node.params[widget.name].orEmpty().lines().joinToString(" ").trim() })
    }
    var count by remember {
        mutableStateOf(parsed.size.takeIf { it >= com.abrah.nightmare.BatchParams.MIN_PER_AXIS } ?: 4)
    }

    // ⚠⚠ Everything below is DERIVED from the sliders — no second source of
    // truth to drift from them.
    // ⚠⚠ **The sliders CORRECT THEMSELVES rather than letting you build an
    // invalid sweep and then refusing it.** The user's call, 2026-09-10: force
    // the controls to fit the validation.
    //
    // Two corrections, in this order:
    //  - too MANY values: the step is coarsened until the count fits the cap,
    //    because the range is what the person chose and the step is the thing
    //    they care least about
    //  - too FEW (one value): the step is fined back down, because a sweep of
    //    one is not a sweep and the cheapest fix is a smaller stride
    val maxMult = maxStepMultiple(sweep)
    val fitted = remember(from, to, mult, sweep) {
        var m = mult.coerceIn(1, maxMult)
        // Coarsen while the count is over the ceiling.
        while (m < maxMult && sweepCount(from, to, sweep.step, m) > com.abrah.nightmare.BatchParams.MAX_PER_AXIS) m++
        // …then fine down while the count is under the floor.
        while (m > 1 && sweepCount(from, to, sweep.step, m) < com.abrah.nightmare.BatchParams.MIN_PER_AXIS) m--
        m
    }
    val step = (sweep.step * fitted).toFloat()
    val n = sweepCount(from, to, sweep.step, fitted)
    val snappedTo = from + step * (n - 1).coerceAtLeast(0)
    val dp = if (sweep.int) 0 else if (sweep.step < 0.1) 2 else 1
    val values = if (n <= 0) emptyList() else (0 until n).map { i ->
        val v = from + step * i
        if (sweep.int) v.roundToInt().toString() else fixed(v, dp)
    }

    val spec = when {
        isList -> listText
        !isRange -> chosen.joinToString(", ")
        isCount -> (1..count).joinToString(", ")
        else -> values.joinToString(", ")
    }
    val others = alreadyArmed -
        (if (com.abrah.nightmare.BatchParams.armed(node, widget.name) != null) 1 else 0)
    val why = com.abrah.nightmare.BatchParams.refusalFor(widget.name, spec, others)
    val armedValues = com.abrah.nightmare.BatchParams.valuesOf(widget.name, spec, node)

    com.abrah.nightmare.ui.StudioDialog(
        ownScroll = true,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.inspector_sweep_title, widget.name.localizedKnobWord())) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when {
                    isList -> {
                        Text(
                            stringResource(R.string.inspector_sweep_prompts_note, com.abrah.nightmare.BatchParams.MAX_PER_AXIS),
                            style = NoteTextStyle,
                        )
                        StudioTextField(
                            value = listText,
                            onValueChange = { listText = it },
                            minLines = 4,
                            maxLines = 10,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    // ⭐ SCHEDULER: a set, with no order to make a range from.
                    !isRange -> {
                        Text(
                            stringResource(R.string.inspector_pick_up_to, com.abrah.nightmare.BatchParams.MAX_PER_AXIS),
                            style = NoteTextStyle,
                        )
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (o in widget.options.orEmpty()) {
                                com.abrah.nightmare.ui.StudioFilterChip(
                                    selected = o in chosen,
                                    onClick = {
                                        chosen = if (o in chosen) chosen - o else chosen + o
                                    },
                                    // ⚠ The scheduler's LABEL, as the armed row writes it; `dpm_sde_karras` is an id.
                                    label = { Text(if (widget.name == "scheduler") ModelCatalog.schedulerLabel(o) else o, fontSize = 12.sp) },
                                    shape = RoundedCornerShape(10.dp),
                                )
                            }
                        }
                    }
                    isCount -> {
                        Text(stringResource(R.string.inspector_sweep_count, count), style = MaterialTheme.typography.bodyMedium)
                        Slider(
                            value = count.toFloat(),
                            onValueChange = {
                                count = it.roundToInt().coerceIn(
                                    com.abrah.nightmare.BatchParams.MIN_PER_AXIS, com.abrah.nightmare.BatchParams.MAX_PER_AXIS,
                                )
                            },
                            valueRange = com.abrah.nightmare.BatchParams.MIN_PER_AXIS.toFloat()..com.abrah.nightmare.BatchParams.MAX_PER_AXIS.toFloat(),
                            steps = com.abrah.nightmare.BatchParams.MAX_PER_AXIS - com.abrah.nightmare.BatchParams.MIN_PER_AXIS - 1,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    // ⭐ RANGE: from, to, and a step that only gets coarser.
                    else -> {
                        Text(stringResource(R.string.inspector_from, fixed(from, dp)), style = MaterialTheme.typography.bodyMedium)
                        Slider(
                            value = from,
                            onValueChange = {
                                from = snapToStep(it, sweep)
                                if (to < from) to = from
                            },
                            valueRange = sweep.min.toFloat()..sweep.max.toFloat(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            stringResource(R.string.inspector_to, fixed(snappedTo, dp)),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Slider(
                            value = to,
                            onValueChange = { to = snapToStep(it, sweep).coerceAtLeast(from) },
                            valueRange = sweep.min.toFloat()..sweep.max.toFloat(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        // ⚠⚠ In MULTIPLES of the knob's own increment, so it can
                        // never go finer than the knob itself moves.
                        Text(stringResource(R.string.inspector_step, fixed(step, dp)), style = MaterialTheme.typography.bodyMedium)
                        Slider(
                            // ⚠ Shows the FITTED value, so the handle sits where
                            // the sweep actually is rather than where the drag
                            // left it — a slider that disagrees with its own
                            // result is the thing this correction exists to stop.
                            value = fitted.toFloat(),
                            onValueChange = { mult = it.roundToInt().coerceAtLeast(1) },
                            valueRange = 1f..maxMult.toFloat(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                // ⭐⭐ What it will actually run, always. This line is what
                // replaces having to understand a grammar.
                Text(
                    why ?: when {
                        armedValues.isEmpty() -> stringResource(R.string.inspector_not_sweeping)
                        isCount -> stringResource(R.string.inspector_sweep_seeds, armedValues.size)
                        isList -> stringResource(R.string.inspector_sweep_prompts, armedValues.size)
                        else -> stringResource(
                            R.string.inspector_sweep_runs,
                            armedValues.size,
                            armedValues.joinToString(", ") { if (widget.name == "scheduler") ModelCatalog.schedulerLabel(it) else it },
                        )
                    },
                    style = NoteTextStyle,
                    color = if (why != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            StudioButton(
                onClick = { onSet(spec); onDismiss() },
                enabled = why == null,
            ) { Text(stringResource(if (armedValues.isEmpty()) R.string.inspector_release else R.string.inspector_arm)) }
        },
        dismissButton = {
            // ⚠ Release reachable WITHOUT dragging a slider to nothing — one
            // tap, the same as the run bar's ✕.
            if (com.abrah.nightmare.BatchParams.armed(node, widget.name) != null) {
                StudioOutlinedButton(onClick = { onSet(""); onDismiss() }) { Text(stringResource(R.string.inspector_release)) }
            } else {
                StudioOutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

/**
 * ⚠⚠ Pure: how many values a sweep [from]..[to] holds when one step is [mult] of the knob's own increments
 * ([knobStep]). Counted in WHOLE increments. It was `(span / step).toInt() + 1` on the sliders' Floats, and a quotient
 * of two of those lands a hair under a whole number as often as on it (0.35 - 0.05 over 0.05 is 5.9999995): about
 * one range in four lost its last value, "To" read one step short of where the slider stood, and a sweep of two
 * neighbouring values was refused as not a batch. [com.abrah.nightmare.BatchValues.parse] guards the same sum.
 */
internal fun sweepCount(from: Float, to: Float, knobStep: Double, mult: Int): Int {
    if (knobStep <= 0.0 || mult <= 0) return 0
    val increments = Math.round((to - from).coerceAtLeast(0f) / knobStep).toInt()
    return increments / mult + 1
}

/** ⚠ Snap to the knob's own increment, so a slider cannot land between values. */
internal fun snapToStep(v: Float, sweep: com.abrah.nightmare.BatchParams.Sweep): Float {
    val s = sweep.step.toFloat()
    if (s <= 0f) return v
    return ((v / s).roundToInt() * s).coerceIn(sweep.min.toFloat(), sweep.max.toFloat())
}

/**
 * ⚠ How coarse the step may get: enough that the widest range still holds at
 * least two values, so the slider never reaches a setting that means nothing.
 */
private fun maxStepMultiple(sweep: com.abrah.nightmare.BatchParams.Sweep): Int {
    val steps = ((sweep.max - sweep.min) / sweep.step).toInt()
    return (steps / 2).coerceAtLeast(1)
}

/**
 * ⚠⚠ `Locale.ROOT`, and this is not pedantry. `"%.2f".format(1.5f)` uses the
 * DEFAULT locale, which across much of the world writes `1,50` — and
 * `"1,50".toFloatOrNull()` is null, so the param becomes unparseable and the
 * node throws `param "cfg" is not a number` at Run. A number a slider writes
 * has to be readable by the parser that reads it back.
 */
internal fun fixed(v: Float, decimals: Int): String =
    String.format(java.util.Locale.ROOT, "%.${decimals}f", v)


/**
 * ⭐⭐⭐ **Picture work OFF the main thread**, for a composable — the inspector's
 * tiles and the mask window's layers. [compute] runs on a background thread
 * whenever a key changes; until it lands, the PREVIOUS result is kept (so a
 * stroke does not blink the picture out), and a new [owner] — another node —
 * starts from nothing, so no node ever shows another's picture.
 *
 * ⚠⚠ **One run at a time per tile, the latest keys only** (a tester's log,
 * 2026-10-13: dragging a depth ControlNet's crop ran EIGHT depth estimates at
 * once, 5–15 s each, and starved every other tile — "framed" went 11 ms → 8 s).
 * Cancelling a [compute] does not stop it: it is plain blocking code. So a run
 * waits for the tile's previous one ([offMainLocks]), a waiting run is dropped
 * when the keys move again, and a recompute waits [OFF_MAIN_SETTLE_MS] first,
 * so a drag computes when it pauses, not at every pixel.
 * ⚠ **Reopening costs nothing** where [keep] is set (the hint and thumbnail
 * tiles): the last results are kept by owner, label and keys ([offMainCache]),
 * so opening a node whose inputs did not change shows its hint at once instead
 * of estimating depth again. ⚠ A picture key is held by IDENTITY HASH, never by
 * reference, so the cache cannot pin a 4096 px photo after its node is gone.
 *
 * ⚠ Timed to `NmPerf` ([com.abrah.nightmare.Perf.TAG]), so a
 * lag report is read off the phone.
 */
@Composable
internal fun <T : Any> rememberOffMain(
    owner: Any?,
    label: String,
    vararg keys: Any?,
    keep: Boolean = false,
    settleMs: Long = OFF_MAIN_SETTLE_MS,
    /** ⭐ Wait [settleMs] before the FIRST compute too (a picture just added; the crop is next). */
    settleFirst: Boolean = false,
    /**
     * ⭐ Stops a [compute] made stale mid-run, given the thread it runs on. Set, the compute is
     * awaited cancellably, so new keys stop the old run instead of queueing behind it.
     */
    onCancel: ((Thread) -> Unit)? = null,
    compute: () -> T?,
): T? {
    val caching = keep && pictureDispatcher !== kotlinx.coroutines.Dispatchers.Unconfined
    val cacheKey = if (caching) listOf(owner, label) + keys.map(::offMainKey) else null
    val held = remember(owner) {
        @Suppress("UNCHECKED_CAST")
        mutableStateOf(cacheKey?.let { k -> offMainCache[k] } as T?)
    }
    LaunchedEffect(owner, *keys) {
        cacheKey?.let { k -> offMainCache[k] }?.let {
            @Suppress("UNCHECKED_CAST")
            held.value = it as T
            return@LaunchedEffect
        }
        if ((held.value != null || settleFirst) && pictureDispatcher !== kotlinx.coroutines.Dispatchers.Unconfined) {
            kotlinx.coroutines.delay(settleMs)
        }
        val lock = synchronized(offMainLocks) {
            offMainLocks.getOrPut(owner to label) { kotlinx.coroutines.sync.Mutex() }
        }
        lock.withLock {
            val t0 = System.nanoTime()
            val v = if (onCancel != null && pictureDispatcher !== kotlinx.coroutines.Dispatchers.Unconfined) {
                var worker: Thread? = null
                val job = kotlinx.coroutines.CoroutineScope(pictureDispatcher).async {
                    worker = Thread.currentThread()
                    runCatching(compute).getOrNull()
                }
                try {
                    job.await()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    worker?.let(onCancel)
                    throw e
                }
            } else kotlinx.coroutines.withContext(pictureDispatcher) {
                runCatching(compute).getOrNull()
            }
            android.util.Log.i(
                com.abrah.nightmare.Perf.TAG,
                "$label: ${(System.nanoTime() - t0) / 1_000_000} ms (off main)",
            )
            if (v != null && cacheKey != null) offMainCache.put(cacheKey, v)
            held.value = v
        }
    }
    return held.value
}

/** A cache key part: pictures by identity hash and size, everything else as it is. */
private fun offMainKey(k: Any?): Any? = when (k) {
    is ImageBitmap -> Triple(System.identityHashCode(k), k.width, k.height)
    is android.graphics.Bitmap -> Triple(System.identityHashCode(k), k.width, k.height)
    else -> k
}

/** ⚠ How long a tile's keys must stay still before it recomputes ([rememberOffMain]). */
private const val OFF_MAIN_SETTLE_MS = 150L

/** ⚠ One lock per owner + label: a tile's runs queue rather than pile up. */
private val offMainLocks = HashMap<Pair<Any?, String>, kotlinx.coroutines.sync.Mutex>()

/** ⚠ The last results across opens, by owner + label + keys. Small: thumbnails, not photos ([KeptPictures]). */
private val offMainCache = KeptPictures<List<Any?>>(24, OFF_MAIN_CACHE_BYTES, ::keptBytes)

/** ⚠ Audit A09-2: what [rememberOffMain]'s cache may hold in all. A 2048 px mask source is 16 MiB; two fit. */
private const val OFF_MAIN_CACHE_BYTES = 32L * 1024 * 1024

/** The pixels a kept result pins: a picture, or a pair or list holding some. */
private fun keptBytes(v: Any?): Long = when (v) {
    is android.graphics.Bitmap -> if (v.isRecycled) 0L else v.allocationByteCount.toLong()
    is ImageBitmap -> runCatching { keptBytes(v.asAndroidBitmap()) }.getOrDefault(4L * v.width * v.height)
    is Pair<*, *> -> keptBytes(v.first) + keptBytes(v.second)
    is Triple<*, *, *> -> keptBytes(v.first) + keptBytes(v.second) + keptBytes(v.third)
    is Collection<*> -> v.sumOf { keptBytes(it) }
    else -> 0L
}

/** ⭐ Audit A09-2: lets the kept tiles go with the picture models ([com.abrah.nightmare.PictureModels.releaseAll]). */
internal fun releaseKeptTiles() = offMainCache.clear()

/**
 * ⚠⚠ Audit A09-2: the size a thumbnail tile is drawn at: the region's own shape ([regionW] x [regionH] source pixels),
 * its long edge at most [maxEdge], never enlarged.
 */
internal fun thumbSize(regionW: Float, regionH: Float, maxEdge: Int = THUMB_MAX_EDGE): Pair<Int, Int> {
    val w = regionW.coerceAtLeast(1f)
    val h = regionH.coerceAtLeast(1f)
    val scale = (maxEdge / maxOf(w, h)).coerceAtMost(1f)
    return Math.round(w * scale).coerceAtLeast(1) to Math.round(h * scale).coerceAtLeast(1)
}

/**
 * ⚠⚠ Audit A09-2: a least-recently-used cache bounded by BYTES as well as entries. It was 24 entries of any size,
 * process-wide and never cleared: 24 full-size reference photos is 1.1 GiB of native memory. ⚠ The newest entry
 * always stays, whatever its size: it is on screen.
 */
internal class KeptPictures<K>(private val maxEntries: Int, private val maxBytes: Long, private val sizeOf: (Any?) -> Long) {
    private val map = LinkedHashMap<K, Any>(32, 0.75f, true)

    @Synchronized operator fun get(key: K): Any? = map[key]

    @Synchronized fun put(key: K, value: Any) {
        map[key] = value
        val eldestFirst = map.entries.iterator()
        var bytes = map.values.sumOf(sizeOf)
        while (map.size > 1 && (map.size > maxEntries || bytes > maxBytes) && eldestFirst.hasNext()) {
            val e = eldestFirst.next()
            if (e.key == key) continue
            bytes -= sizeOf(e.value)
            eldestFirst.remove()
        }
    }

    @Synchronized fun clear() = map.clear()

    @get:Synchronized val size: Int get() = map.size
}
@Composable
internal fun Widget.localizedHint(): String? =
    hintRes?.let { stringResource(it, *hintArgs.toTypedArray()) } ?: hint

/** ⭐ [Widget.noteRes], the line that stays visible. */
@Composable
internal fun Widget.localizedNote(): String? = noteRes?.let { stringResource(it) }

@Composable
internal fun String.localizedKnobLabel(): String = knobLabel(LocalContext.current)

@Composable
private fun String.localizedKnobWord(): String = knobWord(LocalContext.current)

/**
 * ⭐ Where the inspector's pages live: the pull-down sheet over the graph, or — [inline] set —
 * the Nodes view's page, on a Surface (content colour) that keeps clear of the keyboard.
 */
@Composable
internal fun InspectorFrame(
    inline: Modifier?,
    onDismiss: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    if (inline == null) {
        com.abrah.nightmare.ui.PullDownSheet(onDismiss = onDismiss, content = content)
    } else {
        // ⭐ On its own card ([com.abrah.nightmare.ui.PanelCard]); the pages pad by PANEL_PAD.
        com.abrah.nightmare.ui.PanelCard(inline.padding(horizontal = com.abrah.nightmare.ui.SCREEN_GUTTER)) {
            Column(Modifier.fillMaxSize().padding(top = 8.dp), content = content) // ⚠ the keyboard: `belowChrome`
        }
    }
}

/** ⭐ The Image node an inpaint node's Draw tab paints on: its id, picture and drawing layer. */
internal data class DrawSource(val nodeId: String, val uri: String, val drawing: String)

/**
 * ⭐⭐ An inpaint node's **Draw** tab (the user's call, 2026-10-23: the mask and the drawing in one window). It
 * paints the Image node feeding it, through that node's own [DrawControls], so the doodle reaches the render the
 * one way it already does (`LoadImageNode.withDrawing`); painted inside the mask, the repaint follows its colours
 * and shapes (A1111's inpaint sketch).
 */
@Composable
internal fun drawTile(src: DrawSource, onSave: (String, android.graphics.Bitmap?) -> Unit): EditorTile {
    val context = LocalContext.current
    // ⚠ Off the main thread, at thumbnail size, as every tile is.
    val thumb by androidx.compose.runtime.produceState<ImageBitmap?>(null, src.uri, src.drawing) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val bytes = if (src.uri.startsWith("content://")) {
                    context.contentResolver.openInputStream(android.net.Uri.parse(src.uri))?.use { it.readBytes() }
                } else java.io.File(src.uri).readBytes()
                bytes?.let { com.abrah.nightmare.ImageStore().decode(it, 768) }
                    ?.let { com.abrah.nightmare.LoadImageNode.withDrawing(it, src.drawing) }?.asImageBitmap()
            }.getOrNull()
        }
    }
    // ⭐⭐ The tab IS the draw window, as the Mask tab is the mask editor (the user, 2026-10-23): no thumbnail and
    // Draw button opening a second sheet. ⚠ Keyed on the picture so a new one reloads it.
    return EditorTile(stringResource(R.string.draw_title), thumb, panel = {
        androidx.compose.runtime.key(src.uri) {
            DrawPanel(src.uri, src.drawing, { onSave(src.nodeId, it) }, note = stringResource(R.string.draw_note_inpaint), scroll = false)
        }
    })
}

/**
 * ⭐⭐ Draw on the image node's picture (`DrawWindow.kt`): **Draw** with a picture, **Blank page**
 * without one (a white page, then the window), and **Clear drawing** once there is one.
 */
@Composable
internal fun DrawControls(
    nodeId: String,
    uri: String,
    drawing: String,
    onSaveDrawing: (android.graphics.Bitmap?) -> Unit,
    /** ⭐ Blank page was tapped in the empty frame ([ImagePicker]); open the sheet once it lands. */
    afterBlank: Boolean,
    onBlankHandled: () -> Unit,
    /** ⭐ Bumped by a Draw tile elsewhere ([ImageActions]) to open the sheet. */
    openRequest: Int = 0,
    /** ⚠ False when the Draw tile lives in the picture's row: only the sheet is drawn here. */
    buttons: Boolean = true,
) {
    var open by remember(nodeId) { mutableStateOf(false) }
    LaunchedEffect(uri, afterBlank) { if (afterBlank && uri.isNotBlank()) { onBlankHandled(); open = true } }
    LaunchedEffect(openRequest) { if (openRequest > 0 && uri.isNotBlank()) open = true }
    if (uri.isBlank() && drawing.isBlank()) return
    if (buttons) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (uri.isNotBlank()) {
            com.abrah.nightmare.ui.LabeledAction(com.abrah.nightmare.ui.EaselIcon, stringResource(R.string.draw_on_picture), { open = true })
        }
        if (drawing.isNotBlank()) {
            com.abrah.nightmare.ui.LabeledAction(Icons.Filled.Delete, stringResource(R.string.draw_clear_drawing), { onSaveDrawing(null) })
        }
    }
    if (open) com.abrah.nightmare.ui.PullDownSheet(onDismiss = { open = false }) {
        DrawPanel(uri, drawing, onSaveDrawing, title = stringResource(R.string.draw_title), note = stringResource(R.string.draw_note))
    }
}

/**
 * ⭐⭐ The draw window with the picture and the layer so far decoded off the main thread: the image node's sheet and
 * the inpaint window's Draw TAB, which draws it in place (the user, 2026-10-23: no button opening a second sheet).
 * ⚠⚠ Loaded ONCE per picture: the window autosaves, each save is a new `drawing` path, and a load keyed on it
 * reopened the window mid-drawing (strokes, undo and zoom gone). It reads the drawing current at opening.
 */
@Composable
private fun DrawPanel(
    uri: String,
    drawing: String,
    onSave: (android.graphics.Bitmap?) -> Unit,
    title: String? = null,
    note: String? = null,
    /** ⚠⚠ False inside the inpaint window, whose page already scrolls: a scroll inside it crashed on Draw. */
    scroll: Boolean = true,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val drawingAtOpen = remember(uri) { drawing }
    // ⚠ A decode that FAILS must end the spinner too: it used to stay null, and the sheet spun for ever.
    var unreadable by remember(uri) { mutableStateOf(false) }
    val loaded by androidx.compose.runtime.produceState<Pair<ImageBitmap, android.graphics.Bitmap?>?>(null, uri) {
        val drawing = drawingAtOpen
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val bytes = if (uri.startsWith("content://")) {
                    context.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use { it.readBytes() }
                } else java.io.File(uri).readBytes()
                val photo = bytes?.let { com.abrah.nightmare.ImageStore().decode(it, DrawLayer.MAX_EDGE) }
                val layer = drawing.takeIf { it.isNotBlank() }?.let { android.graphics.BitmapFactory.decodeFile(it) }
                photo?.let { it.asImageBitmap() to layer }
            }.getOrNull()
        }
        unreadable = value == null
    }
    val l = loaded
    if (l == null) {
        Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
            if (unreadable) Text(stringResource(R.string.objects_this_unreadable), color = MaterialTheme.colorScheme.error)
            else com.abrah.nightmare.ui.StudioCircularProgress()
        }
    } else {
        DrawPanelBody(l.first, l.second, onSave, title, note, scroll)
    }
}

/** ⭐ [DrawPanel] once the picture is loaded: the window and its note. */
@Composable
internal fun DrawPanelBody(
    photo: ImageBitmap,
    layer: android.graphics.Bitmap?,
    onSave: (android.graphics.Bitmap?) -> Unit,
    title: String?,
    note: String?,
    scroll: Boolean,
) {
    // ⚠ Scrolls on a short phone; the canvas consumes its own drag, so drawing never scrolls.
    Column(if (scroll) Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier) {
        com.abrah.nightmare.ui.NameWithInfo(
            title ?: stringResource(R.string.draw_title), note, Modifier.padding(horizontal = 16.dp),
            style = if (title != null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
        )
        DrawWindow(photo = photo, existing = layer, onSave = onSave)
    }
}

/**
 * ⭐ [com.abrah.nightmare.ModelFeatures.missing] in the phone's language — the dimmed
 * LoRA / ControlNet / IP-Adapter control's reason.
 */
@Composable
internal fun missingText(spec: com.abrah.nightmare.ModelSpec?, feature: String): String? =
    com.abrah.nightmare.ModelFeatures.missing(spec, feature)?.let { (res, name) ->
        androidx.compose.ui.res.stringResource(res, name)
    }

/** ⭐ A schedule suffix's name in the phone's language ([ModelCatalog.DIT_SCHEDULES]). */
@Composable
internal fun scheduleLabel(sfx: String): String = stringResource(
    when (sfx) {
        "_karras" -> R.string.schedule_karras
        "_exponential" -> R.string.schedule_exponential
        "_sgm_uniform" -> R.string.schedule_sgm_uniform
        "_bong_tangent" -> R.string.schedule_bong_tangent
        "_simple" -> R.string.schedule_simple
        "_beta" -> R.string.schedule_beta
        "_linear_quadratic" -> R.string.schedule_linear_quadratic
        "_beta57" -> R.string.schedule_beta57
        "_radiance_shift" -> R.string.schedule_radiance_shift
        else -> R.string.schedule_normal
    },
)

/**
 * ⭐⭐ `<lora:` autocomplete (GitHub #19, the user's pick 2026-10-14: chips in the tag row): the
 * installed LoRAs matching what is typed after `<lora:`, the ones the flow's samplers already use
 * first, then the ones made for their model ([com.abrah.nightmare.PromptLoras.rank]). A tap writes
 * `<lora:name:1.0>` with `1.0` selected. ⚠ The folder is listed off the main thread, once per open tag.
 */
@Composable
internal fun LoraSuggestions(
    open: com.abrah.nightmare.PromptLoras.Open,
    hint: com.abrah.nightmare.PromptLoras.Hint?,
    onPick: (String) -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val files by androidx.compose.runtime.produceState(emptyList<Pair<String, com.abrah.nightmare.LoraLibrary.Base>>(), open.start) {
        this.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                com.abrah.nightmare.LoraLibrary.list(
                    com.abrah.nightmare.BackendProcess.lorasDir(ctx), com.abrah.nightmare.LoraLibrary.baseOverrides(ctx),
                ).map { it.name to it.base }
            }.getOrDefault(emptyList())
        }
    }
    val found = com.abrah.nightmare.PromptLoras.rank(files, open.partial, hint)
    if (found.isEmpty()) return
    // ⚠ A scrolling Row, not a LazyRow: the supporting slot asks for intrinsic height ([TagSuggestions]).
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
            .horizontalScroll(androidx.compose.foundation.rememberScrollState())
            .padding(vertical = 2.dp),
    ) {
        for (f in found) {
            com.abrah.nightmare.ui.StudioSuggestionChip(
                onClick = { onPick(f) },
                label = { Text(f.substringBeforeLast('.'), style = MaterialTheme.typography.labelMedium, maxLines = 1) },
            )
        }
    }
}

/**
 * ⭐ Tag autocomplete under a prompt box (Local Dream's, the user's ask 2026-10-10): the
 * dictionary's matches for the word being typed, most-used first, as a scrolling row of chips —
 * a tap replaces the word ([com.abrah.nightmare.TagDictionary.complete]). Nothing is drawn when
 * it is switched off, no dictionary is installed, or nothing matches.
 * ⚠ The search runs off the main thread: 140k entries per keystroke is not a frame's work.
 */
@Composable
internal fun TagSuggestions(value: TextFieldValue, onPick: (IntRange, String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    if (!remember { com.abrah.nightmare.TagDictionary.active(ctx) }) return
    val range = com.abrah.nightmare.TagDictionary.wordAt(value.text, value.selection.start)
    val word = range?.let { value.text.substring(it) }.orEmpty()
    val found by androidx.compose.runtime.produceState(emptyList<com.abrah.nightmare.TagDictionary.Suggestion>(), word) {
        this.value = if (word.isBlank()) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            com.abrah.nightmare.TagDictionary.ensureLoaded(ctx)
            com.abrah.nightmare.TagDictionary.suggest(word)
        }
    }
    if (range == null || found.isEmpty()) return
    // ⚠ A scrolling Row, NOT a LazyRow: Material3's text field asks its supporting slot for its
    // intrinsic height, which a lazy list (SubcomposeLayout) throws on — the app died on the first
    // suggestion (TagSuggestionsTest). At most [TagDictionary.suggest]'s 12 chips, so nothing to virtualise.
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
            .horizontalScroll(androidx.compose.foundation.rememberScrollState())
            .padding(vertical = 2.dp),
    ) {
        for (s in found) {
            com.abrah.nightmare.ui.StudioSuggestionChip(
                onClick = { onPick(range, s.tag) },
                label = {
                    Text(
                        s.tag.replace('_', ' ') + (s.translation?.let { " · $it" } ?: "") +
                            (s.alias?.let { "  ← $it" } ?: ""),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                },
            )
        }
    }
}

/**
 * ⭐ The fill a node's bars RENDER with, for every view of it (the Mask tab's framed source, both editor
 * tiles). ⚠⚠ The raw `pad` param is null on a node nobody touched, which drew BLACK bars while the inpaint
 * default and the run use blur ([com.abrah.nightmare.SdSampler.padFill], defaults applied).
 */
internal fun effectivePad(node: com.abrah.nightmare.Node, type: NodeType?): String =
    com.abrah.nightmare.SdSampler.padFill(node.type, com.abrah.nightmare.applyDefaults(type?.widgets.orEmpty(), node))

/**
 * ⭐ How the inspector reads a bool param: as the run does (`equals("true", ignoreCase = true)` in `Fused.kt`).
 * ⚠ A case-sensitive `== "true"` in two places hid a "True" switch's sliders that [BoolKnobRow] drew as on.
 */
internal fun isOn(v: String?): Boolean = v.equals("true", ignoreCase = true)
