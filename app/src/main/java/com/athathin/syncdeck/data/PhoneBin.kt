package com.athathin.syncdeck.data

import android.content.Context
import java.io.File
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
data class BinItem(
    val id: String,
    val name: String,
    val original: String,
    val stored: String,
    val folder: String,
    val reason: String,
    val at: Long,
    val size: Long,
)

/**
 * The phone's restore bin: a file a sync removes or replaces on the phone is moved here first (into the app's own folder on
 * the same storage, so it's a quick move), kept 30 days, and can be put back. Uninstalling the app empties it.
 */
class PhoneBin private constructor(private val context: Context) {
    private val index = File(context.filesDir, "bin.json")
    private val serializer = ListSerializer(BinItem.serializer())

    @Synchronized
    fun all(): List<BinItem> = load().sortedByDescending { it.at }

    /** Moves [file] into the bin. False when it couldn't be moved (then it's left where it is). */
    @Synchronized
    fun put(file: File, folder: String, reason: String): Boolean {
        if (!file.exists()) return true
        val id = System.currentTimeMillis().toString(36) + "-" + (Math.random() * 1e9).toLong().toString(36)
        val dir = binDirFor(file)
        dir.mkdirs()
        val stored = File(dir, id)
        val size = file.length()
        if (!move(file, stored)) return false
        save(load() + BinItem(id, file.name, file.absolutePath, stored.absolutePath, folder, reason, System.currentTimeMillis(), size))
        Store.get(context).touch()
        return true
    }

    /** Puts a file back where it was ("name (2)" if a file has that name now). Returns where, or null. */
    @Synchronized
    fun restore(id: String): File? {
        val item = load().firstOrNull { it.id == id } ?: return null
        val stored = File(item.stored)
        if (!stored.exists()) {
            forget(id)
            return null
        }
        val target = freeName(File(item.original))
        target.parentFile?.mkdirs()
        if (!move(stored, target)) return null
        forget(id)
        return target
    }

    @Synchronized
    fun delete(id: String) {
        load().firstOrNull { it.id == id }?.let { File(it.stored).delete() }
        forget(id)
    }

    @Synchronized
    fun empty() {
        load().forEach { File(it.stored).delete() }
        save(emptyList())
        Store.get(context).touch()
    }

    /** Deletes what has been here longer than [days]. */
    @Synchronized
    fun purge(days: Int = 30) {
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        val (old, keep) = load().partition { it.at < cutoff }
        if (old.isEmpty()) return
        old.forEach { File(it.stored).delete() }
        save(keep)
    }

    private fun forget(id: String) {
        save(load().filter { it.id != id })
        Store.get(context).touch()
    }

    /** The app's own folder on the storage [file] is on (a move there is a rename, not a copy). */
    private fun binDirFor(file: File): File {
        val path = file.absolutePath
        val dirs = context.getExternalFilesDirs(null).filterNotNull()
        val same = dirs.firstOrNull { d ->
            val volume = d.absolutePath.substringBefore("/Android/")
            path.startsWith("$volume/")
        }
        return File(same ?: dirs.firstOrNull() ?: context.filesDir, "bin")
    }

    private fun load(): List<BinItem> =
        if (!index.exists()) emptyList() else runCatching { json.decodeFromString(serializer, index.readText()) }.getOrElse { emptyList() }

    private fun save(items: List<BinItem>) {
        val temp = File(index.path + ".tmp")
        temp.writeText(json.encodeToString(serializer, items))
        temp.renameTo(index)
    }

    companion object {
        @Volatile
        private var instance: PhoneBin? = null

        fun get(context: Context): PhoneBin =
            instance ?: synchronized(this) { instance ?: PhoneBin(context.applicationContext).also { instance = it } }

        /** A rename when it can be, else a copy and delete. */
        fun move(from: File, to: File): Boolean {
            if (from.renameTo(to)) return true
            return try {
                from.inputStream().use { input -> to.outputStream().use { input.copyTo(it, 1 shl 16) } }
                to.setLastModified(from.lastModified())
                if (!from.delete()) {
                    to.delete()
                    false
                } else true
            } catch (e: IOException) {
                to.delete()
                false
            }
        }

        /** "a.jpg" → "a (2).jpg" (3, 4…) until it's free. */
        fun freeName(file: File): File {
            if (!file.exists()) return file
            val stem = file.nameWithoutExtension
            val ext = file.extension.let { if (it.isEmpty()) "" else ".$it" }
            var n = 2
            while (true) {
                val candidate = File(file.parentFile, "$stem ($n)$ext")
                if (!candidate.exists()) return candidate
                n++
            }
        }
    }
}
