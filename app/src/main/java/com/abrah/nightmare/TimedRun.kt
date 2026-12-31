package com.abrah.nightmare

/**
 * ⭐⭐ Pictures one after another until a time is over (TG-095, Abraham 2026-12-31): the seed's batch by TIME, not by count. Stored as the
 * seed's own sweep ("45 min", [BatchParams.keyFor]), so a flow keeps it and it is never a second thing beside a count.
 * ⚠ Another knob armed beside it goes round and round until the time is over.
 */
internal object TimedRun {
    const val MOST = 180

    /** ⭐ From here on the window is red and wants its tick. */
    const val HOT = 60

    /** ⚠ What the phone keeps free: hours of pictures would fill it. */
    const val KEEP_FREE = 1L shl 30

    private val SPEC = Regex("^(\\d{1,3}) min$")

    fun specOf(minutes: Int) = "$minutes min"

    fun minutesOf(spec: String?): Int? = spec?.let { SPEC.find(it.trim()) }?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..MOST }

    /** ⭐ Single minutes up to an hour, then fives. */
    fun snapped(minutes: Int): Int = (if (minutes < HOT) minutes else minutes / 5 * 5).coerceIn(1, MOST)

    data class Set(val nodeId: String, val minutes: Int)

    /** ⭐ Whether [nodeType]'s seed can run by time: pictures only, a clip has its own hour. */
    fun fits(nodeType: String) = nodeType in IMAGE_SAMPLER_TYPES

    fun on(graph: Graph): Set? = graph.nodes.firstNotNullOfOrNull { n ->
        if (!fits(n.type)) null else minutesOf(BatchParams.armed(n, BatchParams.SEED))?.let { Set(n.id, it) }
    }

    /** ⭐ The time the person ticked "I have cooling" for. ⚠ In memory only and gone with the flow: one opened later asks again. */
    @Volatile var ticked: Set? = null

    /** ⭐ What Run has to ask first, or null. */
    fun asks(graph: Graph): Set? = on(graph)?.takeIf { it.minutes >= HOT && it != ticked }

    /** ⭐ One that goes. */
    data class Now(val startedAtMs: Long, val minutes: Int) {
        val endsAtMs: Long get() = startedAtMs + minutes * 60_000L

        /** Whole minutes gone, never past [minutes]: the last picture is finished. */
        fun gone(nowMs: Long): Int = ((nowMs - startedAtMs) / 60_000L).toInt().coerceIn(0, minutes)
    }
}
