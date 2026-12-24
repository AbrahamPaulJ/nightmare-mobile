package com.abrah.nightmare

import android.content.ComponentName
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Only the notification's Exit closes the app: the launcher activity is exported, and any app in front could send
 * it the exit extra and close an idle Nightmare, dropping its model ([MainActivity.isExitRequest]).
 */
@RunWith(RobolectricTestRunner::class)
class ExitEntryTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val launch: Intent
        get() = app.packageManager.getLaunchIntentForPackage(app.packageName) ?: Intent(app, MainActivity::class.java)

    @Test
    fun theNotificationsExitIsHonoured() {
        val exit = BackendKeepAliveService.exitIntent(app, launch)
        assertEquals(ComponentName(app.packageName, MainActivity.EXIT_ENTRY), exit.component)
        assertTrue(MainActivity.isExitRequest(exit))
    }

    @Test
    fun anExitSentByAnotherAppIsIgnored() {
        val toLauncher = Intent().setClassName(app.packageName, MainActivity::class.java.name)
            .putExtra(MainActivity.EXTRA_EXIT, true)
        assertFalse("the exported launcher takes no exit", MainActivity.isExitRequest(toLauncher))
        val toHarness = Intent().setClassName(app.packageName, "com.abrah.nightmare.HarnessEntry")
            .putExtra(MainActivity.EXTRA_EXIT, true)
        assertFalse("nor the harness entry", MainActivity.isExitRequest(toHarness))
    }

    @Test
    fun aRelaunchFromRecentsDoesNotExitAgain() {
        val again = BackendKeepAliveService.exitIntent(app, launch).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        assertFalse(MainActivity.isExitRequest(again))
        assertFalse("the alias with no extra is a plain open", MainActivity.isExitRequest(Intent().setClassName(app, MainActivity.EXIT_ENTRY)))
    }

    @Test
    fun theExitAliasIsDeclaredAndNotExported() {
        val info = app.packageManager.getActivityInfo(ComponentName(app.packageName, MainActivity.EXIT_ENTRY), 0)
        assertFalse("no other app may start it", info.exported)
        assertEquals(MainActivity::class.java.name, info.targetActivity)
    }
}
