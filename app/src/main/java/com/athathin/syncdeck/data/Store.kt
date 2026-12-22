package com.athathin.syncdeck.data

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString

/** How the last sync of a folder went on this phone. */
@Serializable
data class FolderStatus(val at: Long = 0, val report: SyncReport = SyncReport(), val skipped: List<String> = emptyList())

/** One quick-send file, either way. */
@Serializable
data class Sent(
    val id: String,
    val dir: String,          // "in" (from the PC) or "out" (to the PC)
    val name: String,
    val path: String,         // where it is on the phone (in: saved; out: the copy waiting to go)
    val size: Long,
    val at: Long,
    val done: Boolean = true,
    val error: String? = null,
)

/**
 * What the phone keeps: the paired PC, which phone folder each PC folder is linked to, the last state the PC sent (shown when
 * it can't be reached), switches, and the quick-send history. SharedPreferences, JSON inside; one instance per process.
 */
class Store private constructor(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("syncdeck", Context.MODE_PRIVATE)
    private val baseDir = File(context.filesDir, "base").apply { mkdirs() }

    private val _changed = MutableStateFlow(0L)
    /** Moves whenever something the screens show changes. */
    val changed: StateFlow<Long> = _changed

    fun touch() {
        _changed.value = _changed.value + 1
    }

    // the PC and its last state are read for every notification: decoded once, kept until they change
    @Volatile private var pcRead = false
    @Volatile private var pcKept: SavedPc? = null
    @Volatile private var stateRead = false
    @Volatile private var stateKept: PcState? = null

    var pc: SavedPc?
        get() {
            if (!pcRead) {
                pcKept = prefs.getString("pc", null)?.let { runCatching { json.decodeFromString<SavedPc>(it) }.getOrNull() }
                pcRead = true
            }
            return pcKept
        }
        set(value) {
            prefs.edit().apply { if (value == null) remove("pc") else putString("pc", json.encodeToString(value)) }.apply()
            pcKept = value
            pcRead = true
            touch()
        }

    var state: PcState?
        get() {
            if (!stateRead) {
                stateKept = prefs.getString("state", null)?.let { runCatching { json.decodeFromString<PcState>(it) }.getOrNull() }
                stateRead = true
            }
            return stateKept
        }
        set(value) {
            prefs.edit().putString("state", value?.let { json.encodeToString(it) }).apply()
            stateKept = value
            stateRead = true
            touch()
        }

    /** When the PC last answered (ms), and the last problem reaching it (null when fine). */
    var lastContact: Long
        get() = prefs.getLong("lastContact", 0)
        set(value) = prefs.edit().putLong("lastContact", value).apply()

    var problem: String?
        get() = prefs.getString("problem", null)
        set(value) {
            if (value == problem) return
            prefs.edit().putString("problem", value).apply()
            touch()
        }

    var stayConnected: Boolean
        get() = prefs.getBoolean("stayConnected", true)
        set(value) = prefs.edit().putBoolean("stayConnected", value).apply().also { touch() }

    /** Text copied on the PC is put on this phone's clipboard. */
    var clipFromPc: Boolean
        get() = prefs.getBoolean("clipFromPc", true)
        set(value) = prefs.edit().putBoolean("clipFromPc", value).apply().also { touch() }

    /** This phone's notifications show up on the PC (needs notification access, given in Android's settings). */
    var mirrorNotes: Boolean
        get() = prefs.getBoolean("mirrorNotes", false)
        set(value) = prefs.edit().putBoolean("mirrorNotes", value).apply().also { touch() }

    /** Apps whose notifications stay on the phone. */
    var mirrorBlocked: Set<String>
        get() = prefs.getStringSet("mirrorBlocked", null)?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet("mirrorBlocked", value).apply().also { touch() }

    /** A call ringing on this phone rings on the PC too (answer / decline / text there), and calls can start from the PC. */
    var callAlerts: Boolean
        get() = prefs.getBoolean("callAlerts", false)
        set(value) = prefs.edit().putBoolean("callAlerts", value).apply().also { touch() }

    /** The PC's Photos page may show this phone's photos (and fetch or remove them). */
    var photosOnPc: Boolean
        get() = prefs.getBoolean("photosOnPc", true)
        set(value) = prefs.edit().putBoolean("photosOnPc", value).apply().also { touch() }

    /** What the contacts sent to the PC last looked like, and when (they're sent again when they change, or daily). */
    var contactsSent: String?
        get() = prefs.getString("contactsSent", null)
        set(value) = prefs.edit().putString("contactsSent", value).apply()

    var contactsSentAt: Long
        get() = prefs.getLong("contactsSentAt", 0)
        set(value) = prefs.edit().putLong("contactsSentAt", value).apply()

    var lastClipId: String?
        get() = prefs.getString("lastClipId", null)
        set(value) = prefs.edit().putString("lastClipId", value).apply()

    /** The PC folder this phone's camera backs up to (null: camera backup is off). */
    var cameraFolder: String?
        get() = prefs.getString("cameraFolder", null)
        set(value) = prefs.edit().putString("cameraFolder", value).apply().also { touch() }

    // ---------- links: PC folder id → phone folder ----------

    private val linkSerializer = MapSerializer(String.serializer(), String.serializer())

    var links: Map<String, String>
        get() = prefs.getString("links", null)?.let { runCatching { json.decodeFromString(linkSerializer, it) }.getOrNull() } ?: emptyMap()
        private set(value) {
            prefs.edit().putString("links", json.encodeToString(linkSerializer, value)).apply()
            touch()
        }

    fun link(folder: String, path: String) {
        links = links + (folder to path)
        forgetBase(folder)   // a new phone folder: meet the PC's files afresh (same files are recognised by content)
    }

    fun unlink(folder: String) {
        links = links - folder
        forgetBase(folder)
        statuses = statuses - folder
    }

    // ---------- per-folder status ----------

    private val statusSerializer = MapSerializer(String.serializer(), FolderStatus.serializer())

    var statuses: Map<String, FolderStatus>
        get() = prefs.getString("statuses", null)?.let { runCatching { json.decodeFromString(statusSerializer, it) }.getOrNull() } ?: emptyMap()
        set(value) {
            prefs.edit().putString("statuses", json.encodeToString(statusSerializer, value)).apply()
            touch()
        }

    fun status(folder: String, s: FolderStatus) {
        statuses = statuses + (folder to s)
    }

    /** The PC folder revision each folder was last synced at (a different one means the PC changed something). */
    private val revSerializer = MapSerializer(String.serializer(), String.serializer())

    var syncedRevs: Map<String, String>
        get() = prefs.getString("syncedRevs", null)?.let { runCatching { json.decodeFromString(revSerializer, it) }.getOrNull() } ?: emptyMap()
        set(value) = prefs.edit().putString("syncedRevs", json.encodeToString(revSerializer, value)).apply()

    var lastFullSync: Long
        get() = prefs.getLong("lastFullSync", 0)
        set(value) = prefs.edit().putLong("lastFullSync", value).apply()

    // ---------- what both sides had after the last sync, per folder (a file each: they can be large) ----------

    private val baseSerializer = MapSerializer(String.serializer(), Base.serializer())

    fun base(folder: String): MutableMap<String, Base> {
        val file = File(baseDir, "$folder.json")
        if (!file.exists()) return HashMap()
        return runCatching { HashMap(json.decodeFromString(baseSerializer, file.readText())) }.getOrElse { HashMap() }
    }

    fun saveBase(folder: String, base: Map<String, Base>) {
        val file = File(baseDir, "$folder.json")
        val temp = File(baseDir, "$folder.json.tmp")
        temp.writeText(json.encodeToString(baseSerializer, base))
        temp.renameTo(file)
    }

    /** Notes which PC folder [folder] is synced with; when it's another one than last time, they meet afresh. */
    fun meet(folder: String, pcPath: String) {
        if (pcPath.isEmpty()) return
        val key = "pcPath-$folder"
        val before = prefs.getString(key, null)
        if (before == pcPath) return
        if (before != null) forgetBase(folder)
        prefs.edit().putString(key, pcPath).commit()
    }

    fun forgetBase(folder: String) {
        File(baseDir, "$folder.json").delete()
        syncedRevs = syncedRevs - folder
    }

    // ---------- quick send history (the last 200) ----------

    private val sentSerializer = ListSerializer(Sent.serializer())

    @Synchronized
    fun history(): List<Sent> =
        prefs.getString("history", null)?.let { runCatching { json.decodeFromString(sentSerializer, it) }.getOrNull() } ?: emptyList()

    @Synchronized
    fun record(item: Sent) {
        val list = (listOf(item) + history().filter { it.id != item.id }).take(200)
        prefs.edit().putString("history", json.encodeToString(sentSerializer, list)).apply()
        touch()
    }

    @Synchronized
    fun clearHistory() {
        prefs.edit().putString("history", json.encodeToString(sentSerializer, history().filter { !it.done })).apply()
        touch()
    }

    /** Forgets the PC and everything that came with it (pairing again starts afresh). Files on the phone stay. */
    fun forgetPc() {
        prefs.edit().remove("pc").remove("state").remove("links").remove("statuses").remove("syncedRevs")
            .remove("cameraFolder").remove("lastClipId").remove("contactsSent").remove("contactsSentAt").remove("problem").apply()
        baseDir.listFiles()?.forEach { it.delete() }
        pcKept = null
        stateKept = null
        touch()
    }

    companion object {
        @Volatile
        private var instance: Store? = null

        fun get(context: Context): Store =
            instance ?: synchronized(this) { instance ?: Store(context.applicationContext).also { instance = it } }
    }
}
