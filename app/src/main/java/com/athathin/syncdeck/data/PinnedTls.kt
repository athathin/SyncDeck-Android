package com.athathin.syncdeck.data

import android.annotation.SuppressLint
import okhttp3.OkHttpClient
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Trusts exactly one certificate: the one whose SHA-256 fingerprint came in the QR code (or was seen when pairing by code).
 * SyncDeck's certificate is its own (no authority signed it), so comparing the whole certificate is the check instead: nothing
 * else on the network can pass for the PC. (Lint warns about every custom trust manager; this one rejects all but one.)
 *
 * With a null fingerprint it accepts any certificate but remembers it in [seen]: only used to read /api/info from a PC
 * found on the network while pairing by code ("trust on first use").
 */
@SuppressLint("CustomX509TrustManager")
class PinnedTrustManager(private val fingerprint: String?) : X509TrustManager {
    @Volatile
    var seen: String? = null
        private set

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("No certificate")
        val actual = fingerprintOf(leaf.encoded)
        seen = actual
        if (fingerprint != null && actual != fingerprint)
            throw CertificateException("This isn't the PC SyncDeck was paired with")
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("Not used")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    companion object {
        /** SHA-256, base64url without padding: the same text SyncDeck puts in the QR code. */
        fun fingerprintOf(der: ByteArray): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(der))

        fun client(trust: PinnedTrustManager, readTimeoutSeconds: Long = 15): OkHttpClient {
            val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
            return OkHttpClient.Builder()
                .sslSocketFactory(tls.socketFactory, trust)
                // the certificate names no address (the PC's address changes): the pinned fingerprint is the check instead
                .hostnameVerifier { _, _ -> true }
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
                .build()
        }

        fun client(fingerprint: String, readTimeoutSeconds: Long = 15) = client(PinnedTrustManager(fingerprint), readTimeoutSeconds)
    }
}
