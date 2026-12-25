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

/** ⭐ One picture's pixels in a file ([AwayPictures.park]), byte for byte, until something asks for it again. */
internal class Parked(
    val file: File,
    private val w: Int,
    private val h: Int,
    private val config: Bitmap.Config,
    private val alpha: Boolean,
    private val premultiplied: Boolean,
    private val density: Int,
    private val space: android.graphics.ColorSpace?,
    private val bytes: Int,
) {
    /** The same pixels, or null when the file cannot be read. ⚠ Leaves the file: [delete] is the caller's. */
    fun read(): Bitmap? = runCatching {
        val b = if (config == Bitmap.Config.ALPHA_8 || space == null) Bitmap.createBitmap(w, h, config)
        else Bitmap.createBitmap(w, h, config, alpha, space)
        b.density = density
        b.setHasAlpha(alpha)
        if (config != Bitmap.Config.ALPHA_8) b.isPremultiplied = premultiplied
        check(b.byteCount == bytes && file.length() == bytes.toLong()) { "not the size that was written" }
        RandomAccessFile(file, "r").use {
            b.copyPixelsFromBuffer(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, bytes.toLong()))
        }
        b
    }.onFailure { Log.w("AwayPictures", "could not read ${file.name} back: ${it.message}") }.getOrNull()

    fun delete() { file.delete() }
}

/**
 * ⭐⭐ Where the pictures held in memory go while the app is out of sight ([HarnessViewModel.leftScreen]).
 *
 * ⚠⚠ MOVED, never dropped. A node's picture, an Undo step's, a clip's loop on its node may exist nowhere but in memory, so each
 * is written here as raw pixels first and leaves memory only once its file is complete. The next one that asks reads it
 * back, the same bytes. What cannot be written (no room, a HARDWARE bitmap) simply stays in memory.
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

    private fun write(from: ByteBuffer): File? {
        val into = room(from.remaining().toLong()) ?: return null
        val f = File(into, "p${next.incrementAndGet()}")
        val size = from.remaining().toLong()
        return try {
            RandomAccessFile(f, "rw").use { while (from.hasRemaining()) it.channel.write(from) }
            f.takeIf { it.length() == size } ?: throw java.io.IOException("short file")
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
    fun park(png: ByteArray): File? = write(ByteBuffer.wrap(png))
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
        val files = parked.remove(key) ?: return null
        val back = files.map { it.read() }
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
