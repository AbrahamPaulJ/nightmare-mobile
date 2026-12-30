package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.ui.ModelRow
import com.abrah.nightmare.ui.shownBytes
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The download popup (`HarnessViewModel.missingModel`). */
@RunWith(RobolectricTestRunner::class)
class MissingPopupTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    /** ⚠ The scope first: clearing `installing` starts the next queued download in it. */
    @org.junit.After fun stop() { vm.viewModelScope.cancel(); vm.installing = null }

    /**
     * ⭐ Hires fix and Enlarge never run the diffusion upscaler: it is not offered for them, and having it alone still asks for one they can
     * use, at the switch and at Run. It was offered (2.2 GB), and the render then said that no upscaler was installed.
     */
    @Test
    fun hiresFixAndEnlargeAskForAnUpscalerTheyCanUse() {
        val slow = UpscalerCatalog.byId("upscaler_kandinsky")!!
        DeviceProbe.measuredForTest(DeviceProbe.Caps(79, 8, measured = true, soc = "SM8750"))
        // ⚠ The flow opens on the selected model, the app's own state: another test left Anima there, which empty files do not install.
        val selected = SelectedModel.id
        SelectedModel.set(app, V1_MODEL)
        try {
            for (s in UpscaleSlot.entries) Prefs.setUpscalerForTest(s, slow.id)
            val w = com.abrah.nightmare.canvas.defaultWorkflow()
            val at = w.graph.nodes.first { NODE_TYPES[it.type] is SdSampler }
            ModelCatalog.byId(at.params["model"].orEmpty())?.let { m ->
                val d = m.dir(app).apply { mkdirs() }
                m.requiredFiles.forEach { java.io.File(d, it).writeText("") }
            }
            for (alone in listOf(false, true)) {
                if (alone) {
                    val d = slow.ownDir(app).apply { mkdirs() }
                    java.io.File(d, slow.fileName).writeText("x")
                    sparseFile(java.io.File(d, slow.decoder!!.name), slow.decoder!!.bytes)
                }
                UpscalerCatalog.refresh(app)
                assertEquals(alone, slow.id in UpscalerCatalog.installedIds)
                for (knob in listOf(SdSampler.HIRES, SdSampler.ENLARGE)) {
                    vm.missingModel = null
                    vm.openWorkflow(w)
                    val now = vm.canvas
                    val on = now.workflow.graph.nodes.map { n -> if (n.id == at.id) n.copy(params = n.params + (knob to "true")) else n }
                    vm.updateCanvas(now.copy(workflow = now.workflow.copy(graph = Graph(on))))
                    fun asked() = (vm.missingModel as? HarnessViewModel.MissingModel.Upscale)?.spec
                    assertEquals("$knob switched on, installed alone: $alone", false, asked()?.diffusion)
                    if (knob == SdSampler.ENLARGE) continue  // this node has Hires fix, so its Run reads that one
                    vm.missingModel = null
                    vm.runCanvas()
                    val until = System.currentTimeMillis() + 20_000
                    while (vm.missingModel == null && vm.busy && System.currentTimeMillis() < until) {
                        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5)
                    }
                    assertEquals("$knob at Run, installed alone: $alone, got ${vm.missingModel} ${vm.runError}", false, asked()?.diffusion)
                }
            }
        } finally {
            SelectedModel.set(app, selected)
            for (s in UpscaleSlot.entries) Prefs.setUpscalerForTest(s, null)
            BackendProcess.modelsDir(app).deleteRecursively()
            UpscalerCatalog.refresh(app)
            DeviceProbe.measuredForTest(null)
        }
    }

    /** Every file of [spec] in its own folder, at its full size. */
    private fun put(spec: ModelSpec) {
        val d = spec.ownDir(app).apply { mkdirs() }
        val files = spec.buildFor(DeviceProbe.caps())!!.files
        for (f in files) sparseFile(java.io.File(d, f.name), f.bytes)
        for (name in spec.requiredFiles) java.io.File(d, name).let { if (!it.exists()) it.writeText("") }
        assertTrue("${spec.id} is on the phone, missing: ${spec.missing(app)}", spec.installed(app))
    }

    /** Text to image naming [model], as a friend's file or a deleted import leaves it. */
    private fun flowOf(model: String, on: ModelSpec, vararg more: Pair<String, String>) {
        val type = SdSampler.typeFor(on.family, false)
        val w = com.abrah.nightmare.canvas.defaultWorkflow()
        vm.missingModel = null
        vm.openWorkflow(w.copy(graph = Graph(w.graph.nodes.map { n ->
            if (NODE_TYPES[n.type] is SdSampler) n.copy(type = type, params = n.params + ("model" to model) + more.toMap()) else n
        })))
    }

    private fun sampler() = vm.canvas.workflow.graph.nodes.first { NODE_TYPES[it.type] is SdSampler }

    private fun settle(until: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!until() && System.currentTimeMillis() < end) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5)
        }
    }

    private fun ask(): HarnessViewModel.MissingModel.Checkpoint {
        vm.runCanvas()
        settle { vm.missingModel != null || !vm.busy }
        return vm.missingModel as? HarnessViewModel.MissingModel.Checkpoint ?: error("nothing asked: ${vm.runError}")
    }

    private fun withPhone(block: () -> Unit) {
        val selected = SelectedModel.id
        DeviceProbe.measuredForTest(DeviceProbe.Caps(79, 8, measured = true, soc = "SM8750"))
        try { block() } finally {
            vm.viewModelScope.cancel()
            SelectedModel.set(app, selected)
            BackendProcess.modelsDir(app).deleteRecursively()
            ModelCatalog.root(app).deleteRecursively()
            DeviceProbe.measuredForTest(null)
        }
    }

    /**
     * ⭐ A flow with a friend's import, or with an own one deleted since: the window said "X is ready. Run the flow now?" of a model that
     * was here all along, and its Run asked the same again, for ever. It asks to use X now, and yes puts X on the node.
     */
    @Test
    fun aFlowWithAnImportThatIsNotHereRunsOnAModelThatIs() = withPhone {
        val here = ModelCatalog.byId(V1_MODEL)!!
        put(here)
        flowOf("friends_mix", here, "steps" to "13")
        val m = ask()
        assertEquals("friends_mix" to V1_MODEL, m.wantedLabel to m.offer.id)
        assertTrue("asked to use it", m.here)
        assertFalse("not said to have just been downloaded", vm.missingInstalled)
        vm.useModelHere()
        assertEquals(V1_MODEL, sampler().params["model"])
        assertEquals("the flow keeps its settings", "13", sampler().params["steps"])
        settle { !vm.busy }
        assertEquals("not asked a second time", null, vm.missingModel)
    }

    /** ⭐ …the one that is here, not a download of the family's first. ⚠ With none here it is the download, as before. */
    @Test
    fun anyModelOfTheFamilyThatIsHereComesBeforeADownload() = withPhone {
        val family = ModelCatalog.builtIn.filter { it.family == Family.SD15 && it.buildFor(DeviceProbe.caps()) != null }
        val last = family.last()
        assertTrue("a control: another one is listed first", family.first().id != last.id)
        flowOf("friends_mix", last)
        ask().let { assertFalse("nothing here: a download", it.here); assertTrue(it.substitute) }
        put(last)
        flowOf("friends_mix", last)
        ask().let { assertTrue(it.here); assertEquals(last.id, it.offer.id) }
        // ⚠ A listed model that can be downloaded is still what its flow is offered.
        flowOf(family.first().id, last)
        ask().let { assertFalse(it.here); assertEquals(family.first().id, it.offer.id) }
    }

    /** ⚠ …for a mask only one that takes a picture: on an 8s chip Qwen Image Turbo draws from text alone, and offered it came back for ever. */
    @Test
    fun anInpaintFlowIsNotOfferedAModelThatTakesNoPicture() = withPhone {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(73, 8, measured = true, soc = "SM8735", ramBytes = 16L shl 30))
        val turbo = ModelCatalog.byId("qwen_image_2_1_turbo")!!
        put(turbo)
        flowOf("qwen_image_2_1", turbo)
        vm.editCanvas { s ->
            s.copy(workflow = s.workflow.copy(graph = Graph(s.workflow.graph.nodes.map { n ->
                if (NODE_TYPES[n.type] is SdSampler) n.copy(type = SdSampler.typeFor(turbo.family, true)) else n
            })))
        }
        vm.runCanvas()
        settle { vm.runError != null || vm.missingModel != null }
        assertEquals("nothing offered", null, vm.missingModel)
        assertTrue("and said", vm.runError != null)
    }

    /** ⭐ The missing model's sampler goes with its steps and CFG: LCM belongs to a distilled model. One the person chose stays. */
    @Test
    fun theMissingModelsOwnSamplerGoesWithItsSteps() = withPhone {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(73, 8, measured = true, soc = "SM8550", ramBytes = 16L shl 30))
        val caps = DeviceProbe.caps()
        val sdxl = ModelCatalog.builtIn.filter { it.family == Family.SDXL }
        val was = sdxl.first { it.buildFor(caps) == null && it.scheduler == "lcm" }
        val here = sdxl.first { it.buildFor(caps) != null && it.scheduler != "lcm" }
        put(here)
        val own = arrayOf("steps" to was.steps.toString(), "cfg" to was.cfg.toString())
        flowOf(was.id, here, *own, "scheduler" to was.scheduler)
        assertTrue(ask().here)
        vm.useModelHere()
        assertEquals(listOf(here.steps.toString(), here.cfg.toString(), here.scheduler), listOf("steps", "cfg", "scheduler").map { sampler().params[it] })
        settle { !vm.busy }
        // Numbers of the person's own stay, all of them.
        flowOf(was.id, here, "steps" to "${was.steps + 3}", "cfg" to was.cfg.toString(), "scheduler" to was.scheduler)
        assertTrue(ask().here)
        vm.useModelHere()
        assertEquals(listOf("${was.steps + 3}", was.scheduler), listOf("steps", "scheduler").map { sampler().params[it] })
        settle { !vm.busy }
    }

    /** ⭐ …and a model that is downloaded gets the flow the same way. */
    @Test
    fun aDownloadedStandInGetsItsOwnStepsToo() = withPhone {
        val four = ModelCatalog.byId(MossModes.FOUR)!!
        val old = ModelCatalog.byId(MossModes.TURBO)!!
        flowOf(old.id, four, "steps" to old.steps.toString(), "cfg" to old.cfg.toString())
        val m = ask()
        assertEquals(false to four.id, m.here to m.offer.id)
        vm.installing = "another"   // ⚠ So that Download only queues: nothing is fetched here.
        vm.downloadMissingModel()
        assertEquals(listOf(four.id, four.steps.toString()), listOf("model", "steps").map { sampler().params[it] })
    }

    /** ⭐ MOSS at 8 steps is no longer offered: with the 4-step model here its flow went round the same circle. Its 8 steps go with it. */
    @Test
    fun aFlowOfTheRetiredMossRunsOnTheFourStepOneThatIsHere() = withPhone {
        val four = ModelCatalog.byId(MossModes.FOUR)!!
        val old = ModelCatalog.byId(MossModes.TURBO)!!
        put(four)
        flowOf(old.id, four, "steps" to old.steps.toString(), "cfg" to old.cfg.toString())
        val m = ask()
        assertTrue(m.here)
        assertEquals(old.label to four.id, m.wantedLabel to m.offer.id)
        vm.useModelHere()
        assertEquals(four.id, sampler().params["model"])
        assertEquals(four.steps.toString(), sampler().params["steps"])
    }

    /**
     * ⭐ A first download that was stopped goes on where it stopped: it was offered as a repair of every file, at its full size. A model
     * that lost a file with no download running is still a repair.
     */
    @Test
    fun aStoppedDownloadGoesOnAndIsNoRepair() = withPhone {
        val moss = ModelCatalog.byId(MossModes.FOUR)!!
        val m = HarnessViewModel.MissingModel.Checkpoint(moss.id, moss, substitute = false)
        val whole = vm.missingBytes(m)
        val big = moss.toFetch(app).maxBy { it.bytes }
        val out = java.io.File(moss.ownDir(app).apply { mkdirs() }, big.name).let { if (big.sha256 != null) ModelInstaller.unchecked(it) else it }
        sparseFile(java.io.File(out.path + ".mt"), big.bytes)
        java.io.File(out.path + ".mt.ranges").writeText("1000000000 500000000")
        assertTrue(vm.unfinishedOf(m))
        assertEquals(emptyList<String>(), vm.repairOf(m))
        assertEquals("what is left", whole - 1_500_000_000L, vm.missingBytes(m))
        // An archive, stopped in the downloads folder.
        val zip = ModelCatalog.byId(V1_MODEL)!!
        val z = HarnessViewModel.MissingModel.Checkpoint(zip.id, zip, substitute = false)
        val build = zip.buildFor(DeviceProbe.caps())!!
        assertFalse(vm.unfinishedOf(z))
        val part = java.io.File(ModelCatalog.downloads(app).apply { mkdirs() }, build.archive + ".part")
        try {
            sparseFile(part, 300_000_000L)
            assertTrue(vm.unfinishedOf(z))
            assertEquals(build.bytes - 300_000_000L, vm.missingBytes(z))
            // Whole, and stopped while it unpacked: only the unpacking is left. It was a repair of 0.00 GB.
            part.delete()
            val whole1 = java.io.File(ModelCatalog.downloads(app), build.archive)
            sparseFile(whole1, build.bytes)
            java.io.File(zip.ownDir(app).apply { mkdirs() }, zip.requiredFiles.first()).writeText("x")
            assertTrue(vm.unfinishedOf(z))
            assertEquals(emptyList<String>(), vm.repairOf(z))
            assertEquals("its card shows its whole size", build.bytes,
                ModelRow(zip, build, installed = false, onDisk = 0L, selected = false, partial = true, fetchBytes = 0L).shownBytes())
            whole1.delete()
        } finally { part.delete() }
        // ⚠ The control: files gone with nothing half-fetched.
        java.io.File(zip.ownDir(app).apply { mkdirs() }, zip.requiredFiles.first()).writeText("x")
        assertFalse(vm.unfinishedOf(z))
        assertEquals(zip.requiredFiles.drop(1).toSet(), vm.repairOf(z).toSet())
    }

    /** ⭐ A model converted on the phone: what is left is its source's, and one stopped while it converts is not damaged. */
    @Test
    fun aStoppedDownloadOfAConvertedModelCountsItsSource() = withPhone {
        val anima = ModelCatalog.builtIn.first { m -> m.active.any { it.convert != null } && m.buildFor(DeviceProbe.caps()) != null }
        val m = HarnessViewModel.MissingModel.Checkpoint(anima.id, anima, substitute = false)
        val f = anima.active.first { it.convert != null }
        val whole = vm.missingBytes(m)
        // ⭐ The card says what is downloaded, as this window does, not the smaller file that is kept.
        val build = anima.buildFor(DeviceProbe.caps())!!
        val row = ModelRow(anima, build, installed = false, onDisk = 0L, selected = false, fetchBytes = anima.fetchBytes(app, build))
        assertTrue("a control: two sizes", whole > build.bytes)
        assertEquals(whole, row.shownBytes())
        val src = ModelInstaller.sourceOf(java.io.File(anima.ownDir(app).apply { mkdirs() }, f.name))
        java.io.File(src.path + ".part").let { part ->
            sparseFile(part, f.sourceBytes - 1_000_000L)
            assertTrue(vm.unfinishedOf(m))
            assertEquals(whole - f.sourceBytes + 1_000_000L, vm.missingBytes(m))
            part.delete()
        }
        sparseFile(src, f.sourceBytes)
        assertTrue("while it converts", vm.unfinishedOf(m))
        assertEquals(emptyList<String>(), vm.repairOf(m))
        assertEquals(whole - f.sourceBytes, vm.missingBytes(m))
    }

    /** ⭐ The way out named is SDXL's: a flow of another family says that it needs a Snapdragon. */
    @Test
    fun withNoSnapdragonAFlowThatSdxlCannotRunNamesNoSdxl() = withPhone {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(DeviceProbe.FLOOR_ARCH, 0, measured = true, soc = "MT6989", qualcomm = false))
        flowOf("flux2_klein_4b", ModelCatalog.byId("flux2_klein_4b")!!)
        vm.runCanvas()
        settle { vm.runError != null || vm.missingModel != null }
        assertEquals(app.getString(R.string.flow_no_snapdragon, "MT6989"), vm.runError)
    }

    /** ⭐ A phone with no Snapdragon: Run on the default flow offers its model, the files for the CPU and GPU. Until 2026-12-31 it had none. */
    @Test
    fun withNoSnapdragonRunOffersTheModelForItsCpu() = withPhone {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(DeviceProbe.FLOOR_ARCH, 0, measured = true, soc = "MT6989", qualcomm = false))
        flowOf(V1_MODEL, ModelCatalog.byId(V1_MODEL)!!)
        vm.runCanvas()
        settle { vm.runError != null || vm.missingModel != null }
        assertEquals(null, vm.runError)
        val offer = (vm.missingModel as HarnessViewModel.MissingModel.Checkpoint).offer
        assertEquals(V1_MODEL, offer.id)
        assertEquals(ModelCatalog.SD15_CPU, offer.backendType)
    }

    /** ⭐ …and a flow of a family with no such files says why it cannot run, and what can. */
    @Test
    fun withNoSnapdragonAnSdxlFlowSaysTheReasonAndTheWayOut() = withPhone {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(DeviceProbe.FLOOR_ARCH, 0, measured = true, soc = "MT6989", qualcomm = false))
        flowOf("sdxl_dreamshaper", ModelCatalog.byId("sdxl_dreamshaper")!!)
        vm.runCanvas()
        settle { vm.runError != null || vm.missingModel != null }
        assertEquals(app.getString(R.string.flow_no_npu_route, "MT6989"), vm.runError)
        assertEquals("nothing offered", null, vm.missingModel)
    }

    /** ⭐ Audit V1-6: the face editor opens when its model lands with the popup hidden, and never on another popup. */
    @Test
    fun theFaceEditorOpensWhenItsModelLandsAndNotOnALaterPopup() {
        val store = com.abrah.nightmare.canvas.ResultsStore(java.io.File(app.filesDir, "results"))
        val r = store.keep(
            android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888), "face_a",
            com.abrah.nightmare.canvas.defaultWorkflow(), NODE_TYPES, "1", "m", "a face",
        )
        assertTrue("the model is asked for", vm.askFaceModel(r))
        vm.installing = vm.missingModel!!.installId
        vm.dismissMissingModel() // Hide: the download goes on
        vm.faceModelLanded()
        assertEquals(r, vm.faceEditReady)
        vm.faceEditShown()
        vm.missingModel = HarnessViewModel.MissingModel.Segment
        vm.dismissMissingModel()
        assertEquals("not opened a second time", null, vm.faceEditReady)

        // …and another popup in between ends the wait.
        assertTrue(vm.askFaceModel(r))
        vm.dismissMissingModel()
        vm.missingModel = HarnessViewModel.MissingModel.Segment
        vm.dismissMissingModel()
        vm.faceModelLanded()
        assertEquals(null, vm.faceEditReady)
    }

    /** ⭐ Audit V1-5: during another download, the popup's Download queues a checkpoint once and says so; a tool says to wait. */
    @Test
    fun duringAnotherDownloadACheckpointIsQueuedOnceAndAToolSaysToWait() {
        val spec = ModelCatalog.builtIn.first { it.licence == null && it !in ModelCatalog.video }
        vm.installing = "pose-tool"
        vm.missingModel = HarnessViewModel.MissingModel.Checkpoint(spec.id, spec, substitute = false)
        vm.downloadMissingModel()
        vm.downloadMissingModel()
        assertEquals(listOf(spec.id), vm.downloadQueue)
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains(spec.label))

        org.robolectric.shadows.ShadowToast.reset()
        vm.missingModel = HarnessViewModel.MissingModel.Segment
        vm.downloadMissingModel()
        assertEquals("pose-tool", vm.installing)
        assertTrue("a tool that cannot start says why", org.robolectric.shadows.ShadowToast.getLatestToast() != null)
    }

    /** ⭐ Audit V1-3: a video model that has landed turns the popup into Run; it went back to Download. */
    @Test
    fun aVideoModelThatLandedIsInstalledForThePopup() {
        val wan = ModelCatalog.video.first()
        vm.missingModel = HarnessViewModel.MissingModel.Checkpoint(wan.id, wan, substitute = false)
        vm.wanRows = listOf(ModelRow(wan, installed = false, selected = false))
        assertFalse(vm.missingInstalled)
        vm.wanRows = listOf(ModelRow(wan, installed = true, selected = false))
        assertTrue(vm.missingInstalled)
    }
}
