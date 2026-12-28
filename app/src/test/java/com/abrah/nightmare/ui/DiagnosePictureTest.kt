package com.abrah.nightmare.ui

import android.app.Application
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.BlankDiagnosis
import com.abrah.nightmare.BlankDiagnosis.Depth
import com.abrah.nightmare.HarnessViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ Diagnose on a picture: how much of it to run, and a Cancel that keeps what is done. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class DiagnosePictureTest {

    /** ⚠ Caps a leaked test's wait at 5 s: `com.abrah.nightmare.FastIdle`. */
    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private fun offer(ms: Long? = 41_000, onStart: (Depth) -> Unit = {}) =
        DiagnoseOffer(mapOf(Depth.SPEED to 1, Depth.QUICK to 5, Depth.FULL to 18), ms, onStart)

    private fun shoot(name: String, dark: Boolean) {
        rule.setContent { NightmareTheme(darkTheme = dark) { Surface { DiagnosePictureContent(offer(), Depth.QUICK, Modifier.padding(16.dp)) {} } } }
        rule.onRoot().captureRoboImage(com.abrah.nightmare.goldenPath(this, name))
    }

    @Test
    fun choices() = shoot("diagnose_picture", dark = true)

    @Test
    fun choicesInLight() = shoot("diagnose_picture_light", dark = false)

    @Test
    @Config(qualifiers = "ru-w320dp-h891dp-xhdpi")
    fun choicesInRussianOnANarrowPhone() = shoot("diagnose_picture_ru_narrow", dark = true)

    /** ⚠ Quick is what the button starts when nothing was touched; a pick changes it. */
    @Test
    fun quickIsTheDefaultAndAPickCounts() {
        val started = mutableListOf<Depth>()
        rule.setContent { NightmareTheme(darkTheme = true) { DiagnosePictureDialog(offer(), {}) { started += it } } }
        rule.onAllNodesWithText("Diagnose")[1].performClick()
        rule.onNodeWithText("Speed check").performClick()
        rule.onAllNodesWithText("Diagnose")[1].performClick()
        assertEquals(listOf(Depth.QUICK, Depth.SPEED), started)
    }

    /** ⭐ Cancel after the first render opens the report with its times; before it there is nothing to show. */
    @Test
    fun cancelKeepsWhatIsDone() {
        val vm = HarnessViewModel(ApplicationProvider.getApplicationContext<Application>())
        vm.diagnosisForTest(1, 18)
        vm.cancelDiagnose()
        assertNull(vm.diagnosis)

        vm.diagnosisForTest(2, 18)
        vm.keepDiagnosis(
            BlankDiagnosis.PictureRun(listOf(BlankDiagnosis.PictureRow(1, "as shipped", 41_000, null, null)), listOf("NPU time by op: 11.5 s")),
            "MOSS-Image", "seed 42", 18,
        )
        vm.cancelDiagnose()
        val report = vm.diagnosis?.report.orEmpty()
        assertTrue(report, "picture diagnosis (1 of 18 legs): MOSS-Image" in report && "NPU time by op: 11.5 s" in report)
    }
}
