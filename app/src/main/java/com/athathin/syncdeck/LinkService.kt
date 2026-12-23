package com.athathin.syncdeck

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.athathin.syncdeck.data.Api
import com.athathin.syncdeck.data.NotPairedException
import com.athathin.syncdeck.data.PcCommand
import com.athathin.syncdeck.data.PcState
import com.athathin.syncdeck.data.Store
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * "Stay connected": while on Wi-Fi, keeps asking the PC "anything new?" (it answers at once when something changes, else
 * after 50 s). Text copied on the PC arrives on the phone's clipboard, files sent from the PC come down, and folders the PC
 * changed sync right away. A quiet ongoing notification shows it's on. Off Wi-Fi it just waits for Wi-Fi.
 */
class LinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var callback: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val note = Notes.link(this, "Connecting to the PC…")
        ServiceCompat.startForeground(this, Notes.ID_LINK, note,
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
        val cm = getSystemService(ConnectivityManager::class.java)
        callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { wake.trySend(Unit) }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { wake.trySend(Unit) }
        }
        runCatching {
            cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build(), callback!!)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Store.get(this).stayConnected || Store.get(this).pc == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (loop?.isActive != true) loop = scope.launch { run() }
        else wake.trySend(Unit)
        return START_STICKY
    }

    override fun onDestroy() {
        callback?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        scope.cancel()
        super.onDestroy()
    }

    /** Commands already carried out (the PC keeps them until it hears so, and may ask again). */
    private val performed = LinkedHashSet<String>()

    /** Closes, presses and replies to the phone's notifications as was done on the PC, and tells the PC they're done. */
    private fun carryOut(api: Api, state: PcState) {
        if (state.commands.isEmpty()) return
        val listener = MirrorListener.instance
        val done = ArrayList<String>()
        val failed = ArrayList<String>()
        for (c in state.commands) {
            if (c.id !in performed) {
                // a notification gone already counts as done; a call that couldn't start is said to have failed
                val ok = when (c.kind) {
                    PcCommand.DIAL -> Calls.dial(this, c.text.orEmpty())
                    PcCommand.PHOTOS -> PhotoSession.start(this, scope, api)
                    else -> listener?.perform(c) ?: false
                }
                if (!ok && (c.isCall || c.kind == PcCommand.PHOTOS)) failed += c.id
                performed += c.id
                while (performed.size > 200) performed.remove(performed.first())
            }
            done += c.id
        }
        runCatching { api.notifyDone(done, failed) }
    }

    private fun show(text: String) = Notes.post(this, Notes.ID_LINK, Notes.link(this, text))

    private suspend fun run() {
        val store = Store.get(this)
        var rev: String? = null
        var backoff = 5_000L
        var shown = ""
        fun say(text: String) {
            if (text != shown) { shown = text; show(text) }
        }
        while (scope.isActive) {
            if (!store.stayConnected || store.pc == null) break
            if (!onHomeNetwork(this)) {
                say("Waiting for Wi-Fi")
                rev = null
                backoff = 5_000L
                withTimeoutOrNull(60_000L) { wake.receive() }   // a hotspot starting isn't a network change: look again each minute
                continue
            }
            val api = Engine.api(this) ?: break
            try {
                val state = api.state(rev)
                say("Connected to ${state.pc}")
                backoff = 5_000L
                carryOut(api, state)
                if (state.rev != rev) {
                    val first = rev == null
                    rev = state.rev
                    if (first && state.calls) runCatching { Calls.sendContacts(this, api) }
                    // first contact: everything; afterwards only the folders the PC changed (all every 15 minutes)
                    if (!Engine.run(this, onlyChanged = !first, known = state)) {
                        rev = null   // another sync was going: look again shortly
                        delay(3_000)
                    }
                }
            } catch (e: NotPairedException) {
                Engine.run(this)   // forgets the PC and says so
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // the PC gone, or anything else going wrong: wait and try again; staying connected must never crash
                say("Can't reach the PC")
                rev = null
                withTimeoutOrNull(backoff) { wake.receive() }
                // (nothing tells when a PC joins the phone's own hotspot, so there it's looked for each minute)
                backoff = (backoff * 2).coerceAtMost(if (onWifi(this)) 5 * 60_000L else 60_000L)
            }
        }
        stopSelf()
    }

    companion object {
        private fun onWifi(context: Context): Boolean {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }

        /** On Wi-Fi or Ethernet, or sharing this phone's hotspot (the PC may be on it): a home network the PC can be on. */
        fun onHomeNetwork(context: Context): Boolean {
            if (onWifi(context)) return true
            return runCatching {
                java.net.NetworkInterface.getNetworkInterfaces().toList().any { nic ->
                    nic.isUp && !nic.isLoopback && !nic.name.startsWith("rmnet") && !nic.name.startsWith("ccmni") &&
                        nic.inetAddresses.toList().any { it is java.net.Inet4Address && it.isSiteLocalAddress }
                }
            }.getOrDefault(false)
        }

        fun startIfWanted(context: Context) {
            val store = Store.get(context)
            if (!store.stayConnected || store.pc == null) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, LinkService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LinkService::class.java))
        }
    }
}
