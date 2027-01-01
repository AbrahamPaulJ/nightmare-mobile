package com.abrah.nightmare.three

import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.music.MusicNode
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * ⭐ The painter as a program of its own ([ObjectPainter.Tool]): one start for each command, no model in it, seconds each. [launch] starts it with the
 * arguments it is given, its error stream joined to its output.
 * ⚠ The process is gone when [run] returns or throws, also on a cancel.
 */
internal class PainterProgram(
    private val launch: (List<String>) -> Process,
    private val log: (String) -> Unit,
    private val silentMs: Long = 120_000,
    private val end: (Process) -> Unit = { BackendProcess.end(it, graceMs = 1_000) },
) : ObjectPainter.Tool {
    override suspend fun run(vararg args: String): List<String> = withContext(Dispatchers.IO) {
        val p = launch(args.toList())
        val lines = LinkedBlockingQueue<String>()
        val reader = Thread { runCatching { p.inputStream.bufferedReader().forEachLine { lines.put(it) } } }
        reader.isDaemon = true
        reader.name = "painter-log"
        reader.start()
        val said = mutableListOf<String>()
        val silent = MusicNode.Silence(silentMs)
        var heardAt = System.nanoTime()
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                // ⚠ Asked before the queue: what it said last is still read after it has gone.
                val gone = !p.isAlive && !reader.isAlive
                val line = lines.poll(if (gone) 0 else 100, TimeUnit.MILLISECONDS)
                val now = System.nanoTime()
                if (line != null) { heardAt = now; log(line); if (line.startsWith("@3d ")) said += line; continue }
                if (gone) break
                check(!silent.over(heardAt, now)) { "the painter did not answer any more (${args.first()})" }
            }
        } finally {
            if (p.isAlive) end(p)
        }
        said.lastOrNull { it.startsWith("@3d error ") }?.let { error("the painter stopped at ${args.first()}: ${it.removePrefix("@3d error ")}") }
        check(p.exitValue() == 0) { "the painter stopped at ${args.first()} (exit ${p.exitValue()})" }
        said
    }
}
