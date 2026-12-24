package com.abrah.nightmare.agent

import android.net.Uri
import com.abrah.nightmare.AddObjects
import com.abrah.nightmare.Graph
import com.abrah.nightmare.LoadImageNode
import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.api.ApiError
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.sourceParams
import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.npu.LoadVideoNode
import org.json.JSONObject

/**
 * ⭐⭐ What the chat's model is told about the files the person picked (the owner, 2026-12-24): THAT one is set and of
 * which kind, never its address. A tool's answer goes to the outside provider the person chose, and an address shows
 * the file's folder and name. ⚠ The agent only: the Local API answers a client on the person's own network and keeps it.
 *
 * - [forAgent]: the canvas as `get_canvas` describes it, a marker ([markerOf]) in place of each address.
 * - [keepingPicked]: a marker sent back by `set_params` leaves the real value as it is.
 * - [withoutAddresses]: an error or a log line, which can name the file it is about.
 */
internal object PickedForAgent {
    const val PICTURE = "(a picked picture)"
    const val VIDEO = "(a picked video)"
    const val SONG = "(a picked song)"
    const val CONTROL = "(a picked ControlNet picture)"
    const val REFERENCE = "(a picked reference picture)"
    const val MASK = "(a picked mask picture)"
    const val OBJECTS = "(objects placed from picked pictures)"
    const val DRAWING = "(a drawing over the picture)"
    /** A path in an error or a log that no node on the canvas holds. */
    const val FILE = "(a file on the phone)"

    private val MARKERS = listOf(PICTURE, VIDEO, SONG, CONTROL, REFERENCE, MASK, OBJECTS, DRAWING, FILE).map { plain(it) }.toSet()

    /** ⚠ A model may drop the brackets or add quotes. */
    private fun plain(s: String) = s.trim { !it.isLetterOrDigit() }.lowercase()

    fun isMarker(value: String): Boolean = plain(value) in MARKERS

    /** The params of [n] that hold an address: [sourceParams], and the doodle's own file. */
    private fun addressParams(n: Node): Set<String> =
        if (n.type == LoadImageNode.name) sourceParams(n) + LoadImageNode.DRAWING else sourceParams(n)

    private fun markerOf(n: Node, param: String): String = when (param) {
        SdSampler.CONTROL_IMAGE -> CONTROL
        SdSampler.IP_IMAGE -> REFERENCE
        SdSampler.MASK_IMAGE -> MASK
        AddObjects.PARAM, AddObjects.ORIGINAL -> OBJECTS
        LoadImageNode.DRAWING -> DRAWING
        MusicNode.COVER -> SONG
        else -> if (n.type == LoadVideoNode.name) VIDEO else PICTURE
    }

    /** ⚠ For reading only: never put this one back on the canvas. */
    fun forAgent(w: Workflow): Workflow = w.copy(
        graph = w.graph.copy(
            nodes = w.graph.nodes.map { n ->
                val held = addressParams(n).filter { !n.params[it].isNullOrBlank() }
                if (held.isEmpty()) n else n.copy(params = n.params + held.associateWith { markerOf(n, it) })
            },
        ),
    )

    /**
     * ⭐ `set_params`' [params] (`{nodeId: {widget: value}}`) without the markers `get_canvas` gave, so the file each stands
     * for stays set. ⚠ A marker for a file that is NOT set (copied from another node) is refused, or the model would trust
     * a picture that never arrived. [placed]: the nodes this same call gives a picture through `input_images`.
     */
    fun keepingPicked(params: JSONObject, graph: Graph, placed: Set<String>): JSONObject {
        val out = JSONObject(params.toString())
        for (id in params.keys()) {
            val n = graph.byId[id] ?: continue
            val sent = out.optJSONObject(id) ?: continue
            for (k in addressParams(n)) {
                if (!sent.has(k) || !isMarker(sent.get(k).toString())) continue
                if (n.params[k].isNullOrBlank() && !(k == "uri" && id in placed)) {
                    throw ApiError(
                        400,
                        "\"$k\" on \"$id\" has no file yet, and ${sent.get(k)} only stands for one. " +
                            "Place a picture with input_images, or ask the person to pick the file",
                    )
                }
                sent.remove(k)
            }
        }
        return out
    }

    /** ⭐ Every address the flow holds, in the ways a message may spell it, with its marker; the longest first. */
    fun addressesIn(g: Graph): List<Pair<String, String>> = g.nodes.flatMap { n ->
        addressParams(n).flatMap { k ->
            val v = n.params[k].orEmpty()
            when {
                v.isBlank() -> emptyList()
                k == AddObjects.PARAM || k == AddObjects.ORIGINAL ->
                    AddObjects.decode(v).flatMap { o -> spellings(o.uri).map { it to PICTURE } }
                else -> spellings(v).map { it to markerOf(n, k) }
            }
        }
    }.distinctBy { it.first }.sortedByDescending { it.first.length }

    private fun spellings(address: String): List<String> {
        if (address.isBlank()) return emptyList()
        val decoded = Uri.decode(address)
        // ⚠ The bare name only when it looks like a file's: a gallery address ends in a number, which a seed can be too.
        val names = listOf(address, decoded).map { it.substringAfterLast('/').substringAfterLast(':') }.filter { NAME.containsMatchIn(it) }
        return (listOf(address, decoded, decoded.removePrefix("file://")) + names).filter { it.isNotBlank() }.distinct()
    }

    private val NAME = Regex("""[^.]\.[A-Za-z][A-Za-z0-9]{1,7}$""")

    /** ⚠ A path may hold spaces, so it runs to its extension when the line has one. */
    private val PATH = Regex(
        """(?<![\w/.-])(?:file://)?/(?:data|storage|sdcard|mnt)/(?:[^\n"]*?\.[A-Za-z0-9]{2,11}(?![\w./])|[^\s"]+)""",
    )
    private val ADDRESS = Regex("""content://[^\s"]*[^\s".,;:)]""")

    /** [text] with [held] ([addressesIn]) and any other path or address on the phone replaced. */
    fun withoutAddresses(text: String, held: List<Pair<String, String>>): String {
        val known = held.fold(text) { t, (address, marker) -> t.replace(address, marker) }
        return known.replace(ADDRESS, FILE).replace(PATH, FILE)
    }
}
