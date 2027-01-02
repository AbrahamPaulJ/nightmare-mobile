package com.abrah.nightmare.agent

import android.content.Context
import com.abrah.nightmare.R
import com.abrah.nightmare.vlm.PhoneChat
import com.abrah.nightmare.vlm.PromptModelLog
import com.abrah.nightmare.vlm.VlmEnded
import com.abrah.nightmare.vlm.VisionDescriber
import com.abrah.nightmare.vlm.VisionPrompts
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.CancellationException

/**
 * ⭐⭐ [Provider.PHONE]: the agent's turn answered by [PhoneChat] on this phone, no key and nothing sent. [QwenChat] writes the messages as the
 * model reads them and its answer as a provider's.
 * ⭐ Memory is Enhance's rule: short of it the checkpoint goes out first, a render refuses ([VisionDescriber.chat]), and a Run ends this
 * model's process before it starts. ⚠ Blocking, IO, as [LlmClient].
 */
class PhoneChatModel(private val ctx: Context, private val stopped: () -> Boolean) : ChatModel {

    /**
     * ⭐ The answer before this one, in the same turn, held a call that was not whole ([QwenChat.broken]): the model was told and tries once
     * more. The second time the person is told, or it could go on like that for the turn's twelve steps.
     */
    private var brokenBefore = false

    /** The question under way, for [abort]. */
    @Volatile private var asked: Int? = null

    @Volatile override var cost: StepCost? = null
        private set

    @Volatile override var facts: String? = null
        private set

    /** ⚠ The answer is written into the same room. */
    override val window get() = CONTEXT - REPLY_TOKENS

    /** ⭐ As it is sent: [QwenChat.render] leaves old tool answers out. */
    override fun tokens(messages: JSONArray, tools: JSONArray): Int = QwenChat.render(messages, tools).let { tokensOf(it.system) + tokensOf(it.user) }

    override fun abort() { asked?.let(VisionDescriber::cancel) }

    override fun complete(messages: JSONArray, tools: JSONArray): JSONObject {
        val turn = QwenChat.render(messages, tools)
        val ask = VisionPrompts.Ask(turn.system, turn.user, REPLY_TOKENS, ctx = CONTEXT, keep = true)
        cost = null
        facts = null
        val raw = try {
            PhoneChat.check(ctx, isCancelled = stopped)
            VisionDescriber.chat(ctx, PhoneChat.source(ctx), ask, stats = { cost = StepCost.ofEngine(it) }) { n ->
                asked = n
                // ⚠ A Stop pressed before the question had its number.
                if (stopped()) VisionDescriber.cancel(n)
            }.also { facts = VisionDescriber.lastLog(chat = true) }
        } catch (e: CancellationException) {
            throw LlmError("cancelled")
        } catch (e: com.abrah.nightmare.ModelInstaller.Cancelled) {
            throw LlmError("cancelled")
        } catch (e: IOException) {
            val why = e.message.orEmpty()
            facts = PromptModelLog.of(e)
            throw LlmError(when {
                why.startsWith(TOO_LONG) -> ctx.getString(R.string.chat_phone_full)
                // ⚠ [PhoneChat.check] deletes a damaged file itself: its own sentence says why.
                DAMAGED in why -> why
                // Deleted in Models while it answered: the engine's words are a file's path.
                !PhoneChat.isInstalled(ctx) -> ctx.getString(R.string.chat_needs_title)
                // ⚠ Memory is named only when Android says it was memory (TG-099).
                why == VisionDescriber.PROCESS_ENDED -> ctx.getString(when {
                    (e as? VlmEnded)?.exit?.memory == true -> R.string.chat_phone_ended
                    (e as? VlmEnded)?.nowhere == true -> R.string.chat_phone_nowhere
                    else -> R.string.chat_phone_stopped
                })
                else -> why
            }, tooLong = why.startsWith(TOO_LONG))
        } finally {
            asked = null
        }
        if (messages.optJSONObject(messages.length() - 1)?.optString("role") == "user") brokenBefore = false
        return QwenChat.parse(raw, tools, firstId = callsIn(messages)).also {
            val broken = QwenChat.broken(it)
            if (broken && brokenBefore) throw LlmError(ctx.getString(R.string.chat_phone_cut))
            brokenBefore = broken
        }
    }

    /** ⚠ Every call's id is its own: a provider's rule, and what the history is matched by. ⚠ After the highest one, not their number: the oldest turns may be left out ([Agent]). */
    private fun callsIn(messages: JSONArray): Int =
        (0 until messages.length()).mapNotNull { messages.getJSONObject(it).optJSONArray("tool_calls") }
            .flatMap { calls -> (0 until calls.length()).map { calls.getJSONObject(it).optString("id") } }
            .let { ids -> maxOf(ids.size, ids.maxOfOrNull { it.removePrefix("phone_").toIntOrNull()?.plus(1) ?: 0 } ?: 0) }

    companion object {
        /** ⭐ The PC test's: its longest finished answers fit, and one that runs on ends here. */
        internal const val REPLY_TOKENS = 512

        /** ⭐ The instruction and the tools alone are about 2,700 tokens; one size for every turn, or each would load the model again. */
        internal const val CONTEXT = 16_384

        /** The engine's words for a text longer than its context (`engines/vlm/nmvlm.cpp`). */
        private const val TOO_LONG = "the prompt is "

        /** [PhoneChat.check]'s. */
        private const val DAMAGED = "SHA-256"
    }
}
