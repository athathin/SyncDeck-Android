package com.athathin.syncdeck

import android.app.Application
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.athathin.syncdeck.data.Api
import com.athathin.syncdeck.data.FolderView
import com.athathin.syncdeck.data.FoundPc
import com.athathin.syncdeck.data.PairingLink
import com.athathin.syncdeck.data.PcException
import com.athathin.syncdeck.data.PcPicture
import com.athathin.syncdeck.data.PhoneBin
import com.athathin.syncdeck.data.SavedPc
import com.athathin.syncdeck.data.Store
import com.athathin.syncdeck.data.UnreachableException
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Page { Home, Folders, Photos, Files, Bin }

/** The screens' state: pairing, the page shown, dialogs, and a quick look at the PC while the app is open. */
class MainViewModel(app: Application) : AndroidViewModel(app) {
    val store = Store.get(app)
    val bin = PhoneBin.get(app)

    var page by mutableStateOf(Page.Home)
    var showSettings by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    /** The folder whose phone folder is being picked (null: none; "" = a new folder started on the phone). */
    var picking by mutableStateOf<FolderView?>(null)
    var pickingNew by mutableStateOf(false)
    var editing by mutableStateOf<FolderView?>(null)
    var pickingApps by mutableStateOf(false)

    val pictures = PcPictures(app)
    /** The PC picture shown over the whole screen, and the one asked about before deleting. */
    var viewing by mutableStateOf<PcPicture?>(null)
    var deleting by mutableStateOf<PcPicture?>(null)
    /** The file "Save as…" is choosing a place for. */
    var saving: File? = null

    init {
        viewModelScope.launch(Dispatchers.IO) { pictures.purge() }
    }

    var pairBusy by mutableStateOf(false)
    var pairError by mutableStateOf<String?>(null)
    var found by mutableStateOf<List<FoundPc>>(emptyList())
    var searching by mutableStateOf(false)

    private var watching: Job? = null

    /** While the app is on screen it follows the PC itself (like "Stay connected" does in the background). */
    fun start() {
        if (watching?.isActive == true) return
        if (store.stayConnected && store.pc != null) {
            // the service follows the PC already: just catch up now
            LinkService.startIfWanted(getApplication())
            viewModelScope.launch { Engine.run(getApplication(), onlyChanged = true) }
            return
        }
        watching = viewModelScope.launch {
            var rev: String? = null
            while (isActive) {
                val api = Engine.api(getApplication())
                if (api == null) {
                    delay(2_000)
                    continue
                }
                try {
                    val state = withContext(Dispatchers.IO) { api.state(rev) }
                    store.problem = null
                    store.lastContact = System.currentTimeMillis()
                    if (state.rev != rev) {
                        val first = rev == null
                        rev = state.rev
                        if (!Engine.run(getApplication(), onlyChanged = !first, known = state)) {
                            rev = null
                            delay(3_000)
                        }
                    }
                } catch (e: IOException) {
                    store.problem = e.message
                    rev = null
                    delay(10_000)
                }
            }
        }
    }

    fun stop() {
        watching?.cancel()
        watching = null
    }

    fun syncNow(only: String? = null) {
        viewModelScope.launch {
            if (!Engine.run(getApplication(), only = only)) message = "A sync is already going."
            else store.problem?.let { message = it }
        }
    }

    fun sendFiles(uris: List<android.net.Uri>) {
        viewModelScope.launch {
            val n = withContext(Dispatchers.IO) { Work.queueShared(getApplication(), uris) }
            message = if (n == 0) "Nothing to send." else if (n == 1) "Sending to the PC…" else "Sending $n files to the PC…"
        }
    }

    fun linkFolder(folder: FolderView, dir: File) {
        store.link(folder.id, dir.absolutePath)
        syncNow(folder.id)
    }

    fun newFolder(dir: File, direction: String) {
        viewModelScope.launch {
            val error = Engine.newFolderFromPhone(getApplication(), dir, direction)
            if (error != null) message = error else syncNow()
        }
    }

    fun changeFolder(folder: FolderView, direction: String, mirror: Boolean) {
        viewModelScope.launch {
            Engine.changeFolder(getApplication(), folder, direction, mirror)?.let { message = it }
        }
    }

    fun camera(on: Boolean) {
        viewModelScope.launch {
            val error = if (on) Engine.startCamera(getApplication()) else Engine.stopCamera(getApplication(), removeOnPc = false)
            if (error != null) message = error
            else if (on) {
                message = "Camera backup is on. New photos and videos go to the PC when the phone is on the home Wi-Fi."
                syncNow(store.cameraFolder)
            }
        }
    }

    /**
     * Notifications on the PC. Turning it on needs notification access (Android's settings page opens when it isn't given yet)
     * and "Stay connected" (closing, buttons and replies on the PC come back through it). Off: the PC takes them all away.
     */
    fun mirror(on: Boolean, activity: MainActivity) {
        store.mirrorNotes = on
        if (on) {
            if (!store.stayConnected) stayConnected(true)
            if (!MirrorListener.hasAccess(activity)) activity.askForNotificationAccess() else MirrorListener.rebind(activity)
            if (store.state?.notifications == false) message = "Turned on. The PC has \"Show the phone's notifications\" off in its Settings, or needs a newer SyncDeck."
        } else {
            MirrorListener.instance?.forgetSent()
            viewModelScope.launch(Dispatchers.IO) { runCatching { Engine.api(getApplication())?.notifyClear() } }
        }
    }

