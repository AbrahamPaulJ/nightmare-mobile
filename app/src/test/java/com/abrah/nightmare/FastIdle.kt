package com.abrah.nightmare

import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.espresso.IdlingPolicies
import org.junit.rules.ExternalResource
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ⭐ A Compose test that waits for idle fails in [SECONDS], not Espresso's default 60.
 *
 * ⚠ Why it exists (2026-10-14): something left running by an earlier test kept the main looper busy,
 * and every later test that waits for idle sat out the full 60 s before `AppNotIdleException`. 22 of
 * them turned a 6-minute suite into 28. A leak must stay a failure, so the timeout is short, not gone:
 * a test that needs longer than this to settle is itself the bug.
 *
 * ⚠⚠ It also APPLIES the global snapshot's writes (2026-10-23). Compose's own applier (`GlobalSnapshotManager`)
 * starts once per JVM and, once an earlier test killed it, nothing applied a write made outside composition: the
 * idle check saw `Snapshot.current.hasPendingChanges()` for ever. 11 to 18 tests of DescribeDialog, PromptToolbar,
 * ErrorDetails, ModelMenu, FaceEditSheet, SwipeTabs failed at 5 s, a different set each run (whichever classes
 * shared that JVM), and each passed alone. Measured by [dump]: pending = true, one apply = false, no writer thread.
 *
 * ⚠⚠ It must be the OUTER rule: `@get:Rule(order = FastIdle.OUTER)` (2026-12-22). Under Robolectric the Compose rule waits for
 * idle BEFORE the test body. With rules of equal order this one ran inside it, so a write a background thread made between two
 * tests, in a JVM whose applier was dead, was applied by nobody: that first wait sat out 60 s and the body never ran
 * (WanSheetTest in the 1.6.427 and 1.6.456 suites). `FastIdleOrderTest` holds it, `TestHygieneTest` checks every class.
 */
class FastIdle : ExternalResource() {
    private var applier: ObserverHandle? = null

    /** ⭐ On an idle timeout, say WHAT kept the app busy: recomposers, the global snapshot, the main looper, our threads. */
    private fun applyWithDump(base: org.junit.runners.model.Statement, description: org.junit.runner.Description) =
        super.apply(object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                try {
                    base.evaluate()
                } catch (e: Throwable) {
                    if ("did not get idle" in e.message.orEmpty()) dump(description)
                    throw e
                }
            }
        }, description)

    private fun dump(description: org.junit.runner.Description) {
        val out = StringBuilder("FastIdle: ${description.displayName} never went idle\n")
        runCatching {
            for (r in androidx.compose.runtime.Recomposer.runningRecomposers.value) {
                out.append("  recomposer pending=${r.hasPendingWork} changes=${r.changeCount}\n")
            }
            out.append("  snapshot pending=${Snapshot.current.hasPendingChanges()}\n")
            android.os.Looper.getMainLooper().dump({ out.append("  ").append(it).append('\n') }, "")
        }
        // ⚠ A thread an earlier test left running, writing state: the app's frames of every live thread.
        for ((t, stack) in Thread.getAllStackTraces()) {
            val ours = stack.filter { "com.abrah.nightmare" in it.className }
            if (ours.isNotEmpty() && t != Thread.currentThread()) {
                out.append("  thread ${t.name}: ").append(ours.take(4).joinToString(" < ")).append('\n')
            }
        }
        System.err.println(out.toString().lines().take(80).joinToString("\n"))
    }

    private var testClass: String? = null

    override fun apply(base: org.junit.runners.model.Statement, description: org.junit.runner.Description): org.junit.runners.model.Statement {
        testClass = description.className
        return applyWithDump(base, description)
    }

    override fun before() {
        // ⚠ Its windows outlive it, and a later class would only say "did not get idle": it must be the last (app/build.gradle.kts).
        val last = ResultsFullscreenTest::class.java.name
        if (testClass == last) System.setProperty(LAST_RAN, "yes")
        else check(System.getProperty(LAST_RAN) == null) { "$testClass runs after $last in one JVM: that class must be the last" }
        // ⚠⚠ The model an earlier class of this JVM chose ([SelectedModel] is one per process): `SecondPictureTest` left Anima, and
        // `NarrowPhoneTest`, next in that JVM, drew an Anima flow (2026-12-29). Read again as at the app's start: nothing stored, so SD 1.5.
        firstModel()
        // ⚠⚠ A class's FIRST test gets [COLD_SECONDS] (2026-11-04): its first composition loads and JITs a whole screen
        // (ModelsScreen, ResultsScreen, HarnessScreen), and on a loaded PC that alone passed 5 s: the first test of
        // ResultsFullscreen, ResultsDelete and VideoDeleteConfirm failed "did not get idle" while the class's next
        // tests took 7.9 and 2.4 s (a 5.9 GB chunk push hashing beside the suite). A leak from an earlier class still
        // fails here, only later; every test after the first keeps [SECONDS].
        val cold = testClass?.let { warmed.add(it) } ?: false
        val secs = if (cold) COLD_SECONDS else SECONDS
        IdlingPolicies.setMasterPolicyTimeout(secs, TimeUnit.SECONDS)
        IdlingPolicies.setIdlingResourceTimeout(secs, TimeUnit.SECONDS)
        // ⭐ What `GlobalSnapshotManager` does, for this test only: a write queues one apply on the main looper.
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val queued = AtomicBoolean(false)
        applier = Snapshot.registerGlobalWriteObserver {
            if (queued.compareAndSet(false, true)) main.post { queued.set(false); Snapshot.sendApplyNotifications() }
        }
        Snapshot.sendApplyNotifications()
    }

    override fun after() {
        applier?.dispose()
        applier = null
        IdlingPolicies.setMasterPolicyTimeout(60, TimeUnit.SECONDS)
        IdlingPolicies.setIdlingResourceTimeout(26, TimeUnit.SECONDS)
    }

    companion object {
        /** ⚠ Outside the Compose rule: JUnit runs a lower order further out, and a rule without one has -1. */
        const val OUTER = -2

        const val SECONDS = 5L

        /** ⚠ A system property: each Robolectric sandbox has its own copy of this class, and the JVM is what they share. */
        internal const val LAST_RAN = "nightmare.test.last.ran"

        /** ⚠ The first test of each class: a cold screen's first composition, not a leak ([before]). */
        const val COLD_SECONDS = 30L

        /**
         * ⭐ [draw], the first drawing of a whole screen, with a class's first wait ([COLD_SECONDS]): on a PC's slow cores one pass of it alone
         * took over 5 s (2027-01-02). ⚠ Around that drawing only: what a test checks afterwards keeps [SECONDS].
         */
        fun opening(draw: () -> Unit) {
            fun within(secs: Long) { IdlingPolicies.setMasterPolicyTimeout(secs, TimeUnit.SECONDS); IdlingPolicies.setIdlingResourceTimeout(secs, TimeUnit.SECONDS) }
            within(COLD_SECONDS)
            try { draw() } finally { within(SECONDS) }
        }

        /** The model a fresh start has, whatever an earlier class chose. For a class without this rule that draws a flow. */
        internal fun firstModel() {
            if (SelectedModel.id != V1_MODEL || SelectedModel.res != ModelCatalog.SD15_NPU_RES) {
                SelectedModel.load(androidx.test.core.app.ApplicationProvider.getApplicationContext())
            }
        }

        /** ⚠ JVM-wide: the classes whose first test has run (test JVMs are recycled every 30 classes). */
        private val warmed: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
    }
}
