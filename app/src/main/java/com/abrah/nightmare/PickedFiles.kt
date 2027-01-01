package com.abrah.nightmare

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException

/**
 * ⭐⭐⭐ **A picked picture, video or song is COPIED into the app** (review untrusted-files-2, the owner, 2026-12-24).
 *
 * A pick was kept as its address plus a persisted read grant. Android keeps about 512 of those for an app and drops the
 * oldest for a new one, so the oldest flows and results lost their pictures. ⇒ The bytes go to `filesDir/picked/<hash>/<its
 * own name>`, the node names that path, and no grant is taken.
 *
 * - **One copy per content.** The folder is the start of the bytes' SHA-256: the same photo picked ten times is one file.
 *   The file keeps the name it was picked under, which is what the page shows.
 * - **When a copy is deleted** ([sweep], when the app opens): when no saved flow, draft, canvas or kept result names it any
 *   more, and it is over a day old. The day is for what is not written down yet: a run, an Undo, a flow being built.
 * - **Over [LINK_ABOVE] the address and its grant are kept as before**: a copy of a multi-GB video would take that space a
 *   second time and minutes from a cloud drive, and such picks are too few to reach the cap. Only when the grants are nearly
 *   used up ([GRANTS_FULL]) is a large file copied too, so that a pick never costs an old flow its picture.
 * - **Flows made before this** name an address and hold its grant. They keep working: nothing releases a grant, since the
 *   only copy of what it opens is outside the app.
 */
object PickedFiles {
    const val DIR = "picked"

    /** ⭐ A minute of 4K phone video is 300 to 400 MB; every photo and song, and most clips, are far below. */
    const val LINK_ABOVE = 256L shl 20

    /** ⚠ Android's own limit is 512 a package. */
    const val GRANTS_FULL = 480

    /** How old a copy nothing names must be before it goes. */
    const val UNNAMED_MS = 24 * 3_600_000L

    private const val TAG = "PickedFiles"
    private const val HASH = 24

    /** ⚠ `\/` in a flow's JSON, `\\\/` in a flow inside a result's. */
    private val NAMED = Regex("""$DIR[/\\]+([0-9a-f]{$HASH})(?![0-9a-f])""")

    /** ⭐ Pictures shared into the app, sent to a flow or placed by the chat: written here by their three makers, swept as the picks are. */
    const val SENT = "sent"

    /** ⭐ The folder of the Chat's own flow. */
    const val CHAT = "chat"

    /** ⚠ Only names the app gives such a copy: any other file in the folder is not ours to delete. */
    private val SENT_NAME = Regex("""(?:sent|shared|agent)_[0-9a-z_]+\.(?:png|img)""")
    private val NAMED_SENT = Regex("""$SENT[/\\]+(${SENT_NAME.pattern})""")

    /** ⚠ A pick that finds an old copy again and a sweep that is about to delete it. */
    private val LOCK = Any()

    fun dir(context: Context): File = File(context.filesDir, DIR)

    /**
     * ⭐ What a node keeps for the picked [uri]: the path of its copy, or the address itself when it is too large or could not
     * be copied (a full disk, a provider that failed): a pick is never lost, its reader says what is wrong with it.
     * [onShare] gets 0..1, null while the size is not known. ⚠ Blocking. [stopped] ends it with a CancellationException.
     */
    fun bring(
        context: Context,
        uri: Uri,
        limit: Long = LINK_ABOVE,
        grantsFull: Int = GRANTS_FULL,
        stopped: () -> Boolean = { false },
        onShare: (Float?) -> Unit = {},
    ): String {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return uri.toString()
        val resolver = context.contentResolver
        val full = resolver.persistedUriPermissions.size >= grantsFull
        val most = if (full) Long.MAX_VALUE else limit
        val size = runCatching { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1L
        if (size <= most) {
            try {
                return copy(context, uri, size, most, stopped, onShare).absolutePath
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w(TAG, "kept as a link: $e")
            }
        }
        // ⚠ Not with the grants used up: this one would push out the oldest. The address still works until the app closes.
        if (!full) try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            // ⚠ Not fatal (the phone's own Gallery gives a grant that cannot be kept): it works for this session.
        }
        return uri.toString()
    }

