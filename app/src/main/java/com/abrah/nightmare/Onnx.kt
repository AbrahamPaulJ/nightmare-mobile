package com.abrah.nightmare

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import android.system.Os
import android.util.Log

/**
 * ⭐⭐ ONNX Runtime without its telemetry (found 2026-12-25). The official Android package sends usage data to Microsoft unless the
 * app says no: `ai.onnxruntime.TelemetryInitializer`, a provider its manifest adds, starts the sender at every app start
 * (their `docs/Privacy.md`: "turned ON by default in the official builds"). This app promises no analytics, so:
 * 1. the manifest removes that provider: with no sender handed over, their `telemetry.cc` never starts;
 * 2. [telemetryOff] sets their own switch before anything of theirs loads, in every process ([NightmareApp]);
 * 3. [env], the only way to their environment here, turns the events off as well.
 * ⚠ An update of the library is checked again: `OnnxTelemetryTest` fails if the provider comes back or [env] is passed by.
 */
object Onnx {

    /** ⚠ Read once, when the library starts: later is too late. */
    internal const val OFF = "ORT_DISABLE_TELEMETRY"

    /** Whether [OFF] was set in this process. */
    @Volatile
    internal var isOff = false
        private set

    internal fun telemetryOff(set: (String, String) -> Unit = { k, v -> Os.setenv(k, v, true) }) {
        isOff = runCatching { set(OFF, "1") }
            .onFailure { Log.w("Onnx", "$OFF could not be set", it) }.isSuccess
    }

    @Volatile
    private var made: OrtEnvironment? = null

    /** ⭐ The process's one environment (theirs is a singleton too), so [name] is the first caller's. ⚠ Never `OrtEnvironment.getEnvironment` elsewhere. */
    fun env(name: String): OrtEnvironment = made ?: synchronized(this) {
        made ?: run {
            if (!isOff) telemetryOff()
            OrtEnvironment.getEnvironment(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR, name).also {
                // ⚠ The third lock, not the first: its failing must not take the picture check or the face finder with it.
                runCatching { it.setTelemetry(false) }.onFailure { t -> Log.w("Onnx", "setTelemetry refused", t) }
                made = it
            }
        }
    }
}
