package com.abrah.nightmare.api

import android.content.Context
import android.graphics.Bitmap
import com.abrah.nightmare.vlm.PromptSources
import com.abrah.nightmare.vlm.VisionDescriber
import com.abrah.nightmare.vlm.VisionPrompts
import org.json.JSONObject

/**
 * ⭐ What `POST /describe` asks for (GitHub #233): [image], base64 or a `/results/<run>/<file>` of this API, and exactly one of
 * [prompt] (a free question) and [style] (what the app's Describe writes). ⚠ As [RunRequest]: a name or a value that is not known is a
 * 400 that says which, never ignored.
 */
data class DescribeRequest(
    val image: String,
    val prompt: String? = null,
    val style: VisionPrompts.Style? = null,
    val maxTokens: Int? = null,
    /** End the vision model's process after this answer, so its memory is free for the next render. */
    val unload: Boolean = false,
) {
    val ask: VisionPrompts.Ask
        get() = style?.let { s -> VisionPrompts.ask(s).let { it.copy(maxTokens = maxTokens ?: it.maxTokens) } }
            ?: VisionPrompts.question(prompt!!, maxTokens ?: MAX_TOKENS_DEFAULT)

    companion object {
        const val MAX_TOKENS_DEFAULT = 256
        const val MAX_TOKENS = 1024

        /** The picture's tokens (`VisionDescriber.IMAGE_TOKENS`) and the turn's own marks. */
        private const val PICTURE_TOKENS = 1024 + 64

        fun parse(text: String): DescribeRequest {
            val o = try {
                JSONObject(text.ifBlank { "{}" })
            } catch (e: Exception) {
                throw ApiError(400, "the body is not JSON: ${e.message}")
            }
            val unknown = o.keys().asSequence().toSet() - setOf("image", "prompt", "style", "max_tokens", "unload")
            if (unknown.isNotEmpty()) throw ApiError(400, "unknown field(s): ${unknown.sorted().joinToString()}")
            fun str(k: String): String? = if (!o.has(k) || o.isNull(k)) null else
                (o.get(k) as? String ?: throw ApiError(400, "$k must be a string")).takeIf { it.isNotBlank() }
            val image = str("image") ?: throw ApiError(400, "give a picture in \"image\": base64, or a /results/ path")
            val prompt = str("prompt")
            val named = str("style")
            if ((prompt == null) == (named == null)) throw ApiError(400, "give exactly one of \"prompt\" and \"style\"")
            val style = named?.let { n ->
                VisionPrompts.Style.entries.firstOrNull { it.name.equals(n, ignoreCase = true) }
                    ?: throw ApiError(400, "style must be one of ${VisionPrompts.Style.entries.joinToString { it.name.lowercase() }}")
            }
            val most = if (!o.has("max_tokens") || o.isNull("max_tokens")) null else
                o.get("max_tokens").toString().toIntOrNull()?.takeIf { it in 1..MAX_TOKENS }
                    ?: throw ApiError(400, "max_tokens must be a whole number from 1 to $MAX_TOKENS")
            val unload = if (!o.has("unload") || o.isNull("unload")) false else
                o.get("unload") as? Boolean ?: throw ApiError(400, "unload must be true or false")
            return DescribeRequest(image, prompt, style, most, unload).also { r ->
                // ⚠ The engine would only say so after loading the model. Counted as [PromptSources.ctxFor] counts, 3 bytes a token.
                val a = r.ask
                if ((a.system.toByteArray().size + a.user.toByteArray().size) / 3 + a.maxTokens + PICTURE_TOKENS > PromptSources.CTX) {
                    throw ApiError(400, "the prompt is too long for one question about a picture. Shorten it, or ask for fewer max_tokens")
                }
            }
        }
    }
}

/** The vision model as [ApiCore.describe] uses it. */
internal interface Vision {
    /** Why it cannot answer here, or null. */
    fun missing(): String?
    fun look(photo: Bitmap, ask: VisionPrompts.Ask): String
    fun unload()
}

/** The app's own ([VisionDescriber]): Describe's two conditions, its call and its trim. */
internal class AppVision(private val ctx: Context) : Vision {
    override fun missing(): String? = when {
        !VisionDescriber.offered -> "${VisionDescriber.label} does not run on this phone"
        // ⭐ A model that reads pictures is here and its engine is not: the window's words (`chat_engine_body`).
        !VisionDescriber.canDescribe(ctx) && VisionDescriber.missingFor(ctx, picture = true) !== VisionDescriber ->
            "${VisionDescriber.source(ctx, picture = true)?.kind?.label ?: VisionDescriber.label} is here. Only the engine that runs it is missing. Download it in the app first (Models, Tools)"
        !VisionDescriber.canDescribe(ctx) -> "${VisionDescriber.label} is not installed. Download it in the app first (Models, Tools)"
        else -> null
    }

    override fun look(photo: Bitmap, ask: VisionPrompts.Ask): String = VisionDescriber.look(ctx, photo, ask)

    override fun unload() = VisionDescriber.trim()
}
