package com.abrah.nightmare.vlm

import android.content.Context
import com.abrah.nightmare.R
import org.json.JSONArray
import org.json.JSONObject

/**
 * ⭐ The ways Describe and Enhance write, each with prompts of its own (the user, 2026-12-29, `docs/FLORENCE.md` §7): what is told
 * the model for tags is no use for sentences. [label]: the app's own prompt by name; [title]: the window with all of them.
 */
enum class PromptKind(val label: Int, val title: Int) {
    ENHANCE_PROSE(R.string.describe_vlm_prose, R.string.prompts_for_sentences),
    ENHANCE_TAGS(R.string.describe_tags, R.string.prompts_for_tags),
    ENHANCE_MOSS(R.string.prompts_moss, R.string.prompts_for_moss),
    ENHANCE_H3(R.string.prompts_h3, R.string.prompts_for_h3),
    DESCRIBE_PROSE(R.string.describe_vlm_prose, R.string.prompts_for_sentences),
    DESCRIBE_TAGS(R.string.describe_tags, R.string.prompts_for_tags),
    DESCRIBE_LAYOUT(R.string.layout_tab, R.string.prompts_for_layout),
    DESCRIBE_FLAWS(R.string.prompts_flaws, R.string.prompts_for_flaws),
    ;

    /** ⚠ The app's own text is read here and never stored, so a better one in a later version reaches everyone. */
    val builtIn: String
        get() = when (this) {
            ENHANCE_PROSE -> PromptEnhance.builtIn(PromptEnhance.Instructions.PROSE)
            ENHANCE_TAGS -> PromptEnhance.builtIn(PromptEnhance.Instructions.TAGS)
            ENHANCE_MOSS -> PromptEnhance.builtIn(PromptEnhance.Instructions.MOSS)
            ENHANCE_H3 -> PromptEnhance.builtIn(PromptEnhance.Instructions.H3)
            DESCRIBE_PROSE -> VisionPrompts.ask(VisionPrompts.Style.PROSE).user
            DESCRIBE_TAGS -> VisionPrompts.ask(VisionPrompts.Style.TAGS).user
            DESCRIBE_LAYOUT -> VisionPrompts.ask(VisionPrompts.Style.LAYOUT).user
            DESCRIBE_FLAWS -> VisionPrompts.ask(VisionPrompts.Style.FLAWS).user
        }
}

/**
 * ⭐ What Enhance is asked to do WITH the flow's picture (the user, 2026-12-29: "the enhancer has to do a VLM pass on the input img",
 * for "replace Makima with Lloyd from Spy Family"). The three want different answers: [INPAINT] who stands in the painted part, their
 * pose and a few words of the scene; [IMAGE] the whole scene; [EDIT] a sentence that says what to change.
 */
enum class PromptScene(val label: Int) {
    INPAINT(R.string.prompt_scene_inpaint), IMAGE(R.string.prompt_scene_image), EDIT(R.string.prompt_scene_edit);

    /**
     * ⚠ THE PLACE for the app's own text per scene and way of writing. Null: not written yet, and the way's plain text runs. nm-speed's
     * test on the PC (`LocalDream/charswap-1229`) decides the words, and whether a character's looks come from a table; no text goes in
     * here that it has not passed.
     */
    fun rules(kind: PromptKind): String? = null
}

/**
 * ⭐ Where a default is chosen: the way of writing, and the [scene] when Enhance looks at a picture. The person's prompts are ONE list per
 * [kind]; which of them runs, and which of the app's own stands first, is per slot: a prompt for a swap in Inpaint is none for a new picture.
 */
data class PromptSlot(val kind: PromptKind, val scene: PromptScene? = null) {
    val builtIn: String get() = scene?.rules(kind) ?: kind.builtIn

    /** The app's own by name: "Tags", or "Tags, Inpaint". */
    fun label(ctx: Context): String = ctx.getString(kind.label).let { if (scene == null) it else it + ", " + ctx.getString(scene.label) }
}

/** A prompt of the person's own. */
data class SavedPrompt(val id: String, val name: String, val text: String)

/** ⭐ The person's own prompts and which one is the default, per [PromptKind]. The app's own is no item: "no default" means it. */
internal object PromptStore {
    private const val PREFS = "vlm"
    private const val KEY = "prompts:"

    /** Where the one changed text per family was kept up to 1.6.493. */
    private const val OLD = "enhance_text:"

    /** [defaults]: the item each slot runs, by [name]; one that is not there runs the app's own. */
    private data class Shelf(val defaults: Map<String, String>, val items: List<SavedPrompt>)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun key(kind: PromptKind) = KEY + kind.name.lowercase()

