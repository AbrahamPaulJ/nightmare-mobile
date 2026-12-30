package com.abrah.nightmare

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.ServerSocket
import java.security.MessageDigest

/** ⭐ Hugging Face for the dice's lists ([PromptLists]), on this machine: set as the download mirror, so the mirror setting is tested with it. */
class PromptListServer(private val ctx: Context) {
    /** By file name. */
    val files = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
    val asked: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    /** ⚠ Held back until opened: a download seen while it runs. */
    @Volatile var gate = java.util.concurrent.CountDownLatch(0)
    private val server = ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress())

    init {
        Prefs.setDownloadBase(ctx, "http://127.0.0.1:${server.localPort}/")
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                Thread { runCatching { serve(s) } }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun serve(s: java.net.Socket) = s.use {
        val reader = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val path = reader.readLine().split(' ')[1]
        while (reader.readLine().orEmpty().isNotEmpty()) Unit
        val name = path.substringAfterLast('/')
        asked += name
        if (name != "index.json") gate.await()
        val body = files[name]
        val out = s.getOutputStream()
        out.write("HTTP/1.1 ${if (body == null) "404 Not Found" else "200 OK"}\r\nContent-Length: ${body?.size ?: 0}\r\nConnection: close\r\n\r\n".toByteArray())
        if (body != null) out.write(body)
        out.flush()
    }

    /** Hosts [family]'s list [version] with the prompts [ids] and names it in the index; [change] is the index's line. */
    fun host(family: String, version: Int, vararg ids: String, change: JSONObject.() -> Unit = {}) {
        val name = "$family-$version.json"
        val body = pack(family, version, *ids).toByteArray()
        files[name] = body
        val line = JSONObject().put("family", family).put("name", PromptPacks.labelOf(family)).put("version", version).put("count", ids.size)
            .put("bytes", body.size).put("sha256", sha(body)).put("url", Prefs.HF_ORIGIN + "AbrahamPJ/nightmare-prompts/resolve/main/$name").apply(change)
        val old = files["index.json"]?.let { JSONObject(String(it)).getJSONArray("lists") } ?: JSONArray()
        val lists = JSONArray((0 until old.length()).map { old.getJSONObject(it) }.filter { it.getString("family") != family } + line)
        files["index.json"] = JSONObject().put("format", 1).put("lists", lists).toString().toByteArray()
    }

    fun close() {
        gate.countDown()
        server.close()
        Prefs.setDownloadBase(ctx, Prefs.HF_ORIGIN)
    }

    companion object {
        fun pack(family: String, version: Int, vararg ids: String): String = JSONObject()
            .put("format", 1).put("family", family).put("version", version).put("count", ids.size)
            .put("sources", JSONArray().put(JSONObject().put("name", "x")))
            .put("prompts", JSONArray(ids.map { JSONObject().put("id", it).put("text", "text $it").put("from", 0) })).toString()

        fun sha(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

        /** Nothing on the phone, in memory or in the settings. */
        fun wipe(ctx: Context) {
            PromptPacks.forget()
            java.io.File(ctx.filesDir, "prompts").deleteRecursively()
            ctx.getSharedPreferences("prompt_packs", 0).edit().clear().commit()
        }
    }
}
