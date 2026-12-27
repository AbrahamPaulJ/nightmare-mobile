package com.abrah.nightmare

/**
 * ⭐⭐ **One model, several ways to run it** (Abraham, 2026-12-27): MOSS-Image SFT is one card and one name, and 4 steps, 6 to 8 steps and
 * Fast are picked per flow in the run bar's window ([com.abrah.nightmare.ui.ModeDialog]).
 *
 * ⭐ A mode IS a catalogue id, the one the node's `model` always carried: every old flow, result, chat, API call and queue names one
 * already, nothing is converted, and no second setting can contradict it. The files stay in the folders they are in; inside a group the
 * same download counts once wherever it lies ([ModelSpec.lentBy]).
 */
object MossModes {
    const val FOUR = "moss_image_4step"
    const val SIX = HexAnima.MOSS_ID
    const val FULL = "moss_image_full"
    const val FAST = ModelCatalog.MOSS_FAST
    const val TURBO = "moss_image_turbo"

    /**
     * ⭐ The ONE switch for Full (25 steps at CFG 3, no speed-up). ⚠ Off: its pictures were clearly worse than 4 steps' on the S25, and neither
     * 16-bit, a negative prompt nor CFG 2 changed that (2026-12-27, `docs/MOSS.md` §4c). An import that wants 25 steps keeps them.
     */
    const val OFFERS_FULL = false

    /** What a mode is, for its row in the window. */
    enum class Kind { FOUR, SIX, FULL, FAST }

    /** ⭐ [name] is what every card and list says. [ids] in the window's order; the first that runs here is what a new download gets. */
    class Group(val name: String, val ids: List<String>)

    private val SFT = Group("MOSS-Image SFT", listOfNotNull(FOUR, SIX, FULL.takeIf { OFFERS_FULL }, FAST))

    fun groupOf(id: String): Group? = SFT.takeIf { id in it.ids }

    fun kindOf(id: String): Kind? = when (id) {
        FOUR -> Kind.FOUR
        SIX -> Kind.SIX
        FULL -> Kind.FULL
        FAST -> Kind.FAST
        else -> null
    }

    /** ⭐ The model's name whichever mode it is in: a card, a picker. A result and a log keep [ModelSpec.label], which says the mode. */
    fun nameOf(spec: ModelSpec): String = groupOf(spec.id)?.name ?: spec.label

    /** ⭐ [spec] and the other modes of its model; itself alone for every other model. */
    fun all(spec: ModelSpec): List<ModelSpec> = groupOf(spec.id)?.ids?.mapNotNull { ModelCatalog.byId(it) } ?: listOf(spec)

    /** ⭐ Whether [id] stands for its model where models are COUNTED: one of a group, every other model. */
    fun counts(id: String, caps: DeviceProbe.Caps): Boolean = groupOf(id)?.let { head(it, caps) == id } ?: true

    /** ⭐ What a new download of the model gets: 4 steps, and 6 to 8 on the 8 Gen 1, whose route runs that one alone. ⚠ Never Fast: only a tap on its own row. */
    fun head(group: Group, caps: DeviceProbe.Caps): String =
        group.ids.firstOrNull { it != FAST && ModelCatalog.byId(it)?.buildFor(caps) != null } ?: group.ids.first()

    /**
     * ⭐ One card a model: the rows of a group as one, at the place of the first. It stands for the mode that is here (4 steps before the
     * others), so Use, Run on and Delete name a model that works; before any is here, for what Download gets.
     */
    fun oneCard(rows: List<com.abrah.nightmare.ui.ModelRow>, caps: DeviceProbe.Caps = DeviceProbe.caps()): List<com.abrah.nightmare.ui.ModelRow> {
        val done = HashSet<Group>()
        return rows.mapNotNull { row ->
            val group = groupOf(row.spec.id) ?: return@mapNotNull row
            if (!done.add(group)) return@mapNotNull null
            val mine = group.ids.mapNotNull { id -> rows.firstOrNull { it.spec.id == id } }
            val head = head(group, caps)
            val stands = mine.firstOrNull { it.installed && it.selected } ?: mine.firstOrNull { it.installed }
                ?: mine.firstOrNull { it.progress != null } ?: mine.firstOrNull { it.queued } ?: mine.firstOrNull { it.partial } ?: mine.firstOrNull { it.spec.id == head } ?: mine.first()
            stands.copy(
                name = group.name,
                selected = mine.any { it.selected },
                progress = mine.firstNotNullOfOrNull { it.progress },
                queued = mine.any { it.queued },
                onDisk = mine.sumOf { it.onDisk },
            )
        }
    }

    /**
     * ⭐ The person's own numbers: [params]' steps or CFG set to something else than [spec] starts at. ⚠ A number that is there is no proof
     * by itself: choosing a model writes its recipe into the node.
     */
    fun setByHand(params: Map<String, String>, spec: ModelSpec): Boolean =
        params["steps"]?.trim()?.toIntOrNull().let { it != null && it != spec.steps } ||
            params["cfg"]?.trim()?.toDoubleOrNull().let { it != null && it != spec.cfg }

    /** ⭐ A mode of the open flow's model as the window shows it: [fetch] is what is still to be downloaded, 0 = ready. */
    class State(val id: String, val kind: Kind, val fetch: Long, val fraction: Float?, val queued: Boolean, val refused: Boolean)

    /**
     * ⭐ The window's rows for a node on [id], from the Models page's [rows] (never the disk: it is read while drawing). Empty when there is
     * nothing to choose: another model, or the 8 Gen 1, whose route has 6 to 8 steps alone. ⚠ [character]: a character picture is wired,
     * which was only ever tried at 4 steps.
     */
    fun states(id: String, rows: List<com.abrah.nightmare.ui.ModelRow>, character: Boolean): List<State> {
        val group = groupOf(id) ?: return emptyList()
        return group.ids.mapNotNull { m ->
            val row = rows.firstOrNull { it.spec.id == m }?.takeIf { it.installed || it.build != null } ?: return@mapNotNull null
            val kind = kindOf(m) ?: return@mapNotNull null
            State(
                m, kind, fetch = if (row.installed) 0L else row.fetchBytes.takeIf { it > 0 } ?: row.build?.bytes ?: 0L,
                fraction = row.progress?.fraction, queued = row.queued,
                refused = character && row.spec.steps != 4 && m != id,
            )
        }.takeIf { it.size > 1 }.orEmpty()
    }
}
