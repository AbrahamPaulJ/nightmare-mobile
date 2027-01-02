package com.abrah.nightmare.agent

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.canvas.ADVANCED
import com.abrah.nightmare.canvas.EDIT
import com.abrah.nightmare.canvas.FACES
import com.abrah.nightmare.canvas.IMAGE_TO_3D
import com.abrah.nightmare.canvas.MUSIC_SECTION
import com.abrah.nightmare.canvas.OBJECTS_SECTION
import com.abrah.nightmare.canvas.PICTURES
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.VIDEO
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** ⭐ The Chat knows everything the app makes (Abraham, 2027-01-02: asked for a 3D model from a picture, it said no and named three websites). */
@RunWith(RobolectricTestRunner::class)
class ChatKnowsTheFlowsTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val elite = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 12L shl 30)

    @After fun end() = DeviceProbe.measuredForTest(null)

    private fun prompt() = AgentTools.systemPrompt(app, "English")
    private fun name(id: String) = RECIPES.first { it.id == id }.let { r -> r.labelRes?.let(app::getString) ?: r.label }

    /** ⚠ A new flow is in one of the two without anybody thinking of it; a new kind of flow needs its word in the first sentence. */
    @Test
    fun everyFlowAndEveryKindIsNamed() {
        DeviceProbe.measuredForTest(elite)
        val list = AgentTools.toolList().let { all -> (0 until all.length()).map { all.getJSONObject(it).getJSONObject("function") } }.first { it.getString("name") == "list_flows" }.getString("description")
        val ids = list.substringAfter("recipes (").substringBefore(")").split(", ")
        for (r in RECIPES) assertTrue(r.id, r.id in ids || "\"${name(r.id)}\"" in prompt())
        assertEquals("none the app does not have", emptyList<String>(), ids - RECIPES.map { it.id }.toSet())
        val words = mapOf(
            PICTURES to "pictures", ADVANCED to "pictures", FACES to "picture edits", EDIT to "picture edits", VIDEO to "videos", MUSIC_SECTION to "songs", OBJECTS_SECTION to "3D objects",
        )
        for (kind in RECIPES.map { it.section }.distinct()) assertTrue("$kind", (words[kind] ?: "no word for $kind") in prompt().lines().first())
    }

    /** ⚠ The list a model asks for says the same as its first message. */
    @Test
    fun theListSaysWhoRunsEach() {
        DeviceProbe.measuredForTest(elite)
        val vm = com.abrah.nightmare.HarnessViewModel(app)
        val core = com.abrah.nightmare.api.ApiCore(app, com.abrah.nightmare.HarnessOps(app, object : com.abrah.nightmare.HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} }), "agent")
        val all = AgentTools(app, core, VmCanvasHost(vm) { it() }).call("list_flows", org.json.JSONObject()).json.getJSONArray("recipes")
        val others = (0 until all.length()).map { all.getJSONObject(it) }.filter { it.has("run_by") }.map { it.getString("id") }
        assertEquals(RECIPES.map { it.id } - AgentTools.OWN_FLOWS, others)
        for (id in others) assertTrue(id, "\"${name(id)}\"" in prompt())
    }

    /** ⭐ By the name on the card, in the app's language. */
    @Test
    fun theNamesAreThoseOfTheScreen() {
        DeviceProbe.measuredForTest(elite)
        RuntimeEnvironment.setQualifiers("ru")
        assertTrue(name(IMAGE_TO_3D), name(IMAGE_TO_3D) == "Картинка в 3D" && "\"Картинка в 3D\"" in prompt())
    }

    /** ⚠ A phone that cannot run one is not sent there. */
    @Test
    fun aFlowThisPhoneCannotRunIsNotOffered() {
        fun offered() = AgentTools.othersFlows(app).substringBefore("closed on this phone")
        fun closed() = AgentTools.othersFlows(app).substringAfter("closed on this phone", "")
        DeviceProbe.measuredForTest(elite)
        assertTrue("the control", "\"Image to 3D\"" in offered())
        // A new chip with too little memory: closed as well, and the chip alone is not blamed.
        DeviceProbe.measuredForTest(elite.copy(ramBytes = 8L shl 30))
        assertTrue(closed(), "\"Image to 3D\"" in closed() && "its chip or its memory" in closed())
        DeviceProbe.measuredForTest(elite.copy(arch = 69, soc = "SM8450"))
        assertTrue(offered(), "\"Image to 3D\"" !in offered() && "\"Image to 3D\"" in prompt())
        // ⭐ The Chat's own flows are named as closed too, each that is and none that is not.
        for (caps in listOf(elite, elite.copy(ramBytes = 8L shl 30), elite.copy(arch = 69, soc = "SM8450"), elite.copy(arch = 0, soc = "MT6989", qualcomm = false))) {
            DeviceProbe.measuredForTest(caps)
            for (r in RECIPES) assertEquals("${caps.soc} ${r.id}", !r.runsOnDevice(caps), "\"${name(r.id)}\"" in closed())
        }
        assertTrue("one of its own among them", RECIPES.any { it.id in AgentTools.OWN_FLOWS && "\"${name(it.id)}\"" in closed() })
    }
}
