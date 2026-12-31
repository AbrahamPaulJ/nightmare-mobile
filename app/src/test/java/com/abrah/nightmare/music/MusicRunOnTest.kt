package com.abrah.nightmare.music

import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.DitRoute
import com.abrah.nightmare.RunOn
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ⭐ **Run on** for ACE-Step: Auto (the NPU in INT8) or the CPU, as those phones made songs before. Only where that route is in force
 * ([MusicNode.runOnPick]): every other phone's card stays as it was.
 */
class MusicRunOnTest {
    private fun caps(soc: String, arch: Int) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)
    private val gen8s = caps("SM8635", 73)
    private val import = MusicImports.idOf("my-ace.gguf")

    @After fun reset() { DitRoute.setForTest(emptyMap()); DeviceProbe.musicBadForTest(fp16 = false, int8 = false) }

    @Test fun offeredOnlyWhereTheInt8RouteIs() {
        for (m in listOf(MusicNode.TURBO, import)) assertEquals(RunOn.AUTO, MusicNode.runOnPick(m, gen8s))
        for (m in listOf(MusicNode.XL, MusicNode.FLASH)) assertNull("$m does not run there", MusicNode.runOnPick(m, gen8s))
        assertNull("YuE2 runs there and has no choice: never wholly on the processor", MusicNode.runOnPick(MusicNode.YUE, gen8s))
        for (c in listOf(caps("SM8550", 73), caps("SM8650", 75), caps("SM8750", 79), caps("SM8850", 81), caps("SM8975", 85), caps("SM8450", 69), null)) {
            for (m in listOf(MusicNode.TURBO, MusicNode.XL, MusicNode.YUE, MusicNode.FLASH, import)) assertNull("$m on ${c?.soc}", MusicNode.runOnPick(m, c))
        }
        DeviceProbe.musicBadForTest(fp16 = false, int8 = true)
        assertNull("its INT8 is wrong: songs are on the CPU, with nothing to choose", MusicNode.runOnPick(MusicNode.TURBO, gen8s))
    }

    @Test fun aPickIsOneModelsAndNeverAPictureModels() {
        DitRoute.setForTest(mapOf(MusicNode.runOnId(MusicNode.TURBO) to RunOn.CPU))
        assertEquals(RunOn.CPU, MusicNode.runOnPick(MusicNode.TURBO, gen8s))
        assertEquals(RunOn.AUTO, MusicNode.runOnPick(import, gen8s))
        assertEquals("a picture model's store key is its id alone", RunOn.AUTO, DitRoute.choice(MusicNode.TURBO))
        assertNull("the same pick on a phone without that route counts for nothing", MusicNode.runOnPick(MusicNode.TURBO, caps("SM8750", 79)))
        DitRoute.setForTest(mapOf(MusicNode.runOnId(MusicNode.TURBO) to RunOn.GPU))
        assertEquals("no such row here", RunOn.AUTO, MusicNode.runOnPick(MusicNode.TURBO, gen8s))
    }

    /** ⚠ [MusicNode.render] needs an engine, so its source is read: the pick decides the route, and with it the kept song's key. */
    @Test fun theSongFollowsThePick() {
        val src = File("src/main/java/com/abrah/nightmare/music/MusicNode.kt").readText().replace("\r\n", "\n")
        assertTrue("val route = if (forceCpu || picked) Route.CPU else routeOf(" in src)
        assertTrue("routeKey(caps, route))" in src)
        val cards = File("src/main/java/com/abrah/nightmare/ui/ModelsScreen.kt").readText().replace("\r\n", "\n")
            .substringAfter("val musicCards:").substringBefore("val upscalerItems")
        assertEquals("ACE-Step's card and an import's, no other", 2, Regex("onMusicRunOn = \\{ musicRunOnFor = ").findAll(cards).count())
        val shipped = File("src/main/java/com/abrah/nightmare/ui/ModelsScreen.kt").readText().substringAfter("fun MusicModelCard(").substringBefore("val musicCards:")
        assertTrue("a shipped model's card shows its pick", "musicRunOn = row.runOn," in shipped && "onMusicRunOn = onMusicRunOn," in shipped)
    }
}
