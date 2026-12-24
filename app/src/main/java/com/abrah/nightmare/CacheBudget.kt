package com.abrah.nightmare

/**
 * ⚠ The Results viewer's bytes bound beside its count: upscaled results decode at 2048² (16.8 MB),
 * so twelve were ~200 MB. 96 MB still holds the pager's picture and its neighbours with room to swipe back.
 */
internal const val FULL_IMAGE_BYTES = 96L shl 20

/**
 * ⭐ Recency order and a byte total for a picture cache whose map lives elsewhere (a Compose state
 * map, so its writes still recompose). Bounded by count AND bytes: a count alone let twelve
 * 2048 px results (16.8 MB each) pin about 200 MB of native memory the next render needed.
 * ⚠ Not thread safe: every call comes from the main thread, like the map it shadows.
 */
internal class CacheBudget(private val maxCount: Int, private val maxBytes: Long) {
    private val order = ArrayDeque<String>()
    private val sizes = HashMap<String, Long>()

    var bytes = 0L
        private set

    val size: Int get() = order.size

    /** This id is the most recently used now. */
    fun touch(id: String) {
        if (order.remove(id)) order.addLast(id)
    }

    /**
     * Adds [id] of [bytes] and returns the ids to drop from the map, oldest first. The new entry
     * always stays, even alone over the budget: the picture on screen is never evicted for itself.
     */
    fun add(id: String, bytes: Long): List<String> {
        remove(id)
        val drop = ArrayList<String>()
        while (order.isNotEmpty() && (order.size >= maxCount || this.bytes + bytes > maxBytes)) {
            val oldest = order.removeFirst()
            this.bytes -= sizes.remove(oldest) ?: 0L
            drop += oldest
        }
        order.addLast(id)
        sizes[id] = bytes
        this.bytes += bytes
        return drop
    }

    fun remove(id: String) {
        if (order.remove(id)) this.bytes -= sizes.remove(id) ?: 0L
    }

    fun clear() {
        order.clear()
        sizes.clear()
        bytes = 0L
    }
}
