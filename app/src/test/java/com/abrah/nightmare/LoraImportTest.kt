package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ TG-029: what a LoRA import may do with the picked document. Pure, so no phone and no Robolectric. */
class LoraImportTest {

    private val root = "/storage/emulated/0"
    private val ext = LoraImport.EXTERNAL_STORAGE
    private val dl = LoraImport.DOWNLOADS
    private val loras = "/storage/emulated/0/Download/Nightmare/models/_loras"

    @Test
    fun aFilesAppIdGivesItsPathOnThePrimaryVolume() {
        assertEquals("$root/Download/a.safetensors", LoraImport.realPathOf(ext, "primary:Download/a.safetensors", root))
        // A trailing slash on the root and a leading one on the id make no double slash.
        assertEquals("$root/Download/a.safetensors", LoraImport.realPathOf(ext, "primary:/Download/a.safetensors", "$root/"))
    }

    @Test
    fun aDownloadsRawIdGivesItsPath() {
        assertEquals("$root/Download/a.safetensors", LoraImport.realPathOf(dl, "raw:$root/Download/a.safetensors", root))
    }

    @Test
    fun idsThatNameNoPathGiveNull() {
        // Media and numeric ids of the Downloads provider, a card volume, the volume root itself.
        assertNull(LoraImport.realPathOf(dl, "msf:1234", root))
        assertNull(LoraImport.realPathOf(dl, "1234", root))
        assertNull(LoraImport.realPathOf(dl, "raw:relative/a.safetensors", root))
        assertNull(LoraImport.realPathOf(ext, "1A2B-3C4D:Download/a.safetensors", root))
        assertNull(LoraImport.realPathOf(ext, "primary:", root))
        // A cloud provider, and a picker that gave no authority or no id.
        assertNull(LoraImport.realPathOf("com.google.android.apps.docs.storage", "doc=encoded%3D", root))
        assertNull(LoraImport.realPathOf(null, "primary:Download/a.safetensors", root))
        assertNull(LoraImport.realPathOf(ext, null, root))
    }

    @Test
    fun anIdThatClimbsOutIsRefused() {
        assertNull(LoraImport.realPathOf(ext, "primary:Download/../../../data/x.safetensors", root))
        assertNull(LoraImport.realPathOf(dl, "raw:$root/Download/../../x.safetensors", root))
    }

    @Test
    fun aFileOfTheLoraFolderIsTheSameFolderWhateverTheSpelling() {
        assertTrue(LoraImport.isInDir("$loras/a.safetensors", loras))
        assertTrue(LoraImport.isInDir("$loras/a.safetensors", "$loras/"))
        assertTrue(LoraImport.isInDir("$root//Download/./Nightmare/models/_loras/a.safetensors", loras))
        // Shared storage is case-insensitive: one folder, so the copy is skipped and nothing is deleted.
        assertTrue(LoraImport.isInDir("$root/download/nightmare/models/_LORAS/a.safetensors", loras))
    }

    @Test
    fun aFileElsewhereIsNotInTheLoraFolder() {
        assertFalse(LoraImport.isInDir("$root/Download/a.safetensors", loras))
        // A subfolder of _loras is not listed by the library, so it is not "already there".
        assertFalse(LoraImport.isInDir("$loras/old/a.safetensors", loras))
        // A sibling whose name only starts like it.
        assertFalse(LoraImport.isInDir("${loras}_old/a.safetensors", loras))
        // The folder itself, and paths that are not absolute or climb out.
        assertFalse(LoraImport.isInDir(loras, loras))
        assertFalse(LoraImport.isInDir("a.safetensors", loras))
        assertFalse(LoraImport.isInDir("$loras/../_loras/a.safetensors", loras))
    }

    @Test
    fun aFilesAppPickOfALoraAlreadyThereIsFound() {
        // The case the guard exists for: models in Download/Nightmare, All files access revoked or not.
        val real = LoraImport.realPathOf(ext, "primary:Download/Nightmare/models/_loras/a.safetensors", root)
        assertTrue(LoraImport.isInDir(real!!, loras))
    }

    @Test
    fun nothingIsDeletedUntilTheOwnerDecides() {
        // Q-029: even a local, deletable, whole copy keeps its original today.
        val supportsDelete = 0x4 // DocumentsContract.Document.FLAG_SUPPORTS_DELETE
        assertFalse(LoraImport.shouldDeleteSource(ext, supportsDelete, 1_000L, 1_000L))
        assertFalse(LoraImport.shouldDeleteSource(dl, supportsDelete, 1_000L, 1_000L))
        assertFalse(LoraImport.shouldDeleteSource("com.google.android.apps.docs.storage", supportsDelete, 1_000L, 1_000L))
        assertFalse(LoraImport.shouldDeleteSource(ext, 0, 1_000L, 1_000L))
        assertFalse(LoraImport.shouldDeleteSource(ext, supportsDelete, 1_000L, 999L))
        assertFalse(LoraImport.shouldDeleteSource(null, supportsDelete, -1L, 1_000L))
    }
}
