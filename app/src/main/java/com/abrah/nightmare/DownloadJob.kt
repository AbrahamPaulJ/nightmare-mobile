package com.abrah.nightmare

import android.app.Notification
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.res.Resources
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi

/**
 * ⭐ A download's hold on Android 14 and newer: Android's own job for a transfer the person started, in place of
 * [BackendKeepAliveService]. Only where the build says so ([BuildConfig.TRANSFER_JOB]).
 *
 * ⚠⚠ It HOLDS and nothing else. The download runs in the view model's scope and never waits for this job: one that is
 * refused, or accepted and never started, costs the hold and not the download.
 * ⚠⚠ For network transfers only, which is Android's rule for it: an import or a move of files keeps the service.
 * ⚠ One job for a whole queue: a job can only be asked for while the app is in sight, so it ends when nothing is left to
 * fetch, not between two models.
 *
 * When the system stops the job (no network, its time is up, the phone too hot) with the app out of sight, the
 * downloader closes its connections and waits ([paused]), with its files and the queue as they are. It goes on when the
 * job is back or the app is opened. ⚠ With the app in sight nothing waits: the downloader's own tries decide, as ever.
 * ⚠ "Stop" in the system's list of active apps ends the process, and no call here says so.
 */
class DownloadJob : JobService() {

    /** ⭐ As [LanguageService], which a job cannot extend: the notification in the language chosen in Settings. */
    override fun getResources(): Resources = AppLanguage.resources(baseContext, super.getResources())

    override fun onStartJob(params: JobParameters): Boolean = used && started(this, params)

    /** ⚠ True asks Android to start it again when its conditions are back. */
    override fun onStopJob(params: JobParameters): Boolean {
        if (used) Log.w(TAG, "stopped by the system, reason ${params.stopReason}")
        return stopped()
    }

    /** ⚠ Wi-Fi to mobile data and back: the job goes on, and the downloader asks again on the new network by itself. */
    override fun onNetworkChanged(params: JobParameters) {
        Log.i(TAG, "the network changed; the job goes on")
    }

