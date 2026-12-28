package com.abrah.nightmare

import android.os.Build
import com.dropbox.differ.Color
import com.dropbox.differ.Image
import com.dropbox.differ.ImageComparator
import com.dropbox.differ.Mask
import com.dropbox.differ.SimpleImageComparator
import com.dropbox.differ.distance
import com.github.takahirom.roborazzi.InternalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.provideRoborazziContext
import org.robolectric.nativeruntime.DefaultNativeRuntimeLoader
import org.robolectric.util.TempDirectory
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.annotation.Priority

/**
 * ⭐ What every Robolectric graphics sandbox does once, before its first drawing (`META-INF/services` names this class). The two
 * largest costs of the suite were not our tests (profiled 2026-12-25, notes/HANDOFF.md §3c):
 *
 * 1. Robolectric unpacks its fonts and ICU data (187 MB) into a temp folder for EVERY sandbox, about 30 a suite. They are only
 *    read, so here they are unpacked once per PC. The library itself (14 MB) stays a copy per sandbox: Java loads a file once.
 * 2. Roborazzi compares a picture through a colour object per pixel, 78 % of a screenshot class. [ExactComparator] gives the same
 *    result from plain arrays; `ExactComparatorTest` holds it against the original.
 */
@Priority(1)
class TestSandbox : DefaultNativeRuntimeLoader() {
    @OptIn(InternalRoborazziApi::class)
    @Synchronized
    override fun ensureLoaded() {
        if (!done.compareAndSet(false, true)) return
        provideRoborazziContext().setRuleOverrideRoborazziOptions(
            RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(imageComparator = ExactComparator())),
        )
        // ⚠ The same steps as `DefaultNativeRuntimeLoader.ensureLoaded` takes on Android 15, which every test runs on
        // (robolectric.properties), but for the unpacking. Another version goes its own way.
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.VANILLA_ICE_CREAM) return super.ensureLoaded()
        val shared = shared()
        System.setProperty("robolectric.nativeruntime.fontdir", File(shared, "fonts").absolutePath + File.separator)
        System.setProperty("icu.data.path", File(shared, ICU).absolutePath)
        System.setProperty("icu.locale.default", Locale.getDefault().toLanguageTag())
        val own = DefaultNativeRuntimeLoader::class.java
        fun field(name: String) = own.getDeclaredField(name).apply { isAccessible = true }.get(null)
        System.setProperty("core_native_classes", (field("CORE_CLASS_NATIVES") as List<*>).joinToString(","))
        System.setProperty("graphics_native_classes", (field("GRAPHICS_CLASS_NATIVES") as List<*>).joinToString(","))
        System.setProperty("method_binding_format", "\$\$robo\$\$\${method}\$nativeBinding")
        (field("loaded") as AtomicBoolean).set(true)
        own.getDeclaredMethod("loadLibrary", TempDirectory::class.java).apply { isAccessible = true }.invoke(this, TempDirectory("nativeruntime"))
        invokeDeferredStaticInitializers()
        android.graphics.Typeface::class.java.getMethod("loadPreinstalledSystemFontMap").invoke(null)
    }

    /** ⚠ Unpacked beside its place and moved there whole, under a file lock: three test JVMs start at once, and one may be killed. */
    private fun shared(): File {
        val icu = jarOf(ICU)
        val fonts = jarOf("fonts/fonts.xml")
        val place = File(System.getProperty("user.home"), ".cache/nightmare-tests/${fonts.nameWithoutExtension}+${icu.nameWithoutExtension}")
        if (place.isDirectory) return place
        place.parentFile!!.mkdirs()
        RandomAccessFile(File(place.path + ".lock"), "rw").use { f ->
            f.channel.lock().use {
                if (place.isDirectory) return place
                val part = File(place.path + ".part").apply { deleteRecursively() }
                ZipFile(icu).use { z -> z.unpack(z.getEntry(ICU), part) }
                ZipFile(fonts).use { z -> z.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("fonts/") }.forEach { z.unpack(it, part) } }
                Files.move(part.toPath(), place.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }
        }
        return place
    }

    private fun ZipFile.unpack(entry: ZipEntry, into: File) {
        val to = File(into, entry.name).apply { parentFile!!.mkdirs() }
        getInputStream(entry).use { from -> to.outputStream().use { from.copyTo(it, 1 shl 20) } }
    }

    private fun jarOf(name: String): File =  // jar:file:/…/nativeruntime-dist-compat-1.0.16.jar!/fonts/fonts.xml
        File(java.net.URI(javaClass.classLoader!!.getResource(name)!!.toURI().schemeSpecificPart.substringBefore("!")))

    private companion object {
        const val ICU = "icu/icudt75l.dat"
        val done = AtomicBoolean(false)
    }
}

