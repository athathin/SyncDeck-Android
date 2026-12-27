package com.athathin.syncdeck.data

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.time.Duration
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source

/** How full this phone is; the PC shows it. */
class Battery(val percent: Int, val charging: Boolean)

/**
 * Talking to SyncDeck on the paired PC. Every call goes over TLS to the pinned certificate with the phone's token. When the
 * address that worked last doesn't answer, the network is asked where the PC is, then its other known addresses are tried.
 * All calls block: run them off the main thread.
 */
class Api(private val pc: SavedPc, private val onHostsChanged: (List<String>) -> Unit = {}) {
    private val http: OkHttpClient = PinnedTrustManager.client(pc.fingerprint, readTimeoutSeconds = 30)
    // the state is asked for with ?wait=: the PC holds the answer up to 50 s, until something changes
    private val longPoll: OkHttpClient = http.newBuilder().readTimeout(Duration.ofSeconds(75)).build()
    @Volatile
    private var hosts = pc.hosts

    val pcName get() = pc.name

    /** Everything the phone follows; with [waitFor] (the revision it has) the PC answers when something changed. */
    fun state(waitFor: String? = null, battery: Battery? = null): PcState {
        val query = listOfNotNull(
            waitFor?.let { "wait=$it" },
            battery?.let { "battery=${it.percent}&charging=${if (it.charging) 1 else 0}" },
        ).joinToString("&")
        return decode(text(get("/api/state" + if (query.isEmpty()) "" else "?$query"), if (waitFor == null) http else longPoll))
    }

    fun list(folder: String): Listing = decode(text(get("/api/folders/$folder/list")))

    fun hash(folder: String, path: String): String =
        decode<HashAnswer>(text(get("/api/folders/$folder/hash?p=${enc(path)}"))).sha256

    /** Downloads a file into [target] (a temporary file: the caller puts it in place); returns the PC's time of it (ms). */
    fun download(folder: String, path: String, target: File, progress: (Long) -> Unit = {}): Long =
        fetch(get("/api/folders/$folder/file?p=${enc(path)}"), target, progress)

    /** Uploads [file] as [path]; [expect] is the PC file's state the phone saw ("size:ms" or "none"). */
    fun upload(folder: String, path: String, file: File, mtime: Long, expect: String): PutAnswer {
        val request = Request.Builder()
            .url(BASE + "/api/folders/$folder/file?p=${enc(path)}&m=$mtime&expect=${enc(expect)}")
            .put(file.asRequestBody(OCTETS))
        return decode(text(request))
    }

    fun delete(folder: String, path: String, expect: String) {
        text(Request.Builder().url(BASE + "/api/folders/$folder/file?p=${enc(path)}&expect=${enc(expect)}").delete())
    }

    fun report(folder: String, report: SyncReport) {
        text(post("/api/folders/$folder/report", json.encodeToString(report)))
    }

    /** Makes a folder on the PC (camera backup, or one started on the phone); returns its id. */
    fun newFolder(name: String?, direction: String?, kind: String = ""): String =
        decode<IdAnswer>(text(post("/api/folders", json.encodeToString(NewFolder(name, direction, kind))))).id

    fun changeFolder(folder: String, direction: String? = null, mirrorDeletes: Boolean? = null) {
        text(post("/api/folders/$folder", json.encodeToString(ChangeFolder(direction, mirrorDeletes))))
    }

    fun removeFolder(folder: String) {
        text(Request.Builder().url(BASE + "/api/folders/$folder").delete())
    }

    /** Quick send: a file for the PC's received folder. */
    fun send(name: String, size: Long, mtime: Long, open: () -> InputStream) {
        val body = object : RequestBody() {
            override fun contentType(): MediaType = OCTETS
            override fun contentLength() = if (size >= 0) size else -1
            override fun isOneShot() = false
            override fun writeTo(sink: BufferedSink) {
                open().use { sink.writeAll(it.source()) }
            }
        }
        text(Request.Builder().url(BASE + "/api/send?name=${enc(name)}" + (if (mtime > 0) "&m=$mtime" else "")).post(body))
    }

