package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Krea 2 Turbo where an edit holds the weights: it stays a text to image model, and it is installed when somebody installed it. */
@RunWith(RobolectricTestRunner::class)
class KreaTurboBesideAnEditTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val turbo get() = ModelCatalog.byId(ModelCatalog.KREA2_TURBO)!!
    private val edit get() = ModelCatalog.byId(ModelCatalog.KREA2_EDIT)!!
    private val identity get() = ModelCatalog.byId(ModelCatalog.KREA2_IDENTITY)!!

    @Before fun clean() {
        ModelCatalog.root(ctx).deleteRecursively()
        DeviceProbe.measuredForTest(DeviceProbe.Caps(79, 8, true, "SM8750", ramBytes = 11L shl 30))
        for (f in edit.active) sparse(edit.ownDir(ctx), f.name, f.bytes)
    }
    @After fun back() {
        ModelCatalog.root(ctx).deleteRecursively()
        DeviceProbe.measuredForTest(null)
    }

    private fun sparse(dir: File, name: String, bytes: Long) {
        dir.mkdirs()
        java.nio.file.Files.newByteChannel(
            File(dir, name).toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE, java.nio.file.StandardOpenOption.SPARSE,
        ).use { it.position(bytes - 1).write(java.nio.ByteBuffer.wrap(byteArrayOf(0))) }
    }

    /** ⚠ The backend makes an editor of any Krea 2 launch whose folder holds a vision file: image to image then lost its start picture. */
    @Test fun turboNeverSeesTheEditsVisionFile() {
        turbo.ownDir(ctx).mkdirs()
        val from = turbo.launchDir(turbo.ownDir(ctx))
        assertEquals(edit.ownDir(ctx), from)
        assertTrue("the trap", File(from, "llm_vision.gguf").isFile)
        val names = BackendProcess.lentDir(ctx, turbo, from) { target, at -> if (target.isFile) at.writeText("a link") }.list()!!.toSet()
        assertFalse("no vision file", "llm_vision.gguf" in names)
        assertTrue("$names", names.containsAll(turbo.active.map { it.name }))
    }

    /** ⭐ The other edit reads the picture with that very file. */
    @Test fun theOtherEditKeepsIt() {
        assertTrue(identity.notMineIn(edit.ownDir(ctx)).isEmpty())
    }

    /** ⚠ Counted as installed with no folder, its launch ended with "no model at", and Delete had nothing to delete. */
    @Test fun turboIsInstalledWhenSomebodyInstalledIt() {
        assertTrue("the edit is whole", edit.installed(ctx))
        assertFalse("nobody installed Turbo", turbo.installed(ctx))
        assertTrue("nothing to download", turbo.toFetch(ctx).isEmpty())
        turbo.ownDir(ctx).mkdirs() // as Download does first
        assertTrue(turbo.installed(ctx))
        ModelInstaller.delete(ctx, turbo)
        assertFalse(turbo.installed(ctx))
        assertTrue("the edit keeps its files", edit.installed(ctx))
    }

    /** ⚠ On every chip until a larger one has run on a phone. */
    @Test fun anEditStopsAt768() {
        for (id in listOf(ModelCatalog.KREA2_EDIT, ModelCatalog.KREA2_IDENTITY)) {
            assertEquals(id, 768 * 768, ModelCatalog.gen2EditMaxPixels(id))
            assertEquals("$id on an 8 Gen 2", 640 * 640, ModelCatalog.gen2EditMaxPixels(id, DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = "SM8550", ramBytes = 12_000_000_000L)))
        }
        assertEquals(null, ModelCatalog.gen2EditMaxPixels(ModelCatalog.KREA2_TURBO))
    }
}
