package com.abrah.nightmare.canvas

/**
 * ⭐ What a run leaves beside where node [id] ran ([Result.ranOn]), kept with the picture: what makes it other than asked
 * ([com.abrah.nightmare.NodeCtx.note]), one a line, and the score a song was sung from.
 */
object ResultNotes {
    fun mark(id: String): String = "$id#notes"
    fun scoreMark(id: String): String = "$id#score"

    /** ⚠ No node's: the model another program's picture was made with, "" when it did not say. Its flow names the one selected here. */
    const val MADE_WITH = "#made with"

    /** ⭐ [MADE_WITH] of [r], also for one imported before 1.6.494: only such an item has a version and neither an image id nor a time. Null: made by its flow. */
    fun madeWith(r: Result): String? = r.ranOn[MADE_WITH]
        ?: r.model.orEmpty().takeIf { r.imageId == null && r.version != null && r.times.isEmpty() && r.ranOn.isEmpty() }

    fun of(ranOn: Map<String, String>, ids: Collection<String>): List<String> =
        ids.flatMap { ranOn[mark(it)]?.lines().orEmpty() }.filter { it.isNotBlank() }.distinct()

    /** The first letter raised: a node's own words begin small. */
    fun shown(note: String): String = note.trim().replaceFirstChar { it.uppercase() }
}
