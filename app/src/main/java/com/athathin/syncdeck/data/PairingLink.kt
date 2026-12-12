package com.athathin.syncdeck.data

import java.net.URLDecoder

/**
 * What the QR code shown by SyncDeck on the PC holds ("Pair a phone"):
 * syncdeck://pair?v=1&pc=MY-PC&hosts=192.168.1.20,10.0.0.5&port=47860&fp=<certificate SHA-256, base64url>&s=<one-time secret>
 */
data class PairingLink(
    val pc: String,
    val hosts: List<String>,
    val port: Int,
    val fingerprint: String,
    val secret: String,
) {
    companion object {
        /** The link's parts, or null when it isn't a SyncDeck pairing link. */
        fun parse(text: String?): PairingLink? {
            val link = text?.trim() ?: return null
            if (!link.startsWith("syncdeck://pair?", ignoreCase = true)) return null

            val query = link.substringAfter('?').split('&').mapNotNull { part ->
                val eq = part.indexOf('=')
                if (eq <= 0) null else part.substring(0, eq) to runCatching { URLDecoder.decode(part.substring(eq + 1), "UTF-8") }.getOrDefault("")
            }.toMap()

            if (query["v"] != "1") return null
            val hosts = query["hosts"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            val port = query["port"]?.toIntOrNull() ?: return null
            val fingerprint = query["fp"]?.takeIf { it.length in 40..50 } ?: return null
            val secret = query["s"]?.takeIf { it.isNotEmpty() } ?: return null
            if (hosts.isEmpty() || port !in 1..65535) return null

            return PairingLink(query["pc"].orEmpty().ifEmpty { "PC" }, hosts, port, fingerprint, secret)
        }
    }
}
