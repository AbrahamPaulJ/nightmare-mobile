package com.abrah.nightmare

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * ⭐⭐ **Sending a picture, a clip or a flow to another app.**
 *
 * ⚠⚠ Through a [FileProvider], not a `file://` URI. Android has refused raw
 * file URIs across app boundaries since API 24 — `FileUriExposedException`,
 * thrown at the moment of sharing rather than at build time — so the receiving
 * app gets a `content://` URI plus a one-shot read grant instead.
 *
 * ⚠ Everything shared is written into `cacheDir/share/` first, even when the
 * original already exists elsewhere: a result's PNG lives in app-private
 * storage that no provider path covers, and a workflow is built in memory. One
 * staging directory means one provider path and one place that gets cleaned.
 *
 * ⚠ This is the ONE outward-facing thing this app does. `docs/ARCHITECTURE.md`
 * §7 says generation is entirely offline and nothing leaves the device; sharing
 * is the user deliberately handing one file to one app they chose, which is a
 * different thing from the app talking to a network, and it is worth keeping
 * that distinction visible.
 */
object Share {

    private const val AUTHORITY_SUFFIX = ".share"

    /** ⚠ Matches `res/xml/file_paths.xml`. Both must change together. */
    private const val DIR = "share"

    /**
     * ⚠ Cleared on every share rather than never: these are copies, the
     * receiving app has already read what it wanted by the time the next share
     * happens, and an unbounded staging directory full of 1024² PNGs is a leak
     * nobody would look for.
     */
    private fun staging(context: Context): File =
        File(context.cacheDir, DIR).apply {
            if (isDirectory) listFiles()?.forEach { it.delete() }
            mkdirs()
        }

