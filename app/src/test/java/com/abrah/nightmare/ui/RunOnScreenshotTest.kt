package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.CustomModels
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.DitGpu
import com.abrah.nightmare.DitRoute
import com.abrah.nightmare.Family
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.RunOn
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ The Run on dialog's rows ([RunOnContent]): Auto says what it picks here, a pick this phone cannot do is dimmed
 * with the reason. ⚠ The rows, not [RunOnDialog]: an AlertDialog is a window Roborazzi cannot reach.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class RunOnScreenshotTest {

    private val s8g4 = DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = "SM8735", ramBytes = 11L shl 30)

    @After
    fun reset() { DitGpu.openClForTest = null; DitRoute.int8ForTest = null }

    private fun shoot(name: String, spec: ModelSpec, pick: RunOn, caps: DeviceProbe.Caps = s8g4, full: Boolean = false) {
        DitGpu.openClForTest = true
        captureRoboImage(filePath = com.abrah.nightmare.goldenPath(this, name)) {
            NightmareTheme(darkTheme = true) {
                Surface { RunOnContent(spec, caps, pick, full, Modifier.padding(16.dp), onDecoder = {}) {} }
            }
        }
    }

    /** ⭐ ACE-Step on an 8s chip: Auto and the CPU, in the same words. */
    @Test
    fun aceStepHasTwoRows() = captureRoboImage(filePath = com.abrah.nightmare.goldenPath(this, "run-on-music")) {
        NightmareTheme(darkTheme = true) { Surface { MusicRunOnContent(RunOn.AUTO, Modifier.padding(16.dp)) {} } }
    }

    /** A catalogue Klein 4B on an 8s Gen 4: every route offered. */
    @Test
    fun everyRouteOffered() = shoot("run-on-klein", ModelCatalog.byId("flux2_klein_4b")!!, RunOn.AUTO)

    /** ⭐ Qwen Turbo on an 8s Gen 4: under Run on, the decoder it uses there and the full one. */
    @Test
    fun theDecoderWhereThereIsASmallOne() = shoot("run-on-decoder", ModelCatalog.byId("qwen_image_2_1_turbo")!!, RunOn.AUTO)

    /** ⭐ INT8 on an 8 Elite: Auto says it is INT8 and how to get 16-bit, the NPU row that it is the 16-bit one. */
    @Test
    fun theInt8RowWhereItIsApproved() {
        DitRoute.int8ForTest = setOf(Family.MOSS)
        val elite = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11L shl 30)
        shoot("run-on-int8", ModelCatalog.byId("moss_image_4step")!!, RunOn.AUTO, elite)
    }

    /** ⭐ Wan 2.2 Turbo on an 8 Elite: Auto, which is INT8 there, the 16-bit NPU and INT8; no GPU, no CPU. */
    @Test
    fun wanHasThreeRowsOnAn8Elite() = shoot(
        "run-on-wan", ModelCatalog.WAN22, RunOn.AUTO,
        DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11L shl 30),
    )

    /** ⭐ A 16-bit Klein import on an 8 Elite: the INT8 row is dimmed and says what it needs. */
    @Test
    fun int8IsDimmedForA16BitFile() = shoot(
        "run-on-int8-16bit",
        ModelSpec(
            id = "my_klein", label = "My Klein", family = Family.FLUX2, backendType = ModelCatalog.KLEIN,
            builds = emptyList(), prompt = "", negative = "", isCustom = true, int8Helps = false,
            requiredFiles = listOf(ModelSpec.DIT_WEIGHTS, "llm.gguf", "vae.safetensors", "tokenizer.json"),
        ),
        RunOn.AUTO, DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 11L shl 30),
    )

    /** An fp8 MOSS import: no GGUF, so the GPU row is dimmed and says why. */
    @Test
    fun aGpuPickItCannotDoIsDimmed() = shoot(
        "run-on-dimmed",
        ModelSpec(
            id = "my_moss", label = "My MOSS", family = Family.MOSS, backendType = ModelCatalog.KLEIN,
            builds = emptyList(), prompt = "", negative = "", isCustom = true,
            requiredFiles = listOf(ModelSpec.DIT_WEIGHTS, "llm.gguf", "vae.safetensors", "tokenizer.json"),
        ),
        RunOn.CPU,
    )
}
