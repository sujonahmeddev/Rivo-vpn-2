package app.rivo.vpn.engine.ssh.transport

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.CertificateException
import app.rivo.vpn.engine.SshConnectStage

/**
 * Builds the TCP stream that SSH runs on, one layer at a time.
 *
 * The order is fixed by what the settings mean, and every layer reports its own
 * failures so the user sees "SOCKS5 proxy rejected the username or password"
 * rather than "Connection failed":
 *
 * ```
 * TCP ──► [TLS] ──► [HTTP CONNECT | SOCKS4 | SOCKS5] ──► [payload]? ──► SSH
 * ```
 *
 * When a payload is configured it is sent after the transport layers are
 * established — through the proxy when one is selected, directly to the
 * destination otherwise — and its response is validated before SSH starts.
 * With an HTTP proxy and no payload, the default CONNECT is sent instead and
 * carries `Proxy-Authorization` when proxy credentials are configured.
 *
 * TLS sits *outside* the proxy when both are configured: the proxy is reached
 * over TLS, and its CONNECT/SOCKS exchange happens inside that encrypted stream.
 * That is the only nesting that works with a TLS-terminating proxy endpoint, and
 * it is the one the specification describes (TCP → TLS → transport).
 */
class SshDialer(
    private val settings: SshTransportSettings,
    private val sshHost: String,
    private val sshPort: Int,
    private val timeoutMs: Int,
    private val protector: ((Socket) -> Boolean)?,
    private val onStage: ((SshConnectStage) -> Unit)? = null,
) {

    class DialException(
        message: String,
        cause: Throwable? = null,
        val stage: SshConnectStage = SshConnectStage.CONNECTING_TO_SERVER,
    ) : IOException(message, cause)

    /**
     * Opens the stream and leaves it positioned at the first SSH byte.
     *
     * On any failure the socket is closed before the exception propagates, so a
     * retry never inherits half-open sockets.
     */
    fun dial(): Socket {
        val (host, port) = settings.dialTarget(sshHost, sshPort)
        if (settings.proxyType == SshProxyType.NONE) {
            if (host.isEmpty()) {
                throw DialException("SSH server address must not be empty", null, SshConnectStage.CONNECTING_TO_SERVER)
            }
        } else {
            if (host.isEmpty()) {
                throw DialException("Proxy address must not be empty", null, SshConnectStage.RESOLVE_UPSTREAM_PROXY)
            }
            if (port !in 1..65535) {
                throw DialException("Proxy port must be 1-65535", null, SshConnectStage.RESOLVE_UPSTREAM_PROXY)
            }
        }

        var socket: Socket = connectTcp(host, port)

        try {
            if (settings.tlsType == SshTlsType.TLS) {
                onStage?.invoke(SshConnectStage.TLS_HANDSHAKE)
                val serverName = settings.tlsServerName(sshHost)
                socket = TlsTransport.wrap(socket, serverName, settings.verifyCertificate, timeoutMs)
            }

            when (settings.proxyType) {
                SshProxyType.NONE -> Unit
                // Handled by the payload step below: an HTTP proxy always gets
                // a request — the user's payload, or the default CONNECT.
                SshProxyType.HTTP -> Unit
                SshProxyType.SOCKS4 -> {
                    onStage?.invoke(SshConnectStage.NEGOTIATING_SOCKS4)
                    try {
                        SocksHandshake.connectSocks4(
                            input = socket.getInputStream(),
                            output = socket.getOutputStream(),
                            targetHost = sshHost,
                            targetPort = sshPort,
                            // SOCKS4's user id is optional; the proxy
                            // configuration's username doubles as it.
                            userId = settings.proxyUsername,
                        )
                    } catch (e: SocksHandshake.SocksException) {
                        throw DialException(e.message ?: "SOCKS4 negotiation failed", e, SshConnectStage.NEGOTIATING_SOCKS4)
                    }
                }
                SshProxyType.SOCKS5 -> {
                    onStage?.invoke(SshConnectStage.NEGOTIATING_SOCKS5)
                    try {
                        SocksHandshake.connectSocks5(
                            input = socket.getInputStream(),
                            output = socket.getOutputStream(),
                            targetHost = sshHost,
                            targetPort = sshPort,
                            username = settings.proxyUsername,
                            password = settings.proxyPassword,
                        )
                    } catch (e: SocksHandshake.SocksException) {
                        throw DialException(e.message ?: "SOCKS5 negotiation failed", e, SshConnectStage.NEGOTIATING_SOCKS5)
                    }
                }
            }

            // The transport hop is fixed; now the configured payload goes over
            // it (Mode C): through the proxy when one is selected, or straight
            // to the destination otherwise. An HTTP proxy always gets a
            // request — the user's payload, or the default CONNECT with proxy
            // authentication applied. Anything else without a payload sends
            // nothing, so Mode A stays a bare TCP stream into SSH.
            if (settings.proxyType == SshProxyType.HTTP || settings.payload.isNotBlank()) {
                negotiateHttp(socket)
            }

            // Whatever the deadline was for negotiation, hand the socket back
            // with no read timeout so SSH keepalive governs from here on.
            socket.soTimeout = 0
            return socket
        } catch (e: Exception) {
            runCatching { socket.close() }
            if (e is DialException) throw e
            if (e is TlsTransport.TlsException) throw DialException(e.message ?: "TLS failed", e, SshConnectStage.TLS_HANDSHAKE)
            if (e is CertificateException) throw DialException("Certificate validation failed", e, SshConnectStage.TLS_HANDSHAKE)
            throw DialException(e.message ?: "Transport setup failed", e)
        }
    }

    private fun connectTcp(host: String, port: Int): Socket {
        val tcpStage = if (settings.proxyType == SshProxyType.NONE) {
            SshConnectStage.CONNECTING_TO_SERVER
        } else {
            SshConnectStage.CONNECTING_TO_PROXY
        }
        onStage?.invoke(tcpStage)
        val addresses = try {
            InetAddress.getAllByName(host)
        } catch (e: Exception) {
            throw DialException("Could not resolve \"$host\"", e, tcpStage)
        }
        if (addresses.isEmpty()) throw DialException("Could not resolve \"$host\"", null, tcpStage)

        val perAddress = (timeoutMs / addresses.size).coerceAtLeast(3_000)
        var last: Exception? = null
        for (address in addresses) {
            val candidate = Socket()
            try {
                protector?.invoke(candidate)
                candidate.tcpNoDelay = true
                candidate.soTimeout = timeoutMs
                candidate.connect(InetSocketAddress(address, port), perAddress)
                return candidate
            } catch (e: Exception) {
                runCatching { candidate.close() }
                last = e
            }
        }
        val reason = last
        val message = when (reason) {
            is java.net.SocketTimeoutException -> "Timed out connecting to $host:$port"
            is java.net.ConnectException -> "Connection refused by $host:$port"
            is java.net.NoRouteToHostException -> "No route to $host:$port"
            else -> "Could not connect to $host:$port (${reason?.message ?: "unknown error"})"
        }
        throw DialException(message, reason, tcpStage)
    }

    /**
     * Sends the configured HTTP CONNECT payload and validates the answer.
     *
     * The response is read before SSH starts (the `pre_request` position), and
     * reading stops exactly at the end of the response head, so any SSH bytes
     * the server has already sent stay in the stream for JSch to read.
     */
    private fun negotiateHttp(socket: Socket) {
        onStage?.invoke(SshConnectStage.SENDING_PAYLOAD)
        val targets = HttpConnectPayload.Targets(
            sshHost = sshHost,
            sshPort = sshPort,
            proxyHost = settings.proxyHost,
            proxyPort = settings.proxyPort,
        )

        val request = if (settings.payload.isBlank()) {
            // The default CONNECT must carry proxy credentials exactly like a
            // user-supplied payload — an HTTP proxy that requires auth would
            // otherwise answer 407 on a blank payload field.
            applyProxyAuth(HttpConnectPayload.defaultConnect(targets))
        } else {
            when (val check = HttpConnectPayload.validate(settings.payload, targets)) {
                is HttpConnectPayload.PayloadCheck.Invalid ->
                    throw DialException("Invalid HTTP payload: ${check.reason}", null, SshConnectStage.SENDING_PAYLOAD)
                HttpConnectPayload.PayloadCheck.Valid -> Unit
            }
            applyProxyAuth(HttpConnectPayload.build(settings.payload, targets))
        }

        val output: OutputStream = socket.getOutputStream()
        try {
            output.write(request.toByteArray(Charsets.ISO_8859_1))
            output.flush()
        } catch (e: IOException) {
            throw DialException("Could not send the payload to the proxy: ${e.message}", e, SshConnectStage.SENDING_PAYLOAD)
        }

        val input: InputStream = socket.getInputStream()
        onStage?.invoke(SshConnectStage.READING_PROXY_RESPONSE)
        when (val result = HttpConnectPayload.read(input, responseDeadlineMs(socket))) {
            is HttpConnectPayload.ReadResult.Parsed -> {
                val problem = HttpConnectPayload.checkResponse(settings.expected, result.response)
                if (problem != null) throw DialException(problem, null, SshConnectStage.READING_PROXY_RESPONSE)
            }
            is HttpConnectPayload.ReadResult.Malformed ->
                throw DialException("Unexpected HTTP response from proxy: ${result.reason}", null, SshConnectStage.READING_PROXY_RESPONSE)
            is HttpConnectPayload.ReadResult.Incomplete ->
                throw DialException(result.reason, null, SshConnectStage.READING_PROXY_RESPONSE)
        }
    }

    /**
     * Adds `Proxy-Authorization` when the user configured HTTP proxy
     * credentials and the payload does not already carry one — never a
     * duplicate header, and never a rewrite of what the user wrote.
     *
     * Only the HTTP proxy path carries this header: for SOCKS, authentication
     * happens inside the SOCKS handshake, and for a direct connection there is
     * no proxy to answer to — injecting it elsewhere would leak the proxy
     * credentials into a stream they were never meant for.
     */
    private fun applyProxyAuth(request: String): String {
        if (settings.proxyType != SshProxyType.HTTP) return request
        if (settings.proxyUsername.isEmpty() && settings.proxyPassword.isEmpty()) return request
        val headEnd = request.indexOf("\r\n\r\n")
        val head = if (headEnd < 0) request else request.substring(0, headEnd)
        if (head.contains("Proxy-Authorization:", ignoreCase = true)) return request

        val token = app.rivo.vpn.core.util.Base64Codec.encode(
            "${settings.proxyUsername}:${settings.proxyPassword}".toByteArray(Charsets.ISO_8859_1),
        )
        return if (headEnd < 0) {
            "$request\r\nProxy-Authorization: Basic $token\r\n\r\n"
        } else {
            request.substring(0, headEnd) +
                "\r\nProxy-Authorization: Basic $token" +
                request.substring(headEnd)
        }
    }

    private fun responseDeadlineMs(socket: Socket): Long {
        val configured = socket.soTimeout.toLong().takeIf { it > 0 } ?: timeoutMs.toLong()
        return configured.coerceIn(1_000L, 120_000L)
    }
}