    private fun read(ctx: Context, kind: PromptKind): Shelf {
        val p = prefs(ctx)
        val kept = p.getString(key(kind), null)?.let { s ->
            runCatching {
                val o = JSONObject(s)
                val a = o.getJSONArray("items")
                val items = (0 until a.length()).map { i -> a.getJSONObject(i).let { SavedPrompt(it.getString("id"), it.getString("name"), it.getString("text")) } }
                val d = o.getJSONObject("defaults")
                Shelf(d.keys().asSequence().associateWith { d.getString(it) }.filterValues { id -> items.any { it.id == id } }, items)
            }.getOrNull()
        } ?: Shelf(emptyMap(), emptyList())
        // ⭐ What the person had changed before there was a list becomes the first of it, and stays what runs.
        val oldKey = OLD + kind.name.lowercase().removePrefix("enhance_")
        val old = if (kind.name.startsWith("ENHANCE")) p.getString(oldKey, null) else null
        if (old == null) return kept
        val moved = if (old.isBlank()) kept else SavedPrompt(newId(), freeName(ctx, kept.items), old).let { Shelf(kept.defaults + (name(null) to it.id), kept.items + it) }
        write(ctx, kind, moved)
        p.edit().remove(oldKey).apply()
        return moved
    }

    private fun write(ctx: Context, kind: PromptKind, s: Shelf) {
        val items = JSONArray(s.items.map { JSONObject().put("id", it.id).put("name", it.name).put("text", it.text) })
        prefs(ctx).edit().apply {
            if (s.items.isEmpty()) remove(key(kind)) else putString(key(kind), JSONObject().put("defaults", JSONObject(s.defaults)).put("items", items).toString())
        }.apply()
    }

    private fun name(scene: PromptScene?) = scene?.name?.lowercase() ?: "plain"

    private fun newId() = java.util.UUID.randomUUID().toString()

    /** "My prompt", then "My prompt 2". */
    private fun freeName(ctx: Context, items: List<SavedPrompt>): String {
        val base = ctx.getString(R.string.prompts_mine)
        return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { n -> items.none { it.name == n } }
    }

    fun freeName(ctx: Context, kind: PromptKind): String = freeName(ctx, items(ctx, kind))

    fun items(ctx: Context, kind: PromptKind): List<SavedPrompt> = read(ctx, kind).items

    /** The default, or null while it is the app's own. */
    fun default(ctx: Context, slot: PromptSlot): SavedPrompt? = read(ctx, slot.kind).let { s -> s.items.firstOrNull { it.id == s.defaults[name(slot.scene)] } }

    /** ⭐ What the model is told in place of [PromptSlot.builtIn], or null for that one. */
    fun own(ctx: Context, slot: PromptSlot): String? = default(ctx, slot)?.text?.takeIf { it.isNotBlank() }

    private fun Shelf.with(slot: PromptSlot, id: String?) = copy(defaults = if (id == null) defaults - name(slot.scene) else defaults + (name(slot.scene) to id))

    /** [id] null: the app's own. */
    fun setDefault(ctx: Context, slot: PromptSlot, id: String?) = write(ctx, slot.kind, read(ctx, slot.kind).with(slot, id))

    /** Adds one ([id] null) or changes it in its place, and makes it [slot]'s default or takes that from it. */
    fun save(ctx: Context, slot: PromptSlot, id: String?, name: String, text: String, default: Boolean): SavedPrompt {
        val s = read(ctx, slot.kind)
        val one = SavedPrompt(id ?: newId(), name.trim().ifEmpty { freeName(ctx, s.items) }, text)
        val next = s.copy(items = if (s.items.any { it.id == one.id }) s.items.map { if (it.id == one.id) one else it } else s.items + one)
        val was = s.defaults[name(slot.scene)] == one.id
        write(ctx, slot.kind, if (default) next.with(slot, one.id) else if (was) next.with(slot, null) else next)
        return one
    }

    /** ⚠ In every slot that ran it the app's own runs again. */
    fun delete(ctx: Context, kind: PromptKind, id: String) =
        write(ctx, kind, read(ctx, kind).let { s -> Shelf(s.defaults.filterValues { it != id }, s.items.filter { it.id != id }) })

    /** ⭐ Typed over the default in the window: kept letter by letter. The app's own is never changed, it starts one of the person's own. */
    fun type(ctx: Context, slot: PromptSlot, text: String): SavedPrompt {
        val d = default(ctx, slot)
        return save(ctx, slot, d?.id, d?.name.orEmpty(), text, default = true)
    }

    /**
     * ⭐ The window is left ([before]: the default when it opened). An emptied prompt gets its text back, and one that began there and
     * ended empty, or as the app's own again, is no prompt of the person's own.
     */
    fun settle(ctx: Context, slot: PromptSlot, before: SavedPrompt?) {
        val now = default(ctx, slot) ?: return
        val began = before?.id != now.id
        if (began && (now.text.isBlank() || now.text.trim() == slot.builtIn.trim())) delete(ctx, slot.kind, now.id)
        else if (!began && now.text.isBlank()) save(ctx, slot, now.id, now.name, before!!.text, default = true)
    }
}
