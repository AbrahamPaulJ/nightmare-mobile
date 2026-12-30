package com.abrah.nightmare

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * ⭐⭐ Exists for ONE reason: while this is running, Android will not kill this
 * app's process to reclaim memory just because it left the foreground.
 *
 * ⚠⚠ **The gap this closes.** `BackendProcess` execs the native backend as a
 * plain child process from inside the ViewModel — it has no Android lifecycle
 * of its own, so to the OS it is just more memory held by an app that is no
 * longer in front. A backgrounded app holding ~1-3 GB for a resident SD/SDXL
 * pipeline is exactly what the low-memory killer reaches for first, and this
 * device's OEM (Samsung One UI) is known to be more aggressive about it than
 * stock Android. DreamUI's own `BackendService.kt` avoids this by running the
 * backend INSIDE a real foreground `Service` — `BackendProcess.kt`'s header
 * comment claims to follow that "almost verbatim", but only the process-launch
 * mechanics made the trip, not the Service/foreground half. User report,
 * 2026-09-18: the process dies in the background roughly 4 times in 10, and
 * the workflow/results are gone on return.
 *
 * ⇒ Rather than moving `BackendProcess`'s launch/relaunch/scheduler logic
 * into a Service body — real surgery on code `docs/ARCHITECTURE.md` §4
 * already measured carefully — this is a SEPARATE, minimal Service whose only
 * job is to hold `startForeground()` up for as long as a backend is resident.
 * Android's OOM adjustment is per PROCESS, not per component: any started
 * foreground service in this process is enough to keep the whole process
 * (and the native child hanging off it) out of the background-kill tier.
 * [BackendProcess] starts and stops it around its own start/stop/monitor.
 *
 * ⚠ Deliberately unimportant, same as [OpService]'s: `IMPORTANCE_LOW`, no
 * sound, a system icon — the price of the process priority, not a thing the
 * user is meant to act on.
 */
