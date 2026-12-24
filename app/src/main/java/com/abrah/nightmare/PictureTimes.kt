package com.abrah.nightmare

/**
 * ⭐ What one finished picture costs between the engine's last output and the canvas, in ms, for the full log only
 * ([RunFacts.Snapshot.pictureTimes]). A null was not measured and is left out of the words.
 *
 * ⚠ [packMs] and [sendMs] are the backend's own lines; the rest is this app's clock, from [arrivedNanos] on.
 * ⚠ Reading the answer's text off the socket is in no step of the app's: only the backend's [sendMs] shows some of it, and
 * plain pixels are more text than a PNG. Compare two routes by the whole run's time, not by these steps alone.
 */
class PictureTimes {
    var width = 0
    var height = 0
    /** The PNG (none for plain pixels, [RawPicture]) and its base64, in the backend. */
    var packMs: Long? = null
    /** The answer written to the socket. */
    var sendMs: Long? = null
    /** When the app held the whole answer. 0 = it never came. */
    var arrivedNanos = 0L
    /** JSON and base64 back to PNG bytes. */
    var unpackMs: Long? = null
    /** The small decode that looks for a picture of one colour. */
    var checkMs: Long? = null
    /** The PNG, or the plain pixels, made a bitmap. */
    var decodeMs: Long? = null
    /** The family's own clean-up of the pixels and the picture store. */
    var storeMs: Long? = null
    /** From [arrivedNanos] until the canvas held it. ⚠ Holds whatever nodes ran in between. */
    var shownMs: Long? = null

    fun words(): String? {
        if (arrivedNanos == 0L) return null
        val steps = listOf(
            "packed" to packMs, "sent" to sendMs, "unpacked" to unpackMs, "checked" to checkMs,
            "decoded" to decodeMs, "stored" to storeMs, "on the canvas, from its arrival" to shownMs,
        ).mapNotNull { (name, ms) -> ms?.let { "$name $it ms" } }
        val size = if (width > 0) "${width}x$height: " else ""
        return size + steps.joinToString(", ")
    }
}
