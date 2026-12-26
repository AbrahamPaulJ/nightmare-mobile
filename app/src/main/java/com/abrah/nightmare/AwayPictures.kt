package com.abrah.nightmare

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32

/** ⭐ A file that was read back and found to hold what was written ([AwayPictures]): [size] bytes with the checksum [crc]. */
internal class Kept(val file: File, private val size: Long, private val crc: Long) {
    /** ⚠ Reads all of it: a file cut short, changed or gone says no. */
    fun whole(): Boolean = file.length() == size && runCatching { AwayPictures.crcOf(file) }.getOrNull() == crc

    fun delete() { file.delete() }
}

/** ⭐ One picture's pixels in a file ([AwayPictures.park]), byte for byte, until something asks for it again. */
internal class Parked(
    private val kept: Kept,
    private val w: Int,
    private val h: Int,
    private val config: Bitmap.Config,
    private val alpha: Boolean,
    private val premultiplied: Boolean,
    private val density: Int,
    private val space: android.graphics.ColorSpace?,
    private val bytes: Int,
) {
    /**
     * The same pixels, or null: never a damaged picture. ⚠ Leaves the file: [delete] is the caller's, and only once the picture
     * is back or [lost]. No memory for it right now is no reason to forget it.
     */
    fun read(): Bitmap? = runCatching {
        check(kept.whole()) { "not what was written" }
        val b = if (config == Bitmap.Config.ALPHA_8 || space == null) Bitmap.createBitmap(w, h, config)
        else Bitmap.createBitmap(w, h, config, alpha, space)
        b.density = density
        b.setHasAlpha(alpha)
        if (config != Bitmap.Config.ALPHA_8) b.isPremultiplied = premultiplied
        check(b.byteCount == bytes) { "not the size that was written" }
        RandomAccessFile(kept.file, "r").use {
            b.copyPixelsFromBuffer(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, bytes.toLong()))
        }
        b
    }.onFailure { Log.w("AwayPictures", "could not read ${kept.file.name} back: ${it.message}") }.getOrNull()

    /** ⚠ The file itself is damaged or gone: nothing can bring this one back. */
    val lost: Boolean get() = !kept.whole()

    fun delete() = kept.delete()
}

/**
 * ⭐⭐ Where the pictures held in memory go while the app is out of sight ([HarnessViewModel.leftScreen]).
 *
 * ⚠⚠ MOVED, never dropped. A node's picture, an Undo step's, a clip's loop on its node may exist nowhere but in memory, so each
 * is written here as raw pixels first and leaves memory only once its file was read back and found the same ([write]). The next
 * one that asks reads it back, the same bytes. What cannot be written (no room, a HARDWARE bitmap) simply stays in memory.
 *
 * ⚠ In no-backup files, not the cache folder: Android and Clean temp files empty that one under a living app. The files
 * mean nothing to the next process, which removes them ([open]).
 */
internal object AwayPictures {
    private const val DIR = "away"

    /** ⚠ This process's folder: [open] removes every other one. */
    private val session = UUID.randomUUID().toString()
    private val next = AtomicLong()

    @Volatile
    private var dir: File? = null

    /** ⚠ Never the phone's last room: a render's scratch and a download need it more. */
    @Volatile
    internal var keepFree = 1L shl 30

    /** ⭐ Once per process, off the main thread: what an earlier process left goes. */
    fun open(context: Context) {
        val all = File(context.noBackupFilesDir, DIR)
        all.listFiles()?.filter { it.name != session }?.forEach { it.deleteRecursively() }
        dir = File(all, session)
    }

    private fun room(bytes: Long): File? = dir?.takeIf { (it.isDirectory || it.mkdirs()) && it.usableSpace - bytes >= keepFree }

    /** ⚠ Tests: what happens to a file between its writing and its check. */
    internal var afterWrite: (File) -> Unit = {}

    internal fun crcOf(f: File): Long = CRC32().also { c ->
        val part = ByteArray(1 shl 18)
        f.inputStream().use { while (true) { val n = it.read(part); if (n < 0) break; c.update(part, 0, n) } }
    }.value

