package com.abrah.nightmare.api

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.R
import com.abrah.nightmare.SelectedModel
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * ⭐⭐ Holds the API's server ([MiniHttp] → [NightmareApi]) while Settings → API is on.
 *
 * ⚠ A FOREGROUND service, and its notification is the point as much as the priority: a
 * phone listening on the network says so, with the address and a Stop button
 * (`docs/AGENT-API.md` §5). Started by the Settings switch and, when it was left on, at app
 * start ([syncWith]).
 */
class ApiService : Service() {

    private var server: MiniHttp? = null

    /** ⚠ The tests' only: what [addresses] would say. */
    internal var listAddresses: () -> List<String> = { addresses() }

    /**
     * ⚠⚠ local-api-6: the notification's address was written once, at start. After a move to other Wi-Fi, or a
     * tailnet that came up later, it showed an address the API no longer had. Looked at again every
     * [ADDRESS_CHECK_MS] (no permission needed, nothing posted unless it changed); a sleeping phone waits, and
     * nobody reads the notification then.
     */
    private val main = Handler(Looper.getMainLooper())
    private var shownText: String? = null
    private val addressCheck = object : Runnable {
        override fun run() {
            val text = addressText()
            if (shownText != null && text != shownText) {
                shownText = text
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
            }
            main.postDelayed(this, ADDRESS_CHECK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        main.postDelayed(addressCheck, ADDRESS_CHECK_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        if (intent?.action == ACTION_STOP) {
            ApiSettings.setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (server == null) {
            // ⚠ STICKY: after a process death this restarts with no activity, so it loads what OpService loads
            // (the HMX verdict, `Prefs.wanStream`, the mirror, the CivitAI key) or API renders run on defaults.
            com.abrah.nightmare.loadHeadlessState(this)
            val api = NightmareApi(applicationContext)
            server = MiniHttp(
                ApiSettings.PORT, api::handle, admit = api::authorized,
                onDrop = { why -> android.util.Log.w("NmApi", "dropped: $why") },
            ).also {
                try {
                    it.start()
                } catch (e: Exception) {
                    android.util.Log.w("NmApi", "the API could not listen on ${ApiSettings.PORT}: ${e.message}")
                    server = null
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
            goForeground()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacks(addressCheck)
        server?.stop()
        server = null
        super.onDestroy()
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.api_channel), NotificationManager.IMPORTANCE_LOW),
            )
        }
        val text = addressText()
        shownText = text
        val n = notification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun addressText(): String =
        listAddresses().joinToString("  ") { "$it:${ApiSettings.PORT}" }.ifEmpty { getString(R.string.api_no_network) }

    private fun notification(text: String): Notification {
        val stop = PendingIntent.getService(
            this, 0, Intent(this, ApiService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.api_listening_title))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.api_stop), stop).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "api"
        internal const val NOTIFICATION_ID = 8820
        internal const val ADDRESS_CHECK_MS = 15_000L
        private const val ACTION_STOP = "com.abrah.nightmare.api.STOP"

        /** ⭐ Start or stop the service to match the setting. */
        fun syncWith(ctx: Context) {
            val i = Intent(ctx, ApiService::class.java)
            if (ApiSettings.enabled(ctx)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i) else ctx.startService(i)
            } else {
                ctx.stopService(i)
            }
        }

        /** ⭐ The addresses a client on the LAN / tailnet would use — what Settings and the notification show. */
        fun addresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { MiniHttp.isLocalPeer(it) }
                .map { it.hostAddress.orEmpty() }
                .distinct()
        }.getOrDefault(emptyList())
    }
}
