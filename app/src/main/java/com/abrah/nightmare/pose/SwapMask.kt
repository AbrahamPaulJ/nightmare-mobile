package com.abrah.nightmare.pose

/**
 * ⭐ What a character swap makes of any mask: rounder, larger and without small holes, so the old character's edge is painted over too. The study's
 * `prep.py`, whose counts belong to exactly this shape (a rough finger mask failed 20 of 20).
 */
object SwapMask {
    private const val GROW = .05f
    private const val HOLE = .004

    /** ⭐⭐ A swap's mask from [mask], however it was made: larger all round by 5 % of the short side, IN PLACE of the node's own grow, never on top. ⚠ Pure. */
    fun grown(mask: BooleanArray, w: Int, h: Int): BooleanArray = filled(Masks.round(mask, w, h, (GROW * minOf(w, h)).toInt()), w, h)

    /** ⭐ A small hole (between an arm and the body) is painted too: the old background in it would keep the old outline. */
    internal fun filled(m: BooleanArray, w: Int, h: Int): BooleanArray {
        // ⚠ What touches the picture's edge is no hole. As OpenCV: the outside flows over sides only, a hole hangs together over corners too.
        val (id, sizes) = Masks.pieces(BooleanArray(m.size) { !m[it] }, w, h, corners = false)
        val open = BooleanArray(sizes.size)
        for (x in 0 until w) { open[id[x]] = true; open[id[(h - 1) * w + x]] = true }
        for (y in 0 until h) { open[id[y * w]] = true; open[id[y * w + w - 1]] = true }
        val (hole, area) = Masks.pieces(BooleanArray(m.size) { !m[it] && !open[id[it]] }, w, h, corners = true)
        return BooleanArray(m.size) { m[it] || (hole[it] != 0 && area[hole[it]] < HOLE * w * h) }
    }
}
