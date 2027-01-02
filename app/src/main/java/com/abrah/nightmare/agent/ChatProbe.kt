package com.abrah.nightmare.agent

import android.app.ActivityManager
import android.content.Context
import com.abrah.nightmare.BuildConfig
import com.abrah.nightmare.RunLock
import com.abrah.nightmare.vlm.EngineTry
import com.abrah.nightmare.vlm.PhoneChat
import com.abrah.nightmare.vlm.VisionDescriber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * ⚠ Harness only (`chat_probe`): the Chat on the phone's model, timed through [PhoneChatModel] itself, so its instruction, tools, context
 * and memory rule are the Chat's own. One answer per request, up to its tool call; no tool runs and no canvas is touched.
 */
internal object ChatProbe {
    internal const val BUSY = "only through OpService, and not while a run or another job holds the app"

    /** `<file>|<MB>`: the requests, and the free memory a load needs. */
    data class Job(val file: String, val needMb: Long)

    fun job(arg: String?): Job? {
        val parts = arg.orEmpty().split('|').map { it.trim() }
        val need = if (parts.size == 1) 0L else parts[1].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        return parts[0].takeIf { it.isNotEmpty() && parts.size <= 2 }?.let { Job(it, need) }
    }

    /** ⭐ Pure: a list of chats, each its messages without the instruction, the person's or a tool's last. Null: not that. */
    fun requests(text: String): List<JSONArray>? = runCatching {
        val all = JSONArray(text)
        (0 until all.length()).map { i ->
            all.getJSONArray(i).also { chat ->
                val roles = (0 until chat.length()).map { chat.getJSONObject(it).getString("role") }
                require(roles.isNotEmpty() && roles.first() == "user" && roles.last() in setOf("user", "tool") && "system" !in roles)
            }
        }.ifEmpty { null }
    }.getOrNull()

    /** [lowest]: runs its block and gives the phone's lowest free memory meanwhile. A cancel stops the answer, as the Chat's Stop does. */
    suspend fun run(
        ctx: Context, job: Job, requests: List<JSONArray>, lowest: (() -> JSONObject) -> Pair<JSONObject, Long>, say: (String, Boolean) -> Unit,
    ) {
        if (!PhoneChat.isInstalled(ctx)) return say("chat_probe: the Chat's model is not installed", true)
        if (VisionDescriber.modelOverride != null || VisionDescriber.devicesOverride != null || VisionDescriber.matrixOffOverride) {
            return say("chat_probe: the harness has a model or a route pinned. Put it back first", true)
        }
        // ⚠ Beside a render both times are wrong, and `run_cancel` would cut that picture. HarnessEntry's own run holds the lock too.
        RunLock.heldBy?.let { return say("chat_probe: $BUSY (held by $it)", true) }
        var failed = 0
        try {
            // ⚠ The first request pays the load, whatever was loaded before; and the file's check is no part of its time.
            VisionDescriber.release(ctx)
            try {
                stoppable({}) { stopped -> PhoneChat.check(ctx, isCancelled = stopped) }
            } catch (e: IOException) {
                // ⚠ The check has deleted the damaged file, as it does for the Chat.
                return say("chat_probe: FAILED ${e.message}", true)
            }
            val free = freeMb(ctx)
            if (free < job.needMb) return say("chat_probe: $free MB free, under ${job.needMb}: not loaded", true)
            say("  chat free before the load $free MB" + if (BuildConfig.ENGINE_TRY && EngineTry.folder != null) ", trial engine" else "", false)
            val system = AgentTools.systemPrompt(ctx, ctx.resources.configuration.locales[0].displayLanguage)
            val tools = AgentTools.toolList()
            for ((i, chat) in requests.withIndex()) {
                RunLock.heldBy?.let { return say("chat_probe: stopped after $i of ${requests.size}, $BUSY (held by $it)", true) }
                val messages = JSONArray().put(JSONObject().put("role", "system").put("content", system))
                for (m in 0 until chat.length()) messages.put(chat.get(m))
                var model: PhoneChatModel? = null
                val at = "  chat ${i + 1} of ${requests.size}"
                try {
                    val (timed, low) = stoppable({ model?.abort() }) { stopped ->
                        lowest {
                            // ⚠ Timed in here: [lowest] waits for its sampler at the end.
                            val t = System.nanoTime()
                            val answer = PhoneChatModel(ctx, stopped).also { model = it }.complete(messages, tools)
                            JSONObject().put("answer", answer).put("ms", (System.nanoTime() - t) / 1_000_000)
                        }
                    }
                    val answer = timed.getJSONObject("answer")
                    val calls = (0 until (answer.optJSONArray("tool_calls")?.length() ?: 0)).map { answer.getJSONArray("tool_calls").getJSONObject(it) }
                    // ⚠ A call cut off or badly written is no success, and it reads as a call without arguments ([QwenChat.parse]).
                    val broken = calls.count { it.has(QwenChat.REFUSED) }
                    say("$at ${timed.getLong("ms")} ms, ${chat.length()} messages, ${calls.size} calls, $broken broken, lowest free ${low shr 20} MB", broken > 0)
                    val said = (if (answer.isNull("content")) "" else answer.optString("content")) +
                        calls.joinToString("") { "\n" + (if (it.has(QwenChat.REFUSED)) "BROKEN " else "") + it.getJSONObject("function") }
                    said.trim().chunked(900).forEach { say("  | $it", false) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    say("$at FAILED ${e.message ?: e.javaClass.simpleName}", true)
                }
            }
            say("chat_probe: done" + if (failed > 0) ", $failed failed" else "", failed > 0)
        } finally {
            // ⚠ Also after a cancel: ~3 GB would stay loaded for 90 s. Under an answer that is ending it goes right after it.
            VisionDescriber.trim()
        }
    }

    /** ⭐ [block] blocks its thread; a cancel of the op reaches it through `stopped` and [onStop]. */
    private suspend fun <T> stoppable(onStop: () -> Unit, block: (stopped: () -> Boolean) -> T): T = coroutineScope {
        ensureActive()
        // ⚠ Its failure as a value: thrown inside a cancelled job, "cancelled" from the Chat would hide the cancel itself.
        val work = async(Dispatchers.IO) { runCatching { block { !isActive } } }
        try {
            work.await().getOrThrow()
        } catch (e: CancellationException) {
            onStop()
            throw e
        }
    }

    private fun freeMb(ctx: Context): Long = ActivityManager.MemoryInfo()
        .also { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }.availMem shr 20
}
