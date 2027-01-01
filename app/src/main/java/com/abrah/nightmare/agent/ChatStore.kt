package com.abrah.nightmare.agent

import android.content.Context
import com.abrah.nightmare.PickedFiles
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * ⭐⭐ **The conversation on disk** (Abraham, 2027-01-01: after Android closed the app everything is still there, words and pictures, until he
 * clears it). One file beside the Chat's own flow, written whole through a temporary one. ⚠ On the phone only: nothing here is sent or shared.
 *
 * - The pictures stay where the chat wrote them (`agent/`); a line whose picture is gone is left out.
 * - A file that does not read gives an empty chat and is set aside, never a crash. What it names is not swept.
 */
class ChatStore(ctx: Context) {
    private val dir = File(ctx.filesDir, PickedFiles.CHAT)
    private val pictures = File(ctx.filesDir, "agent")
    private val file = File(dir, "talk.json")
    /** ⚠ `.json` in both names: [PickedFiles.sweep] reads what they name. */
    private val damaged = File(dir, "talk.damaged.json")
    private var newest = 0L

    class Kept(
        val items: List<ChatItem>,
        /** What the model was sent and answered, without the first message, which is made anew ([Agent]). */
        val history: JSONArray,
        val attachments: Map<String, String> = emptyMap(),
        val mode: AgentMode? = null,
        val draft: String = "",
        val attached: String? = null,
    ) {
        val isEmpty get() = items.isEmpty() && history.length() == 0 && draft.isEmpty() && attached == null
    }