class BackendKeepAliveService : LanguageService() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // ⭐ The notification's Free memory: the service is already in the foreground (its notification is what was
        // tapped), so no new startForeground; the model goes unless a run is using it ([BackendIdle.freeNow]).
        if (intent?.action == ACTION_FREE) {
            BackendIdle.freeNow("Free memory in the notification")
            // ⚠ The same button on a download's own notification ([DownloadJob]) starts a service nothing holds: it ends here.
            if (synchronized(holders) { starting == 0 && holders.isEmpty() }) stopSelf(startId)
            return START_NOT_STICKY
        }
        // ⚠ FIRST, before anything else can throw — same trap OpService's own
        // comment names: a service started with startForegroundService() that
        // does not call startForeground() within ~5 s is killed outright.
        val n: Notification = notification(
            this, intent?.getStringExtra(EXTRA_TEXT) ?: getString(R.string.notification_keeping_model)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
        up = true
        // ⚠⚠ NOT_STICKY, and a null intent stops at once. It was STICKY ("only the priority to reassert"), but
        // the OS restarts a sticky service only after the PROCESS died, and the backend is that process's child:
        // the restart put "keeping model loaded" back up with no backend and no holder, so no `release()` ever
        // took it down. The hold is re-taken by the next launch ([BackendProcess]), never by the OS.
        if (intent == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        // ⚠⚠ Review four: the last hold may have ended before this start arrived ([release] waits for it then). Stopped
        // HERE, after startForeground. ⚠ By id: a newer start on its way keeps the service up.
        val idle = synchronized(holders) {
            starting = maxOf(0, starting - 1)
            starting == 0 && holders.isEmpty()
        }
        if (idle) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        up = false
        super.onDestroy()
    }

    /**
     * ⭐ The app was swiped out of recents. This service is what keeps the
     * process alive afterwards, so it is also what hears about it — the one
     * signal a swipe is guaranteed to send a started service. The release
     * stops this service in turn ([BackendProcess.stop]).
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        BackendIdle.closed(this, "removed from recents")
        super.onTaskRemoved(rootIntent)
    }

    companion object {
        private const val CHANNEL = "backend-keepalive"
        private const val NOTIFICATION_ID = 2

        private const val EXTRA_TEXT = "text"
        private const val ACTION_FREE = "com.abrah.nightmare.FREE_MEMORY"

        /** ⭐ The reasons the process is held up — see [hold]. */
        const val BACKEND = "backend"
        const val MOVE = "move"
        const val DOWNLOAD = "download"
        /** ⭐ A song: its engine is a process of its own, which [BACKEND] does not cover ([com.abrah.nightmare.music.SongHold]). */
        const val SONG = "song"
        /** ⭐ A run from its start to its end, also while no engine is up between two of its parts ([RunHold]). */
        const val RUN = "run"

        /**
         * ⭐ The service is really in the foreground. ⚠ A hold Android refused stays in [holders], so [holders] alone does not
         * say so: a [release] that then posted the next line left an ongoing notification with no service behind it.
         */
        @Volatile private var up = false

        /** Reason → the line the notification shows for it; the newest hold is shown. */
        private val holders = LinkedHashMap<String, String>()

        /**
         * ⭐ Starts asked of Android that [onStartCommand] has not answered with startForeground yet. Guarded by [holders].
         *
         * ⚠⚠ Review four: Android crashes an app that stops a service it started with startForegroundService() before
         * that service called startForeground() ("did not then call Service.startForeground()"). A hold that ends at
         * once does exactly that: a backend that exits as it starts (its release comes from the launch's own thread,
         * while the main thread has not delivered the start yet), a download refused in its first milliseconds. So a
         * [release] in that window stops nothing, and the start stops itself when it arrives with no hold left.
         */
        private var starting = 0

        /** ⚠ Tests only. */
        internal fun holdsForTest(): Set<String> = synchronized(holders) { holders.keys.toSet() }

        /** ⚠ Tests only: Robolectric records a start and never delivers it. */
        internal fun resetForTest() = synchronized(holders) { holders.clear(); starting = 0; up = false }

        /**
         * ⭐⭐ Hold the process up for [reason] — a resident backend, a models-folder move
         * ([ModelStorage]), a download. ⚠⚠ Counted BY REASON, because each ends on its own
         * clock: a download used to survive leaving the app only while a backend happened to
         * be resident, and once the backend was let go on leaving (1.6.046/053) nothing held a
         * minimised app's network — Android cut the socket mid-download, "Software caused
         * connection abort" (2026-10-11). The backend's stop must not end a download's hold.
         *
         * ⚠ Idempotent per reason. ⚠ Never throws: Android 12+ refuses a foreground start
         * from the background, and a hold is a priority, never the reason a job fails.
         */
        fun hold(context: Context, reason: String, text: String? = null) {
            val shown = text ?: context.getString(R.string.notification_keeping_model)
            // ⚠ Counted BEFORE the start is asked for: this may be a worker thread, and the start can arrive first.
            synchronized(holders) { holders.remove(reason); holders[reason] = shown; starting++ }
            start(context, reason, shown)
        }

        /** ⭐ The app is in front again: a hold Android refused in the background is asked for once more. Nothing when the service is up. */
        fun askAgain(context: Context) {
            val (reason, shown) = synchronized(holders) {
                if (up || starting > 0) return
                val last = holders.entries.lastOrNull() ?: return
                starting++
                last.key to last.value
            }
            start(context, reason, shown)
        }

        /** ⚠ Counted in [starting] by the caller. */
        private fun start(context: Context, reason: String, shown: String) {
            val intent = Intent(context, BackendKeepAliveService::class.java).putExtra(EXTRA_TEXT, shown)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure {
                // A refused start never arrives.
                synchronized(holders) { starting = maxOf(0, starting - 1) }
                android.util.Log.w("KeepAlive", "hold($reason) refused", it)
            }
        }

        /** ⭐ End [reason]'s hold; the service stops when it was the last one. */
        fun release(context: Context, reason: String) {
            val (rest, onItsWay) = synchronized(holders) {
                if (holders.remove(reason) == null) return
                holders.values.lastOrNull() to (starting > 0)
            }
            if (rest == null) {
                // ⚠ Not under a start still on its way ([starting]): that start stops itself.
                if (!onItsWay) context.stopService(Intent(context, BackendKeepAliveService::class.java))
            } else if (up) {
                // ⚠ notify(), not another start: a foreground START from the background is
                // refused, while updating a running service's notification is not.
                runCatching {
                    context.getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, notification(context, rest))
                }
            }
        }

        /**
         * ⭐ The notification's Exit: [launch] sent to the unexported [MainActivity.EXIT_ENTRY], the only way in that
         * [MainActivity.isExitRequest] honours.
         */
        internal fun exitIntent(context: Context, launch: Intent): Intent =
            Intent(launch).setClassName(context, MainActivity.EXIT_ENTRY)
                .putExtra(MainActivity.EXTRA_EXIT, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** ⚠ [DownloadJob] shows the same one. */
        internal fun notification(context: Context, text: String): Notification {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, context.getString(R.string.notification_model_loaded_channel), NotificationManager.IMPORTANCE_LOW)
                )
            }
            // ⭐ A tester, 2026-12-01: "pressing on your app notification does nothing, it should take you back to the
            // app. Add exit button from the notification." The tap reopens the task as it was; Exit goes through the
            // activity so a running download or render is asked about first ([MainActivity.EXTRA_EXIT]).
            val flags = android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?: Intent(context, MainActivity::class.java)
            val open = android.app.PendingIntent.getActivity(context, 0, Intent(launch), flags)
            val exit = android.app.PendingIntent.getActivity(context, 1, exitIntent(context, launch), flags)
            val free = android.app.PendingIntent.getService(
                context, 2, Intent(context, BackendKeepAliveService::class.java).setAction(ACTION_FREE), flags,
            )
            return Notification.Builder(context, CHANNEL)
                .setContentTitle("Nightmare")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(null, context.getString(R.string.notification_free_memory), free).build())
                .addAction(Notification.Action.Builder(null, context.getString(R.string.notification_exit), exit).build())
                .build()
        }
    }
}
