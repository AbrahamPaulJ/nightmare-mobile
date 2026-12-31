package com.abrah.nightmare.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.R
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.foundation.layout.absolutePadding
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * ⭐⭐⭐ **THE sheet over the canvas** — the node sheet, the inpaint crop/mask
 * window, Models / Flows / Results and Settings. One function, so the four
 * cannot disagree about how they close (`docs/UI.md` §8).
 *
 * ⭐⭐ **Three ways to close, and only three** (the user's call, 2026-10-05):
 *  1. **pull down the TOP BAR** — the rounded strip with the handle;
 *  2. **the ✕** at the right of that bar;
 *  3. **a tap on the GAP above the sheet**, where the canvas shows through
 *     (and the system back gesture, as every screen over the canvas must).
 *
 * ⚠⚠⚠ **The BODY never moves the sheet.** It replaced a Material
 * `ModalBottomSheet` that the whole surface dragged: a horizontal swipe
 * (the node pager, Models' sub-tabs, a slider) and a vertical scroll competed
 * with the sheet's own pull, and a slightly diagonal swipe closed it — reported
 * 2026-09-21 and again 2026-10-05 (*"the sideway and vertical scrolls competing
 * is not ideal"*). A longer pull threshold only made the race rarer; a sheet
 * whose body cannot drag it removes it. `docs/LEGACY.md` §9.
 */
/**
 * ⭐⭐ Scrolling inside stays inside: what a list cannot use — its overscroll at
 * the top, a fling past its end — is consumed here. ⚠ Kept since the sheet
 * stopped listening to its body (it is a no-op for the sheet now): a list
 * nested in another scrolling parent still must not hand its overscroll on.
 */
fun Modifier.keepScrollInside(): Modifier = nestedScroll(ConsumeRemaining)

private object ConsumeRemaining : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset = available
    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = available
}

/**
 * ⭐ A text box's quick swipe ends in the box (the user, 2026-12-30): once the finger is up, what the box cannot use moves nothing around it.
 * ⚠ A finger still down past the box's end does move the page, unlike [keepScrollInside]: that is how a page under a tall prompt is scrolled.
 */
internal fun Modifier.flingStaysInside(): Modifier = nestedScroll(ConsumeFling)

private object ConsumeFling : NestedScrollConnection {
    // ⚠ The fling's own steps come here first, as [NestedScrollSource.SideEffect]: without this line the page creeps on through them.
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (source == NestedScrollSource.UserInput) Offset.Zero else available
    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = available
}

/**
 * ⭐ Where the main bar's ☰ is on SCREEN, so a sheet (its own window) can put a live one over it.
 * ⚠ Screen coordinates: the sheet's window and the activity's need not share an origin.
 */
object ShellAnchors {
    /** ⭐ What stands under the main bar's ☰ ([MenuGlyph]). */
    var build by mutableStateOf<AppBuild?>(null)

    var menu by mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)

    /** How far ☰ stands from the middle of [menu]: its touch cell reaches the screen's edge. */
    var menuShift by mutableStateOf(0.dp)
}

/** ⭐ The bars of the sheet's window, for what is drawn over the sheet (`ShellDrawer`): null in the activity, where Compose's own insets work. */
internal val LocalSheetBars = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.foundation.layout.PaddingValues?> { null }

/**
 * ⭐ What a list in a sheet with `listToBar` adds to its content padding: the list runs down to the navigation bar, and its last row still
 * scrolls clear of it. 0 everywhere else, so a list may always read it.
 */
internal val LocalSheetTail = androidx.compose.runtime.staticCompositionLocalOf { 0.dp }

/** ⚠ The gap above the sheet, under the status bar: tall enough to aim a thumb at. */
private val GAP = 56.dp

/**
 * ⚠ The top bar — the ONLY part that drags. 64dp since 1.6.081: the user asked
 * for a bigger target than 44 (2026-10-05).
 */
private val BAR = 64.dp

/** ⚠ Space between the bar and the content (asked for with the bigger bar). */
private val BAR_GAP = 12.dp

/** ⚠ The bar sideways: ~360dp of window is too little to spend 64 of it on a handle (GitHub #95). */
private val BAR_SIDEWAYS = 36.dp

@Composable
fun PullDownSheet(
    onDismiss: () -> Unit,
    /**
     * ⭐ Drawn over the sheet, full window — the sidebar (`ShellDrawer`) opened by a sheet's ☰.
     * ⚠ The sheet is its own window, so nothing the activity draws can cover it.
     */
    overlay: @Composable () -> Unit = {},
    /**
     * ⭐ The sidebar from the main bar's OWN ☰, live in the gap above the sheet (the user's mock,
     * 2026-10-10: one ☰, not one per sheet). Drawn where [ShellAnchors.menu] says the main bar
     * put it, so it sits exactly over the dimmed one. Null draws none.
     */
    onMenu: (() -> Unit)? = null,
    /**
     * ⭐ The body ends in a list that pads its own end by [LocalSheetTail] (the user's phone, 2026-12-28: a clear band the bar's height
     * stood empty over it in every sheet). False: a body with buttons at its foot keeps that band free under them.
     */
    listToBar: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // ⚠⚠ The canvas's text focus goes as the sheet opens, as for the sidebar (`ShellDrawer`): a
    // focused prompt's caret handle is its own popup window and would sit over the sheet. Read HERE,
    // before the sheet's window, so it is the canvas's focus manager.
    val canvasFocus = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.compose.runtime.LaunchedEffect(Unit) { canvasFocus.clearFocus(force = true) }
    // ⭐ Slides up from below on open, down on close; the drag writes it too.
    val offset = remember { Animatable(with(density) { 2000.dp.toPx() }) }
    var sheetH by remember { mutableStateOf(0f) }
    var closing by remember { mutableStateOf(false) }
    fun close() {
        if (closing) return
        closing = true
        scope.launch {
            offset.animateTo(sheetH.coerceAtLeast(1f), tween(180))
            onDismiss()
        }
    }
    Dialog(
        onDismissRequest = ::close,
        // ⚠⚠⚠ EDGE TO EDGE, padded by the measured bottom inset (1.6.083).
        // 1.6.082 fitted the window above the bars (`dumpsys`: h=2109 of 2340)
        // — but targetSdk 35 IGNORES `navigationBarColor`, so a black band sat
        // under the sheet and the list ran flush into it (phone, 2026-10-06,
        // 3-button nav). Now the sheet's colour runs under the nav bar and its
        // CONTENT is padded by [bottomInset]. `NmSheet` logs the numbers.
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // ⚠ The window's own dim off: the scrim below is drawn here so it can
        // fade with the slide, and a tap on it is OUR close (with the animation).
        // ⚠ …and the window the full screen, which a Compose dialog is not.
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val navColor = MaterialTheme.colorScheme.surfaceContainerLow
        SideEffect {
            window?.setDimAmount(0f)
            // ⚠⚠⚠ Set HERE, on the window: `DialogProperties(decorFitsSystemWindows
            // = false)` alone left it fitted (`dumpsys`: fitTypes=10f, h=2109 —
            // phone, 1.6.084), so the band under the sheet stayed black.
            window?.let {
                androidx.core.view.WindowCompat.setDecorFitsSystemWindows(it, false)
                // ⚠ ALWAYS: a dialog's window otherwise starts beside the camera hole when sideways, keeps the screen's
                // width, and runs off the far edge with the ✕ and the last icons (S25, 1.6.284). The sheet pads by the inset.
                it.attributes = it.attributes.apply {
                    fitInsetsTypes = 0
                    layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
            }
            window?.setLayout(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
            @Suppress("DEPRECATION")
            window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            // ⚠ Pre-35 only — the sheet itself is drawn under the bar now.
            @Suppress("DEPRECATION")
            window?.navigationBarColor = navColor.toArgb()
            window?.isNavigationBarContrastEnforced = false
        }
        // ⭐ Sideways (GitHub #95) the sheet gives the picture its room: a slim bar, and a gap of the status bar alone.
        val sideways = shortWindow()
        androidx.compose.runtime.LaunchedEffect(window, sideways) {
            window?.let { applySidewaysBars(it, it.decorView, sideways) }
        }
        val insets = sheetInsets(window, sideways)
        val bottomPad = insets.bottom
        LaunchedEffect(Unit) { offset.animateTo(0f, tween(220)) }
        val shown = if (sheetH > 0f) (1f - offset.value / sheetH).coerceIn(0f, 1f) else 0f
        Box(Modifier.fillMaxSize()) {
            // ③ the gap and everything around the sheet: a tap closes.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.40f * shown))
                    .pointerInput(Unit) { detectTapGestures { close() } },
            )
            // ⭐ The main bar's ☰, undimmed and live, over its dimmed self ([ShellAnchors]).
            val menuAt = ShellAnchors.menu
            if (onMenu != null && menuAt != null) {
                var origin by remember { mutableStateOf<Offset?>(null) }
                Box(
                    Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionOnScreen() },
                ) {
                    origin?.let { o ->
                        HintIconButton(
                            onClick = onMenu,
                            hint = stringResource(R.string.shell_menu),
                            shape = MENU_SHAPE,
                            modifier = Modifier
                                .offset { IntOffset((menuAt.left - o.x).roundToInt(), (menuAt.top - o.y).roundToInt()) }
                                .size(with(density) { menuAt.width.toDp() }, with(density) { menuAt.height.toDp() }),
                        ) {
                            MenuGlyph(ShellAnchors.build, ShellAnchors.menuShift)
                        }
                    }
                }
            }
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(top = if (sideways) insets.top + 4.dp else GAP)
                    .fillMaxWidth()
                    .onSizeChanged { sheetH = it.height.toFloat() }
                    .offset { IntOffset(0, offset.value.roundToInt()) }
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    // ⚠ Swallows taps so a tap on the BODY never reaches the scrim.
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                // ①② The top bar: the handle drags, the ✕ closes.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(if (sideways) BAR_SIDEWAYS else BAR)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .absolutePadding(left = insets.left, right = insets.right)
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = rememberDraggableState { d ->
                                scope.launch { offset.snapTo((offset.value + d).coerceAtLeast(0f)) }
                            },
                            onDragStopped = { v ->
                                // ⚠ A third of the sheet, or a real flick, closes it.
                                if (offset.value > sheetH / 3f || v > 1800f) close()
                                else offset.animateTo(0f, tween(160))
                            },
                        ),
                ) {
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .width(56.dp)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)),
                    )
                    HintIconButton(
                        onClick = ::close,
                        hint = stringResource(R.string.cd_close),
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 4.dp).size(40.dp),
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (!sideways) androidx.compose.foundation.layout.Spacer(Modifier.height(BAR_GAP))
                // ⚠ CONSUMED as well as padded: the bodies' own `navigationBarsPadding()`
                // (Library, node sheet, Settings) then read zero instead of doubling it.
                // ⭐ What failed while the sheet is open, above its body: the Run bar's own place for it is under the sheet.
                FailureNotice(Modifier.absolutePadding(left = insets.left, right = insets.right).padding(start = Space.l, end = Space.l, top = if (sideways) Space.s else 0.dp, bottom = Space.s))
                val padded = androidx.compose.foundation.layout.PaddingValues(bottom = if (listToBar) bottomPad else bottomPad + insets.band)
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .padding(padded)
                        .absolutePadding(left = insets.left, right = insets.right)
                        .consumeWindowInsets(padded),
                ) { androidx.compose.runtime.CompositionLocalProvider(LocalSheetTail provides if (listToBar) insets.band + Space.l else 0.dp) { content() } }
            }
            // ⚠ Drawn over the whole window, so it pads by the bars itself, and here only the sheet knows them.
            androidx.compose.runtime.CompositionLocalProvider(
                LocalSheetBars provides androidx.compose.foundation.layout.PaddingValues(top = insets.top, bottom = bottomPad + insets.band),
            ) { overlay() }
        }
    }
}