/**
 * ⭐ Roborazzi's own comparison (`SimpleImageComparator`, no shift) from two int arrays: equal pixels never count, and the few that
 * differ go through the library's own [distance]. Anything else than two plain pictures goes to the original.
 */
class ExactComparator(
    private val original: SimpleImageComparator = RoborazziOptions.CompareOptions.DefaultImageComparator,
) : ImageComparator {
    override fun compare(left: Image, right: Image, mask: Mask?): ImageComparator.ComparisonResult {
        val a = AwtPicture.pixels(left)
        val b = AwtPicture.pixels(right)
        if (a == null || b == null || mask != null || original.hShift != 0 || original.vShift != 0) return original.compare(left, right, mask)
        val width = maxOf(left.width, right.width)
        val height = maxOf(left.height, right.height)
        val w = minOf(left.width, right.width)
        val h = minOf(left.height, right.height)
        var differ = width * height - w * h
        for (y in 0 until h) {
            val i = y * left.width
            val j = y * right.width
            for (x in 0 until w) {
                val p = seen(a[i + x])
                val q = seen(b[j + x])
                if (p != q && Color(p).distance(Color(q)) > original.maxDistance) differ++
            }
        }
        return ImageComparator.ComparisonResult(differ, width * height, width, height)
    }

    /** A pixel nobody can see has no colour, as Roborazzi reads it since 1.57 (`DifferBufferedImage.getPixel`). */
    private fun seen(argb: Int): Int = if (argb ushr 24 == 0) 0 else argb
}

/** ⚠ By name: the tests compile against Android's classes, which have no `java.awt`, and Roborazzi's wrapper is a run-time dependency. */
internal object AwtPicture {
    val WRAPPER: Class<*> = Class.forName("com.github.takahirom.roborazzi.DifferBufferedImage")
    val PICTURE: Class<*> = Class.forName("java.awt.image.BufferedImage")
    private val inner = WRAPPER.getDeclaredField("bufferedImage").apply { isAccessible = true }
    private val type = PICTURE.getMethod("getType")
    private val raster = PICTURE.getMethod("getRaster")
    private val parent = Class.forName("java.awt.image.Raster").getMethod("getParent")
    private val buffer = Class.forName("java.awt.image.Raster").getMethod("getDataBuffer")
    private val ints = Class.forName("java.awt.image.DataBufferInt")
    private val data = ints.getMethod("getData")
    private val int = Int::class.javaPrimitiveType!!
    private val rgb = PICTURE.getMethod("getRGB", int, int, int, int, IntArray::class.java, int, int)

    /** [image]'s ARGB pixels, row by row; null where it is not Roborazzi's wrapper. */
    fun pixels(image: Image): IntArray? {
        if (!WRAPPER.isInstance(image)) return null
        val picture = inner.get(image)
        val r = raster.invoke(picture)
        val b = buffer.invoke(r)
        // ⚠ Straight from the array only where it IS the ARGB picture; every other kind through Java's own conversion.
        if (type.invoke(picture) == TYPE_INT_ARGB && parent.invoke(r) == null && ints.isInstance(b)) {
            val a = data.invoke(b) as IntArray
            if (a.size == image.width * image.height) return a
        }
        return rgb.invoke(picture, 0, 0, image.width, image.height, null, 0, image.width) as IntArray
    }

    const val TYPE_INT_RGB = 1
    const val TYPE_INT_ARGB = 2
    const val TYPE_INT_ARGB_PRE = 3
    const val TYPE_4BYTE_ABGR = 6
}
