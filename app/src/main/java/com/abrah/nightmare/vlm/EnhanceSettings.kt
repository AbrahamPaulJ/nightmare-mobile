package com.abrah.nightmare.vlm

import android.content.Context

/** ⭐ Which of the phone's prompt models Enhance runs on (`docs/FLORENCE.md` §7). What they are told: [PromptStore]. */
internal object EnhanceSettings {
    private const val PREFS = "vlm"
    private const val MODEL = "enhance_model"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The model picked in the window, or null for the app's own order ([PromptSources.pick]). */
    fun model(ctx: Context): PromptSources.Kind? = PromptSources.kindNamed(prefs(ctx).getString(MODEL, null))

    fun setModel(ctx: Context, kind: PromptSources.Kind) = prefs(ctx).edit().putString(MODEL, kind.name).apply()
}
