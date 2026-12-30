package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.*
import com.abrah.nightmare.pose.PosePeople
import com.abrah.nightmare.pose.WholeBodyPose
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ⭐ Pose in the ControlNet of Anima's Inpaint: its panel, and the skeleton of whoever stands in the mask in the mask's window. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class MaskPoseShotsTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before fun phone() {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")); CpuFeatures.i8mmForTest = true
        PosePeople.forget()
        sparseFile(WholeBodyPose.file(app), WholeBodyPose.BYTES); sparseFile(WholeBodyPose.finderFile(app), WholeBodyPose.FINDER_BYTES)
        File(WholeBodyPose.dir(app), ".rev").writeText("9")
        PosePeople.boxesForTest = { listOf(floatArrayOf(0f, 0f, 832f, 1216f)) }
        PosePeople.pointsForTest = {
            ByteBuffer.wrap(javaClass.getResourceAsStream("/anima-pose/6-coffee-133.dat")!!.readBytes())
                .order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also(b::get) }
        }
    }

    @After fun back() {
        DeviceProbe.measuredForTest(null); CpuFeatures.i8mmForTest = null
        PosePeople.boxesForTest = null; PosePeople.pointsForTest = null; PosePeople.forget()
        WholeBodyPose.dir(app).deleteRecursively()
    }

    private val photo = Bitmap.createBitmap(832, 1216, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF7A8C9C.toInt()) }.asImageBitmap()
    private val nets = com.abrah.nightmare.ui.ToolRow(label = "Anima Pose", bytes = 51_133_584L, installed = true)
    private val fix = com.abrah.nightmare.ui.ToolRow(label = "Anima Inpaint fix", bytes = 65_772_872L, installed = true)
    private val set = androidx.compose.runtime.mutableStateMapOf<String, String>()
    private val masked = MaskNode.OPS to MaskState(listOf(MaskOp.Stroke(MaskStrokeData(listOf(.5f to .15f, .5f to .9f), .3f)))).encode()

    private fun node() = Node(
        "inpaint", SdSampler.ANIMA_DIT_INPAINT.name,
        params = mapOf("width" to "832", "height" to "1216", "model" to "anima_turbo_1_1") + set, inputs = sources("image" to "photo"),
    )

    private fun show(body: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent { NightmareTheme(darkTheme = true) { Surface(Modifier.fillMaxSize()) { body() } } }
        // The skeleton is drawn off the main thread, a moment after the mask.
        repeat(20) { rule.mainClock.advanceTimeBy(200); Thread.sleep(50); rule.waitForIdle() }
    }

    private fun window(vararg p: Pair<String, String>) {
        set.putAll(p)
        show {
            NodeInspectorBody(
                nodeId = "inpaint", node = node(), type = NODE_TYPES[SdSampler.ANIMA_DIT_INPAINT.name], onSetParam = { _, _, _ -> }, onDelete = {}, onReset = {},
                cropSource = photo, maskSource = photo, inlinePopupTab = 1,
            )
        }
    }

    private fun panel(rows: Map<String, com.abrah.nightmare.ui.ToolRow> = mapOf(AnimaPose.ID to nets, AnimaControl.ID to nets), photo: androidx.compose.ui.graphics.ImageBitmap? = this.photo) = show {
        androidx.compose.foundation.layout.Column {
            ControlNetPanel(node(), NODE_TYPES[SdSampler.ANIMA_DIT_INPAINT.name], null, photo, null, cnRows = rows, onSetParams = { set.putAll(it) }) { k, v -> set[k] = v }
        }
    }

    private fun shot(name: String) = com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name))
    private fun text(id: Int) = rule.onNode(hasText(app.getString(id)))

    @Test
    fun theSkeletonIsOnThePicture() {
        window(masked, SdSampler.CONTROLNET to "openpose")
        shot("pose-mask-window")
        text(R.string.cn_pose_unread).assertDoesNotExist()
    }

    @Test
    fun aPoseThatCannotBeReadIsSaid() {
        PosePeople.boxesForTest = { emptyList() }
        // ⚠ The mask's own part of the photo is read too then ([PosePeople.inMask]).
        PosePeople.pointsForTest = { FloatArray(399) }
        window(masked, SdSampler.CONTROLNET to "openpose")
        text(R.string.cn_pose_unread).assertExists()
    }

    /** ⭐ Pose draws to a hard edge: the mask window's slider has no Feather with it. */
    @Test
    fun featherIsNotOfferedWithAPose() {
        window(masked)
        rule.onNode(androidx.compose.ui.test.hasContentDescription(app.getString(R.string.cd_choose_mask_slider)))
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.waitForIdle()
        val feather = rule.onAllNodes(hasText(app.getString(R.string.knob_feather)))
        org.junit.Assert.assertEquals(1, feather.fetchSemanticsNodes().size)
        set += SdSampler.CONTROLNET to "openpose"; rule.waitForIdle()
        org.junit.Assert.assertEquals(0, feather.fetchSemanticsNodes().size)
    }

    /** ⭐ Picking Pose is all it takes: no picture is asked for. */
    @Test
    fun pickingPoseSwitchesItOn() {
        set += masked
        panel()
        text(R.string.cn_pose).performClick()
        rule.waitForIdle()
        org.junit.Assert.assertEquals("openpose", set[SdSampler.CONTROLNET])
        text(R.string.cn_kind_pose_mask).assertExists()
        text(R.string.cn_pose_mask_first).assertDoesNotExist()
        shot("pose-controlnet")
    }

    /** ⚠ Tapped before the photo was picked it was only highlighted, and stayed off when the photo came. */
    @Test
    fun poseIsOnBeforeThePhotoToo() {
        panel(photo = null)
        text(R.string.cn_pose).performClick()
        rule.waitForIdle()
        org.junit.Assert.assertEquals("openpose", set[SdSampler.CONTROLNET])
        org.junit.Assert.assertTrue(AnimaPose.on(node()))
        text(R.string.cn_pose_mask_first).assertExists()
    }

    private fun fixRow(row: com.abrah.nightmare.ui.ToolRow) = show {
        androidx.compose.foundation.layout.Column(Modifier.padding(16.dp)) { InpaintFixRow(node(), row, false, {}, {}, {}) { set[InpaintFix.PARAM] = it.toString() } }
    }
    private val switch get() = rule.onNode(androidx.compose.ui.test.isToggleable())

    /** ⭐ Inpaint fix: on by default; off and locked under Depth, and back as it was after. */
    @Test
    fun theFixIsASwitchThatRestsUnderDepth() {
        fixRow(fix)
        switch.assertIsOn().assertIsEnabled()
        shot("inpaint-fix")
        set += SdSampler.CONTROLNET to "depth"; rule.waitForIdle()
        switch.assertIsOff().assertIsNotEnabled()
        shot("inpaint-fix-depth")
        set += SdSampler.CONTROLNET to "openpose"; rule.waitForIdle()
        switch.assertIsOn().performClick(); rule.waitForIdle()
        org.junit.Assert.assertEquals("false", set[InpaintFix.PARAM])
        switch.assertIsOff().assertIsEnabled()
    }

    @Test
    fun theFixOffersItsDownloadInItsPlace() {
        fixRow(fix.copy(installed = false))
        text(R.string.inpaint_fix_missing).assertExists()
        shot("inpaint-fix-missing")
    }

    @Test
    fun withoutAMaskOrItsFileItSaysSo() {
        set += SdSampler.CONTROLNET to "openpose"
        panel(mapOf(AnimaPose.ID to nets.copy(installed = false)))
        text(R.string.cn_pose_mask_first).assertExists()
        shot("pose-controlnet-missing")
    }
}
