package com.abrah.nightmare.canvas

/**
 * ⭐ What a run leaves beside where node [id] ran ([Result.ranOn]), kept with the picture: what makes it other than asked
 * ([com.abrah.nightmare.NodeCtx.note]), one a line, and the score a song was sung from.
 */
object ResultNotes {
    fun mark(id: String): String = "$id#notes"
    fun scoreMark(id: String): String = "$id#score"

    fun of(ranOn: Map<String, String>, ids: Collection<String>): List<String> =
        ids.flatMap { ranOn[mark(it)]?.lines().orEmpty() }.filter { it.isNotBlank() }.distinct()

    /** The first letter raised: a node's own words begin small. */
    fun shown(note: String): String = note.trim().replaceFirstChar { it.uppercase() }
}
