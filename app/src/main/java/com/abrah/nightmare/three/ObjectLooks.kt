package com.abrah.nightmare.three

import android.graphics.Bitmap
import com.abrah.nightmare.Graph
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.SameRun
import com.abrah.nightmare.Value
import java.io.File

/** ⭐ The last objects made here, each unpainted and painted: what "Repaint with Klein 4B" goes between without making anything again. */
internal class ObjectLooks {
    class Look(val file: String, val painted: Boolean, val triangles: Int, val poster: String, val still: Bitmap)

    private val looks = LinkedHashMap<Pair<String, Boolean>, Look>()

    /** ⭐ What each unpainted object was made with. ⚠ A random one is in its own Run's line alone, and a repainting stopped writes over that. */
    val seeds = HashMap<String, String>()

    /** [v]: the object in [plain], or that one painted. */
    fun add(plain: String, v: Value.Object, still: Bitmap) {
        val key = plain to (v.path != plain)
        looks.remove(key)
        looks[key] = Look(v.path, key.second, v.triangles, v.posterId, still)
        while (looks.size > MOST) looks.remove(looks.keys.first())
    }

    /** ⚠ The cache folder is the phone's to empty: an object whose file is gone is none. */
    fun of(plain: String, painted: Boolean): Look? = looks[plain to painted]?.takeIf { File(it.file).isFile }

    companion object {
        private const val MOST = 8

        /** ⭐ [now] would make the very object [made] did: the same but for the seed of [source], which is pinned, and whatever [out] is set to, which comes after it. */
        fun sameObject(made: Graph, now: Graph, source: String, out: String, types: Map<String, NodeType>): Boolean {
            fun bare(g: Graph) = Graph(g.nodes.map { n ->
                when (n.id) {
                    source -> n.copy(params = n.params - ObjectNode.SEED)
                    out -> n.copy(params = emptyMap())
                    else -> n
                }
            })
            return SameRun.same(bare(made), bare(now), types)
        }
    }
}
