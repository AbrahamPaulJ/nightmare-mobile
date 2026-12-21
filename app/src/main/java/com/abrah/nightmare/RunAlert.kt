package com.abrah.nightmare

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri

/**
 * ⭐⭐ A sound, and a notification when the app is out of sight, when a run ends (GitHub #79: "constantly checking my
 * phone for long generations is rough"). Opt-in ([Prefs.runSound]); each outcome has its own sound, picked with the
 * system's sound picker (an alarm, a bell, any notification sound), or the phone's default notification sound.
 *
 * ⚠ Only a run of [MIN_MS] or longer: a 3 s SD 1.5 render, run again and again, would chime on every press.
 * ⚠ A cancelled run says nothing: the person who pressed Cancel is looking at it.
 * ⭐⭐ In front, the sound is played here. Out of sight, the NOTIFICATION carries it: Android 17 silences, without a word,
 * an app that plays audio from the background with no foreground service, and a song's run has none (2026-12-19). A
 * channel's sound cannot be changed once it is made, so each sound has a channel of its own ([channelFor]) and the ones
 * no longer chosen are deleted. Without POST_NOTIFICATIONS the notification is dropped, so the sound is played here.
 */
object RunAlert {

    /** ⭐ Runs shorter than this end quietly. */
    const val MIN_MS = 15_000L

    private const val CHANNEL = "run_end"

    /** ⚠ Pure: the channel whose sound is [chosen]. */
    internal fun channelFor(chosen: String?): String =
        CHANNEL + "_" + (chosen?.takeIf { it.isNotBlank() }?.let { Integer.toHexString(it.hashCode()) } ?: "default")

    /**
     * ⚠⚠ Not [RunNotice.ID]: the two shared 4301 from 2026-11-14, and the bar's clearing at the end of a run cancelled this
     * notice 0.4 s after it was posted, its sound with it (seen in a phone's log, 2026-12-22).
     */
    internal const val ID = 4302

    /** ⭐ A new run's bar takes the place of the last run's notice ([RunNotice.progress]). */
    internal fun clear(ctx: Context) {
        runCatching { ctx.getSystemService(NotificationManager::class.java)?.cancel(ID) }
    }

    /** ⚠ Pure: whether a run that ended this way chimes. */
    internal fun chimes(on: Boolean, ms: Long, cancelled: Boolean): Boolean = on && !cancelled && ms >= MIN_MS

    /**
     * ⭐ Called once when a canvas run or a batch ends. [failure] is the reason a person reads, null when it worked.
     * Never throws: an alert must not be the thing that breaks the end of a run.
     */
    fun ended(ctx: Context, ms: Long, failure: String?, cancelled: Boolean = false) {
        if (!chimes(Prefs.runSound, ms, cancelled)) return
        val sound = if (failure == null) Prefs.runSoundDone(ctx) else Prefs.runSoundFailed(ctx)
        val told = !inFront() && runCatching { notify(ctx, ms, failure, sound) }.getOrDefault(false)
        if (!told) runCatching { play(ctx, sound) }
    }

    /** ⭐ The sound to play: the chosen one, or the phone's default notification sound when none is chosen. */
    internal fun soundFor(chosen: String?): Uri =
        chosen?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) } ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

    fun play(ctx: Context, chosen: String?) {
        val r = RingtoneManager.getRingtone(ctx, soundFor(chosen)) ?: return
        r.audioAttributes = attributes()
        r.play()
    }

    private fun attributes() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** ⭐ A sound's name for Settings ("Default" when none is chosen). */
    fun nameOf(ctx: Context, chosen: String?): String =
        if (chosen.isNullOrBlank()) ctx.getString(R.string.run_sound_default)
        else runCatching { RingtoneManager.getRingtone(ctx, Uri.parse(chosen))?.getTitle(ctx) }.getOrNull()
            ?: ctx.getString(R.string.run_sound_default)

    /** ⚠ In front = an activity of ours on screen; the keep-alive service alone ranks lower. */
    private fun inFront(): Boolean = runCatching {
        ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }.importance <=
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }.getOrDefault(true)

    /** ⭐ True when the notification, and so its sound, was posted. */
    internal fun notify(ctx: Context, ms: Long, failure: String?, sound: String?): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.areNotificationsEnabled()) return false
        val keep = setOf(channelFor(Prefs.runSoundDone(ctx)), channelFor(Prefs.runSoundFailed(ctx)))
        nm.notificationChannels.filter { it.id.startsWith(CHANNEL) && it.id !in keep }.forEach { nm.deleteNotificationChannel(it.id) }
        val channel = channelFor(sound)
        nm.createNotificationChannel(
            NotificationChannel(channel, ctx.getString(R.string.run_end_channel), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { setSound(soundFor(sound), attributes()) },
        )
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val took = formatTook(ms)
        val n = Notification.Builder(ctx, channel)
            .setSmallIcon(if (failure == null) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(ctx.getString(if (failure == null) R.string.run_end_done else R.string.run_end_failed, took))
            .apply { if (failure != null) setContentText(failure).setStyle(Notification.BigTextStyle().bigText(failure)) }
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(ID, n)
        return true
    }

    /** ⚠ Pure: "45 s", "2 min 13 s", "1 h 4 min". */
    internal fun formatTook(ms: Long): String {
        val s = ms / 1000
        return when {
            s < 60 -> "$s s"
            s < 3600 -> "${s / 60} min ${s % 60} s"
            else -> "${s / 3600} h ${s % 3600 / 60} min"
        }
    }
}
