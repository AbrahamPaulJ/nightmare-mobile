package com.abrah.nightmare

import org.junit.runner.RunWith
import org.junit.runners.model.FrameworkMethod
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/*
 * ⭐ One test per kind of screen, drawn again at 320dp.
 *
 * ⚠ Reported from the phone 2026-09-23: the Settings gear and "+ Node" vanished on a 384dp S25 Ultra while every
 * golden, all at 411dp, stayed green. These subclasses run the parent's tests marked [AlsoNarrow] at the narrowest
 * width; the pictures land in `screenshots/narrow/` ([goldenPath]). Palette, the inpaint and image inspectors and the option rows run whole.
 *
 * The same tests at 360dp and 384dp went after 1.6.500 (`notes/plan-test-cuts-500.md`): 160 tests with
 * no find on record. `NarrowPhoneTest` measures the bars at 320, 360 and 384dp, and `DefaultLayoutTest` holds the one limit in between (two columns from 360dp).
 *
 * ⚠ A test with a window width of its own is never marked: its width wins over the class, and it draws the parent's picture twice.
 */

/** Drawn at 320dp too, by the `Narrow…` subclass. Mark a NEW kind of screen, not another state of a card that is already marked. */
@Target(AnnotationTarget.FUNCTION)
annotation class AlsoNarrow

/** Runs only the tests marked [AlsoNarrow]. ⚠ `tools/test_lanes.py` finds a Robolectric class by the end of this name. */
class NarrowRobolectricTestRunner(testClass: Class<*>) : RobolectricTestRunner(testClass) {
    override fun computeTestMethods(): List<FrameworkMethod> = super.computeTestMethods().filter { it.getAnnotation(AlsoNarrow::class.java) != null }
}

@RunWith(NarrowRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h690dp-xxhdpi")
class Narrow320Canvas : com.abrah.nightmare.canvas.CanvasScreenshotTest()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h690dp-xxhdpi")
class Narrow320Palette : com.abrah.nightmare.canvas.PaletteScreenshotTest()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h690dp-xxhdpi")
class Narrow320InpaintInspector : com.abrah.nightmare.canvas.InpaintInspectorScreenshotTest()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h690dp-xxhdpi")
class Narrow320Img2ImgInspector : com.abrah.nightmare.canvas.Img2ImgInspectorScreenshotTest()

@RunWith(NarrowRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h690dp-xxhdpi")
class Narrow320ReferenceInspector : com.abrah.nightmare.canvas.ReferenceInspectorScreenshotTest()

@RunWith(NarrowRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h690dp-xxhdpi")
class Narrow320Models : com.abrah.nightmare.ModelsScreenshotTest()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h640dp-xxhdpi")
class Narrow320OptionRows : com.abrah.nightmare.canvas.OptionRowsTest()

@RunWith(NarrowRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h640dp-xxhdpi")
class Narrow320LooksRow : com.abrah.nightmare.canvas.LooksRowTest()

@RunWith(NarrowRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h690dp-xxhdpi")
class Narrow320ModelsTab : com.abrah.nightmare.ui.ModelsTabTest()