    /** ⚠⚠ [from] in a file, checked: the picture leaves memory on this answer, so the file is read back whole first. */
    private fun write(from: ByteBuffer): Kept? {
        val into = room(from.remaining().toLong()) ?: return null
        val f = File(into, "p${next.incrementAndGet()}")
        val kept = Kept(f, from.remaining().toLong(), CRC32().also { it.update(from.duplicate()) }.value)
        return try {
            RandomAccessFile(f, "rw").use {
                while (from.hasRemaining()) it.channel.write(from)
                it.fd.sync()
            }
            afterWrite(f)
            kept.takeIf { it.whole() } ?: throw java.io.IOException("the file is not what was written")
        } catch (e: java.io.IOException) {
            Log.w("AwayPictures", "kept in memory: ${e.message}")
            f.delete()
            null
        }
    }

    /** ⭐ [b]'s pixels in a file, or null: then it must stay in memory. ⚠ Blocking. */
    fun park(b: Bitmap): Parked? {
        if (b.isRecycled) return null
        val config = b.config?.takeIf { it != Bitmap.Config.HARDWARE } ?: return null
        // ⚠ Asked before the copy is made: with no room the copy would be for nothing.
        room(b.byteCount.toLong()) ?: return null
        val copy = try {
            ByteBuffer.allocateDirect(b.byteCount).also { b.copyPixelsToBuffer(it); it.flip() }
        } catch (e: OutOfMemoryError) {
            Log.w("AwayPictures", "no memory to copy ${b.width}x${b.height}: it stays")
            return null
        }
        val f = write(copy) ?: return null
        return Parked(f, b.width, b.height, config, b.hasAlpha(), b.isPremultiplied, b.density, b.colorSpace, b.byteCount)
    }

    /** ⭐ A picture's PNG as it came, or null: then it must stay in memory. */
    fun park(png: ByteArray): Kept? = write(ByteBuffer.wrap(png))
}

/**
 * ⭐ A cache of pictures ([live], which is also the lock) whose entries can be [park]ed and come back when asked for.
 * [limit] is the cache's own bound: parked and live entries together stay within it.
 */
internal class ParkingCache<K, V : Any>(
    private val live: LinkedHashMap<K, V>,
    private val limit: Int,
    private val split: (V) -> List<Bitmap>,
    private val join: (List<Bitmap>) -> V,
) {
    private val parked = LinkedHashMap<K, List<Parked>>()

    /** ⚠ Entries still in memory, for a readout and tests. */
    val awake: Int get() = synchronized(live) { live.size }
    val size: Int get() = synchronized(live) { live.size + parked.size }

    operator fun contains(key: K): Boolean = synchronized(live) { key in live || key in parked }

    fun get(key: K): V? = synchronized(live) {
        live[key]?.let { return it }
        val files = parked[key] ?: return null
        val back = files.map { it.read() }
        // ⚠ Kept when only the memory for it was missing: the next one that asks may get it.
        if (back.any { it == null } && files.none { it.lost }) return null
        parked.remove(key)
        files.forEach { it.delete() }
        if (back.any { it == null }) return null
        join(back.filterNotNull()).also { live[key] = it; bound() }
    }

    fun put(key: K, value: V) = synchronized(live) {
        parked.remove(key)?.forEach { it.delete() }
        live[key] = value
        bound()
    }

    /** ⚠ The parked ones are the older ones, so they go first. */
    private fun bound() {
        while (live.size + parked.size > limit && parked.isNotEmpty()) {
            parked.remove(parked.keys.first())?.forEach { it.delete() }
        }
        while (live.size > limit) live.remove(live.keys.first())
    }

    fun clear() = synchronized(live) {
        live.clear()
        parked.values.flatten().forEach { it.delete() }
        parked.clear()
    }

    /** ⭐ Every entry to its files, one at a time while [still]. ⚠ Blocking; the lock is not held while a file is written. */
    fun park(still: () -> Boolean) {
        for ((key, value) in synchronized(live) { live.entries.map { it.key to it.value } }) {
            if (!still()) return
            val files = ArrayList<Parked>()
            val whole = split(value).all { b -> AwayPictures.park(b)?.also { files += it } != null }
            val gone = whole && synchronized(live) {
                (still() && live.entries.any { it.key == key && it.value === value }).also {
                    if (it) { live.remove(key); parked[key] = files }
                }
            }
            if (!gone) files.forEach { it.delete() }
        }
    }
}
