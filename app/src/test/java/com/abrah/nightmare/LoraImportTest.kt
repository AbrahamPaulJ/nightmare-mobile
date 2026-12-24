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


    // ---- the move (the owner's answer to Q-029, 2026-12-24) ----------------------------------------------------

    private val drive = "com.google.android.apps.docs.storage"
    private val shared = "$root/Download/Nightmare"
    private val appRoot = "$root/Android/data/com.abrah.nightmare/files"
    private val del = LoraImport.FLAG_SUPPORTS_DELETE

    /** Models in Download/Nightmare with All files access: the rename may run. */
    private val withAccess = LoraImport.Where(loras, root, listOf(appRoot, shared), hasAccess = true, sharedPlace = true)

    /** The same place after All files access is revoked (the place pref stays Download). */
    private val noAccess = withAccess.copy(hasAccess = false)

    /** Models in the app's own storage. */
    private val appPlace = LoraImport.Where("$appRoot/models/_loras", root, listOf(appRoot, shared), hasAccess = true, sharedPlace = false)

    /**
     * What importLora ends with, built from the two pure decisions the way it calls them: a rename that runs
     * ([renameWorks]) is a move; otherwise a whole copy, then the provider's delete when allowed (and it works).
     */
    private fun outcome(
        authority: String?,
        docId: String?,
        where: LoraImport.Where,
        flags: Int = del,
        bytes: Long = 1_000L,
        copied: Long = bytes,
        twin: Boolean = false,
        renameWorks: Boolean = true,
        destBytes: Long? = null,
        content: LoraImport.Content = LoraImport.Content.SAME,
    ): LoraImport.Outcome {
        val real = LoraImport.realPathOf(authority, docId, root)
        val way = LoraImport.plan(real, where, LoraImport.sameFileAtDest(authority, real, bytes, destBytes) { content })
        if (way == LoraImport.Way.ALREADY_THERE) return LoraImport.Outcome.ALREADY_THERE
        if (way == LoraImport.Way.RENAME && renameWorks) return LoraImport.Outcome.MOVED
        val blocked = twin || LoraImport.mayBeAtDest(authority, real, bytes, destBytes) { content }
        return if (LoraImport.shouldDeleteSource(authority, flags, bytes, copied, real, where, blocked)) LoraImport.Outcome.COPIED_DELETED
        else LoraImport.Outcome.COPIED_KEPT
    }

    @Test
    fun aLocalPickWithAccessOnTheSameVolumeIsRenamedIn() {
        assertEquals(LoraImport.Outcome.MOVED, outcome(ext, "primary:Download/a.safetensors", withAccess))
        assertEquals(LoraImport.Outcome.MOVED, outcome(dl, "raw:$root/Download/a.safetensors", withAccess))
        // A rename that fails falls through to the copy, and the provider deletes the original.
        assertEquals(LoraImport.Outcome.COPIED_DELETED, outcome(ext, "primary:Download/a.safetensors", withAccess, renameWorks = false))
    }

    @Test
    fun withoutAccessALocalPickIsCopiedThenDeletedByItsProvider() {
        assertEquals(LoraImport.Way.COPY, LoraImport.plan("$root/Download/a.safetensors", noAccess))
        assertEquals(LoraImport.Outcome.COPIED_DELETED, outcome(ext, "primary:Download/a.safetensors", noAccess))
    }

    @Test
    fun aModelsOwnPartIsNeverMovedOrDeleted() {
        // A model's vae, a DiT's weights, an embedding, a file in a subfolder of _loras, the other place's tree.
        val parts = listOf(
            "primary:Download/Nightmare/models/flux2_klein_4b/vae.safetensors",
            "primary:Download/Nightmare/models/anima/dit.safetensors",
            "primary:Download/Nightmare/embeddings/neg.safetensors",
            "primary:Download/Nightmare/models/_loras/old/a.safetensors",
            "primary:Android/data/com.abrah.nightmare/files/models/z_image_turbo/vae.safetensors",
        )
        for (id in parts) {
            assertEquals(id, LoraImport.Way.COPY, LoraImport.plan(LoraImport.realPathOf(ext, id, root), withAccess))
            for (where in listOf(withAccess, noAccess, appPlace)) {
                assertEquals(id, LoraImport.Outcome.COPIED_KEPT, outcome(ext, id, where))
            }
        }
        // Spelled in another case it is still the models tree.
        assertEquals(LoraImport.Outcome.COPIED_KEPT, outcome(ext, "primary:download/NIGHTMARE/models/x/vae.safetensors", withAccess))
    }

    @Test
    fun anAppPrivatePlaceIsCopiedThenDeletedByTheProviderNeverRenamed() {
        assertEquals(LoraImport.Way.COPY, LoraImport.plan("$root/Download/a.safetensors", appPlace))
        assertEquals(LoraImport.Outcome.COPIED_DELETED, outcome(ext, "primary:Download/a.safetensors", appPlace))
        // A pick already in the app's own _loras is the only copy.
        assertEquals(LoraImport.Outcome.ALREADY_THERE, outcome(ext, "primary:Android/data/com.abrah.nightmare/files/models/_loras/a.safetensors", appPlace))
    }

    @Test
    fun aCloudOrUnknownProviderKeepsItsFile() {
        assertEquals(LoraImport.Outcome.COPIED_KEPT, outcome(drive, "doc=encoded%3D", withAccess))
        assertEquals(LoraImport.Outcome.COPIED_KEPT, outcome("picked", "1", withAccess))
        assertEquals(LoraImport.Outcome.COPIED_KEPT, outcome(null, null, withAccess))
        // The media documents provider is not on the list either.
        assertEquals(LoraImport.Outcome.COPIED_KEPT, outcome("com.android.providers.media.documents", "document:12", withAccess))
    }

    @Test
    fun aSizeThatDoesNotMatchExactlyKeepsTheOriginal() {
        assertEquals(LoraImport.Outcome.COPIED_KEPT, outcome(ext, "primary:Download/a.safetensors", noAccess, bytes = 1_000L, copied = 999L))
        assertEquals(LoraImport.Outcome.COPIED_KEPT, outcome(ext, "primary:Download/a.safetensors", noAccess, bytes = 1_000L, copied = 1_001L))
        // Unknown (-1) and 0 are not a size.
        assertEquals(LoraImport.Outcome.COPIED_KEPT, outcome(ext, "primary:Download/a.safetensors", noAccess, bytes = -1L, copied = -1L))
        assertEquals(LoraImport.Outcome.COPIED_KEPT, outcome(ext, "primary:Download/a.safetensors", noAccess, bytes = 0L, copied = 0L))
    }

    @Test
    fun noDeleteFlagKeepsTheOriginal() {
        assertEquals(LoraImport.Outcome.COPIED_KEPT, outcome(ext, "primary:Download/a.safetensors", noAccess, flags = 0))
        // FLAG_SUPPORTS_WRITE (0x2) alone is not a delete.
        assertEquals(LoraImport.Outcome.COPIED_KEPT, outcome(ext, "primary:Download/a.safetensors", noAccess, flags = 0x2))
        assertEquals(LoraImport.Outcome.COPIED_DELETED, outcome(ext, "primary:Download/a.safetensors", noAccess, flags = 0x2 or del))
    }

    @Test
    fun theFlagIsTheProvidersOwnValue() {
        assertEquals(0x4, LoraImport.FLAG_SUPPORTS_DELETE)
        assertEquals(setOf(ext, dl), LoraImport.LOCAL_PROVIDERS)
    }

    @Test
    fun aSameFilePickIsNeverDeleted() {
        assertEquals(LoraImport.Outcome.ALREADY_THERE, outcome(ext, "primary:Download/Nightmare/models/_loras/a.safetensors", withAccess))
        assertEquals(LoraImport.Outcome.ALREADY_THERE, outcome(ext, "primary:Download/Nightmare/models/_loras/a.safetensors", noAccess))
        // Asked directly, the delete says no for it too.
        assertFalse(LoraImport.shouldDeleteSource(ext, del, 1_000L, 1_000L, "$loras/a.safetensors", noAccess, twinInModels = false))
    }

    @Test
    fun aNameWithACommaLandsWithoutIt() {
        assertEquals("a_b.safetensors", LoraImport.destName("a,b.safetensors", 7L))
        assertEquals("x_y.safetensors", LoraImport.destName("../../x,y.safetensors", 7L))
        assertEquals("lora_7.safetensors", LoraImport.destName("", 7L))
        // The comma does not change the way: still a rename, under the safe name.
        assertEquals(LoraImport.Outcome.MOVED, outcome(ext, "primary:Download/a,b.safetensors", withAccess))
    }

    @Test
    fun cardAndMediaIdsAreCopiedThenDeletedByTheProviderUnlessATwinIsInTheModels() {
        for ((authority, id) in listOf(ext to "1A2B-3C4D:Download/a.safetensors", dl to "msf:1234", dl to "1234")) {
            assertEquals(id, LoraImport.Way.COPY, LoraImport.plan(LoraImport.realPathOf(authority, id, root), withAccess))
            assertEquals(id, LoraImport.Outcome.COPIED_DELETED, outcome(authority, id, withAccess))
            // A file of that name and size under the models (a model's part, or the very LoRA in _loras): kept.
            assertEquals(id, LoraImport.Outcome.COPIED_KEPT, outcome(authority, id, withAccess, twin = true))
        }
    }

    @Test
    fun anIdWithNoPathIsTheFileInTheLoraFolderWhenItsNameThereHasItsExactSize() {
        // The reader's faults 2 and 3: a Downloads search or root gives `msf:` for a LoRA already in _loras, and a
        // folder listing without All files access may not show it. A stat of its landing name decides instead.
        for ((authority, id) in listOf(ext to "1A2B-3C4D:Download/a.safetensors", dl to "msf:1234", dl to "1234")) {
            for (where in listOf(withAccess, noAccess, appPlace)) {
                assertEquals(id, LoraImport.Outcome.ALREADY_THERE, outcome(authority, id, where, destBytes = 1_000L))
            }
            // Another size under that name is another LoRA: copied beside it under the next free name
            // (theLandingNameOfADifferentFileIsTheNextFreeOne), the original deleted as before.
            assertEquals(id, LoraImport.Outcome.COPIED_DELETED, outcome(authority, id, noAccess, destBytes = 999L))
            // No file of that name: the copy, as before.
            assertEquals(id, LoraImport.Outcome.COPIED_DELETED, outcome(authority, id, noAccess, destBytes = null))
        }
    }

    @Test
    fun theStatCheckIsOnlyForAnIdWithNoPathFromALocalProvider() {
        // A cloud pick cannot be a file in _loras: one of the same name and size lands beside it, under `_2`.
        assertFalse(LoraImport.sameAtDest(drive, null, 1_000L, 1_000L))
        assertFalse(LoraImport.sameAtDest(null, null, 1_000L, 1_000L))
        assertEquals(LoraImport.Outcome.COPIED_KEPT, outcome(drive, "doc=encoded%3D", withAccess, destBytes = 1_000L))
        // An unknown or empty size is never a match.
        assertFalse(LoraImport.sameAtDest(dl, null, -1L, -1L))
        assertFalse(LoraImport.sameAtDest(dl, null, 0L, 0L))
        assertTrue(LoraImport.sameAtDest(dl, null, 1_000L, 1_000L))
        // A pick with a path is decided by the path: a file elsewhere is still moved, whatever _loras holds.
        assertFalse(LoraImport.sameAtDest(ext, "$root/Download/a.safetensors", 1_000L, 1_000L))
        assertEquals(LoraImport.Way.RENAME, LoraImport.plan("$root/Download/a.safetensors", withAccess, sameAtDest = true))
        assertEquals(LoraImport.Outcome.MOVED, outcome(ext, "primary:Download/a.safetensors", withAccess, destBytes = 1_000L))
        assertEquals(LoraImport.Way.COPY, LoraImport.plan(null, withAccess, sameAtDest = false))
        assertEquals(LoraImport.Way.ALREADY_THERE, LoraImport.plan(null, withAccess, sameAtDest = true))
    }

    @Test
    fun aRawPathOnAnotherVolumeIsCopiedNotRenamed() {
        assertEquals(LoraImport.Way.COPY, LoraImport.plan("/storage/1A2B-3C4D/a.safetensors", withAccess))
        assertEquals(LoraImport.Outcome.COPIED_DELETED, outcome(dl, "raw:/storage/1A2B-3C4D/a.safetensors", withAccess))
    }

    @Test
    fun insideIsAnyDepthAndCaseBlind() {
        assertTrue(LoraImport.isUnder("$shared/models/x/vae.safetensors", shared))
        assertTrue(LoraImport.isUnder("$shared/a.safetensors", "$shared/"))
        assertTrue(LoraImport.isUnder("$root/download/nightmare/a.safetensors", shared))
        assertFalse(LoraImport.isUnder(shared, shared))
        assertFalse(LoraImport.isUnder("${shared}2/a.safetensors", shared))
        assertFalse(LoraImport.isUnder("$root/Download/a.safetensors", shared))
        // A path that does not normalize counts as inside: it only ever stops a move.
        assertTrue(LoraImport.isUnder("relative/a.safetensors", shared))
    }

    @get:org.junit.Rule
    val tmp = org.junit.rules.TemporaryFolder()

    @Test
    fun aTwinIsTheSameNameAndSizeAnywhereUnderTheRoots() {
        val models = tmp.newFolder("models")
        java.io.File(models, "flux/vae.safetensors").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(10)) }
        val roots = listOf(models, java.io.File(tmp.root, "absent"))
        assertTrue(LoraImport.twinIn(roots, "vae.safetensors", 10L))
        assertTrue(LoraImport.twinIn(roots, "VAE.safetensors", 10L))
        assertFalse(LoraImport.twinIn(roots, "vae.safetensors", 11L))
        assertFalse(LoraImport.twinIn(roots, "other.safetensors", 10L))
        // An unknown size is never a twin, so no walk decides anything then (and nothing is deleted: no size).
        assertFalse(LoraImport.twinIn(roots, "vae.safetensors", -1L))
    }

    @Test
    fun theUserIsToldOneLineOfWhatHappened() {
        assertEquals("LoRA a.safetensors is already in the LoRA folder", LoraImport.said("a.safetensors", LoraImport.Outcome.ALREADY_THERE, null))
        assertEquals(
            "imported LoRA a.safetensors (moved, the original is no longer in Download)",
            LoraImport.said("a.safetensors", LoraImport.Outcome.MOVED, "Download"),
        )
        assertEquals(
            "imported LoRA a.safetensors (moved, the original was removed)",
            LoraImport.said("a.safetensors", LoraImport.Outcome.COPIED_DELETED, null),
        )
        assertEquals("imported LoRA a.safetensors (the original was kept)", LoraImport.said("a.safetensors", LoraImport.Outcome.COPIED_KEPT, null))
        // A pick that took the next free name is told that name; nothing was replaced, so nothing says so.
        assertEquals(
            "imported LoRA a_2.safetensors (the original was kept)",
            LoraImport.said("a_2.safetensors", LoraImport.Outcome.COPIED_KEPT, "Download"),
        )
        // The reader's fault 1: a file in _loras the app cannot open once All files access is revoked.
        assertEquals(
            "LoRA a.safetensors is in the LoRA folder, but the app needs All files access to read it",
            LoraImport.said("a.safetensors", LoraImport.Outcome.ALREADY_THERE, null, readable = false),
        )
        // Readable is the default, and it only changes the ALREADY_THERE line.
        assertEquals(
            LoraImport.said("a.safetensors", LoraImport.Outcome.MOVED, "Download"),
            LoraImport.said("a.safetensors", LoraImport.Outcome.MOVED, "Download", readable = false),
        )
        for (o in LoraImport.Outcome.entries) for (ok in listOf(false, true)) {
            val line = LoraImport.said("a.safetensors", o, "Download", ok)
            assertFalse(line, line.contains('\n') || line.contains('\u2014') || line.contains("replacing"))
        }
    }

    // ---- a taken name (the owner's answer to the review, 2026-12-24: keep both, add _2) -------------------------

    @Test
    fun aFreeNameIsKept() {
        assertEquals("a.safetensors", LoraImport.freeName("a.safetensors") { false })
    }

    @Test
    fun aNameTakenOnceGetsTwo() {
        assertEquals("a_2.safetensors", LoraImport.freeName("a.safetensors") { it == "a.safetensors" })
    }

    @Test
    fun aNameTakenTwiceGetsThree() {
        val taken = setOf("a.safetensors", "a_2.safetensors")
        assertEquals("a_3.safetensors", LoraImport.freeName("a.safetensors") { it in taken })
        // A gap is filled: only the names asked about count.
        assertEquals("a_2.safetensors", LoraImport.freeName("a.safetensors") { it in setOf("a.safetensors", "a_3.safetensors") })
    }

    @Test
    fun aCommaInTheNameStaysOutOfTheFreeName() {
        val safe = LoraImport.destName("my,lora.safetensors", 7L)
        val free = LoraImport.freeName(safe) { it == "my_lora.safetensors" }
        assertEquals("my_lora_2.safetensors", free)
        assertFalse(free.contains(','))
    }

    @Test
    fun theExtensionIsKeptAsItWasSpelled() {
        assertEquals("A_2.SAFETENSORS", LoraImport.freeName("A.SAFETENSORS") { it == "A.SAFETENSORS" })
        // Only the last dot is the extension; a name with none gets the number at its end.
        assertEquals("v1.5.detail_2.safetensors", LoraImport.freeName("v1.5.detail.safetensors") { it == "v1.5.detail.safetensors" })
        assertEquals("a_2", LoraImport.freeName("a") { it == "a" })
    }

    @Test
    fun theLandingNameOfADifferentFileIsTheNextFreeOne() {
        // On disk, the way importLora asks it: a.safetensors (another LoRA, 999 bytes) is in _loras.
        val dir = tmp.newFolder("_loras")
        java.io.File(dir, "a.safetensors").writeBytes(ByteArray(999))
        fun landing(display: String) = LoraImport.freeName(LoraImport.destName(display, 7L)) { java.io.File(dir, it).exists() }
        // Every way in that is not the same file lands beside it, and the decision rows are as before.
        for ((authority, id, where, expected) in listOf(
            Quad(ext, "primary:Download/a.safetensors", withAccess, LoraImport.Outcome.MOVED),
            Quad(ext, "primary:Download/a.safetensors", noAccess, LoraImport.Outcome.COPIED_DELETED),
            Quad(dl, "msf:1234", noAccess, LoraImport.Outcome.COPIED_DELETED),
            Quad(drive, "doc=encoded%3D", withAccess, LoraImport.Outcome.COPIED_KEPT),
        )) {
            assertEquals(id, expected, outcome(authority, id, where, destBytes = 999L))
            assertEquals(id, "a_2.safetensors", landing("a.safetensors"))
        }
        // A cloud pick of the very same size is not the same file either: beside it, not over it.
        assertEquals(LoraImport.Outcome.COPIED_KEPT, outcome(drive, "doc=encoded%3D", withAccess, destBytes = 1_000L))
        // A second import of another a.safetensors goes on to _3; the first one is never touched.
        java.io.File(dir, "a_2.safetensors").writeBytes(ByteArray(5))
        assertEquals("a_3.safetensors", landing("a.safetensors"))
        assertEquals(999L, java.io.File(dir, "a.safetensors").length())
        // The same file (an id with no path whose landing name has its size) still lands nowhere new.
        assertEquals(LoraImport.Outcome.ALREADY_THERE, outcome(dl, "msf:1234", noAccess, bytes = 999L, destBytes = 999L))
    }

    private data class Quad(val authority: String, val id: String, val where: LoraImport.Where, val expected: LoraImport.Outcome)

    @Test
    fun anEmbeddingAlreadyThereIsNotCopiedAgain() {
        val emb = "$root/Download/Nightmare/embeddings"
        val same = LoraImport.Content.SAME
        // Its real path is in the folder, in any spelling of the folder.
        assertTrue(LoraImport.isAlreadyIn(emb, ext, "$emb/neg.safetensors", 10L, 10L) { same })
        assertTrue(LoraImport.isAlreadyIn(emb, ext, "$root/download/nightmare/EMBEDDINGS/neg.safetensors", 10L, null) { same })
        // An id with no path from a local provider, and its name there at exactly its size.
        assertTrue(LoraImport.isAlreadyIn(emb, dl, null, 10L, 10L) { same })
        // Anything else is another file: the import copies it, under the next free name when the name is taken.
        assertFalse(LoraImport.isAlreadyIn(emb, dl, null, 10L, 11L) { same })
        assertFalse(LoraImport.isAlreadyIn(emb, dl, null, 10L, null) { same })
        assertFalse(LoraImport.isAlreadyIn(emb, drive, null, 10L, 10L) { same })
        assertFalse(LoraImport.isAlreadyIn(emb, ext, "$root/Download/neg.safetensors", 10L, 10L) { same })
        assertFalse(LoraImport.isAlreadyIn(emb, ext, "$emb/old/neg.safetensors", 10L, 10L) { same })
    }

    // ---- same name and size, another LoRA (two rank-16 pytorch_lora_weights.safetensors, 2026-12-24) ----------

    /** A file of [size] bytes, all [fill], with [tail] written over its last bytes. */
    private fun file(dir: java.io.File, name: String, size: Int, fill: Byte = 1, tail: ByteArray = ByteArray(0)): java.io.File =
        java.io.File(dir, name).apply {
            parentFile!!.mkdirs()
            val b = ByteArray(size) { fill }
            tail.copyInto(b, size - tail.size)
            writeBytes(b)
        }

    /** The pick's mark the way importLora reads it: through an open channel, not by its path. */
    private fun channelMark(f: java.io.File): String =
        java.io.RandomAccessFile(f, "r").use { LoraLibrary.markOf(it.channel) }

    @Test
    fun theMarkThroughAChannelIsTheStoredOne() {
        val dir = tmp.newFolder("mark")
        val small = file(dir, "small.safetensors", 1_000, tail = byteArrayOf(9))
        val big = file(dir, "big.safetensors", (3 shl 20) + 5, tail = byteArrayOf(7, 7))
        for (f in listOf(small, big)) assertEquals(f.name, LoraLibrary.markOf(f), channelMark(f))
        // The stored format, unchanged: the length, then SHA-256 of the first and the last min(length, 1 MiB) bytes.
        val bytes = small.readBytes()
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.update(bytes); md.update(bytes)
        assertEquals("1000:" + md.digest().joinToString("") { "%02x".format(it) }, LoraLibrary.markOf(small))
        assertNull(LoraLibrary.markOf(java.io.File(dir, "absent.safetensors")))
    }

    @Test
    fun twoFilesOfOneNameAndSizeAreToldApartByTheirContent() {
        val dir = tmp.newFolder("content")
        val installed = file(dir, "_loras/pytorch_lora_weights.safetensors", 4_000, fill = 1)
        val other = file(dir, "Download/pytorch_lora_weights.safetensors", 4_000, fill = 2)
        val copy = file(dir, "Download/copy/pytorch_lora_weights.safetensors", 4_000, fill = 1)
        assertEquals(installed.length(), other.length())
        assertEquals(LoraImport.Content.DIFFERENT, LoraImport.contentOf(installed, channelMark(other)))
        assertEquals(LoraImport.Content.SAME, LoraImport.contentOf(installed, channelMark(copy)))
        // Either side unreadable is unknown, never a guess.
        assertEquals(LoraImport.Content.UNKNOWN, LoraImport.contentOf(installed, null))
        assertEquals(LoraImport.Content.UNKNOWN, LoraImport.contentOf(java.io.File(dir, "_loras/gone.safetensors"), channelMark(copy)))
        // A pick read through a descriptor that lied about its length (a pipe says 0 and reads nothing) is unknown,
        // never "different": different would let the delete of the original go on.
        val pipe = java.io.File(dir, "pipe.safetensors").apply { writeBytes(ByteArray(0)) }
        assertEquals(LoraImport.Content.UNKNOWN, LoraImport.contentOf(installed, channelMark(pipe)))
        assertTrue(LoraImport.twinIn(listOf(dir), installed.name, installed.length()) { LoraImport.contentOf(it, channelMark(pipe)) })
        // A difference only in the last bytes (past the header) is still another file.
        val tailOnly = file(dir, "Download/t/pytorch_lora_weights.safetensors", 4_000, fill = 1, tail = byteArrayOf(5))
        assertEquals(LoraImport.Content.DIFFERENT, LoraImport.contentOf(installed, channelMark(tailOnly)))
    }

    @Test
    fun anIdWithNoPathOfTheSameNameAndSizeIsImportedWhenItsContentDiffers() {
        for ((authority, id) in listOf(ext to "1A2B-3C4D:Download/a.safetensors", dl to "msf:1234", dl to "1234")) {
            for (where in listOf(withAccess, noAccess, appPlace)) {
                // The same content: the very file, nothing copied, nothing deleted (as before).
                assertEquals(id, LoraImport.Outcome.ALREADY_THERE, outcome(authority, id, where, destBytes = 1_000L))
                // Another LoRA of that name and size: copied beside it (as x_2), the original deleted as any other.
                assertEquals(id, LoraImport.Outcome.COPIED_DELETED, outcome(authority, id, where, destBytes = 1_000L, content = LoraImport.Content.DIFFERENT))
                // Unreadable: imported (beside it), but the original is KEPT, as it may be the file in _loras.
                assertEquals(id, LoraImport.Outcome.COPIED_KEPT, outcome(authority, id, where, destBytes = 1_000L, content = LoraImport.Content.UNKNOWN))
            }
        }
        // The two halves on their own: unknown is "different" for the import and "maybe the same" for the delete.
        for (c in LoraImport.Content.entries) {
            assertEquals(c.name, c == LoraImport.Content.SAME, LoraImport.sameFileAtDest(dl, null, 1_000L, 1_000L) { c })
            assertEquals(c.name, c != LoraImport.Content.DIFFERENT, LoraImport.mayBeAtDest(dl, null, 1_000L, 1_000L) { c })
        }
        // The content is not read at all unless name and size match first.
        var asked = 0
        val read = { asked++; LoraImport.Content.SAME }
        assertFalse(LoraImport.sameFileAtDest(dl, null, 1_000L, 999L, read))
        assertFalse(LoraImport.mayBeAtDest(dl, null, 1_000L, null, read))
        assertFalse(LoraImport.sameFileAtDest(drive, null, 1_000L, 1_000L, read))
        assertEquals(0, asked)
    }

    @Test
    fun aTwinByNameAndSizeKeepsTheOriginalUnlessItsContentDiffers() {
        val models = tmp.newFolder("twins")
        java.io.File(models, "flux/vae.safetensors").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(10)) }
        for (c in LoraImport.Content.entries) {
            assertEquals(c.name, c != LoraImport.Content.DIFFERENT, LoraImport.twinIn(listOf(models), "vae.safetensors", 10L) { c })
        }
        // Two files of that name and size: the delete is allowed only when BOTH were read and differ.
        java.io.File(models, "sdxl/vae.safetensors").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(10)) }
        assertTrue(LoraImport.twinIn(listOf(models), "vae.safetensors", 10L) {
            if (it.parentFile!!.name == "flux") LoraImport.Content.DIFFERENT else LoraImport.Content.UNKNOWN
        })
        assertFalse(LoraImport.twinIn(listOf(models), "vae.safetensors", 10L) { LoraImport.Content.DIFFERENT })
    }

    @Test
    fun onDiskAnotherLoraOfTheSameNameAndSizeLandsAsTwoAndTheSameOneLandsNowhere() {
        // The way importLora asks it, on files: _loras holds one rank-16 LoRA, Download another of the same size.
        val models = tmp.newFolder("disk")
        val lorasDir = java.io.File(models, "_loras")
        val installed = file(lorasDir, "pytorch_lora_weights.safetensors", 8_000, fill = 3)
        val pick = file(models.parentFile!!, "pick/pytorch_lora_weights.safetensors", 8_000, fill = 4)
        fun decide(p: java.io.File): Pair<Boolean, Boolean> {
            val dest = java.io.File(lorasDir, LoraImport.destName(p.name, 7L))
            val destBytes = dest.takeIf { it.isFile }?.length()
            val mark by lazy { channelMark(p) }
            val atDest by lazy { LoraImport.contentOf(dest, mark) }
            val already = LoraImport.sameFileAtDest(dl, null, p.length(), destBytes) { atDest }
            val keep = LoraImport.mayBeAtDest(dl, null, p.length(), destBytes) { atDest } ||
                LoraImport.twinIn(listOf(models), p.name, p.length()) { LoraImport.contentOf(it, mark) }
            return already to keep
        }
        assertEquals(false to false, decide(pick))
        assertEquals("pytorch_lora_weights_2.safetensors", LoraImport.freeName(installed.name) { java.io.File(lorasDir, it).exists() })
        // The very file in _loras, reached through an id with no path: already there, and never deleted.
        assertEquals(true to true, decide(installed))
        assertEquals(8_000L, installed.length())
    }

    @Test
    fun anEmbeddingOfTheSameNameAndSizeIsCopiedUnlessItsContentIsTheSame() {
        val emb = "$root/Download/Nightmare/embeddings"
        assertTrue(LoraImport.isAlreadyIn(emb, dl, null, 10L, 10L) { LoraImport.Content.SAME })
        assertFalse(LoraImport.isAlreadyIn(emb, dl, null, 10L, 10L) { LoraImport.Content.DIFFERENT })
        assertFalse(LoraImport.isAlreadyIn(emb, dl, null, 10L, 10L) { LoraImport.Content.UNKNOWN })
        // A real path in the folder needs no read.
        assertTrue(LoraImport.isAlreadyIn(emb, ext, "$emb/neg.safetensors", 10L, 10L) { error("not asked") })
    }
}
