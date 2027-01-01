package com.abrah.nightmare.three

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DeviceProbe.Caps
import com.abrah.nightmare.NeedsDownload
import com.abrah.nightmare.segment.Cutout
import com.abrah.nightmare.segment.SubjectMatte
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Image to 3D's model ([Trellis]): where it is offered, what counts as installed, a damaged file; and the cut of its picture ([ObjectCut]). */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class TrellisTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val big = 11L shl 30

    @After fun down() { Trellis.delete(ctx); Cutout.delete(ctx) }

    private fun caps(arch: Int, soc: String, ram: Long = big, qualcomm: Boolean = true, measured: Boolean = true) = Caps(arch, 8, measured, soc, ram, qualcomm)

    @Test fun offeredFromThe8Gen2OnAndOnThe8sChips() {
        for ((arch, soc) in listOf(73 to "SM8550", 73 to "SM8635", 73 to "SM8735", 75 to "SM8650", 79 to "SM8750", 81 to "SM8850")) {
            assertTrue(soc, Trellis.offeredOn(caps(arch, soc)))
            assertEquals("run on an 8 Elite alone", soc != "SM8750", Trellis.experimentalOn(caps(arch, soc)))
        }
        for ((arch, soc) in listOf(69 to "SM8475", 68 to "SM8350", 73 to "SM7675")) assertFalse(soc, Trellis.offeredOn(caps(arch, soc)))
        assertFalse("no Snapdragon", Trellis.offeredOn(caps(79, "MT6991", qualcomm = false)))
        assertFalse("8 GB", Trellis.offeredOn(caps(79, "SM8750", ram = 7_500_000_000)))
        assertFalse(Trellis.experimentalOn(caps(69, "SM8475")))
        val unknown = caps(68, "", measured = false)
        assertFalse(unknown.known)
        assertTrue("an unknown chip is offered it, and told that it is not tried", Trellis.offeredOn(unknown) && Trellis.experimentalOn(unknown))
        try {
            com.abrah.nightmare.CpuFeatures.i8mmForTest = false
            assertFalse("its program would die there", Trellis.offeredOn(unknown))
        } finally { com.abrah.nightmare.CpuFeatures.i8mmForTest = null }
    }

    @Test fun sevenFilesOfTheEightBitSet() {
        assertEquals(6_362_106_624L, Trellis.BYTES)
        assertEquals(7, Trellis.PARTS.map { it.third }.toSet().size)
        assertTrue(Trellis.PARTS.all { it.third.length == 64 })
        assertTrue("a fixed revision", Regex("/resolve/[0-9a-f]{40}/q8/$").containsMatchIn(Trellis.FILES.base))
    }

    private fun sum(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** ⭐ What was found right is not read again; a damaged file goes, the right one stays. */
    @Test fun aDamagedFileIsDeletedAloneAndSaysSo() {
        val a = ByteArray(40) { 1 }
        val b = ByteArray(30) { 2 }
        val parts = listOf(Triple("a.gguf", 40L, sum(a)), Triple("b.gguf", 30L, sum(b)))
        val dir = Trellis.dir(ctx).apply { mkdirs() }
        File(dir, "a.gguf").writeBytes(a)
        File(dir, "b.gguf").writeBytes(ByteArray(30) { 3 })
        val e = assertThrows(IOException::class.java) { Trellis.check(ctx, parts) }
        assertTrue(e.message, "b.gguf is damaged" in e.message!!)
        assertTrue(File(dir, "a.gguf").isFile)
        assertFalse(File(dir, "b.gguf").exists())
        File(dir, "b.gguf").writeBytes(b)
        var read = 0
        Trellis.check(ctx, parts, onProgress = { read++ })
        assertEquals("a was read before", 1, read)
    }

    @Test fun aStoppedDownloadIsIncompleteAndDeleteFreesIt() {
        assertFalse(Trellis.partial(ctx))
        File(Trellis.dir(ctx).apply { mkdirs() }, "dinov3.gguf.part").writeBytes(ByteArray(16))
        assertTrue(Trellis.partial(ctx))
        assertFalse(Trellis.isInstalled(ctx))
        Trellis.delete(ctx)
        assertFalse(Trellis.partial(ctx) || Trellis.dir(ctx).exists())
    }

    /** ⭐ The names in the hosted archive, and an NPU library for each chip it is offered on. */
    @Test fun theProgramsArchiveHasWhatTheAppAsksFor() {
        val pack = SolidEngine.PACK!!
        assertEquals(
            listOf("lib3d_trellis-cli.so", "lib3d_painter.so", "libggml-htp-v73.so", "libggml-htp-v75.so", "libggml-htp-v79.so", "libggml-htp-v81.so"),
            pack.files.map { pack.fileName(it.first) },
        )
        assertEquals(6, pack.files.map { it.third }.toSet().size)
        assertTrue((pack.files.map { it.third } + pack.sha256).all { Regex("[0-9a-f]{64}").matches(it) })
        assertTrue(SolidEngine.paints(pack))
    }

    /** ⭐ The model without its program makes nothing: the card says "Incomplete", and Repair brings the program. */
    @Test fun theProgramBelongsToTheModel() {
        val zip = File(ctx.cacheDir, "solid-1.zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("lib3d_trellis-cli.so")); z.write("abc".toByteArray()); z.closeEntry() }
        val pack = com.abrah.nightmare.music.MusicEngine.Pack(
            "3D engine", "https://example.org/solid-1.zip", zip.length(), sum(zip.readBytes()),
            listOf(Triple(SolidEngine.PROGRAM, 3L, "")), "1", "solid-test", ".solid", { "lib3d_$it.so" },
        )
        assertEquals("nothing is here", Trellis.BYTES + pack.bytes, Trellis.missingBytes(ctx, pack))
        Trellis.dir(ctx).mkdirs()
        Trellis.PARTS.forEach { (name, size, _) -> com.abrah.nightmare.sparseFile(Trellis.FILES.file(ctx, name), size) }
        File(Trellis.dir(ctx), ".sha256-ok").writeText(Trellis.PARTS.joinToString("\n") { it.third })
        try {
            assertTrue("a control: all of the model is here", Trellis.isInstalled(ctx, null))
            assertFalse(Trellis.isInstalled(ctx, pack))
            assertTrue(Trellis.partial(ctx, pack))
            assertEquals("the program alone is asked for, not 6 GB", pack.bytes, Trellis.missingBytes(ctx, pack))
            com.abrah.nightmare.music.MusicEngine.installFrom(ctx, pack, zip)
            Trellis.install(ctx, {}, { false }, pack)
            assertEquals(0L, Trellis.missingBytes(ctx, pack))
            assertTrue(Trellis.isInstalled(ctx, pack) && !Trellis.partial(ctx, pack))
            Trellis.delete(ctx, pack)
            assertFalse("the program goes with its model", pack.dir(ctx).exists() || Trellis.dir(ctx).exists())
        } finally { Trellis.delete(ctx, pack); zip.delete() }
    }

    /** ⚠ DINOv3's licence goes with its file: the text is in the app. */
    @Test fun theLicenceIsInTheApp() {
        val text = ctx.assets.open("licences/dinov3.md").bufferedReader().readText()
        assertTrue(text.startsWith("# DINOv3 License") && "provide a copy of this Agreement" in text)
    }

    // ---- the cut ------------------------------------------------------------------------------------------------

    private fun photo(w: Int = 60, h: Int = 40) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 40, 30)) }

    /** ⭐ A matte is kept for the photo, so the model itself is not needed here. */
    private fun matte(photo: Bitmap, object_: Boolean) = SubjectMatte.put(ctx, photo, Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.BLACK)
        if (object_) for (y in 10 until 30) for (x in 20 until 40) setPixel(x, y, Color.WHITE)
    })

    @Test fun thePhotoKeepsItsSizeAndColoursAndLosesItsBackground() {
        val p = photo()
        matte(p, true)
        val out = ObjectCut.of(ctx, p)
        assertEquals(60 to 40, out.width to out.height)
        assertEquals(Color.rgb(200, 40, 30), out.getPixel(30, 20))
        assertEquals(0, Color.alpha(out.getPixel(2, 2)))
    }

    @Test fun aPictureWithSeeThroughPartsIsLeftAlone() {
        val p = photo().apply { setPixel(0, 0, Color.TRANSPARENT) }
        assertSame(p, ObjectCut.of(ctx, p))
        assertFalse("a control: all of it is there", ObjectCut.seeThrough(photo()))
    }

    @Test fun nothingFoundSaysSoAndNoRemoverAsksForIt() {
        val p = photo()
        assertEquals(NeedsDownload.CUTOUT, assertThrows(NeedsDownload::class.java) { ObjectCut.of(ctx, p) }.tool)
        matte(p, false)
        assertTrue(assertThrows(IllegalStateException::class.java) { ObjectCut.of(ctx, p) }.message!!.startsWith("no object was found"))
    }

    @Test fun aLargePhotoIsHandedOverSmaller() {
        val out = ObjectCut.within(photo(4096, 1000))
        assertEquals(2048 to 500, out.width to out.height)
        val p = photo()
        assertSame(p, ObjectCut.within(p))
    }

    private fun grey(w: Int, h: Int, x: IntRange, y: IntRange) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.BLACK)
        for (b in y) for (a in x) setPixel(a, b, Color.WHITE)
    }

    /** ⭐ The photo is twice the matte's size: the second look is cut from the photo's own pixels, 6 % around the object. */
    @Test fun aSmallObjectIsLookedAtTwice() {
        val p = photo(400, 200).apply { setPixel(200, 100, Color.BLUE) }
        var seen: Bitmap? = null
        val out = ObjectCut.closer(p, grey(200, 100, 75..124, 25..74)) { near -> seen = near; grey(near.width, near.height, 10 until near.width - 10, 10 until near.height - 10) }!!
        assertEquals("50 and 2 on each side, times two", 108 to 108, seen!!.width to seen!!.height)
        assertEquals("the photo's own pixels", Color.BLUE, seen!!.getPixel(200 - 146, 100 - 46))
        assertEquals(108 to 108, out.width to out.height)
        assertEquals(0, Color.alpha(out.getPixel(2, 2)))
        assertEquals(255, Color.alpha(out.getPixel(54, 54)))
    }

    @Test fun anObjectThatFillsThePhotoIsLookedAtOnce() {
        val never = { _: Bitmap -> throw AssertionError("a second look") }
        assertNull(ObjectCut.closer(photo(400, 200), grey(200, 100, 20..179, 10..89), never))
        assertNull("nothing there", ObjectCut.closer(photo(400, 200), grey(200, 100, IntRange.EMPTY, IntRange.EMPTY), never))
    }

    @Test fun aSecondLookThatLosesTheObjectIsNotTaken() {
        assertNull(ObjectCut.closer(photo(400, 200), grey(200, 100, 75..124, 25..74)) { near -> grey(near.width, near.height, 50..60, 50..60) })
    }

    /** ⚠ The first cut is good: a second look without the memory for it must not end the run. A cancel must. */
    @Test fun aSecondLookThatFailsLeavesTheFirstCut() {
        fun fails(e: Throwable) = ObjectCut.closer(photo(400, 200), grey(200, 100, 75..124, 25..74)) { throw e }
        assertNull(fails(IllegalStateException("the graph failed")))
        assertNull(fails(OutOfMemoryError("1.7 GB")))
        assertTrue(runCatching { fails(java.util.concurrent.CancellationException("stop")) }.exceptionOrNull() is java.util.concurrent.CancellationException)
    }

    @Test fun theBoxStaysInsideThePicture() {
        val g = grey(100, 100, 0..49, 60..99)
        assertEquals(listOf(0, 58, 52, 100), ObjectCut.boxOf(IntArray(10_000).also { g.getPixels(it, 0, 100, 0, 0, 100, 100) }, 100, 100)!!.toList())
    }
}
