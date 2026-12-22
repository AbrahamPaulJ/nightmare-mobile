package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit A05-4: a deleted LoRA's note, star and weight went to whatever file next had its name. */
@RunWith(RobolectricTestRunner::class)
class LoraForgetTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val dir = BackendProcess.lorasDir(ctx).apply { mkdirs() }
    private val f = File(dir, "style.safetensors")

    @After
    fun clean() {
        dir.deleteRecursively()
        ctx.getSharedPreferences("lora_library", 0).edit().clear().commit()
    }

    private fun land(text: String) {
        val was = LoraLibrary.held(ctx, f)
        copyWhole(f) { text.byteInputStream() }
        LoraLibrary.landed(ctx, f, was)
    }

    private fun dress() {
        LoraNotes.write(dir, f.name, "my trigger")
        LoraLibrary.setFavourite(ctx, f.name, true)
        LoraLibrary.rememberWeight(ctx, f.name, 0.6)
        LoraLibrary.setFolder(ctx, f.name, "People")
        LoraLibrary.setBase(ctx, f.name, LoraLibrary.Base.SDXL)
        LoraLibrary.markUsed(ctx, f.name)
    }

    private fun delete() { LoraLibrary.leaving(ctx, f); assertTrue(f.delete()) }

    @Test
    fun theSameFileGetsItsSettingsBack() {
        land("weights A")
        dress()
        delete()
        assertEquals("kept on Delete", "my trigger", LoraNotes.read(dir)[f.name])
        land("weights A")
        assertEquals("my trigger", LoraNotes.read(dir)[f.name])
        assertTrue(f.name in LoraLibrary.favourites(ctx))
        assertEquals(0.6, LoraLibrary.lastWeight(ctx, f.name)!!, 1e-9)
    }

    @Test
    fun anotherFileOfThatNameStartsClean() {
        land("weights A")
        dress()
        delete()
        land("weights B")
        assertNull(LoraNotes.read(dir)[f.name])
        assertFalse(f.name in LoraLibrary.favourites(ctx))
        assertNull(LoraLibrary.lastWeight(ctx, f.name))
        assertNull(LoraLibrary.folders(ctx)[f.name])
        assertNull(LoraLibrary.baseOverrides(ctx)[f.name])
        assertNull(LoraLibrary.uses(ctx)[f.name])
        // …and what is written for the new one is its own from now on.
        dress()
        land("weights B")
        assertEquals("my trigger", LoraNotes.read(dir)[f.name])
    }

    /** ⚠ A LoRA deleted before the app kept that record: nobody knows which file it was, so nothing is thrown away. */
    @Test
    fun withNoRecordNothingIsForgotten() {
        dress()
        land("weights A")
        assertEquals("my trigger", LoraNotes.read(dir)[f.name])
    }
}
