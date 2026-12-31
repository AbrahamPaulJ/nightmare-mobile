package com.abrah.nightmare

import android.content.Context
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * ⭐⭐ The engine's last lines, kept in a file while a job runs ([CrashReport.mark]), so the window after a crash or a kill can show them:
 * the log itself lives in memory and dies with the app (TG-099).
 *
 * ⚠ The run's prompts are taken out BEFORE a line reaches the file: at the next start the canvas can hold another prompt, and
 * nothing would know the old one any more.
 * ⚠ It never slows or stops a run: written on a thread of its own, at most every [EVERY_MS] and never more than a twentieth of that thread's time, and what cannot be written is left out.
 * ⚠ Not fsync'd: a file outlives the app without it. Only a restart of the PHONE can lose the last seconds.
 */
object LastLines {

    private const val MOST = 200
    private const val EVERY_MS = 250L

    private val lines = ArrayDeque<String>()

    /** Every prompt of this job: a batch's next picture has another one, and the lines of the one before are still here. */
    private val prompts = LinkedHashSet<String>()
    private var to: File? = null
    private var waiting = false

    /** What the last write took: cleaning 200 lines is 17 ms on a PC, and a phone that draws is slower. */
    @Volatile private var tookMs = 0L

    /** ⚠ Held over a write, so one that is late does not bring the file back after [end]. Never asked for while holding [lines]. */
    private val fileLock = Any()

    private val writer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "last-lines").apply { isDaemon = true } }

    private fun file(context: Context) = File(context.filesDir, "engine-last-lines.txt")

    fun start(context: Context) = synchronized(fileLock) {
        synchronized(lines) { lines.clear(); prompts.clear(); to = file(context) }
        runCatching { file(context).delete() }
        Unit
    }

    /** ⚠ [RunFacts]'s lock is taken before [lines]', never inside it: [RunFacts.engineLine] comes here holding its own. */
    fun add(line: String) {
        val private = RunFacts.privateTexts()
        synchronized(lines) {
            if (to == null) return
            prompts += private
            lines.addLast(line)
            while (lines.size > MOST) lines.removeFirst()
            if (waiting) return
            waiting = true
        }
        runCatching { writer.schedule(::write, maxOf(EVERY_MS, tookMs * 20), TimeUnit.MILLISECONDS) }
    }

    private fun write() {
        val t0 = System.nanoTime()
        synchronized(fileLock) {
            val (dest, said, known) = synchronized(lines) {
                waiting = false
                Triple(to ?: return, lines.toList(), prompts.toList())
            }
            // ⚠ Beside, then renamed over: a kill in the middle of a write leaves the one before.
            runCatching {
                val tmp = File(dest.path + ".tmp")
                tmp.writeText(ErrorReport.redactLog(said, known).joinToString("\n"))
                if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
            }
        }
        tookMs = (System.nanoTime() - t0) / 1_000_000
    }

    /** The job ended, whatever way: nothing to tell at the next start. */
    fun end(context: Context) = synchronized(fileLock) {
        synchronized(lines) { to = null; lines.clear(); prompts.clear() }
        runCatching { file(context).delete() }
        Unit
    }

    /** What the job that never ended left; empty when it left nothing. */
    fun left(context: Context): List<String> =
        runCatching { file(context).takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() } }.getOrNull().orEmpty()

    /** ⚠ Tests only: waits until what was added is in the file. */
    internal fun settle() { writer.schedule({}, maxOf(EVERY_MS, tookMs * 20) + 50, TimeUnit.MILLISECONDS).get() }
}
