package app.rivo.vpn.engine.ssh.transport

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory

/**
 * Wraps a plain TCP socket in TLS.
 *
 * Verification is on unless the config explicitly says otherwise, and when it
 * is on it is the platform's own trust store plus a hostname check against the
 * name we actually asked for — no "trust everything" shortcut anywhere in this
 * file. A handshake failure is surfaced as a specific message rather than an
 * IOException the user cannot act on.
 */
object TlsTransport {

    class TlsException(message: String, cause: Throwable? = null) : IOException(message, cause)

    /**
     * Performs the TLS handshake over [raw] and returns the encrypted socket.
     *
     * SNI is always set to [serverName]: many CDNs serve a different
     * certificate, or refuse the handshake outright, without it.
     */
    fun wrap(
        raw: Socket,
        serverName: String,
        verify: Boolean,
        timeoutMs: Int,
    ): SSLSocket {
        val name = serverName.removePrefix("[").removeSuffix("]").trim()
        if (name.isEmpty()) throw TlsException("TLS needs a server name (SNI), but the address is empty")

        val factory: SSLSocketFactory = try {
            if (verify) {
                val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
                // A null keystore means "the platform trust store", i.e. the
                // system's real CA set. Nothing is added and nothing is skipped.
                tmf.init(null as java.security.KeyStore?)
                SSLContext.getInstance("TLS").apply {
                    init(null, tmf.trustManagers, java.security.SecureRandom())
                }.socketFactory
            } else {
                // Documented advanced policy: the user turned verification off
                // on purpose. It is opt-in per config, never a fallback.
                val permissive = object : javax.net.ssl.X509TrustManager {
                    override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
                    override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }
                SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf(permissive), java.security.SecureRandom())
                }.socketFactory
            }
        } catch (e: Exception) {
            throw TlsException("Could not initialise TLS: ${e.message}", e)
        }

        val ssl = try {
            factory.createSocket(raw, name, raw.port, true) as SSLSocket
        } catch (e: Exception) {
            throw TlsException("Could not start TLS with $name: ${e.message}", e)
        }

        try {
            ssl.soTimeout = timeoutMs
            ssl.startHandshake()
            if (verify) verifyHostname(ssl, name)
            return ssl
        } catch (e: Exception) {
            runCatching { ssl.close() }
            if (e is TlsException) throw e
            throw TlsException(describe(e, name), e)
        }
    }

    /**
     * Turns a handshake failure into something the user can act on.
     *
     * The distinction that matters: a certificate problem means the server is
     * not who it claims to be *or* the clock/trust store is wrong, and that must
     * never look like a network glitch.
     */
    private fun describe(error: Throwable, name: String): String {
        val chain = generateSequence(error) { it.cause }.toList()
        val certError = chain.filterIsInstance<CertificateException>().firstOrNull()
        if (certError != null) {
            val detail = certError.message.orEmpty()
            val hint = when {
                detail.contains("No subject alternative", ignoreCase = true) ||
                    detail.contains("No name matching", ignoreCase = true) ->
                    "the certificate is not valid for \"$name\" — check the SNI value"
                detail.contains("expired", ignoreCase = true) ->
                    "the certificate has expired"
                detail.contains("PKIX", ignoreCase = true) || detail.contains("unable to find", ignoreCase = true) ->
                    "the certificate was not issued by a trusted authority"
                else -> detail.ifBlank { "the certificate was rejected" }
            }
            return "TLS certificate verification failed for \"$name\": $hint"
        }
        return when (error) {
            is SocketTimeoutException -> "TLS handshake with \"$name\" timed out"
            is javax.net.ssl.SSLHandshakeException ->
                "TLS handshake with \"$name\" failed: ${error.message ?: "no shared cipher"}"
            is javax.net.ssl.SSLException ->
                "TLS error with \"$name\": ${error.message ?: "connection closed"}"
            else -> "TLS handshake with \"$name\" failed: ${error.message ?: error::class.simpleName}"
        }
    }

    /**
     * Post-handshake proof that the certificate we received is for [host].
     *
     * Not delegated to the platform because `endpointIdentificationAlgorithm`
     * only exists from API 24 while this app supports 21+. The checks here
     * follow RFC 6125 as browsers and OkHttp do them: one level of wildcard in
     * the leftmost label, exact IP match for IP hosts, subject CN only as a
     * fallback for certificates with no DNS SANs at all.
     */
    private fun verifyHostname(ssl: SSLSocket, host: String) {
        val chain = runCatching { ssl.session?.peerCertificates }.getOrNull()
            ?: throw TlsException(
                "TLS certificate verification failed for \"$host\": the server presented no certificate",
            )
        val certificate = chain.filterIsInstance<X509Certificate>().firstOrNull()
            ?: throw TlsException(
                "TLS certificate verification failed for \"$host\": unexpected certificate type",
            )
        val problem = hostnameProblem(certificate, host) ?: return
        throw TlsException(
            "TLS certificate verification failed for \"$host\": $problem — check the SNI value",
        )
    }

    /** null when the certificate is valid for [rawHost], otherwise why not. */
    internal fun hostnameProblem(certificate: X509Certificate, rawHost: String): String? {
        val host = rawHost.trim().trimEnd('.').removePrefix("[").removeSuffix("]").lowercase()
        val literal = runCatching { java.net.InetAddress.getByName(host) }.getOrNull()
        val isIp = literal != null &&
            (host.contains(':') || host.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")))

        val sans = runCatching { certificate.subjectAlternativeNames }.getOrNull().orEmpty()
        val dnsNames = mutableListOf<String>()
        val ipNames = mutableListOf<String>()
        for (entry in sans) {
            val values = entry as? List<*> ?: continue
            val type = (values.firstOrNull() as? Int) ?: continue
            val value = values.drop(1).firstOrNull()?.toString()?.trim().orEmpty()
            if (value.isEmpty()) continue
            when (type) {
                2 -> dnsNames += value.lowercase() // dNSName
                7 -> ipNames += value               // iPAddress
            }
        }

        if (isIp && literal != null) {
            val ok = ipNames.any { candidate ->
                runCatching { java.net.InetAddress.getByName(candidate) }.getOrNull() == literal
            }
            return if (ok) null else "certificate is not valid for IP $host"
        }
        if (dnsNames.isNotEmpty()) {
            return if (dnsNames.any { matchesWildcard(it, host) }) {
                null
            } else {
                "certificate is not valid for \"$host\""
            }
        }
        // No DNS SAN at all: fall back to the subject CN, as legacy clients do.
        val cn = subjectCn(certificate.subjectX500Principal?.name.orEmpty())?.lowercase()
        return if (cn != null && matchesWildcard(cn, host)) {
            null
        } else {
            "certificate is not valid for \"$host\""
        }
    }

    /** RFC 6125: exact match, or one wildcard covering exactly one leftmost label. */
    internal fun matchesWildcard(pattern: String, host: String): Boolean {
        val p = pattern.trim().lowercase()
        val h = host.trim().lowercase()
        if (!p.startsWith("*.")) return p == h
        val suffix = p.substring(1) // ".example.com"
        if (!h.endsWith(suffix)) return false
        val left = h.removeSuffix(suffix)
        return left.isNotEmpty() && !left.contains('.')
    }

    private fun subjectCn(dn: String): String? {
        // Minimal DN parser: split on commas that are not inside a quoted value.
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var escaped = false
        for (ch in dn) {
            when {
                escaped -> {
                    current.append(ch)
                    escaped = false
                }
                ch == '\\' -> {
                    current.append(ch)
                    escaped = true
                }
                ch == '"' -> {
                    inQuotes = !inQuotes
                    current.append(ch)
                }
                ch == ',' && !inQuotes -> {
                    parts += current.toString()
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        parts += current.toString()
        for (part in parts) {
            val trimmed = part.trim()
            if (trimmed.length > 3 && trimmed.regionMatches(0, "CN=", 0, 3, ignoreCase = true)) {
                return trimmed.substring(3).trim().trim('"')
            }
        }
        return null
    }

    /**
     * Opens a TCP connection to [host]:[port] and wraps it in TLS.
     *
     * Bypasses the VpnService protect() hook when [protector] is supplied so the
     * handshake does not route through the tunnel we are still building.
     */
    fun connect(
        host: String,
        port: Int,
        serverName: String,
        verify: Boolean,
        timeoutMs: Int,
        protector: ((Socket) -> Boolean)?,
    ): SSLSocket {
        val raw = Socket()
        try {
            protector?.invoke(raw)
            raw.tcpNoDelay = true
            val address = InetSocketAddress(host, port)
            if (address.isUnresolved) {
                throw TlsException("Could not resolve \"$host\"")
            }
            raw.connect(address, timeoutMs)
        } catch (e: Exception) {
            runCatching { raw.close() }
            if (e is TlsException) throw e
            throw TlsException(
                "Could not reach $host:$port over TCP: ${e.message ?: e::class.simpleName}", e,
            )
        }
        return wrap(raw, serverName, verify, timeoutMs)
    }

    /** Exposed for tests: does a resolved address list contain only literal IPs? */
    internal fun isLiteral(host: String): Boolean = runCatching {
        InetAddress.getByName(host).hostAddress
    }.isSuccess && (host.count { it == '.' } == 3 || host.contains(':'))
}
