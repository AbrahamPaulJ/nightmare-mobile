package com.abrah.nightmare

import android.app.Notification
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

/**
 * ⭐ A download's hold on Android 14 and newer ([DownloadJob]): the job holds, the download never waits for it to start,
 * and only a job the system stopped with the app out of sight makes it wait. ⚠ Robolectric records a job and starts
 * none: Android's part is done here by hand ([begin], [DownloadJob.onStopJob]).
 */
@RunWith(RobolectricTestRunner::class)
class DownloadJobTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val scheduler = app.getSystemService(JobScheduler::class.java)
    private val shown = mutableListOf<Notification>()

    @Before
    fun fresh() {
        RunWakeLock.resetForTest()
        BackendKeepAliveService.resetForTest()
        DownloadJob.resetForTest()
        DownloadJob.enabled = true
        DownloadJob.show = { _, _, n -> shown += n }
        scheduler.cancelAll()
        while (shadowOf(app).nextStartedService != null) Unit
        while (shadowOf(app).nextStoppedService != null) Unit
    }

    /** ⚠ The scope first: clearing `installing` starts the next queued download in it. */
    @After
    fun stop() {
        vm.viewModelScope.cancel()
        vm.installing = null
        vm.importLatch = null
        DownloadJob.resetForTest()
        RunWakeLock.resetForTest()
        BackendKeepAliveService.resetForTest()
    }

    private val params: JobParameters get() = Shadow.newInstanceOf(JobParameters::class.java)
    private fun job(): JobInfo? = scheduler.allPendingJobs.singleOrNull()
    private fun service(): DownloadJob = Robolectric.buildService(DownloadJob::class.java).create().get()

    /** Android starting the job that was asked for. */
    private fun begin(): DownloadJob = service().also { assertTrue("a download holds it", it.onStartJob(params)) }

    private fun keepAliveStarts(): Int {
        var n = 0
        while (true) {
            val start = shadowOf(app).nextStartedService ?: return n
            if (start.component?.className == BackendKeepAliveService::class.java.name) n++
        }
    }

    @Test
    fun aDownloadAsksForTheTransferJobAndNotForTheService() {
        vm.installing = "pose-tool"
        val asked = job()
        assertNotNull(asked)
        assertTrue(asked!!.isUserInitiated)
        assertEquals("the special-use service is not for downloads here", 0, keepAliveStarts())
        assertTrue(RunWakeLock.heldForTest())
    }

    /** ⚠ setRequiredNetworkType wants a network Google's check has passed; in some countries none ever does. */
    @Test
    fun anyNetworkWithInternetWillDo() {
        vm.installing = "pose-tool"
        val network = job()!!.requiredNetwork!!
        assertTrue(network.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
        assertFalse(network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
        assertFalse("mobile data too", network.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
        assertFalse("a VPN too", network.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
    }

    @Test
    fun aBuildWithoutItKeepsTheService() {
        DownloadJob.enabled = false
        vm.installing = "pose-tool"
        assertNull(job())
        assertEquals(1, keepAliveStarts())
        assertTrue("it is on since 1.6.489 (the owner, 2026-12-27)", BuildConfig.TRANSFER_JOB)
    }

    /** ⚠ Android 13 has no such job, whatever the build says. Only the number is changed: an Android 13 of its own took 8 s to start. */
    @Test
    fun androidThirteenKeepsTheService() {
        val real = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 33)
        try {
            assertFalse(DownloadJob.used)
            vm.installing = "pose-tool"
            assertNull(job())
            assertEquals(1, keepAliveStarts())
            BackendIdle.visible()
            assertNull(job())
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", real)
        }
    }

    /** ⚠ Android allows the job for network transfers only. */
    @Test
    fun anImportKeepsTheServiceAndMrJsModelsDoNot() {
        vm.importLatch = "picked.gguf"
        vm.installing = "picked.gguf"
        assertNull(job())
        assertEquals(1, keepAliveStarts())
        vm.installing = null
        vm.importLatch = "mrj_one"
        vm.installing = "mrj_one"
        assertNotNull(job())
    }

    @Test
    fun itShowsTheSameNotificationAndEndsWithTheDownload() {
        vm.installing = "pose-tool"
        val job = begin()
        assertEquals(
            app.getString(R.string.notification_downloading),
            shown.single().extras.getString(Notification.EXTRA_TEXT),
        )
        assertFalse(shadowOf(job).isJobFinished)
        vm.installing = null
        assertTrue("given back", shadowOf(job).isJobFinished)
        assertFalse("and not to be started again", shadowOf(job).isRescheduleNeeded)
        assertFalse(RunWakeLock.heldForTest())
    }

    /** ⭐ A hold that ends at once: the job may still be on its way. */
    @Test
    fun aDownloadThatEndsBeforeItsJobStarts() {
        vm.installing = "pose-tool"
        vm.installing = null
        assertNull("taken back", job())
        assertFalse("one that was on its way ends itself", service().onStartJob(params))
        assertTrue(shown.isEmpty())
    }

    /** ⭐ A refusal costs the hold and nothing else: no crash, no wait, and no special-use service either. */
    @Test
    fun aRefusedJobLeavesTheDownloadRunning() {
        shadowOf(scheduler).failOnJob(4202)
        vm.installing = "pose-tool"
        BackendIdle.hidden()
        assertFalse(DownloadJob.paused)
        assertEquals("pose-tool", vm.installing)
        assertTrue(RunWakeLock.heldForTest())
        assertEquals(0, keepAliveStarts())
    }

    /** ⭐ Accepted and never started: the download does not wait for it. */
    @Test
    fun aJobThatNeverStartsHoldsNothingUp() {
        vm.installing = "pose-tool"
        BackendIdle.hidden()
        assertNotNull(job())
        assertFalse(DownloadJob.paused)
        vm.installing = null
        assertNull(job())
    }

    @Test
    fun stoppedOutOfSightItWaitsUntilTheJobIsBack() {
        vm.installing = "pose-tool"
        val job = begin()
        BackendIdle.hidden()
        assertFalse("out of sight is not a stop", DownloadJob.paused)
        assertTrue("start it again when you can", job.onStopJob(params))
        assertTrue(DownloadJob.paused)
        assertTrue("it may be unpacking, which needs no network", RunWakeLock.heldForTest())
        assertEquals("the download is still there", "pose-tool", vm.installing)

        begin()
        assertFalse(DownloadJob.paused)
        assertTrue(RunWakeLock.heldForTest())
        vm.installing = null
        assertFalse(RunWakeLock.heldForTest())
    }

    @Test
    fun openingTheAppEndsTheWaitAndAsksForAJobAgain() {
        vm.installing = "pose-tool"
        val job = begin()
        BackendIdle.hidden()
        job.onStopJob(params)
        scheduler.cancelAll()
        BackendIdle.visible()
        assertFalse(DownloadJob.paused)
        assertNotNull(job())
        assertTrue(RunWakeLock.heldForTest())
    }

    /** ⚠ The app in sight behaves as before the job: the downloader's own tries decide. */
    @Test
    fun stoppedInSightNothingWaits() {
        BackendIdle.visible()
        vm.installing = "pose-tool"
        assertTrue(begin().onStopJob(params))
        assertFalse(DownloadJob.paused)
    }

    @Test
    fun aCancelWhileItWaitsGivesEverythingBack() {
        vm.installing = "pose-tool"
        val job = begin()
        BackendIdle.hidden()
        job.onStopJob(params)
        vm.installing = null
        assertFalse(DownloadJob.paused)
        assertFalse(RunWakeLock.heldForTest())
        assertFalse("nothing left to start again", job.onStopJob(params))
    }

    @Test
    fun aChangeOfNetworkIsNotAnEnd() {
        vm.installing = "pose-tool"
        val job = begin()
        BackendIdle.hidden()
        job.onNetworkChanged(params)
        assertFalse(shadowOf(job).isJobFinished)
        assertFalse(DownloadJob.paused)
    }

    /** ⭐ A loaded model and a download end on their own clocks: the model's service, the download's job. */
    @Test
    fun aLoadedModelKeepsItsOwnHold() {
        BackendKeepAliveService.hold(app, BackendKeepAliveService.BACKEND)
        val service = Robolectric.buildService(BackendKeepAliveService::class.java, shadowOf(app).nextStartedService)
            .create().startCommand(0, 1).get()
        vm.installing = "pose-tool"
        val job = begin()
        vm.installing = null
        assertTrue(shadowOf(job).isJobFinished)
        assertNull("the model still holds the service", shadowOf(app).nextStoppedService)
        assertFalse(shadowOf(service).isStoppedBySelf)

        vm.installing = "pose-tool"
        val second = begin()
        BackendKeepAliveService.release(app, BackendKeepAliveService.BACKEND)
        assertNotNull(shadowOf(app).nextStoppedService)
        assertFalse("the download still holds its job", shadowOf(second).isJobFinished)
    }

    /** ⭐ Swiped from recents: the model goes, the download and its job stay. */
    @Test
    fun aSwipeLeavesTheDownloadItsJob() {
        vm.installing = "pose-tool"
        val job = begin()
        BackendIdle.exited("removed from recents")
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(shadowOf(job).isJobFinished)
        assertFalse(DownloadJob.paused)
        assertEquals("pose-tool", vm.installing)
    }

    /** ⭐ One job for the queue: out of sight a second one would be refused. */
    @Test
    fun aQueuedModelKeepsTheSameJob() {
        val caps = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")
        DeviceProbe.measuredForTest(caps)
        val nap = ModelInstaller.nap
        try {
            Prefs.setDownloadBase(app, "http://127.0.0.1:1/")
            ModelInstaller.nap = {}
            val spec = ModelCatalog.builtIn.first { it.licence == null && it.buildFor(caps) != null }
            vm.installing = "pose-tool"
            val job = begin()
            vm.installModel(spec)
            BackendIdle.hidden()
            shadowOf(scheduler).failOnJob(4202)
            vm.installing = null
            assertEquals("the queued one started", spec.id, vm.installing)
            assertFalse("under the same job", shadowOf(job).isJobFinished)
            val until = System.currentTimeMillis() + 20_000
            while (vm.installing != null && System.currentTimeMillis() < until) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertNull("it ended", vm.installing)
            assertTrue("and the job with it", shadowOf(job).isJobFinished)
        } finally {
            ModelInstaller.nap = nap
            DeviceProbe.measuredForTest(null)
            Prefs.setDownloadBase(app, Prefs.HF_ORIGIN)
        }
    }

    /** ⭐ A job is a context of its own, as a service is: its buttons follow the language chosen in Settings. */
    @Test
    fun itsNotificationIsInTheLanguagePicked() {
        try {
            AppLanguage.choose(app, "ko")
            val korean = app.getString(R.string.notification_exit)
            vm.installing = "pose-tool"
            begin()
            assertEquals(korean, shown.single().actions.last().title.toString())
            AppLanguage.choose(app, "en")
            assertTrue("the control: the two differ", korean != app.getString(R.string.notification_exit))
        } finally {
            AppLanguage.choose(app, "")
        }
    }

    /** ⚠ The button on the job's notification starts a service that nothing holds: it must not stay. */
    @Test
    fun freeMemoryOnItsNotificationLeavesNoServiceBehind() {
        val tap = android.content.Intent(app, BackendKeepAliveService::class.java).setAction("com.abrah.nightmare.FREE_MEMORY")
        val service = Robolectric.buildService(BackendKeepAliveService::class.java, tap).create().startCommand(0, 1).get()
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    private val notices = app.getSystemService(android.app.NotificationManager::class.java)
    private fun row(): Notification? = notices.activeNotifications.singleOrNull { it.id == 4201 }?.notification
    private fun rowText(): String = row()?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString()

    /** ⭐ The one line that says it waits comes 150 ms after the last "downloading", and reaches the shade. */
    @Test
    fun theShadeSaysAtOnceThatItWaits() {
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(5))
        vm.installing = "pose-tool"
        vm.tickProgress(ModelInstaller.Progress("downloading", 40, 100))
        assertTrue(rowText(), rowText().contains("downloading"))
        vm.tickProgress(ModelInstaller.Progress("reconnecting", 43, 100))
        assertTrue(rowText(), rowText().contains("reconnecting"))
        vm.tickProgress(ModelInstaller.Progress("downloading", 44, 100))
        assertTrue(rowText(), rowText().contains("downloading"))
        vm.tickProgress(ModelInstaller.Progress("downloading", 90, 100))
        assertTrue("the rest keeps its second: ${rowText()}", rowText().contains("44"))
        DownloadNotice.clear(app)
    }

    /** A row as a process that is gone left it: posted, and nobody here knows of it. */
    private fun leftRow(ongoing: Boolean) {
        DownloadNotice.clear(app)
        notices.notify(4201, Notification.Builder(app, "downloads").setContentTitle("SDXL").setOngoing(ongoing).build())
    }

    /** ⭐ Android ended the app during a wait and starts the job in a new process: nothing is downloading there. */
    @Test
    fun aJobInANewProcessTakesTheOldRowAway() {
        leftRow(ongoing = true)
        assertFalse(service().onStartJob(params))
        assertNull(row())
    }

    /** ⚠ In the process that had the download, the row already says how it ended. */
    @Test
    fun aJobThatComesTooLateLeavesTheOutcome() {
        vm.installing = "pose-tool"
        vm.installing = null
        DownloadNotice.done(app, "SDXL", ok = true)
        assertFalse(service().onStartJob(params))
        assertNotNull(row())
        DownloadNotice.clear(app)
    }

    @Test
    fun openingTheAppTakesAwayARowThatOnlyClaimsToDownload() {
        leftRow(ongoing = false)
        HarnessViewModel(app).viewModelScope.cancel()
        assertNotNull("an outcome stays", row())
        leftRow(ongoing = true)
        HarnessViewModel(app).viewModelScope.cancel()
        assertNull(row())
    }

    /** ⭐ The phone may sleep while the downloader itself waits, over one connection and over four, and not a moment longer. */
    @Test
    fun onlyAWaitingDownloadLetsThePhoneSleep() {
        val nap = ModelInstaller.nap
        val min = ModelInstaller.parallelMinBytes
        try {
            for (parallel in listOf(false, true)) {
                ModelInstaller.parallelMinBytes = if (parallel) 1L shl 16 else Long.MAX_VALUE
                vm.installing = "pose-tool"
                val job = begin()
                BackendIdle.hidden()
                job.onStopJob(params)
                assertTrue(DownloadJob.paused)
                assertTrue("nothing waits yet", RunWakeLock.heldForTest())
                val slept = java.util.concurrent.atomic.AtomicBoolean()
                val until = System.nanoTime() + 10_000_000_000L
                ModelInstaller.nap = {
                    Thread.sleep(1)
                    if (!RunWakeLock.heldForTest()) slept.set(true)
                    if (slept.get() || System.nanoTime() > until) synchronized(slept) { if (DownloadJob.paused) begin() }
                }
                val dest = java.io.File(app.cacheDir, "rest-$parallel.bin")
                runCatching { ModelInstaller.fetch("http://127.0.0.1:1/f", dest, 5_000_000, "downloading", {}) }
                ModelInstaller.discard(dest)
                assertTrue("parallel=$parallel", slept.get())
                assertTrue("and awake again", RunWakeLock.heldForTest())
                vm.installing = null
                assertFalse("the count is right", RunWakeLock.heldForTest())
                BackendIdle.visible()
            }
        } finally {
            ModelInstaller.nap = nap
            ModelInstaller.parallelMinBytes = min
        }
    }

    /** ⚠ A commute with many gaps: Android's own pauses begin at 30 s and double. */
    @Test
    fun itsFirstPauseIsTheShortestAndroidAllows() {
        vm.installing = "pose-tool"
        assertEquals(10_000L, job()!!.initialBackoffMillis)
        assertEquals(JobInfo.BACKOFF_POLICY_EXPONENTIAL, job()!!.backoffPolicy)
    }

    /** ⚠ The first model ends its unpacking during a wait, and the queued one takes over the job that is to come back. */
    @Test
    fun theNextInTheQueueWaitsForTheSameJob() {
        vm.installing = "pose-tool"
        val job = begin()
        BackendIdle.hidden()
        job.onStopJob(params)
        scheduler.cancelAll()
        DownloadJob.hold(app, "the next one")
        assertNull("not asked for again", job())
        assertTrue(DownloadJob.paused)
        begin()
        assertFalse(DownloadJob.paused)
    }
}