    /** ⚠ Blocking, and called where the chat is made, so nothing can be said before what was said is there. */
    fun read(): Kept? {
        if (!file.isFile) return null
        return try {
            ofJson(JSONObject(file.readText()))
        } catch (e: Exception) {
            android.util.Log.w("Agent", "the kept chat does not read, set aside: $e")
            runCatching { Files.move(file.toPath(), damaged.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            null
        }
    }

    /** ⭐ Writes [kept] as the [n]th state of the chat, or deletes it when it is empty. ⚠ Blocking; an older state that comes late is dropped. */
    @Synchronized
    fun put(n: Long, kept: () -> Kept) {
        if (n < newest) return
        val now = kept()
        if (now.isEmpty) { file.delete(); newest = n; return }
        dir.mkdirs()
        val tmp = File(dir, "talk.json.${System.nanoTime()}.tmp")
        try {
            tmp.writeText(toJson(now).toString())
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            // ⚠ Only now: after a write that failed, an older state is better than none.
            newest = n
        } finally {
            tmp.delete()
        }
    }

    /** ⭐ Clear chat: the words, every picture the chat showed and the flows behind them. ⚠ The Chat's own flow stays. */
    @Synchronized
    fun clear(n: Long) {
        newest = maxOf(newest, n)
        file.delete()
        damaged.delete()
        flows().forEach { it.delete() }
        pictures.listFiles().orEmpty().forEach { runCatching { it.deleteRecursively() } }
    }

    /** ⭐ At the start: what neither the kept chat [kept] nor one set aside names any more. */
    @Synchronized
    fun sweep(kept: Kept?) {
        val text = listOf(file, damaged).filter { it.isFile }.joinToString("\n") { f ->
            // ⚠ One that cannot be read may name anything.
            runCatching { f.readText() }.getOrElse { return }
        }
        for (f in pictures.listFiles().orEmpty()) {
            val each = if (f.isDirectory && f.name == "results") f.listFiles().orEmpty().toList() else listOf(f)
            each.filter { it.name !in text }.forEach { runCatching { it.deleteRecursively() } }
        }
        if (damaged.isFile) return
        val named = kept?.items.orEmpty().filterIsInstance<ChatItem.Picture>().mapTo(HashSet()) { flowName(it.path) + ".json" }
        flows().filter { it.name !in named }.forEach { it.delete() }
    }

    private fun flows() = dir.listFiles().orEmpty().filter { it.isFile && it.name.startsWith(FLOW) }

    companion object {
        private const val FLOW = "made_"

        /** ⭐ The name, beside the chat, of the flow that made the picture at [path]. ⚠ With its folder: every run's pictures are named alike. */
        fun flowName(path: String): String = FLOW + File(path).let { "${it.parentFile?.name.orEmpty()}_${it.nameWithoutExtension}" }

        internal fun toJson(k: Kept): JSONObject = JSONObject().put("v", 1)
            .put("items", JSONArray(k.items.map(::lineToJson)))
            .put("history", k.history)
            .put("attachments", JSONObject(k.attachments))
            .putOpt("mode", k.mode?.name)
            .put("draft", k.draft)
            .putOpt("attached", k.attached)

        internal fun ofJson(o: JSONObject): Kept {
            val lines = o.getJSONArray("items")
            val files = o.optJSONObject("attachments")
            return Kept(
                (0 until lines.length()).mapNotNull { lineOfJson(lines.getJSONObject(it)) },
                o.getJSONArray("history"),
                files?.keys()?.asSequence()?.associateWith { files.getString(it) }.orEmpty(),
                AgentMode.entries.firstOrNull { it.name == o.optString("mode") },
                o.optString("draft"),
                o.text("attached")?.takeIf { File(it).isFile },
            )
        }

        private fun lineToJson(i: ChatItem): JSONObject = when (i) {
            is ChatItem.User -> JSONObject().put("is", "user").put("text", i.text)
            is ChatItem.Assistant -> JSONObject().put("is", "assistant").put("text", i.text)
            is ChatItem.Tool -> JSONObject().put("is", "tool").put("name", i.name).put("summary", i.summary).put("ok", i.ok)
            is ChatItem.Picture -> JSONObject().put("is", "picture").put("path", i.path).putOpt("clip", i.clip).putOpt("node", i.node).putOpt("image", i.image)
            is ChatItem.Took -> JSONObject().put("is", "took").put("ms", i.ms).putOpt("without", i.withoutMs).put("pictures", i.pictures).put("clips", i.clips)
                .put("log", i.log).putOpt("runs", i.runs)
            is ChatItem.Error -> JSONObject().put("is", "error").put("text", i.text).putOpt("log", i.log)
            is ChatItem.Ask -> JSONObject().put("is", "ask").put("id", i.id).put("question", i.question).put("options", JSONArray(i.options)).putOpt("answer", i.answer)
            is ChatItem.Log -> JSONObject().put("is", "log").put("lines", JSONArray(i.lines))
        }

        /** Null: a picture that is gone, or a kind of line this version does not know. */
        private fun lineOfJson(o: JSONObject): ChatItem? = when (o.getString("is")) {
            "user" -> ChatItem.User(o.getString("text"))
            "assistant" -> ChatItem.Assistant(o.getString("text"))
            "tool" -> ChatItem.Tool(o.getString("name"), o.getString("summary"), o.getBoolean("ok"))
            // ⚠ A clip's file is in the cache and may be gone: its still stays.
            "picture" -> ChatItem.Picture(o.getString("path"), o.text("clip")?.takeIf { File(it).isFile }, o.text("node"), o.text("image")).takeIf { File(it.path).isFile }
            "took" -> ChatItem.Took(o.getLong("ms"), if (o.has("without")) o.getLong("without") else null, o.getInt("pictures"), o.getInt("clips"), o.getString("log"), o.text("runs"))
            "error" -> ChatItem.Error(o.getString("text"), o.text("log"))
            // ⚠ Nobody waits for the answer any more: a question left open is answered Cancel, its last button.
            "ask" -> o.getJSONArray("options").strings().let { all -> ChatItem.Ask(o.getInt("id"), o.getString("question"), all, if (o.has("answer")) o.getInt("answer") else all.lastIndex) }
            "log" -> ChatItem.Log(o.getJSONArray("lines").strings())
            else -> null
        }

        private fun JSONObject.text(key: String): String? = if (has(key) && !isNull(key)) getString(key) else null
        private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }
    }
}
