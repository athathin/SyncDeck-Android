package com.athathin.syncdeck

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.provider.CallLog
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.athathin.syncdeck.data.Api
import com.athathin.syncdeck.data.NotPairedException
import com.athathin.syncdeck.data.PastCall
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
        registerReceiver(power, IntentFilter(Intent.ACTION_POWER_CONNECTED).apply { addAction(Intent.ACTION_POWER_DISCONNECTED) })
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
        watchCalls()
        if (loop?.isActive != true) loop = scope.launch { run() }
        else wake.trySend(Unit)
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(power) }
        if (watching) contentResolver.unregisterContentObserver(callLog)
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
                // a notification gone already counts as done; a call that couldn't start, or an app that may not open, is said to have failed
                val shut = listener?.mayNotOpen(c) == true   // the PC says what to allow
                val ok = !shut && when (c.kind) {
                    PcCommand.DIAL -> Calls.dial(this, c.text.orEmpty())
                    PcCommand.PHOTOS -> PhotoSession.start(this, scope, api)
                    else -> listener?.perform(c) ?: false
                }
                if (!ok && (shut || c.isCall || c.kind == PcCommand.PHOTOS)) failed += c.id
                performed += c.id
                while (performed.size > 200) performed.remove(performed.first())
            }
            done += c.id
        }
        runCatching { api.notifyDone(done, failed) }
    }

    private var telling: Job? = null

    /** The charger came or went: the PC hears it now, and not with the next question, which can be most of a minute away. */
    private val power = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            telling?.cancel()
            telling = scope.launch {
                delay(400)   // Android says this a moment before the battery's own state follows
                if (!connected) return@launch
                val api = Engine.api(this@LinkService) ?: return@launch
                runCatching { api.state(battery = Power.battery(this@LinkService)) }
            }
        }
    }
    /** The PC shows the last calls. */
    @Volatile private var wantsCalls = false
    private var watching = false
    private var logging: Job? = null
    private val callLog = object : ContentObserver(null) {
        override fun onChange(self: Boolean) = tellCalls()
    }

    /** Hears of new calls from now on, once Android lets it. */
    private fun watchCalls() {
        if (!watching && Calls.has(this, android.Manifest.permission.READ_CALL_LOG))
            watching = runCatching { contentResolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, callLog) }.isSuccess
        tellCalls()
    }

    /** The last calls, for the PC to show. One call changes the log several times: they are told together. */
    @Synchronized private fun tellCalls() {
        logging?.cancel()
        logging = scope.launch {
            delay(1_000)
            if (!connected || !wantsCalls) return@launch   // they are sent on the first contact
            val api = Engine.api(this@LinkService) ?: return@launch
            sendCalls(api)
        }
    }

    /** What the PC was told last; null when it has to hear them whatever they are. */
    private var told: List<PastCall>? = null
    private val sending = Any()
    private fun sendCalls(api: Api, first: Boolean = false) = synchronized(sending) {
        if (first) told = null
        val calls = Calls.recent(this)
        if (calls != told) runCatching { api.calls(calls) }.onSuccess { told = calls }
    }

    /** The PC answered the last time it was asked. */
    @Volatile private var connected = false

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
                connected = false
                backoff = 5_000L
                withTimeoutOrNull(60_000L) { wake.receive() }   // a hotspot starting isn't a network change: look again each minute
                continue
            }
            val api = Engine.api(this) ?: break
            try {
                val state = api.state(rev, Power.battery(this))
                connected = true
                say("Connected to ${state.pc}")
                backoff = 5_000L
                carryOut(api, state)
                if (state.rev != rev) {
                    val first = rev == null
                    rev = state.rev
                    if (first && state.calls) {
                        store.state = state
                        MirrorListener.instance?.callsAgain()
                    }
                    if (first && state.calls) runCatching { Calls.sendContacts(this, api) }
                    wantsCalls = state.calls && state.recentCalls
                    if (first && wantsCalls) sendCalls(api, first = true)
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
                connected = false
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
