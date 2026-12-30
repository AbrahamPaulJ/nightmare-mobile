package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ CHECK-D: a content filter that is ON never shows a result it could not look at. It did in three places: the
 * model's session would not open, the picture had left the 12-entry store, and a clip's frames could not be read
 * (scored 0, and that 0 was cached for the clip's path).
 */
@RunWith(RobolectricTestRunner::class)
class ContentFilterBlindTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val images = ImageStore()
    private val scoreFn = ContentFilter.scoreFn
    private val clipFrames = ContentFilter.clipFrames
    private fun bitmap() = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)

    @Before
    fun on() {
        // Installed: the model's file at its size, and its revision stamp.
        val dir = ContentFilter.dir(ctx).apply { mkdirs() }
        sparseFile(File(dir, "opennsfw2.onnx"), ContentFilter.BYTES)
        File(dir, ".rev").writeText(ContentFilter.REVISION.toString())
        Prefs.setContentFilter(ctx, true)
        ContentFilter.forgetScores()
    }

    @After
    fun off() {
        Prefs.setContentFilter(ctx, false)
        ContentFilter.scoreFn = scoreFn
        ContentFilter.clipFrames = clipFrames
        ContentFilter.forgetScores()
        ContentFilter.dir(ctx).deleteRecursively()
    }

    @Test
    fun aPictureTheModelCouldNotScoreIsNotShown() {
        val id = images.put(bitmap())
        ContentFilter.scoreFn = { _, _ -> null }   // the session would not open
        assertEquals(ctx.getString(R.string.filter_could_not_check), ContentFilter.screen(ctx, images, Value.Image(id, 8, 8)))
        assertNull("nothing cached as clean", ContentFilter.cachedScore(id))
        // The model back: the same picture is looked at, and shown.
        ContentFilter.scoreFn = { _, _ -> 0.1f }
        assertNull(ContentFilter.screen(ctx, images, Value.Image(id, 8, 8)))
    }

    @Test
    fun aPictureNoLongerInTheStoreIsNotShown() {
        ContentFilter.scoreFn = { _, _ -> 0.1f }
        assertEquals(ctx.getString(R.string.filter_could_not_check), ContentFilter.screen(ctx, images, Value.Image("img_gone", 8, 8)))
    }

    @Test
    fun aClipWhoseFramesCannotBeReadIsNotShownAndNotCachedAsClean() {
        val poster = images.put(bitmap())
        val clip = Value.Video("/nowhere/clip.mp4", 16, 8, 8, poster)
        ContentFilter.scoreFn = { _, _ -> 0.1f }
        ContentFilter.clipFrames = { _, _ -> false }   // the clip would not open
        assertEquals(ctx.getString(R.string.filter_could_not_check), ContentFilter.screen(ctx, images, clip))
        assertNull(ContentFilter.cachedScore(clip.path))
        // Opened, but not one frame came out of it.
        ContentFilter.clipFrames = { _, _ -> true }
        assertEquals(ctx.getString(R.string.filter_could_not_check), ContentFilter.screen(ctx, images, clip))
        assertNull(ContentFilter.cachedScore(clip.path))
        // A frame the model could not score.
        var calls = 0
        ContentFilter.scoreFn = { _, _ -> if (calls++ == 0) 0.1f else null }
        ContentFilter.forgetScores()
        ContentFilter.clipFrames = { _, each -> each(bitmap()); true }
        assertEquals(ctx.getString(R.string.filter_could_not_check), ContentFilter.screen(ctx, images, clip))
        assertNull(ContentFilter.cachedScore(clip.path))
    }

    @Test
    fun aClipThatWasLookedAtIsDecidedByItsFrames() {
        val poster = images.put(bitmap())
        val clip = Value.Video("/somewhere/clip.mp4", 16, 8, 8, poster)
        ContentFilter.scoreFn = { _, _ -> 0.1f }
        ContentFilter.clipFrames = { _, each -> each(bitmap()) && each(bitmap()); true }
        assertNull(ContentFilter.screen(ctx, images, clip))
        assertEquals(0.1f, ContentFilter.cachedScore(clip.path)!!, 0f)
        // One frame over the line hides it, even when the next frame could not be scored.
        ContentFilter.forgetScores()
        var n = 0
        ContentFilter.scoreFn = { _, _ -> when (n++) { 0 -> 0.1f; 1 -> 0.9f; else -> null } }
        val hidden = ContentFilter.screen(ctx, images, clip)!!
        assertEquals(true, hidden.startsWith("the content filter hid this result"))
    }

    @Test
    fun theFilterOffLooksAtNothing() {
        Prefs.setContentFilter(ctx, false)
        ContentFilter.scoreFn = { _, _ -> error("not asked while the filter is off") }
        assertNull(ContentFilter.screen(ctx, images, Value.Image("img_gone", 8, 8)))
        assertNull(ContentFilter.screen(ctx, images, Value.Video("/nowhere/clip.mp4", 16, 8, 8, "img_gone")))
    }
}
