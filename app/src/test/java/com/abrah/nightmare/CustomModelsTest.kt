package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Checkpoints the user brought.
 *
 * ⭐ The tests worth having here are about **classification**, not unzipping.
 * An import that puts the files in the right place and then calls an SDXL model
 * SD 1.5 is worse than one that fails: `backendTypeOf` would answer `sd15npu`,
 * the backend would launch at 512, and the render would succeed at the wrong
 * size in silence (`ModelCatalog.all`'s note).
 *
 * ⚠ Robolectric for a `Context` — the models root is `getExternalFilesDir`.
 */
@RunWith(RobolectricTestRunner::class)
class CustomModelsTest {

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun root() = ModelCatalog.root(ctx)

    @Before
    @After
    fun clean() {
        root().deleteRecursively()
        CustomModels.scan(ctx)
    }

    /** A model directory holding [files], each one byte. */
    private fun onDisk(name: String, files: List<String>): File {
        val dir = File(root(), name).apply { mkdirs() }
        for (f in files) File(dir, f).writeText("x")
        return dir
    }

    private fun zipOf(files: List<String>, prefix: String = ""): File {
        val f = File.createTempFile("model", ".zip")
        ZipOutputStream(f.outputStream()).use { z ->
            for (n in files) {
                z.putNextEntry(ZipEntry("$prefix$n"))
                z.write("x".toByteArray())
                z.closeEntry()
            }
        }
        return f
    }

    // ---- classification --------------------------------------------------

    @Test
    fun sd15IsRecognisedFromItsClipFile() {
        onDisk("mine", ModelCatalog.SD15_REQUIRED)
        val spec = CustomModels.scan(ctx).single()
        assertEquals("mine", spec.id)
        assertEquals(Family.SD15, spec.family)
        assertEquals(ModelCatalog.SD15_NPU, spec.backendType)
        assertEquals(ModelCatalog.SD15_NPU_RES, spec.native)
        assertTrue(spec.isCustom)
        assertFalse("SD 1.5 must not ask for --lowram", spec.lowram)
    }

    /** ⭐ SD 1.5 + npuforge's LoRA target list is SD 1.5 Swap: same launch type, 512² only, no patches. */
    @Test
    fun swapIsRecognisedFromItsTargetList() {
        onDisk("mine", ModelCatalog.SD15_SWAP_REQUIRED)
        val spec = CustomModels.scan(ctx).single()
        assertEquals(Family.SD15_SWAP, spec.family)
        assertEquals(ModelCatalog.SD15_NPU, spec.backendType)
        assertEquals(ModelCatalog.SD15_NPU_RES, spec.native)
        assertFalse("the template ships no resolution patches", spec.servesPatches)
        assertFalse(spec.lowram)
    }

    /** ⭐ SDXL + the target list (npuforge 1.0.10 with a feature kept) is SDXL Swap: SDXL's launch. */
    @Test
    fun sdxlSwapIsRecognisedFromItsTargetList() {
        onDisk("mine", ModelCatalog.SDXL_SWAP_REQUIRED)
        val spec = CustomModels.scan(ctx).single()
        assertEquals(Family.SDXL_SWAP, spec.family)
        assertEquals(ModelCatalog.SDXL_NPU, spec.backendType)
        assertEquals(ModelCatalog.SDXL_NPU_RES, spec.native)
        assertTrue("SDXL Swap follows SDXL's --lowram", spec.lowram)
    }

    @Test
    fun sdxlIsRecognisedFromItsSecondEncoder() {
        onDisk("mine", ModelCatalog.SDXL_REQUIRED)
        val spec = CustomModels.scan(ctx).single()
        assertEquals(Family.SDXL, spec.family)
        assertEquals(ModelCatalog.SDXL_NPU, spec.backendType)
        assertEquals(ModelCatalog.SDXL_NPU_RES, spec.native)
        // ⚠⚠ THE regression this whole design exists to prevent: an SDXL model
        // classified SD 1.5 launches `--type sd15npu`, the backend renders 512,
        // and nothing reports a mismatch.
        assertFalse(spec.backendType == ModelCatalog.SD15_NPU)
        assertTrue("SDXL needs --lowram", spec.lowram)
    }

    /**
     * ⭐ Anima from its first DiT half — and with ITS recipe when the import
     * carries no `config.json`, because the backend default (`dpm`, 20, 7.5)
     * is not neutral on a turbo checkpoint, it burns.
     */
    @Test
    fun animaIsRecognisedFromItsSplitDit() {
        onDisk("mine", ModelCatalog.ANIMA_REQUIRED)
        val spec = CustomModels.scan(ctx).single()
        assertEquals(Family.ANIMA, spec.family)
        assertEquals(ModelCatalog.ANIMA_NPU, spec.backendType)
        assertEquals(ModelCatalog.ANIMA_NPU_RES, spec.native)
        assertTrue("Anima needs --lowram", spec.lowram)
        assertEquals(Triple("euler", 10, 1.0), Triple(spec.scheduler, spec.steps, spec.cfg))
    }

    /**
     * ⭐⭐ The property the marker designs cannot offer: a half-extracted
     * directory is unclassifiable, never MISclassified.
     */
    @Test
    fun aPartialSdxlIsNeverMistakenForSd15() {
        // Everything an SDXL archive holds except the discriminator.
        onDisk("half", ModelCatalog.SDXL_REQUIRED - "clip_2.mnn")
        assertTrue(
            "a partial SDXL must not be listed as anything",
            CustomModels.scan(ctx).isEmpty(),
        )
    }

    /** ⚠ A directory holding both is a mixed unpack, not a family. */
    @Test
    fun bothDiscriminatorsIsRefused() {
        onDisk("mixed", ModelCatalog.SD15_REQUIRED + ModelCatalog.SDXL_REQUIRED)
        assertTrue(CustomModels.scan(ctx).isEmpty())
    }

    /** ⚠ The backend writes `cache/` under the models root; it is not a model. */
    @Test
    fun anUnrecognisableDirectoryIsIgnored() {
        onDisk("cache", listOf("prompts.bin"))
        assertTrue(CustomModels.scan(ctx).isEmpty())
    }

    /**
     * ⚠ Incomplete but classifiable is LISTED, with [ModelSpec.missing] naming
     * the gap — the card has no Download button to offer, so this listing is
     * the only place a user is ever told what is absent.
     */
    @Test
    fun anIncompleteModelIsListedAndSaysWhatIsMissing() {
        onDisk("partial", listOf("clip_v2.mnn", "unet.bin"))
        val spec = CustomModels.scan(ctx).single()
        assertFalse(spec.installed(ctx))
        assertTrue("vae_decoder.bin" in spec.missing(ctx))
        assertFalse("the file it has must not be reported missing", "unet.bin" in spec.missing(ctx))
    }

    // ---- catalogue integration -------------------------------------------

    /**
     * ⭐⭐ The point of the whole design: a custom model is resolvable by
     * [ModelCatalog.byId], because that is what `backendTypeOf`,
     * `resolutionOf`, `SelectedModel.set` and the executor's context key read.
     */
    @Test
    fun aCustomModelResolvesThroughTheCatalogue() {
        onDisk("mine", ModelCatalog.SDXL_REQUIRED)
        CustomModels.scan(ctx)
        assertNotNull(ModelCatalog.byId("mine"))
        assertEquals(ModelCatalog.SDXL_NPU, ModelCatalog.backendTypeOf("mine"))
        assertEquals(ModelCatalog.SDXL_NPU_RES, ModelCatalog.resolutionOf("mine"))
        assertTrue(ModelCatalog.all.any { it.id == "mine" })
        // ⚠ And is NOT in `builtIn`, which is what the device sheet counts.
        assertFalse(ModelCatalog.builtIn.any { it.id == "mine" })
    }

    @Test
    fun selectingACustomModelIsAllowedAndSurvivesAReload() {
        onDisk("mine", ModelCatalog.SD15_REQUIRED)
        CustomModels.scan(ctx)
        SelectedModel.set(ctx, "mine")
        assertEquals("mine", SelectedModel.id)
        // ⚠⚠ The ordering trap: `load` drops an id the catalogue cannot see, so
        // it has to scan FIRST. Before it did, a user whose selected checkpoint
        // was imported was reset to V1_MODEL on every launch.
        SelectedModel.load(ctx)
        assertEquals("mine", SelectedModel.id)
        SelectedModel.set(ctx, V1_MODEL)
    }

    /** ⚠ A stored id whose directory is gone still falls back. */
    @Test
    fun aDeletedCustomModelFallsBackOnReload() {
        onDisk("mine", ModelCatalog.SD15_REQUIRED)
        CustomModels.scan(ctx)
        SelectedModel.set(ctx, "mine")
        File(root(), "mine").deleteRecursively()
        SelectedModel.load(ctx)
        assertEquals(V1_MODEL, SelectedModel.id)
    }

    /**
     * ⚠⚠ A directory named after a built-in must not shadow it: [ModelCatalog.byId]
     * returns the first match, so the catalogue entry would answer with the
     * user's files and point its downloads at them.
     */
    @Test
    fun aCollidingNameIsSkipped() {
        onDisk(V1_MODEL, ModelCatalog.SDXL_REQUIRED)
        assertTrue(CustomModels.scan(ctx).isEmpty())
        // The built-in still answers, still as SD 1.5.
        assertEquals(Family.SD15, ModelCatalog.byId(V1_MODEL)!!.family)
        assertFalse(ModelCatalog.byId(V1_MODEL)!!.isCustom)
    }

    /** ⚠ `builds.first()` threw here; a custom model has none. */
    @Test
    fun aCustomModelHasNoBuildAndDoesNotThrowForOne() {
        onDisk("mine", ModelCatalog.SD15_REQUIRED)
        val spec = CustomModels.scan(ctx).single()
        assertNull(spec.best)
        assertNull(
            spec.buildFor(
                DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750"),
            ),
        )
    }

    // ---- importing -------------------------------------------------------

    @Test
    fun importUnpacksFlattenedAndClassifies() {
        val zip = zipOf(ModelCatalog.SDXL_REQUIRED, prefix = "output_1024/qnn_models_8gen3/")
        val spec = CustomModels.import(ctx, "brought", { zip.inputStream() })
        assertEquals(Family.SDXL, spec.family)
        assertTrue(spec.installed(ctx))
        // ⚠ Flattened: the backend resolves siblings by bare filename, so a
        // nested tree is an install that cannot start.
        assertTrue(File(root(), "brought/clip_2.mnn").isFile)
        assertFalse(File(root(), "brought/output_1024").exists())
    }

    @Test
    fun importPreservesEmptyVPredictionMarkerForLaunch() {
        val zip = File.createTempFile("vpred-model", ".zip")
        ZipOutputStream(zip.outputStream()).use { output ->
            for (name in ModelCatalog.SD15_REQUIRED) {
                output.putNextEntry(ZipEntry(name))
                output.write("x".toByteArray())
                output.closeEntry()
            }
            output.putNextEntry(ZipEntry(BackendProcess.V_PRED_MARKER))
            output.closeEntry()
        }
        val spec = CustomModels.import(ctx, "vpred", { zip.inputStream() })
        val marker = File(spec.dir(ctx), BackendProcess.V_PRED_MARKER)
        assertTrue(marker.isFile)
        assertEquals(0L, marker.length())
        assertEquals(listOf("--use_v_pred"), BackendProcess.vPredictionArgs(spec.dir(ctx)))
    }

    /**
     * ⚠⚠ **A REAL archive from Windows PowerShell's `Compress-Archive`**, which
     * writes `\` separators in violation of the ZIP spec.
     *
     * ⭐ This is a checked-in binary fixture rather than a synthesised zip on
     * purpose: the bug is *in the bytes the tool produces*, and every zip this
     * suite builds with `ZipOutputStream` is conformant and therefore cannot
     * reproduce it. Found on the device 2026-09-10, after the JVM tests above
     * had all passed.
     *
     * ⚠ The failure it guards is silent: backslash is an ordinary filename
     * character on Android, so the entries extracted *successfully* under names
     * like `output_512\qnn_models_8gen2\clip_v2.mnn` and the import was then
     * rejected as "not a checkpoint" — blaming the archive for holding the
     * right files under the wrong names.
     */
    @Test
    fun aWindowsCompressArchiveZipImportsCorrectly() {
        val bytes = javaClass.classLoader!!
            .getResourceAsStream("windows-compress-archive.zip")!!.readBytes()
        val spec = CustomModels.import(ctx, "from-windows", { bytes.inputStream() })
        assertEquals(Family.SD15, spec.family)
        assertTrue("every required file must be present", spec.installed(ctx))
        // ⚠ The exact shape of the bug: a file named for its whole path.
        assertTrue(File(root(), "from-windows/clip_v2.mnn").isFile)
        assertNull(
            "no entry may keep a path separator in its name",
            File(root(), "from-windows").listFiles().orEmpty()
                .firstOrNull { '\\' in it.name || '/' in it.name },
        )
        // ⚠ And the config.json inside it is read, so the whole path works.
        assertEquals("Inbox Test", spec.label)
    }

    /**
     * ⭐ Flattening to the last segment is also the traversal guard: an entry
     * that tries to climb out lands in the model directory under a bare name.
     */
    @Test
    fun aTraversingEntryCannotEscapeTheModelDirectory() {
        val f = File.createTempFile("evil", ".zip")
        ZipOutputStream(f.outputStream()).use { z ->
            for (n in ModelCatalog.SD15_REQUIRED) {
                z.putNextEntry(ZipEntry(n)); z.write("x".toByteArray()); z.closeEntry()
            }
            z.putNextEntry(ZipEntry("../../../evil.txt")); z.write("x".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("..\\..\\evil2.txt")); z.write("x".toByteArray()); z.closeEntry()
        }
        CustomModels.import(ctx, "evil", { f.inputStream() })
        assertTrue(File(root(), "evil/evil.txt").isFile)
        assertTrue(File(root(), "evil/evil2.txt").isFile)
        assertFalse(File(root().parentFile, "evil.txt").exists())
        assertFalse(File(root(), "../evil2.txt").exists())
    }

    /** ⚠ A Mac's resource forks share the basenames and would land on top. */
    @Test
    fun macosxJunkIsSkipped() {
        val zip = zipOf(
            ModelCatalog.SD15_REQUIRED + listOf(".DS_Store"),
            prefix = "",
        ).let { plain ->
            // Rebuild with a __MACOSX sibling for each entry.
            val f = File.createTempFile("mac", ".zip")
            ZipOutputStream(f.outputStream()).use { z ->
                for (n in ModelCatalog.SD15_REQUIRED) {
                    z.putNextEntry(ZipEntry(n)); z.write("x".toByteArray()); z.closeEntry()
                    z.putNextEntry(ZipEntry("__MACOSX/._$n")); z.write("junk".toByteArray()); z.closeEntry()
                }
                z.putNextEntry(ZipEntry(".DS_Store")); z.write("junk".toByteArray()); z.closeEntry()
            }
            plain.delete()
            f
        }
        CustomModels.import(ctx, "mac", { zip.inputStream() })
        val names = File(root(), "mac").listFiles().orEmpty().map { it.name }.toSet()
        assertEquals(ModelCatalog.SD15_REQUIRED.toSet(), names)
    }

    /** ⚠ Nothing recognisable: the directory is removed, not left half-made. */
    @Test
    fun importOfSomethingElseFailsAndCleansUp() {
        val zip = zipOf(listOf("readme.txt", "model.safetensors"))
        assertThrows(java.io.IOException::class.java) {
            CustomModels.import(ctx, "junk", { zip.inputStream() })
        }
        assertFalse(File(root(), "junk").exists())
    }

    /** ⭐ SD 1.5's MNN package imports as a model for the CPU and GPU, on every phone. Until 2026-12-31 it was refused (GitHub #58). */
    @Test
    fun anSd15MnnPackageImportsForTheCpuAndGpu() {
        val spec = CustomModels.import(ctx, "cpu", { zipOf(ModelCatalog.SD15_CPU_REQUIRED).inputStream() })
        assertEquals(Family.SD15, spec.family)
        assertEquals(ModelCatalog.SD15_CPU, spec.backendType)
        assertEquals(Runtime.CPU, spec.runtime)
        assertEquals(ModelCatalog.SD15_CPU_SIZES, spec.availableResolutions(ctx))
        assertTrue(spec.missing(ctx).toString(), spec.installed(ctx))
        // ⚠ The graph alone draws nothing: its weights are named as missing.
        File(root(), "cpu/unet.mnn.weight").delete()
        assertEquals(listOf("unet.mnn.weight"), CustomModels.scan(ctx).single { it.id == "cpu" }.missing(ctx))
        // ⭐ …but a package that holds them inside the .mnn is whole.
        java.io.RandomAccessFile(File(root(), "cpu/unet.mnn"), "rw").use { it.setLength(9L shl 20) }
        assertTrue(CustomModels.scan(ctx).single { it.id == "cpu" }.installed(ctx))
        // ⚠ The control: an NPU model with a stray unet.mnn beside its unet.bin is the NPU's.
        CustomModels.import(ctx, "npu", { zipOf(ModelCatalog.SD15_REQUIRED + "unet.mnn").inputStream() })
        assertEquals(ModelCatalog.SD15_NPU, CustomModels.scan(ctx).single { it.id == "npu" }.backendType)
    }

    /** ⭐ …broken off after any of its files, by a killed app or a full phone: never installed, and the same name imports again. */
    @Test
    fun anSd15MnnImportBrokenOffAnywhereIsNoModel() {
        val all = ModelCatalog.SD15_CPU_REQUIRED
        for (n in all.indices) {
            // The app was killed: the files so far, the next one half written, and the mark.
            File(root(), "cut$n").mkdirs()
            all.take(n).forEach { File(root(), "cut$n/$it").writeText("x") }
            File(root(), "cut$n/${all[n]}.part").writeText("x")
            File(root(), "cut$n/.importing").writeText("")
            CustomModels.recoverReplaced(ctx)
            assertFalse("killed at ${all[n]}", CustomModels.scan(ctx).any { it.id == "cut$n" && it.installed(ctx) })
            assertTrue("again after ${all[n]}", CustomModels.import(ctx, "cut$n", { zipOf(all).inputStream() }).installed(ctx))
            // The storage was full: nothing of it stays.
            val full = java.io.IOException("write failed: ENOSPC (No space left on device)")
            var stop = false
            assertThrows(java.io.IOException::class.java) {
                CustomModels.import(ctx, "full$n", { zipOf(all).inputStream() }, { stop = it.phase == "extracting ${all[n]}" }, { if (stop) throw full else false })
            }
            assertFalse("full at ${all[n]}", File(root(), "full$n").exists())
        }
    }

    /** ⭐ GitHub #56: the SELECTED model deletes (it was refused, and stayed "in use" after Wan runs). */
    @Test
    fun theSelectedModelDeletes() {
        CustomModels.import(ctx, "mine", { zipOf(ModelCatalog.SD15_REQUIRED).inputStream() })
        CustomModels.scan(ctx)
        SelectedModel.set(ctx, "mine")
        ModelInstaller.delete(ctx, ModelCatalog.byId("mine")!!)
        assertFalse(File(root(), "mine").exists())
    }

    /** ⭐ GitHub #58: SDXL's MNN package (Local Dream's layout, `SDXL` marker) imports as SDXL on the CPU. */
    @Test
    fun anSdxlMnnPackageImportsAsSdxlOnTheCpu() {
        val zip = zipOf(ModelCatalog.SDXL_MNN_REQUIRED + "SDXL" + "vae_tile_size.txt")
        CustomModels.import(ctx, "xlcpu", { zip.inputStream() })
        val spec = CustomModels.scan(ctx).single { it.id == "xlcpu" }
        assertEquals(Family.SDXL, spec.family)
        assertEquals(ModelCatalog.SDXL_MNN, spec.backendType)
        assertEquals(Runtime.CPU, spec.runtime)
        assertEquals(ModelCatalog.SDXL_MNN_REQUIRED, spec.requiredFiles)
        assertTrue(spec.fixedCanvas)
        // ⭐ TG #7227: prompts past 77 tokens, three chunks (`backend-patches/048`), so the counter reads /231.
        assertEquals(CustomModels.SDXL_MNN_TOKENS, spec.promptTokens)
    }

    /**
     * ⚠ An incomplete-but-classifiable archive is KEPT. The files are the
     * user's, and deleting would mean re-importing gigabytes to find out what
     * was absent.
     */
    @Test
    fun anIncompleteImportIsKeptSoItCanSayWhy() {
        val zip = zipOf(listOf("clip_v2.mnn", "unet.bin"))
        val spec = CustomModels.import(ctx, "short", { zip.inputStream() })
        assertFalse(spec.installed(ctx))
        assertTrue(File(root(), "short/unet.bin").isFile)
        assertTrue(spec.missing(ctx).isNotEmpty())
    }

    /** ⚠ A retry must not count last attempt's files toward "complete". */
    @Test
    fun reimportingReplacesRatherThanMerges() {
        CustomModels.import(ctx, "again", { zipOf(ModelCatalog.SD15_REQUIRED - "vae_encoder.bin").inputStream() })
        CustomModels.import(ctx, "again", { zipOf(listOf("clip_v2.mnn", "vae_encoder.bin")).inputStream() })
        assertFalse(
            "the first import's files must not survive the second",
            ModelCatalog.byId("again")!!.installed(ctx),
        )
        assertFalse(File(root(), "again/unet.bin").exists())
    }

    /** ⭐ The user's choice (2026-12-24, "Keep the old model"): it was deleted for a zip that could not run. */
    @Test
    fun anIncompleteZipOverAWholeModelIsRefusedAndTheModelStays() {
        CustomModels.import(ctx, "mine", { zipOf(ModelCatalog.SD15_REQUIRED).inputStream() })
        val before = files("mine")
        val e = assertThrows(java.io.IOException::class.java) {
            CustomModels.import(ctx, "mine", { zipOf(ModelCatalog.SD15_REQUIRED - "unet.bin").inputStream() })
        }
        assertEquals(ctx.getString(R.string.import_kept_incomplete, "mine", "unet.bin"), e.message)
        assertEquals(before, files("mine"))
        CustomModels.scan(ctx)
        assertTrue(ModelCatalog.byId("mine")!!.installed(ctx))
        assertEquals("nothing is left aside", emptyList<String>(), root().list()!!.filter { it.startsWith(".replaced-") })
    }

    // ---- audit A02-1, A02-2: what an import does to a folder that is already there -------------------------

    private fun files(name: String) = File(root(), name).list().orEmpty().filter { !it.startsWith(".") }.toSet()

    @Test
    fun aFailedImportOverAnEarlierOneLeavesTheOldModelWhole() {
        CustomModels.import(ctx, "mine", { zipOf(ModelCatalog.SD15_REQUIRED).inputStream() })
        val before = files("mine")
        assertThrows(java.io.IOException::class.java) {
            CustomModels.import(ctx, "mine", { zipOf(listOf("readme.txt")).inputStream() })
        }
        assertEquals(before, files("mine"))
        assertTrue(ModelCatalog.byId("mine")!!.installed(ctx))
        assertEquals("nothing is left aside", emptyList<String>(), root().list()!!.filter { it.startsWith(".replaced-") })
    }

    @Test
    fun aFolderThatIsNotAnImportIsRefusedAndKept() {
        val tool = File(root(), "sam2").apply { mkdirs() }.resolve("encoder.bin").apply { writeBytes(ByteArray(8)) }
        assertThrows(IllegalArgumentException::class.java) {
            CustomModels.import(ctx, "sam2", { zipOf(ModelCatalog.SD15_REQUIRED).inputStream() })
        }
        assertTrue("the tool's file is still there", tool.isFile)
        assertEquals(setOf("encoder.bin"), files("sam2"))
    }

    @Test
    fun anImportThatRunsOutOfStorageLeavesTheOldModelAndSaysWhatToDo() {
        // ⭐ CK-B4: short of storage the old folder was deleted first; a wrong file or a Cancel then left nothing.
        CustomModels.import(ctx, "tight", { zipOf(ModelCatalog.SD15_REQUIRED).inputStream() })
        val before = files("tight")
        val full = object : java.io.InputStream() {
            override fun read(): Int = throw java.io.IOException("write failed: ENOSPC (No space left on device)")
        }
        val e = assertThrows(java.io.IOException::class.java) { CustomModels.import(ctx, "tight", { full }) }
        assertTrue(e.message, "Free some space" in e.message!! && "tight" in e.message!!)
        assertFalse("a streamed file has no size, so no number is claimed", "GB more" in e.message!!)
        assertEquals(before, files("tight"))
        assertTrue(ModelCatalog.byId("tight")!!.installed(ctx))
        // Another failure is said as it came.
        val swap = CustomModels.beginReplace(ctx, "tight")
        assertNotNull(swap.aside)
        val other = java.io.IOException("not a zip")
        assertTrue(swap.said(other) === other)
        swap.failed()
        assertEquals(before, files("tight"))
    }

    /** ⭐ CK-B4: the old model stays, and the sentence says how much space is missing. A file whose size is known, as the picker's is. */
    @Test
    fun aReplacementThatDoesNotFitSaysHowMuchSpaceIsMissing() {
        CustomModels.import(ctx, "tight", { zipOf(ModelCatalog.SD15_REQUIRED).inputStream() })
        val before = files("tight")
        val zip = zipOf(ModelCatalog.SD15_REQUIRED)
        val e = assertThrows(java.io.IOException::class.java) {
            CustomModels.import(ctx, "tight", {
                object : java.io.FileInputStream(zip) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int = throw java.io.IOException("write failed: ENOSPC (No space left on device)")
                }
            })
        }
        assertTrue(e.message, "About 0.1 GB more is needed. Free some space" in e.message!!)
        assertEquals(before, files("tight"))
        assertTrue(ModelCatalog.byId("tight")!!.installed(ctx))
        val picked = CustomModels.Picked { zip.inputStream() }
        assertEquals("full while the parts download, before the file is opened: the weights alone would be too low", null, picked.missing(5))
        picked.open().use { it.read(ByteArray(10), 0, 10) }
        assertEquals("the rest, at the size what was read became", (zip.length() - 10) / 2, picked.missing(5)!!)
        assertEquals("a streamed file has no size", null, CustomModels.Picked { zip.readBytes().inputStream() }.apply { open().read() }.missing(5))
        assertEquals("rounded up", "2.1", CustomModels.gbUp(2_010_000_000L))
    }

    /** ⭐ Audit A02-6: every refresh of the model list read 8 MB of each installed video model. */
    @Test
    fun aRefreshReadsNoVideoModelAndAnUnknownFileOnlyOnce() {
        onDisk(ModelCatalog.video.first().id, listOf("dit.gguf"))
        val before = CustomModels.detectReads
        CustomModels.scan(ctx)
        assertEquals("a video model is the catalogue's", before, CustomModels.detectReads)
        val dir = onDisk("mystery", listOf("dit.safetensors"))
        repeat(3) { CustomModels.scan(ctx) }
        assertEquals(before + 1, CustomModels.detectReads)
        File(dir, "dit.safetensors").writeText("another file")
        CustomModels.scan(ctx)
        assertEquals("a changed one is asked again", before + 2, CustomModels.detectReads)
    }

    @Test
    fun aFolderLeftAsideByAKilledAppComesBackWhenTheImportIsNotWhole() {
        onDisk(".replaced-killed", ModelCatalog.SD15_REQUIRED)
        File(root(), "killed").apply { mkdirs() }.resolve("unet.bin.part").writeBytes(ByteArray(4))
        CustomModels.scan(ctx)
        assertEquals(ModelCatalog.SD15_REQUIRED.toSet(), files("killed"))
        assertFalse(File(root(), ".replaced-killed").exists())
        // …and is deleted when the import it made way for is whole.
        onDisk(".replaced-killed", listOf("old.bin"))
        CustomModels.scan(ctx)
        assertFalse(File(root(), ".replaced-killed").exists())
        assertEquals(ModelCatalog.SD15_REQUIRED.toSet(), files("killed"))
    }

    /** ⭐ The new import refers to the old folder's parts (same size, nothing to download): they went with it, gigabytes of them. */
    @Test
    fun thePartsANewImportReadsInTheOldFolderMoveToIt() {
        CustomModels.import(ctx, "mine", { zipOf(ModelCatalog.SD15_REQUIRED).inputStream() })
        File(root(), "mine/vae.safetensors").writeText("the only copy")
        val swap = CustomModels.beginReplace(ctx, "mine")
        val dir = File(root(), "mine")
        SharedFiles.writeRef(dir, "vae.safetensors", File(swap.aside!!, "vae.safetensors"))
        swap.done()
        assertFalse(swap.aside!!.exists())
        assertEquals("the only copy", File(dir, "vae.safetensors").readText())
        assertFalse(SharedFiles.refFile(dir, "vae.safetensors").exists())
    }

    /** ⭐ A model whose parts another import reads was deleted before the new file was read: a Cancel left nothing. */
    @Test
    fun aFailedImportOverAModelOthersReadBringsItBack() {
        CustomModels.import(ctx, "lender", { zipOf(ModelCatalog.SD15_REQUIRED).inputStream() })
        File(root(), "lender/vae.safetensors").writeText("shared")
        val reader = onDisk("reader", ModelCatalog.SD15_REQUIRED)
        SharedFiles.writeRef(reader, "vae.safetensors", File(root(), "lender/vae.safetensors"))
        val swap = CustomModels.beginReplace(ctx, "lender")
        assertNotNull("kept until the new one is whole", swap.aside)
        assertEquals("shared", File(reader, "vae.safetensors").readText())
        swap.failed()
        assertEquals(ModelCatalog.SD15_REQUIRED.toSet(), files("lender"))
        assertEquals("shared", File(reader, "vae.safetensors").readText())
    }

    /** ⭐ A new import killed half way: hidden gigabytes, and its name read as taken. One under way is left alone. */
    @Test
    fun aHalfMadeFolderGoesUnlessItsImportIsRunning() {
        onDisk("killed", listOf(".importing", "dit.gguf.part", "vae.safetensors"))
        val live = CustomModels.beginReplace(ctx, "live")
        File(root(), "live/dit.gguf.part").writeText("x")
        CustomModels.scan(ctx)
        assertFalse(File(root(), "killed").exists())
        assertTrue(File(root(), "live/dit.gguf.part").isFile)
        live.failed()
    }

    /** ⭐ …and one from before the mark existed may be imported again under its own name; another tool's folder may not. */
    @Test
    fun anOlderVersionsHalfMadeImportGivesItsNameBack() {
        onDisk("old", listOf("dit.safetensors.part", "vae.safetensors"))
        CustomModels.beginReplace(ctx, "old").run { assertEquals(null, aside); failed() }
        onDisk("borrows", listOf("dit.gguf.part", CustomModels.PARTS_FROM_FILE))
        CustomModels.beginReplace(ctx, "borrows").run { assertEquals(null, aside); failed() }
        // ⚠ With no weights begun, a folder is anybody's.
        onDisk("bare", listOf(CustomModels.PARTS_FROM_FILE))
        assertThrows(IllegalArgumentException::class.java) { CustomModels.beginReplace(ctx, "bare") }
        onDisk("tool", listOf("dit.gguf.part", "encoder.onnx"))
        assertThrows(IllegalArgumentException::class.java) { CustomModels.beginReplace(ctx, "tool") }
        assertTrue(File(root(), "tool/encoder.onnx").isFile)
    }

    /** ⭐ Killed after the last file and before the mark went: the model is whole, and its next replace keeps it until then. */
    @Test
    fun aWholeModelLosesTheUnfinishedMark() {
        val dir = onDisk("kept", ModelCatalog.SD15_REQUIRED + ".importing")
        CustomModels.scan(ctx)
        assertFalse(File(dir, ".importing").exists())
        val swap = CustomModels.beginReplace(ctx, "kept")
        assertTrue("set aside, not deleted", swap.aside?.isDirectory == true)
        swap.failed()
        assertTrue(File(dir, ModelCatalog.SD15_REQUIRED.first()).isFile)
    }

    /** ⭐ …and the same when the app was killed before [CustomModels.Replace.done]. */
    @Test
    fun thePartsReadInAFolderLeftAsideMoveToTheWholeImport() {
        val part = ModelCatalog.SD15_REQUIRED.last()
        val aside = onDisk(".replaced-whole", ModelCatalog.SD15_REQUIRED)
        val dir = onDisk("whole", ModelCatalog.SD15_REQUIRED - part)
        SharedFiles.writeRef(dir, part, File(aside, part))
        CustomModels.scan(ctx)
        assertFalse(aside.exists())
        assertTrue(File(dir, part).isFile)
    }

    /** ⭐ The user's choice (2026-12-24): the first import of a name said "write failed: ENOSPC (No space left on device)". */
    @Test
    fun aNewImportThatFillsTheStorageSaysSoInPlainWords() {
        val zip = zipOf(ModelCatalog.SD15_REQUIRED)
        val raw = java.io.IOException("write failed: ENOSPC (No space left on device)")
        val sized = assertThrows(java.io.IOException::class.java) {
            CustomModels.import(ctx, "fresh", {
                object : java.io.FileInputStream(zip) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int = throw raw
                }
            })
        }
        assertEquals("not enough storage for \"fresh\". About 0.1 GB more is needed. Free some space and import again", sized.message)
        assertFalse(File(root(), "fresh").exists())
        val streamed = object : java.io.InputStream() { override fun read(): Int = throw raw }
        val e = assertThrows(java.io.IOException::class.java) { CustomModels.import(ctx, "fresh", { streamed }) }
        assertEquals("not enough storage for \"fresh\". Free some space and import again", e.message)
        // ⚠ Known by its cause, whatever language it is said in: a saved Mr.J download is kept on it.
        assertTrue(CustomModels.outOfStorage(java.io.IOException("ストレージ", e)))
        assertTrue(e.cause === raw)
    }

    @Test
    fun aHalfMadeImportLeftByAKilledAppCanBeImportedAgain() {
        val swap = CustomModels.beginReplace(ctx, "half")
        File(root(), "half/unet.bin.part").writeBytes(ByteArray(4))
        assertEquals(null, swap.aside)
        val spec = CustomModels.import(ctx, "half", { zipOf(ModelCatalog.SD15_REQUIRED).inputStream() })
        assertTrue(spec.installed(ctx))
    }

    /** ⭐ CK-B4: the half-made folder makes room for its own retry; kept aside, a full phone could never finish one. */
    @Test
    fun aHalfMadeImportIsNotKeptWhenItsRetryRunsOutOfStorage() {
        CustomModels.beginReplace(ctx, "dead")
        val part = File(root(), "dead/dit.safetensors.part").apply { writeBytes(ByteArray(4)) }
        val swap = CustomModels.beginReplace(ctx, "dead")
        assertFalse("its bytes are freed before the new copy starts", part.exists())
        assertEquals(null, swap.aside)
        val full = java.io.IOException("write failed: ENOSPC (No space left on device)")
        assertEquals("no advice to delete a model that has no row", ctx.getString(R.string.import_full_new, "dead"), swap.said(full).message)
        swap.failed()
        assertEquals(emptyList<String>(), root().list()!!.filter { "dead" in it })
    }

    @Test
    fun namesAreComparedWithoutCase() {
        assertEquals("ponyrealism_v23_2", CustomModels.nameFromFile("ponyrealism_v23.safetensors", setOf("PonyRealism_v23")))
        assertTrue(CustomModels.isReserved(V1_MODEL.uppercase()))
        assertTrue("a video model's id is not a name to import under", CustomModels.isReserved(ModelCatalog.video.first().id))
    }

    @Test
    fun reservedAndMalformedNamesAreRefused() {
        val zip = zipOf(ModelCatalog.SD15_REQUIRED)
        assertThrows(IllegalArgumentException::class.java) {
            CustomModels.import(ctx, V1_MODEL, { zip.inputStream() })
        }
        for (bad in listOf("", "  ", "a/b", "a\\b", "a:b", ".hidden")) {
            assertFalse("\"$bad\" must be refused", CustomModels.isValidName(bad))
        }
        assertTrue(CustomModels.isValidName("my model 2"))
    }

    // ---- config.json -----------------------------------------------------

    /** ⭐ Upstream's mechanism, which DreamUI dropped. Upstream's key names. */
    @Test
    fun configJsonSuppliesLabelAndPrompts() {
        val dir = onDisk("mine", ModelCatalog.SD15_REQUIRED)
        File(dir, "config.json").writeText(
            """{"label":"My Checkpoint","default_prompt":"a cat","default_negative_prompt":"blurry"}""",
        )
        val spec = CustomModels.scan(ctx).single()
        assertEquals("mine", spec.id)
        assertEquals("My Checkpoint", spec.label)
        assertEquals("a cat", spec.prompt)
        assertEquals("blurry", spec.negative)
    }

    /** ⭐ GitHub #29: a rename changes the shown name only, keeps the other keys, and keeps the id. */
    @Test
    fun aRenameWritesTheLabelAndKeepsTheRest() {
        val dir = onDisk("mine", ModelCatalog.SD15_REQUIRED)
        File(dir, "config.json").writeText("""{"label":"Old","default_prompt":"a cat"}""")
        CustomModels.Config.writeLabel(dir, "  New name ")
        val spec = CustomModels.scan(ctx).single()
        assertEquals("mine", spec.id)
        assertEquals("New name", spec.label)
        assertEquals("a cat", spec.prompt)
        // ⚠ And one with no config.json yet gets one.
        val bare = onDisk("bare", ModelCatalog.SD15_REQUIRED)
        CustomModels.Config.writeLabel(bare, "Bare")
        assertEquals("Bare", CustomModels.scan(ctx).single { it.id == "bare" }.label)
    }

    /** A model imported as [name], its archive bringing [config] when it has one. */
    private fun importAs(name: String, config: String? = null, files: List<String> = ModelCatalog.SD15_REQUIRED) {
        val f = File.createTempFile("model", ".zip")
        ZipOutputStream(f.outputStream()).use { z ->
            for (n in files + listOfNotNull(config?.let { "config.json" })) {
                z.putNextEntry(ZipEntry(n)); z.write((if (n == "config.json") config!! else "x").toByteArray()); z.closeEntry()
            }
        }
        CustomModels.import(ctx, name, { f.inputStream() })
    }
    private fun held(name: String) = CustomModels.scan(ctx).single { it.id == name }
    private fun said(name: String) = held(name).let { listOf(it.label, it.steps, it.cfg, it.scheduler, it.prompt, it.negative) }

    /** ⭐ Imported again under its name, a model keeps the name and the defaults its owner gave it: the new folder had neither. */
    @Test
    fun importedAgainItKeepsItsNameAndItsDefaults() {
        importAs("mine")
        val dir = File(root(), "mine")
        CustomModels.Config.writeLabel(dir, "Night portraits")
        CustomModels.Config.writeDefaults(dir, 9, 1.5, "euler_a", "a lamp", "blurry")
        val kept = listOf("Night portraits", 9, 1.5, "euler_a", "a lamp", "blurry")
        assertEquals(kept, said("mine"))
        repeat(2) { importAs("mine"); assertEquals("import ${it + 2}", kept, said("mine")) }
        // A new archive with a name and defaults of its own does not undo what was set here, and fills what was not.
        importAs("mine", """{"label":"Theirs","default_steps":30,"default_cfg":7,"default_scheduler":"dpm","default_prompt":"theirs"}""")
        assertEquals(kept, said("mine"))
        // An import that fails brings the old one back as it was.
        assertThrows(java.io.IOException::class.java) { importAs("mine", files = listOf("readme.txt")) }
        assertEquals(kept, said("mine"))
        // The app killed after the last file: the next scan finishes the import.
        val aside = File(root(), ".replaced-mine")
        assertTrue(dir.renameTo(aside))
        onDisk("mine", ModelCatalog.SD15_REQUIRED)
        assertEquals("finished by the scan", kept, said("mine"))
        assertFalse(aside.exists())
    }

    /** ⭐ What an archive said itself gives way to what the new one says; a prompt the person emptied stays empty. */
    @Test
    fun onlyWhatThePersonSetWinsOverANewArchive() {
        importAs("mine", """{"label":"First","default_steps":30,"default_prompt":"theirs"}""")
        CustomModels.Config.writeDefaults(File(root(), "mine"), null, 3.0, null, "", null)
        importAs("mine", """{"label":"Second","default_cfg":7,"default_prompt":"theirs again"}""")
        val m = held("mine")
        assertEquals(listOf("Second", 30, 3.0, ""), listOf(m.label, m.steps, m.cfg, m.prompt))
    }

    /** ⚠ A folder zipped out of the app and shared says what ITS owner set: at the next import that is an archive's word, no more. */
    @Test
    fun whatAnotherPersonSetIsNotOnesOwn() {
        val shared = """{"label":"Theirs","default_steps":30,"set_in_app":["label","default_steps"]}"""
        importAs("mine", shared)
        assertEquals("Theirs", held("mine").label)
        CustomModels.Config.writeLabel(File(root(), "mine"), "My own")
        importAs("mine", """{"label":"Newer","default_steps":12}""")
        assertEquals(listOf("My own", 12), held("mine").let { listOf(it.label, it.steps) })
        // Finished by the scan, it is an archive's word too.
        val dir = File(root(), "other")
        onDisk("other", ModelCatalog.SD15_REQUIRED + ".importing")
        File(dir, "config.json").writeText(shared)
        CustomModels.scan(ctx)
        importAs("other", """{"label":"Newer","default_steps":12}""")
        assertEquals(listOf("Newer", 12), held("other").let { listOf(it.label, it.steps) })
    }

    /** ⚠ Another kind of model under the name takes neither: the steps were the old one's. */
    @Test
    fun anotherKindOfModelUnderTheNameStartsFresh() {
        importAs("mine")
        val dir = File(root(), "mine")
        CustomModels.Config.writeLabel(dir, "Night portraits")
        CustomModels.Config.writeDefaults(dir, 9, 1.5, "euler_a", null, null)
        importAs("mine", files = ModelCatalog.SDXL_REQUIRED)
        val m = held("mine")
        assertEquals(Family.SDXL, m.family)
        assertEquals("mine", m.label)
        assertTrue("steps ${m.steps}", m.steps != 9)
    }

    /** ⚠ An old folder that cannot be dropped stays for the next scan: its name must not undo a later one. */
    @Test
    fun anOldFolderThatStaysDoesNotUndoALaterRename() {
        importAs("mine")
        val dir = File(root(), "mine")
        File(dir, "vae.safetensors").writeText("read by another")
        CustomModels.Config.writeLabel(dir, "First name")
        val swap = CustomModels.beginReplace(ctx, "mine")
        onDisk("mine", ModelCatalog.SD15_REQUIRED)
        val reader = File(root(), "reader").apply { mkdirs() }
        SharedFiles.writeRef(reader, "vae.safetensors", File(swap.aside!!, "vae.safetensors"))
        File(reader, "vae.safetensors/inside").apply { parentFile!!.mkdirs() }.writeText("x")
        swap.done()
        assertEquals("First name", held("mine").label)
        CustomModels.Config.writeLabel(dir, "Second name")
        repeat(2) { assertEquals("Second name", held("mine").label) }
        assertTrue("the old one is still there", swap.aside!!.isDirectory)
        // ⭐ The new one loses a file: the old one comes back with its name, and hands it on again the next time.
        File(dir, ModelCatalog.SD15_REQUIRED.last()).delete()
        assertEquals("First name", held("mine").label)
        assertFalse(swap.aside!!.exists())
        importAs("mine")
        assertEquals("First name", held("mine").label)
    }

    /**
     * ⭐⭐ The field that makes `config.json` load-bearing: a distilled
     * checkpoint declares the sampler it was tuned for, and a new sampler node
     * picks it up. Without it the backend's `dpm` default applies and the model
     * renders crunchy at its own published settings.
     */
    @Test
    fun configJsonSuppliesTheScheduler() {
        val dir = onDisk("mine", ModelCatalog.SDXL_REQUIRED)
        File(dir, "config.json").writeText("{\"default_scheduler\":\"euler_a\"}")
        assertEquals("euler_a", CustomModels.scan(ctx).single().scheduler)
    }

    /**
     * ⚠⚠ An unknown sampler is DROPPED for the backend's default, not passed
     * through. `Pipeline.hpp` does not reject an unknown string — it falls
     * through to `dpm` in silence — so forwarding a typo would reproduce
     * exactly the bug this field exists to fix and blame the checkpoint.
     */
    @Test
    fun anUnknownSchedulerFallsBackRatherThanBeingForwarded() {
        val dir = onDisk("mine", ModelCatalog.SD15_REQUIRED)
        File(dir, "config.json").writeText("{\"default_scheduler\":\"euler-a\"}")
        assertEquals(ModelCatalog.DEFAULT_SCHEDULER, CustomModels.scan(ctx).single().scheduler)
    }

    /**
     * ⭐⭐ The full distilled-model recipe from one file: this is what makes an
     * imported turbo checkpoint usable without the user knowing anything.
     */
    @Test
    fun configJsonSuppliesTheWholeRecipe() {
        val dir = onDisk("turbo", ModelCatalog.SDXL_REQUIRED)
        File(dir, "config.json").writeText(
            "{\"default_scheduler\":\"euler_a\",\"default_steps\":10,\"default_cfg\":1.5}"
        )
        val spec = CustomModels.scan(ctx).single()
        assertEquals("euler_a", spec.scheduler)
        assertEquals(10, spec.steps)
        assertEquals(1.5, spec.cfg, 0.001)
    }

    /**
     * ⚠ Out-of-range values are CLAMPED, not dropped. An author who writes 60
     * steps meant "a lot", and silently giving them 20 would be worse than
     * giving them the most the slider can express.
     */
    @Test
    fun outOfRangeStepsAndCfgAreClamped() {
        val dir = onDisk("wild", ModelCatalog.SD15_REQUIRED)
        File(dir, "config.json").writeText(
            "{\"default_steps\":600,\"default_cfg\":99.0}"
        )
        val spec = CustomModels.scan(ctx).single()
        assertEquals(ModelCatalog.STEPS_RANGE.last, spec.steps)
        assertEquals(ModelCatalog.CFG_RANGE.endInclusive, spec.cfg, 0.001)
    }

    /** ⚠ No config at all is the backend's default, so nothing changes. */
    @Test
    fun noConfigMeansTheBackendDefault() {
        onDisk("mine", ModelCatalog.SD15_REQUIRED)
        assertEquals(ModelCatalog.DEFAULT_SCHEDULER, CustomModels.scan(ctx).single().scheduler)
    }

    /**
     * ⚠ A malformed config must not cost the user the import — the model's
     * files are fine and only the metadata is unreadable.
     */
    @Test
    fun aBrokenConfigIsIgnoredNotFatal() {
        val dir = onDisk("mine", ModelCatalog.SD15_REQUIRED)
        File(dir, "config.json").writeText("{ this is not json")
        val spec = CustomModels.scan(ctx).single()
        assertEquals("mine", spec.label)
        assertTrue(spec.installed(ctx))
    }

    /**
     * ⚠⚠ `config.json` is metadata ONLY. A family key would be a way for the
     * archive to contradict its own files, which is the failure this design
     * exists to prevent — so an SDXL directory claiming SD 1.5 stays SDXL.
     */
    @Test
    fun configCannotOverrideTheInferredFamily() {
        val dir = onDisk("mine", ModelCatalog.SDXL_REQUIRED)
        File(dir, "config.json").writeText(
            """{"family":"SD15","backendType":"sd15npu","resolution":512}""",
        )
        val spec = CustomModels.scan(ctx).single()
        assertEquals(Family.SDXL, spec.family)
        assertEquals(ModelCatalog.SDXL_NPU, spec.backendType)
    }

    // ---- the inbox -------------------------------------------------------

    /** ⭐ The headless path: a zip pushed to `models-inbox/`, no picker. */
    @Test
    fun theInboxImportsByBasenameAndDeletesOnSuccess() {
        val inbox = CustomModels.inbox(ctx).apply { mkdirs() }
        val zip = File(inbox, "from-adb.zip")
        zipOf(ModelCatalog.SD15_REQUIRED).copyTo(zip, overwrite = true)
        val lines = CustomModels.importInbox(ctx)
        assertEquals(1, lines.size)
        assertTrue(lines.single(), lines.single().startsWith("ok"))
        assertNotNull(ModelCatalog.byId("from-adb"))
        assertFalse("a consumed archive must not be imported twice", zip.exists())
    }

    /** ⚠ A failed archive is KEPT, so a retry needs no second push. */
    @Test
    fun aFailedInboxImportKeepsTheZip() {
        val inbox = CustomModels.inbox(ctx).apply { mkdirs() }
        val zip = File(inbox, "nonsense.zip")
        zipOf(listOf("readme.txt")).copyTo(zip, overwrite = true)
        val lines = CustomModels.importInbox(ctx)
        assertTrue(lines.single(), lines.single().startsWith("FAIL"))
        assertTrue(zip.exists())
    }

    // ---- an import the user did not name ------------------------------------

    @Test fun anEmptyNameTakesTheZipsFileName() =
        assertEquals("waiNSFW_v140", CustomModels.nameFromFile("waiNSFW_v140.zip", emptySet()))

    @Test fun aDerivedNameIsMadeSafe() {
        assertEquals("my_model_v2", CustomModels.nameFromFile("my model:v2.ZIP", emptySet()))
        // ⭐ The DiT import picks a bare `.safetensors`, and the suffix reached
        // the directory name and the card's label before this was handled.
        assertEquals(
            "intorealism_zitV90_(1)",
            CustomModels.nameFromFile("intorealism_zitV90_(1).safetensors", emptySet()),
        )
        assertTrue(CustomModels.isValidName(CustomModels.nameFromFile("..hidden.zip", emptySet())))
    }

    /** ⭐ Review round 3: a file name starting `_.` kept the dot, so its import was refused over a name nobody typed. */
    @Test fun aDerivedNameNeverStartsWithADot() {
        for (n in listOf("_.mix.safetensors", "._mix.zip", "__..mix_.gguf")) {
            assertEquals(n, "mix", CustomModels.nameFromFile(n, emptySet()))
        }
    }

    /** ⚠ An import DELETES a directory of the same name, so a derived name never reuses one. */
    @Test fun aDerivedNameNeverReplacesAModel() {
        assertEquals("qteamix_2", CustomModels.nameFromFile("qteamix.zip", setOf("qteamix")))
        assertEquals("mine_3", CustomModels.nameFromFile("mine.zip", setOf("mine", "mine_2")))
    }

    @Test fun noFileNameStillGivesAName() =
        assertEquals("imported", CustomModels.nameFromFile(null, emptySet()))

    /** ⭐ An npuforge SDXL export says its 231-token contract in `qnn_context.txt`. */
    @Test fun anNpuforgeSdxlReadsItsLongContext() {
        onDisk("forge", ModelCatalog.SDXL_REQUIRED)
        File(root(), "forge/qnn_context.txt").writeText("231_masked_v1\n")
        assertEquals(231, CustomModels.scan(ctx).single().promptTokens)
    }

    /** ⚠ What npuforge really writes: upstream's `SDXL` marker AND the context file. */
    @Test fun anNpuforgeSdxlWithItsMarkerReadsItsLongContext() {
        onDisk("forge", ModelCatalog.SDXL_REQUIRED)
        File(root(), "forge/SDXL").writeText("")
        File(root(), "forge/qnn_context.txt").writeText("231_masked_v1")
        assertEquals(231, CustomModels.scan(ctx).single().promptTokens)
    }

    @Test fun anNpuforgeSdxlSwapReadsItsLongContext() {
        onDisk("forge", ModelCatalog.SDXL_SWAP_REQUIRED)
        File(root(), "forge/SDXL").writeText("")
        File(root(), "forge/qnn_context.txt").writeText("231_masked_v1")
        val spec = CustomModels.scan(ctx).single()
        assertEquals(Family.SDXL_SWAP, spec.family)
        assertEquals(231, spec.promptTokens)
    }

    /** ⭐ SDXL Swap v2 (npuforge 1.0.11): six chunks, `462_masked_v1`. */
    @Test fun anSdxlSwapV2ReadsItsSixChunks() {
        onDisk("forge", ModelCatalog.SDXL_SWAP_REQUIRED)
        File(root(), "forge/SDXL").writeText("")
        File(root(), "forge/qnn_context.txt").writeText("462_masked_v1")
        val spec = CustomModels.scan(ctx).single()
        assertEquals(Family.SDXL_SWAP, spec.family)
        assertEquals(462, spec.promptTokens)
    }

    @Test fun aPcSdxlStaysAt77() {
        onDisk("pc", ModelCatalog.SDXL_REQUIRED)
        assertEquals(77, CustomModels.scan(ctx).single().promptTokens)
    }

    /** ⭐ npuforge 1.0.13: a plain SD 1.5 export carrying the masked 231-token UNet as a patch (backend 062). */
    private fun sd15WithLongPatch(patch: Boolean = true) {
        onDisk("forge", ModelCatalog.SD15_REQUIRED)
        File(root(), "forge/swap_features.json").writeText(
            """{"schema":2,"kind":"plain","text_tokens":77,"size":512,""" +
                """"long_prompt":{"text_tokens":231,"chunk":77,"patch":"231_masked.patch","mask":"encoder_attention_mask"}}""",
        )
        if (patch) File(root(), "forge/231_masked.patch").writeText("x")
    }

    @Test fun anSd15ExportWithTheLongPatchReads231AndLaunchesIt() {
        sd15WithLongPatch()
        val spec = CustomModels.scan(ctx).single()
        assertEquals(231, spec.promptTokens)
        assertEquals("231_masked.patch", spec.longPromptPatch)
        // The base 512² takes the patch; it is never a size of its own.
        assertEquals("231_masked.patch", spec.patchFor(ctx, ModelCatalog.SD15_NPU_RES)?.name)
        assertEquals(null, spec.missingPatch(ctx, ModelCatalog.SD15_NPU_RES))
        assertEquals(listOf(ModelCatalog.SD15_NPU_RES), spec.availableResolutions(ctx))
    }

    @Test fun anSd15ExportWhoseLongPatchIsGoneStaysAt77() {
        sd15WithLongPatch(patch = false)
        val spec = CustomModels.scan(ctx).single()
        assertEquals(77, spec.promptTokens)
        assertEquals(null, spec.longPromptPatch)
        assertEquals(null, spec.patchFor(ctx, ModelCatalog.SD15_NPU_RES))
    }

    /** The counter follows the graph the size launches: 231 at 512², 77 at a size patch. */
    @Test fun theCounterSays231OnlyAtTheBaseSize() {
        sd15WithLongPatch()
        CustomModels.scan(ctx)
        fun budget(w: Int, h: Int) = PromptTokens.budgetFor(
            Graph(listOf(
                Node("p", "core.prompt"),
                Node("s", "sd15.sample", params = mapOf("model" to "forge", "width" to "$w", "height" to "$h"),
                    inputs = sources("prompt" to "p")),
            )),
            "p",
        )
        assertEquals(PromptTokens.Budget.CLIP_LONG, budget(512, 512))
        assertEquals(PromptTokens.Budget.CLIP, budget(512, 768))
    }

    @Test fun anSd15ExportsOtherSizeKeepsItsOwnPatch() {
        sd15WithLongPatch()
        File(root(), "forge/512x768.patch").writeText("y")
        val spec = CustomModels.scan(ctx).single()
        assertEquals("512x768.patch", spec.patchFor(ctx, Res(512, 768))?.name)
    }
}
