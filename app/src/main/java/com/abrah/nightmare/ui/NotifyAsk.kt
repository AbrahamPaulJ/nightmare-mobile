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
 * ⭐⭐ Ask for Android 17's local network access ([com.abrah.nightmare.LocalNetwork]), then run [onAnswer] whatever the
 * answer was. With [notices], the notification permission goes in the SAME request (the API's switch needs both):
 * Android drops a second request made while one is open. [settings]: when Android no longer shows the question (refused
 * twice), open the app's page in the phone's settings, the only way left; for a button that says Allow, nowhere else.
 */
@Composable
fun rememberLanAsk(notices: Boolean = false, settings: Boolean = false, onAnswer: () -> Unit = {}): () -> Unit {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val answered = androidx.compose.runtime.rememberUpdatedState(onAnswer)
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { got ->
        answered.value()
        val lan = com.abrah.nightmare.LocalNetwork.PERMISSION
        val silent = got[lan] == false && (ctx as? android.app.Activity)?.shouldShowRequestPermissionRationale(lan) == false
        if (settings && silent) runCatching {
            ctx.startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", ctx.packageName, null),
                ),
            )
        }
    }
    return {
        val want = listOfNotNull(
            com.abrah.nightmare.LocalNetwork.PERMISSION.takeIf { !com.abrah.nightmare.LocalNetwork.allowed(ctx) },
            android.Manifest.permission.POST_NOTIFICATIONS.takeIf {
                notices && android.os.Build.VERSION.SDK_INT >= 33 &&
                    ctx.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED
            },
        )
        if (want.isEmpty()) answered.value() else ask.launch(want.toTypedArray())
    }
}

/**
 * ⭐ The ask once at launch, when [ready] (a tester, 2026-12-01: the permission came only after he pressed Repair, so a
 * download started before it ran with no notification and was cut when the app closed). Every later action still calls
 * [rememberNotifyAsk], which does nothing once granted. ⚠ Once per install: a "No" is the person's answer.
 *
 * ⭐ And the local network once, where something that needs it was left on ([com.abrah.nightmare.LocalNetwork.inUse]):
 * the update that began targeting SDK 37 took that access away from an API that had been answering for months.
 */
@Composable
fun AskNotifyOnceAtLaunch(ready: Boolean = true) {
    val ask = rememberNotifyAsk()
    val askLan = rememberLanAsk()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        val prefs = ctx.getSharedPreferences("nightmare", android.content.Context.MODE_PRIVATE)
        if (!prefs.getBoolean("notify_asked_at_launch", false)) {
            prefs.edit().putBoolean("notify_asked_at_launch", true).apply()
            ask()
        } else if (!prefs.getBoolean("lan_asked_at_launch", false) &&
            !com.abrah.nightmare.LocalNetwork.allowed(ctx) && com.abrah.nightmare.LocalNetwork.inUse(ctx)
        ) {
            prefs.edit().putBoolean("lan_asked_at_launch", true).apply()
            askLan()
        }
    }
}
