package com.abrah.nightmare

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.util.Log
import java.io.File

/**
 * ⭐⭐⭐ **What killed the app last time, shown once, the next time it opens.**
 *
 * ⚠⚠⚠ This project's most expensive lesson is *read the tombstone before
 * calling anything a memory problem* — five builds and a whole day were spent on
 * 2026-09-12 diagnosing a SIGSEGV from **when** it fired rather than from the
 * `F DEBUG` block, which had the answer on day one (`CLAUDE.md`,
 * `docs/NEODRAGON.md` §5b). That block is only reachable over adb. A person
 * holding the phone sees the app vanish and reopen with nothing to say, and the
 * one artefact that explains it is the one they cannot get to.
 *
 * ⇒ `ActivityManager.getHistoricalProcessExitReasons` is the supported way to
 * read it from inside the app: reason, description, and for a native crash the
 * **tombstone itself** through `getTraceInputStream()`. Both are API 30 and
 * `minSdk` is 31, so neither needs a version guard.
 *
 * ## ⚠⚠⚠ The hard part is NOT reporting, it is NOT reporting
 *
 * Asked for explicitly, 2026-09-21: *"make sure its only for app opens after
 * crashes, false positives would be annoying"*. Android kills apps constantly
 * and almost none of it is a crash — a background trim, a swipe away, a
 * configuration change. A card that cried "crashed!" after every routine
 * reclaim would be worse than nothing, because it would be ignored by the time
 * a real one arrived.
 *
 * So a report needs BOTH halves to line up:
 *
 * 1. **The reason has to be one that means something.** [REAL_CRASH] always
 *    counts — a Java exception, a native SIGSEGV or an ANR is never routine.
 *    [KILLED] counts only conditionally (below). Everything else — user
 *    requested, user stopped, exit self, permission change, dependency died,
 *    `REASON_OTHER` — is dropped outright. `REASON_OTHER` in particular is what
 *    an ordinary swipe-away reports, and treating it as a crash is the single
 *    easiest way to get this wrong.
 * 2. **For a KILL, the app has to have been DOING something** — [breadcrumb].
 *    Being reclaimed while idle in the background is Android working as
 *    designed and is not worth a word. Being reclaimed while loading a 6.7 GB
 *    checkpoint is the most important thing this app could tell anyone, and it
 *    is exactly what happened on this phone at 1024² (`docs/MODELS.md` §9).
 *
 * ⚠ And it is shown ONCE: [LAST_SHOWN] holds the timestamp of the newest exit
 * already reported, so reopening the app twice does not report the same death
 * twice.
 */
object CrashReport {

    private const val TAG = "CrashReport"
    private const val PREFS = "crash-report"

    /** ⚠ The timestamp of the newest exit already shown, so nothing repeats. */
    private const val LAST_SHOWN = "last_shown_ms"

    /**
     * ⭐ Exits that are ALWAYS worth reporting. None of these happens to a
     * healthy app, so none of them needs corroborating.
     */
    private val REAL_CRASH = setOf(
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
    )

    /**
     * ⚠⚠ Exits that are worth reporting ONLY if the app was mid-job. These are
     * the shapes an lmkd reclaim takes, and a backgrounded app being reclaimed
     * is routine — see the class note.
     */
    private val KILLED = setOf(
        ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_SIGNALED,
    )

    /**
     * ⭐⭐ What the app was in the middle of, or absent when it was idle.
     *
     * ⚠ A FILE, not a field: the point is to survive the process dying, which
     * is the one moment a field cannot. Deleted on a clean finish, so its mere
     * existence at startup means "the last run never ended".
     */
    private fun breadcrumb(context: Context) = File(context.filesDir, "in-flight.txt")

    /** ⚠ In memory so [mark] can be called freely; the file is written once per job. */
    @Volatile
    private var marked: String? = null

