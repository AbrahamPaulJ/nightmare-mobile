package com.abrah.nightmare.vlm

import android.content.Context

/**
 * ⭐ What the Enhance window keeps (the user, 2026-12-21 and 2026-12-27, `docs/FLORENCE.md` §7): the person's own instructions
 * per model family, and which of the phone's prompt models writes. A plain tap on the sparkle uses both.
 */
internal object EnhanceSettings {
    private const val PREFS = "vlm"
    private const val TEXT = "enhance_text:"
    private const val MODEL = "enhance_model"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The person's own instructions for [family], or null while the built-in ones stand. */
    fun own(ctx: Context, family: PromptEnhance.Instructions): String? = prefs(ctx).getString(TEXT + family.name.lowercase(), null)

    /** ⚠ An empty text or the built-in one is not kept, so a later version's better built-in one reaches whoever changed nothing. */
    fun setOwn(ctx: Context, family: PromptEnhance.Instructions, text: String) {
        val key = TEXT + family.name.lowercase()
        val keep = text.isNotBlank() && text.trim() != PromptEnhance.builtIn(family)
        prefs(ctx).edit().apply { if (keep) putString(key, text) else remove(key) }.apply()
    }

    /** The model picked in the window, or null for the app's own order ([PromptSources.pick]). */
    fun model(ctx: Context): PromptSources.Kind? = PromptSources.kindNamed(prefs(ctx).getString(MODEL, null))

    fun setModel(ctx: Context, kind: PromptSources.Kind) = prefs(ctx).edit().putString(MODEL, kind.name).apply()
}
