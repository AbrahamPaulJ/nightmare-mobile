package com.abrah.nightmare.canvas

/** ⭐ The gap a slid card keeps to the card above it, world units, or the smaller one it had. */
private const val SLIDE_GAP = 16f

/**
 * ⭐ A card dragged while texts are larger: it stays where it was let go, on the cards [over] it lay on there, and only a card that
 * grows over it afterwards moves it. ⚠ [at] is the place it speaks for: moved or arranged since, the card is an ordinary one again.
 */
data class HeldCard(val at: Pt, val over: Set<String>)

/**
 * ⭐⭐ "Slide covered cards down" (the user, 2026-12-31): a larger text makes a prompt card taller, as the empty frame or the picture makes an
 * output, and the cards under it are DRAWN lower,
 * just enough to be clear. Pure, and only for [layout]: the drawing, the wires, the taps and the opening view all read these places, and the
 * flow and its file never hold them, so with smaller text a card is back where it was put. ⚠ But for a drag ([takenUp]).
 *
 * What a card does is decided by how the two stood at the smallest text ([NodeBox.plainHeight]):
 * - clear of the one above: once covered it goes down by what is missing and the gap they had, at most [SLIDE_GAP];
 * - covered by the TEXT of the one above: it goes down as far as that one grew, so it is covered no more than before. ⚠ Without this a card
 *   that had slid down while a prompt was typed jumped back up, under it, at the letter that covered it at the smallest text too;
 * - lying on the card itself, whatever it says: stacked on purpose, and it goes only where that one goes.
 *
 * ⚠ From top to bottom by the places the cards were PUT, so typing never changes who pushes whom.
 */
internal fun slid(boxes: List<NodeBox>, held: Map<String, HeldCard> = emptyMap()): List<NodeBox> {
    if (boxes.none { it.height > it.plainHeight }) return boxes
    val push = HashMap<String, Float>()
    val above = ArrayList<NodeBox>()
    for (b in boxes.sortedWith(compareBy({ it.topLeft.y }, { it.topLeft.x }, { it.id }))) {
        val top = b.topLeft.y
        val hold = held[b.id]?.takeIf { it.at == b.topLeft }
        push[b.id] = above.maxOfOrNull { a ->
            if (a.right <= b.topLeft.x || b.right <= a.topLeft.x) return@maxOfOrNull 0f
            val went = push.getValue(a.id)
            if (hold != null && (a.id in hold.over || a.bottom + went <= top || a.topLeft.y + went >= b.bottom)) return@maxOfOrNull 0f
            val gap = top - (a.topLeft.y + a.plainHeight)
            when {
                gap >= 0f -> (a.bottom + went - top).let { if (it > 0f) it + minOf(gap, SLIDE_GAP) else 0f }
                top >= a.topLeft.y + a.emptyHeight -> went + a.height - a.plainHeight
                else -> went
            }
        } ?: 0f
        above += b
    }
    return boxes.map { b -> push.getValue(b.id).let { if (it == 0f) b else b.copy(topLeft = Pt(b.topLeft.x, b.topLeft.y + it)) } }
}

/**
 * ⭐ The cards of [seen] whose place becomes the one they are seen at when [ids] are dragged: those of them that were drawn lower than they
 * were put, and what is drawn lower under those. ⚠⚠ Without the second half the card under a dragged one kept its old place, which the
 * dragged card's new one now lay on: it jumped up beneath it at the first unit, and the flow was saved with one on the other.
 */
internal fun takenUp(workflow: Workflow, seen: List<NodeBox>, ids: Set<String>): List<NodeBox> {
    val out = ArrayList<NodeBox>()
    fun put(b: NodeBox) = workflow.positions.getValue(b.id)
    val lower = seen.filter { b -> workflow.positions[b.id].let { it != null && it != b.topLeft } }
    for (b in lower.sortedWith(compareBy({ put(it).y }, { put(it).x }, { it.id }))) {
        if (b.id in ids || out.any { it.topLeft.x < b.right && b.topLeft.x < it.right }) out += b
    }
    return out
}

/** ⭐ [ids] as cards held where they are in [workflow]: laid out with [lay], each on the cards it lies on there. */
internal fun heldAt(workflow: Workflow, ids: Set<String>, lay: (Map<String, HeldCard>) -> List<NodeBox>): Map<String, HeldCard> {
    val all = workflow.graph.nodes.map { it.id }.toSet()
    val places = ids.mapNotNull { id -> workflow.positions[id]?.let { id to it } }
    val seen = lay(places.associate { (id, at) -> id to HeldCard(at, all) })
    return places.associate { (id, at) ->
        val b = seen.firstOrNull { it.id == id }
        id to HeldCard(at, if (b == null) emptySet() else seen.filter { it.id != id && it.covers(b) }.map { it.id }.toSet())
    }
}

/** ⭐ Whether two cards lie on each other as they are drawn. */
internal fun NodeBox.covers(b: NodeBox): Boolean =
    topLeft.x < b.right && b.topLeft.x < right && topLeft.y < b.bottom && b.topLeft.y < bottom
