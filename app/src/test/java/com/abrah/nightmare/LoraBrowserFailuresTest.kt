package com.abrah.nightmare

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.abrah.nightmare.ui.LoraBrowserContent
import com.abrah.nightmare.ui.NightmareTheme
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ Audit A13-5, A13-7: what Get LoRAs says when a page does not load, and when a model has no file for it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class LoraBrowserFailuresTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
    private fun hit(i: Int) = LoraSources.Hit(LoraSources.Source.CIVITAI, "$i", "Model $i", null, null, 1, false, emptyList(), "https://example.com")

    private fun show(kind: LoraSources.Kind = LoraSources.Kind.LORA, search: (String?) -> LoraSources.Page) = rule.setContent {
        NightmareTheme {
            Column {
                LoraBrowserContent(
                    kind = kind, initialTarget = if (kind == LoraSources.Kind.LORA) LoraSources.Target.SD15 else LoraSources.Target.ANIMA, installed = emptySet(), fetch = null,
                    fetchError = null, busy = false, civitaiKey = "k", mature = false, onSaveKey = {}, onDownload = { _, _ -> },
                    onCancel = {}, search = { _, _, _, _, cursor -> search(cursor) }, details = { h, _ -> h },
                )
            }
        }
    }

    @Test
    fun aFailedLoadMoreIsSaidAtTheButtonAndGoesWhenItWorks() {
        var fail = true
        show { cursor ->
            if (cursor == null) LoraSources.Page(List(20) { hit(it) }, "next")
            else if (fail) throw LoraSources.Failure.Http(503)
            else LoraSources.Page(listOf(hit(99)), "more")
        }
        val more = app.getString(R.string.lb_load_more)
        val said = hasText("503", substring = true)
        rule.waitForIdle()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(more))
        rule.onNodeWithText(more).performClick()
        rule.waitForIdle()
        rule.onNode(said).assertIsDisplayed()
        fail = false
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(more))
        rule.onNodeWithText(more).performClick()
        rule.waitForIdle()
        rule.onNode(said).assertDoesNotExist()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Model 0"))
        rule.onNode(said).assertDoesNotExist()
    }

    /** ⭐ A second Download was grey with no word: it can be tapped while another runs, and is grey during a render as before. */
    @Test
    fun downloadStaysOnBesideAnotherDownload() {
        val file = LoraSources.LoraFile("a.safetensors", 10L shl 20, null, "https://example.com/a")
        val hit = hit(1).copy(versions = listOf(LoraSources.Version("7", "v1", "SD 1.5", emptyList(), file)))
        var downloading by mutableStateOf(true)
        var asked = 0
        rule.setContent {
            NightmareTheme {
                Column {
                    LoraBrowserContent(
                        initialTarget = LoraSources.Target.SD15, installed = emptySet(), fetch = null, fetchError = null, busy = true,
                        downloading = downloading, civitaiKey = "k", mature = false, onSaveKey = {}, onDownload = { _, _ -> asked++ },
                        onCancel = {}, search = { _, _, _, _, _ -> LoraSources.Page(listOf(hit), null) }, details = { h, _ -> h },
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Model 1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.download)).performClick()
        assertEquals(1, asked)
        downloading = false
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.download)).assertIsNotEnabled()
    }

    @Test
    fun aTapBesideAnotherDownloadSaysWhatToWaitFor() {
        val vm = HarnessViewModel(app)
        try {
            val other = ModelCatalog.byId(V1_MODEL)!!
            vm.installing = other.id
            vm.downloadLora("Cat", LoraSources.Version("7", "v1", "SD 1.5", emptyList(), LoraSources.LoraFile("a.safetensors", 10, null, "https://example.com/a")))
            assertEquals(other.id, vm.installing)
            assertEquals(app.getString(R.string.download_wait_for, other.label), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        } finally {
            vm.viewModelScope.cancel()
            vm.installing = null
        }
    }

    /** ⚠ Two Hugging Face repos, one file name: the version's id is the same, and the second Download did nothing and said nothing. */
    @Test
    fun aSecondRepoWithTheSameFileNameIsToldToWaitToo() {
        val vm = HarnessViewModel(app)
        fun of(repo: String) = LoraSources.Version("lora.safetensors", "main", "SDXL 1.0", emptyList(),
            LoraSources.LoraFile("lora.safetensors", 10, null, "http://127.0.0.1:1/$repo/resolve/main/lora.safetensors"))
        try {
            org.robolectric.shadows.ShadowToast.reset()
            vm.downloadLora("Cat", of("alice/cat"))
            vm.downloadLora("Cat", of("alice/cat"))
            assertEquals("the same one again says nothing", null, org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
            vm.downloadLora("Dog", of("bob/dog"))
            assertEquals(app.getString(R.string.download_wait_for, "Cat"), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        } finally {
            vm.viewModelScope.cancel()
            vm.installing = null
        }
    }

    /** ⚠ Get checkpoints spoke of LoRAs, and of another site it does not have. */
    @Test
    fun theCheckpointPageSpeaksOfCheckpoints() {
        show(LoraSources.Kind.CHECKPOINT) { throw LoraSources.Failure.OtherFamily("SDXL") }
        rule.waitForIdle()
        val said = app.getString(R.string.lb_err_other_family_checkpoint, "SDXL") + " " + app.getString(R.string.lb_checkpoint_convert)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(said))
        rule.onNodeWithText(said).assertIsDisplayed()
    }

    @Test
    fun nothingFoundAmongCheckpointsNamesNoOtherSite() {
        show(LoraSources.Kind.CHECKPOINT) { LoraSources.Page(emptyList(), null) }
        rule.waitForIdle()
        val said = app.getString(R.string.lb_no_results_checkpoints)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(said))
        rule.onNodeWithText(said).assertIsDisplayed()
    }

    /** ⭐ Review round 2, network-clients-1: a site that answered is never "Could not reach the site". */
    @Test
    fun aFailureFromASiteThatAnsweredIsSaidInItsOwnWords() {
        val said = "not enough free space: need ~300 MB, have 120 MB"
        show { throw java.io.IOException(said) }
        rule.waitForIdle()
        rule.onNodeWithText(said).assertIsDisplayed()
    }

    @Test
    fun aConnectionThatNeverAnsweredIsCouldNotReachTheSite() {
        show { throw java.net.UnknownHostException("civitai.com") }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.lb_err_network, "civitai.com")).assertIsDisplayed()
    }

    /** ⭐ A download that gave up has a sentence of its own. One that dropped at 800 MB read "Could not reach the site". */
    @Test
    fun aDownloadThatDroppedIsNotASiteOutOfReach() {
        val said = "the download stopped short. 800 of 1007 MB arrived (x.safetensors). Download again to resume."
        show { throw ModelInstaller.GaveUp(said, java.net.SocketException("Connection reset")) }
        rule.waitForIdle()
        rule.onNodeWithText(said).assertIsDisplayed()
    }

    /** ⭐ …and Hugging Face out of reach is the sentence that names the mirror setting, as on the Models screen. */
    @Test
    fun aDownloadThatNeverReachedHuggingFaceNamesTheMirrorSetting() {
        show { throw ModelInstaller.NoAnswer("huggingface.co", false, "no answer", java.net.UnknownHostException("huggingface.co")) }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.download_hf_no_answer)).assertIsDisplayed()
    }

    /** ⚠ …but not on a phone with no network at all. */
    @Test
    fun aDownloadOnAPhoneWithNoNetworkSaysToCheckTheConnection() {
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.net.ConnectivityManager::class.java)).setDefaultNetworkActive(false)
        val said = "huggingface.co did not answer (x.safetensors). Check the connection, then download again."
        show { throw ModelInstaller.NoAnswer("huggingface.co", false, said, java.net.UnknownHostException("huggingface.co")) }
        rule.waitForIdle()
        rule.onNodeWithText("huggingface.co did not answer. Check the connection, then download again.").assertIsDisplayed()
    }

    @Test
    fun onlyConnectionFailuresCountAsNeverAnswered() {
        org.junit.Assert.assertTrue(com.abrah.nightmare.ui.neverAnswered(java.net.SocketTimeoutException("read timed out")))
        org.junit.Assert.assertTrue(com.abrah.nightmare.ui.neverAnswered(java.io.IOException(java.net.ConnectException("refused"))))
        // ⚠ Review round 2, network-clients-1: a connection dropped mid-download (Wi-Fi gone) is a network failure too.
        org.junit.Assert.assertTrue(com.abrah.nightmare.ui.neverAnswered(java.net.SocketException("Software caused connection abort")))
        org.junit.Assert.assertTrue(com.abrah.nightmare.ui.neverAnswered(java.net.SocketException("Connection reset")))
        org.junit.Assert.assertFalse(com.abrah.nightmare.ui.neverAnswered(java.io.IOException("HTTP 429 for https://civitai.com/x")))
        org.junit.Assert.assertFalse(com.abrah.nightmare.ui.neverAnswered(java.io.IOException("the download is damaged (SHA-256 does not match)")))
    }

    /** ⭐ Review round 2, network-clients-7: "Check it below" has a key field below it in the results list too. */
    @Test
    fun aRefusedKeyGetsItsFieldUnderTheNotice() {
        show { throw LoraSources.Failure.BadKey() }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.lb_err_bad_key)).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.lb_key_label)).assertIsDisplayed()
    }

    /** ⭐ Review round 2, network-clients-8: a gated repo is one sentence, not a reportable HTTP 401. */
    @Test
    fun aGatedRepoSaysSoInOneSentence() {
        show { throw LoraSources.Failure.Gated() }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.lb_err_gated)).assertIsDisplayed()
    }

    /** ⭐ A pasted link to another family's LoRA names the family, in place of "No LoRAs found". */
    @Test
    fun aLinkToAnotherFamilysLoraNamesTheFamily() {
        show { throw LoraSources.Failure.OtherFamily("Z-Image") }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.lb_err_other_family, "Z-Image")).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.lb_no_results)).assertDoesNotExist()
    }

    private fun version(id: String) = LoraSources.Version(
        id, "version $id", "Anima", emptyList(), LoraSources.LoraFile("$id.safetensors", 3L shl 30, null, "https://example.com/$id"),
    )

    /** Model 1's page in Get checkpoints: version 42 is a download kept after an import that failed, version 43 is not here. */
    private fun keptPage(repair: (String) -> Unit = {}, delete: (String, String) -> Unit = { _, _ -> }) {
        rule.setContent {
            NightmareTheme {
                Column {
                    LoraBrowserContent(
                        kind = LoraSources.Kind.CHECKPOINT, initialTarget = LoraSources.Target.ANIMA, installed = emptySet(), fetch = null,
                        fetchError = null, busy = false, civitaiKey = "k", mature = false, onSaveKey = {}, onDownload = { _, _ -> },
                        onDownloadCheckpoint = { _, v, _ -> repair(v.id) }, kept = setOf("42"),
                        onDeleteKept = { label, v -> delete(label, v.id) },
                        onCancel = {}, details = { h, _ -> h },
                        search = { _, _, _, _, _ -> LoraSources.Page(listOf(hit(1).copy(versions = listOf(version("42"), version("43")))), null) },
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Model 1"))
        rule.onNodeWithText("Model 1").performClick()
        rule.waitForIdle()
    }

    /** ⭐ A checkpoint downloaded whose import failed after it: its version offers Repair, the others Download. */
    @Test
    fun aKeptCheckpointOffersRepair() {
        val asked = mutableListOf<String>()
        keptPage(repair = { asked += it })
        rule.onNodeWithText(app.getString(R.string.mb_status_incomplete), substring = true).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.download)).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.repair)).performClick()
        org.junit.Assert.assertEquals(listOf("42"), asked)
    }

    /**
     * ⭐ Review round 3, second reading: a kept download (gigabytes) had only Repair, and went only with Settings, Clean temp
     * files. Its card has the ⋮ with Delete of a stopped download's row, and it asks first, as every Delete on Models does.
     */
    @Test
    fun aKeptCheckpointHasDeleteInItsMenuAndItAsksFirst() {
        val deleted = mutableListOf<Pair<String, String>>()
        keptPage(delete = { label, id -> deleted += label to id })
        val more = app.getString(R.string.mb_more)
        val delete = app.getString(R.string.delete)
        val title = app.getString(R.string.models_delete_title, "Model 1 version 42")
        // ⭐ One ⋮, the kept version's: the version that is not here has only Download.
        rule.onAllNodesWithContentDescription(more).assertCountEquals(1)
        rule.onNodeWithContentDescription(more).performClick()
        rule.onNodeWithText(delete).performClick()
        org.junit.Assert.assertEquals("Delete must ask, not delete", emptyList<Pair<String, String>>(), deleted)
        rule.onNodeWithText(title).assertExists()
        // ⭐ The cost, in the words of every downloaded model's Delete: 3 GB to free, 3 GB to fetch again.
        rule.onNodeWithText(app.getString(R.string.models_delete_downloaded_body, 3072L, 3072L)).assertExists()
        rule.onNodeWithText(app.getString(R.string.cancel)).performClick()
        rule.onNodeWithText(title).assertDoesNotExist()
        org.junit.Assert.assertEquals(emptyList<Pair<String, String>>(), deleted)
        // ⭐ Asked again and confirmed: once, with the name on the card and the version it is.
        rule.onNodeWithContentDescription(more).performClick()
        rule.onNodeWithText(delete).performClick()
        rule.onNodeWithText(delete).performClick()
        org.junit.Assert.assertEquals(listOf("Model 1" to "42"), deleted)
    }

    @Test
    fun aModelWithNoUsableFileSaysSo() {
        show { LoraSources.Page(listOf(hit(1)), null) }
        rule.waitForIdle()
        rule.onNodeWithText("Model 1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.lb_none_importable)).assertIsDisplayed()
    }
}
