package com.abrah.nightmare.ui

import androidx.compose.runtime.Composable

/**
 * ⭐⭐ Ask for Android 13's POST_NOTIFICATIONS, once it would mean something: the ONE ask, called by every
 * action whose progress or state lives in a notification (a download, the API's listening notice).
 * ⚠ Ungranted, every notification is dropped in silence: the API switch never asked, and a tester read
 * "a notification shows while it listens" and saw none (2026-10-19).
 */
@Composable
fun rememberNotifyAsk(): () -> Unit {
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
}

/**
 * ⭐ The ask once at launch, when [ready] (a tester, 2026-12-01: the permission came only after he pressed Repair, so a
 * download started before it ran with no notification and was cut when the app closed). Every later action still calls
 * [rememberNotifyAsk], which does nothing once granted. ⚠ Once per install: a "No" is the person's answer.
 */
@Composable
fun AskNotifyOnceAtLaunch(ready: Boolean = true) {
    val ask = rememberNotifyAsk()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        val prefs = ctx.getSharedPreferences("nightmare", android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean("notify_asked_at_launch", false)) return@LaunchedEffect
        prefs.edit().putBoolean("notify_asked_at_launch", true).apply()
        ask()
    }
}