private data class SheetInsets(
    /** The nav bar, or the keyboard when it is up. */
    val bottom: androidx.compose.ui.unit.Dp,
    /** ⭐ The clear room over the bar: under the content, or inside its list ([LocalSheetTail]). */
    val band: androidx.compose.ui.unit.Dp,
    val top: androidx.compose.ui.unit.Dp,
    val left: androidx.compose.ui.unit.Dp,
    val right: androidx.compose.ui.unit.Dp,
)

/**
 * ⭐ The sheet's insets: at the bottom the nav bar, or the keyboard when it is up.
 *
 * ⚠⚠⚠ From a LISTENER on the dialog's decor view — measured on the phone
 * (1.6.083, `NmSheet`): inside this dialog Compose's `WindowInsets` stay 0
 * for its whole life (as 1.6.080 found), and `view.rootWindowInsets` read at
 * composition is null before the window attaches. The listener records the
 * insets and CONSUMES them, so no layout under the decor pads a second time.
 */
@Composable
private fun sheetInsets(window: android.view.Window?, sideways: Boolean): SheetInsets {
    val density = LocalDensity.current
    var px by remember { mutableStateOf(0) }
    var bandPx by remember { mutableStateOf(0) }
    var topPx by remember { mutableStateOf(0) }
    var leftPx by remember { mutableStateOf(0) }
    var rightPx by remember { mutableStateOf(0) }
    androidx.compose.runtime.DisposableEffect(window, sideways) {
        val decor = window?.decorView
        if (decor != null) {
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(decor) { v, insets ->
                // ⭐ [bottomSafePx]: the gesture zone and a floor too — an OEM gesture mode can
                // report the nav bar as 0 (an iQOO 12 cut a button in half, 2026-10-10).
                val nav = bottomSafePx(
                    insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom,
                    insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.mandatorySystemGestures()).bottom,
                    with(density) { MIN_BOTTOM.roundToPx() },
                )
                val ime = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom
                // ⭐⭐ The user's words, 2026-10-06: *"leave some space alone at
                // the bottom the size of a nav bar"* — the list ending flush at
                // the bar read as the bar covering it. So: the bar, PLUS a clear
                // band the bar's height above it. With the keyboard up, its top.
                // ⚠ Sideways that band is the room the picture needs, and there is no bar for it to stand clear of.
                val want = maxOf(ime, nav)
                val band = if (ime > nav || sideways) 0 else nav
                // ⚠ The camera hole, and the buttons while swiped in, sit at a SIDE when sideways: zero upright.
                val sides = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout(),
                )
                topPx = sides.top
                leftPx = sides.left
                rightPx = sides.right
                if (want != px || band != bandPx) {
                    px = want
                    bandPx = band
                    android.util.Log.i("NmSheet", "inset nav=$nav ime=$ime -> $px px and $bandPx clear")
                }
                // ⚠⚠ CONSUMED here: the dialog decor's own layout is
                // `fitsSystemWindows`, and handed these it padded the content
                // 135 px above the nav bar — the black band again (1.6.085).
                // The sheet is the only thing that pads, by [px].
                androidx.core.view.WindowInsetsCompat.CONSUMED
            }
            decor.requestApplyInsets()
        }
        onDispose { decor?.let { androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(it, null) } }
    }
    return with(density) { SheetInsets(px.toDp(), bandPx.toDp(), topPx.toDp(), leftPx.toDp(), rightPx.toDp()) }
}
