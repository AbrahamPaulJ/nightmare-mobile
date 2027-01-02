package com.abrah.nightmare.vlm

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import com.abrah.nightmare.CrashReport
import com.abrah.nightmare.ErrorReport
import java.io.IOException
import java.util.Locale

/** ⭐ How the `:vlm` process ended, as Android wrote it down ([ActivityManager.getHistoricalProcessExitReasons]). */
internal class VlmExit(private val reason: Int, private val status: Int, private val description: String?, private val rssKb: Long) {

    /** Android took it because memory was short: a second load would only be taken too. */
    val memory: Boolean get() = reason == ApplicationExitInfo.REASON_LOW_MEMORY || CrashReport.memoryLimited(reason, description)

    /** ⚠ A SIGKILL is somebody else's act (some phones file a memory kill as one), not a crash of its own. */
    val crashed: Boolean get() = reason == ApplicationExitInfo.REASON_CRASH_NATIVE || reason == ApplicationExitInfo.REASON_CRASH ||
        reason == ApplicationExitInfo.REASON_SIGNALED && status != SIGKILL

    fun words(): String = listOfNotNull(
        when {
            CrashReport.memoryLimited(reason, description) -> "Android's memory limit for one app"
            else -> when (reason) {
                ApplicationExitInfo.REASON_LOW_MEMORY -> "Android ended it, memory was short"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "crashed in native code"
                ApplicationExitInfo.REASON_CRASH -> "crashed"
                ApplicationExitInfo.REASON_SIGNALED -> "ended by a signal"
                ApplicationExitInfo.REASON_ANR -> "did not respond"
                ApplicationExitInfo.REASON_EXIT_SELF -> "ended itself"
                else -> "reason $reason"
            }
        },
        "status $status",
        description?.trim()?.takeIf { it.isNotEmpty() },
        rssKb.takeIf { it > 0 }?.let { "it held ${it / 1024} MB" },
    ).joinToString(", ")

    companion object {
        private const val SIGKILL = 9

        /** ⚠ Tests only: Android writes the record a moment after the process is gone. */
        @Volatile internal var waitMs = 2_000L

        /** The end of process [pid] (0 = not known) since [sinceMs], or null when Android has none. Blocking, up to [waitMs]. */
        fun of(ctx: Context, pid: Int, sinceMs: Long): VlmExit? {
            val am = ctx.getSystemService(ActivityManager::class.java) ?: return null
            val until = System.nanoTime() + waitMs * 1_000_000
            while (true) {
                val it = runCatching { am.getHistoricalProcessExitReasons(ctx.packageName, pid, 8) }.getOrNull().orEmpty()
                    .firstOrNull { it.processName.endsWith(":vlm") && it.timestamp >= sinceMs && (pid == 0 || it.pid == pid) }
                if (it != null) return VlmExit(it.reason, it.status, it.description, it.rss)
                if (System.nanoTime() >= until) return null
                Thread.sleep(100)
            }
        }
    }
}

/** The `:vlm` process went away under its question ([VisionDescriber.PROCESS_ENDED]); [exit]: why, when Android says; [taken]: whether the question was at work in it; [ours]: the app ended it, for another question. */
internal class VlmEnded(val exit: VlmExit?, val taken: Boolean = true, val ours: Boolean = false) : IOException(VisionDescriber.PROCESS_ENDED)

/**
 * ⭐⭐ What one question to a prompt model on this phone ran on and how it went, for the failure's share icon (Abraham, 2026-12-31:
 * "Why error but no log share?"; TG-099). ⚠⚠ Never in it: a word of the question or of the answer, a folder.
 */
internal class PromptModelLog(head: List<String>) {
    private val lines = java.util.Collections.synchronizedList(head.toMutableList())
    private var tries = 0

    /** ⭐ A chip with two ways to map a model (v81 and newer, [VisionDescriber.Route.lowMap]): each try says which it used. */
    var twoMaps = false