    fun clip(text: String) {
        text(post("/api/clip", json.encodeToString(ClipBody(text))))
    }

    /** One of the phone's notifications, to show on the PC. */
    fun notify(note: PhoneNote) {
        text(post("/api/notify", json.encodeToString(note)))
    }

    fun notifyRemove(key: String) {
        text(post("/api/notify/remove", json.encodeToString(KeyBody(key))))
    }

    /** The PC takes all of this phone's notifications away (mirroring turned off). */
    fun notifyClear() {
        text(post("/api/notify/clear", "{}"))
    }

    /** The phone's contacts (names and numbers), so calls can be started from the PC by name. */
    fun contacts(list: List<Contact>) {
        text(post("/api/contacts", json.encodeToString(ContactsBody(list))))
    }

    /** The last calls, all of them each time. */
    fun calls(list: List<PastCall>) {
        text(post("/api/calls", json.encodeToString(CallsBody(list))))
    }

    /** Commands from the state that were picked up; [failed]: those that couldn't be done (a call without permission, say). */
    fun notifyDone(ids: List<String>, failed: List<String> = emptyList()) {
        text(post("/api/notify/done", json.encodeToString(IdsBody(ids, failed))))
    }

    // ---------- photos ----------

    /** This phone's photos, for the PC's Photos page. */
    fun photos(list: List<PhonePhoto>) {
        text(post("/api/photos", json.encodeToString(PhotosBody(list))))
    }

    /** What the PC's Photos page wants next (the PC holds the answer up to 25 s). */
    fun photosNext(): PhotoAsks = decode(text(get("/api/photos/next"), longPoll))

    fun photoAnswer(ask: String, bytes: ByteArray) {
        text(Request.Builder().url("$BASE/api/photos/$ask").put(bytes.toRequestBody(OCTETS)))
    }

    fun photoAnswer(ask: String, file: File) {
        text(Request.Builder().url("$BASE/api/photos/$ask").put(file.asRequestBody(OCTETS)))
    }

    fun photoFailed(ask: String, error: String) {
        text(post("/api/photos/$ask/failed", json.encodeToString(ErrorAnswer(error))))
    }

    /** The PC's pictures. */
    fun pictures(): PcPictureList = decode(text(get("/api/pictures")))

    fun pictureThumb(id: String): ByteArray = call(get("/api/pictures/$id/thumb"), http) { it.body?.bytes() ?: ByteArray(0) }

    fun picture(id: String, target: File, progress: (Long) -> Unit) {
        fetch(get("/api/pictures/$id/file"), target, progress)
    }

    /** Into the PC's restore bin. */
    fun removePicture(id: String) {
        text(Request.Builder().url("$BASE/api/pictures/$id").delete())
    }

    fun fetchWaiting(id: String, target: File, progress: (Long) -> Unit = {}) {
        fetch(get("/api/outbox/$id"), target, progress)
    }

    fun doneWaiting(id: String) {
        text(post("/api/outbox/$id/done", "{}"))
    }

    fun unpair() {
        text(post("/api/unpair", "{}"))
    }

    // ---------- plumbing ----------


    private fun get(path: String) = Request.Builder().url(BASE + path).get()
    private fun post(path: String, body: String) = Request.Builder().url(BASE + path).post(body.toRequestBody(JSON_TYPE))

    private fun text(request: Request.Builder, client: OkHttpClient = http): String =
        call(request, client) { it.body?.string().orEmpty() }

