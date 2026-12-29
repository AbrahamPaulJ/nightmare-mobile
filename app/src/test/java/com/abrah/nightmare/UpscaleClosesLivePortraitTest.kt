package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.portrait.LivePortrait
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** ⭐ TG-092: an upscale lets go of the picture models as every render does, and never runs beside LivePortrait at work. */
@RunWith(RobolectricTestRunner::class)
class UpscaleClosesLivePortraitTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val busy = app.getString(R.string.run_upscale_liveportrait_busy)

    /** What an upscale by an upscaler nobody has says. */
    private fun upscale(quick: Boolean = false): String = runBlocking {
        val images = ImageStore()
        val id = images.put(android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888))
        val ctx = NodeCtx(WholeRenderHost(), images, app, onProgress = {})
        runCatching { UpscaleNode.upscaleTo(ctx, "out", Value.Image(id, 8, 8), "none_such", 4, quick) }.exceptionOrNull()?.message.orEmpty()
    }

    @Test
    fun atWorkItIsRefusedWithASentence() {
        val wait = UpscaleNode.portraitWaitMs
        UpscaleNode.portraitWaitMs = 300
        LivePortrait.idle.begin()
        try {
            assertEquals(busy, upscale())
            assertFalse("a render that is under way goes on", upscale(quick = true) == busy)
        } finally {
            LivePortrait.idle.end()
            UpscaleNode.portraitWaitMs = wait
        }
        assertTrue(upscale().let { it != busy && "none_such" in it })
    }

    /** ⭐ A face edit made while a long render ends: its upscale waits for it, and the render is kept. */
    @Test
    fun aMomentOfWorkIsWaitedFor() {
        LivePortrait.idle.begin()
        val edit = Thread { Thread.sleep(500); LivePortrait.idle.end() }.apply { start() }
        val said = upscale()
        assertFalse("it was still at work", LivePortrait.atWork)
        assertTrue(said, said != busy && "none_such" in said)
        edit.join()
    }

    /** ⚠ Read from the code: no test opens the NPU's graphs. Every upscale goes through this one function. */
    @Test
    fun theModelsGoBeforeTheBackendIsAsked() {
        val root = File("src/main/java/com/abrah/nightmare")
        val body = File(root, "CoreNodes.kt").readText().substringAfter("suspend fun upscaleTo(").substringBefore("private fun scaledTo(")
        val letGo = body.indexOf("PictureModels.releaseAll()")
        assertTrue("$letGo", letGo > 0 && letGo < body.indexOf("ctx.host.restore(") && letGo < body.indexOf("ctx.host.upscale("))
        val asks = root.walkTopDown().filter { it.extension == "kt" && Regex("""ctx\.host\.(upscale|restore)\(""").containsMatchIn(it.readText()) }
        assertEquals(listOf("CoreNodes.kt"), asks.map { it.name }.toList())
    }
}
