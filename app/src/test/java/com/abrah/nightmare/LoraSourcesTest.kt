package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ The LoRA browser's parsing and naming, against REAL responses recorded
 * 2026-10-07 (`src/test/resources/lora/`, descriptions trimmed): a CivitAI search
 * for SD 1.5 + SDXL, a Hugging Face search and one Hugging Face repo.
 * ⚠ Robolectric for the real `org.json` — the JVM's android.jar has stubs.
 */
@RunWith(RobolectricTestRunner::class)
class LoraSourcesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun res(name: String) =
        javaClass.classLoader!!.getResourceAsStream("lora/$name")!!.readBytes().decodeToString()

    private val civitai by lazy { JSONObject(res("civitai_search.json")).getJSONArray("items") }

    @Test
    fun civitaiKeepsOnlyTheTargetsVersions() {
        val sd15 = LoraSources.parseCivitaiItems(civitai, LoraSources.Target.SD15, mature = false)
        assertEquals(listOf("58390", "82098", "25995"), sd15.map { it.id })
        val sdxl = LoraSources.parseCivitaiItems(civitai, LoraSources.Target.SDXL, mature = false)
        assertEquals(listOf("122359"), sdxl.map { it.id })
        assertEquals(listOf("135867", "133241"), sdxl.single().versions.map { it.id })
    }

    @Test
    fun civitaiFileTriggerAndUrls() {
        val hit = LoraSources.parseCivitaiItems(civitai, LoraSources.Target.SD15, mature = false)
            .first { it.id == "25995" }
        val v = hit.versions.first { it.id == "32988" }
        assertEquals("blindbox_v1_mix.safetensors", v.file!!.name)
        assertEquals("https://civitai.com/api/download/models/32988", v.file!!.url)
        assertEquals(64, v.file!!.sha256!!.length)
        assertEquals(listOf("full body, chibi,"), v.trigger)
        assertEquals("https://civitai.com/models/25995", hit.pageUrl)
        assertTrue(hit.thumb!!.contains("/width=256/"))
    }

    @Test
    fun matureUsesCivitaiRed() {
        val hit = LoraSources.parseCivitaiItems(civitai, LoraSources.Target.SDXL, mature = true).single()
        assertEquals("https://civitai.red/api/download/models/135867", hit.versions.first().file!!.url)
        assertEquals("https://civitai.red/models/122359", hit.pageUrl)
    }

    /**
     * ⭐ Security review, 2026-12-24: the person's CivitAI key goes to CivitAI's own hosts and nowhere else. The rule was
     * "civitai." anywhere in the address, which a file's address can hold by a stranger's choice of names.
     */
    @Test
    fun theKeyGoesToCivitaisOwnHostsOnly() {
        for (own in listOf(
            "https://civitai.com/api/v1/models?limit=3",
            "https://civitai.red/api/download/models/135867?type=Model",
            "https://civitai.green/api/v1/models/1",
            "https://api.civitai.com/x",
            "https://civitai.com:443/api/v1/models",
            "HTTPS://CIVITAI.COM",
        )) assertTrue(own, LoraSources.isCivitai(own))
        for (other in listOf(
            // ⚠ A Hugging Face repo and file a stranger named, in a folder spelled like CivitAI's download endpoint.
            "https://huggingface.co/someone/civitai.loras/resolve/main/api/download/models/civitai.safetensors",
            "https://example.com/civitai.com/api/download/models/1",
            "https://civitai.com.example.com/api/download/models/1",
            "https://notcivitai.com/api/v1/models",
            "https://example.com/?next=https://civitai.com/",
            "https://civitai.com@example.com/api/download/models/1",
            "https://example.com\\.civitai.com/api/download/models/1",
            "https://example.com#.civitai.com/",
            // ⚠ And never in the clear.
            "http://civitai.com/api/v1/models",
            "",
        )) assertFalse(other, LoraSources.isCivitai(other))
    }

    @Test
    fun aHuggingFaceFileNamedLikeCivitaisEndpointIsAPlainFile() {
        val url = "https://huggingface.co/someone/civitai.loras/resolve/main/api/download/models/civitai.safetensors"
        val file = LoraSources.LoraFile("civitai.safetensors", 123L, null, url)
        // ⚠ Its address and size come back as given, with no request made: the old rule asked Hugging Face for it first,
        // with the key in the request.
        assertEquals(LoraSources.Resolved(Prefs.apply(url), 123L), LoraSources.resolve(file, "a-key"))
    }

    @Test
    fun huggingFaceSearchAndFiles() {
        val hits = LoraSources.parseHfItems(JSONArray(res("hf_search.json")))
        assertEquals(3, hits.size)
        assertTrue(hits.all { it.id.contains('/') && it.versions.isEmpty() })
        assertTrue(hits.mapNotNull { it.thumb }.all { it.startsWith("https://") })

        val files = LoraSources.parseHfFiles(
            "ntc-ai/SDXL-LoRA-slider.anime", JSONObject(res("hf_repo.json")), LoraSources.Target.SDXL,
        )
        val f = files.single().file!!
        assertEquals("anime.safetensors", f.name)
        assertEquals(8_789_076L, f.bytes)
        assertTrue(f.sha256!!.startsWith("996f4ac936d3"))
        assertEquals("https://huggingface.co/ntc-ai/SDXL-LoRA-slider.anime/resolve/main/anime.safetensors", f.url)
        assertEquals(listOf("anime"), files.single().trigger)
    }

    /** ⭐ Review round 2, network-clients-8: a pasted link to a gated repo is refused, as search leaves it out. */
    @Test
    fun aPastedGatedRepoIsRefusedAndAnOpenOneListsItsFiles() {
        val repo = "ntc-ai/SDXL-LoRA-slider.anime"
        for (gated in listOf<Any>("auto", "manual", true)) {
            val j = JSONObject(res("hf_repo.json")).put("gated", gated)
            val e = runCatching { LoraSources.parseHfRepo(repo, j, LoraSources.Target.SDXL) }.exceptionOrNull()
            assertTrue("$gated: $e", e is LoraSources.Failure.Gated)
        }
        for (open in listOf<Any>(false, "false")) {
            val j = JSONObject(res("hf_repo.json")).put("gated", open)
            assertEquals(1, LoraSources.parseHfRepo(repo, j, LoraSources.Target.SDXL).versions.size)
        }
        assertEquals(1, LoraSources.parseHfRepo(repo, JSONObject(res("hf_repo.json")).apply { remove("gated") }, LoraSources.Target.SDXL).versions.size)
    }

    /** What a pasted link says in [family]'s place: the family the LoRA is made for, or null when it says nothing. */
    private fun madeFor(read: () -> Any?): String? =
        (runCatching(read).exceptionOrNull()?.also { if (it !is LoraSources.Failure.OtherFamily) throw it } as? LoraSources.Failure.OtherFamily)?.family

    /** ⭐ The owner's call, 2026-12-24: a pasted CivitAI link to another family's LoRA names that family. */
    @Test
    fun aPastedCivitaiLoraOfAnotherFamilyNamesIt() {
        val model = (0 until civitai.length()).map { civitai.getJSONObject(it) }.associateBy { it.optLong("id") }
        val sdxl = model.getValue(122359)
        assertEquals("SDXL", madeFor { LoraSources.parseCivitaiLink(sdxl, LoraSources.Target.ANIMA, mature = false) })
        assertEquals("SD 1.5", madeFor { LoraSources.parseCivitaiLink(model.getValue(58390), LoraSources.Target.SDXL, mature = false) })
        assertEquals("122359", LoraSources.parseCivitaiLink(sdxl, LoraSources.Target.SDXL, mature = false)!!.id)

        fun made(type: String, vararg bases: String) = JSONObject().put("id", 1).put("type", type)
            .put("modelVersions", JSONArray(bases.map { JSONObject().put("id", 2).put("baseModel", it) }))
        val anima = LoraSources.Target.ANIMA
        assertEquals("each once, by the browser's names", "SDXL, Z-Image", madeFor {
            LoraSources.parseCivitaiLink(made("LoCon", "Pony", "Illustrious", "ZImageTurbo"), anima, mature = false)
        })
        assertEquals("one the app has no name for", "Flux.1 D", madeFor { LoraSources.parseCivitaiLink(made("LORA", "Flux.1 D"), anima, mature = false) })
        assertNull("no family to name", LoraSources.parseCivitaiLink(made("LORA", "Other"), anima, mature = false))
        assertNull("not a LoRA", LoraSources.parseCivitaiLink(made("Checkpoint", "Pony"), anima, mature = false))
        assertEquals("a checkpoint in its own browser", "SDXL", madeFor {
            LoraSources.parseCivitaiLink(made("Checkpoint", "Pony"), anima, mature = false, kind = LoraSources.Kind.CHECKPOINT)
        })
        // The Chat's model gets the message itself.
        assertEquals("this LoRA is made for SDXL", runCatching { LoraSources.parseCivitaiLink(made("LORA", "Pony"), anima, mature = false) }.exceptionOrNull()?.message)
        assertNull("the checkpoint browser", LoraSources.parseCivitaiLink(made("LORA", "Pony"), anima, mature = false, kind = LoraSources.Kind.CHECKPOINT))
    }

    /** ⚠ A LoRA that fits is never called another family's: the bases that share LoRAs, and one the browser does not list. */
    @Test
    fun aLoraOfTheSameFamilyIsNeverCalledAnothers() {
        fun made(base: String) = JSONObject().put("id", 1).put("type", "LORA")
            .put("modelVersions", JSONArray(listOf(JSONObject().put("id", 2).put("baseModel", base))))
        for (t in LoraSources.Target.entries) for (base in t.civitai) {
            assertEquals("$base on ${t.label}", "1", LoraSources.parseCivitaiLink(made(base), t, mature = false)!!.id)
        }
        for ((base, t) in listOf(
            "SDXL Turbo" to LoraSources.Target.SDXL, "SDXL 1.0 LCM" to LoraSources.Target.SDXL,
            "SD 1.4" to LoraSources.Target.SD15, "Anima 2" to LoraSources.Target.ANIMA,
        )) assertNull("$base on ${t.label}", LoraSources.parseCivitaiLink(made(base), t, mature = false))
        // Pony V7 is AuraFlow, not SDXL.
        assertEquals("Pony V7", madeFor { LoraSources.parseCivitaiLink(made("Pony V7"), LoraSources.Target.SDXL, mature = false) })
    }

    /** ⭐ A pasted Hugging Face link lists its files whatever family its tags name: an author's tag can be wrong or missing. */
    @Test
    fun aPastedHuggingFaceLoraListsItsFilesWhateverItsTag() {
        val repo = "ntc-ai/SDXL-LoRA-slider.anime"
        for (tag in listOf("base_model:adapter:stabilityai/stable-diffusion-xl-base-1.0", "base_model:adapter:someone/a-finetune", "lora")) {
            val j = JSONObject(res("hf_repo.json")).put("tags", JSONArray(listOf(tag)))
            assertEquals(tag, 1, LoraSources.parseHfRepo(repo, j, LoraSources.Target.ZIMAGE).versions.size)
        }
    }

    @Test
    fun links() {
        assertEquals(
            LoraSources.Link.Civitai("122359", "135867"),
            LoraSources.parseLink("https://civitai.com/models/122359/detail-tweaker-xl?modelVersionId=135867"),
        )
        assertEquals(LoraSources.Link.Civitai("58390", null), LoraSources.parseLink(" https://civitai.red/models/58390 "))
        assertEquals(
            LoraSources.Link.HuggingFace("ntc-ai/SDXL-LoRA-slider.anime"),
            LoraSources.parseLink("https://huggingface.co/ntc-ai/SDXL-LoRA-slider.anime/tree/main"),
        )
        assertNull(LoraSources.parseLink("https://huggingface.co/datasets/foo"))
        assertNull(LoraSources.parseLink("anime eyes"))
    }

    @Test
    fun failuresSayWhatToDo() {
        assertTrue(LoraSources.failureOf(451, "", null) is LoraSources.Failure.RegionBlocked)
        assertTrue(LoraSources.failureOf(401, "", null) is LoraSources.Failure.NeedsKey)
        assertTrue(LoraSources.failureOf(401, "", "k") is LoraSources.Failure.BadKey)
        // ⚠ The body CivitAI actually sent (2026-10-07).
        val early = LoraSources.failureOf(
            403,
            """{"error":"Early Access","deadline":"2026-10-11T14:30:00.000Z","message":"This asset is in Early Access."}""",
            "k",
        )
        assertEquals("2026-10-11T14:30:00.000Z", (early as LoraSources.Failure.EarlyAccess).until)
        assertTrue(LoraSources.failureOf(500, "", null) is LoraSources.Failure.Http)
    }

    @Test
    fun aBakedQnnModelHasNoTarget() {
        // ⚠ A plain QNN SD graph has its weights baked: only the Swap ones (and the DiT families) take LoRAs.
        assertEquals(LoraSources.Target.SD15, LoraSources.Target.of(Family.SD15_SWAP))
        assertEquals(LoraSources.Target.SDXL, LoraSources.Target.of(Family.SDXL_SWAP))
        assertNull(LoraSources.Target.of(Family.SDXL))
        assertNull(LoraSources.Target.of(Family.ANIMA))
    }

    /**
     * ⭐ Audit A05-1: two Hugging Face repos, one file name. The second read "Installed" with a dead button; downloaded, it would have replaced the first.
     */
    @Test
    fun aSecondRepoWithTheSameFileNameIsItsOwnLora() {
        val dir = tmp.newFolder("_loras2")
        val name = "lora.safetensors"
        fun file(repo: String) = LoraSources.LoraFile(name, 10, null, "https://huggingface.co/$repo/resolve/main/$name")
        val v = LoraSources.Version(name, "main", "SDXL 1.0", emptyList(), null)
        val a = file("alice/cat"); val b = file("bob/dog"); val c = file("carol/fox")
        // The first is saved under its own name, and only ITS address reads as here.
        assertEquals(name, LoraInstall.targetName(dir, a, v, 10))
        java.io.File(dir, name).writeBytes(ByteArray(10))
        var sources = mapOf(name to a.url)
        var keys = LoraInstall.hereKeys(mapOf(name to 10L), sources)
        assertTrue(LoraInstall.isHere(a, keys))
        assertFalse("another repo's file of that name is not installed", LoraInstall.isHere(b, keys))
        // The second, the same length to the byte, gets a name of its own; so does the third.
        val second = LoraInstall.targetName(dir, b, v, 10, sources)
        assertNotEquals(name, second)
        java.io.File(dir, second).writeBytes(ByteArray(10))
        sources = sources + (second to b.url)
        val third = LoraInstall.targetName(dir, c, v, 10, sources)
        assertEquals(3, setOf(name, second, third).size)
        assertEquals("asked again, the second keeps its name", second, LoraInstall.targetName(dir, b, v, 10, sources))
        keys = LoraInstall.hereKeys(mapOf(name to 10L, second to 10L), sources)
        assertTrue(LoraInstall.isHere(b, keys))
        assertFalse(LoraInstall.isHere(c, keys))
        // A file with no record (brought by hand, or from before the record) answers for its name and its size.
        assertTrue(LoraInstall.isHere(c, LoraInstall.hereKeys(mapOf(name to 10L), emptyMap())))
        assertFalse("another repo's, of another size", LoraInstall.isHere(c, LoraInstall.hereKeys(mapOf(name to 9_000L), emptyMap())))
        assertTrue("a site that gives no size", LoraInstall.isHere(c.copy(bytes = 0), LoraInstall.hereKeys(mapOf(name to 9_000L), emptyMap())))
    }

    /** ⭐ …and a download of the same name and length whose bytes are others' never lands on it. */
    @Test
    fun aFileWithNoRecordIsNotReplacedByOneOfItsLength() {
        val dir = tmp.newFolder("_loras3")
        val name = "lora.safetensors"
        java.io.File(dir, name).writeBytes(ByteArray(10))
        val v = LoraSources.Version(name, "main", "SDXL 1.0", emptyList(), null)
        fun of(sha: String) = LoraSources.LoraFile(name, 10, sha, "https://huggingface.co/a/b/resolve/main/$name")
        assertNotEquals(name, LoraInstall.targetName(dir, of("00"), v, 10))
        val its = LoraInstall.sha256(java.io.File(dir, name)) { false }
        assertEquals("the same bytes are the same file", name, LoraInstall.targetName(dir, of(its), v, 10))
    }

    /** ⭐ `pytorch_lora_weights.safetensors` is what most trainers write: three of them in the list could not be told apart. */
    @Test
    fun aHuggingFaceLoraWithTheTrainersNameIsNamedAfterItsRepo() {
        val dir = tmp.newFolder("_loras4")
        val name = "pytorch_lora_weights.safetensors"
        val v = LoraSources.Version(name, "main", "SDXL 1.0", emptyList(), null)
        fun of(repo: String, file: String = name, host: String = "https://huggingface.co") = LoraSources.LoraFile(file, 10, null, "$host/$repo/resolve/main/$file")
        assertEquals("cat-style.v2.safetensors", LoraInstall.targetName(dir, of("alice/cat-style.v2"), v, 10))
        assertEquals("a mirror's too", "cat.safetensors", LoraInstall.targetName(dir, of("alice/cat", host = "https://hf-mirror.com"), v, 10))
        assertEquals("a name of its own stays", "anime.safetensors", LoraInstall.targetName(dir, of("alice/cat", "anime.safetensors"), v, 10))
        // Another owner's repo of the same name does not replace it.
        java.io.File(dir, "cat.safetensors").writeBytes(ByteArray(10))
        assertNotEquals("cat.safetensors", LoraInstall.targetName(dir, of("bob/cat"), v, 10, mapOf("cat.safetensors" to of("alice/cat").url)))
        // One downloaded before keeps the name its flows know.
        java.io.File(dir, name).writeBytes(ByteArray(10))
        assertEquals(name, LoraInstall.targetName(dir, of("carol/fox"), v, 10, mapOf(name to of("carol/fox").url)))
        // ⚠ …the second of that name too, with a number after it: the Chat fetched it again under a new one.
        val numbered = "pytorch_lora_weights_1a2b3c.safetensors"
        val known = mapOf(name to of("carol/fox").url, numbered to of("dave/owl").url)
        assertEquals("a control: only the record, no file", "owl.safetensors", LoraInstall.targetName(dir, of("dave/owl"), v, 10, known))
        java.io.File(dir, numbered).writeBytes(ByteArray(10))
        assertEquals(numbered, LoraInstall.targetName(dir, of("dave/owl"), v, 10, known))
    }

    @Test
    fun aDifferentFileUnderTheSameNameIsKept() {
        val dir = tmp.newFolder("_loras")
        val v = LoraSources.Version("135867", "v1", "SDXL 1.0", emptyList(), null)
        val f = LoraSources.LoraFile("add-detail.safetensors", 10, null, "u")
        assertEquals("add-detail.safetensors", LoraInstall.targetName(dir, f, v, 10))
        java.io.File(dir, "add-detail.safetensors").writeBytes(ByteArray(10))
        assertEquals("add-detail.safetensors", LoraInstall.targetName(dir, f, v, 10))
        assertEquals("add-detail_135867.safetensors", LoraInstall.targetName(dir, f, v, 11))
    }

    @Test
    fun sha256OfAKnownString() {
        val f = tmp.newFile().apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", LoraInstall.sha256(f) { false })
    }
    /** ⭐ Every family that takes a LoRA has a browse target; the four DiT ones are experimental. */
    @Test
    fun everyLoraFamilyHasATarget() {
        assertEquals(LoraSources.Target.ANIMA, LoraSources.Target.of(Family.ANIMA_DIT))
        assertEquals(LoraSources.Target.KREA, LoraSources.Target.of(Family.KREA2))
        assertTrue(!LoraSources.Target.experimental(Family.ANIMA_DIT))
        assertEquals(LoraSources.Target.MOSS, LoraSources.Target.of(Family.MOSS))
        assertEquals("CivitAI's own names, 2026-12-24", listOf("MOSS Image", "MOSS Image Turbo"), LoraSources.Target.MOSS.civitai)
        for (f in listOf(Family.FLUX2, Family.ZIMAGE, Family.QWEN21, Family.KREA2, Family.MOSS)) {
            assertTrue("$f should be experimental", LoraSources.Target.experimental(f))
        }
        assertNull(LoraSources.Target.of(Family.SD15))
        assertEquals(listOf("Qwen 2.1"), LoraSources.Target.QWEN.civitai)
    }

    // ── TG-049: checkpoints, recorded on CivitAI 2026-12-17 (`lora/civitai_checkpoints.json`, Z-Image + Klein 9B) ──

    private val checkpoints by lazy { JSONObject(res("civitai_checkpoints.json")).getJSONArray("items") }

    @Test
    fun aCheckpointOffersEachFileItImportsBestFirst() {
        val z = LoraSources.parseCivitaiItems(checkpoints, LoraSources.Target.ZIMAGE, mature = false, kind = LoraSources.Kind.CHECKPOINT)
        val zenith = z.first { it.id == "2237711" }
        val v141 = zenith.versions.filter { it.id.startsWith("3508657_") }
        // ⚠ NVFP4 (refused at import) and Q6_K (unmeasured K-quant) are left out; the int8 primary is not picked alone.
        assertEquals(
            listOf("Zenith_14.1_q8_0.gguf", "Zenith_14.1_q4_0.gguf", "Zenith_14.1_INT8_CONVROT.safetensors", "Zenith_14.1_BF16.safetensors"),
            v141.map { it.file!!.name },
        )
        assertTrue(v141.first().name.endsWith("GGUF Q8_0"))
        assertTrue(v141.first().file!!.url, v141.first().file!!.url.endsWith("quantType=Q8_0"))
        // ⭐ A version whose files include a VAE: only the model is offered.
        val bf16 = z.first { it.id == "2168935" }.versions
        assertEquals(listOf("z_image_turbo_bf16.safetensors"), bf16.map { it.file!!.name })
        // ⭐ "Diffusion Model" is a checkpoint file type too (the fp8 build).
        val moody = z.first { it.id == "620406" }.versions.filter { it.id.startsWith("3161628_") }
        assertEquals(listOf("fp8", "int8", "bf16"), moody.map { it.name.substringAfterLast("· ") })
    }

    /** ⭐ INT4 ConvRot imports as Q4_0 since 1.6.481 ([Int8Gguf]), so the finder lists it, after int8; other 4-bit files stay out. */
    @Test
    fun int4ConvRotIsOfferedAfterInt8() {
        fun file(name: String, fp: String) = JSONObject().put("name", name).put("type", "Model")
            .put("metadata", JSONObject().put("format", "SafeTensor").put("fp", fp))
        val int4 = LoraSources.checkpointRank(file("AnimaTurbo_1.2_INT4_CONVROT.safetensors", "int4"))
        val int8 = LoraSources.checkpointRank(file("AnimaTurbo_1.2_INT8_CONVROT.safetensors", "int8"))!!
        val bf16 = LoraSources.checkpointRank(file("AnimaTurbo_1.2_BF16.safetensors", "bf16"))!!
        assertTrue("INT4 ConvRot is not offered", int4 != null)
        assertTrue("INT4 ConvRot comes after int8 and before 16-bit", int4!! > int8 && int4 < bf16)
        assertEquals(int4, LoraSources.checkpointRank(file("anima_convrot_w4a4.safetensors", "")))
        assertNull(LoraSources.checkpointRank(file("AnimaTurbo_1.2_INT4.safetensors", "int4")))
        assertNull(LoraSources.checkpointRank(file("AnimaTurbo_1.2_NVFP4_CONVROT.safetensors", "nvfp4")))
        assertNull(LoraSources.checkpointRank(file("Zenith_14.1_NVFP4.safetensors", "nvfp4")))
    }

    @Test
    fun matureCheckpointsDownloadFromCivitaiRed() {
        val k = LoraSources.parseCivitaiItems(checkpoints, LoraSources.Target.FLUX2, mature = true, kind = LoraSources.Kind.CHECKPOINT)
        assertTrue(k.isNotEmpty())
        val urls = k.flatMap { h -> h.versions.mapNotNull { it.file?.url } }
        assertTrue(urls.joinToString(), urls.all { it.startsWith("https://civitai.red/api/download/models/") })
    }

    @Test
    fun theSameItemsAsLorasAreUnchanged() {
        // ⚠ The LoRA path keeps one primary .safetensors of type "Model" per version, as before.
        val z = LoraSources.parseCivitaiItems(checkpoints, LoraSources.Target.ZIMAGE, mature = false)
        assertTrue(z.flatMap { it.versions }.all { v -> v.file == null || v.file!!.name.endsWith(".safetensors") })
    }

    @Test
    fun onlyTheFamiliesThatImportAsTheyAreOfferCheckpoints() {
        assertEquals(
            listOf(LoraSources.Target.ANIMA, LoraSources.Target.FLUX2, LoraSources.Target.ZIMAGE, LoraSources.Target.KREA),
            LoraSources.CHECKPOINT_TARGETS,
        )
        assertTrue(LoraSources.CHECKPOINT_TARGETS.all { CheckpointInstall.familyOf(it) != null })
    }
}
