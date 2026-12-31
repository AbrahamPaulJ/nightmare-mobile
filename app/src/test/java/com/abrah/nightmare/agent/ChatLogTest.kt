package com.abrah.nightmare.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The time under an answer and the log beside it (Abraham, 2026-12-31): what counts, and what is never written down. */
@RunWith(RobolectricTestRunner::class)
class ChatLogTest {
    private var now = 5_000L
    private val meter = ChatMeter { now }
    private val secrets = listOf("sk-or-v1-secret", "192.0.2.7", "a lighthouse at dusk", "/data/user/0/", "/home/me/")

    /** What the phone's engine 5 says of an answer. */
    private val said = """{"engine":5,"model":"qwen35 4B Q4_0","ctx":16384,"keeps":true,"prompt":2808,"kept":2700,"read_ms":400,"first_ms":450,"written":60,"write_ms":5000,"saves":2,"saves_bytes":104857600,"load_ms":5000,"sessions":"HTP0:0,HTP0:1"}"""

    private fun tool(name: String) = JSONObject().put("function", JSONObject().put("name", name))
    private val box = object : ToolBox {
        override val specs = JSONArray(listOf(tool("run"), tool("new_flow")))
        override fun call(name: String, args: JSONObject): ToolResult {
            if (name == "run") { now += 13_000; return ToolResult(JSONObject(), listOf("/data/user/0/a.png")) }
            now += 200
            meter.waiting { now += 60_000 }
            return ToolResult(JSONObject().put("error", "could not open /data/user/0/x"))
        }
    }

    private fun request(model: ChatModel, provider: Provider, id: String): ChatItem.Took {
        meter.start()
        val (m, t) = meter.of(model) to meter.of(box)
        m.complete(JSONArray(), t.specs)
        t.call("new_flow", JSONObject().put("prompt", secrets[2]))
        t.call("run", JSONObject())
        runCatching { t.call(secrets[2], JSONObject()) }
        m.complete(JSONArray(), t.specs)
        return meter.took(ChatLog.head("1.6.501", "SM8750 · HTP v79", 6_000_000_000, 11_700_000_000, provider, id, "Qwen3.5 4B · Qwen3.5-4B-Q4_0.gguf · vlm-engine-5"))
    }

    private fun phone() = request(object : ChatModel {
        override val cost = StepCost.ofEngine(said)
        override fun complete(messages: JSONArray, tools: JSONArray) = JSONObject().also { now += 10_450 }
    }, Provider.PHONE, "")

    @Test
    fun thePersonsOwnAnswerIsNotCountedAndTheRunIsThePicturesPart() {
        val took = phone()
        // Two answers of 10.45 s, one Run of 13 s, two calls of 0.2 s; the 120 s of waiting are nobody's.
        assertEquals(34_300L, took.ms)
        assertEquals(21_300L, took.withoutMs)
        assertEquals(1, took.pictures)
        now += 1_000
        meter.start()
        assertNull("no picture, no second time", meter.took(emptyList()).withoutMs)
    }

    /** ⭐ The Run's own lines travel beside the numbers, for the window's tick; a request with no picture has none. */
    @Test
    fun theRunsLinesStandBesideTheLog() {
        fun of(shared: List<String>): ChatItem.Took {
            meter.start()
            meter.of(object : ToolBox {
                override val specs = JSONArray(listOf(tool("run")))
                override fun call(name: String, args: JSONObject) =
                    ToolResult(JSONObject(), if (shared.isEmpty()) emptyList() else listOf("/data/user/0/a.png"), shared = shared)
            }).call("run", JSONObject())
            return meter.took(emptyList())
        }
        val took = of(listOf("prompt: ran 0ms", "sampler: ran 9.1s"))
        assertEquals("run:\nprompt: ran 0ms\nsampler: ran 9.1s", took.runs)
        assertTrue("sampler" !in took.log)
        assertNull(of(emptyList()).runs)
    }

    @Test
    fun theLogSaysWhatEachStepCost() {
        val log = phone().log
        println(log)
        for (s in listOf(
            "1.6.501", "SM8750 · HTP v79", "6.0 GB free of 11.7 GB", "Qwen3.5-4B-Q4_0.gguf", "qwen35 4B Q4_0", "context 16384 tokens", "NPU sessions HTP0:0,HTP0:1",
            "load 5.0 s", "prompt 2808 tokens, 2700 kept, 108 read", "prefill 0.4 s, 270.0 tokens/s", "first token after 5.5 s", "wrote 60 tokens", "decode 5.0 s, 12.0 tokens/s",
            "tool run 13.0 s, 1 made", "tool new_flow 0.2 s, refused or failed", "pictures: 13.0 s", "whole request: 34.3 s",
        )) assertTrue("$s in\n$log", s in log)
    }

    /** ⚠⚠ Shared with strangers: no key, no address, no word of the conversation, no path; also from a provider, and where a tool's name is made up. */
    @Test
    fun nothingPrivateIsInIt() {
        val own = request(object : ChatModel {
            override val cost = StepCost.ofUsage(JSONObject("""{"prompt_tokens":900,"completion_tokens":40,"prompt_tokens_details":{"cached_tokens":800}}"""))
            override fun complete(messages: JSONArray, tools: JSONArray) = JSONObject().also { now += 700 }
        }, Provider.CUSTOM, "/home/me/models/qwen.gguf").log
        for (log in listOf(phone().log, own)) for (s in secrets) assertFalse("$s in\n$log", s in log)
        assertTrue(own, "qwen.gguf · own server" in own && "900 tokens, 800 kept, 100 read" in own && "wrote 40 tokens" in own && "(no such tool)" in own)
        assertFalse("times nobody told are not made up", "prefill" in own || "decode" in own)
    }

    @Test
    fun anEngineThatTellsNothingLeavesOnlyTheTimes() {
        assertNull(StepCost.ofEngine(null))
        assertNull(StepCost.ofEngine("{}"))
        val c = StepCost.ofEngine("""{"first_ms":3100,"write_ms":5100,"load_ms":0,"sessions":"HTP0"}""")!!
        assertNull(c.prompt)
        assertEquals(3_100L, c.firstMs)
        // ⚠ Engine 4 counts no tokens: the log says the times it has, and neither a kept nor a zero that nobody measured.
        val log = request(object : ChatModel {
            override val cost = c
            override fun complete(messages: JSONArray, tools: JSONArray) = JSONObject().also { now += 8_200 }
        }, Provider.PHONE, "").log
        assertTrue(log, "first token after 3.1 s" in log && "decode 5.1 s" in log)
        for (word in listOf("kept", "prefill", "tokens", "load ", "NaN", " 0 ")) assertFalse("$word in $log", word in log)
    }
}