    private fun copy(context: Context, uri: Uri, size: Long, most: Long, stopped: () -> Boolean, onShare: (Float?) -> Unit): File {
        val root = dir(context).apply { mkdirs() }
        val part = File(root, "${System.nanoTime()}.part")
        try {
            val sha = MessageDigest.getInstance("SHA-256")
            var total = 0L
            (context.contentResolver.openInputStream(uri) ?: throw IOException("could not read that file")).use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(1 shl 18)
                    while (true) {
                        if (stopped()) throw CancellationException("the pick was cancelled")
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        // ⚠ A provider that does not say its size, or says less.
                        if (total > most) throw IOException("over ${most shr 20} MB")
                        out.write(buf, 0, n)
                        sha.update(buf, 0, n)
                        onShare(if (size > 0) (total.toFloat() / size).coerceIn(0f, 1f) else null)
                    }
                }
            }
            if (total == 0L) throw IOException("the file is empty")
            val hash = sha.digest().joinToString("") { "%02x".format(it) }.take(HASH)
            val own = File(root, hash)
            return synchronized(LOCK) {
                val held = own.listFiles()?.firstOrNull { it.isFile && it.length() == total }
                if (held != null) {
                    // ⚠ Used again now: a sweep must not take it before the flow is saved.
                    held.setLastModified(System.currentTimeMillis())
                    held
                } else {
                    own.mkdirs()
                    val target = File(own, nameFor(context, uri))
                    Files.move(part.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                    target
                }
            }
        } finally {
            part.delete()
        }
    }

    /** The name the file was picked under, as a file name. */
    private fun nameFor(context: Context, uri: Uri): String {
        val shown = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        return safeName(shown?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty())
    }

    /** ⚠ Pure: [name] as a plain file name, any script, its extension kept, at most 60 characters (a file system counts bytes). */
    internal fun safeName(name: String): String {
        val plain = name.substringAfterLast('/').replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().trimStart('.')
        val ext = plain.substringAfterLast('.', "").takeIf { it.length in 1..8 }?.let { ".$it" }.orEmpty()
        val base = plain.removeSuffix(ext).take(60 - ext.length).trim().ifEmpty { "file" }
        return base + ext
    }

    /** ⭐ [held], a path or an address, as a Uri a ContentResolver opens: a bare path parsed as one has no scheme, and it opens nothing. */
    fun uriOf(held: String): Uri = if (held.startsWith("/")) Uri.fromFile(File(held)) else Uri.parse(held)

    /** ⭐ The content hash in [path] when it is a copy of ours, else null: two clips picked as `video.mp4` are not one clip. */
    fun hashIn(path: String): String? = NAMED.find(path)?.groupValues?.get(1)

    /**
     * ⭐⭐ Delete the copies nothing names any more (the rule is in the class note); returns how many went. ⚠ Blocking: it reads
     * every flow and result kept, and only when there is an old copy to decide about. ⚠⚠ When one of them cannot be read,
     * NOTHING is deleted: that one may be what names a copy.
     */
    fun sweep(context: Context, now: Long = System.currentTimeMillis()): Int {
        val old = dir(context).listFiles().orEmpty().filter { now - usedAt(it) > UNNAMED_MS }
        val sent = File(context.filesDir, SENT).listFiles().orEmpty()
            .filter { it.isFile && SENT_NAME.matches(it.name) && now - usedAt(it) > UNNAMED_MS }
        if (old.isEmpty() && sent.isEmpty()) return 0
        val named = HashSet<String>()
        val namedSent = HashSet<String>()
        // ⚠ The canvas's own autosave is one of the workflows, and the Chat's flow has a folder of its own. Every `.json` name, one half written included.
        for (place in listOf("workflows", CHAT, "drafts", "results", "api/results", "agent/results")) {
            val folder = File(context.filesDir, place)
            val files = folder.listFiles()
            if (files == null) {
                // ⚠ Not there yet names nothing; there and not listed (an I/O error) may name anything.
                if (folder.exists()) return 0
                continue
            }
            for (f in files) {
                if (!f.isFile || ".json" !in f.name) continue
                val text = try { f.readText() } catch (e: Exception) {
                    android.util.Log.w(TAG, "nothing deleted, ${f.name} could not be read: $e")
                    return 0
                }
                NAMED.findAll(text).forEach { named += it.groupValues[1] }
                NAMED_SENT.findAll(text).forEach { namedSent += it.groupValues[1] }
            }
        }
        var gone = 0
        for (f in old) synchronized(LOCK) {
            if (f.name !in named && now - usedAt(f) > UNNAMED_MS && f.deleteRecursively()) gone++
        }
        for (f in sent) if (f.name !in namedSent && now - usedAt(f) > UNNAMED_MS && f.delete()) gone++
        return gone
    }

    /** When a copy (its folder, or a part a killed app left) was last picked. */
    private fun usedAt(f: File): Long =
        if (f.isDirectory) f.listFiles().orEmpty().maxOfOrNull { it.lastModified() } ?: f.lastModified() else f.lastModified()
}
