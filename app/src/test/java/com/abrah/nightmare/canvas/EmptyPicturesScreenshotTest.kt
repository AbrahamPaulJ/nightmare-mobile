package com.abrah.nightmare.canvas

import com.abrah.nightmare.AlsoNarrow
import com.abrah.nightmare.NarrowRobolectricTestRunner
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import com.abrah.nightmare.ControlNetCatalog
import com.abrah.nightmare.Family
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.Source
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.pose.OpenPoseRender
import com.abrah.nightmare.pose.ReadyPose
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ToolRow
import com.abrah.nightmare.drawGolden
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ A picture input with no picture yet, and ControlNet without one (off), with one, and its sheet (the user, 2026-12-28). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h1100dp-xxhdpi")
open class EmptyPicturesScreenshotTest {
    @Before fun elite() = com.abrah.nightmare.DeviceProbe.measuredForTest(S25_CAPS)
    @After fun back() = com.abrah.nightmare.DeviceProbe.measuredForTest(null)

    private enum class Pic { NONE, OWN, PHOTO }

    private fun control(name: String, anima: Boolean, kind: String, pic: Pic, open: Boolean, photo: Boolean = false, dark: Boolean = true, person: com.abrah.nightmare.OwnBody.Shown? = null) {
        val type = if (anima) "animadit.sample" else SdSampler.SDXL_SWAP.name
        val family = if (anima) Family.ANIMA_DIT else Family.SDXL_SWAP
        val figure = OpenPoseRender.render(listOf(ReadyPose.WAVING.pose(832f / 1216)), 832, 1216).asImageBitmap()
        val base = stripeSource(832, 1216)
        val wires = buildMap {
            put("prompt", Source("prompt"))
            if (photo) put("image", Source("photo"))
            if (pic == Pic.OWN) put(SdSampler.CONTROL, Source("control"))
            if (pic == Pic.PHOTO) put(SdSampler.CONTROL, Source("photo"))
        }
        drawGolden(filePath = goldenPath(this, name)) {
            NightmareTheme(darkTheme = dark) { Surface(Modifier.fillMaxSize()) { androidx.compose.runtime.CompositionLocalProvider(
                LocalControlUri provides (if (pic == Pic.OWN && kind == "openpose") "/x/drawings/pose_waving_832x1216.png" else ""), LocalPerson provides person,
            ) {
                NodeInspectorBody(
                    nodeId = "generate",
                    node = Node("generate", type, mapOf(
                        "model" to if (anima) "anima_turbo_1_1" else "mine_swap", "width" to "832", "height" to "1216",
                        SdSampler.CONTROLNET to kind, SdSampler.IP_ADAPTER to "none", com.abrah.nightmare.OwnBody.PARAM to (person != null).toString(),
                    ), wires),
                    type = NODE_TYPES[type],
                    onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {},
                    cropSource = base.takeIf { photo },
                    controlSource = when (pic) { Pic.NONE -> null; Pic.OWN -> figure; Pic.PHOTO -> base },
                    cnRows = listOf("canny", "depth", "openpose").associate { ControlNetCatalog.idFor(family, it) to ToolRow(label = "ControlNet", bytes = 1L, installed = true) },
                    inlinePopupTab = if (open) (if (photo) 1 else 0) else null,
                )
            } } }
        }
    }