    /** One try on [route], [took] ms; [error] null: it answered, [signs]: with [RepeatedSigns]. */
    fun tried(route: VisionDescriber.Route, picture: Boolean, took: Long, error: Throwable?, engine: List<String>, signs: String? = null) {
        lines += "try ${++tries}: NPU sessions ${route.devices}" + (if (route.matrixOff) ", matrix unit off" else "") + (if (route.less) ", fewer layers there" else "") + (if (route.again) ", in a new process" else "") +
            (if (!twoMaps || route.devices == "none") "" else if (route.lowMap) ", model mapped below 4 GB" else ", model mapped above 4 GB") +
            (if (picture) ", picture read on the ${if (route.visionNpu) "NPU" else "CPU"}" else "") +
            String.format(Locale.ROOT, ", %.1f s: ", took / 1000.0) + (error?.let { it.message ?: it.javaClass.simpleName } ?: ("answered" + (signs?.let { ", ${VisionDescriber.REPEATED_SIGNS}: $it" } ?: "")))
        if (error is VlmEnded) lines += "  the process: " + (if (error.ours) "ended by the app, for another question" else error.exit?.words() ?: "Android kept no reason")
        if (engine.isNotEmpty()) { lines += "  the engine's last lines:"; engine.forEach { lines += "    $it" } }
    }

    fun text(): String = synchronized(lines) { lines.joinToString("\n") } + "\nfree memory at the end: ${free()}"

    /** ⭐ Carried by the failure itself, so whoever says it has it, through any wrapping ([of]). */
    private class Evidence(text: String) : Throwable(text, null, false, false)

    fun <T : Throwable> onto(e: T): T = e.also { if (of(it) == null) it.addSuppressed(Evidence(text())) }

    companion object {
        fun of(e: Throwable?): String? = generateSequence(e) { it.cause }.take(8)
            .firstNotNullOfOrNull { t -> t.suppressed.firstOrNull { it is Evidence }?.message }

        private fun gb(bytes: Long) = String.format(Locale.ROOT, "%.1f GB", bytes / 1e9)
        internal fun free() = gb(ErrorReport.availableRamBytes())

        fun start(ctx: Context, s: PromptSources.Source, projector: Boolean, ctxTokens: Int, keep: Boolean, need: Long?): PromptModelLog = PromptModelLog(
            listOfNotNull(
                "prompt model: ${s.kind.label} · ${s.model.name} · ${gb(s.model.length())}" + (s.from?.let { " · of $it" } ?: ""),
                s.mmproj?.takeIf { projector }?.let { "picture reader: ${it.name} · ${gb(it.length())}" },
                "engine: ${VlmEngine.named(ctx)}",
                "context: $ctxTokens tokens" + if (keep) ", the start of the chat is kept" else "",
                "free memory before: ${free()}" + (need?.let { ", the app asks for ${gb(it)}" } ?: ", the model was loaded already"),
            ),
        )

        private const val LINES = 60

        /** ⚠ Tests only: no PC has a logcat. The `:vlm` process's own log lines. */
        @Volatile internal var logcat: (List<String>) -> List<String> = { args ->
            val p = ProcessBuilder(listOf("logcat", "-d", "-v", "tag", "-b", "main,crash") + args).redirectErrorStream(true).start()
            p.inputStream.bufferedReader().readLines().also { p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) }
        }

        /**
         * ⭐ The last lines of process [pid] since [sinceMs], also when it is gone: an app may read its own processes' log. The engine writes no
         * word of a question into it (`engines/vlm/nmvlm.cpp`). A crash's lines come from Android's own writer, under another pid.
         */
        fun engineLines(pid: Int, sinceMs: Long): List<String> {
            if (pid <= 0) return emptyList()
            val at = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(java.util.Date(sinceMs))
            fun read(vararg args: String) = runCatching { logcat(listOf("-T", at) + args) }.getOrDefault(emptyList())
                .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("--------- ") }
            val own = read("--pid", "$pid", "nmvlm:I", "*:W").takeLast(LINES)
            val crash = read("DEBUG:F", "*:S").filter { l -> CRASH.any { it in l } }.take(LINES)
            return (own + crash).map { it.take(300) }
        }

        private val CRASH = listOf("signal ", "Abort message", " pc ")
    }
}
