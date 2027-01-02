package com.abrah.nightmare.canvas

import com.abrah.nightmare.Graph
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.unwiredCopy

/** Which of a picked wire's controls a tap landed on. */
private enum class WireButton { DELETE, CONFIRM, CANCEL }

/**
 * What a touch is currently doing.
 *
 * ⚠⚠ A state machine, in a file with no Compose types, because the *decisions*
 * are where a canvas goes wrong — "did this press start a wire or a pan?" — and
 * they cannot be tested through a pointer. The Compose layer feeds it positions
 * and does nothing else.
 */
sealed interface Gesture {
    data object Idle : Gesture

    /**
     * Moving the viewport. Also what a press on empty space becomes.
     *
     * @param moved whether the view has actually changed -- a drag, or a second
     *   finger arriving. ⚠⚠ This is what separates a TAP on the background from
     *   a PINCH that merely started there, and only the tap clears the
     *   selection. Without it, putting two fingers down to zoom while
     *   multi-selecting cancelled the selection on the way in: the first finger
     *   landed on empty space, and that alone used to mean "deselect
     *   everything". Reported from the phone, 2026-09-09.
     */
    data class Panning(val moved: Boolean = false, val onWire: Boolean = false) : Gesture

    /**
     * @param grab where inside the node the finger went down, so the node does
     *   not jump to centre itself under the touch.
     * @param moved whether the finger has actually travelled. ⚠ This is what
     *   separates a TAP from a DRAG: a tap opens the node's inspector, a drag
     *   must not. Without it, every attempt to move a node would also open a
     *   sheet over the graph the user was rearranging.
     */
    data class DraggingNode(
        val id: String, val grab: Pt, val moved: Boolean = false,
        /** ⚠ Held past the long-press time on a node already chosen: lifting it is no tap, which would drop the node. */
        val held: Boolean = false,
        /** ⭐ What the first move changed, for a drag that ends where it began ([TakenUp]). */
        val from: TakenUp? = null,
    ) : Gesture

    /** @param error non-null once the wire is over somewhere it cannot land. */
    data class DraggingWire(val from: PortRef, val to: Pt, val error: String? = null) : Gesture

    /**
     * A node held long enough to start a multi-selection.
     *
     * ⚠ Its own state so the RELEASE knows not to treat the lift as a tap. A
     * long press that also opened the inspector would put a sheet over the
     * selection it had just made.
     */
    data class LongPressed(val id: String) : Gesture

    /**
     * Resizing a node from its bottom-right corner.
     *
     * ⚠ Its own gesture rather than a mode on [DraggingNode]: the two do
     * opposite things with the same finger, and a boolean would make every
     * `drag` branch ask which it was.
     */
    data class ResizingNode(
        val id: String,
        val startWidth: Float,
        val from: Pt,
        /**
         * ⭐ The node's prose line budget when the drag began, so a VERTICAL
         * drag on the same corner grows the prompt boxes.
         *
         * ⚠ Lines rather than pixels, and from the START value like
         * [startWidth] — accumulating per-event deltas drifts, and a node that
         * ends a size different from where the finger is looks broken.
         */
        val startProseLines: Int = Sizes.PROSE_DEFAULT_LINES,
    ) : Gesture
}

/** ⭐ How it was before a drag: where the cards it moves were put (null: nowhere yet), which were [held], and where the grabbed one was [seen]. */
data class TakenUp(val put: Map<String, Pt?>, val held: Map<String, HeldCard>, val seen: Pt)

