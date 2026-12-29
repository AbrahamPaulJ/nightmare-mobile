package com.abrah.nightmare

import android.app.Application
import android.app.LocaleManager
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.LocaleList
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowApplication

/**
 * ⭐ The language picked in Settings stays ([AppLanguage]). One phone came back in its own language after every restart
 * of the screen, while Settings still showed the pick: it kept the per-app language and did not apply it.
 *
 * ⚠ This runtime is that phone: Robolectric's `LocaleManager` keeps what it is told and applies it to nothing. The
 * phone here speaks Russian, so a text in another language can only come from the app's own override.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ru")
class AppLanguageTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = app.getSharedPreferences("nightmare.prefs", Context.MODE_PRIVATE)

    /** What the phone's App languages page holds for this app, as tags; "" is its System default. */
    private var phonesPage: String
        get() = app.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags()
        set(tags) {
            app.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tags)
        }

    /** A text in one language, read with no help from [AppLanguage]: what the app must show. */
    private fun word(tags: String, id: Int = R.string.settings): String = app.createConfigurationContext(
        Configuration().apply { setLocales(LocaleList.forLanguageTags(tags)) },
    ).getString(id)

    /** The app's process ends and starts again. */
    private fun newProcess() = AppLanguage.start(app)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun withScreen(body: (ActivityController<LanguageProbe>) -> Unit) {
        LanguageProbe.restarts = 0
        Robolectric.buildActivity(LanguageProbe::class.java).setup().use(body)
    }

    private fun shown(screen: ActivityController<LanguageProbe>): String = screen.get().getString(R.string.settings)

    /** Home, another app, the phone's own Settings: left, and back in front. */
    private fun leaveAndReturn(screen: ActivityController<LanguageProbe>) {
        screen.pause().stop().restart().resume()
        idle()
    }

    @After
    fun backToThePhonesLanguage() = AppLanguage.choose(app, "")

    /** ⭐ The fault itself, on the app's own screen. ⚠ Attached only: nothing of the app starts. */
    @Test
    fun everyNewScreenIsInTheLanguagePicked() {
        assertEquals("the control: the phone speaks Russian", word("ru"), app.getString(R.string.settings))
        assertNotEquals("the control: the two languages differ here", word("ru"), word("en"))
        assertEquals("the control: this runtime reads English ahead of Russian", word("en"), word("en,ru"))
        AppLanguage.choose(app, "en")
        repeat(2) {
            val screen = Robolectric.buildActivity(MainActivity::class.java).get()
            assertEquals(word("en"), screen.getString(R.string.settings))
        }
    }

    /** ⭐ What brought the phone's language back: a restart by the phone, a floating window, leaving and returning. */
    @Test
    fun aRestartAResizeAndAReturnKeepTheLanguagePicked() {
        AppLanguage.choose(app, "en")
        withScreen { screen ->
            assertEquals(word("en"), shown(screen))
            screen.recreate()
            assertEquals("restarted", word("en"), shown(screen))
            val before = screen.get()
            screen.configurationChange(Configuration(before.resources.configuration).apply { fontScale += 0.5f })
            assertNotSame("the control: a larger font restarts the screen", before, screen.get())
            assertEquals("a larger font", word("en"), shown(screen))
            val now = screen.get()
            // ⚠ The probe is not in the manifest, so it restarts here; [TurnThePhoneTest] turns a screen with [MainActivity]'s flags.
            screen.configurationChange(Configuration(now.resources.configuration).apply { screenWidthDp -= 100 })
            assertEquals("resized", word("en"), shown(screen))
            leaveAndReturn(screen)
            assertEquals("left and returned", word("en"), shown(screen))
            assertEquals("the app asked for no restart of its own", 0, LanguageProbe.restarts)
        }
    }

    /** ⭐ Nobody picked a language: nothing is stored, no copy of the resources is made, no screen restarts. */
    @Test
    fun withNothingPickedNothingChanges() = withScreen { screen ->
        leaveAndReturn(screen)
        assertEquals(0, LanguageProbe.restarts)
        assertEquals(word("ru"), shown(screen))
        assertSame("the Application's resources", app.baseContext.resources, app.resources)
        assertSame("the screen's resources", app.baseContext.resources, screen.get().resources)
        assertFalse(prefs.contains("app_language"))
    }

    /** ⭐ The first start after the update: a language picked on an older version is only on the phone's page. */
    @Test
    fun aLanguagePickedOnAnOlderVersionIsKept() {
        phonesPage = "en"
        newProcess()
        assertEquals("en", AppLanguage.tag)
        withScreen { screen ->
            idle()
            assertEquals(word("en"), shown(screen))
            assertEquals("known before the first screen, so nothing restarts", 0, LanguageProbe.restarts)
        }
    }

    @Test
    fun aPickIsStoredAndWrittenToThePhonesPage() {
        AppLanguage.choose(app, "en")
        assertEquals("en", prefs.getString("app_language", null))
        assertEquals("en", phonesPage)
        AppLanguage.choose(app, "")
        assertEquals("", prefs.getString("app_language", null))
        assertEquals("", phonesPage)
    }

    /**
     * ⭐ The outside-change rule: what a person sets on the phone's page is taken over, System default included. A page
     * that only stays as it was changes nothing, also when it was never told about the pick (`tellPhone = false`).
     */
    @Test
    fun aPickStandsUntilThePhonesPageChanges() {
        AppLanguage.choose(app, "ko", tellPhone = false)
        newProcess()
        assertEquals("", phonesPage)
        assertEquals("ko", AppLanguage.tag)
        phonesPage = "ja"
        newProcess()
        assertEquals("ja", AppLanguage.tag)
        phonesPage = ""
        newProcess()
        assertEquals("", AppLanguage.tag)
    }

    /** ⭐ One restart, however many ask for it: two quick taps, the phone's own word about the pick, a return. */
    @Test
    fun aPickRestartsTheScreenOnce() = withScreen { screen ->
        AppLanguage.choose(app, "en")
        AppLanguage.choose(app, "ko")
        // ⚠ A phone that does apply the language tells the open screen as well, before the restart has run.
        screen.get().onConfigurationChanged(app.resources.configuration)
        idle()
        assertEquals(1, LanguageProbe.restarts)
        assertEquals(word("ko"), shown(screen))
        AppLanguage.choose(app, "ko")
        leaveAndReturn(screen)
        assertEquals("the same language again", 1, LanguageProbe.restarts)
    }

    /** ⭐ The phone's page used while the app was behind: taken over on the return, with one restart per change. */
    @Test
    fun aChangeOnThePhonesPageRestartsTheScreenOnce() = withScreen { screen ->
        for ((n, tag) in listOf("ko", "ja", "").withIndex()) {
            phonesPage = tag
            repeat(2) { leaveAndReturn(screen) }
            assertEquals("after \"$tag\"", n + 1, LanguageProbe.restarts)
            assertEquals(word(tag.ifEmpty { "ru" }), shown(screen))
        }
    }

    /** A phone that keeps [kept] when it is told "en": the value is changed before the app reads it back. */
    private inner class OddPhone(private val kept: String) : ContextWrapper(app) {
        override fun getSystemService(name: String): Any? {
            if (phonesPage == "en") phonesPage = kept
            return super.getSystemService(name)
        }
    }

    /**
     * ⭐⭐ Never a loop, and never a pick undone. The pick is the only write; the restart it causes only reads. What the
     * phone made of the pick is read back at once, so it is not taken for a person choosing something else.
     */
    private fun pickOnAPhoneThatKeeps(kept: String) = withScreen { screen ->
        AppLanguage.choose(OddPhone(kept), "en")
        assertEquals("the control: the phone kept its own form", kept, phonesPage)
        idle()
        repeat(3) { leaveAndReturn(screen) }
        assertEquals("the pick's own restart and no other", 1, LanguageProbe.restarts)
        assertEquals(word("en"), shown(screen))
        newProcess()
        assertEquals("en", AppLanguage.tag)
    }

    @Test
    fun aPhoneThatAddsTheRegionRestartsNothing() = pickOnAPhoneThatKeeps("en-US")

    @Test
    fun aPhoneThatKeepsNothingUndoesNothing() = pickOnAPhoneThatKeeps("")

    /** ⭐ The same when the phone rewrites the tag later, by itself, as often as it likes. */
    @Test
    fun aPhoneThatRewritesTheTagLaterRestartsNothing() {
        AppLanguage.choose(app, "en")
        withScreen { screen ->
            for (form in listOf("en-US", "en-GB", "en-US,ru-RU", "en")) {
                phonesPage = form
                screen.get().onConfigurationChanged(app.resources.configuration)
                leaveAndReturn(screen)
                assertEquals(form, 0, LanguageProbe.restarts)
                assertEquals(form, "en", AppLanguage.tag)
            }
        }
    }

    /** ⭐ The phone's own language changes under an open screen with nothing picked: Android left the restart to it. */
    @Test
    fun withNothingPickedTheScreenFollowsThePhone() = withScreen { screen ->
        RuntimeEnvironment.setQualifiers("ja")
        repeat(2) {
            screen.get().onConfigurationChanged(app.resources.configuration)
            idle()
        }
        assertEquals(1, LanguageProbe.restarts)
        assertEquals(word("ja"), shown(screen))
        assertEquals("", AppLanguage.tag)
    }

    @Test
    fun withALanguagePickedThePhonesOwnChangeRestartsNothing() {
        AppLanguage.choose(app, "en")
        withScreen { screen ->
            screen.get().onConfigurationChanged(
                Configuration(screen.get().resources.configuration).apply { setLocale(Locale.JAPANESE) },
            )
            idle()
            assertEquals(0, LanguageProbe.restarts)
            assertEquals(word("en"), shown(screen))
        }
    }

    /** ⭐ Toasts, the run's notifications and the view model's messages are read from the Application, not a screen. */
    @Test
    fun theApplicationsTextsFollowThePick() {
        for (tag in listOf("en", "ko", "")) {
            AppLanguage.choose(app, tag)
            assertEquals(word(tag.ifEmpty { "ru" }), app.getString(R.string.settings))
            assertEquals(tag.ifEmpty { "ru" }, Locale.getDefault().language)
        }
    }

    /** ⭐ A service is a context of its own: only [LanguageService] puts its notification in the language picked. */
    @Test
    fun aServicesNotificationIsInTheLanguagePicked() {
        AppLanguage.choose(app, "en")
        val service = Robolectric.buildService(BackendKeepAliveService::class.java).create().startCommand(0, 1)
        try {
            val note = shadowOf(service.get()).lastForegroundNotification
            val exit = R.string.notification_exit
            assertNotEquals("the control: the two languages differ here", word("ru", exit), word("en", exit))
            assertEquals(
                word("en", R.string.notification_keeping_model),
                note.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
            )
            assertEquals(
                listOf(R.string.notification_free_memory, exit).map { word("en", it) },
                note.actions.map { it.title.toString() },
            )
        } finally {
            service.destroy()
        }
    }

    /** What a screen takes from the phone beside its language. */
    private fun besideTheLanguage(c: Configuration) = listOf<Any>(
        c.uiMode, c.fontScale, c.densityDpi, c.screenWidthDp, c.screenHeightDp, c.smallestScreenWidthDp, c.orientation,
        c.screenLayout and (Configuration.SCREENLAYOUT_SIZE_MASK or Configuration.SCREENLAYOUT_LONG_MASK),
    )

    /** ⭐ Dark mode, font size, density and the window's size stay the phone's. */
    @Test
    @Config(qualifiers = "+w420dp-h900dp-night-xxhdpi", fontScale = 1.3f)
    fun onlyTheLanguageIsOverridden() {
        val phone = Configuration(app.resources.configuration)
        assertTrue("the control: dark", phone.isNightModeActive)
        assertEquals("the control: a larger font", 1.3f, phone.fontScale)
        AppLanguage.choose(app, "en")
        withScreen { screen ->
            val drawn = screen.get().resources.configuration
            assertEquals("en", drawn.locales[0].language)
            assertEquals(besideTheLanguage(phone), besideTheLanguage(drawn))
        }
        // ⚠ And later: Android lays the override over every new configuration in this way, so a change of mode, of font
        // or of window reaches a running app for as long as the override holds nothing but the language.
        val later = Configuration(phone).apply {
            uiMode = Configuration.UI_MODE_TYPE_NORMAL or Configuration.UI_MODE_NIGHT_NO
            fontScale = 2f
            densityDpi = 240
            screenWidthDp = 300
            screenHeightDp = 200
            smallestScreenWidthDp = 200
            orientation = Configuration.ORIENTATION_LANDSCAPE
        }
        val laidOver = Configuration(later).apply { updateFrom(AppLanguage.overrideFor("en", app)!!) }
        assertEquals("en", laidOver.locales[0].language)
        assertEquals(besideTheLanguage(later), besideTheLanguage(laidOver))
    }

    /** ⚠ The vision model's process shares the settings file, and two processes writing it lose each other's values. */
    @Test
    fun theVisionModelsProcessLeavesTheSettingsAlone() {
        phonesPage = "ko"
        fun startProcess(name: String) {
            ShadowApplication.setProcessName(name)
            val fresh = NightmareApp()
            shadowOf(fresh).callAttach(app.baseContext)
            fresh.onCreate()
        }
        startProcess("${app.packageName}:vlm")
        assertEquals("", AppLanguage.tag)
        assertFalse(prefs.contains("app_language"))
        startProcess(app.packageName)
        assertEquals("the control: the app's own process takes it over", "ko", AppLanguage.tag)
    }

    /** ⚠ What the manifest must say for any of this to run on a phone. */
    @Test
    fun theManifestHandsTheLanguageToTheApp() {
        assertTrue("the Application", app is NightmareApp)
        val flags = ActivityInfo.CONFIG_LOCALE or ActivityInfo.CONFIG_LAYOUT_DIRECTION or
            ActivityInfo.CONFIG_SCREEN_LAYOUT
        val handled = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0).configChanges
        assertEquals("Android must not restart the screen for a language as well", flags, handled and flags)

        // ⚠ A service in a process of its own (the vision model's) reads no text and has no language to follow.
        val services = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SERVICES)
            .services.orEmpty()
            // ⚠ A job cannot extend [LanguageService]: [DownloadJob] answers for its own texts (`DownloadJobTest`).
            .filter { it.name.startsWith("com.abrah.nightmare.") && ':' !in it.processName && it.name != DownloadJob::class.java.name }
            .map { it.name }
        assertTrue("found only $services; is the list read right?", services.size >= 3)
        assertEquals(
            "services whose texts stay in the phone's language",
            emptyList<String>(), services.filterNot { LanguageService::class.java.isAssignableFrom(Class.forName(it)) },
        )
    }
}

/** An empty screen: [LanguageActivity] alone, with the restarts it asks for counted. */
class LanguageProbe : LanguageActivity() {
    override fun recreate() {
        // ⚠ A screen that asks again from every new instance would keep `idle()` busy for ever; this fails instead.
        check(++restarts <= 10) { "the screen restarts for ever" }
        super.recreate()
    }

    companion object {
        var restarts = 0
    }
}