    companion object {
        private const val TAG = "DownloadJob"
        private const val JOB_ID = 4202
        private const val NOTIFICATION_ID = 4203

        private val SHOW: (DownloadJob, JobParameters, Notification) -> Unit = { job, params, n ->
            if (used) job.setNotification(params, NOTIFICATION_ID, n, JOB_END_NOTIFICATION_POLICY_REMOVE)
        }

        /** ⚠ A variable for the tests only; the build decides. */
        @Volatile internal var enabled = BuildConfig.TRANSFER_JOB

        /** Whether downloads hold this job on this phone and in this build; the service otherwise. */
        @get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        val used: Boolean get() = enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

        // Everything below is guarded by this object.
        private var context: Context? = null
        /** The line the notification shows; null when no download holds the job. */
        private var text: String? = null
        private var running: Pair<DownloadJob, JobParameters>? = null
        /** Asked for, and not started or refused yet. */
        private var asked = false
        /** The system stopped it and said it would start it again. */
        private var cut = false
        private var inSight = true

        /** ⭐ The downloader's question before and during every connection: is it to wait? */
        @Volatile var paused = false
            private set

        /** ⭐ Hold the job until [release]. Idempotent. ⚠ Never throws: a hold is never the reason a download fails. */
        @Synchronized
        fun hold(context: Context, text: String) {
            if (!used) return
            this.context = context.applicationContext
            this.text = text
            // ⚠ One the system stopped comes back by itself. Asked for again out of sight it would only be refused.
            if (running == null && !asked && !cut) ask()
        }

        /**
         * ⭐ [block] fetches the parts an import lacks, up to several GB: under the job, IN ADDITION to the service that holds
         * the import. Nothing changes for a download that holds the job already.
         */
        fun <T> alongside(context: Context, block: () -> T): T {
            if (!used || synchronized(this) { text != null }) return block()
            hold(context, context.getString(R.string.notification_downloading))
            return try {
                block()
            } finally {
                release()
            }
        }

        /** ⭐ Nothing left to fetch. */
        @Synchronized
        fun release() {
            if (text == null) return
            text = null
            cut = false
            settle()
            awake()
            val was = running
            running = null
            asked = false
            if (was != null) was.first.jobFinished(was.second, false)
            else runCatching { scheduler()?.cancel(JOB_ID) }
        }

        /**
         * ⭐ The app came into sight, or left it ([BackendIdle]). In sight a job can be asked for again, and the download
         * goes on without waiting for it.
         */
        @Synchronized
        fun inSight(now: Boolean) {
            inSight = now
            if (used && now && text != null && running == null && !asked) ask()
            settle()
        }

        /** ⚠ A variable for the tests only: under them no system is there to take the notification. */
        internal var show: (DownloadJob, JobParameters, Notification) -> Unit = SHOW

        @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        @Synchronized
        private fun started(job: DownloadJob, params: JobParameters): Boolean {
            asked = false
            // ⚠ The download ended before the job began, or the process is a new one with no download in it.
            val line = text ?: run {
                // ⚠ A new process: the row of the download that died with the old one still says it is waiting. Not in a
                // process that had a download, whose row says how it ended.
                if (context == null) DownloadNotice.clear(job)
                return false
            }
            // ⚠⚠ FIRST: Android ends an app whose job of this kind shows no notification within ten seconds.
            show(job, params, BackendKeepAliveService.notification(job, line))
            running = job to params
            cut = false
            settle()
            Log.i(TAG, "started")
            return true
        }

        @Synchronized
        private fun stopped(): Boolean {
            // ⚠ One already given back ([release]): there is nothing to start again for it.
            if (text == null || running == null) return false
            running = null
            cut = true
            settle()
            return true
        }

        /** ⚠ A refusal leaves the download without a hold, and waiting for a job that will not come is over ([cut]). */
        @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        private fun ask() {
            val app = context ?: return
            // ⚠⚠ Not setRequiredNetworkType: that one also wants a network Google's own check has passed, which some
            // networks never do (mainland China), and the job would never start there. A VPN and mobile data will do.
            val network = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            val result = runCatching {
                scheduler()?.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(app, DownloadJob::class.java))
                        .setUserInitiated(true)
                        .setRequiredNetwork(network)
                        // ⚠ Every third stop adds a pause before Android starts it again. The default begins at 30 s. 10 s is the least it takes.
                        .setBackoffCriteria(10_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                        .build(),
                )
            }.onFailure { Log.w(TAG, "asking failed", it) }.getOrNull()
            asked = result == JobScheduler.RESULT_SUCCESS
            if (!asked) {
                cut = false
                Log.w(TAG, "refused; the download goes on without it")
            }
        }

        private fun scheduler(): JobScheduler? = context?.getSystemService(JobScheduler::class.java)

        /**
         * ⚠ The CPU's hold is not touched here: unpacking, a conversion or an import may be what is going on, and they need
         * no network. ⚠ A known limit: with the job stopped nothing holds the PROCESS for them (a service cannot be started
         * from the background), so Android may put them aside until the job is back or the app is opened.
         */
        private fun settle() {
            paused = text != null && cut && !inSight
        }

        private var resting = false

        /** ⭐ The downloader waits for the system and fetches nothing: the CPU may sleep ([RunWakeLock]) until [awake]. */
        @Synchronized
        fun rest() {
            if (text == null || resting) return
            resting = true
            RunWakeLock.end()
        }

        /** ⭐ …and it goes on. Idempotent, and nothing without a [rest]. */
        @Synchronized
        fun awake() {
            if (!resting) return
            resting = false
            context?.let { RunWakeLock.begin(it) }
        }

        /** ⚠ Tests only. */
        @Synchronized
        internal fun resetForTest() {
            context = null
            text = null
            running = null
            asked = false
            cut = false
            inSight = true
            paused = false
            resting = false
            enabled = BuildConfig.TRANSFER_JOB
            show = SHOW
        }
    }
}
