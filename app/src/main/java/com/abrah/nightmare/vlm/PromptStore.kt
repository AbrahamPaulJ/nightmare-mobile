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
     * ⭐ The app's own text per scene and way of writing: what the picture is, what of it must stay, then the answer's usual form. Null: none
     * written. ⚠ For an ordinary rewrite, and not measured there. Not for a swap of one person for another: [IMAGE]'s gave no good one in 29
     * sentences (2026-12-29, `LocalDream/charswap-1229`), it describes the old person again. That will be code, a chain of short questions.
     */
    fun rules(kind: PromptKind): String? {
        if (kind != PromptKind.ENHANCE_PROSE && kind != PromptKind.ENHANCE_TAGS && kind != PromptKind.ENHANCE_MOSS) return null
        // ⚠ An editor reads what to change, not a description: its two ways in sentences have a form of their own.
        if (this == EDIT && kind != PromptKind.ENHANCE_TAGS) return "$picture $EDIT_RULES"
        val about = when (this) {
            INPAINT -> INPAINT_ABOUT
            IMAGE -> IMAGE_ABOUT
            EDIT -> EDIT_ABOUT
        }
        return "$picture $about\n\n${kind.builtIn}"
    }

    /** ⭐ What the picture is, in a sentence. Up to 1.6.493 it was sent in front of a person's own text unseen; now it is in it ([PromptStore]). */
    val picture: String
        get() = when (this) {
            INPAINT -> "The picture is the one being repainted: only a part of it is drawn again, the part the idea is about, and the rest stays as it is."
            IMAGE -> "The picture is what the new picture starts from."
            EDIT -> "The picture is the one being edited."
        }

    private companion object {
        const val INPAINT_ABOUT =
            "Look at the picture first. Write what shall stand in that part: the idea's new subject with its own look, in the same place, " +
                "pose, size and view as what stands there now, then a few words for the place and the light around it. Leave out the look of " +
                "what is replaced."
        const val IMAGE_ABOUT =
            "Look at it first and write the whole scene: what the idea changes as the idea " +
                "wants it, and everything the idea does not name as it is in the picture, the people, their pose, the place, the light and the style."
        const val EDIT_ABOUT =
            "Look at it first. Put what the idea changes first, then what of the picture must stay as it is."
        const val EDIT_RULES =
            "The editor sees it too and follows a sentence. Look at it first. Rewrite this idea as " +
                "a clear instruction for that editor: name what to change by where it is or what it looks like in the picture, say exactly what it " +
                "becomes, then name what must stay as it is, such as the person's face and pose, the background and the light. Quote words to " +
                "draw exactly. Plain sentences, no lists, no title, at most 80 words, and no description of the rest of the picture."
    }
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

    /** A stored list that could not be read whole is kept here before the next one is written over it. */
    private const val UNREAD = "prompts_unread:"
    private const val SWAPS = "swap_default"

    /**
     * [defaults]: the item each slot runs, by [name]. None, or [APPS]: the app's own. ⭐ Each scene stands alone: what is written for a
     * prompt without a picture does not run with one.
     * [owed]: a list from before that (up to 1.6.493), the item each scene ran, until the scene is used and gets it as its own ([carry]).
     */
    private data class Shelf(val defaults: Map<String, String>, val items: List<SavedPrompt>, val owed: Map<String, String> = emptyMap()) {
        fun runs(scene: PromptScene?): SavedPrompt? = defaults[name(scene)].let { id -> items.firstOrNull { it.id == id } }
    }

    /**
     * ⭐ [scene] is used for the first time since its picture sentence was sent unseen: the sentence goes into the person's own text, so what
     * runs is what ran before, and now they see it and can change it. A prompt other slots run too stays as it is, and the scene gets a
     * copy named after it ("Mine, Inpaint").
     */
    private fun carry(ctx: Context, s: Shelf, scene: PromptScene): Shelf {
        val slot = name(scene)
        val id = s.owed[slot] ?: return s
        val rest = s.copy(owed = s.owed - slot)
        val one = s.items.firstOrNull { it.id == id } ?: return rest.copy(defaults = rest.defaults - slot)
        if (scene.picture in one.text) return rest.copy(defaults = rest.defaults + (slot to id))
        val text = scene.picture + "\n\n" + one.text
        if ((s.defaults - slot).values.none { it == id } && rest.owed.values.none { it == id }) {
            return rest.copy(defaults = rest.defaults + (slot to id), items = s.items.map { if (it.id == id) it.copy(text = text) else it })
        }
        val copy = SavedPrompt(newId(), free(one.name + ", " + ctx.getString(scene.label), s.items), text)
        return rest.copy(defaults = rest.defaults + (slot to copy.id), items = s.items.flatMap { if (it.id == id) listOf(it, copy) else listOf(it) })
    }

    private fun owedBefore(defaults: Map<String, String>): Map<String, String> =
        PromptScene.entries.mapNotNull { sc -> (defaults[name(sc)] ?: defaults[name(null)])?.takeIf { it != APPS }?.let { name(sc) to it } }.toMap()

    private const val APPS = ""

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun key(kind: PromptKind) = KEY + kind.name.lowercase()

    private fun read(ctx: Context, kind: PromptKind): Shelf {
        val p = prefs(ctx)
        val kept = parse(p.getString(key(kind), null)).first
        // ⭐ What the person had changed before there was a list becomes the first of it, and stays what runs.
        val oldKey = OLD + kind.name.lowercase().removePrefix("enhance_")
        val old = if (kind.name.startsWith("ENHANCE")) p.getString(oldKey, null) else null
        if (old == null) return kept
        val moved = if (old.isBlank()) kept else SavedPrompt(newId(), freeName(ctx, kept.items), old).let {
            val d = kept.defaults + (name(null) to it.id)
            Shelf(d, kept.items + it, owedBefore(d))
        }
        write(ctx, kind, moved)
        p.edit().remove(oldKey).apply()
        return moved
    }

    /** ⚠ One item that cannot be read costs that one, not the list. Second: whether all of it was read. */
    private fun parse(stored: String?): Pair<Shelf, Boolean> {
        val none = Shelf(emptyMap(), emptyList())
        if (stored == null) return none to true
        val o = runCatching { JSONObject(stored) }.getOrNull() ?: return none to false
        val a = o.optJSONArray("items") ?: return none to false
        val items = (0 until a.length()).mapNotNull { i ->
            runCatching { a.getJSONObject(i).let { SavedPrompt(it.getString("id"), it.getString("name"), it.getString("text")) } }.getOrNull()
        }
        val d = o.optJSONObject("defaults") ?: JSONObject()
        val defaults = d.keys().asSequence().associateWith { d.optString(it) }.filterValues { id -> id == APPS || items.any { it.id == id } }
        val owed = o.optJSONObject("owed")?.let { w -> w.keys().asSequence().associateWith { w.optString(it) }.filterValues { id -> items.any { it.id == id } } }
        return Shelf(defaults, items, owed ?: owedBefore(defaults)) to (items.size == a.length())
    }

    private fun write(ctx: Context, kind: PromptKind, s: Shelf) {
        val items = JSONArray(s.items.map { JSONObject().put("id", it.id).put("name", it.name).put("text", it.text) })
        val was = prefs(ctx).getString(key(kind), null)
        prefs(ctx).edit().apply {
            if (!parse(was).second) putString(UNREAD + kind.name.lowercase(), was)
            if (s.items.isEmpty()) remove(key(kind)) else putString(key(kind), JSONObject().put("defaults", JSONObject(s.defaults)).put("owed", JSONObject(s.owed)).put("items", items).toString())
        }.apply()
    }

    private fun name(scene: PromptScene?) = scene?.name?.lowercase() ?: "plain"

    private fun newId() = java.util.UUID.randomUUID().toString()

    /** "My prompt", then "My prompt 2". */
    private fun freeName(ctx: Context, items: List<SavedPrompt>): String {
        return free(ctx.getString(R.string.prompts_mine), items)
    }

    private fun free(base: String, items: List<SavedPrompt>): String =
        generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { n -> items.none { it.name == n } }

    fun freeName(ctx: Context, kind: PromptKind): String = freeName(ctx, items(ctx, kind))

    fun items(ctx: Context, kind: PromptKind): List<SavedPrompt> = read(ctx, kind).items

    /** The default, or null while it is the app's own. */
    fun default(ctx: Context, slot: PromptSlot): SavedPrompt? {
        val s = read(ctx, slot.kind)
        if (slot.scene == null || name(slot.scene) !in s.owed) return s.runs(slot.scene)
        return carry(ctx, s, slot.scene).also { write(ctx, slot.kind, it) }.runs(slot.scene)
    }

    /** ⭐ What the model is told in place of [PromptSlot.builtIn], or null for that one. */
    fun own(ctx: Context, slot: PromptSlot): String? = default(ctx, slot)?.text?.takeIf { it.isNotBlank() }

    private fun Shelf.with(slot: PromptSlot, id: String?) =
        copy(defaults = if (id == null) defaults - name(slot.scene) else defaults + (name(slot.scene) to id), owed = owed - name(slot.scene))

    /**
     * ⭐ Whether the character swap is the default where one can be. ⚠ Beside the lists, never in them: it is no prompt of a [PromptKind], and in
     * every other flow the default stays what it was.
     */
    fun swaps(ctx: Context): Boolean = prefs(ctx).getBoolean(SWAPS, false)

    fun setSwaps(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean(SWAPS, on).apply()

    /** [id] null: the app's own. */
    fun setDefault(ctx: Context, slot: PromptSlot, id: String?) = write(ctx, slot.kind, read(ctx, slot.kind).with(slot, id))

    /** Adds one ([id] null) or changes it in its place, and makes it [slot]'s default or takes that from it. */
    fun save(ctx: Context, slot: PromptSlot, id: String?, name: String, text: String, default: Boolean): SavedPrompt {
        val s = read(ctx, slot.kind)
        val one = SavedPrompt(id ?: newId(), name.trim().ifEmpty { freeName(ctx, s.items) }, text)
        val next = s.copy(items = if (s.items.any { it.id == one.id }) s.items.map { if (it.id == one.id) one else it } else s.items + one)
        val was = s.runs(slot.scene)?.id == one.id
        write(ctx, slot.kind, if (default) next.with(slot, one.id) else if (was) next.with(slot, null) else next)
        return one
    }

    /** ⚠ In every slot that ran it the app's own runs again. */
    fun delete(ctx: Context, kind: PromptKind, id: String) =
        write(ctx, kind, read(ctx, kind).let { s -> Shelf(s.defaults.filterValues { it != id }, s.items.filter { it.id != id }, s.owed.filterValues { it != id }) })

    /**
     * ⭐ Typed over the default in the window: kept letter by letter. The app's own is never changed, it starts one of the person's own.
     * ⚠ A blank text is not stored: the window cannot write with it, and leaving it settles what it means ([settle]).
     */
    fun type(ctx: Context, slot: PromptSlot, text: String): SavedPrompt? {
        val d = default(ctx, slot)
        return if (text.isBlank()) d else save(ctx, slot, d?.id, d?.name.orEmpty(), text, default = true)
    }

    /**
     * ⭐ The window is left with [text] in its field ([before]: the id of the default when it opened). An emptied prompt keeps the text it
     * had, and one that began there and ended empty, or as the app's own again, is no prompt of the person's own.
     */
    fun settle(ctx: Context, slot: PromptSlot, before: String?, text: String) {
        val now = default(ctx, slot) ?: return
        if (before != now.id && (text.isBlank() || text.trim() == slot.builtIn.trim())) delete(ctx, slot.kind, now.id)
    }
}
