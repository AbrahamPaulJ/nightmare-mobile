package com.abrah.nightmare

/**
 * ⭐⭐ **One model, several ways to run it** (Abraham, 2026-12-27): MOSS-Image SFT is one card and one name, and 4 steps, 6 to 8 steps and
 * Fast are picked per flow in the run bar's window ([com.abrah.nightmare.ui.ModeDialog]). ⭐ Ideogram 4.6 too, 3 steps or 12 (TG-104).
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
    const val IDEOGRAM_THREE = "ideogram_46_dev"

    /** ⭐ Ideogram 4.6 as its maker runs it, 12 steps with no speed-up LoRA: every file of it is the 3-step one's. */
    const val IDEOGRAM_TWELVE = "ideogram_46_12step"

    /** ⭐ Both: one set of weights, so one rule wherever a chip or a run mode is measured. ⚠ Here and not in [ModelCatalog], whose list asks [DitRoute]. */
    val IDEOGRAM46_IDS = setOf(IDEOGRAM_THREE, IDEOGRAM_TWELVE)

    /**
     * ⭐ The ONE switch for Full (50 steps at CFG 3, no speed-up). ⚠ On the newer weights alone ([ModelCatalog.MOSS_SFT_DIT]): on the older
     * file its pictures were clearly worse than 4 steps' (2026-12-27, `docs/MOSS.md` §4c), so [ModelSpec] never runs it there.
     */
    const val OFFERS_FULL = true

    /** What a mode is, for its row in the window. */
    enum class Kind { FOUR, SIX, FULL, FAST, THREE, TWELVE }

    /** ⭐ [name] is what every card and list says. [ids] in the window's order; the first that runs here is what a new download gets. */
    class Group(val name: String, val ids: List<String>)

    private val SFT = Group("MOSS-Image SFT", listOfNotNull(FOUR, SIX, FULL.takeIf { OFFERS_FULL }, FAST))

    private val IDEOGRAM46 = Group("Ideogram 4.6", IDEOGRAM46_IDS.toList())

    /** Whether [id] runs MOSS-Image SFT's weights, whose older file goes ([oldWeights]). */
    fun isSft(id: String): Boolean = id in SFT.ids

    fun groupOf(id: String): Group? = SFT.takeIf { id in it.ids } ?: IDEOGRAM46.takeIf { id in it.ids }

    fun kindOf(id: String): Kind? = when (id) {
        FOUR -> Kind.FOUR
        SIX -> Kind.SIX
        FULL -> Kind.FULL
        FAST -> Kind.FAST
        IDEOGRAM_THREE -> Kind.THREE
        IDEOGRAM_TWELVE -> Kind.TWELVE
        else -> null
    }

    /** ⭐ The model's name whichever mode it is in: a card, a picker. A result and a log keep [ModelSpec.label], which says the mode. */
    fun nameOf(spec: ModelSpec): String = groupOf(spec.id)?.name ?: spec.label

    /** ⭐ [spec] and the other modes of its model; itself alone for every other model. */
    fun all(spec: ModelSpec): List<ModelSpec> = groupOf(spec.id)?.ids?.mapNotNull { ModelCatalog.byId(it) } ?: listOf(spec)

    /** ⭐ Whether [id] stands for its model where models are COUNTED: one of a group, every other model. */
    fun counts(id: String, caps: DeviceProbe.Caps): Boolean = groupOf(id)?.let { head(it, caps) == id } ?: true

    /** ⭐ What a new download of the model gets: 4 steps, and 6 to 8 on the 8 Gen 1, whose route runs that one alone. ⚠ Never Fast or Full: only a tap on its own row. */
    fun head(group: Group, caps: DeviceProbe.Caps): String =
        group.ids.firstOrNull { it != FAST && it != FULL && ModelCatalog.byId(it)?.buildFor(caps) != null } ?: group.ids.first()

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
            // ⚠ Full stands for the model only where the person chose it or nothing else is here: Use must not open minutes of waiting by itself.
            val stands = mine.firstOrNull { it.installed && it.selected } ?: mine.firstOrNull { it.installed && it.spec.id != FULL } ?: mine.firstOrNull { it.installed }
                ?: mine.firstOrNull { it.progress != null } ?: mine.firstOrNull { it.queued } ?: mine.firstOrNull { it.partial } ?: mine.firstOrNull { it.spec.id == head } ?: mine.first()
            // ⭐ One newer file for every mode: the card offers it whichever mode it stands for, Fast too.
            val newer = stands.takeIf { it.updateBytes > 0 } ?: mine.firstOrNull { it.updateBytes > 0 }
            stands.copy(
                name = group.name,
                updateBytes = newer?.updateBytes ?: 0L,
                updateSpec = newer?.spec,
                selected = mine.any { it.selected },
                progress = mine.firstNotNullOfOrNull { it.progress },
                queued = mine.any { it.queued },
                onDisk = mine.sumOf { it.onDisk },
            )
        }
    }

    /**
     * ⭐ The older weights nothing reads any more: every mode's own copy of them, once the newer file is whole in some mode's folder, for they all
     * read that one ([ModelSpec.launchDir]). ⚠ By the build that lists them: Fast's file has the older one's exact size and is another file.
     */
    fun oldWeights(context: android.content.Context): List<java.io.File> {
        val modes = SFT.ids.mapNotNull { ModelCatalog.byId(it) }
        val new = ModelCatalog.MOSS_SFT_DIT
        if (modes.none { java.io.File(it.ownDir(context), new.name).length() == new.bytes }) return emptyList()
        val old = ModelCatalog.MOSS_SFT_OLD_DIT
        return modes.filter { m -> m.offersUpdate && new in m.active }
            .map { java.io.File(it.ownDir(context), old.name) }.filter { it.length() == old.bytes }
    }

    /** ⭐ A mode of the open flow's model as the window shows it: [fetch] is what is still to be downloaded, 0 = ready. */
    class State(val id: String, val kind: Kind, val fetch: Long, val fraction: Float?, val queued: Boolean)

    /**
     * ⭐ The window's rows for a node on [id], from the Models page's [rows] (never the disk: it is read while drawing). Empty when there is
     * nothing to choose: another model, or the 8 Gen 1, whose route has 6 to 8 steps alone.
     */
    fun states(id: String, rows: List<com.abrah.nightmare.ui.ModelRow>): List<State> {
        val group = groupOf(id) ?: return emptyList()
        return group.ids.mapNotNull { m ->
            val row = rows.firstOrNull { it.spec.id == m }?.takeIf { it.installed || it.build != null } ?: return@mapNotNull null
            val kind = kindOf(m) ?: return@mapNotNull null
            State(
                m, kind, fetch = if (row.installed) 0L else row.fetchBytes.takeIf { it > 0 } ?: row.build?.bytes ?: 0L,
                fraction = row.progress?.fraction, queued = row.queued,
            )
        }.takeIf { it.size > 1 }.orEmpty()
    }
}
