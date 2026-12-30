package com.abrah.nightmare.api

import com.abrah.nightmare.Graph
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.sources
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/**
 * ⭐⭐ The Nightmare API's pure halves (`docs/AGENT-API.md` §3): the server over a real socket,
 * who may connect, the token, and what a `/run` body does to a flow. ⚠ Robolectric for
 * `org.json`, which is a stub on the plain JVM.
 */
@RunWith(RobolectricTestRunner::class)
class ApiTest {

    /** ⭐ Audit A07-3: the API switched off mid-render (its worker interrupted) stops the render and waits for its end. */
    @Test(timeout = 30_000)
    fun switchingTheApiOffStopsTheRenderBeforeTheLockIsFree() {
        val core = ApiCore(androidx.test.core.app.ApplicationProvider.getApplicationContext(), com.abrah.nightmare.HarnessOps(
            androidx.test.core.app.ApplicationProvider.getApplicationContext(),
            object : com.abrah.nightmare.HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} },
        ), "api")
        val started = java.util.concurrent.CountDownLatch(1)
        val ended = java.util.concurrent.atomic.AtomicBoolean()
        val aborted = java.util.concurrent.atomic.AtomicBoolean()
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async<Any?> {
            try {
                started.countDown()
                kotlinx.coroutines.awaitCancellation()
            } finally {
                // A render takes a moment to stop.
                Thread.sleep(300)
                ended.set(true)
            }
        }
        var answer: Any? = null
        var endedFirst = false
        val worker = Thread { answer = core.awaitRun(job) { aborted.set(true) }; endedFirst = ended.get() }
        worker.start()
        started.await()
        worker.interrupt()
        worker.join()
        assertEquals("cancelled", answer)
        assertTrue("the open stream is cut", aborted.get())
        assertTrue("the render had ended when the lock is freed", endedFirst)
    }

    /** ⭐ …and a first 8 Gen 1 launch's conversion with it, which no open stream and no coroutine cancel reaches. */
    @Test
    fun stoppingARenderStopsTheConversionInItsLaunch() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val core = ApiCore(ctx, com.abrah.nightmare.HarnessOps(
            ctx, object : com.abrah.nightmare.HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} },
        ), "api")
        val killed = java.util.concurrent.atomic.AtomicBoolean()
        com.abrah.nightmare.HexAnima.converter = object : Process() {
            override fun destroy() { killed.set(true) }
            override fun destroyForcibly(): Process { killed.set(true); return this }
            override fun exitValue() = 0
            override fun waitFor() = 0
            override fun getInputStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream() = java.io.ByteArrayInputStream(ByteArray(0))
            override fun getOutputStream() = java.io.ByteArrayOutputStream()
        }
        try { core.abortRender() } finally { com.abrah.nightmare.HexAnima.converter = null }
        assertTrue(killed.get())
    }

    // --- the server -------------------------------------------------------------------

    private fun <T> serving(handler: (MiniHttp.Request, MiniHttp.Response) -> Unit, body: (Int) -> T): T {
        val s = MiniHttp(0, handler)
        s.start()
        try {
            return body(s.boundPort)
        } finally {
            s.stop()
        }
    }

    private fun call(port: Int, path: String, method: String = "GET", body: String? = null): Pair<Int, String> {
        val c = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        c.requestMethod = method
        if (body != null) {
            c.doOutput = true
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = c.responseCode
        val text = (if (code < 400) c.inputStream else c.errorStream).bufferedReader().readText()
        return code to text
    }

    /** ⭐ GitHub #54: a handler shaped like [NightmareApi.handle], the token check stood in for by a 401. */
    private fun corsServer(cors: Boolean): (MiniHttp.Request, MiniHttp.Response) -> Unit = { req, res ->
        if (!NightmareApi.corsPreflight(req, res, cors)) {
            if (req.headers["authorization"] == "Bearer t") res.json(200, "{}") else res.json(401, MiniHttp.err("a token is needed"))
        }
    }

    private fun preflight(port: Int, auth: String? = null, method: String = "OPTIONS"): HttpURLConnection =
        (URL("http://127.0.0.1:$port/run").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            setRequestProperty("Origin", "http://example.com")
            setRequestProperty("Access-Control-Request-Method", "POST")
            if (auth != null) setRequestProperty("Authorization", auth)
        }

    @Test
    fun withBrowserPagesAllowedAPreflightIsAnsweredBeforeTheTokenAndEveryAnswerCarriesTheHeaders() {
        serving(corsServer(cors = true)) { port ->
            val pre = preflight(port)
            assertEquals(204, pre.responseCode)
            assertEquals("*", pre.getHeaderField("Access-Control-Allow-Origin"))
            assertTrue(pre.getHeaderField("Access-Control-Allow-Headers").contains("Authorization"))
            // ⭐ The token is still the gate: a real call without it is refused, with the headers so the page can read why.
            val bare = preflight(port, method = "GET")
            assertEquals(401, bare.responseCode)
            assertEquals("*", bare.getHeaderField("Access-Control-Allow-Origin"))
            assertEquals(200, preflight(port, auth = "Bearer t", method = "GET").responseCode)
        }
    }

    @Test
    fun withBrowserPagesOffNothingChanges() {
        // ⚠ The control: off (the default), a preflight meets the token check and no answer has the headers.
        serving(corsServer(cors = false)) { port ->
            val pre = preflight(port)
            assertEquals(401, pre.responseCode)
            assertEquals(null, pre.getHeaderField("Access-Control-Allow-Origin"))
        }
    }

    @Test
    fun aRequestReachesTheHandlerWithItsPathQueryAndBody() {
        serving({ req, res -> res.json(200, """{"m":"${req.method}","p":"${req.path}","q":"${req.query["a"]}","b":"${req.text()}"}""") }) { port ->
            val (code, text) = call(port, "/run?a=x%20y", "POST", "hello")
            assertEquals(200, code)
            assertEquals("""{"m":"POST","p":"/run","q":"x y","b":"hello"}""", text)
        }
    }

    @Test
    fun aHandlerThatThrowsIsA500NotAHang() {
        serving({ _, _ -> throw IllegalStateException("boom") }) { port ->
            val (code, text) = call(port, "/x")
            assertEquals(500, code)
            assertTrue(text.contains("boom"))
        }
    }

    @Test
    fun eventsStreamInOrder() {
        serving({ _, res ->
            val sse = res.sse()
            sse.event("node", "{\"node\":\"a\"}")
            sse.event("done", "{}")
        }) { port ->
            val (_, text) = call(port, "/run", "POST", "{}")
            assertEquals("event: node\ndata: {\"node\":\"a\"}\n\nevent: done\ndata: {}\n\n", text)
        }
    }

    /** ⭐ local-api-5: a streamed `/run` whose result save fails (a full disk) still ends with an `error` event. */
    @Test
    fun aStreamedRunThatThrowsEndsWithAnErrorEvent() {
        serving({ _, res ->
            NightmareApi.answerRun(true, res) { event ->
                event("start", org.json.JSONObject().put("run", "r1"))
                throw java.io.IOException("No space left on device")
            }
        }) { port ->
            val (_, text) = call(port, "/run", "POST", "{}")
            assertEquals(
                "event: start\ndata: {\"run\":\"r1\"}\n\nevent: error\ndata: {\"error\":\"No space left on device\"}\n\n",
                text,
            )
        }
        // Without a stream nothing changes: the same throw is a 500 that names it.
        serving({ _, res -> NightmareApi.answerRun(false, res) { throw java.io.IOException("No space left on device") } }) { port ->
            val (code, text) = call(port, "/run", "POST", "{}")
            assertEquals(500, code)
            assertTrue(text.contains("No space left on device"))
        }
    }

    @Test
    fun onlyLocalPeersMayConnect() {
        fun local(a: String) = MiniHttp.isLocalPeer(InetAddress.getByName(a))
        assertTrue(local("127.0.0.1"))
        assertTrue(local("192.168.1.20"))
        assertTrue(local("10.0.0.5"))
        assertTrue(local("172.16.3.4"))
        assertTrue("a tailnet address", local("100.101.102.103"))
        assertTrue(local("fd00::1"))
        assertFalse(local("8.8.8.8"))
        assertFalse("100.0/10 is not CGNAT", local("100.1.2.3"))
        assertFalse(local("2001:4860:4860::8888"))
    }

    @Test
    fun theTokenMustMatchExactly() {
        assertTrue(ApiSettings.matches("abc", "Bearer abc", null))
        assertTrue(ApiSettings.matches("abc", null, "abc"))
        assertFalse(ApiSettings.matches("abc", "Bearer abd", null))
        assertFalse(ApiSettings.matches("abc", null, null))
        assertFalse(ApiSettings.matches("abc", "Bearer ", null))
        // ⭐ HTTP Basic, the token as the password: an A1111 client's --api-auth ([A1111]).
        val basic = java.util.Base64.getEncoder().encodeToString("layla:abc".toByteArray())
        assertTrue(ApiSettings.matches("abc", "Basic $basic", null))
        assertFalse(ApiSettings.matches("abc", "Basic " + java.util.Base64.getEncoder().encodeToString("layla:abd".toByteArray()), null))
    }

    // --- Automatic1111's txt2img ([A1111]) -----------------------------------------------

    /** ⭐ A client's own defaults land on what the model renders: never a 400 the person cannot fix. */
    @Test
    fun anA1111BodyMapsOntoTheModel() {
        val sdxl = com.abrah.nightmare.ModelCatalog.byId("sdxl_dreamshaper")!!
        val k = A1111(ApiCore(androidx.test.core.app.ApplicationProvider.getApplicationContext(), com.abrah.nightmare.HarnessOps(
            androidx.test.core.app.ApplicationProvider.getApplicationContext(),
            object : com.abrah.nightmare.HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} },
        ), "test")).knobsFor(sdxl, org.json.JSONObject(
            """{"steps":12,"cfg_scale":1.5,"sampler_name":"DPM++ 2M","scheduler":"Karras","width":832,"height":1216}"""
        ))
        assertEquals("12", k["steps"])
        assertEquals("1.5", k["cfg"])
        // ⭐ A variation seed of 0 is random here, so the answer names the number used, never "0".
        val varied = A1111(ApiCore(androidx.test.core.app.ApplicationProvider.getApplicationContext(), com.abrah.nightmare.HarnessOps(
            androidx.test.core.app.ApplicationProvider.getApplicationContext(),
            object : com.abrah.nightmare.HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} },
        ), "test"))
        fun subseed(sent: Long) = varied.knobsFor(sdxl, org.json.JSONObject().put("subseed", sent).put("subseed_strength", 0.2))["subseed"]!!.toLong()
        assertTrue(subseed(0) > 0)
        assertTrue(subseed(-1) > 0)
        assertEquals(4294967295L, subseed(4294967295L))
        assertEquals("dpm_karras", k["scheduler"])
        // ⚠ A fixed canvas takes an aspect, never a size.
        assertEquals("2:3", k["aspect"])
        assertEquals(null, k["width"])
        // ⭐ An SD 1.5 model's sizes are files on the phone: 512x768 was drawn as 512x512.
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val sd15 = com.abrah.nightmare.ModelCatalog.all.first { it.family == com.abrah.nightmare.Family.SD15 && it.servesPatches }
        val patch = java.io.File(sd15.dir(app).apply { mkdirs() }, "512x768.patch").apply { writeText("x") }
        com.abrah.nightmare.SelectedModel.refresh(app)
        try {
            val s = varied.knobsFor(sd15, org.json.JSONObject().put("width", 512).put("height", 768))
            assertEquals("512x768", s["width"] + "x" + s["height"])
        } finally {
            patch.delete()
            com.abrah.nightmare.SelectedModel.refresh(app)
        }
        assertEquals("dpm_karras", A1111.samplerFor(sdxl, "DPM++ 2M Karras", ""))
        assertEquals("euler_a", A1111.samplerFor(sdxl, "Euler a", "Automatic"))
        assertEquals(null, A1111.samplerFor(sdxl, "UniPC", ""))
        // GitHub #121: A1111 calls it "DPM++ SDE Karras", with no cost note.
        assertEquals("dpmpp_sde_karras", A1111.samplerFor(sdxl, "DPM++ SDE Karras", ""))
        assertEquals("16:9", A1111.nearestAspect(1920, 1080))
        assertEquals("1:1", A1111.nearestAspect(512, 512))
    }

    /** ⚠ A /run with a model and no negative ran the text of the model selected in the app. A saved flow keeps its own. */
    @Test
    fun aRunWithAModelAndNoNegativeTakesThatModelsOwn() {
        val sdxl = com.abrah.nightmare.ModelCatalog.byId("sdxl_dreamshaper")!!
        val graph = Graph(listOf(Node("prompt", "core.prompt", params = mapOf("prompt" to "a cat", "negative" to "of the selected model"))))
        fun negative(json: String, spec: com.abrah.nightmare.ModelSpec? = sdxl) =
            applyOverrides(graph, NODE_TYPES, RunRequest.parse(json), spec) { _, _ -> "" }.byId.getValue("prompt").params["negative"]
        assertEquals(sdxl.starterNegative, negative("""{"flow":"txt2img","model":"sdxl_dreamshaper"}"""))
        assertEquals("", negative("""{"flow":"txt2img","model":"sdxl_dreamshaper","negative":""}"""))
        assertEquals("blurry", negative("""{"flow":"txt2img","model":"sdxl_dreamshaper","params":{"prompt":{"negative":"blurry"}}}"""))
        for (kept in listOf("current", "saved:mine")) assertEquals(kept, "of the selected model", negative("""{"flow":"$kept","model":"sdxl_dreamshaper"}"""))
        assertEquals("no model sent", "of the selected model", negative("""{"flow":"txt2img"}""", null))
    }

    /** ⚠ An empty negative prompt ran as the one of the model selected in the app ("worst quality, ... anime, ..."). */
    @Test
    fun anEmptyNegativePromptFromA1111StaysEmpty() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val api = A1111(ApiCore(app, com.abrah.nightmare.HarnessOps(app, object : com.abrah.nightmare.HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} }), "test"))
        val sdxl = com.abrah.nightmare.ModelCatalog.byId("sdxl_dreamshaper")!!
        val flow = Graph(listOf(Node("prompt", "core.prompt", params = mapOf("prompt" to "a cat", "negative" to "worst quality, anime"))))
        fun negative(body: String) = applyOverrides(flow, com.abrah.nightmare.NODE_TYPES, api.requestOf(sdxl, org.json.JSONObject(body), emptyMap()), null) { _, _ -> "" }
            .byId.getValue("prompt").params["negative"]
        assertEquals("", negative("""{"prompt":"a dog"}"""))
        assertEquals("", negative("""{"prompt":"a dog","negative_prompt":""}"""))
        assertEquals("blurry", negative("""{"prompt":"a dog","negative_prompt":"blurry"}"""))
    }

    /** ⚠ A1111's sliders go to 150 steps and CFG 30: more than a node here takes was a 400 the person could not fix. */
    @Test
    fun stepsAndCfgFromA1111AreHeldToTheNodesRange() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val api = A1111(ApiCore(app, com.abrah.nightmare.HarnessOps(app, object : com.abrah.nightmare.HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} }), "test"))
        val sdxl = com.abrah.nightmare.ModelCatalog.byId("sdxl_dreamshaper")!!
        fun ran(steps: Int, cfg: Double) = api.knobsFor(sdxl, org.json.JSONObject().put("steps", steps).put("cfg_scale", cfg))
        val steps = com.abrah.nightmare.ModelCatalog.STEPS_RANGE
        val cfg = com.abrah.nightmare.ModelCatalog.CFG_RANGE
        assertEquals("${steps.last}" to "${cfg.endInclusive}", ran(150, 30.0).let { it["steps"] to it["cfg"] })
        assertEquals("${steps.first}" to "${cfg.start}", ran(0, 0.0).let { it["steps"] to it["cfg"] })
        val flow = Graph(listOf(Node("prompt", "core.prompt"), Node("generate", SdSampler.typeFor(sdxl.family, false))))
        // Refused until now: the same check a /run body meets.
        applyOverrides(flow, com.abrah.nightmare.NODE_TYPES, api.requestOf(sdxl, org.json.JSONObject(), ran(80, 25.0)), null) { _, _ -> "" }
    }

    /** ⚠ A field sent as null is one not sent: "null" was the negative prompt, and a null scheduler dropped the sampler. */
    @Test
    fun aNullFromA1111IsAFieldNotSent() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val api = A1111(ApiCore(app, com.abrah.nightmare.HarnessOps(app, object : com.abrah.nightmare.HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} }), "test"))
        val sdxl = com.abrah.nightmare.ModelCatalog.byId("sdxl_dreamshaper")!!
        val o = A1111.sent("""{"prompt":"a dog","negative_prompt":null,"steps":null,"cfg_scale":null,"sampler_name":"Euler a","scheduler":null,
            "override_settings":{"sd_model_checkpoint":null}}""")
        val k = api.knobsFor(sdxl, o)
        assertEquals("euler_a", k["scheduler"])
        assertEquals("the model's own", null to null, k["steps"] to k["cfg"])
        assertEquals("", api.requestOf(sdxl, o, k).negative)
        assertEquals("", o.getJSONObject("override_settings").optString("sd_model_checkpoint"))
        assertEquals("a dog", o.getString("prompt"))
    }

    /** ⭐ A client's Stop ends the whole batch, also between two pictures, and what is made is answered. It was a 404. */
    @Test
    fun interruptFromA1111EndsTheBatch() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val api = A1111(ApiCore(app, com.abrah.nightmare.HarnessOps(app, object : com.abrah.nightmare.HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} }), "test"))
        serving({ req, res -> api.route(req.method, req.path.trim('/').split('/'), { "" }, res) }) { port ->
            fun stop() = assertEquals(200 to "{}", call(port, "/sdapi/v1/interrupt", "POST", "{}"))
            assertEquals("the control", listOf(0, 1, 2), api.pictures(3) { i, _ -> i })
            assertEquals("between two", listOf(0, 1), api.pictures(4) { i, _ -> if (i == 1) stop(); i })
            assertEquals("inside one", listOf(0), api.pictures(4) { i, stopped -> if (i == 1) { stop(); assertTrue(stopped()); throw ApiError(500, "cancelled") }; i })
            assertEquals("none made", 500, (runCatching { api.pictures(4) { _, _ -> stop(); throw ApiError(500, "cancelled") } }.exceptionOrNull() as ApiError).code)
            assertEquals("an older stop is not this one's", listOf(0), api.pictures(1) { i, _ -> i })
        }
    }

    /** ⭐ …and the picture being made is stopped with it, also when the stop came while it was being prepared. */
    @Test(timeout = 60_000)
    fun interruptFromA1111StopsTheRenderUnderWay() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val core = ApiCore(app, com.abrah.nightmare.HarnessOps(app, object : com.abrah.nightmare.HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} }), "test")
        val api = A1111(core)
        // ⚠ No backend is needed: both stops land before the launch.
        fun empty(id: String) = ApiCore.Prepared(id, com.abrah.nightmare.canvas.Workflow(Graph(emptyList()), positions = emptyMap()))
        serving({ req, res -> api.route(req.method, req.path.trim('/').split('/'), { "" }, res) }) { port ->
            val running = core.run(empty("rstopa")) { name, _ -> if (name == "start") call(port, "/sdapi/v1/interrupt", "POST", "{}") }
            assertEquals("cancelled", running.answer.optString("error"))
        }
        assertEquals("stopped before it began", "cancelled", api.render(empty("rstopb"), { true }) {}.answer.optString("error"))
        assertEquals("the lock is free again", null, com.abrah.nightmare.RunLock.heldBy)
    }

    /** ⚠ `/samplers` lists "DPM++ SDE (2x slower)", and that name sent back was not known: the model's own sampler ran. */
    @Test
    fun everySamplerListedIsOneTxt2imgTakes() {
        val catalog = com.abrah.nightmare.ModelCatalog
        val sdxl = catalog.all.first { it.family == com.abrah.nightmare.Family.SDXL }
        for ((id, name) in catalog.SAMPLERS) {
            assertEquals(name, id, A1111.samplerFor(sdxl, name, "Automatic"))
            if ("${id}_karras" in catalog.schedulersFor(sdxl.family)) assertEquals(name, "${id}_karras", A1111.samplerFor(sdxl, name, "Karras"))
        }
    }

    /** ⭐ `GET /sdapi/v1/schedulers`: A1111's five fields, and txt2img takes each name and each label of it. */
    @Test
    fun everySchedulerListedIsOneTxt2imgTakes() {
        val list = A1111.schedulers()
        val all = (0 until list.length()).map { list.getJSONObject(it) }
        assertEquals(listOf("Automatic", "Normal", "Karras", "Exponential"), all.take(4).map { it.getString("label") })
        val catalog = com.abrah.nightmare.ModelCatalog
        val dit = catalog.all.first { it.family == com.abrah.nightmare.Family.FLUX2 }
        for (s in all) {
            assertEquals(setOf("name", "label", "aliases", "default_rho", "need_inner_model"), s.keys().asSequence().toSet())
            val label = s.getString("label")
            val suffix = catalog.DIT_SCHEDULES.firstOrNull { it.second == label }?.first.orEmpty()
            for (sent in listOf(s.getString("name"), label)) assertEquals(sent, "euler$suffix", A1111.samplerFor(dit, "Euler", sent))
        }
        assertEquals(all.size, all.map { it.getString("name") }.toSet().size)
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val api = A1111(ApiCore(app, com.abrah.nightmare.HarnessOps(app, object : com.abrah.nightmare.HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} }), "test"))
        serving({ req, res -> api.route(req.method, req.path.trim('/').split('/'), { "" }, res) }) { port ->
            assertEquals(200 to list.toString(), call(port, "/sdapi/v1/schedulers"))
        }
    }

    // --- a /run body ------------------------------------------------------------------

    private val sampler = SdSampler.SD15.name

    private fun flow() = Graph(
        listOf(
            Node("prompt", "core.prompt", params = mapOf("prompt" to "a cat", "negative" to "")),
            Node("image", "core.image", params = mapOf("uri" to "")),
            Node("generate", sampler, inputs = sources("prompt" to "prompt", "image" to "image")),
            Node("output", "core.output", inputs = sources("media" to "generate")),
        ),
    )

    private fun apply(json: String, picture: (String, String) -> String = { _, _ -> "/tmp/x" }) =
        applyOverrides(flow(), NODE_TYPES, RunRequest.parse(json), null, picture)

    private fun refused(json: String): String = try {
        apply(json)
        fail("expected a refusal for $json")
        ""
    } catch (e: ApiError) {
        assertEquals(400, e.code)
        e.message.orEmpty()
    }

    @Test
    fun theShortcutsReachThePromptAndTheSampler() {
        val g = apply("""{"flow":"img2img","prompt":"a dog","negative":"blur","seed":7,"steps":12,"cfg":4.5}""")
        assertEquals("a dog", g.byId["prompt"]!!.params["prompt"])
        assertEquals("blur", g.byId["prompt"]!!.params["negative"])
        assertEquals("7", g.byId["generate"]!!.params["seed"])
        assertEquals("12", g.byId["generate"]!!.params["steps"])
        assertEquals("4.5", g.byId["generate"]!!.params["cfg"])
    }

    @Test
    fun aPictureBecomesTheImageNodesFile() {
        val g = apply("""{"flow":"img2img","images":{"image":"AAAA"}}""") { node, b64 -> "/up/$node-$b64" }
        assertEquals("/up/image-AAAA", g.byId["image"]!!.params["uri"])
    }

    /** ⭐ …without the drawing the stored flow holds, which was made on another picture, unless the request names one. */
    @Test
    fun aNewPictureDoesNotKeepTheOldDrawing() {
        val drawn = flow().withParam("image", com.abrah.nightmare.LoadImageNode.DRAWING, "/drawings/old.png")
        fun drawing(json: String) = applyOverrides(drawn, NODE_TYPES, RunRequest.parse(json), null) { _, _ -> "/up/x" }
            .byId["image"]!!.params[com.abrah.nightmare.LoadImageNode.DRAWING]
        assertEquals("", drawing("""{"flow":"img2img","images":{"image":"AAAA"}}"""))
        assertEquals("/drawings/old.png", drawing("""{"flow":"img2img"}"""))
        assertEquals("/drawings/old.png", drawing("""{"flow":"img2img","images":{"image":"AAAA"},"params":{"image":{"drawing":"/drawings/old.png"}}}"""))
    }

    /** ⭐ Motion transfer over the API: the driving clip reaches the Video node, and only a Video node. */
    @Test
    fun aClipBecomesTheVideoNodesFile() {
        val motion = com.abrah.nightmare.canvas.motionTransferWorkflow().graph
        val g = applyOverrides(motion, NODE_TYPES, RunRequest.parse("""{"flow":"motion","videos":{"clip":"AAAA"}}"""), null) { node, b64 -> "/up/$node-$b64" }
        assertEquals("/up/clip-AAAA", g.byId["clip"]!!.params["uri"])
        assertTrue(refused("""{"flow":"x","videos":{"image":"AAAA"}}""").contains("not a video node"))
    }

    /**
     * ⭐ An outpaint over the API: a frame hanging off the photo, as the crop editor writes it (LIST-N4 item 41,
     * refused as "must be within 0.0..1.0" on the demo night, 2026-11-10). Nonsense past the editor's guard is
     * still named, and a plain 0..1 knob keeps its own range.
     */
    @Test
    fun aFrameMayHangOffThePhoto() {
        val g = apply("""{"flow":"x","params":{"generate":{"x":"-0.2","y":"-0.2","w":"1.4","h":"1.4"}}}""")
        assertEquals("-0.2", g.byId["generate"]!!.params["x"])
        assertEquals("1.4", g.byId["generate"]!!.params["w"])
        assertTrue(refused("""{"flow":"x","params":{"generate":{"w":"0"}}}""").contains("\"w\""))
        assertTrue(refused("""{"flow":"x","params":{"generate":{"x":"1"}}}""").contains("\"x\""))
        assertTrue(refused("""{"flow":"x","params":{"generate":{"x":"NaN"}}}""").contains("\"x\""))
        assertTrue(refused("""{"flow":"x","params":{"generate":{"denoise":"1.5"}}}""").contains("0.0..1.0"))
    }

    /** ⭐ The demo's MOSS outpaint (2026-11-15): a square frame on a node left at 896x1600 renders square, same pixel count. */
    @Test
    fun anOutpaintFrameSetAloneTakesTheRenderShapeWithIt() {
        val moss = SdSampler.MOSS_INPAINT.name
        val g0 = Graph(
            listOf(
                Node("prompt", "core.prompt", params = mapOf("prompt" to "a valley", "negative" to "")),
                Node("image", "core.image", params = mapOf("uri" to "")),
                Node("generate", moss, params = mapOf("width" to "896", "height" to "1600"), inputs = sources("prompt" to "prompt", "image" to "image")),
                Node("output", "core.output", inputs = sources("media" to "generate")),
            ),
        )
        val json = """{"flow":"x","images":{"image":"AAAA"},"params":{"generate":{"x":"-0.2","y":"-0.2","w":"1.4","h":"1.4"}}}"""
        val req = RunRequest.parse(json)
        val g = frameShaped(applyOverrides(g0, NODE_TYPES, req, null) { _, _ -> "/up/photo.png" }, NODE_TYPES, req) { 768 to 768 }
        assertEquals("1200", g.byId["generate"]!!.params["width"])
        assertEquals("1200", g.byId["generate"]!!.params["height"])
        // A size the caller chose is kept, and an SD 1.5 node (fixed graph sizes) is never touched.
        val sized = RunRequest.parse("""{"flow":"x","width":896,"images":{"image":"AAAA"},"params":{"generate":{"w":"1.4","h":"1.4"}}}""")
        assertEquals(g0, frameShaped(g0, NODE_TYPES, sized) { 768 to 768 })
        assertEquals(flow(), frameShaped(flow(), NODE_TYPES, req) { 768 to 768 })
        assertEquals(1200 to 1200, shapeOf(1075.0, 1075.0, 896L * 1600))
        assertEquals(null, shapeOf(0.0, 1.0, 100))
    }

    /** ⭐ Audit A07-5: an A1111 client's own 32-bit seed is taken whole and is the seed the sampler sends. */
    @Test
    fun aLargeSeedFromAClientIsTheSeedThatRuns() {
        for (seed in listOf(2147483648L, 4294967295L)) {
            val g = apply("""{"flow":"x","seed":$seed}""")
            val written = g.byId.getValue("generate").params["seed"]
            assertEquals(seed.toString(), written)
            assertEquals(seed, com.abrah.nightmare.seedOf(written).toLong() and 0xFFFFFFFFL)
        }
        assertEquals("1125899906842624123", apply("""{"flow":"x","seed":1125899906842624123}""").byId.getValue("generate").params["seed"])
        assertEquals("18446744073709551615", apply("""{"flow":"x","seed":"18446744073709551615"}""").byId.getValue("generate").params["seed"])
        assertTrue(refused("""{"flow":"x","seed":"lucky"}""").contains("number"))
    }

    /** ⭐ Audit A07-1: the token runs flows, it does not read the phone's pictures through a `uri`. */
    @Test
    fun aRequestCannotPointANodeAtAFileOnThePhone() {
        val own = { v: String -> v.startsWith("/uploads/r1/") }
        fun refusedFile(g: Graph, stored: Graph?): String? = try {
            refuseForeignFiles(g, stored, own); null
        } catch (e: ApiError) {
            assertEquals(400, e.code); e.message
        }
        val photo = "/storage/emulated/0/DCIM/Camera/a.jpg"
        // In `params`, over a stored flow.
        val viaParams = apply("""{"flow":"x","params":{"image":{"uri":"$photo"}}}""")
        assertTrue(refusedFile(viaParams, flow())!!.contains("image"))
        assertTrue(refusedFile(apply("""{"flow":"x","params":{"image":{"drawing":"$photo"}}}"""), flow())!!.contains("drawing"))
        assertTrue(refusedFile(apply("""{"flow":"x","params":{"image":{"uri":"content://media/external/images/media/12"}}}"""), flow()) != null)
        // In a `graph` body nothing is stored, so any file it names is refused.
        assertTrue(refusedFile(viaParams, null) != null)
        val video = Graph(listOf(Node("clip", com.abrah.nightmare.npu.LoadVideoNode.name, params = mapOf("uri" to photo))))
        assertTrue(refusedFile(video, null)!!.contains("clip"))
        // ⭐ CHECK-B: the pictures a sampler loads itself (ControlNet, IP-Adapter, the mask) are files too.
        for (k in listOf("control_image", "ip_image", "mask_image")) {
            val sampler = Graph(listOf(Node("swap", "sd15.sample", params = mapOf(k to photo))))
            assertTrue(k, refusedFile(sampler, null)!!.contains(k))
            assertEquals(k, null, refusedFile(sampler, sampler))
            assertEquals(k, null, refusedFile(Graph(listOf(Node("swap", "sd15.sample", params = mapOf(k to "/uploads/r1/m.png")))), null))
        }
        // ⭐ A `model` of another family retypes the sampler: its own pictures are still the stored flow's; another file is not.
        for (k in listOf("control_image", "ip_image", "mask_image", com.abrah.nightmare.AddObjects.PARAM)) {
            val was = Graph(listOf(Node("swap", "sd15.sample", params = mapOf(k to photo))))
            assertEquals(k, null, refusedFile(Graph(listOf(Node("swap", "sdxl.sample", params = mapOf(k to photo)))), was))
            assertTrue(k, refusedFile(Graph(listOf(Node("swap", "sdxl.sample", params = mapOf(k to "$photo.png")))), was) != null)
        }
        // What stays allowed: an upload of this request, an empty picture, and what the stored flow already holds.
        assertEquals(null, refusedFile(apply("""{"flow":"x","images":{"image":"AAAA"}}""") { _, _ -> "/uploads/r1/image.bin" }, flow()))
        assertEquals(null, refusedFile(flow(), null))
        assertEquals(null, refusedFile(viaParams, viaParams))
    }

    @Test
    fun everyMistakeIsNamedBeforeAnythingRuns() {
        assertTrue(refused("""{"flow":"x","params":{"nope":{"seed":"1"}}}""").contains("nope"))
        assertTrue(refused("""{"flow":"x","params":{"generate":{"colour":"red"}}}""").contains("colour"))
        assertTrue(refused("""{"flow":"x","steps":"many"}""").contains("number"))
        assertTrue(refused("""{"flow":"x","steps":1.5}""").contains("whole"))
        assertTrue(refused("""{"flow":"x","scheduler":"warp"}""").contains("one of"))
        assertTrue(refused("""{"flow":"x","images":{"generate":"AAAA"}}""").contains("not an image node"))
        assertTrue(refused("""{"flow":"x","colour":"red"}""").contains("unknown field"))
        assertTrue(refused("""{"prompt":"a"}""").contains("exactly one"))
    }

    /**
     * ⭐ Audit A07-9: a small body sent a byte at a time held a worker for as long as the sender liked (no token is
     * asked below 64 KB). It shares the head's deadline now: the connection is closed and the handler never runs.
     */
    @Test
    fun aSlowSmallBodyIsCutOffAtTheDeadline() {
        val handled = java.util.concurrent.atomic.AtomicInteger()
        val s = MiniHttp(0, { _, r -> handled.incrementAndGet(); r.json(200, "{}") }, deadlineMs = 300)
        s.start()
        try {
            java.net.Socket("127.0.0.1", s.boundPort).use { c ->
                c.soTimeout = 8000
                val out = c.getOutputStream()
                out.write("POST /run HTTP/1.1\r\nHost: x\r\nContent-Length: 64\r\n\r\n".toByteArray())
                out.flush()
                val began = System.nanoTime()
                val closed = runCatching {
                    repeat(20) {
                        out.write('a'.code)
                        out.flush()
                        Thread.sleep(100)
                    }
                    c.getInputStream().read()
                }
                assertTrue("the server hung up", closed.isFailure || closed.getOrNull() == -1)
                // ⚠ Before the client's own 8 s timeout, which is a failure too: without this the old server passed.
                val ms = (System.nanoTime() - began) / 1_000_000
                assertTrue("the server hung up, not the client's timeout ($ms ms)", ms < 6000)
            }
            assertEquals(0, handled.get())
        } finally {
            s.stop()
        }
    }

    /**
     * ⭐ local-api-4: a big upload with a stale token was refused on its headers and the socket closed with the body
     * still coming in. The close sent a reset, so the client saw "connection reset" in place of the 401's sentence.
     */
    @Test(timeout = 30_000)
    fun aRefusedUploadIsAnsweredWithItsSentenceNotAReset() {
        val s = MiniHttp(0, { _, r -> r.json(200, "{}") }, admit = { false })
        s.start()
        try {
            java.net.Socket("127.0.0.1", s.boundPort).use { c ->
                c.soTimeout = 10_000
                val size = 8 * 1024 * 1024
                val out = c.getOutputStream()
                out.write("POST /run HTTP/1.1\r\nHost: x\r\nContent-Length: $size\r\n\r\n".toByteArray())
                val chunk = ByteArray(64 * 1024) { 'a'.code.toByte() }
                // ⚠ Without the fix a write here, or the read below, fails with the reset.
                repeat(size / chunk.size) { out.write(chunk) }
                out.flush()
                val answer = c.getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue(answer, answer.startsWith("HTTP/1.1 401"))
                assertTrue(answer, answer.contains("a token is needed"))
            }
        } finally {
            s.stop()
        }
    }

    /** ⭐ A program that asks for MOSS SFT by its 1.6.485 name still gets it. */
    @Test
    fun aModelsOldNameStillNamesIt() {
        val all = com.abrah.nightmare.ModelCatalog.all
        assertEquals("moss_image", A1111.named(all, "MOSS-Image SFT (8 steps)")?.id)
        assertEquals(com.abrah.nightmare.HexAnima.MOSS_Q8_ID, A1111.named(all, "MOSS-Image SFT Q8_0 (8 steps, cleaner detail)")?.id)
        assertEquals("today's name and the id as before", "moss_image", A1111.named(all, all.first { it.id == "moss_image" }.label)?.id)
        assertEquals("a name until 1.6.491", com.abrah.nightmare.MossModes.FOUR, A1111.named(all + com.abrah.nightmare.ModelCatalog.byId(com.abrah.nightmare.MossModes.FOUR)!!, "MOSS-Image SFT (4 steps)")?.id)
        assertEquals(null, A1111.named(all, "MOSS-Image SFT (99 steps)"))
        assertEquals("not installed, not offered", null, A1111.named(emptyList(), "MOSS-Image SFT (8 steps)"))
    }
}
