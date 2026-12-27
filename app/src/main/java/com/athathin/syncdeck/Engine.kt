package com.athathin.syncdeck

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import com.athathin.syncdeck.data.Api
import com.athathin.syncdeck.data.FolderView
import com.athathin.syncdeck.data.NotPairedException
import com.athathin.syncdeck.data.PcState
import com.athathin.syncdeck.data.PhoneBin
import com.athathin.syncdeck.data.Sent
import com.athathin.syncdeck.data.Store
import com.athathin.syncdeck.data.Syncer
import com.athathin.syncdeck.data.UnreachableException
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * What happens when the phone meets the PC: the PC's state is read, its clipboard text taken, files waiting for the phone
 * fetched, and the linked folders synced (those the PC changed, or all of them). One run at a time.
 */
object Engine {
    private val running = Mutex()
    private val _busy = MutableStateFlow<String?>(null)
    /** What a running sync is doing ("Photos: 3 of 12"), or null. */
    val busy: StateFlow<String?> = _busy

    /** Where files from the PC are saved: Download/SyncDeck. */
    fun receivedDir(): File = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SyncDeck")

    /** The phone's camera folder (DCIM/Camera). */
    fun cameraDir(): File = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "Camera")

    fun api(context: Context): Api? {
        val store = Store.get(context)
        val pc = store.pc ?: return null
        return Api(pc) { hosts -> store.pc?.let { store.pc = it.copy(hosts = hosts) } }
    }

    /** Whether the app may read and write the phone's shared folders. */
    fun hasFiles(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * Talks to the PC: state, clipboard, waiting files, folders. [onlyChanged]: only folders whose PC side moved since their last
     * sync (a nudge from the PC), unless 15 minutes went by. [only]: just this folder. Returns false when another run was going.
     */
    suspend fun run(context: Context, onlyChanged: Boolean = false, only: String? = null, known: PcState? = null): Boolean = withContext(Dispatchers.IO) {
        if (!running.tryLock()) return@withContext false
        try {
            val store = Store.get(context)
            val api = api(context) ?: return@withContext true
            try {
                val state = known ?: api.state(battery = Power.battery(context))
                store.state = state
                store.lastContact = System.currentTimeMillis()
                store.problem = null
                takeClip(context, state)
                fetchWaiting(context, api, state)
                if (!hasFiles(context)) {
                    store.problem = "SyncDeck needs access to the phone's files to sync folders."
                    return@withContext true
                }
                if (state.paused) return@withContext true
                syncFolders(context, api, state, onlyChanged, only)
                PhoneBin.get(context).purge()
            } catch (e: NotPairedException) {
                store.problem = e.message
                store.forgetPc()
                Notes.unpaired(context)
            } catch (e: UnreachableException) {
                store.problem = e.message
            } catch (e: IOException) {
                store.problem = e.message ?: "The PC didn't answer properly."
            }
            true
        } finally {
            _busy.value = null
            running.unlock()
        }
    }

    private fun syncFolders(context: Context, api: Api, state: PcState, onlyChanged: Boolean, only: String?) {
        val store = Store.get(context)
        val links = store.links
        // folders the PC no longer has are unlinked (their files stay on the phone)
        for (gone in links.keys - state.folders.map { it.id }.toSet()) store.unlink(gone)
        if (store.cameraFolder != null && state.folders.none { it.id == store.cameraFolder }) store.cameraFolder = null

        val full = !onlyChanged || System.currentTimeMillis() - store.lastFullSync > 15 * 60_000
        val revs = store.syncedRevs.toMutableMap()
        val syncer = Syncer(context, api, store)
        for (folder in state.folders) {
            if (only != null && folder.id != only) continue
            val path = store.links[folder.id] ?: continue
            if (!full && only == null && revs[folder.id] == folder.rev) continue
            _busy.value = folder.name
            val status = syncer.sync(folder, File(path)) { _busy.value = it }
            if (status.report.error == null || status.report.errors > 0) revs[folder.id] = folder.rev
            store.syncedRevs = revs
            if (status.report.down + status.report.up > 0 && folder.kind == "camera") Notes.cameraDone(context, status.report.up)
        }
        if (full && only == null) store.lastFullSync = System.currentTimeMillis()
    }

    /** Text copied on the PC goes on the phone's clipboard (once per copy, and not when it's old news from before). */
    private suspend fun takeClip(context: Context, state: PcState) {
        val store = Store.get(context)
        val clip = state.clip ?: return
        if (clip.id == store.lastClipId) return
        store.lastClipId = clip.id
        if (clip.from != "pc" || !store.clipFromPc) return
        if (System.currentTimeMillis() - clip.at > 10 * 60_000) return
        withContext(Dispatchers.Main) {
            val manager = context.getSystemService(ClipboardManager::class.java)
            manager.setPrimaryClip(ClipData.newPlainText("From " + state.pc, clip.text))
        }
    }

    private fun fetchWaiting(context: Context, api: Api, state: PcState) {
        if (state.waiting.isEmpty() || !hasFiles(context)) return
        val store = Store.get(context)
        val got = ArrayList<File>()
        for (w in state.waiting) {
            val parts = w.name.split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
            if (parts.isEmpty()) continue
            var target = File(receivedDir(), parts.joinToString("/"))
            target.parentFile?.mkdirs()
            target = PhoneBin.freeName(target)
            val part = File(target.parentFile, ".syncdeck-" + System.nanoTime().toString(36) + ".part")
            try {
                _busy.value = "From the PC: ${target.name}"
                api.fetchWaiting(w.id, part)
                if (!part.renameTo(target)) throw IOException("Couldn't save ${target.name}")
                api.doneWaiting(w.id)
                store.record(Sent(w.id, "in", w.name, target.absolutePath, target.length(), System.currentTimeMillis()))
                got += target
            } catch (e: IOException) {
                part.delete()
                if (e is UnreachableException || e is NotPairedException) throw e
            }
        }
        if (got.isNotEmpty()) {
            MediaScannerConnection.scanFile(context, got.map { it.absolutePath }.toTypedArray(), null, null)
            Notes.received(context, got, state.pc)
        }
    }

    /** Turns the camera backup on: the PC makes "Pictures\Phone camera\<phone>", linked to DCIM/Camera. */
    suspend fun startCamera(context: Context): String? = withContext(Dispatchers.IO) {
        val api = api(context) ?: return@withContext "Not paired with a PC."
        val store = Store.get(context)
        try {
            val id = api.newFolder(null, null, "camera")
            store.link(id, cameraDir().absolutePath)
            store.cameraFolder = id
            Work.watchCamera(context)
            null
        } catch (e: IOException) {
            e.message ?: "The PC didn't answer."
        }
    }

    suspend fun stopCamera(context: Context, removeOnPc: Boolean): String? = withContext(Dispatchers.IO) {
        val store = Store.get(context)
        val id = store.cameraFolder ?: return@withContext null
        store.cameraFolder = null
        store.unlink(id)
        Work.stopWatchingCamera(context)
        if (removeOnPc) runCatching { api(context)?.removeFolder(id) }.exceptionOrNull()?.message else null
    }

    /** A folder started on the phone: the PC makes one in its SyncDeck folder and the two are linked. */
    suspend fun newFolderFromPhone(context: Context, local: File, direction: String): String? = withContext(Dispatchers.IO) {
        val api = api(context) ?: return@withContext "Not paired with a PC."
        try {
            val id = api.newFolder(local.name.ifEmpty { "Phone" }, direction)
            Store.get(context).link(id, local.absolutePath)
            null
        } catch (e: IOException) {
            e.message ?: "The PC didn't answer."
        }
    }

    suspend fun sendClip(context: Context, text: String): String? = withContext(Dispatchers.IO) {
        val api = api(context) ?: return@withContext "Not paired with a PC."
        try {
            api.clip(text)
            null
        } catch (e: IOException) {
            e.message ?: "The PC didn't answer."
        }
    }

    suspend fun changeFolder(context: Context, folder: FolderView, direction: String, mirror: Boolean): String? = withContext(Dispatchers.IO) {
        val api = api(context) ?: return@withContext "Not paired with a PC."
        try {
            api.changeFolder(folder.id, direction, mirror)
            Store.get(context).state = api.state()
            null
        } catch (e: IOException) {
            e.message ?: "The PC didn't answer."
        }
    }
}