/** The whole interactive state of the canvas, and the rules for changing it. */
data class CanvasState(
    val workflow: Workflow,
    val viewport: Viewport = Viewport(),
    val gesture: Gesture = Gesture.Idle,
    /** ⭐ The cards dragged at this text size, which stay under the finger that let them go ([HeldCard]). ⚠ Never saved: it is how they are drawn. */
    val held: Map<String, HeldCard> = emptyMap(),
    /**
     * The selected nodes.
     *
     * ⭐ A SET, because a long press starts a multi-selection and delete then
     * applies to all of it.
     *
     * ⚠⚠ **Selection means multi-select, and NOTHING else puts a node in here.**
     * A plain press used to select the node it landed on, which meant an
     * ordinary tap both opened the inspector AND turned the run bar into the
     * contextual delete row -- the app announcing a mode the user had not asked
     * for, on every single tap. Reported from the phone 2026-09-09. ⇒ The
     * invariant is now `selection.isNotEmpty()` ⇒ [multiSelect], and the only
     * ways in are [longPress], [selectAll] and a toggle-tap inside the mode.
     */
    val selection: Set<String> = emptySet(),
    /** The last refusal, for the UI to show. Cleared by the next successful action. */
    val message: String? = null,
    /** The node whose inspector is open, or null. */
    val editing: String? = null,
    /**
     * ⭐⭐ An EMPTY image node that was tapped: the canvas opens the file picker
     * straight away instead of its sheet — the user's call, 2026-09-26. The
     * sheet had nothing to show but a + to press. The canvas clears this as it
     * launches the picker ([consumePickRequest]).
     */
    val pickImageFor: String? = null,
    /** Whether the add-a-node palette is open. */
    val showPalette: Boolean = false,
    /**
     * Node id -> (image id, aspect ratio) for the picture a node is showing.
     *
     * ⚠⚠ It lives HERE, beside the user's own edits, rather than only in the
     * drawing layer, because a preview changes a node's HEIGHT. Hit-testing and
     * drawing must agree on where a node ends: if only the canvas knew about
     * previews, every port and the resize corner of a node with a picture would
     * be tested at the wrong place, and taps would land on nothing.
     */
    val previews: Map<String, Pair<String, Float>> = emptyMap(),
    /**
     * ⭐ Image id -> the seed that made it, for a picture opened from Results: no Run here has said it, and with a flow on
     * "random" its own page called the seed random. The seed row and its lock read it ([seedLock]); the flow stays as it is.
     */
    val openedSeeds: Map<String, String> = emptyMap(),
    /**
     * ⭐ Swap sampler id -> (image id, aspect) of what its ControlNet SEES
     * ([com.abrah.nightmare.SdSampler.controlHintFor]) — drawn on the node
     * beside its picture. Filled by the view model, off the main thread.
     */
    val controlHints: Map<String, Pair<String, Float>> = emptyMap(),
    /**
     * ⭐ Node id -> (image id, aspect ratio) for what a before/after node
     * RECEIVED — [NodeBox.beforePreview], drawn above [NodeBox.preview].
     * `image.upscale` only, for now.
     *
     * ⚠⚠ Same reason [previews] lives here and not only in the drawing layer:
     * it changes a node's HEIGHT, so hit-testing (`boxes`) and drawing must
     * agree on it or a resize corner and a tap land somewhere the node is not.
     * Kept as its OWN map rather than folded into [previews], because the two
     * answer different questions for the same node — what it MADE stays
     * governed by [com.abrah.nightmare.NodeType.showsResult] (a renderer never
     * shows its own render there), and this is a second, narrower exception on
     * top of that rule, not a replacement for it.
     */
    val beforePreviews: Map<String, Pair<String, Float>> = emptyMap(),
    /**
     * ⭐⭐⭐ **Node id -> the Received picture the user BINNED**, so it stays
     * binned.
     *
     * ⚠⚠⚠ The two bins on an auto-upscaling output do different things:
     * the one on Made drops the enlargement and leaves the original as the
     * node's picture; the one on Received drops the original and leaves the
     * enlargement. Without this map the second is impossible — the Received
     * half is DERIVED from the upstream render on every preview pass, so it
     * came straight back, which is what *"why do both the delete icons do the
     * same fucking thing"* was about (2026-09-22).
     *
     * ⚠⚠ It remembers the IMAGE ID, not just the node. A new Run makes a new
     * picture with a new id, so the Received half returns on its own and
     * nothing has to remember to clear this — which is the kind of bookkeeping
     * that gets forgotten on one of the four run paths.
     */
    val beforeHidden: Map<String, String> = emptyMap(),
    /**
     * ⭐ Sampler id -> the second character's picture, put aside by One ([removeReference]) and given back by Two
     * ([addReference]). ⚠ Without it a look at One and back emptied `image_2`, whose picture had just been rendered.
     */
    val setAside: Map<String, String> = emptyMap(),
    /**
     * ⭐⭐ Node id -> the image id it RENDERED on the last Run — including the
     * nodes that do not SHOW their result ([com.abrah.nightmare.NodeType.showsResult]).
     *
     * ⚠⚠ Why it is not [previews]: a sampler's preview is its framed INPUT, and
     * a text-to-image sampler has none, so a node wired to a sampler found no
     * picture there or the wrong one — the inpaint editor had nothing to paint
     * on in a generate → inpaint chain (found 2026-09-17). ⇒ [pictureInto].
     */
    val rendered: Map<String, String> = emptyMap(),
    /**
     * ⭐⭐ Node id -> the MP4 a video node produced.
     *
     * ⚠⚠ Separate from [previews] because a clip is not a picture: the canvas
     * draws the POSTER (which is in `previews` like any other image) and this is
     * the only route to the thing the poster is a still OF. Without it a video
     * node is indistinguishable from a node that made one picture — reported
     * from the phone as *"i dont see output as video"*.
     *
     * ⚠ A path, not a handle. The file outlives the run and the process; the
     * `ImageStore` entry beside it does not.
     */
    val videos: Map<String, String> = emptyMap(),
    /**
     * ⭐⭐ The field the inspector should open FOCUSED on, with the keyboard up.
     *
     * ⚠⚠ Set by a tap on a prompt box on the canvas. Typing in place was
     * built and then withdrawn (the user's call, 2026-09-11): a real composable
     * floated over the drawn canvas is the option `docs/ROADMAP.md` weighed and
     * set aside, and even for one field it meant a text cursor, a scrim and the
     * canvas's own gestures competing for the same pixels. Opening the sheet on
     * the right field is the same two taps' worth of intent with none of that.
     *
     * ⚠ Cleared once consumed, or reopening the sheet by any other route would
     * jump the keyboard up again.
     */
    val focusField: String? = null,
    /**
     * ⭐ A request to open a sampler's CROP popup: the node, and a count so the
     * same node asked twice is two requests. Set when a model is picked on the
     * node (asked for 2026-09-17) — the framing was just reset for the new shape,
     * and that is the moment to look at it.
     *
     * ⚠ Cleared with the inspector, or reopening the sheet by any other route
     * would pop the crop open again.
     */
    val cropRequest: Pair<String, Int>? = null,
    /** ⭐ Which tab [cropRequest] opens: 0 Crop, 1 Mask (a paused inpaint asks for Mask). */
    val cropRequestTab: Int = 0,
    /**
     * True while a long press has put the canvas in multi-select.
     *
     * ⚠⚠ An explicit flag rather than `selection.size > 1`. Long-pressing ONE
     * node must already behave differently — the next tap adds to the selection
     * instead of opening an inspector — and inferring the mode from the count
     * would make that first tap open a sheet over the selection the user was
     * building.
     */
    val multiSelect: Boolean = false,
    /**
     * The wire the user tapped, and whether they have asked to delete it.
     *
     * ⭐ The two-step is the whole interaction: a tap on a wire puts a delete
     * mark at its midpoint, and a tap on THAT reveals a tick in the same place
     * with a cancel beside it — so a double tap on the middle of a wire deletes
     * it, and a single tap never can.
     */
    val wire: WireRef? = null,
    val wireConfirming: Boolean = false,
    /** The image id being shown fullscreen, or null. */
    val viewing: String? = null,
    /**
     * ⭐⭐⭐ WHICH node's picture is open — recorded at the tap, never inferred.
     *
     * ⚠⚠ [viewing] is an IMAGE id, and an image id is a CONTENT address: a
     * sampler whose framing is the whole photo at the render size produces
     * pixels identical to the photo, so both nodes' previews are the SAME id.
     * Looking the node back up by that id then picks whichever comes first in
     * the map — and on 2026-09-15 that put the photo node's pick/bin buttons
     * over a sampler's preview, seen in a screenshot.
     *
     * ⇒ The tap knows the node. Recording it is the fix; deriving it is the bug
     * `docs/ARCHITECTURE.md` §5.6 names — *filter by the rule, then pick, never
     * pick then test*.
     */
    val viewingNode: String? = null,
    /**
     * ⭐ Pinch is ignored while this is on; two fingers still pan.
     *
     * ⚠ A canvas is worked at one zoom for long stretches -- framing a crop,
     * wiring a row of ports -- and every one of those gestures puts two fingers
     * on the glass. Without a lock the zoom drifts a few percent on each one and
     * the graph is never twice the same size. ⚠ SAVED with the workflow, along
     * with the viewport: it is how the user had the canvas set up to work on
     * THIS graph, so reopening it should hand that back. [SavedView].
     */
    val zoomLocked: Boolean = false,
    /**
     * ⭐ The canvas cannot be panned while this is on.
     *
     * ⚠ Its own lock, separate from [zoomLocked], because they solve different
     * annoyances: that one keeps the graph the same SIZE while you work at it,
     * this one keeps it in the same PLACE. ⚠ Node drags are untouched — locking
     * the VIEW must not lock the graph.
     */
    val panLocked: Boolean = false,
    /**
     * ⭐ The Advanced view frames the graph the first time it shows this flow ([framedIn]). True on
     * every freshly built state — a flow opened, the app restored — and cleared by the frame.
     */
    val framePending: Boolean = true,
) {

    /** ⭐ Whose picture the fullscreen viewer holds: [viewingNode], or for a viewer opened without one the first node that shows it. */
    val viewedNode: String? get() = viewingNode ?: viewing?.let { id -> previews.entries.firstOrNull { it.value.first == id }?.key }

    private fun boxes(types: Map<String, NodeType>) = layout(workflow, types, previews, beforePreviews, controlHints, held = held)

    /**
     * ⭐⭐ The viewport that shows EVERY node, centred in the visible part of the canvas (between the
     * top bar and the Run bar), never above 1× — the user, 2026-10-11: the Advanced view opened
     * zoomed in, the graph off in a corner. [fitted] fits width only against a 360dp reference
     * with the offset pinned at 0, which assumes nodes near the origin; this measures the real
     * boxes ([layout]) against the real screen.
     *
     * ⚠ [Viewport.offset] is in device PIXELS and [Viewport.scale] in dp-per-unit
     * ([Viewport.forDevice]), so every size here is pixels and [density] converts the boxes.
     * ⚠ A graph too tall even at [CANVAS_FAR_ZOOM] is pinned to the top, the edge people read from.
     * ⚠ A locked view is the user's own and is left alone.
     */
    fun framedIn(
        types: Map<String, NodeType>, widthPx: Float, heightPx: Float, density: Float,
        topPx: Float = 0f, bottomPx: Float = 0f,
    ): CanvasState {
        val b = boxes(types)
        if (b.isEmpty() || zoomLocked || panLocked || widthPx <= 0f || heightPx <= 0f) return copy(framePending = false)
        val minX = b.minOf { it.topLeft.x }
        val minY = b.minOf { it.topLeft.y }
        val bw = b.maxOf { it.topLeft.x + it.width } - minX
        val bh = b.maxOf { it.topLeft.y + it.height } - minY
        val margin = FRAME_MARGIN_DP * density
        val visH = heightPx - topPx - bottomPx
        val fit = minOf((widthPx - 2 * margin) / (bw * density), (visH - 2 * margin) / (bh * density))
        val scale = fit.coerceIn(CANVAS_FAR_ZOOM, 1f)
        val px = scale * density
        val x = (widthPx - bw * px) / 2f - minX * px
        val y = if (bh * px > visH - 2 * margin) topPx + margin - minY * px
        else topPx + (visH - bh * px) / 2f - minY * px
        return copy(viewport = Viewport(Pt(x, y), scale), framePending = false)
    }

    /**
     * A finger goes down at [world].
     *
     * ⚠⚠ **Ports are tested BEFORE node bodies**, and the order is the whole
     * decision. A port sits on the node's edge, so its hit-box overlaps the
     * body; testing the body first would make every wire-drag start a node-drag
     * instead, and the canvas would look like it simply could not connect
     * anything.
     */
    fun press(world: Pt, types: Map<String, NodeType>): CanvasState {
        val bs = boxes(types)
        // ⭐⭐ The wire's own controls come FIRST, before everything. They are
        // transient, they float over whatever is underneath, and they are what
        // the user is aiming at the moment they exist -- a tick that lost to the
        // node behind it would be a button that visibly does nothing.
        wireButtonAt(bs, world)?.let { hit ->
            return when (hit) {
                WireButton.DELETE -> copy(gesture = Gesture.Idle, wireConfirming = true, message = null)
                WireButton.CANCEL -> copy(gesture = Gesture.Idle, wire = null, wireConfirming = false)
                WireButton.CONFIRM -> {
                    val w = wire!!
                    copy(
                        // ⭐ A Swap tool loses its picture → it goes to none ([switchingOffFor]).
                        workflow = workflow.copy(
                            graph = workflow.graph.disconnected(w.toNode, w.toPort).switchingOffFor(w.toNode, w.toPort),
                        ),
                        gesture = Gesture.Idle,
                        wire = null,
                        wireConfirming = false,
                        message = null,
                    )
                }
            }
        }
        // ⚠⚠ Before ports AND before bodies. The handle sits on the node's
        // corner, so its hit-box overlaps both; testing it later would make a
        // resize read as a node drag and the corner would never work.
        // ⚠ Not from far out (GitHub #258): a corner and a port are smaller than a finger there and not drawn, so the card itself is meant.
        val near = viewport.scale >= CANVAS_FAR_ZOOM
        if (near) bs.firstOrNull { it.onResizeHandle(world) }?.let { box ->
            // ⚠ Does not select: see [selection]. Grabbing a corner is a resize,
            // not a request to enter multi-select.
            return copy(
                gesture = Gesture.ResizingNode(
                    // ⚠ Audit A08-5: the width the node is DRAWN at (its type's default when none is recorded). The
                    // overload without the type gave 190 for a Prompt or Output drawn at 380: the first drag halved it.
                    box.id, workflow.widthOf(box.id, types[workflow.graph.byId[box.id]?.type]), world, workflow.proseLinesOf(box.id),
                ),
                message = null,
            )
        }
        if (near) portAt(bs, world)?.let { port ->
            return copy(gesture = Gesture.DraggingWire(port, world), message = null)
        }
        nodeAt(bs, world, selection)?.let { box ->
            // ⚠⚠ The press changes the SELECTION not at all, in either mode.
            //
            // In multi-select the RELEASE toggles, and a press that also added
            // would make the two cancel out -- add on the way down, remove on
            // the way up, so tapping an unselected node would select nothing.
            // Caught by `tappingInMultiSelectTogglesAndOpensNothing`.
            //
            // Outside it there is nothing to change: a press is a tap or a drag,
            // and neither selects. Only a long press does. See [selection].
            return copy(
                gesture = Gesture.DraggingNode(box.id, world - box.topLeft),
                message = null,
            )
        }
        // ⭐ A wire, once nothing nearer was hit. ⚠ AFTER nodes: a wire passes
        // through the space around a node, and a tap that landed on a wire
        // instead of the node it runs behind would be maddening.
        wireAt(bs, world)?.let { w ->
            // ⭐⭐ A wire BETWEEN two selected nodes drags the group, exactly as
            // a selected node does. Asked for 2026-09-15 — *"moved as a group by
            // dragging any part (nodes/wires)"*.
            //
            // ⚠ Both ends must be in the selection. A wire with one end outside
            // it belongs as much to the node that is not selected, and dragging
            // it would move half of what the user is looking at.
            if (multiSelect && w.from.node in selection && w.toNode in selection) {
                // ⚠ Where it is seen, as a card taken by its body: [drag] starts from there.
                val anchor = bs.firstOrNull { it.id == w.from.node }?.topLeft
                if (anchor != null) {
                    return copy(
                        gesture = Gesture.DraggingNode(w.from.node, world - anchor),
                        wire = null,
                        message = null,
                    )
                }
            }
            return copy(
                // ⚠ [onWire] so the release does not immediately un-pick it:
                // this press is what SELECTED the wire, and the background tap
                // that dismisses one has to be a different press.
                gesture = Gesture.Panning(onWire = true),
                wire = w,
                // ⚠ A different wire starts over: the confirm belongs to the
                // wire it was opened on, never to whichever one is picked next.
                wireConfirming = false,
                message = null,
            )
        }
        // ⚠⚠ Empty space starts a PAN and changes nothing else. The clearing
        // happens on RELEASE, and only if nothing moved -- see [release].
        return copy(gesture = Gesture.Panning(), message = null)
    }

    /** Which of a picked wire's controls is under [world], if any. */
    private fun wireButtonAt(bs: List<NodeBox>, world: Pt): WireButton? {
        val at = wireButtons(bs) ?: return null
        // ⚠ Grows past the base radius as the canvas zooms out, so the
        // TAPPABLE area never shrinks below a comfortable size even though
        // everything else world-anchored does. Must agree with what
        // `drawWireButton` actually draws — see [Sizes.wireButtonRadius].
        val r = Sizes.wireButtonRadius(viewport.scale)
        fun near(p: Pt) = kotlin.math.hypot(world.x - p.x, world.y - p.y) <= r
        if (!wireConfirming) return if (near(at.first)) WireButton.DELETE else null
        if (near(at.first)) return WireButton.CONFIRM
        if (near(at.second)) return WireButton.CANCEL
        return null
    }

    /**
     * Where the picked wire's controls sit: the primary spot, and the cancel.
     *
     * ⚠⚠ The tick occupies the SAME point the delete mark did, which is what
     * makes "double-tap the middle of a wire" delete it. The cancel is offset,
     * so the destructive tap is the one that repeats and the safe one is a
     * deliberate move.
     */
    fun wireButtons(bs: List<NodeBox>): Pair<Pt, Pt>? {
        val w = wire ?: return null
        val ends = wires(bs).firstOrNull { it.first.id == w.id }?.second ?: return null
        val mid = wireMidpoint(ends.first, ends.second)
        return mid to Pt(mid.x + Sizes.wireButtonGap(viewport.scale), mid.y)
    }

    /**
     * The finger moves to [world], having travelled [screenDelta] on screen.
     *
     * ⚠ Both are needed and they are not interchangeable: a node moves in WORLD
     * units (so it keeps up with the finger at any zoom), while a pan moves the
     * viewport in SCREEN units (so the graph tracks the finger exactly).
     */
    fun drag(world: Pt, screenDelta: Pt, types: Map<String, NodeType>): CanvasState =
        when (val g = gesture) {
            // ⚠ Through [pan], which is what marks the gesture as having moved.
            is Gesture.Panning -> pan(screenDelta)

            // ⭐⭐⭐ **A selected node drags the whole selection with it.**
            //
            // Asked for 2026-09-15. Multi-select could delete a group and run a
            // group but not MOVE one, so rearranging four nodes meant four
            // drags and losing the arrangement between them.
            //
            // ⚠⚠ Every node moves by the same DELTA, not to the same place: the
            // grabbed node follows the finger exactly (`world - g.grab`, as it
            // always did) and the others keep their offsets from it. Moving them
            // all to the pointer would stack them.
            //
            // ⚠ Only when the grabbed node is IN the selection. Dragging an
            // unselected node while a selection exists moves that one node —
            // otherwise a stray drag would shift work the user had arranged and
            // forgotten they had selected.
            is Gesture.DraggingNode -> {
                val ids = if (g.id in selection && selection.size > 1) selection else setOf(g.id)
                // ⭐ A card drawn lower than it was put ([slid]) is taken up where it is seen, and from here on that is its place.
                val bs = if (g.moved) emptyList() else boxes(types)
                val taken = if (g.moved) emptyList() else takenUp(workflow, bs, ids)
                val start = if (g.moved) g.from else bs.firstOrNull { it.id == g.id }?.let { b ->
                    TakenUp((ids + taken.map { it.id }).associateWith { workflow.positions[it] }, held, b.topLeft)
                }
                val from = taken.fold(workflow) { w, b -> w.moved(b.id, b.topLeft) }
                val next = if (ids.size > 1) {
                    // ⚠ The delta is where the grabbed node WOULD land less
                    // where it is now, so the group follows the finger at the
                    // grabbed node's own rate.
                    from.movedBy(
                        ids,
                        (world - g.grab) - (from.positions[g.id] ?: (world - g.grab)),
                    )
                } else {
                    from.moved(g.id, world - g.grab)
                }
                copy(
                    workflow = next,
                    gesture = g.copy(moved = true, from = start),
                    // ⚠ Told at every move, not at the end: a second finger ends a drag without a release ([pinched]).
                    held = held.filterKeys { it !in ids } + heldAt(next, ids + taken.map { it.id }) { layout(next, types, previews, beforePreviews, controlHints, held = held + it) },
                )
            }

            // ⚠ From the gesture's START width and the total travel, not by
            // accumulating per-event deltas: accumulating drifts, and a node
            // that ends a size different from where the finger is looks broken.
            // ⭐⭐ One corner, BOTH axes. Horizontal travel is the body width as
            // it always was; vertical travel grows the prose boxes.
            //
            // ⚠⚠ Height is still never stored as a number. A node's height is
            // derived (ports + picture + prose), and storing a pixel height
            // beside that would let the two disagree — the exact reason `sizes`
            // is width-only. What the drag sets is a LINE COUNT, which the
            // derivation then uses. Asked for from the phone 2026-09-11.
            is Gesture.ResizingNode ->
                copy(
                    workflow = workflow
                        .resized(g.id, g.startWidth + (world.x - g.from.x))
                        .proseResized(
                            g.id,
                            g.startProseLines +
                                // ⚠ The lines as drawn, or the corner leaves the finger at another text size.
                                ((world.y - g.from.y) / (boxes(types).firstOrNull { it.id == g.id }?.proseLine ?: Sizes.PROSE_LINE_HEIGHT)).toInt(),
                        ),
                )

            is Gesture.DraggingWire -> {
                // ⭐ The refusal is computed WHILE the finger is down, so the
                // canvas can colour the wire before the user commits. Finding
                // out on release is the worst moment to be told no.
                val over = portAt(boxes(types), world)
                copy(gesture = g.copy(to = world, error = over?.let { refusal(g.from, it, types) }))
            }

            // ⚠ A long press holds still by definition; any movement after it
            // is the user changing their mind, and the selection stays put
            // rather than turning into a drag halfway through.
            is Gesture.LongPressed -> this

            Gesture.Idle -> this
        }

    /**
     * The finger lifts. Returns the new state; a completed wire has already been
     * applied to [workflow].
     */
    fun release(world: Pt, types: Map<String, NodeType>): CanvasState {
        val g = gesture
        // ⭐ A press on a node that never moved is a TAP, and a tap opens the
        // inspector. Editing a prompt by dragging it a pixel would be absurd,
        // and opening a sheet every time a node is rearranged would be worse.
        if (g is Gesture.DraggingNode) {
            if (g.moved || g.held) return broughtBack(g).copy(gesture = Gesture.Idle)
            // ⭐⭐ In multi-select a tap TOGGLES membership and opens nothing.
            // Building a selection is the task; a sheet appearing over it on
            // every second tap would make the mode unusable.
            if (multiSelect) {
                val next = if (g.id in selection) selection - g.id else selection + g.id
                // ⭐⭐ Deselecting the LAST node leaves the mode.
                //
                // ⚠ Long-pressing one node and tapping it again used to leave
                // `multiSelect` on with nothing selected: a run bar reading
                // "0 of 3 selected", taps that silently toggled instead of
                // opening the inspector, and no way out but a tap on the
                // background — which is not discoverable from that state. The
                // gesture that entered the mode is the one that should leave it.
                return copy(
                    gesture = Gesture.Idle,
                    selection = next,
                    multiSelect = next.isNotEmpty(),
                )
            }
            // ⭐ A tap on the PICTURE opens it fullscreen; a tap anywhere else on
            // the node opens the inspector. Tapping a preview to edit a prompt
            // is not what anyone means by tapping a picture.
            val box = boxes(types).firstOrNull { it.id == g.id }
            // ⭐⭐ A tap on a PROMPT BOX edits that prompt, on the canvas.
            //
            // ⚠ Checked before the preview and before the inspector, because it
            // is the most specific target: the box is inside the node, and
            // falling through would open the sheet the user was avoiding.
            // ⭐⭐ A tap on a PROMPT BOX opens the inspector ON that prompt, with
            // the keyboard already up.
            //
            // ⚠ Checked before the preview and before the plain
            // open-the-inspector below, because it is the most specific target.
            box?.proseRects()?.firstOrNull { (_, top, bottom) ->
                world.y in top..bottom
            }?.let { (field, _, _) ->
                return copy(gesture = Gesture.Idle, editing = g.id, focusField = field)
            }
            // ⭐⭐⭐ **Every picture on the node is tappable, not just the
            // bottom one.** `previewAt` owns the bands — received, reference,
            // made — so the fullscreen viewer opens the one under the finger.
            // Asked for 2026-09-22, when an auto-upscaling output drew two and
            // answered only to the lower one.
            val hitPreview = box?.previewAt(world.x, world.y)
            // ⚠⚠ …UNLESS the node is interactive, and the cropper is why. Its
            // picture is not something to look at, it is the control you frame
            // with -- so a tap on it must open the framing view. Opening a
            // fullscreen copy of the thing you were trying to adjust is the
            // gesture landing on the wrong surface, and it was reported as
            // exactly that from the phone.
            val tapped = workflow.graph.byId[g.id]
            return if (hitPreview?.pickFor != null) {
                // ⭐ The empty half of two characters asks for its picture, as an empty image node does.
                copy(gesture = Gesture.Idle, pickImageFor = hitPreview.pickFor)
            } else if (hitPreview != null && hitPreview.imageId.isNotEmpty() && box!!.type?.interactive != true) {
                copy(gesture = Gesture.Idle, viewing = hitPreview.imageId, viewingNode = box.id)
            } else if (tapped?.type == "core.image" && tapped.params["uri"].isNullOrBlank()) {
                copy(gesture = Gesture.Idle, pickImageFor = g.id)
            } else {
                copy(gesture = Gesture.Idle, editing = g.id, focusField = null)
            }
        }
        // ⭐⭐ A long press starts multi-select on the node under the finger.
        if (g is Gesture.LongPressed) {
            // ⚠ The selection is [longPress]'s: set here again, it dropped every node chosen before this one.
            return copy(gesture = Gesture.Idle)
        }
        // ⚠ A resize never opens the inspector, however short it was.
        if (g is Gesture.ResizingNode) return copy(gesture = Gesture.Idle)
        // ⭐⭐ A SHORT PRESS on the background is the cancel -- and only that.
        //
        // ⚠⚠ It used to happen on the way DOWN, which made it impossible to
        // pinch while multi-selecting: the first of the two fingers landed on
        // empty space and the selection was gone before the second arrived. A
        // pan or a zoom that started on the background now leaves everything
        // where it was. ⚠ Still unconditional for the wire: a picked wire's
        // controls are transient, and a tap anywhere else is how you dismiss
        // them.
        if (g is Gesture.Panning) {
            if (g.moved || g.onWire) return copy(gesture = Gesture.Idle)
            return copy(
                gesture = Gesture.Idle,
                selection = emptySet(),
                multiSelect = false,
                wire = null,
                wireConfirming = false,
            )
        }
        if (g !is Gesture.DraggingWire) return copy(gesture = Gesture.Idle)

        val over = portAt(boxes(types), world)
            ?: return copy(gesture = Gesture.Idle)   // dropped on nothing: no-op, no complaint

        refusal(g.from, over, types)?.let {
            return copy(gesture = Gesture.Idle, message = it)
        }

        // ⚠ Normalise direction. The user may drag either way round, and the
        // graph only stores "this input reads that source" -- so the input end
        // decides where the edge is written regardless of which end was grabbed.
        val (input, output) = if (g.from.isInput) g.from to over else over to g.from
        return copy(
            workflow = workflow.copy(
                // ⚠ The OUTPUT PORT is recorded, not just its node: the canvas
                // hit-tested a specific dot, and dropping which one it was is
                // exactly what made two outputs indistinguishable afterwards.
                graph = workflow.graph.connected(
                    input.nodeId, input.port.name,
                    com.abrah.nightmare.Source(output.nodeId, output.port.name),
                ).switchingOnFor(input.nodeId, input.port.name)
            ),
            gesture = Gesture.Idle,
            message = null,
        )
    }

    /** Why this pair may not be joined, or null. */
    private fun refusal(from: PortRef, to: PortRef, types: Map<String, NodeType>): String? {
        connectionError(from, to)?.let { return it }
        val (input, output) = if (from.isInput) from to to else to to from
        // ⚠⚠ The cycle check needs the GRAPH, so it cannot live in
        // `connectionError` beside the other rules. Without it the executor
        // finds the loop at run time -- after the user pressed Run and waited.
        if (workflow.graph.wouldCycle(output.nodeId, input.nodeId)) {
            return "that would make a loop"
        }
        // ⭐⭐ …and neither can the SIZE check, for the same reason and one
        // more: it needs the node types too. `vae_encode` refuses anything but
        // an exact 512², and `load_image` cannot promise any size at all now
        // that it hands the photo on whole -- so that pair is a graph the user
        // can draw, that looks entirely reasonable, and that can only fail. It
        // is refused at the drop, naming the fix. `Framing.kt`.
        com.abrah.nightmare.sizeRefusal(
            workflow.graph, types, output.nodeId, input.nodeId, input.port.name,
        )?.let { return it }
        return null
    }

    /**
     * Change one widget on one node.
     *
     * ⚠ Params only — never positions, never wiring. The executor keys on
     * params, so this is also what makes the node re-run and everything
     * downstream of it, which is the whole point of editing a prompt.
     */
    fun setParam(nodeId: String, name: String, value: String) = copy(
        workflow = workflow.copy(
            graph =
                // ⭐ A DIFFERENT picture resets the framing and painting on it —
                // here, so the inspector's picker and the fullscreen viewer's
                // (and anything added later) cannot disagree. [Graph.withNewPicture].
                // ⚠ Not on a clear: an emptied node still shows the old framing
                // for the photo it may be given back.
                if (name == "uri" && value.isNotBlank() &&
                    workflow.graph.byId[nodeId]?.params?.get("uri") != value
                ) workflow.graph.withNewPicture(nodeId, value)
                else workflow.graph.withParam(nodeId, name, value),
        ),
    )

    /** ⚠ One revision for a tuple that means one thing. [Graph.withParams]. */
    fun setParams(nodeId: String, values: Map<String, String>) = copy(
        workflow = workflow.copy(graph = workflow.graph.withParams(nodeId, values)),
    )

    /** ⭐ Every Output runs this upscaler: Use on one names it, else the node's default, the first installed, runs (GitHub #99). */
    fun withUpscaler(id: String): CanvasState =
        workflow.graph.nodes.filter { it.type == com.abrah.nightmare.MediaOutputNode.name }
            .fold(this) { s, n -> s.setParam(n.id, com.abrah.nightmare.MediaOutputNode.UPSCALER, id) }

    fun closeInspector() = copy(editing = null, focusField = null, cropRequest = null)

    /** ⚠ The pick request, handed to the picker once — see [pickImageFor]. */
    fun consumePickRequest() = copy(pickImageFor = null)

    /**
     * ⭐⭐ The picture coming INTO [nodeId] on [port] — what its upstream
     * RENDERED when it renders, what it shows otherwise.
     *
     * ⚠⚠ THE one lookup. The editors, the canvas preview, the auto-fit and the
     * paint-time rules all ask "which picture is going in", and five hand-rolled
     * `previews[up]` reads gave the wrong answer for a sampler upstream.
     */
    fun pictureInto(
        nodeId: String,
        types: Map<String, NodeType>,
        port: String = "image",
    ): String? {
        val up = workflow.graph.byId[nodeId]?.inputs?.get(port)?.node ?: return null
        val upType = workflow.graph.byId[up]?.type ?: return null
        // ⚠⚠ By the upstream's KIND, never "rendered, else preview", which was
        // wrong both ways (reported 2026-09-17):
        //  - a RENDERER before its first Run has nothing to hand on. Falling back
        //    to its preview passed its framed INPUT through, so an inpaint fed by
        //    a generate node showed the generate node's photo.
        //  - anything else is read by what it shows NOW. A photo's last-Run
        //    output outranked its new preview, so picking another photo after a
        //    run opened the cropper on the old one.
        return if (types[upType]?.showsResult == false) rendered[up] else previews[up]?.first
    }

    /**
     * ⭐ Long press on a node: enter multi-select with it chosen.
     *
     * ⚠ It is a GESTURE, not an immediate state change, because the finger is
     * still down -- the canvas must show the selection now, and the release must
     * not then also read as a tap that opens the inspector.
     */
    fun longPress(): CanvasState = when (val g = gesture) {
        // ⭐ Audit A08-8: already choosing, a finger that rests before it drags must not throw the choice away: on a chosen
        // node the press stays a drag (of the group), on another it adds that node.
        is Gesture.DraggingNode ->
            if (multiSelect && g.id in selection) copy(gesture = g.copy(held = true))
            else copy(
                gesture = Gesture.LongPressed(g.id), multiSelect = true,
                selection = if (multiSelect) selection + g.id else setOf(g.id),
            )
        else -> this
    }

    fun selectAll() = copy(multiSelect = true, selection = workflow.graph.nodes.map { it.id }.toSet())

    fun clearSelection() = copy(selection = emptySet(), multiSelect = false)

    /**
     * Delete every selected node.
     *
     * ⚠ Through [removeNode] one at a time rather than a bulk graph edit,
     * because that is what also strips the wires that pointed at each of them --
     * a dangling input makes `topoSort` refuse the whole graph at a node the
     * user never touched.
     */
    fun removeSelected(): CanvasState =
        selection.fold(this) { st, id -> st.removeNode(id) }.clearSelection()

    /**
     * ⭐⭐⭐ **Copy the selected nodes, wired to NOTHING.**
     *
     * The user's ask, 2026-09-22 — a clone icon in multi-select — and their
     * call on what it copies: the node and its settings, no wires.
     *
     * ⚠⚠ **No wires at all, not even the inputs.** The alternative, copying
     * what the original READS, is tempting and was offered; it was turned down,
     * and the reason to respect that is the one below: most ports take a single
     * wire, so a clone that also copied OUTPUTS would silently steal the
     * original's connection downstream rather than add one. "No wires" is the
     * only rule with no surprise in it.
     *
     * ⚠ Offset so the copy is visibly a second node rather than sitting
     * exactly on top of the first — which reads as nothing having happened.
     * ⚠⚠ The COPIES become the selection, so a second clone does not make
     * four: the thing you just made is the thing you are now holding.
     */
    fun cloneSelected(): CanvasState {
        if (selection.isEmpty()) return this
        var graph = workflow.graph
        var positions = workflow.positions
        val made = mutableSetOf<String>()
        for (id in selection) {
            val node = graph.byId[id] ?: continue
            val newId = graph.freeId(id)
            graph = graph.copy(
                // ⚠ The params come with it — a clone of a configured
                // sampler that lost its checkpoint would be a new node with
                // extra steps. ⚠ …but not its crop and mask: they lie on a picture the copy does not read.
                nodes = graph.nodes + node.unwiredCopy(newId),
            )
            positions = positions + (newId to (positions[id]?.let { Pt(it.x + CLONE_OFFSET, it.y + CLONE_OFFSET) }
                ?: Pt(0f, 0f)))
            made += newId
        }
        if (made.isEmpty()) return this
        return copy(
            // ⚠⚠ `copy`, never `Workflow(graph, positions)`: the constructor drops every node's
            // [Workflow.sizes] and [Workflow.proseLines], so a clone snapped every resized node back.
            workflow = workflow.copy(graph = graph, positions = positions),
            selection = made,
            message = null,
        )
    }

    /**
     * ⭐⭐ **Put one node's knobs back to their declared defaults.**
     *
     * The user's ask, 2026-09-22, and their call on the scope: **knobs only**.
     * The wires, the position and whatever picture the node is showing all stay
     * — a reset is "I have made a mess of these values", not "remove this node
     * from my flow", and the second of those already has a control.
     *
     * ⚠⚠ It writes the defaults IN rather than clearing the map, because an
     * absent param and a default-valued one are not the same to everything that
     * reads a graph: `applyDefaults` fills the gaps for a RUN, but the canvas
     * and the inspector read `node.params` directly in places, and a saved flow
     * carrying no `seed` at all is a flow whose seed a later default change
     * would silently move.
     *
     * ⚠ Behind a confirm at the call site, like delete — it is not undoable
     * and it can throw away a prompt somebody typed.
     */
    fun resetNode(
        nodeId: String,
        types: Map<String, NodeType>,
        /** ⭐ Params left as they are ([resetSamplerDefaults]). */
        keep: Set<String> = emptySet(),
        /** ⭐ Written over the declared defaults ([resetSamplerDefaults]: the model's recipe). */
        overlay: Map<String, String> = emptyMap(),
    ): CanvasState {
        val node = workflow.graph.byId[nodeId] ?: return this
        val defaults = types[node.type]?.let { startParams(it) }.orEmpty()
            .filterKeys { it !in keep }
            .let { d -> d + overlay.filterKeys { it in d } }
        if (defaults.isEmpty()) return this
        return copy(
            workflow = workflow.copy(
                graph = workflow.graph.copy(
                    nodes = workflow.graph.nodes.map {
                        // ⚠ …and the placed OBJECTS go with the knobs — the
                        // user's call, 2026-09-23: Reset must clear them.
                        // ⚠⚠ …and every armed SWEEP (`batch:` params): GitHub #34, a Wan seed sweep
                        // still ran after its node was reset (the user's call, 2026-10-15). A sweep
                        // is a knob setting, and Reset is "put the knobs back".
                        if (it.id == nodeId) it.copy(
                            params = (it.params + defaults - com.abrah.nightmare.AddObjects.PARAM - com.abrah.nightmare.AddObjects.ORIGINAL - com.abrah.nightmare.AnimaPose.BEFORE)
                                .filterKeys { k -> !k.startsWith(com.abrah.nightmare.BatchParams.PREFIX) }
                                // ⭐ The frame goes back, so what it was fitted to goes: a Run fits it anew to a picture that is not here yet.
                                .filterKeys { k -> k != com.abrah.nightmare.FITTED_TO || "w" !in defaults }
                                // ⭐ The second picture's crop goes when the first's does; no widget declares it.
                                .filterKeys { k -> k !in com.abrah.nightmare.SnapRef.CROP2 || com.abrah.nightmare.SdSampler.REF_X in keep },
                        ) else it
                    },
                ),
            ),
            message = null,
        ).let { s ->
            // ⭐ ControlNet back at none takes its picture along, as switching it off does ([controlOff]).
            val n = s.workflow.graph.byId[nodeId]
            if (n != null && com.abrah.nightmare.SdSampler.CONTROL in n.inputs && n.params[com.abrah.nightmare.SdSampler.CONTROLNET] == com.abrah.nightmare.SwapInputs.NONE) s.controlOff(nodeId) else s
        }.let { s ->
            // ⭐ …and IP-Adapter its own. ⚠ Its declared default is Plus, for flows older than None, so a reset says off itself.
            val n = s.workflow.graph.byId[nodeId]
            if (n != null && com.abrah.nightmare.SdSampler.isSwapType(n.type) && com.abrah.nightmare.SdSampler.IP_ADAPTER !in keep) s.ipOff(nodeId) else s
        }
    }

    /**
     * ⭐⭐ The Default view's **Reset defaults** on a sampler (the user's ask, 2026-10-20): [resetNode] minus
     * what the person CHOSE rather than tuned (the checkpoint, seed, LoRAs, size, a painted mask), with the
     * checkpoint's own steps / cfg / scheduler over the declared defaults. ⚠ The declared ones follow the
     * top-bar model ([com.abrah.nightmare.SdSampler]'s `defaultSpec`), not this node's, hence the overlay.
     */
    fun resetSamplerDefaults(nodeId: String, types: Map<String, NodeType>): CanvasState {
        val node = workflow.graph.byId[nodeId] ?: return this
        val spec = com.abrah.nightmare.ModelCatalog.byId(node.params["model"].orEmpty())
        return resetNode(
            nodeId, types,
            keep = SAMPLER_CHOICES,
            overlay = spec?.let(::recipeOf).orEmpty(),
        )
    }

    /** ⭐ The checkpoint's own steps, CFG and scheduler, and nothing else of the node: its Speed-up switch changes only these three. ⚠ A sweep armed on one stays. */
    fun takeRecipe(nodeId: String, types: Map<String, NodeType>): CanvasState {
        val node = workflow.graph.byId[nodeId] ?: return this
        val spec = com.abrah.nightmare.ModelCatalog.byId(node.params["model"].orEmpty()) ?: return this
        val has = types[node.type]?.widgets.orEmpty().map { it.name }.toSet()
        return setParams(nodeId, recipeOf(spec).filterKeys { it in has })
    }

    private fun recipeOf(spec: com.abrah.nightmare.ModelSpec): Map<String, String> =
        mapOf("steps" to spec.steps.toString(), "cfg" to spec.cfg.toString(), "scheduler" to spec.scheduler)

    /**
     * ⭐ The node menu's **Reset**: [resetNode], and a prompt node takes the prompt of the model it FEEDS. ⚠ A prompt
     * node's declared default is the top-bar model's ([com.abrah.nightmare.Fused]), so a prompt wired into MiniMax H3
     * reset to an image model's sentence (the user's report, 2026-10-30).
     */
    fun resetNodeForItsModel(nodeId: String, types: Map<String, NodeType>): CanvasState {
        val g = workflow.graph
        val fed = g.nodes.filter { it.inputs["prompt"]?.node == nodeId }
        // ⚠ A video node first: the 14B's text to video feeds a picture model AND the 14B, and opens on the 14B's.
        val video = fed.firstNotNullOfOrNull { com.abrah.nightmare.npu.VideoPrompts.forNode(it, g) }
        val spec = fed.firstOrNull { !it.params["model"].isNullOrBlank() }
            ?.let { com.abrah.nightmare.ModelCatalog.byId(it.params["model"].orEmpty()) }
        val overlay = when {
            video != null -> mapOf("prompt" to video, "negative" to "")
            spec != null -> mapOf("prompt" to spec.starterPrompt, "negative" to spec.starterNegative)
            else -> emptyMap()
        }
        return resetNode(nodeId, types, overlay = overlay)
    }

    fun openPalette() = copy(showPalette = true)

    fun closePalette() = copy(showPalette = false)

    /**
     * ⭐ What a node of [type] starts with: every declared default, and the size of a DiT that has a starting size of its own (MiniMax H3
     * Image, Klein 9B: [com.abrah.nightmare.ModelSpec.startRes]), as in a new flow. ⚠ Not the widget's default: that one also stands in
     * for a saved node with no size written down.
     */
    private fun startParams(type: NodeType): Map<String, String> {
        val defaults = type.widgets.mapNotNull { w -> w.default?.let { w.name to it } }.toMap()
        val at = com.abrah.nightmare.ModelCatalog.byId(defaults["model"].orEmpty())
            // ⚠ SD 1.5's CPU files too, but not over the size picked for the model in use ([com.abrah.nightmare.SelectedModel.res]).
            ?.takeIf { (if (it.isDit) it.startRes != null || com.abrah.nightmare.ModelCatalog.cpuStart(it, com.abrah.nightmare.DeviceProbe.caps()) != null else it.backendType == com.abrah.nightmare.ModelCatalog.SD15_CPU && it.id != com.abrah.nightmare.SelectedModel.id) && "width" in defaults && "height" in defaults }
            ?.bornAt ?: return defaults
        return defaults + mapOf("width" to at.width.toString(), "height" to at.height.toString())
    }

    /**
     * Add a node of [type] at [at] (world space).
     *
     * ⚠ Every widget's default is written into the node's params. A node that
     * arrived half-populated would fail at Run with "missing param" — an error
     * about the app rather than about the empty prompt the user can see.
     *
     * ⚠ The new node's inspector opens. Adding a sampler and being left to find
     * it is a worse first second than one extra sheet, and the first thing
     * anyone does with a new node is set it up. ⚠ It is NOT selected —
     * [selection] means multi-select, and arriving in that mode by adding a node
     * is exactly the surprise this change removed.
     */
    fun addNode(type: NodeType, at: Pt): CanvasState {
        val id = workflow.graph.freeId(type.defaultId ?: type.name.nodeLabel.lowercase())
        val node = com.abrah.nightmare.Node(
            id = id,
            type = type.name,
            params = startParams(type),
        )
        return copy(
            // ⚠ `copy`: keeps the other nodes' sizes and prose lines ([cloneSelected]'s note).
            workflow = workflow.copy(
                graph = workflow.graph.copy(nodes = workflow.graph.nodes + node),
                positions = workflow.positions + (id to at),
                sizes = workflow.sizes - id,
                proseLines = workflow.proseLines - id,
            ),
            // ⚠⚠ **A NEW node must never inherit a picture.** [freeId] hands back
            // the lowest unused name, so deleting `upscale` and adding another
            // one gets the id `upscale` straight back -- and the preview map is
            // keyed by id, so the new node opened showing the DELETED node's
            // last output. Reported from the phone 2026-09-11: a freshly
            // dropped upscale node already had an old render on it.
            // ⚠ Belt and braces with [removeNode], which now drops it too. This
            // one also covers an id freed by any other route.
            //
            // ⚠⚠⚠ **[rendered] and [beforePreviews] need the SAME clearing,
            // and did not get it when they were added.** [pictureInto] reads
            // `rendered[up]` for any renderer upstream, so a stale entry there
            // leaks into whatever a REUSED id's new node feeds -- not just the
            // reused node's own display. Reported 2026-09-18: an upscale node
            // wired to inpaint showed the mask picture a PREVIOUS, deleted node
            // had left behind under the same id, and a freshly dropped upscale
            // node already had an old render on it (the 2026-09-11 bug, back,
            // for the two maps this rule did not yet cover).
            previews = previews - id,
            rendered = rendered - id,
            beforePreviews = beforePreviews - id,
            beforeHidden = beforeHidden - id,
            // ⚠ And the clip, for the same reason — a video node reusing a
            // freed id must not inherit the poster's MP4 either.
            videos = videos - id,
            // ⚠ Nor the second picture a sampler of that name had put aside ([setAside]).
            setAside = setAside - id,
            editing = id,
            showPalette = false,
            message = null,
        )
    }

    /**
     * ⭐⭐ Rename a node. Its id IS its name on the canvas.
     *
     * ⚠⚠ **An id is not a label — it is what every wire points at.** So this
     * is not a cosmetic edit: every `inputs` [Source] naming the old id has to
     * move with it, and so does its entry in each of the maps keyed by id
     * (positions, sizes, previews, selection, the open inspector). Renaming the
     * node alone would silently disconnect the graph.
     *
     * ⚠ Refused, unchanged, when the new name is blank, already taken, or
     * contains [Source.SEP] — `topoSort` refuses an id with a ':' by name,
     * because the wire format reads the tail as a port.
     * ⚠⚠ …and when [badNodeId] refuses it ('/', '\\', "." or ".."): every load
     * refused such an id, so "sky/sea" saved fine and the flow never opened
     * again. These two refusals set [badName] as the message, after the attempt.
     */
    fun renameNode(from: String, to: String, badName: String? = null): CanvasState {
        val name = to.trim()
        if (name == from) return this
        if (name.isEmpty()) return this
        if (com.abrah.nightmare.Source.SEP in name || badNodeId(name)) {
            return if (badName == null) this else copy(message = badName)
        }
        if (workflow.graph.byId[name] != null) return this
        if (workflow.graph.byId[from] == null) return this

        val nodes = workflow.graph.nodes.map { n ->
            val renamed = if (n.id == from) n.copy(id = name) else n
            // ⚠ Every wire, on every node -- not just the renamed one's own.
            val rewired = renamed.inputs.mapValues { (_, src) ->
                if (src.node == from) src.copy(node = name) else src
            }
            if (rewired == renamed.inputs) renamed else renamed.copy(inputs = rewired)
        }
        fun <V> Map<String, V>.moveKey(): Map<String, V> =
            if (!containsKey(from)) this else (this - from) + (name to getValue(from))
        return copy(
            workflow = workflow.copy(
                graph = workflow.graph.copy(nodes = nodes),
                positions = workflow.positions.moveKey(),
                sizes = workflow.sizes.moveKey(),
                proseLines = workflow.proseLines.moveKey(),
            ),
            previews = previews.moveKey(),
            controlHints = controlHints.moveKey(),
            rendered = rendered.moveKey(),
            beforePreviews = beforePreviews.moveKey(),
            beforeHidden = beforeHidden.moveKey(),
            videos = videos.moveKey(),
            // ⚠ The picture One put aside is this sampler's: Two gave back an empty one after a rename.
            setAside = setAside.moveKey(),
            selection = if (from in selection) selection - from + name else selection,
            editing = if (editing == from) name else editing,
            viewingNode = if (viewingNode == from) name else viewingNode,
            // ⚠ A picked wire names node ids too; left alone it would point at a node that no longer exists.
            wire = wire?.let { w ->
                w.copy(
                    toNode = if (w.toNode == from) name else w.toNode,
                    from = if (w.from.node == from) w.from.copy(node = name) else w.from,
                )
            },
        )
    }

    /**
     * Delete a node.
     *
     * ⚠ Clears the selection and the inspector along with it. A sheet left open
     * on a node that no longer exists renders nothing and dismisses to a canvas
     * the user has to guess at.
     */
    fun removeNode(id: String) = copy(
        // ⚠ `copy`: keeps the other nodes' sizes and prose lines ([cloneSelected]'s note).
        workflow = workflow.copy(
            // ⭐ A deleted ControlNet / IP-Adapter picture node switches its tool off ([switchingOffAfterRemoving]).
            graph = workflow.graph.without(id).switchingOffAfterRemoving(workflow.graph, id),
            positions = workflow.positions - id,
            sizes = workflow.sizes - id,
            proseLines = workflow.proseLines - id,
        ),
        controlHints = controlHints - id,
        // ⚠ The picture goes with the node. Leaving it behind makes the map
        // grow forever, and worse, hands it to the next node that takes this id.
        // ⚠⚠ Same for [rendered], [beforePreviews] and [videos] — see [addNode]'s note.
        previews = previews - id,
        rendered = rendered - id,
        beforePreviews = beforePreviews - id,
        beforeHidden = beforeHidden - id,
        videos = videos - id,
        setAside = setAside - id,
        selection = selection - id,
        editing = if (editing == id) null else editing,
        // ⚠ A picked wire that ended on this node no longer exists.
        wire = wire?.takeIf { it.toNode != id && it.from.node != id },
        wireConfirming = if (wire?.toNode == id || wire?.from?.node == id) false else wireConfirming,
    )

    /** ⭐ A sampler's reference ports in order: `reference`, then Anima's second character or a DiT edit's images 3 and 4. */
    fun referencePorts(samplerId: String, types: Map<String, NodeType>): List<String> {
        val node = workflow.graph.byId[samplerId] ?: return emptyList()
        val type = types[node.type] ?: return emptyList()
        // ⚠ An art style is one picture's ([com.abrah.nightmare.SnapRef.style]): no second port for the next one, or it was wired and never read.
        val one = type is com.abrah.nightmare.SdSampler && com.abrah.nightmare.SnapRef.style(type.family, type.inpaint, node)
        val all = com.abrah.nightmare.SnapRef.PORTS + com.abrah.nightmare.SdSampler.EXTRA_REFS
        return all.filter { name ->
            type.inputs.any { it.name == name } && !(one && name == com.abrah.nightmare.SnapRef.SECOND && node.inputs[name] == null)
        }
    }

    /**
     * ⭐ The Default view's "+" on a DiT edit's References row (the user's call, 2026-10-21): a new image node holding
     * [uri], wired into the first FREE reference port. ⚠ An image node, never a hidden param — the rule
     * [com.abrah.nightmare.canvas.swapWired] keeps for Swap's pictures — so Advanced shows the same picture on a wire.
     */
    fun addReference(samplerId: String, uri: String, types: Map<String, NodeType>, side: String? = null): CanvasState {
        val sampler = workflow.graph.byId[samplerId] ?: return this
        // ⭐ A named side of a 3D object ([com.abrah.nightmare.three.ObjectNode.Side]): its own port, whatever the others hold.
        if (side != null) {
            val at = com.abrah.nightmare.three.ObjectNode.side(side)?.ordinal ?: return this
            if (sampler.inputs[side] != null || types[sampler.type]?.inputs?.any { it.name == side } != true) return this
            val id = workflow.graph.freeId(side)
            val place = workflow.positions[samplerId]?.let { Pt(it.x - 320f, it.y + 260f + 240f * at) } ?: Pt(0f, 0f)
            return copy(
                workflow = workflow.copy(
                    graph = workflow.graph.copy(nodes = workflow.graph.nodes.map { if (it.id == samplerId) it.copy(inputs = it.inputs + (side to com.abrah.nightmare.Source(id))) else it } +
                        com.abrah.nightmare.Node(id, "core.image", params = mapOf("uri" to uri))),
                    positions = workflow.positions + (id to place),
                ),
                message = null,
            )
        }
        val port = referencePorts(samplerId, types).firstOrNull { sampler.inputs[it] == null } ?: return this
        val id = workflow.graph.freeId(if (port == com.abrah.nightmare.SnapRef.SECOND) "image" else "reference")
        val second = port == com.abrah.nightmare.SnapRef.SECOND
        val picture = uri.ifBlank { setAside[samplerId].takeIf { second }.orEmpty() }
        val node = com.abrah.nightmare.Node(id, "core.image", params = mapOf("uri" to picture))
        val at = workflow.positions[samplerId]?.let { Pt(it.x - 320f, it.y + 260f + 120f * referencePorts(samplerId, types).indexOf(port)) }
            ?: Pt(0f, 0f)
        // ⚠ A picture of its own comes without the crop made on the one before it.
        // ⚠ Audit A08-4: the first port's too. Only the second's was dropped.
        val firstPort = referencePorts(samplerId, types).firstOrNull()
        val params = when {
            uri.isBlank() -> sampler.params
            second -> sampler.params - com.abrah.nightmare.SnapRef.CROP2.toSet()
            port == firstPort -> sampler.params - com.abrah.nightmare.SnapRef.cropParams(port).toSet()
            else -> sampler.params
        }
        val wired = sampler.copy(inputs = sampler.inputs + (port to com.abrah.nightmare.Source(id)), params = params)
        return copy(
            workflow = workflow.copy(
                graph = workflow.graph.copy(nodes = workflow.graph.nodes.map { if (it.id == samplerId) wired else it } + node),
                positions = workflow.positions + (id to at),
            ),
            setAside = if (second) setAside - samplerId else setAside,
            message = null,
        )
    }

    /**
     * ⭐⭐ Several pictures picked at once on an image node (GitHub #107): the first is this node's; each other goes to
     * the next free reference of the sampler this node feeds ([addReference]), and once there is none, or this node
     * feeds no sampler with references, onto a new image node of its own under this one, unwired, for the person to
     * wire where they want.
     */
    fun placePictures(imageId: String, uris: List<String>, types: Map<String, NodeType>): CanvasState {
        if (uris.isEmpty() || workflow.graph.byId[imageId] == null) return this
        var s = setParam(imageId, "uri", uris.first())
        val sampler = s.workflow.graph.nodes.firstOrNull { n ->
            n.inputs.values.any { it.node == imageId } && s.referencePorts(n.id, types).isNotEmpty()
        }?.id
        val type = types["core.image"]
        val base = s.workflow.positions[imageId] ?: Pt(0f, 0f)
        var below = 0
        for (uri in uris.drop(1)) {
            val free = sampler != null &&
                s.referencePorts(sampler, types).any { s.workflow.graph.byId[sampler]?.inputs?.get(it) == null }
            if (free) {
                s = s.addReference(sampler!!, uri, types)
            } else if (type != null) {
                below++
                s = s.addNode(type, Pt(base.x, base.y + 300f * below))
                s = s.setParam(s.workflow.graph.nodes.last().id, "uri", uri)
            }
        }
        return s.copy(editing = editing)
    }

    /**
     * ⭐ The References row's x: the wire goes, and so does its image node when nothing else reads it. ⚠ The later
     * references move up a port, so images stay numbered 2, 3, 4 with no gap (a gap would hide a port in Advanced).
     */
    fun removeReference(samplerId: String, port: String, types: Map<String, NodeType>): CanvasState {
        val sampler = workflow.graph.byId[samplerId] ?: return this
        val src = sampler.inputs[port]?.node ?: return this
        // ⚠ A side of a 3D object is that side: no other moves up into its place.
        val ports = if (com.abrah.nightmare.three.ObjectNode.side(port) != null && sampler.type == com.abrah.nightmare.three.ObjectNode.name) listOf(port) else referencePorts(samplerId, types)
        val kept = ports.filter { it != port }.mapNotNull { sampler.inputs[it] }
        val restacked = sampler.inputs - ports.toSet() + ports.zip(kept).toMap()
        // ⚠⚠ Audit A08-4 + A03-10: a crop is of ONE picture. The restack put another picture on the port and the crop
        // stayed: the next reference was sent cut where the removed one's face was. The first port's crop goes when
        // its picture is no longer the one it was; the second's when ANOTHER picture took its place (removed with
        // nothing after it, its crop waits with the picture set aside, as before). ⚠ Only these two ports have a crop
        // ([com.abrah.nightmare.SnapRef.cropParams] answers the first port's names for the others): removing image 4
        // must not touch image 2's.
        val first = ports.firstOrNull()
        val second = com.abrah.nightmare.SnapRef.SECOND
        val stale = buildList {
            if (first != null && first != second && restacked[first]?.node != sampler.inputs[first]?.node) addAll(com.abrah.nightmare.SnapRef.cropParams(first))
            if (restacked[second] != null && restacked[second]?.node != sampler.inputs[second]?.node) addAll(com.abrah.nightmare.SnapRef.CROP2)
        }.toSet()
        val graph = workflow.graph.copy(nodes = workflow.graph.nodes.map { if (it.id == samplerId) sampler.copy(inputs = restacked, params = sampler.params - stale) else it })
        val orphan = graph.nodes.none { n -> n.inputs.values.any { it.node == src } } && graph.byId[src]?.type == "core.image"
        val next = copy(workflow = workflow.copy(graph = graph), message = null)
        if (!orphan) return next
        val picture = graph.byId[src]?.params?.get("uri").orEmpty()
        val aside = if (port == com.abrah.nightmare.SnapRef.SECOND && picture.isNotBlank()) setAside + (samplerId to picture) else setAside
        return next.removeNode(src).copy(setAside = aside)
    }

    /**
     * Pinch. [focus] is the midpoint between the fingers, in screen space.
     *
     * ⚠ Refused rather than clamped when [zoomLocked]. The gesture layer still
     * reports the pinch and still applies its pan, so two fingers on a locked
     * canvas move it without resizing it -- which is the point of the lock.
     */
    fun zoom(focus: Pt, factor: Float) =
        if (zoomLocked) moving() else moving().copy(viewport = viewport.zoomedAround(focus, factor))

    /**
     * Move the viewport by [screenDelta].
     *
     * ⚠⚠ Here rather than in `CanvasGestures`, and that is a fix as much as a
     * feature: the two-finger branch of the gesture loop called `viewport.panned`
     * itself, which put a DECISION in the one file whose whole rule is that it
     * makes none -- so the lock would have applied to one-finger panning and
     * silently not to two.
     */
    fun pan(screenDelta: Pt) =
        if (panLocked) moving() else moving().copy(viewport = viewport.panned(screenDelta))

    /**
     * ⚠⚠ A pan or a pinch is no longer a tap, LOCK OR NO LOCK.
     *
     * Marked here rather than in `drag`, because the pinch branch of the gesture
     * loop calls [pan] and [zoom] directly -- and marked even when the lock
     * refuses the movement, or locking the view would turn every two-finger
     * gesture back into a tap that clears the selection.
     */
    /**
     * ⭐ A SECOND finger arrived: whatever the first one started is now a pinch. ⚠⚠ A node drag, a wire or a
     * resize left as it was would end as a TAP on release (the inspector or the picker opened mid-pinch), fire
     * the long press (multi-select), or connect a wire at the centroid. A moved pan does none of those.
     */
    fun pinched(): CanvasState =
        if (gesture is Gesture.Idle || (gesture as? Gesture.Panning)?.moved == true) this
        else ((gesture as? Gesture.DraggingNode)?.let(::broughtBack) ?: this).copy(gesture = Gesture.Panning(moved = true))

    /** ⭐ A drag that ended where it began has moved nothing: no card keeps the place it was only seen at ([slid]). */
    private fun broughtBack(g: Gesture.DraggingNode): CanvasState {
        val from = g.from ?: return this
        val at = workflow.positions[g.id] ?: return this
        if (kotlin.math.hypot(at.x - from.seen.x, at.y - from.seen.y) > 1f) return this
        return copy(
            workflow = workflow.copy(positions = workflow.positions - from.put.keys + from.put.mapNotNull { (id, p) -> p?.takeIf { id in workflow.graph.byId }?.let { id to it } }),
            held = from.held,
        )
    }

    private fun moving(): CanvasState {
        val g = gesture
        return if (g is Gesture.Panning && !g.moved) copy(gesture = g.copy(moved = true)) else this
    }

    /**
     * ⚠ Clears the refusal with it: that message was about the last gesture.
     *
     * ⚠⚠ It deliberately does NOT announce itself in the message strip. That
     * strip is where a refusal lives -- "that would make a loop" -- so a notice
     * in it reads as something having gone wrong, and this went right. The
     * control says what it is instead: the run bar's readout writes "locked" and
     * turns the selection colour, which is state you can see rather than a
     * sentence that scrolls away.
     */
    fun toggleZoomLock() = copy(zoomLocked = !zoomLocked, message = null)

    /** ⚠ Same reasoning as [toggleZoomLock]: the control shows its own state. */
    fun togglePanLock() = copy(panLocked = !panLocked, message = null)

    /** Where the canvas is and how it is held, for the workflow file. */
    val savedView: SavedView
        get() = SavedView(viewport.offset, viewport.scale, zoomLocked, panLocked)

    /**
     * Restore a saved view, or start fresh when there is none.
     *
     * ⚠ A file written before views were saved gets the DEFAULT viewport rather
     * than whatever the user was looking at, because the alternative is what the
     * saved view exists to fix.
     */
    fun withView(view: SavedView?) = copy(
        viewport = view?.let { Viewport(it.offset, it.scale) } ?: fitted(),
        zoomLocked = view?.zoomLocked ?: false,
        panLocked = view?.panLocked ?: false,
        // ⭐ A flow arriving: Advanced frames it on first show ([framedIn]).
        framePending = true,
    )

    /**
     * ⭐⭐ A viewport that FRAMES the graph, for a flow that recorded none.
     *
     * ⚠⚠ [withView] used to hand back a default [Viewport] here, on the
     * stated assumption that "a recipe's nodes are laid out near the origin".
     * That stopped being true the moment the recipes went diagonal so their
     * wires could run forward (`Workflows.diagonal`): an eight-node inpaint is
     * ~1470 units wide, and a default viewport opened it showing the first two
     * nodes and a lot of grid.
     *
     * ⚠ Width only. A phone canvas scrolls vertically without complaint — that
     * is the gesture people already make — but a node off the RIGHT edge is one
     * nobody knows is there. ⇒ Fit the width, leave the top where it is.
     *
     * ⚠ Clamped to [CANVAS_FAR_ZOOM]..1, farther is a pinch's own choice (GitHub #258), and never zoomed
     * IN: a two-node graph magnified to fill the screen looks broken.
     */
    private fun fitted(): Viewport {
        val pts = workflow.positions.values
        if (pts.isEmpty()) return Viewport()
        // ⚠⚠ [Sizes.PROSE_NODE_WIDTH], not [Sizes.NODE_WIDTH]. The right-most
        // node in every recipe is the OUTPUT, and an output is 380 wide since
        // 2026-09-15 — measuring it at 190 left the last node half off-screen,
        // which is the exact failure this function exists to prevent.
        val widest = pts.maxOf { it.x } + Sizes.PROSE_NODE_WIDTH
        val scale = ((REFERENCE_WIDTH - REFERENCE_MARGIN) / widest).coerceIn(CANVAS_FAR_ZOOM, 1f)
        // ⚠⚠ **Offset stays ZERO, and clearing the top bar is the LAYOUT's job**
        // (`Workflows.TOP`). It is tempting to push the graph down by an offset
        // here; it cannot be done correctly, because `Viewport.offset` is in
        // device PIXELS while everything else in this class is dp —
        // `forDevice` scales `scale` and leaves `offset` alone — and this class
        // cannot see the density. A recipe's `TOP` is in world units, so
        // `TOP * scale` is a dp clearance on every device: the density cancels.
        return Viewport(Pt(0f, 0f), scale)
    }

    private companion object {
        /** ⭐ What [resetSamplerDefaults] leaves: picked, not tuned. */
        val SAMPLER_CHOICES = setOf(
            "model", "seed", com.abrah.nightmare.SdSampler.LORAS, "width", "height", "aspect",
            com.abrah.nightmare.MaskNode.OPS,
            // ⚠ The framing with them: the declared 0, 0, 1, 1 pressed the whole photo into the render's shape.
            "x", "y", "w", "h",
            // ⚠ …and Allow padding, which says what a frame past the photo means.
            com.abrah.nightmare.SdSampler.ALLOW_PAD,
        )

        /**
         * ⚠⚠ A REFERENCE width in world units, not the real viewport — this
         * class is Compose-free and unit-tested, so it cannot measure the
         * screen. It is a phone's short edge in dp — and world units ARE dp
         * (`Viewport.forDevice`), so the two are directly comparable.
         *
         * ⚠⚠ It said **1100** until 2026-09-15, which is not any phone's
         * short edge and made this function a no-op: every recipe came out at
         * scale ~0.75 or clamped to 1, and a four-node flow 1600 units wide
         * was drawn 1200dp wide on a 411dp screen. The user had to pinch out
         * by hand every time a flow was opened, and that is what "all nodes
         * fit on the screen" was asking for.
         *
         * ⚠⚠⚠ **360, not this phone's 411**, and that is the second
         * correction of the same day — *"i fking told u it shd fit screen"*.
         * 411dp is the S25 Ultra at its DEFAULT display size; Android's screen
         * -zoom setting raises the density, which lowers the dp width, and a
         * fit computed against the developer's own untouched phone overflows
         * on anybody who made their UI bigger. 360 is the long-standing
         * baseline width and covers that. ⚠ A wider screen gets more margin
         * than it needed, which is the harmless direction to be wrong in; a
         * narrower one loses a node off the edge, which is not.
         */
        const val REFERENCE_WIDTH = 360f

        /**
         * ⚠ A margin in the same dp, subtracted before the fit rather than
         * added to the content — so it is a real gap on screen and not a few
         * world units that shrink with everything else.
         */
        const val REFERENCE_MARGIN = 32f

        /** ⚠ The gap [framedIn] leaves round the graph, in dp. */
        const val FRAME_MARGIN_DP = 16f

        /**
         * ⚠ How far a clone lands from its original, in world units. Enough
         * that the copy reads as a second node; small enough that it is still
         * obviously beside the one it came from.
         */
        const val CLONE_OFFSET = 40f
    }

    /**
     * The single selected node, when there is exactly one.
     *
     * ⚠ For the callers that genuinely mean "the one node" — the inspector, the
     * old golden states. A multi-selection deliberately answers null rather than
     * picking a member.
     */
    val selected: String? get() = selection.singleOrNull()

    /** What the canvas should draw as a wire in flight, if any. */
    val pending: PendingWire?
        get() = (gesture as? Gesture.DraggingWire)?.let { PendingWire(it.from, it.to, it.error) }
}


