package com.abrah.nightmare

import java.util.concurrent.atomic.AtomicInteger

/**
 * ⭐ Audit A03-2: settings a render reads that are NOT node params, so no cache key holds them: a model's fixed prompt
 * ([PromptPrefix]), the UltraFix values Hires fix uses ([UltraFix]) and the model behind an upscale button
 * ([Prefs.setUpscalerFor]). With the seed locked, a change to one gave back the old picture, "cached". Each writer calls
 * [changed]; the next run of every [HarnessOps] (the canvas's, the API's) then drops its node cache once.
 */
internal object RenderSettings {
    private val writes = AtomicInteger()
    val version: Int get() = writes.get()
    fun changed() { writes.incrementAndGet() }
}
