package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.MossModes
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The line under Steps and CFG: what a model made for few steps is made for, only while the slider says something else. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MadeForTest {
    private fun says(id: String, knob: String, v: String) = madeFor(ModelCatalog.byId(id)!!, knob, v)?.let { it.from to it.to }

    @Test
    fun onlyWhileTheNumberIsAnotherOne() {
        assertNull(says(MossModes.FOUR, "steps", "4"))
        assertEquals(4.0 to 4.0, says(MossModes.FOUR, "steps", "8"))
        assertNull(says(MossModes.FAST, "cfg", "1.0"))
        assertEquals(1.0 to 1.0, says(MossModes.FAST, "cfg", "3.0"))
        for (n in 6..8) assertNull("any of 6 to 8 is right", says(MossModes.SIX, "steps", "$n"))
        assertEquals(6.0 to 8.0, says(MossModes.SIX, "steps", "5"))
        assertEquals(8.0 to 8.0, says("krea2_turbo", "steps", "20"))
        assertNull("another knob", says("krea2_turbo", "seed", "20"))
        assertNull("no number yet", says("krea2_turbo", "steps", ""))
    }

    /** ⭐ A range from the maker's page, CFG over 1 too. */
    @Test
    fun theMakersRangeIsSilentInside() {
        val m = "sdxl_intorealism_ultra_v11"
        for (n in listOf("6", "10", "12")) assertNull(n, says(m, "steps", n))
        assertEquals(6.0 to 12.0, says(m, "steps", "25"))
        for (n in listOf("1.5", "2.0")) assertNull(n, says(m, "cfg", n))
        assertEquals(1.5 to 2.0, says(m, "cfg", "7.5"))
        assertEquals("one with DMD2, from its archive", 8.0 to 8.0, says("sdxl_juggernaut_dmd2", "steps", "25"))
        assertNull("its page allows 30 steps too", says("hyperspirev5", "steps", "30"))
        assertNull("no speed-up inside", says("realisianv6", "steps", "30"))
        // What the app sets by itself never gets the line.
        for (spec in ModelCatalog.builtIn) for ((k, v) in listOf("steps" to "${spec.steps}", "cfg" to "${spec.cfg}")) assertNull("${spec.id} $k", madeFor(spec, k, v))
    }

    /** ⚠ Where any number is a matter of taste nothing is said. */
    @Test
    fun ordinaryModelsAreLeftAlone() {
        for (id in listOf(MossModes.FULL, "qwen_image_2_1", "flux1_dev", "fibo2_dev", "absolutereality")) for ((k, v) in listOf("steps" to "3", "cfg" to "9")) assertNull("$id $k", says(id, k, v))
        assertNull(madeFor(null, "steps", "3"))
        assertNull("an import", madeFor(ModelCatalog.byId(MossModes.FOUR)!!.copy(isCustom = true), "steps", "9"))
    }

    private fun picture(name: String, scale: Float = 1f) = captureRoboImage(filePath = goldenPath(this, name)) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { NightmareTheme { Surface {
            Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for ((type, id, knob, v) in listOf(
                    listOf(SdSampler.MOSS.name, MossModes.FOUR, "steps", "4"), listOf(SdSampler.MOSS.name, MossModes.FOUR, "steps", "20"), listOf(SdSampler.MOSS.name, MossModes.FOUR, "cfg", "3.0"),
                    listOf(SdSampler.MOSS.name, MossModes.SIX, "steps", "4"), listOf(SdSampler.KREA2.name, "krea2_turbo", "steps", "20"),
                    listOf(SdSampler.SDXL.name, "sdxl_intorealism_ultra_v11", "cfg", "7.5"),
                )) Column {
                    SliderRow(NODE_TYPES.getValue(type).widgets.first { it.name == knob }, v, {})
                    madeFor(ModelCatalog.byId(id), knob, v)?.let { MadeForLine(it) }
                }
            }
        } } }
    }

    @Test @Config(qualifiers = "w412dp-h700dp-xxhdpi") fun lines() = picture("made-for")
    @Test @Config(qualifiers = "w320dp-h1000dp-xxhdpi") fun narrowAndLarge() = picture("made-for-w320-large", 1.5f)
    @Test @Config(qualifiers = "ru-w360dp-h800dp-xxhdpi") fun russian() = picture("made-for-ru")
    @Test @Config(qualifiers = "ja-w360dp-h800dp-xxhdpi") fun japanese() = picture("made-for-ja")
}