    private fun uriFor(context: Context, file: File) =
        FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)

    /** ⭐ Hand a PNG to whatever the user picks. */
    fun image(context: Context, png: ByteArray, name: String, info: PngInfo.Info? = null, text: String? = null) {
        val f = File(staging(context), sanitise(name) + ".png")
        PngInfo.wrap(f.outputStream(), info).use { it.write(png) }
        send(context, uriFor(context, f), "image/png", context.resources.getQuantityString(R.plurals.results_share_images, 1, 1), text)
    }

    /**
     * ⭐⭐ Share a BITMAP by streaming it — prefer this. See
     * [com.abrah.nightmare.ImageSaver.saveBitmap] for why: encoding a 4096²
     * picture into a `ByteArray` first costs ~80 MB of heap to write a file
     * that is written incrementally anyway.
     */
    fun image(context: Context, bitmap: android.graphics.Bitmap, name: String, info: PngInfo.Info? = null, text: String? = null) {
        val f = File(staging(context), sanitise(name) + ".png")
        PngInfo.wrap(f.outputStream(), info).use {
            // ⚠ false, not a throw: an empty file would be shared as the picture.
            if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) {
                throw java.io.IOException("the picture could not be encoded")
            }
        }
        send(context, uriFor(context, f), "image/png", context.resources.getQuantityString(R.plurals.results_share_images, 1, 1), text)
    }

    /**
     * ⭐⭐ Hand a CLIP to whatever the user picks.
     *
     * ⚠⚠ **The MP4, not the poster.** Every surface that shows a clip used to
     * share the still behind it, which is the same complaint the play-on-the-
     * node work answered — *"i see just output first frame"*
     * (`docs/NEODRAGON.md` §7c). A 2 s clip is ~300 KB, so there is no size
     * argument for sending the frame instead.
     *
     * ⚠ Copied into the staging directory like everything else here. The
     * graph's own MP4 lives in `cacheDir/video/`, which no provider path
     * covers, and a kept one lives in app-private `files/results/`, which no
     * provider path covers either.
     */
    fun video(context: Context, file: File, name: String, text: String? = null) {
        val f = File(staging(context), sanitise(name) + ".mp4")
        file.copyTo(f, overwrite = true)
        send(context, uriFor(context, f), "video/mp4", context.getString(R.string.err_share), text)
    }

    /** ⭐ A clip or a 3D object, by its kind: the file itself, for the reason [video] gives. */
    fun file(context: Context, file: File, name: String, text: String? = null) {
        if (!com.abrah.nightmare.three.isObjectFile(file.path)) return video(context, file, name, text)
        val f = File(staging(context), sanitise(name) + ".glb")
        file.copyTo(f, overwrite = true)
        send(context, uriFor(context, f), com.abrah.nightmare.three.GLB_MIME, context.getString(R.string.err_share), text)
    }

    /**
     * ⭐ Hand a workflow's JSON to whatever the user picks.
     *
     * ⚠ `application/json` with a `.json` name. Some targets route on the
     * extension and some on the MIME type, and a flow that arrives as
     * `share.bin` is one the receiver cannot open.
     */
    fun workflow(context: Context, json: String, name: String) {
        val f = File(staging(context), sanitise(name) + ".json")
        f.writeText(json)
        send(context, uriFor(context, f), "application/json", context.resources.getQuantityString(R.plurals.results_share_workflows, 1, 1))
    }

    /**
     * ⭐ A report ([ErrorReport]) as a `.txt`, named and titled by its [kind] ([ErrorReport.fileName]). ⚠ A file, not
     * `EXTRA_TEXT`: 400 log lines overflow a chat message, and Copy in the
     * dialog already covers pasting.
     *
     * ⚠⚠ Sent as `application/octet-stream`, not `text/plain`. Reported
     * 2026-10-01: Telegram reads a `text/plain` attachment and posts its TEXT,
     * split into a dozen messages that drowned the chat. A generic type
     * arrives as the document it is; the `.txt` name still opens as text.
     */
    fun report(context: Context, text: String, kind: ErrorReport.Kind) {
        val f = File(staging(context), ErrorReport.fileName(kind, text))
        f.writeText(text)
        send(context, uriFor(context, f), "application/octet-stream", context.getString(kind.share))
    }

    /** ⭐ A few lines as the message itself ("This device"). ⚠ A report goes as a file ([report]): it is too long for one. */
    fun words(context: Context, text: String, title: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * ⭐ Several files in ONE share — a History selection (2026-09-17).
     * [entries] are file names with extensions and a writer for each.
     */
    fun many(context: Context, entries: List<Pair<String, (File) -> Unit>>, mime: String, title: String, text: String? = null) {
        val dir = staging(context)
        val uris = ArrayList<android.net.Uri>()
        val used = HashSet<String>()
        for ((name, write) in entries) {
            // ⚠ Two names that sanitise alike ("a/b", "a b") were ONE file, written twice and shared twice. And the
            // extension is sanitised too: with no dot, `substringAfterLast` returned the whole raw name.
            val stem = sanitise(name.substringBeforeLast('.', name))
            val ext = name.substringAfterLast('.', "").replace(Regex("[^A-Za-z0-9]"), "").take(8).ifEmpty { "bin" }
            var file = "$stem.$ext"
            var n = 2
            while (!used.add(file)) file = "$stem-${n++}.$ext"
            val f = File(dir, file)
            write(f)
            uris += uriFor(context, f)
        }
        if (uris.size == 1) return send(context, uris[0], mime, title, text)
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = mime
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            text?.let { putExtra(Intent.EXTRA_TEXT, it) }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun send(context: Context, uri: android.net.Uri, mime: String, title: String, text: String? = null) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            // ⭐ A caption the chat apps show with the picture (Telegram, WhatsApp): how it was made ([Prefs.shareText]).
            text?.let { putExtra(Intent.EXTRA_TEXT, it) }
            // ⚠ The grant is what makes the URI readable by the other app at
            // all; without it the receiver gets a SecurityException that looks
            // like a corrupt file.
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        // ⚠ `createChooser` rather than launching directly: it is what shows a
        // picker, and it also gives the grant to whichever app is chosen.
        context.startActivity(
            Intent.createChooser(intent, title)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /**
     * ⚠ A file name, not a caption: a `/` in a prompt would escape the dir.
     * ⭐ Letters and digits of any script, as a flow's name may hold ([com.abrah.nightmare.canvas.WorkflowStore.validName]):
     * 猫の絵 went out as nightmare.json, and the receiver's import named the flow "nightmare".
     */
    internal fun sanitise(name: String): String =
        name.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().take(40).ifBlank { "nightmare" }
}
