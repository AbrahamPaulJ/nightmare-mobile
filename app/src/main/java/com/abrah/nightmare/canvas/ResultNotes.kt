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

    /** ⭐ No node's: the chip that drew it ([com.abrah.nightmare.DeviceProbe.Caps.name]). ⚠ Kept with the picture: read later, another phone would name its own. */
    const val CHIP = "#chip"

    /** ⭐ …and the phone it is in, for the PNG's text. */
    const val DEVICE = "#device"

    /** ⚠ "Did not say", as it is kept: [ResultsStore.read] drops an empty note. */
    private const val UNSAID = "?"

    /** ⭐ [MADE_WITH] for [model], null or "" when the picture named none. */
    fun says(model: String?): Pair<String, String> = MADE_WITH to model.orEmpty().ifBlank { UNSAID }

    /** ⭐ What [ranOn] says of it, "" for a picture that named none; null when it was made here. */
    fun madeWith(ranOn: Map<String, String>): String? = ranOn[MADE_WITH]?.let { if (it == UNSAID) "" else it }

    /** ⭐ [Result.ranOn] with [madeWith] in it, for what is made of [r]. */
    fun ranOnOf(r: Result): Map<String, String> = madeWith(r)?.let { r.ranOn + says(it) } ?: r.ranOn

    /** ⭐ [MADE_WITH] of [r], also for one imported before 1.6.494: only such an item has a version and neither an image id nor a time. Null: made by its flow. */
    fun madeWith(r: Result): String? = madeWith(r.ranOn)
        ?: r.model.orEmpty().takeIf { r.imageId == null && r.version != null && r.times.isEmpty() && r.ranOn.isEmpty() }

    fun of(ranOn: Map<String, String>, ids: Collection<String>): List<String> =
        ids.flatMap { ranOn[mark(it)]?.lines().orEmpty() }.filter { it.isNotBlank() }.distinct()

    /** The first letter raised: a node's own words begin small. */
    fun shown(note: String): String = note.trim().replaceFirstChar { it.uppercase() }
}
