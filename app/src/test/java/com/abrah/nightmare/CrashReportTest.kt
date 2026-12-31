package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐⭐ **The breadcrumb, which is what keeps the crash report honest.**
 *
 * ⚠⚠⚠ The user's condition, 2026-09-21: *"make sure its only for app opens
 * after crashes, false positives would be annoying"*. Android reclaims
 * backgrounded apps constantly, so "was the app doing anything" is the clause
 * that separates a real report from a nuisance — see [CrashReport].
 *
 * ⚠⚠ What these can cover is the breadcrumb half. `ApplicationExitInfo` cannot
 * be forged in Robolectric — `getHistoricalProcessExitReasons` returns an empty
 * list here — so the reason half is asserted by construction in [CrashReport]'s
 * two sets and by the shape of `worthReporting`. ⇒ These pin the half that has
 * state and can rot; the half that is a `when` over constants is read.
 */
@RunWith(RobolectricTestRunner::class)
class CrashReportTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val crumb get() = File(ctx.filesDir, "in-flight.txt")

    /** ⚠ Absent for an instant while a write replaces it (on Windows `copyTo` deletes first): read as empty then. */
    private fun lines(): List<String> = runCatching { crumb.readLines() }.getOrDefault(emptyList())

    @Before
    fun clean() {
        CrashReport.clear(ctx)
        ctx.getSharedPreferences("crash-report", android.content.Context.MODE_PRIVATE)
            .edit().clear().apply()
    }

    @Test
    fun anIdleAppLeavesNoBreadcrumb() {
        assertTrue("nothing should be marked before any work", !crumb.exists())
    }

    @Test
    fun markRecordsWhatTheAppIsDoing() {
        CrashReport.mark(ctx, "rendering")
        assertTrue(crumb.isFile)
        assertEquals("rendering", crumb.readLines().first())
    }

    /**
     * ⭐ The S24 Ultra reboot (Telegram #6269): the report must say which model the backend was loading
     * or releasing, and how low the RAM went. Only `[lowram]` lines count; the rest of the log does not.
     */
    @Test
    fun theBackendsModelEventsAndTheLowestRamGoIn() {
        CrashReport.mark(ctx, "rendering")
        CrashReport.backendEvent(ctx, "  6306.4ms [  INFO ] [lowram] SDXL UNET loaded")
        CrashReport.backendEvent(ctx, "  6400.0ms [  INFO ] [dit] flux executing segment 3/34")
        CrashReport.onWriter().get()
        val deadline = System.currentTimeMillis() + 3_000
        while (lines().none { it.startsWith("lowest ") } && System.currentTimeMillis() < deadline) Thread.sleep(20)
        val lines = crumb.readLines()
        assertTrue(lines.toString(), lines.any { "backend SDXL UNET loaded" in it })
        assertTrue(lines.toString(), lines.none { "executing segment" in it })
        assertTrue(lines.toString(), lines.any { it.startsWith("lowest ") && "MB free at" in it })
        assertTrue("the run log reads it too", CrashReport.lowestFreeMb() != null)
        CrashReport.clear(ctx)
        assertEquals("no run, no number", null, CrashReport.lowestFreeMb())
    }

    /** ⭐ A clean finish erases it, which is what makes its presence mean something. */
    @Test
    fun aCleanFinishErasesIt() {
        CrashReport.mark(ctx, "rendering")
        CrashReport.clear(ctx)
        assertTrue("a finished job must leave nothing behind", !crumb.exists())
    }

    /**
     * ⚠⚠ Called on every progress tick — 150 ms apart through a multi-gigabyte
     * download. It must not be a file write each time.
     */
    @Test
    fun markIsIdempotentForTheSameJob() {
        CrashReport.mark(ctx, "downloading FLUX.2 Klein 4B")
        val first = crumb.lastModified()
        repeat(50) { CrashReport.mark(ctx, "downloading FLUX.2 Klein 4B") }
        assertEquals("the file should be written once per job", first, crumb.lastModified())
        // ⚠ Through [lines], retried: the RAM watch's thread rewrites the file, and on Windows a read during that
        // write fails "being used by another process" (the 2026-11-04 suite, the PC under load).
        assertEquals("downloading FLUX.2 Klein 4B", settledFirstLine())
    }

    private fun settledFirstLine(): String? {
        repeat(40) { lines().firstOrNull()?.let { return it }; Thread.sleep(25) }
        return lines().firstOrNull()
    }

    /** ⚠ A different job replaces it, so the report names the RIGHT thing. */
    /** ⭐ Audit A01-9: each node's stage was written and synced on the thread that called it, the screen's. */
    @Test
    fun aStageIsWrittenOffTheCallersThreadAndNeverAfterTheJobEnded() {
        CrashReport.mark(ctx, "rendering")
        val gate = java.util.concurrent.CountDownLatch(1)
        CrashReport.onWriter { gate.await() }
        // ⚠ Released whatever happens: held, it blocks the writer every later test waits for, and a red test became a hung suite.
        try {
            CrashReport.stage(ctx, "generate")
            assertFalse("not by the caller", "generate" in crumb.readText())
            CrashReport.clear(ctx)
        } finally {
            gate.countDown()
        }
        CrashReport.onWriter().get()
        assertFalse("a write after the end leaves no false crash card", crumb.exists())
    }

    @Test
    fun aDifferentJobReplacesIt() {
        CrashReport.mark(ctx, "downloading FLUX.2 Klein 4B")
        CrashReport.mark(ctx, "rendering")
        assertEquals("rendering", crumb.readLines().first())
    }

    /**
     * ⭐⭐⭐ **The false-positive guarantee, end to end.** No exit info exists in
     * Robolectric, so `pending` must say nothing — and it must say nothing
     * whether or not a breadcrumb is lying around. A breadcrumb ALONE is not a
     * crash.
     */
    @Test
    fun aBreadcrumbAloneIsNotACrash() {
        CrashReport.mark(ctx, "rendering")
        assertNull("a breadcrumb with no exit must report nothing", CrashReport.pending(ctx))
    }

    /**
     * ⭐ A breadcrumb older than this BOOT is a phone restart mid-job (a tester's S24 Ultra,
     * 2026-10-13): no exit record exists, and the report carries the per-node RAM lines.
     */
    @Test
    fun aRestartMidJobIsReportedWithItsStages() {
        CrashReport.mark(ctx, "rendering SDXL")
        CrashReport.stage(ctx, "generate")
        CrashReport.onWriter().get()
        // ⚠ The RAM sampler's first write first: landing after the aging below, it made the crumb new again (the suite
        // on a loaded PC, 2026-10-31). Robolectric's free RAM never changes, so it writes once.
        val deadline = System.currentTimeMillis() + 3_000
        while (lines().none { it.startsWith("lowest ") } && System.currentTimeMillis() < deadline) Thread.sleep(20)
        // ⚠ A minute before BOOT, not ten minutes before now: `pending` compares with now - elapsedRealtime, and
        // Robolectric's elapsedRealtime is a fake clock that a long test JVM can carry past ten minutes (it failed so).
        val bootAt = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()
        crumb.setLastModified(bootAt - 60_000L)
        val r = CrashReport.pending(ctx)
        assertEquals("rendering SDXL", r?.doing)
        assertTrue("the stage line should be in the details", r?.trace.orEmpty().contains("generate"))
        assertTrue("and the free RAM", r?.trace.orEmpty().contains("MB free"))
        assertNull("shown once", CrashReport.pending(ctx))
    }

    @Test
    fun anOrdinaryLaunchReportsNothing() {
        assertNull(CrashReport.pending(ctx))
    }

    /**
     * ⚠⚠ `pending` CONSUMES the breadcrumb. "Was it mid-job" is a question about
     * the exit being reported now; leaving the file would make the next routine
     * reclaim read as a crash — the exact false positive this design exists to
     * avoid.
     */
    @Test
    fun pendingConsumesTheBreadcrumb() {
        CrashReport.mark(ctx, "rendering")
        CrashReport.pending(ctx)
        assertTrue("the breadcrumb must not survive being read", !crumb.exists())
    }

    /** ⭐ Android 17's memory limiter files its kill as REASON_OTHER, "MemoryLimiter:AnonSwap" (S#7764). */
    @Test
    fun theMemoryLimiterIsToldApartFromAnOrdinaryExit() {
        val other = android.app.ApplicationExitInfo.REASON_OTHER
        assertTrue(CrashReport.memoryLimited(other, "MemoryLimiter:AnonSwap"))
        assertTrue("Android 17.2 gives it a reason of its own", CrashReport.memoryLimited(17, null))
        assertTrue(!CrashReport.memoryLimited(other, "user requested"))
        assertTrue(!CrashReport.memoryLimited(other, null))
        assertTrue(!CrashReport.memoryLimited(android.app.ApplicationExitInfo.REASON_LOW_MEMORY, "MemoryLimiter:AnonSwap"))
    }

    private fun exitAt(reason: Int, at: Long) {
        val am = ctx.getSystemService(android.app.ActivityManager::class.java)
        org.robolectric.Shadows.shadowOf(am).addApplicationExitInfo(
            org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
                .setProcessName(ctx.packageName).setReason(reason).setTimestamp(at).build(),
        )
    }

    /**
     * ⭐ Audit A01-5: a routine reclaim from BEFORE the job began is not the job's death. It was picked (nothing had
     * been reported since, so it was still "new") and the card blamed memory after a force stop or an update.
     */
    @Test
    fun anIdleReclaimOlderThanTheBreadcrumbIsNotReported() {
        val now = System.currentTimeMillis()
        CrashReport.mark(ctx, "downloading a model")
        exitAt(android.app.ApplicationExitInfo.REASON_LOW_MEMORY, now - 86_400_000L)
        assertNull(CrashReport.pending(ctx))
        // The control: the same reclaim AFTER the breadcrumb's last write is the job's.
        CrashReport.mark(ctx, "downloading a model")
        exitAt(android.app.ApplicationExitInfo.REASON_LOW_MEMORY, System.currentTimeMillis() + 60_000L)
        assertEquals("downloading a model", CrashReport.pending(ctx)?.doing)
    }

    /** ⭐ …and a phone restart mid-job is still named a restart with such a reclaim in the history. */
    @Test
    fun aRestartWithAnOldReclaimInTheHistoryIsStillARestart() {
        val bootAt = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()
        CrashReport.mark(ctx, "rendering SDXL")
        // ⚠ The RAM sampler's first write first, as in [aRestartMidJobIsReportedWithItsStages]: it makes the crumb new.
        val deadline = System.currentTimeMillis() + 3_000
        while (lines().none { it.startsWith("lowest ") } && System.currentTimeMillis() < deadline) Thread.sleep(20)
        crumb.setLastModified(bootAt - 60_000L)
        exitAt(android.app.ApplicationExitInfo.REASON_LOW_MEMORY, bootAt - 86_400_000L)
        val r = CrashReport.pending(ctx)
        assertEquals("rendering SDXL", r?.doing)
        assertEquals(ctx.getString(R.string.crash_reboot), r?.headline)
    }

    /** The rule alone: real crashes keep theirs, kills and the memory limiter need the breadcrumb's time. */
    @Test
    fun aKillIsTheJobsOnlyWhenItIsNotOlderThanTheBreadcrumb() {
        val low = android.app.ApplicationExitInfo.REASON_LOW_MEMORY
        assertFalse(CrashReport.worthReporting(low, null, 1_000L, "rendering", 100_000L))
        assertTrue(CrashReport.worthReporting(low, null, 100_500L, "rendering", 100_000L))
        assertFalse(CrashReport.worthReporting(low, null, 100_500L, null, 0L))
        assertFalse(CrashReport.worthReporting(CrashReport.REASON_MEMORY_LIMITER, null, 1_000L, "rendering", 100_000L))
        assertTrue(CrashReport.worthReporting(CrashReport.REASON_MEMORY_LIMITER, null, 100_500L, "rendering", 100_000L))
        assertTrue(CrashReport.worthReporting(android.app.ApplicationExitInfo.REASON_CRASH, null, 1_000L, null, 100_000L))
    }

    /** ⭐ What a tester with a dead app sends (TG-099's lesson): when, the phone, what it was doing, the trace; never the prompt. */
    @Test
    fun theSharedCrashNamesThePhoneAndNotThePrompt() {
        val r = CrashReport.Report(1_798_700_000_000L, "the app crashed. crash", "rendering", "12:00:01 sampler, 900 MB free\nboom: a red fox in deep snow")
        val said = CrashReport.words(ctx, r, listOf("a red fox in deep snow"))
        for (part in listOf("error: the app crashed. crash", "while: rendering", "app: ${BuildConfig.VERSION_NAME}", "phone: ", "chip: ", "storage free: ", "900 MB free")) assertTrue(part, part in said)
        assertFalse(said, "red fox" in said)
        assertTrue(ErrorReport.fileName(ErrorReport.Kind.ERROR, said).startsWith("nightmare-error-${BuildConfig.VERSION_NAME}-20"))
    }

    /** ⭐ Prompt A runs, the app dies, the canvas shows prompt B: the engine's last lines are there and A is not, in the file neither. */
    @Test
    fun theEnginesLastLinesSurviveWithoutThePromptThatRan() {
        fun flow(prompt: String) = Graph(listOf(Node("text", "core.prompt", mapOf("prompt" to prompt))))
        val a = "a red fox in deep snow\nsoft light on the old bridge"
        CrashReport.mark(ctx, "rendering")
        RunFacts.begin(flow(a))
        LastLines.add("  10.0ms [  INFO ] Req Rcvd: P:a red fox in deep snow")
        LastLines.add("soft light on the old bridge NP: S:5 CFG:1.0")
        LastLines.add("  11.0ms [  INFO ] text encoder read: a red fox in deep snow")
        // The batch's next picture, with another prompt; the lines of the first are still here.
        RunFacts.begin(flow("two boats at dawn"))
        LastLines.add("  12.0ms [  INFO ] seen again: soft light on the old bridge")
        repeat(3) { LastLines.add("  2$it.0ms [  INFO ] step $it") }
        LastLines.settle()
        val left = LastLines.left(ctx)
        assertTrue(left.toString(), left.last().endsWith("step 2"))
        // The next start: the canvas is another flow's.
        val report = CrashReport.Report(1_798_700_000_000L, "Android closed the app to free memory", "rendering", CrashReport.evidence(listOf("step one"), left))
        val said = CrashReport.words(ctx, report, listOf("a green door"))
        assertTrue(said, "engine log (the last" in said && "step 2" in said && "step one" in said)
        for (text in listOf(left.joinToString("\n"), said)) for (part in listOf("red fox", "old bridge")) assertFalse(text, part in text)
        CrashReport.clear(ctx)
        assertTrue("a job that ended leaves nothing", LastLines.left(ctx).isEmpty())
        LastLines.add("after the end")
        LastLines.settle()
        assertTrue(LastLines.left(ctx).isEmpty())
    }

    /** ⭐ What one write costs: 200 full lines and a long prompt of several lines, cleaned whole each time ([LastLines]). */
    @Test
    fun cleaningTheLinesIsCheap() {
        val prompt = List(12) { "line $it of a long prompt with many words, a castle, soft light, rain on the old bridge" }.joinToString("\n")
        val lines = List(200) { "  $it.0ms [  INFO ] tensor blk.$it.attn.weight loaded in 12 ms, 4096 x 4096, buffer 7 of 9, free 5120 MB" }
        repeat(20) { ErrorReport.redactLog(lines, listOf(prompt)) }
        val each = (1..50).map { val t = System.nanoTime(); ErrorReport.redactLog(lines, listOf(prompt)); (System.nanoTime() - t) / 1e6 }.sorted()
        println("LASTLINES clean: median ${each[25]} ms, worst ${each.last()} ms")
        // ⚠ Wide: a busy PC takes twice as long, and [LastLines] waits longer after a slow write anyway.
        assertTrue("median ${each[25]} ms", each[25] < 250)
    }

    /** ⚠ A file that cannot be written is left out in silence. */
    @Test
    fun linesThatCannotBeWrittenStopNothing() {
        val inTheWay = File(ctx.filesDir, "engine-last-lines.txt.tmp").apply { mkdirs() }
        CrashReport.mark(ctx, "rendering")
        LastLines.add("a line")
        LastLines.settle()
        assertTrue(LastLines.left(ctx).isEmpty())
        inTheWay.deleteRecursively()
        LastLines.add("the next one")
        LastLines.settle()
        assertEquals(listOf("a line", "the next one"), LastLines.left(ctx))
        CrashReport.clear(ctx)
    }
}
