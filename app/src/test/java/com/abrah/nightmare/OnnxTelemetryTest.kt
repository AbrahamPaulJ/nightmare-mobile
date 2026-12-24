package com.abrah.nightmare

import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** ⭐⭐ Nothing of ONNX Runtime reports to Microsoft ([Onnx]): read from the MERGED manifest, where a library's own parts end up. */
@RunWith(RobolectricTestRunner::class)
class OnnxTelemetryTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test
    fun theLibrarysSenderIsNotInTheManifest() {
        val i = app.packageManager.getPackageInfo(
            app.packageName, PackageManager.GET_PROVIDERS or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS,
        )
        val parts = (i.providers.orEmpty().toList() + i.services.orEmpty() + i.receivers.orEmpty()).map { it.name }
        assertTrue("the merged manifest is what is read: $parts", parts.any { it.startsWith("androidx.") })
        assertEquals(emptyList<String>(), parts.filter { it.contains("onnxruntime", ignoreCase = true) || it.contains("telemetry", ignoreCase = true) })
    }

    @Test
    fun everyProcessTurnsItOffFirst() {
        assertEquals("the app's own class, made before anything else", NightmareApp::class.java, app.javaClass)
        val src = File("src/main/java/com/abrah/nightmare/NightmareApp.kt").readText()
        val attach = src.substringAfter("override fun attachBaseContext").substringAfter("{").trim()
        assertTrue("before the rest of the app: $attach", attach.startsWith("Onnx.telemetryOff()"))
    }

    @Test
    fun theSwitchIsTheirs() {
        val set = mutableMapOf<String, String>()
        Onnx.telemetryOff { k, v -> set[k] = v }
        assertEquals(mapOf("ORT_DISABLE_TELEMETRY" to "1"), set)
        assertTrue(Onnx.isOff)
        Onnx.telemetryOff { _, _ -> error("refused") }
        assertFalse("not said to be off when it is not", Onnx.isOff)
    }

    /** ⚠ An environment made past [Onnx.env] would skip its switch. */
    @Test
    fun nobodyMakesAnEnvironmentPastIt() {
        val past = File("src").listFiles()!!.filter { !it.name.startsWith("test") && !it.name.startsWith("androidTest") }
            .flatMap { it.walkTopDown().filter { f -> f.extension == "kt" || f.extension == "java" } }
            .filter { it.name != "Onnx.kt" && "OrtEnvironment.getEnvironment" in it.readText() }.map { it.name }
        assertEquals(emptyList<String>(), past)
    }
}