    /**
     * Calls on the PC. Ringing calls are noticed through notification access (like mirroring), and answering, calling, contacts
     * and texts need their own permissions, asked for here. "Stay connected" carries Answer / Decline from the PC.
     */
    fun calls(on: Boolean, activity: MainActivity) {
        store.callAlerts = on
        if (!on) {
            LinkService.startIfWanted(getApplication())   // takes the last calls away from the PC
            return
        }
        if (!store.stayConnected) stayConnected(true)
        if (!MirrorListener.hasAccess(activity)) activity.askForNotificationAccess() else MirrorListener.rebind(activity)
        activity.askForCallPermissions()
        if (store.state?.calls == false) message = "Turned on. The PC has \"Show calls to the phone\" off in its Settings, or needs a newer SyncDeck."
    }

    /** The call permissions were answered: the PC gets the contacts now (for calling by name). */
    fun callsGranted() {
        store.contactsSent = null
        LinkService.startIfWanted(getApplication())
        viewModelScope.launch(Dispatchers.IO) { Engine.api(getApplication())?.let { runCatching { Calls.sendContacts(getApplication(), it) } } }
    }

    fun stayConnected(on: Boolean) {
        store.stayConnected = on
        if (on) LinkService.startIfWanted(getApplication()) else LinkService.stop(getApplication())
    }

    // ---------- the PC's pictures ----------

    /** Photos open here; videos in the phone's player. */
    fun openPicture(p: PcPicture, activity: MainActivity) {
        if (p.v) withPicture(p) { activity.open(it) } else viewing = p
    }

    /** Fetches the whole file, then hands it to [run]; says so when it can't. */
    fun withPicture(p: PcPicture, run: (File) -> Unit) {
        viewModelScope.launch {
            try { run(pictures.file(p)) } catch (e: IOException) { message = "${p.name}: ${e.message}" }
        }
    }

    fun deletePicture(p: PcPicture) {
        viewModelScope.launch {
            message = try {
                pictures.delete(p)
                "${p.name} is in the PC's restore bin."
            } catch (e: IOException) { "${p.name}: ${e.message}" }
        }
    }

    fun saveTo(uri: android.net.Uri) {
        val file = saving ?: return
        saving = null
        viewModelScope.launch {
            message = try {
                withContext(Dispatchers.IO) {
                    val out = getApplication<Application>().contentResolver.openOutputStream(uri, "wt") ?: throw IOException("that place can't be written")
                    out.use { o -> file.inputStream().use { it.copyTo(o, 1 shl 16) } }
                }
                "${file.name} is saved."
            } catch (e: Exception) { "Couldn't save ${file.name}: ${e.message}" }
        }
    }

    // ---------- pairing ----------

    fun pairWithLink(text: String?) {
        val link = PairingLink.parse(text)
        if (link == null) {
            pairError = "That isn't a SyncDeck pairing code. On the PC, open SyncDeck › Settings › Phone › Pair a phone, and scan the code it shows."
            return
        }
        paired { Api.pair(link, deviceName) }
    }

    fun pairWithCode(host: String, port: Int, code: String) {
        val digits = code.filter(Char::isDigit)
        if (digits.length != 6) {
            pairError = "The code has six digits."
            return
        }
        paired { Api.pairWithCode(host.trim(), port, digits, deviceName) }
    }

    private fun paired(work: () -> SavedPc) {
        if (pairBusy) return
        pairBusy = true
        pairError = null
        viewModelScope.launch {
            try {
                val pc = withContext(Dispatchers.IO) { work() }
                store.forgetPc()
                store.pc = pc
                Work.schedule(getApplication())
                LinkService.startIfWanted(getApplication())
                page = Page.Folders
                syncNow()
            } catch (e: PcException) {
                pairError = e.message
            } catch (e: UnreachableException) {
                pairError = "Can't reach the PC. Is the phone on the same Wi-Fi, and is SyncDeck running on the PC?"
            } catch (e: Exception) {
                pairError = "Pairing didn't work: ${e.message}"
            } finally {
                pairBusy = false
            }
        }
    }

    fun search() {
        if (searching) return
        searching = true
        viewModelScope.launch {
            found = withContext(Dispatchers.IO) { Api.discover(timeoutMs = 2000) }
            searching = false
        }
    }

    /** Unpairs this phone (also on the PC, when it can be reached). Files on the phone stay. */
    fun unpair() {
        viewModelScope.launch {
            val api = Engine.api(getApplication())
            withContext(Dispatchers.IO) { runCatching { api?.unpair() } }
            LinkService.stop(getApplication())
            Work.stopWatchingCamera(getApplication())
            store.forgetPc()
            pictures.forget()
            showSettings = false
            page = Page.Home
        }
    }

    private val deviceName: String
        get() {
            val resolver = getApplication<Application>().contentResolver
            val name = runCatching { Settings.Global.getString(resolver, Settings.Global.DEVICE_NAME) }.getOrNull()
            return name?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        }
}
