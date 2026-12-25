package com.abrah.nightmare

import com.abrah.nightmare.Recommended.Role
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.recommendedRows
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The Recommended section's table on every known chip, and the first launch's model question (the user, 2026-12-22). */
@RunWith(RobolectricTestRunner::class)
class RecommendedTest {
    private val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
    private val file get() = ctx.getSharedPreferences("nightmare.prefs", android.content.Context.MODE_PRIVATE)

    @Before
    fun openCl() { DitGpu.openClForTest = true }

    @After
    fun reset() {
        DitGpu.openClForTest = null
        Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, true)
        installedAt(0, 0)
        file.edit().remove("start_model_ask").remove("default_view").commit()
        Prefs.load(ctx)
    }

    private val eightMb = setOf("SM8450", "SM8475", "SM8550", "SM8650", "SM8750", "SM8850", "SM8845", "SM8735", "SM8975")
    private fun caps(soc: String, arch: Int, gb: Int, measured: Boolean = true) = DeviceProbe.Caps(
        arch, when (soc) { in eightMb -> 8; "SM8635" -> 4; else -> 2 }, measured, soc, ramBytes = gb.toLong() * 950_000_000L,
    )

    private fun ids(c: DeviceProbe.Caps) = Recommended.picks(c).map { it.role to it.spec.id }

    private val edit = Role.EDIT to "flux2_klein_4b"
    private val anime = Role.ANIME to "anima_turbo_1_2b"
    private val fastest = Role.FASTEST to V1_MODEL
    private val moss4 = Role.QUALITY to "moss_image_4step"
    /** ⭐ The 8 Elite alone gets the merged file ([ModelSpec.fasterOf]). */
    private val mossFast = Role.QUALITY to ModelCatalog.MOSS_FAST

    private val expected = mapOf(
        listOf("SM8750") to
            listOf(mossFast, edit, anime, fastest, Role.SDXL to "sdxl_dreamshaper", Role.VIDEO to "wan22_ti2v_turbo"),
        listOf("SM8650", "SM8850", "SM8845", "SM8975") to
            listOf(moss4, edit, anime, fastest, Role.SDXL to "sdxl_dreamshaper", Role.VIDEO to "wan22_ti2v_turbo"),
        listOf("SM8635", "SM8735") to listOf(moss4, edit, anime, fastest),
        // ⚠ MOSS is offered here, experimental, and never the pick before a real one has run it.
        listOf("SM8550", "SM7675") to listOf(Role.QUALITY to "z_image_turbo", edit, anime, fastest),
        listOf("SM8450", "SM8475") to listOf(Role.QUALITY to "moss_image", edit, anime, fastest),
        listOf("SM8350") to listOf(fastest),
    )

    @Test
    fun everyKnownChipGetsItsOwnTable() {
        val arch = DeviceProbe.SOC_TO_ARCH
        for ((socs, want) in expected) for (soc in socs) for (gb in listOf(8, 12, 16))
            assertEquals("$soc, $gb GB", want, ids(caps(soc, arch.getValue(soc), gb)))
        // ⚠ The control: a chip added to the probe without a line here fails.
        val covered = expected.keys.flatten().toSet()
        val known = arch.keys.map { it.removeSuffix("P").replace("QCS8550", "SM8550").replace("QCM8550", "SM8550") }.toSet()
        assertEquals(known, covered)
    }

    /** ⭐ Never a model the card itself would refuse, or that would crawl on the CPU. */
    @Test
    fun nothingRecommendedIsRefusedByItsOwnCard() {
        for ((soc, arch) in DeviceProbe.SOC_TO_ARCH) for (gb in listOf(8, 12)) {
            val c = caps(soc, arch, gb)
            for (p in Recommended.picks(c)) {
                assertTrue("${p.spec.id} on $soc", p.spec.buildFor(c) != null)
                assertFalse("${p.spec.id} on $soc", com.abrah.nightmare.ui.routeOf(p.spec, c, RunOn.AUTO) == "CPU")
            }
        }
    }

    /** ⚠⚠ 1.6.469 said "edits your photos" on the 8 Gen 1, 8 Gen 2, 7+ Gen 3 and both 8s chips, whose Image edit flow is dimmed (A06-2). */
    @Test
    fun aCardSaysItEditsOnlyWhereTheEditFlowOpens() {
        val flow = com.abrah.nightmare.canvas.RECIPES.first { it.id == "flux_edit" }
        val says = DeviceProbe.SOC_TO_ARCH.mapNotNull { (soc, arch) ->
            val c = caps(soc, arch, 12)
            Recommended.picks(c).firstOrNull { it.role == Role.EDIT }?.let { p ->
                assertEquals(soc, flow.runsOnDevice(c), Recommended.whatOf(p, c) == R.string.rec_what_edit)
                soc to Recommended.whatOf(p, c)
            }
        }.toMap()
        assertEquals(R.string.rec_what_edit, says["SM8750"])
        for (soc in listOf("SM8550", "SM7675", "SM8635", "SM8735", "SM8450")) assertEquals(soc, R.string.rec_what_quick, says[soc])
    }

    @Test
    fun aRouteThatIsOffTakesItsCardsAway() {
        // The 8 Gen 1 with HexAnima's switch off: MOSS has no build and Anima falls to the CPU.
        Prefs.setLowRam(ctx, Prefs.KEY_V69_NPU, false)
        assertEquals(listOf(edit, fastest), ids(caps("SM8450", 69, 12)))
        // …and without OpenCL, Klein would be on the CPU too.
        DitGpu.openClForTest = false
        assertEquals(listOf(fastest), ids(caps("SM8450", 69, 12)))
    }

    @Test
    fun otherChips() {
        assertEquals("a 7+ Gen 2 has no HexAnima", listOf(fastest), ids(caps("SM7475", 69, 12)))
        assertEquals("an unknown chip", listOf(fastest), ids(caps("SM9999", 68, 12, measured = false)))
        // ⭐ A 7 Gen 4 and a 7s Gen 3 are in no arch table: one card until measured, then the 8 Gen 2's row. ⚠ The 7 Gen 4 not the 8s
        // chips' row, though it shares their 8-bit route: that MOSS is good there is a finding about the 8s chips.
        for (soc in listOf("SM7750", "SM7635")) {
            assertEquals("$soc, not measured", listOf(fastest), ids(caps(soc, 68, 12, measured = false)))
            assertEquals("$soc, v73 measured", listOf(Role.QUALITY to "z_image_turbo", edit, anime, fastest), ids(caps(soc, 73, 12)))
        }
        assertEquals("not a Snapdragon", emptyList<Any>(), ids(caps("MT6989", 68, 12).copy(qualcomm = false)))
    }

    /** ⚠ A time only for the chip it was measured on: the 8s, the 8 Gen 3 and the 8 Gen 1 have none of ours. */
    @Test
    fun timesAreThisChipsOwnOrNone() {
        val elite = caps("SM8750", 79, 12)
        // ⚠ Wan has none yet: its number was from an old version (2026-12-22).
        for (p in Recommended.picks(elite)) assertEquals(p.spec.id, p.spec.id != "wan22_ti2v_turbo", Recommended.timeOf(p.spec, elite) != null)
        // ⚠ These three were timed in INT8: it must be what the card's Auto takes, or the time is another route's.
        for (id in listOf(ModelCatalog.MOSS_FAST, "moss_image_4step", "flux2_klein_4b", "anima_turbo_1_2b"))
            assertEquals(id, "NPU INT8", com.abrah.nightmare.ui.routeOf(ModelCatalog.byId(id)!!, elite, RunOn.AUTO))
        for (soc in listOf("SM8650", "SM8850", "SM8635", "SM8735", "SM8450", "SM8350")) {
            val c = caps(soc, DeviceProbe.SOC_TO_ARCH.getValue(soc), 12)
            for (p in Recommended.picks(c)) assertNull("${p.spec.id} on $soc", Recommended.timeOf(p.spec, c))
        }
    }

    @Test
    fun installedAndDownloadingOnesAreNotInTheSection() {
        val c = caps("SM8750", 79, 12)
        val picks = Recommended.picks(c)
        fun rows(installed: Set<String>, loading: String? = null) = (ModelCatalog.builtIn + ModelCatalog.video).map {
            ModelRow(it, it.buildFor(c), it.id in installed, false, ModelInstaller.Progress("x", 1, 2).takeIf { _ -> it.id == loading })
        }
        assertEquals(6, recommendedRows(picks, rows(emptySet())).size)
        val some = recommendedRows(picks, rows(setOf(V1_MODEL), loading = "flux2_klein_4b")).map { it.second.spec.id }
        assertEquals(listOf(ModelCatalog.MOSS_FAST, "anima_turbo_1_2b", "sdxl_dreamshaper", "wan22_ti2v_turbo"), some)
        assertTrue(recommendedRows(picks, rows(picks.map { it.spec.id }.toSet())).isEmpty())
    }

    @Test
    fun theStartOffersTwoModelsOrNothing() {
        assertEquals(ModelCatalog.MOSS_FAST, Recommended.start(caps("SM8750", 79, 12))!!.quality.id)
        assertEquals("z_image_turbo", Recommended.start(caps("SM8550", 73, 8))!!.quality.id)
        assertEquals(V1_MODEL, Recommended.start(caps("SM8450", 69, 8))!!.fastest.id)
        assertNull("the 888 has no second choice", Recommended.start(caps("SM8350", 68, 8)))
    }

    private fun installedAt(first: Long, last: Long) {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0).apply { firstInstallTime = first; lastUpdateTime = last }
        org.robolectric.Shadows.shadowOf(ctx.packageManager).installPackage(info)
    }

    /** ⭐ A fresh install asks until it is answered; an update never does, not even one that never chose a view. */
    @Test
    fun onlyAFreshInstallIsAsked() {
        fun start(first: Long, last: Long): Boolean { installedAt(first, last); Prefs.load(ctx); return Prefs.startModelAsk }
        file.edit().clear().commit()
        assertTrue(start(1000, 1000))
        assertTrue("closed between the two steps: still asked", start(1000, 1000))
        assertFalse("updated before it was answered", start(1000, 2000))
        Prefs.startModelAnswered(ctx)
        assertFalse(start(1000, 1000))
        file.edit().clear().commit()
        assertFalse("an update from a version without the question", start(1000, 2000))
        file.edit().clear().putString("default_view", "NODES").commit()
        assertFalse("settings from before", start(1000, 1000))
    }

    /** ⭐ The pick becomes the selected model with Text to image open on it and its download popup up; nothing downloads by itself. */
    @Test
    fun thePickIsSelectedAndItsFlowOpens() {
        file.edit().clear().commit(); installedAt(1000, 1000); Prefs.load(ctx)
        val before = SelectedModel.id
        // ⚠ A chip that has a build of it: on an unknown one there is nothing to download, and no popup.
        DeviceProbe.measuredForTest(caps("SM8650", 75, 12))
        val vm = HarnessViewModel(ctx)
        try {
            assertNull("the view is asked first", vm.startOffer)
            val moss = ModelCatalog.byId("moss_image_4step")!!
            vm.chooseStartModel(moss)
            assertEquals(moss.id, SelectedModel.id)
            assertEquals("txt2img", vm.openedRecipeId)
            assertTrue(vm.canvas.workflow.graph.nodes.any { it.params["model"] == moss.id })
            assertEquals(moss.id, (vm.missingModel as? HarnessViewModel.MissingModel.Checkpoint)?.offer?.id)
            assertNull("only asked", vm.installing)
            // ⭐ The notification question waits for the popup's answer: Download, whose popup stays up, or Not now.
            vm.chooseDefaultView(MainView.NODES)
            assertFalse("the popup is asking", vm.mayAskNotify)
            vm.installing = moss.id
            assertTrue("the download has begun", vm.missingModel != null && vm.mayAskNotify)
            vm.installing = null
            vm.dismissMissingModel() // Not now
            assertTrue("not now", vm.mayAskNotify)
            assertNull(vm.missingModel)
            assertNull(vm.runError)
            assertEquals("txt2img", vm.openedRecipeId)
            assertFalse(Prefs.startModelAsk)
        } finally { SelectedModel.set(ctx, before); DeviceProbe.measuredForTest(null) }
    }
}
