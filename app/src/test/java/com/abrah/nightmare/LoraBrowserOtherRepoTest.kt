package com.abrah.nightmare

import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import com.abrah.nightmare.ui.LoraBrowserContent
import com.abrah.nightmare.ui.NightmareTheme
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * ⭐ Review round four: a download is known by its FILE. A Hugging Face file's version id is its path in the repo, the
 * same in every repo that uses the usual name (audit A05-1 fixed "Installed" and the part file for it). The download in
 * flight and its failure were still told apart by that id, so while one repo's file came down, the same-named file of
 * any other repo showed its progress and a Cancel that stopped it, and afterwards its error.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class LoraBrowserOtherRepoTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()

    private val repoJson by lazy {
        JSONObject(javaClass.classLoader!!.getResourceAsStream("lora/hf_repo.json")!!.readBytes().decodeToString())
    }

    /** The one file of [repo], as the browser reads it from the site's answer. */
    private fun fileOf(repo: String) = LoraSources.parseHfFiles(repo, repoJson, LoraSources.Target.SDXL).single()

    /** ⚠ Over the LoRA size limit: its download is refused before any connection is made, so the test needs no network. */
    private val first = fileOf("someone/first").let { it.copy(file = it.file!!.copy(bytes = LoraSources.MAX_LORA_BYTES + 1)) }
    private val second = fileOf("other/second")

    private fun hit(repo: String, name: String, v: LoraSources.Version) =
        LoraSources.Hit(LoraSources.Source.HUGGINGFACE, repo, name, null, null, 1, false, listOf(v), "https://example.com")

    /** What the view model holds for the first repo's download: while it runs, and once it has failed. */
    private fun stateOfTheFirstDownload(): Pair<Pair<String, ModelInstaller.Progress>?, Pair<String, Throwable>?> {
        val vm = HarnessViewModel(app)
        try {
            vm.downloadLora("First", first)
            val running = vm.loraFetch
            repeat(400) {
                if (vm.loraFetchError != null) return@repeat
                shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
                Thread.sleep(5)
            }
            return running to vm.loraFetchError
        } finally { vm.viewModelScope.cancel() }
    }

    private fun show(fetch: Pair<String, ModelInstaller.Progress>?, fetchError: Pair<String, Throwable>?) = rule.setContent {
        NightmareTheme {
            Column {
                LoraBrowserContent(
                    kind = LoraSources.Kind.LORA, initialTarget = LoraSources.Target.SDXL, installed = emptySet(), fetch = fetch,
                    fetchError = fetchError, busy = false, civitaiKey = "", mature = false, onSaveKey = {}, onDownload = { _, _ -> },
                    onCancel = {},
                    search = { _, _, _, _, _ -> LoraSources.Page(listOf(hit("someone/first", "First", first), hit("other/second", "Second", second)), null) },
                    details = { h, _ -> h },
                )
            }
        }
    }

    private val refused = hasText("MB is too large", substring = true)

    @Test
    fun theTwoFilesShareAnIdAndNotAKey() {
        assertEquals("a Hugging Face version id is the path in the repo", first.id, second.id)
        assertNotEquals(first.fetchKey, second.fetchKey)
        // ⚠ A version with no file to download is still known by its id.
        assertEquals(second.id, second.copy(file = null).fetchKey)
    }

    @Test
    fun anotherReposFileOfTheSameNameShowsNoProgressAndNoError() {
        val (running, failed) = stateOfTheFirstDownload()
        assertNotNull("the download was in flight", running)
        assertNotNull("and was refused", failed)
        show(running, failed)
        rule.waitForIdle()
        rule.onNodeWithText("Second").performClick()
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.cancel)).assertDoesNotExist()
        rule.onNode(refused).assertDoesNotExist()
        rule.onNodeWithText(app.getString(R.string.download)).assertIsDisplayed()
    }

    /** ⚠ The file that WAS downloading still shows both: its own card is the one the state belongs to. */
    @Test
    fun theFilesOwnCardShowsItsProgressAndItsError() {
        val (running, failed) = stateOfTheFirstDownload()
        show(running, failed)
        rule.waitForIdle()
        rule.onNodeWithText("First").performClick()
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.cancel)).assertIsDisplayed()
        rule.onNode(refused).assertIsDisplayed()
    }
}
