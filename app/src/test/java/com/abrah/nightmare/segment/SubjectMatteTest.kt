package com.abrah.nightmare.segment

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The mask editor's Auto matte ([SubjectMatte]): Audit A10-2 and CHECK-E's missed 1. */
// ⚠ Native graphics: the matte is an ALPHA_8 bitmap, which the legacy shadows refuse.
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class SubjectMatteTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun photo(seed: Int) = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt() or seed) }
    private fun grey() = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFFFFFFF.toInt()) }

    @After
    fun clean() {
        SubjectMatte.forgetMemory()
        File(ctx.filesDir, "rmbg_matte").deleteRecursively()
    }

    /** ⭐ A cancelled Auto has no note and no matte: nothing is added. Nor with a note, nor without the matte. */
    @Test
    fun autoAddsTheSubjectOnlyWithItsMatteInHand() {
        assertTrue(SubjectMatte.autoAdds(null, there = true))
        assertFalse(SubjectMatte.autoAdds(null, there = false))
        assertFalse(SubjectMatte.autoAdds("", there = false))
        assertFalse(SubjectMatte.autoAdds("", there = true))
        assertFalse(SubjectMatte.autoAdds("failed", there = true))
    }

    /** ⭐ The matte outlives the cache folder (Clean temp files, Android's own low-storage sweep) and a restart. */
    @Test
    fun theMatteSurvivesAnEmptiedCacheFolderAndARestart() {
        val p = photo(0x112233)
        SubjectMatte.put(ctx, p, grey())
        ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        SubjectMatte.forgetMemory()
        assertNotNull(SubjectMatte.cached(ctx, p))
    }

    /** A matte an older version left in the cache folder is still found. */
    @Test
    fun aMatteFromTheCacheFolderMovesOver() {
        val p = photo(0x445566)
        SubjectMatte.put(ctx, p, grey())
        val kept = File(ctx.filesDir, "rmbg_matte").listFiles()!!.single()
        val old = File(File(ctx.cacheDir, "rmbg_matte").apply { mkdirs() }, kept.name)
        kept.copyTo(old, overwrite = true)
        kept.delete()
        SubjectMatte.forgetMemory()
        assertNotNull(SubjectMatte.cached(ctx, p))
        assertFalse(old.exists())
    }

    @Test
    fun theFolderKeepsItsNewestMattes() {
        val dir = File(ctx.filesDir, "rmbg_matte").apply { mkdirs() }
        repeat(SubjectMatte.KEEP + 5) { i -> File(dir, "old$i.png").apply { writeText("x"); setLastModified(1_000_000L + i * 1000L) } }
        SubjectMatte.put(ctx, photo(0x778899), grey())
        assertEquals(SubjectMatte.KEEP, dir.listFiles()!!.size)
        assertFalse(File(dir, "old0.png").exists())
    }
}