    /**
     * ⭐ "The app is now doing [what]" — call before anything that loads a
     * model or downloads gigabytes.
     *
     * ⚠ Idempotent and cheap to call repeatedly: a download ticks every 150 ms
     * and this must not be 150 ms of file writes.
     */
    fun mark(context: Context, what: String) {
        if (marked == what) return
        marked = what
        synchronized(stages) {
            stages.clear()
            header = runCatching { header(context) }.getOrNull()
            lowest = null
            lowestMb = Long.MAX_VALUE
        }
        LastLines.start(context)
        write(context)
        watchRam(context.applicationContext)
    }

    /**
     * ⭐⭐ A model the backend loaded or released ([BackendProcess]'s `[lowram]` lines), as a stage.
     *
     * ⚠⚠ The S24 Ultra that reboots on its second SDXL render back to back (Telegram #6266/#6269,
     * 2026-10-15; Local Dream on the same phone does not) left only "generate, 3602 MB free": which
     * model was loading, and how low the RAM went, died with the phone. Not reproduced on the S25
     * (low RAM on, five renders back to back, min 3.4 GB free, nothing held between renders), so the
     * reporter's phone has to say it. A handful of lines per render.
     */
    fun backendEvent(context: Context, line: String) {
        if (marked == null || "[lowram]" !in line) return
        stage(context, "backend " + line.substringAfter("[lowram]").trim())
    }

    /**
     * ⭐ The RUN's lowest free RAM and when, sampled every [RAM_TICK_MS] while a job is marked and
     * written only on a new low, so the report says how close the phone came, not just where it began.
     */
    private fun watchRam(context: Context) {
        // ⚠ The job's context, read each tick: a sampler still asleep from the last job keeps going for this one.
        watchContext = context
        // ⚠ Under one lock with the thread's own exit: a sampler that had just seen no job and was leaving still read
        // as alive, and the new job got no sampler at all (the suite caught it, 2026-10-31). A live one is woken, so
        // the new job's first sample is now.
        synchronized(watchLock) {
            ramWatch?.let { it.interrupt(); return }
            ramWatch = Thread({
                while (true) {
                    val context = synchronized(watchLock) {
                        watchContext.takeIf { marked != null } ?: run { ramWatch = null; null }
                    } ?: break
                    val am = context.getSystemService(ActivityManager::class.java)
                    val mi = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
                    val mb = mi.availMem shr 20
                    val newLow = synchronized(stages) {
                        (mb < lowestMb).also { if (it) { lowestMb = mb; lowest = "lowest $mb MB free at ${clock()}" } }
                    }
                    if (newLow) write(context)
                    try { Thread.sleep(RAM_TICK_MS) } catch (_: InterruptedException) { /* a new job: sample now */ }
                }
            }, "crash-ram").apply { isDaemon = true; start() }
        }
    }

    private val watchLock = Any()
    @Volatile private var ramWatch: Thread? = null
    @Volatile private var watchContext: Context? = null
    @Volatile private var lowest: String? = null
    private var lowestMb = Long.MAX_VALUE
    private const val RAM_TICK_MS = 2_000L

    /** ⭐ The lowest free memory seen in the run that is on, MB; null before its first sample and with no run. */
    fun lowestFreeMb(): Long? = synchronized(stages) { lowestMb.takeIf { marked != null && it != Long.MAX_VALUE } }

