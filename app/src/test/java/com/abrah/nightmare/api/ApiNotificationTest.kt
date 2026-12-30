package com.abrah.nightmare.api

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ local-api-6: the "listening" notification wrote its address once, at start, and kept the home address after the
 * phone moved to other Wi-Fi or a tailnet came up later.
 */
@RunWith(RobolectricTestRunner::class)
class ApiNotificationTest {
    @Test
    fun theNotificationFollowsTheAddressWhenTheNetworkChanges() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val ctrl = Robolectric.buildService(ApiService::class.java, Intent(ctx, ApiService::class.java))
        val service = ctrl.create().get()
        var now = listOf("192.168.7.4")
        service.listAddresses = { now }
        ctrl.startCommand(0, 1)
        try {
            val nm = shadowOf(ctx.getSystemService(NotificationManager::class.java))
            fun text() = nm.getNotification(ApiService.NOTIFICATION_ID)?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            assertEquals("192.168.7.4:${ApiSettings.PORT}", text())
            now = listOf("10.1.2.3")
            shadowOf(Looper.getMainLooper()).idleFor(ApiService.ADDRESS_CHECK_MS, TimeUnit.MILLISECONDS)
            assertEquals("10.1.2.3:${ApiSettings.PORT}", text())
        } finally {
            ctrl.destroy()
        }
    }

    /** ⭐ Its tap did nothing: the one notice that did not open the app. */
    @Test
    fun aTapOnItOpensTheApp() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val ctrl = Robolectric.buildService(ApiService::class.java, Intent(ctx, ApiService::class.java))
        ctrl.create().get().listAddresses = { listOf("192.168.7.4") }
        ctrl.startCommand(0, 1)
        try {
            val n = shadowOf(ctx.getSystemService(NotificationManager::class.java)).getNotification(ApiService.NOTIFICATION_ID)
            val tap = shadowOf(n.contentIntent)
            assertEquals(true, tap.isActivityIntent)
            assertEquals(com.abrah.nightmare.MainActivity::class.java.name, tap.savedIntent.component?.className)
        } finally {
            ctrl.destroy()
        }
    }
}