    @Test fun offAnima() = control("cn-off-anima", true, "none", Pic.NONE, open = false)
    @Test fun offSwap() = control("cn-off-swap", false, "none", Pic.NONE, open = false)
    @Test @AlsoNarrow fun offBesideThePhoto() = control("cn-off-swap-photo", false, "none", Pic.NONE, open = false, photo = true)
    @Test fun offLight() = control("cn-off-swap-light", false, "none", Pic.NONE, open = false, dark = false)
    @Test fun sheetAnima() = control("cn-sheet-anima", true, "none", Pic.NONE, open = true)
    @Test fun sheetSwap() = control("cn-sheet-swap", false, "none", Pic.NONE, open = true)
    /** A flow saved with a kind and no picture reads as off: the kind is lit, and the ready poses are there. */
    @Test @AlsoNarrow fun sheetOpenpose() = control("cn-sheet-swap-openpose", false, "openpose", Pic.NONE, open = true)
    /** Image to image: its own photo is a cell, and no ready poses. */
    @Test @AlsoNarrow fun sheetWithAPhoto() = control("cn-sheet-anima-photo", true, "none", Pic.NONE, open = true, photo = true)
    /** Anima's Pose: the eight poses and nothing else. */
    @Test fun sheetPose() = control("cn-sheet-anima-pose", true, "openpose", Pic.NONE, open = true)
    @Test fun onAnimaDepth() = control("cn-on-anima-depth", true, "depth", Pic.OWN, open = true)
    @Test @AlsoNarrow fun onAnima() = control("cn-on-anima", true, "openpose", Pic.OWN, open = true)
    /** ⭐ …all of it: "Keep the person's body" stands under the poses. */
    @Test @Config(qualifiers = "w411dp-h1600dp-xxhdpi") fun onAnimaWhole() = control("cn-on-anima-whole", true, "openpose", Pic.OWN, open = true)
    /** ⭐ …switched on: whose body the figure has, in one line under its title. */
    private val broad = com.abrah.nightmare.pose.BodyShape.of(com.abrah.nightmare.pose.BodyShape.ofFigure(com.abrah.nightmare.pose.BodyShape.NEUTRAL).also { it[com.abrah.nightmare.pose.Part.WAIST.ordinal] *= 1.6; it[com.abrah.nightmare.pose.Part.HIP_WIDTH.ordinal] *= 1.4 }, emptyList())
    private fun body(name: String, seen: com.abrah.nightmare.OwnBody.Seen, dark: Boolean = true) = control(name, true, "openpose", Pic.OWN, open = true, dark = dark,
        person = com.abrah.nightmare.OwnBody.Shown(seen, broad.takeIf { seen == com.abrah.nightmare.OwnBody.Seen.MEASURED || seen == com.abrah.nightmare.OwnBody.Seen.LAST_RUN }))
    @Test @Config(qualifiers = "w411dp-h1600dp-xxhdpi") fun bodyMeasured() = body("cn-body-measured", com.abrah.nightmare.OwnBody.Seen.MEASURED)
    @Test @Config(qualifiers = "w411dp-h1600dp-xxhdpi") fun bodyLastRun() = body("cn-body-last-run", com.abrah.nightmare.OwnBody.Seen.LAST_RUN, dark = false)
    @Test @Config(qualifiers = "w411dp-h1600dp-xxhdpi") fun bodyNotYet() = body("cn-body-not-yet", com.abrah.nightmare.OwnBody.Seen.NOT_YET)
    @Test @Config(qualifiers = "ru-w320dp-h1600dp-xxhdpi") fun bodyLastRunNarrow() = body("cn-body-last-run-narrow-ru", com.abrah.nightmare.OwnBody.Seen.LAST_RUN)
    @Test @Config(qualifiers = "ja-w320dp-h1600dp-xxhdpi") fun bodyRefusedNarrow() = body("cn-body-refused-narrow-ja", com.abrah.nightmare.OwnBody.Seen.REFUSED, dark = false)
    @Test fun onSwap() = control("cn-on-swap", false, "canny", Pic.OWN, open = true)
    /** The picked pose is marked, and nothing asks what reads a photo. */
    @Test fun onSwapPose() = control("cn-on-swap-pose", false, "openpose", Pic.OWN, open = true)

