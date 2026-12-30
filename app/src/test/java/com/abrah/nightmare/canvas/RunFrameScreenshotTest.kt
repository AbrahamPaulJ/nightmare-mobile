package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.drawGolden
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The run as its picture's frame, log filling it (2026-10-10) — a 3:4 render mid-run. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class RunFrameScreenshotTest {
    /**
     * A run begun 102 ms before the frame first reads the clock. ⚠ Not a fixed start: the test clock moves with every frame that is
     * waited for, and a busy PC waited for one more, so the picture said 103ms (2026-12-29).
     */
    @androidx.compose.runtime.Composable
    private fun started(): Long = androidx.compose.runtime.remember {
        val clock = android.os.SystemClock.elapsedRealtime()
        check(clock > 102L) { "the test clock is at $clock ms, too early for this start" }
        clock - 102L
    }

    @Test
    fun midRun() = drawGolden(filePath = goldenPath(this, "run-frame")) {
        NightmareTheme(darkTheme = true) {
            Surface {
                RunFrame(
                    RunLogState(
                        lines = listOf(
                            RunLine("prompt", "ran 2ms"),
                            // ⭐ The line every model opens with ([com.abrah.nightmare.RunFacts]), at its longest: it wraps, never cuts.
                            RunLine("n2", "Krea 2 Turbo · NPU INT8 · 1024x1360 · 8 steps · cfg 1 · euler · seed 1312268168 · LoRA detail 0.8"),
                            RunLine("n2", "rendering"),
                        ),
                        now = "Text to image",
                        step = 9 to 22,
                        startedAtMs = started(),
                    ),
                    aspect = 3f / 4f,
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    fullLogOnTap = false,
                    fraction = 0.5f,
                )
            }
        }
    }

    /** ⭐ A song mid-run (walkthrough 1.6.424, item 10): Flash's lines are ACE-Step's, with none of its engine's. */
    @Test
    fun midSong() = drawGolden(filePath = goldenPath(this, "run-frame-song")) {
        NightmareTheme(darkTheme = true) {
            Surface {
                RunFrame(
                    RunLogState(
                        lines = listOf(
                            RunLine("music", "ACE-Music V1 Flash · NPU · 30 s · 15 steps · seed 42 · reads the text on the CPU"),
                            RunLine("music", "read the description in 6.7 s"),
                            RunLine("music", "wrote the melody in 35.6 s"),
                        ),
                        now = "Music", step = 9 to 15, phase = "composing", startedAtMs = started(),
                    ),
                    aspect = 1f,
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    fullLogOnTap = false,
                    fraction = 0.66f,
                )
            }
        }
    }

    /** ⭐ The melody's count on a 360 dp phone, whole beside the clock: Russian is the longest, at a large font too. */
    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
    fun melodyInRussian() = melody("run-frame-melody-ru", 1f)

    @Test
    @Config(qualifiers = "ru-w360dp-h640dp-xxhdpi")
    fun melodyInRussianLargeFont() = melody("run-frame-melody-ru-large", 1.5f)

    @Test
    @Config(qualifiers = "ja-w360dp-h640dp-xxhdpi")
    fun melodyInJapanese() = melody("run-frame-melody-ja", 1f)

    private fun melody(golden: String, font: Float) = drawGolden(filePath = goldenPath(this, golden)) {
        val density = androidx.compose.ui.platform.LocalDensity.current.density
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density, font),
        ) {
            NightmareTheme(darkTheme = true) {
                Surface {
                    RunFrame(
                        RunLogState(
                            lines = listOf(RunLine("music", "ACE-Music V1 Flash · NPU · 60 s · 15 steps · seed 42")),
                            now = "ACE-Music V1 Flash", step = 250 to 1500, phase = "writing the melody", startedAtMs = started(),
                        ),
                        aspect = 1f,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        fullLogOnTap = false,
                        fraction = 0.29f,
                    )
                }
            }
        }
    }

    /**
     * ⭐ A 1024x1024 DiT render at 3/4 with the engine's 128x128 projection come in: the picture fills the frame, the
     * run is one slim line under it (the 1.6.404 walkthrough: the frame hid it).
     */
    @Test
    fun midRunForming() = drawGolden(filePath = goldenPath(this, "run-frame-forming")) {
        NightmareTheme(darkTheme = true) {
            Surface {
                RunFrame(
                    RunLogState(
                        lines = listOf(RunLine("n2", "rendering")),
                        now = "generate",
                        step = 3 to 5,
                        askedSteps = 4,
                        startedAtMs = started(),
                    ),
                    aspect = 1f,
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    fullLogOnTap = false,
                    forming = projection(),
                )
            }
        }
    }

    /** ⭐ GitHub #212: every step done, the picture being decoded: the line says so instead of a percentage that stands still. */
    @Test
    fun midRunDecoding() = drawGolden(filePath = goldenPath(this, "run-frame-decoding")) {
        NightmareTheme(darkTheme = true) {
            Surface {
                RunFrame(
                    RunLogState(
                        lines = listOf(RunLine("n2", "rendering")),
                        now = "generate",
                        step = 4 to 5,
                        askedSteps = 4,
                        lastIsDecode = true,
                        startedAtMs = started(),
                    ),
                    aspect = 1f,
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    fullLogOnTap = false,
                    forming = projection(),
                )
            }
        }
    }

    /** A blurry 128x128 stand-in for a projection frame: a sky, a sun and a hill. */
    private fun projection(): androidx.compose.ui.graphics.ImageBitmap {
        val b = android.graphics.Bitmap.createBitmap(128, 128, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.shader = android.graphics.LinearGradient(0f, 0f, 0f, 128f, 0xFF3A6EA5.toInt(), 0xFFE8A87C.toInt(), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 128f, 128f, p)
        p.shader = null
        p.color = 0xFFFFE08A.toInt()
        c.drawCircle(84f, 46f, 16f, p)
        p.color = 0xFF2E5E3A.toInt()
        c.drawOval(-40f, 86f, 170f, 190f, p)
        return b.asImageBitmap()
    }
}

/** ⭐ The Output page's slot: a result, the run log, or the picture forming (never its 128x128 size as the render's). */
class OutputSlotTest {
    @Test fun idleShowsTheResult() = org.junit.Assert.assertEquals(OutputSlot.RESULT, outputSlot(running = false, previewLive = false))
    @Test fun runWithoutAFrameShowsTheLog() = org.junit.Assert.assertEquals(OutputSlot.RUN_LOG, outputSlot(running = true, previewLive = false))
    @Test fun runWithAFrameShowsItForming() = org.junit.Assert.assertEquals(OutputSlot.FORMING, outputSlot(running = true, previewLive = true))
    @Test fun aLeftoverFrameAfterTheRunIsAResult() = org.junit.Assert.assertEquals(OutputSlot.RESULT, outputSlot(running = false, previewLive = true))
    @Test fun liveIdsAreTold() {
        org.junit.Assert.assertTrue(isLiveFrame("${LIVE_FRAME_PREFIX}n2_123"))
        org.junit.Assert.assertFalse(isLiveFrame("img_42"))
        org.junit.Assert.assertFalse(isLiveFrame(null))
    }
}
