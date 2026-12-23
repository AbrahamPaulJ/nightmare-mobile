package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.defaultWorkflow
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ A result's flow opens with that result on its Output, and its clip when it has one (found driving the phone, 2026-11-08). */
@RunWith(RobolectricTestRunner::class)
class ResultFlowOutputTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val store = ResultsStore(File(app.filesDir, "results"))

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    private fun bitmap() = Bitmap.createBitmap(32, 16, Bitmap.Config.ARGB_8888)
    private fun output() = vm.canvas.workflow.graph.nodes.first { it.type == MediaOutputNode.name }

    /** The picture is decoded off the main thread, so wait for it (a bound, never a sleep to a guess). */
    private fun awaitPreview(id: String) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (vm.canvas.previews[id] != null) return
            Thread.sleep(25)
        }
    }

    private fun until(tries: Int = 200, ok: () -> Boolean) {
        repeat(tries) { shadowOf(Looper.getMainLooper()).idle(); if (ok()) return; Thread.sleep(25) }
    }

    @Test
    fun aPictureShowsOnTheOutputWithNoClip() {
        val r = store.keep(bitmap(), "img_a", defaultWorkflow(), NODE_TYPES, "1", "m", "a cat")
        vm.openResultFlow(r.id)
        val out = output().id
        awaitPreview(out)
        val shown = vm.canvas.previews[out]
        assertNotNull(shown)
        assertEquals(2f, shown!!.second, 0.01f)
        assertNull(vm.canvas.videos[out])
    }

    /** ⭐ The bin only clears the canvas for a picture opened from Results (the user, 2026-12-23); a Run's own autosaved one still goes. */
    @Test
    fun theBinThenLeavesTheResultInTheStore() {
        val r = store.keep(bitmap(), "img_c", defaultWorkflow(), NODE_TYPES, "1", "m", "a cat", auto = true)
        val clip = File(app.cacheDir, "c.mp4").apply { writeBytes(ByteArray(2048) { 7 }) }
        val v = store.keep(bitmap(), "img_d", defaultWorkflow(), NODE_TYPES, "1", "m", "a cat", video = clip, auto = true)
        vm.refreshResults(); until { vm.resultsRead }
        for (id in listOf(r.id, v.id)) {
            vm.openResultFlow(id)
            val out = output().id
            awaitPreview(out)
            assertNotNull(vm.canvas.previews[out])
            vm.clearOutput(out)
            assertNull("the canvas is cleared", vm.canvas.previews[out])
            // ⚠ Files go on IO: asked at once, a result about to be deleted would still be there.
            until(tries = 20) { store.read(id) == null }
            assertNotNull("the result stays", store.read(id))
        }
        // ⚠ The control: the same picture as a Run's own goes with the bin.
        vm.fromResults.clear()
        vm.openResultFlow(r.id); awaitPreview(output().id); vm.fromResults.clear()
        vm.clearOutput(output().id)
        until { store.read(r.id) == null }
        assertNull(store.read(r.id))
    }

    @Test
    fun aClipsFlowShowsItsPosterAndKeepsTheClip() {
        val src = File(app.cacheDir, "clip.mp4").apply { writeBytes(ByteArray(2048) { 7 }) }
        val r = store.keep(bitmap(), "img_b", defaultWorkflow(), NODE_TYPES, "1", "m", "a cat", video = src)
        vm.openResultFlow(r.id)
        val out = output().id
        awaitPreview(out)
        assertNotNull(vm.canvas.previews[out])
        assertEquals(store.clipFile(r.id)!!.path, vm.canvas.videos[out])
    }

    /** ⭐ GitHub #180: the saved file's two places (the `parameters` text and the `nightmare` JSON) name the version that made it, or none. */
    @Test
    fun aSavedPictureNamesTheVersionThatMadeItOrNone() {
        fun kept(id: String, version: String?) = store.keep(bitmap(), id, defaultWorkflow(), NODE_TYPES, "1", "m", "a cat", version = version)
        val stored = kept("v_a", "1.6.389")
        val reported = kept("v_b", null).also { store.keepLog(it.id, "Nightmare full log\n\napp: 1.6.369 (676)\n") }
        val neither = kept("v_c", null)
        vm.refreshResults(); until { vm.resultsRead }
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (vm.resultPngInfo(neither.id, always = true) != null) return@repeat
            Thread.sleep(25)
        }
        for ((r, want) in listOf(stored to "1.6.389", reported to "1.6.369", neither to null)) {
            val info = vm.resultPngInfo(r.id, always = true)!!
            val json = org.json.JSONObject(info.json)
            assertEquals(want, if (json.has("version")) json.getString("version") else null)
            assertEquals(want?.let { "Version: Nightmare $it" }, Regex("Version: Nightmare \\S+").find(info.parameters)?.value)
        }
    }
}
