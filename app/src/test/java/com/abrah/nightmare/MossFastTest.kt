package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ MOSS-Image SFT Fast ([ModelSpec.fasterOf]): the 4-step model with its LoRA in the file. The app never downloads or chooses it by
 * itself; whoever has it keeps it, and a flow that names either runs on the one that is here.
 */
@RunWith(RobolectricTestRunner::class)
class MossFastTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val fast get() = ModelCatalog.byId(ModelCatalog.MOSS_FAST)!!
    private val four get() = ModelCatalog.byId("moss_image_4step")!!
    private val sft get() = ModelCatalog.byId("moss_image")!!
    private val elite = DeviceProbe.Caps(79, 8, true, "SM8750", ramBytes = 11L shl 30)
    private val others = listOf("SM8650", "SM8850", "SM8550", "SM8635", "SM8735").map {
        DeviceProbe.Caps(DeviceProbe.SOC_TO_ARCH.getValue(it), 8, true, it, ramBytes = 11L shl 30)
    }

    @Before
    fun clean() {
        ModelCatalog.root(ctx).deleteRecursively()
        DeviceProbe.measuredForTest(elite)
    }

    /** ⚠ The only @After: two have no order, and the 8 Elite stayed set for the next class (UseMusicTest, 2026-12-25). */
    @After
    fun back() {
        ModelCatalog.root(ctx).deleteRecursively()
        DeviceProbe.measuredForTest(null)
    }

    /** A file of the right length that takes no disk. */
    private fun sparse(dir: File, name: String, bytes: Long) {
        dir.mkdirs()
        val f = File(dir, name).apply { delete() }
        java.nio.file.Files.newByteChannel(
            f.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE,
            java.nio.file.StandardOpenOption.SPARSE,
        ).use { it.position(bytes - 1).write(java.nio.ByteBuffer.wrap(byteArrayOf(0))) }
    }

    /** [spec] as Download leaves it: every file no installed model lends. */
    private fun install(spec: ModelSpec) {
        for (f in spec.toFetch(ctx)) sparse(spec.ownDir(ctx), f.name, f.bytes)
        assertTrue("${spec.id} is installed", spec.installed(ctx))
    }

    @Test
    fun itRunsWithoutARunTimeLora() {
        assertNull(fast.ownLora)
        assertEquals(four.steps, fast.steps)
        assertTrue("a file of the 4-step's size must be checked by its bytes", fast.files.first { it.name == "dit.gguf" }.sha256?.length == 64)
        assertEquals("the trap this entry exists for", ModelCatalog.MOSS_SFT_OLD_DIT.bytes, fast.files.first().bytes)
        assertEquals("NPU INT8", com.abrah.nightmare.ui.routeOf(fast, elite, RunOn.AUTO))
    }

    @Test
    fun onlyTheMeasuredChipIsOfferedIt() {
        assertNotNull(fast.buildFor(elite))
        assertFalse(fast.hiddenHere(elite, here = false))
        assertEquals("8 Elite", com.abrah.nightmare.ui.modelChipLabel(fast, elite))
        assertFalse("the 4-step model is what a new download gets", four.hiddenHere(elite, here = false))
        for (c in others + elite.copy(soc = "SM9999", arch = 81)) {
            assertNull(c.soc, fast.buildFor(c))
            assertTrue(c.soc, fast.hiddenHere(c, here = false))
            assertFalse(c.soc, four.hiddenHere(c, here = false))
        }
        assertSame("never by itself, on its own chip too", four, ModelCatalog.toDownload(fast))
        assertSame(four, ModelCatalog.toDownload(four))
        assertSame("another picture, another wait", sft, ModelCatalog.toDownload(sft))
        assertTrue(Recommended.picks(elite).none { it.spec.id == fast.id })
    }

    @Test
    fun anInstalled4StepModelStaysAsItIs() {
        install(four)
        assertTrue(four.installed(ctx))
        assertEquals(ModelCatalog.MOSS_LORA, four.ownLoraFile(four.ownDir(ctx))?.name)
        assertFalse("its weights are not taken for the merged ones", fast.installed(ctx))
        assertFalse(fast.borrows(fast.ownDir(ctx), fast.files.first()))
        assertNull(ModelCatalog.hereInstead(ctx, four.id))
        assertEquals("the changed file alone is downloaded", listOf("dit.gguf"), fast.toFetch(ctx).map { it.name })
    }

    /** ⚠ SFT lends the 4-step model its weights; the merged file is never SFT's. */
    @Test
    fun besideSftItStillFetchesItsOwnWeights() {
        install(sft)
        assertEquals(listOf("dit.gguf"), fast.toFetch(ctx).map { it.name })
        assertEquals(fast.ownDir(ctx), fast.launchDir(fast.ownDir(ctx)))
    }

    @Test
    fun afterTheChangeTheOldOneCanGo() {
        install(four); install(fast)
        assertNull("both here: each flow keeps its own", ModelCatalog.hereInstead(ctx, four.id))
        ModelInstaller.delete(ctx, four)
        assertTrue("encoder, VAE and tokenizer went to it", fast.installed(ctx))
        assertEquals(fast.id, ModelCatalog.hereInstead(ctx, four.id))
        assertNull(ModelCatalog.hereInstead(ctx, fast.id))
        assertNull(ModelCatalog.hereInstead(ctx, "z_image_turbo"))
    }

    /** ⭐ A flow made with the merged file, opened where only the 4-step model is. */
    @Test
    fun aFlowFromAnotherPhoneRunsOnTheOneThatIsHere() {
        DeviceProbe.measuredForTest(others.first())
        install(four)
        assertEquals(four.id, ModelCatalog.hereInstead(ctx, fast.id))
    }
}
