package com.abrah.nightmare

import android.content.Context

/**
 * ⭐ Which decoder a DiT model turns its picture into pixels with, where the phone has a choice ([DitGpu.smallTae]): **Auto**, the small one,
 * or **Full**, the model's own on the CPU. Per model, beside [DitRoute]'s pick and kept the same way (Abraham, 2026-12-28).
 * It took the place of the "Fast decoder" switch: an "off" from before 1.6.268, forgotten under GPU, made a picture 405 s instead of 133 (TG-085).
 */
object DitDecoder {
    private const val PREFS = "decoder"

    @Volatile
    private var fulls: Set<String> = emptySet()

    fun load(context: Context) {
        fulls = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.filterValues { it == true }.keys.toSet()
    }

    fun full(id: String): Boolean = id in fulls

    fun set(context: Context, id: String, full: Boolean) {
        if (full(id) == full) return
        // ⚠ In no node's cache key, as [DitRoute.set]: a locked seed would show the other decoder's picture as "cached".
        RenderSettings.changed()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply { if (full) putBoolean(id, true) else remove(id) }.apply()
        fulls = if (full) fulls + id else fulls - id
    }
}
