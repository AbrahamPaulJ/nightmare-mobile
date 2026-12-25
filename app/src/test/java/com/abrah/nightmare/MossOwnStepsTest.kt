package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ A MOSS node without a step count of its own ([ownDefault]). */
@RunWith(RobolectricTestRunner::class)
class MossOwnStepsTest {
    /** ⚠ With SDXL selected the type's own default is SFT's 6, and Turbo without a number of its own took it, over the API too. */
    @Test
    fun aNodeWithoutStepsTakesItsOwnModels() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val was = SelectedModel.id
        try {
            for (selected in listOf("sdxl_illustrious", HexAnima.MOSS_ID, "moss_image_turbo")) {
                SelectedModel.set(app, selected)
                assertEquals(selected, SelectedModel.id)
                for (type in listOf(SdSampler.MOSS, SdSampler.MOSS_INPAINT)) for ((model, steps) in listOf(
                    "moss_image_turbo" to "8", "moss_image_base" to "8", "moss_image_4step" to "4", HexAnima.MOSS_ID to "6", "an import that is gone" to "8",
                )) {
                    val n = Node("generate", type.name, params = mapOf("model" to model))
                    assertEquals("$model, $selected selected", steps, type.effectiveParams(n)["steps"])
                    assertEquals("shown: $model, $selected selected", steps, HexMossKnobs.capped(n, type.widgets).first { it.name == "steps" }.default)
                    assertEquals("a number of its own", "7", type.effectiveParams(n.copy(params = n.params + ("steps" to "7")))["steps"])
                }
            }
        } finally { SelectedModel.set(app, was) }
    }
}