    /** ⭐ A photo with nobody in it, said where its black hint is shown. */
    @Test fun nobody() = drawGolden(filePath = goldenPath(this, "cn-nobody")) {
        val black = android.graphics.Bitmap.createBitmap(256, 256, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLACK) }.asImageBitmap()
        NightmareTheme(darkTheme = true) { Surface {
            ControlNetPanel(
                Node("generate", SdSampler.SDXL_SWAP.name, mapOf("model" to "mine_swap", SdSampler.CONTROLNET to "openpose"), mapOf(SdSampler.CONTROL to Source("control"))),
                NODE_TYPES[SdSampler.SDXL_SWAP.name], stripeSource(256, 256), null, ControlHint(black, null, nobody = true),
                cnRows = mapOf(ControlNetCatalog.idFor(Family.SDXL_SWAP, "openpose") to ToolRow(label = "ControlNet", bytes = 1L, installed = true)),
            ) { _, _ -> }
        } }
    }

    /** A finished skeleton goes in as it is: known as one, so the log and the tile never say it is searched. */
    @Test fun aSkeletonIsNotSearched() {
        val figure = OpenPoseRender.render(listOf(ReadyPose.WAVING.pose(1f)), 512, 512)
        val swap = com.abrah.nightmare.SwapInputs.hint(null, figure, "openpose", null, 512)
        org.junit.Assert.assertTrue(swap.ready); org.junit.Assert.assertFalse(swap.nobody)
        val anima = com.abrah.nightmare.SwapInputs.depthHint(null, figure, "openpose", null, 512, 512)
        org.junit.Assert.assertTrue(anima.ready); org.junit.Assert.assertFalse(anima.nobody)
    }

    @Test fun onThePhoto() = control("cn-on-swap-photo", false, "canny", Pic.PHOTO, open = true, photo = true)

    /** ⭐ IP-Adapter, the same way: no None, off without a picture. [tab] null = the node alone. */
    private fun ip(name: String, on: Boolean, tab: Int?, inpaint: Boolean = false, dark: Boolean = true) {
        val type = if (inpaint) SdSampler.SDXL_SWAP_INPAINT.name else SdSampler.SDXL_SWAP.name
        val base = stripeSource(832, 1216)
        drawGolden(filePath = goldenPath(this, name)) {
            NightmareTheme(darkTheme = dark) { Surface(Modifier.fillMaxSize()) {
                NodeInspectorBody(
                    nodeId = "generate",
                    node = Node("generate", type, mapOf(
                        "model" to "mine_swap", "width" to "832", "height" to "1216",
                        SdSampler.CONTROLNET to (if (inpaint) "canny" else "none"), SdSampler.IP_ADAPTER to (if (on) "face" else "none"),
                    ), buildMap {
                        put("prompt", Source("prompt"))
                        if (inpaint) { put("image", Source("photo")); put(SdSampler.CONTROL, Source("photo")) }
                        if (on) put("reference", Source("face"))
                    }),
                    type = NODE_TYPES[type],
                    onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {},
                    cropSource = base.takeIf { inpaint }, controlSource = base.takeIf { inpaint }, refSource = base.takeIf { on },
                    cnRows = com.abrah.nightmare.IpAdapter.ADAPTERS.associate { com.abrah.nightmare.IpAdapter.rowKey(it) to ToolRow(label = "IP-Adapter", bytes = 1L, installed = true) },
                    inlinePopupTab = tab,
                )
            } }
        }
    }

    @Test fun ipSheet() = ip("ip-sheet-off", false, 1)
    @Test @AlsoNarrow fun ipOn() = ip("ip-on", true, 1)
    @Test fun ipOnLight() = ip("ip-on-light", true, 1, dark = false)
    /** Three pictures and an empty one: its name keeps to a picture's share, and the row grows no taller for it. */
    @Test fun ipOffInInpaint() = ip("ip-off-inpaint", false, null, inpaint = true)

    private fun image(name: String, uri: String, dark: Boolean) = drawGolden(filePath = goldenPath(this, name)) {
        NightmareTheme(darkTheme = dark) { Surface(Modifier.fillMaxSize()) {
            NodeInspectorBody(
                nodeId = "image", node = Node("image", "core.image", mapOf("uri" to uri)), type = NODE_TYPES["core.image"],
                onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {},
            )
        } }
    }

    @Test fun emptyImage() = image("picture-empty", "", true)
    @Test fun emptyImageLight() = image("picture-empty-light", "", false)
    @Test fun imageRow() = image("picture-row", "/x/335011.jpg", true)
    @Test fun imageRowLight() = image("picture-row-light", "/x/335011.jpg", false)

    @Test @AlsoNarrow fun referencesEmpty() = drawGolden(filePath = goldenPath(this, "references-empty")) {
        NightmareTheme(darkTheme = true) { Surface { ReferencesRow(emptyList(), null, {}, { _, _ -> }, {}) } }
    }
}

@RunWith(NarrowRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h1100dp-xhdpi")
class NarrowEmptyPicturesScreenshotTest : EmptyPicturesScreenshotTest()