    /**
     * ⭐⭐ "…and is now at [step]", with the RAM free at that moment — one line per node.
     *
     * ⚠⚠ Why (a tester, 2026-10-13, S24 Ultra, plain SDXL): the first run rendered, the
     * second RESTARTED THE PHONE, and nothing survived to say why: a reboot leaves no exit
     * record, and logcat is gone. This file does survive, so the next launch can say which
     * node was running and how much memory was free when it started ([pending]).
     * ⚠ A no-op with no job marked; a handful of small writes per run.
     */
    fun stage(context: Context, step: String) {
        if (marked == null) return
        synchronized(stages) {
            stages += "${clock()} $step, ${freeRam(context)}"
            while (stages.size > MAX_STAGES) stages.removeAt(0)
        }
        // ⚠ Audit A01-9: every node of every Run synced this file on the screen's thread. The same [write], on one thread
        // of its own, so the order holds, and one that lands after [clear] finds no job and writes nothing.
        writer.execute { write(context) }
    }

    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "crash-stage").apply { isDaemon = true } }

    /** ⚠ Tests only: runs [job] on the stages' writer; an empty one waits until every stage before it is on disk. */
    internal fun onWriter(job: () -> Unit = {}): java.util.concurrent.Future<*> = writer.submit(job)

    /**
     * ⭐ "…and it finished." ⚠ Must be reached on EVERY exit path, including failure.
     * ⚠ [write]'s lock: the RAM sampler writing just after the delete left a breadcrumb behind, a crash report next launch.
     */
    @Synchronized
    fun clear(context: Context) {
        if (marked == null && !breadcrumb(context).exists()) return
        marked = null
        synchronized(stages) { stages.clear() }
        runCatching { breadcrumb(context).delete() }
        LastLines.end(context)
    }

    private const val MAX_STAGES = 24

    /** ⚠ A breadcrumb counts as "before this boot" only this much before it: a reboot takes far longer. */
    private const val REBOOT_MARGIN_MS = 5_000L
    private val stages = mutableListOf<String>()
    @Volatile private var header: String? = null

    /**
     * ⚠ Line 1 is what [pending] calls "doing"; the rest is evidence for the Details box.
     * ⚠ Synchronized, and written beside then renamed over: the RAM thread and a render thread both write, and a
     * truncate-then-write raced into a garbled or empty breadcrumb.
     */
    @Synchronized
    private fun write(context: Context) {
        val what = marked ?: return
        val text = buildString {
            appendLine(what)
            header?.let { appendLine(it) }
            synchronized(stages) {
                stages.forEach { appendLine(it) }
                lowest?.let { appendLine(it) }
            }
        }
        // ⚠⚠ fsync'd: a plain write sits in the page cache for seconds, and a phone that
        // RESTARTS mid-run loses it — the 1.6.153 tester whose S24 Ultra rebooted on the
        // second SDXL run found no report (2026-10-14). A few small writes per run.
        runCatching {
            val dest = breadcrumb(context)
            val tmp = java.io.File(dest.path + ".tmp")
            java.io.FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray())
                out.fd.sync()
            }
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun clock() = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())

    private fun freeRam(context: Context): String {
        val am = context.getSystemService(ActivityManager::class.java) ?: return "RAM unknown"
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return "${mi.availMem shr 20} MB free" + if (mi.lowMemory) " (low)" else ""
    }

    /** The phone, the app, the RAM and the low-RAM switches, once per job. */
    private fun header(context: Context): String {
        val am = context.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val lr = Prefs.lowRam(context)
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
        return "Nightmare $version (${ErrorReport.storeName()}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} " +
            "(${android.os.Build.SOC_MODEL}), Android ${android.os.Build.VERSION.RELEASE}; " +
            "RAM ${mi.availMem shr 20} of ${mi.totalMem shr 20} MB free at the start; " +
            "low RAM: SDXL ${if (lr.sdxl) "on" else "off"}, Anima ${if (lr.anima) "on" else "off"}"
    }

    /** ⭐ One report, ready to show. [pending] returns null far more often. */
    data class Report(
        /** When the process died. */
        val whenMs: Long,
        /** One line: what Android called it. */
        val headline: String,
        /** What the app was doing, if it was doing anything. */
        val doing: String?,
        /** ⭐ The tombstone or ANR trace, when Android kept one. Often null. */
        val trace: String?,
    )

    /**
     * ⭐⭐⭐ The whole decision, in one function so there is one place to argue
     * with — see the class note for why each clause is there.
     *
     * ⚠ Reads the breadcrumb and CLEARS it: the question "was it mid-job" is
     * only meaningful about the exit being reported, and leaving the file would
     * make the next routine reclaim look like a crash.
     */
    fun pending(context: Context): Report? {
        val am = context.getSystemService(ActivityManager::class.java) ?: return null
        val crumb = breadcrumb(context)
        val crumbAt = crumb.lastModified()
        val lines = runCatching {
            crumb.takeIf { it.isFile }?.readLines()?.map { it.trim() }?.filter { it.isNotEmpty() }
        }.getOrNull().orEmpty()
        val doing = lines.firstOrNull()
        // ⭐ What the engine said last ([LastLines]), under the job's own steps. ⚠ Read before [clear], which deletes it.
        val said = if (doing == null) emptyList() else LastLines.left(context)
        val details = evidence(lines.drop(1), said)
        clear(context)

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastShown = prefs.getLong(LAST_SHOWN, 0L)

        val exits = runCatching {
            am.getHistoricalProcessExitReasons(context.packageName, 0, 8)
        }.getOrNull().orEmpty()
        // ⚠ Newest first, which is the order Android documents.
        val exit = exits.firstOrNull {
            it.timestamp > lastShown && worthReporting(it.reason, it.description, it.timestamp, doing, crumbAt)
        }
        // ⭐⭐ The PHONE restarted mid-job: no exit record, but the breadcrumb is older
        // than this boot. ⚠ Only with a breadcrumb, so an ordinary reboot says nothing.
        if (exit == null) {
            val bootAt = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()
            if (doing == null || crumbAt <= 0L || crumbAt > bootAt - REBOOT_MARGIN_MS || crumbAt <= lastShown) return null
            prefs.edit().putLong(LAST_SHOWN, crumbAt).apply()
            Log.i(TAG, "reporting a phone restart during: $doing")
            return Report(crumbAt, context.getString(R.string.crash_reboot), doing, details)
        }

        // ⚠⚠ Recorded BEFORE the caller shows anything. A report that fails to
        // render must still not come back on every launch forever.
        prefs.edit().putLong(LAST_SHOWN, exit.timestamp).apply()

        val trace = runCatching {
            exit.traceInputStream?.bufferedReader()?.use { it.readText() }
        }.getOrNull()?.takeIf { it.isNotBlank() }
            // ⭐ A Java crash has no trace from Android: the one [installHandler] wrote as the app died, if it is this exit's.
            ?: ownTrace(context, exit.timestamp).takeIf { exit.reason == ApplicationExitInfo.REASON_CRASH }
        traceFile(context).delete()
        Log.i(TAG, "reporting exit ${exit.reason} at ${exit.timestamp} (doing=$doing)")
        val evidence = listOfNotNull(details, trace).joinToString("\n\n").takeIf { it.isNotEmpty() }
        return Report(exit.timestamp, headlineFor(exit), doing, evidence)
    }

    /** ⚠ Pure. */
    internal fun evidence(steps: List<String>, engine: List<String>): String? = listOfNotNull(
        steps.joinToString("\n").ifEmpty { null },
        engine.takeIf { it.isNotEmpty() }?.let { "engine log (the last ${it.size} lines, oldest first):\n" + it.joinToString("\n") },
    ).joinToString("\n\n").ifEmpty { null }

    /**
     * ⭐ [r] as the text a person shares: when, the phone as it is now, what happened and the evidence. ⚠ The first lines are
     * [ErrorReport.render]'s own, which its file name reads. ⚠ [prompts] are taken out, as from every report.
     */
    internal fun words(context: Context, r: Report, prompts: Collection<String>): String = buildString {
        fun gb(bytes: Long) = String.format(java.util.Locale.US, "%.2f GB", bytes / 1e9)
        appendLine("Nightmare error report")
        appendLine("time: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(r.whenMs))}")
        appendLine()
        appendLine("error: ${r.headline}")
        r.doing?.let { appendLine("while: $it") }
        appendLine()
        // ⚠ The app may have been updated since: the evidence's own first line names the version that died.
        appendLine("app: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${ErrorReport.storeName()}")
        appendLine("phone: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
        appendLine("chip: ${ErrorReport.chipName(DeviceProbe.caps())}")
        appendLine("RAM: ${gb(DeviceProbe.totalRamBytes())} total, ${gb(ErrorReport.availableRamBytes())} available now")
        appendLine("storage free: ${gb(runCatching { ModelStorage.root(context).usableSpace }.getOrDefault(0L))}")
        r.trace?.let { appendLine(); append(it) }
    }.lines().joinToString("\n") { ErrorReport.redact(it, prompts) }.trimEnd()

    private fun traceFile(context: Context) = File(context.filesDir, "last-crash.txt")

    @Volatile private var handlerInstalled = false

    /**
     * ⭐⭐ The stack of an uncaught Java exception, written as the app dies, for the next launch's report. ⚠ Android keeps
     * a trace only for ANRs and native crashes: two testers' MOSS imports crashed at Import and the report said only
     * "the app crashed. crash" (Telegram, GitHub #77, 2026-10-31). Chains the handler that was there. Once a process.
     */
    fun installHandler(context: Context) {
        if (handlerInstalled) return
        handlerInstalled = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { traceFile(app).writeText("${System.currentTimeMillis()}\nthread ${t.name}\n${e.stackTraceToString().take(48_000)}") }
            previous?.uncaughtException(t, e)
        }
    }

    /** ⚠ Only a trace written within a minute before the exit [atMs]: an older one belongs to another crash. */
    private fun ownTrace(context: Context, atMs: Long): String? = runCatching {
        val lines = traceFile(context).takeIf { it.isFile }?.readLines() ?: return null
        val at = lines.firstOrNull()?.toLongOrNull() ?: return null
        lines.drop(1).joinToString("\n").takeIf { at in (atMs - 60_000L)..(atMs + 5_000L) && it.isNotBlank() }
    }.getOrNull()

    /**
     * ⚠⚠ Audit A01-5: a kill is the job's only when it is not OLDER than the job's breadcrumb ([crumbAt], its last
     * write). `LAST_SHOWN` moves only when something is reported, so every idle reclaim since then is still "new": after
     * a force stop, an update or a phone restart in the middle of a job, last week's routine reclaim was picked and the
     * card said "Android closed the app to free memory" over this job's breadcrumb (and the restart was never named).
     */
    internal fun worthReporting(reason: Int, description: String?, at: Long, doing: String?, crumbAt: Long): Boolean = when (reason) {
        in REAL_CRASH -> true
        // ⚠⚠ The clause the whole design turns on. No breadcrumb means the app
        // was idle when the system took it, which is Android working normally.
        in KILLED -> doing != null && at >= crumbAt - REBOOT_MARGIN_MS
        // ⚠ Android 17's per-app memory limit (S#7764): first the app's pages go to zRAM, then the kill, filed as
        // REASON_OTHER with "MemoryLimiter:AnonSwap" in the description (the Android Developers blog, 2026-08), and from
        // Android 17 QPR2 (37.2) under its own reason, [REASON_MEMORY_LIMITER]. Mid-job
        // it is the render's memory, and the person must hear it, not a silent restart.
        else -> doing != null && at >= crumbAt - REBOOT_MARGIN_MS && memoryLimited(reason, description)
    }

    /** `ApplicationExitInfo.REASON_MEMORY_LIMITER`, a literal: it exists only from SDK 37.2. */
    internal const val REASON_MEMORY_LIMITER = 17

    /** ⚠ Pure: whether an exit is Android 17's memory limiter, not an lmkd reclaim. */
    internal fun memoryLimited(reason: Int, description: String?): Boolean =
        reason == REASON_MEMORY_LIMITER || reason == ApplicationExitInfo.REASON_OTHER && description?.contains("MemoryLimiter", ignoreCase = true) == true

    /** ⚠ Android's own words where it has them; its reason code where it does not. */
    private fun headlineFor(exit: ApplicationExitInfo): String {
        val what = if (memoryLimited(exit.reason, exit.description)) "Android's per-app memory limit closed the app" else when (exit.reason) {
            ApplicationExitInfo.REASON_CRASH -> "the app crashed"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "the app crashed in native code"
            ApplicationExitInfo.REASON_ANR -> "the app stopped responding"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "Android closed the app to free memory"
            ApplicationExitInfo.REASON_SIGNALED -> "Android stopped the app"
            else -> "the app closed unexpectedly"
        }
        val detail = exit.description?.trim()?.takeIf { it.isNotEmpty() }
        return if (detail != null) "$what. $detail" else what
    }
}