    /** Streams the answer into [target] (the caller's temporary file); returns the PC's time of the file (ms, 0 if not given). */
    private fun fetch(request: Request.Builder, target: File, progress: (Long) -> Unit): Long = call(request, http) { response ->
        val body = response.body ?: throw IOException("Empty answer")
        val expected = body.contentLength()
        var done = 0L
        try {
            body.byteStream().use { input ->
                target.outputStream().use { out ->
                    val buffer = ByteArray(1 shl 16)
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (done - lastReport > 1 shl 20) { progress(done); lastReport = done }
                    }
                    out.fd.sync()
                }
            }
            if (expected >= 0 && done != expected) throw IOException("The file didn't arrive whole.")
        } catch (e: IOException) {
            target.delete()
            throw e
        }
        response.header("X-Mtime")?.toLongOrNull() ?: 0L
    }

    private fun <T> call(request: Request.Builder, client: OkHttpClient, read: (Response) -> T): T {
        val first = hosts.first()
        try {
            return send(client, first, request, read)
        } catch (e: IOException) {
            if (e is NotPairedException || e is PcException) throw e
            // asking first: an old address of a network that's gone takes seconds to give up on
            val found = discover(pc.port, timeoutMs = 1200, wanted = pc.fingerprint).firstOrNull { it.info.fingerprint == pc.fingerprint }?.host
            if (found != null && found != first) return send(client, found, request, read).also { remember(found) }
            for (other in hosts.filter { it != first }) {
                try {
                    return send(client, other, request, read).also { remember(other) }
                } catch (e2: IOException) {
                    if (e2 is NotPairedException || e2 is PcException) throw e2
                }
            }
            throw UnreachableException()
        }
    }

    private fun remember(host: String) {
        hosts = (listOf(host) + hosts.filter { it != host }).take(MAX_HOSTS)
        onHostsChanged(hosts)
    }

    private fun <T> send(client: OkHttpClient, host: String, builder: Request.Builder, read: (Response) -> T): T {
        val relative = builder.build().url
        val path = relative.encodedPath + (relative.encodedQuery?.let { "?$it" } ?: "")
        val request = builder.url("https://${bracket(host)}:${pc.port}$path")
            .header("Authorization", "Bearer ${pc.token}")
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 401) throw NotPairedException()
            if (!response.isSuccessful) {
                val text = response.body?.string().orEmpty()
                val message = runCatching { json.decodeFromString<ErrorAnswer>(text).error }.getOrNull()
                throw PcException(message?.ifEmpty { null } ?: "SyncDeck on the PC answered with an error (${response.code}).", response.code)
            }
            return read(response)
        }
    }

    companion object {
        /**
         * Reads the PC's JSON answer. One that can't be read (cut short: the PC was closing, say) is an IOException like any other
         * trouble reaching the PC, never a crash.
         */
        inline fun <reified T> decode(text: String): T =
            try {
                json.decodeFromString(text)
            } catch (e: IllegalArgumentException) {   // kotlinx.serialization's errors are IllegalArgumentExceptions
                throw PcException("The PC's answer was cut short. Is SyncDeck still running there?")
            }

        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private val OCTETS = "application/octet-stream".toMediaType()
        /** Requests are built against this placeholder; [send] puts the PC's address in. */
        private const val BASE = "https://pc"

        /** Addresses kept for the PC: a hotspot gives it a new one each time, old ones mustn't pile up. */
        private const val MAX_HOSTS = 4

        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        private fun bracket(host: String) = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host

        /** Pairs with the PC from the QR code: the first of its addresses that answers, pinned to the QR code's certificate. */
        fun pair(link: PairingLink, deviceName: String): SavedPc {
            val client = PinnedTrustManager.client(link.fingerprint)
            var lastError: IOException = UnreachableException()
            for (host in link.hosts) {
                try {
                    val answer = postPair(client, host, link.port, PairRequest(deviceName, secret = link.secret))
                    return SavedPc(answer.pc.ifEmpty { link.pc }, listOf(host) + link.hosts.filter { it != host },
                                   link.port, link.fingerprint, answer.token)
                } catch (e: PcException) {
                    throw e   // the PC answered: its other addresses would say the same
                } catch (e: IOException) {
                    lastError = e
                }
            }
            throw if (lastError is UnreachableException) lastError else UnreachableException()
        }

        /**
         * Pairs by the six-digit code with a PC found on the network (or typed by address). Its certificate is the one it shows
         * now ("trust on first use"): from then on the app talks only to that certificate.
         */
        fun pairWithCode(host: String, port: Int, code: String, deviceName: String): SavedPc {
            val firstLook = PinnedTrustManager(null)
            val info = try {
                PinnedTrustManager.client(firstLook).newCall(Request.Builder().url("https://${bracket(host)}:$port/api/info").build())
                    .execute().use { json.decodeFromString<PcInfo>(it.body?.string().orEmpty()) }
            } catch (e: IOException) {
                throw UnreachableException()
            } catch (e: Exception) {
                throw PcException("That address isn't SyncDeck on a PC.")
            }
            val fingerprint = firstLook.seen
            if (info.app != "SyncDeck" || fingerprint == null) throw PcException("That address isn't SyncDeck on a PC.")
            val answer = postPair(PinnedTrustManager.client(fingerprint), host, port, PairRequest(deviceName, code = code))
            return SavedPc(answer.pc.ifEmpty { info.pc }, listOf(host), port, fingerprint, answer.token)
        }

        private fun postPair(client: OkHttpClient, host: String, port: Int, body: PairRequest): PairAnswer {
            val request = Request.Builder().url("https://${bracket(host)}:$port/api/pair")
                .post(json.encodeToString(body).toRequestBody(JSON_TYPE)).build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val message = runCatching { json.decodeFromString<ErrorAnswer>(text).error }.getOrNull()
                    throw PcException(message?.ifEmpty { null } ?: "Pairing didn't work (${response.code}).", response.code)
                }
                return decode(text)
            }
        }

        /**
         * "Where is SyncDeck?": a broadcast on the home network; every SyncDeck answers with its info. The address is only a hint:
         * connections are still checked against the pinned certificate. Stops early once the PC with the fingerprint [wanted]
         * answered. Blocking.
         */
        fun discover(port: Int = DEFAULT_PORT, timeoutMs: Int = 1500, wanted: String? = null): List<FoundPc> {
            val found = linkedMapOf<String, FoundPc>()
            try {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    socket.soTimeout = 300
                    val message = "SyncDeck-Discover-1".toByteArray()
                    val everywhere = broadcasts()
                    val deadline = System.currentTimeMillis() + timeoutMs
                    var nextSend = 0L
                    val buffer = ByteArray(2048)
                    while (System.currentTimeMillis() < deadline) {
                        if (System.currentTimeMillis() >= nextSend) {
                            for (to in everywhere) runCatching { socket.send(DatagramPacket(message, message.size, to, port)) }
                            nextSend = System.currentTimeMillis() + 500
                        }
                        try {
                            val packet = DatagramPacket(buffer, buffer.size)
                            socket.receive(packet)
                            val info = runCatching { json.decodeFromString<PcInfo>(String(packet.data, 0, packet.length)) }.getOrNull()
                            val host = packet.address.hostAddress
                            if (info?.app == "SyncDeck" && host != null) {
                                found[info.fingerprint ?: host] = FoundPc(host, info)
                                if (wanted != null && info.fingerprint == wanted) break
                            }
                        } catch (_: SocketTimeoutException) {
                        }
                    }
                }
            } catch (_: IOException) {
            }
            return found.values.toList()
        }

        /**
         * Where to ask: the broadcast address of every local network the phone is on. 255.255.255.255 alone isn't enough: with the
         * phone's own hotspot on, Android sends it out over mobile data, and the PC on the hotspot never hears it.
         */
        private fun broadcasts(): List<InetAddress> {
            val local = runCatching {
                NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
                    .flatMap { nic -> nic.interfaceAddresses.mapNotNull { it.broadcast } }
            }.getOrDefault(emptyList())
            return (local + InetAddress.getByName("255.255.255.255")).distinct()
        }
    }
}

@Serializable
private data class PairRequest(val device: String, val secret: String? = null, val code: String? = null)

@Serializable
private data class NewFolder(val name: String?, val direction: String?, val kind: String)

@Serializable
private data class ChangeFolder(val direction: String?, val mirrorDeletes: Boolean?)

@Serializable
private data class ClipBody(val text: String)

@Serializable
private data class PhotosBody(val photos: List<PhonePhoto>)

@Serializable
private data class KeyBody(val key: String)

@Serializable
private data class IdsBody(val ids: List<String>, val failed: List<String> = emptyList())

@Serializable
private data class ContactsBody(val contacts: List<Contact>)

@Serializable
private data class CallsBody(val calls: List<PastCall>)
