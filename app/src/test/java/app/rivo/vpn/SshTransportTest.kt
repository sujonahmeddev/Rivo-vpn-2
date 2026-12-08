package app.rivo.vpn

import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.ssh.transport.HttpConnectPayload
import app.rivo.vpn.engine.ssh.transport.SshDialer
import app.rivo.vpn.engine.ssh.transport.SshProxyType
import app.rivo.vpn.engine.ssh.transport.SshResponsePosition
import app.rivo.vpn.engine.ssh.transport.SshTlsType
import app.rivo.vpn.engine.ssh.transport.SshTransportSettings
import app.rivo.vpn.engine.ssh.transport.SshTransportValidator
import app.rivo.vpn.engine.ssh.transport.SocksHandshake
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The transport layers under SSH: payload substitution, HTTP response parsing,
 * SOCKS handshakes, and the settings/validation that drive them.
 *
 * Everything here runs against real sockets on loopback or real byte streams —
 * no mocks of the code under test, because the bugs worth catching in this
 * area (buffering past the response head, accepting a 407 as a tunnel) only
 * appear against real byte sequences.
 */
class SshTransportTest {

    private fun sshConfig(host: String = "ssh.example.com", port: Int = 22) = VpnConfig(
        name = "SSH",
        protocol = VpnProtocol.SSH,
        host = host,
        port = port,
        username = "root",
        password = "secret",
    )

    // ------------------------------------------------------------------
    // A. Payload substitution and validation
    // ------------------------------------------------------------------

    @Test
    fun `payload placeholders are replaced with the real values`() {
        val targets = HttpConnectPayload.Targets("ssh.example.com", 22, "proxy.example.com", 8080)
        val source = "CONNECT [host_port] HTTP/1.1\nHost: [host_port]\nProxy-Connection: Keep-Alive"

        val built = HttpConnectPayload.build(source, targets)

        assertFalse("literal placeholder text must never reach the server", built.contains("[host_port]"))
        assertTrue(built.startsWith("CONNECT ssh.example.com:22 HTTP/1.1\r\n"))
        assertTrue("header lines must be CRLF terminated", built.contains("\r\nHost: ssh.example.com:22\r\n"))
        assertTrue("request must end with a blank line", built.endsWith("\r\n\r\n"))
    }

    @Test
    fun `host and port placeholders work separately`() {
        val targets = HttpConnectPayload.Targets("203.0.113.9", 2222)
        val built = HttpConnectPayload.build("GET /[host]:[port] HTTP/1.1\nHost: [host]", targets)
        assertTrue(built.contains("/203.0.113.9:2222 HTTP/1.1"))
        assertTrue(built.contains("Host: 203.0.113.9"))
    }

    @Test
    fun `substitution is single pass, so a host containing placeholder text is safe`() {
        val targets = HttpConnectPayload.Targets("[port]", 22)
        val built = HttpConnectPayload.substitute("CONNECT [host_port]", targets)
        assertEquals("CONNECT [port]:22", built)
    }

    @Test
    fun `a structurally valid payload passes`() {
        val targets = HttpConnectPayload.Targets("ssh.example.com", 22)
        val ok = HttpConnectPayload.validate(
            "CONNECT [host_port] HTTP/1.1\nHost: [host_port]\nProxy-Connection: Keep-Alive",
            targets,
        )
        assertTrue(ok is HttpConnectPayload.PayloadCheck.Valid)
    }

    @Test
    fun `a payload without an HTTP version is rejected`() {
        val targets = HttpConnectPayload.Targets("ssh.example.com", 22)
        val bad = HttpConnectPayload.validate("CONNECT [host_port]", targets)
        assertTrue(bad is HttpConnectPayload.PayloadCheck.Invalid)
        assertTrue(
            (bad as HttpConnectPayload.PayloadCheck.Invalid).reason.contains("HTTP/1.1"),
        )
    }

    @Test
    fun `a header line without a colon is rejected`() {
        val targets = HttpConnectPayload.Targets("ssh.example.com", 22)
        val bad = HttpConnectPayload.validate(
            "CONNECT [host_port] HTTP/1.1\nHost [host_port]",
            targets,
        )
        assertTrue(bad is HttpConnectPayload.PayloadCheck.Invalid)
    }

    @Test
    fun `an unknown placeholder is preserved and sent literally`() {
        // The specification requires unknown placeholders to be preserved and
        // transmitted as-is — the server may use markers this app knows
        // nothing about, and refusing to send them would break those setups.
        val targets = HttpConnectPayload.Targets("ssh.example.com", 22)
        val check = HttpConnectPayload.validate(
            "CONNECT [host_port] HTTP/1.1\nX-Origin: [nonsense]",
            targets,
        )
        assertTrue(check is HttpConnectPayload.PayloadCheck.Valid)
        val built = HttpConnectPayload.build(
            "CONNECT [host_port] HTTP/1.1\nX-Origin: [nonsense]",
            targets,
        )
        assertTrue(built.contains("CONNECT ssh.example.com:22 HTTP/1.1"))
        assertTrue(built.contains("X-Origin: [nonsense]"))
    }

    @Test
    fun `an empty payload is rejected`() {
        val targets = HttpConnectPayload.Targets("ssh.example.com", 22)
        assertTrue(
            HttpConnectPayload.validate("   \n ", targets) is HttpConnectPayload.PayloadCheck.Invalid,
        )
    }

    @Test
    fun `custom methods and headers are preserved exactly`() {
        val targets = HttpConnectPayload.Targets("ssh.example.com", 22)
        val source = "POST /tunnel HTTP/1.1\nHost: [host_port]\nX-Custom: keep  spacing\nUser-Agent: Rivo"
        val built = HttpConnectPayload.build(source, targets)
        assertTrue(built.startsWith("POST /tunnel HTTP/1.1"))
        assertTrue("custom header values must not be rewritten", built.contains("X-Custom: keep  spacing"))
        assertTrue(built.contains("User-Agent: Rivo"))
    }

    @Test
    fun `the default CONNECT request names the SSH target`() {
        val request = HttpConnectPayload.defaultConnect(HttpConnectPayload.Targets("ssh.example.com", 2200))
        assertTrue(request.startsWith("CONNECT ssh.example.com:2200 HTTP/1.1\r\n"))
        assertTrue(request.contains("Host: ssh.example.com:2200\r\n"))
    }

    // ------------------------------------------------------------------
    // B. Response parsing and validation
    // ------------------------------------------------------------------

    private fun readOf(raw: String): HttpConnectPayload.ReadResult =
        HttpConnectPayload.read(ByteArrayInputStream(raw.toByteArray(Charsets.ISO_8859_1)), 3_000)

    @Test
    fun `a 200 CONNECT response is parsed`() {
        val result = readOf("HTTP/1.1 200 Connection established\r\nX-Proxy: rivo\r\n\r\n")
        assertTrue(result is HttpConnectPayload.ReadResult.Parsed)
        val parsed = (result as HttpConnectPayload.ReadResult.Parsed).response
        assertEquals(200, parsed.statusCode)
        assertEquals("1.1", parsed.httpVersion)
        assertEquals("rivo", parsed.headers["x-proxy"])
    }

    @Test
    fun `reading stops exactly at the end of the response head`() {
        // The server already sent SSH bytes; they must remain in the stream.
        val stream = ByteArrayInputStream(
            "HTTP/1.1 200 Connection established\r\n\r\nSSH-2.0-OpenSSH_9.6\r\n".toByteArray(Charsets.ISO_8859_1),
        )
        val result = HttpConnectPayload.read(stream, 3_000)
        assertTrue(result is HttpConnectPayload.ReadResult.Parsed)
        val remainder = stream.readBytes().toString(Charsets.ISO_8859_1)
        assertEquals(
            "the SSH banner must not be swallowed by the HTTP reader",
            "SSH-2.0-OpenSSH_9.6\r\n",
            remainder,
        )
    }

    @Test
    fun `a 407 is rejected with an authentication message`() {
        val result = readOf("HTTP/1.1 407 Proxy Authentication Required\r\n\r\n")
        val parsed = (result as HttpConnectPayload.ReadResult.Parsed).response
        val problem = HttpConnectPayload.checkResponse(
            HttpConnectPayload.parseExpected("200 Connection established")!!,
            parsed,
        )
        assertNotNull(problem)
        assertTrue(problem!!.contains("authentication", ignoreCase = true))
    }

    @Test
    fun `a body quoting 200 does not make a 407 look successful`() {
        // Substring searching would accept this; status-code comparison does not.
        val result = readOf(
            "HTTP/1.1 407 Proxy Authentication Required\r\n\r\n" +
                "<html><body>Expected HTTP/1.1 200 Connection established</body></html>",
        )
        val parsed = (result as HttpConnectPayload.ReadResult.Parsed).response
        assertEquals(407, parsed.statusCode)
        assertNotNull(
            HttpConnectPayload.checkResponse(
                HttpConnectPayload.parseExpected("200")!!,
                parsed,
            ),
        )
    }

    @Test
    fun `a matching status is accepted`() {
        val result = readOf("HTTP/1.1 200 OK\r\n\r\n")
        val parsed = (result as HttpConnectPayload.ReadResult.Parsed).response
        assertNull(
            HttpConnectPayload.checkResponse(HttpConnectPayload.parseExpected("200 Connection established")!!, parsed),
        )
    }

    @Test
    fun `a different 2xx than configured is still a mismatch`() {
        val result = readOf("HTTP/1.1 204 No Content\r\n\r\n")
        val parsed = (result as HttpConnectPayload.ReadResult.Parsed).response
        assertNotNull(
            HttpConnectPayload.checkResponse(HttpConnectPayload.parseExpected("200 Connection established")!!, parsed),
        )
    }

    @Test
    fun `a gateway error names the proxy's inability to reach the SSH server`() {
        val result = readOf("HTTP/1.1 502 Bad Gateway\r\n\r\n")
        val parsed = (result as HttpConnectPayload.ReadResult.Parsed).response
        val problem = HttpConnectPayload.checkResponse(HttpConnectPayload.parseExpected("200")!!, parsed)!!
        assertTrue(problem.contains("SSH address", ignoreCase = true))
    }

    @Test
    fun `a non-HTTP answer is malformed, not success`() {
        val result = readOf("SSH-2.0-OpenSSH_9.6\r\n\r\n")
        assertTrue(result is HttpConnectPayload.ReadResult.Malformed)
    }

    @Test
    fun `an incomplete response is reported as such`() {
        val result = readOf("HTTP/1.1 200 Connection established\r\nX-Proxy: rivo\r\n")
        assertTrue(result is HttpConnectPayload.ReadResult.Incomplete)
    }

    @Test
    fun `an empty answer is incomplete`() {
        val result = HttpConnectPayload.read(ByteArrayInputStream(ByteArray(0)), 1_000)
        assertTrue(result is HttpConnectPayload.ReadResult.Incomplete)
        assertTrue((result as HttpConnectPayload.ReadResult.Incomplete).reason.contains("without answering"))
    }

    @Test
    fun `a stalled server times out instead of hanging`() {
        // Two bytes, then a socket-level timeout — exactly what a real stalled
        // server does to a client with a deadline.
        val stalled = object : InputStream() {
            private val prefix = "HT".toByteArray()
            private var index = 0
            override fun read(): Int {
                if (index < prefix.size) return prefix[index++].toInt()
                throw java.net.SocketTimeoutException("timed out")
            }
        }
        val started = System.currentTimeMillis()
        val result = HttpConnectPayload.read(stalled, 300)
        val elapsed = System.currentTimeMillis() - started
        assertTrue(result is HttpConnectPayload.ReadResult.Incomplete || result is HttpConnectPayload.ReadResult.Malformed)
        assertTrue("must not block past the deadline", elapsed < 3_000)
    }

    @Test
    fun `expected status accepts a bare code and a full status line`() {
        assertEquals(200, HttpConnectPayload.parseExpected("200")!!.code)
        assertEquals(200, HttpConnectPayload.parseExpected("200 Connection established")!!.code)
        assertEquals(407, HttpConnectPayload.parseExpected("407 Proxy Authentication Required")!!.code)
        assertNull(HttpConnectPayload.parseExpected(""))
        assertNull(HttpConnectPayload.parseExpected("not a status"))
        assertNull(HttpConnectPayload.parseExpected("999999"))
    }

    @Test
    fun `the response head is bounded in size`() {
        val huge = "HTTP/1.1 200 OK\r\n" + "X-Filler: " + "a".repeat(20_000)
        val result = HttpConnectPayload.read(ByteArrayInputStream(huge.toByteArray()), 3_000)
        assertTrue(result is HttpConnectPayload.ReadResult.Malformed)
        assertTrue((result as HttpConnectPayload.ReadResult.Malformed).reason.contains("larger than"))
    }

    // ------------------------------------------------------------------
    // C. SOCKS4
    // ------------------------------------------------------------------

    private fun socks4Reply(code: Int) = byteArrayOf(0x00, code.toByte(), 0, 0, 0, 0, 0, 0)

    @Test
    fun `socks4 sends an IPv4 CONNECT and accepts status 90`() {
        val out = ByteArrayOutputStream()
        val input = ByteArrayInputStream(socks4Reply(90))
        SocksHandshake.connectSocks4(input, out, "203.0.113.5", 22, "rivo")

        val sent = out.toByteArray()
        assertEquals(0x04, sent[0].toInt())
        assertEquals(0x01, sent[1].toInt())
        assertEquals("port high byte", 0, sent[2].toInt())
        assertEquals("port low byte", 22, sent[3].toInt())
        // Octets of 203.0.113.5 are 203, 0, 113, 5.
        assertEquals(203, sent[4].toInt() and 0xFF)
        assertEquals(0, sent[5].toInt() and 0xFF)
        assertEquals(113, sent[6].toInt() and 0xFF)
        assertEquals(5, sent[7].toInt() and 0xFF)
        assertTrue("user id must be NUL terminated", sent.contains(0))
    }

    @Test
    fun `socks4a sends a hostname instead of resolving it locally`() {
        val out = ByteArrayOutputStream()
        SocksHandshake.connectSocks4(ByteArrayInputStream(socks4Reply(90)), out, "ssh.example.com", 22)
        val sent = out.toByteArray()
        // SOCKS4a marker 0.0.0.1 followed by the NUL-terminated name.
        assertEquals(0, sent[4].toInt())
        assertEquals(0, sent[5].toInt())
        assertEquals(0, sent[6].toInt())
        assertEquals(1, sent[7].toInt())
        val tail = sent.copyOfRange(9, sent.size).toString(Charsets.ISO_8859_1)
        assertTrue(tail.startsWith("ssh.example.com"))
    }

    @Test
    fun `socks4 rejection codes produce specific messages`() {
        val failure = runCatching {
            SocksHandshake.connectSocks4(ByteArrayInputStream(socks4Reply(91)), ByteArrayOutputStream(), "1.2.3.4", 22)
        }.exceptionOrNull()
        assertNotNull(failure)
        assertTrue("91 means the proxy could not reach the target", failure!!.message!!.contains("could not reach"))

        val ident = runCatching {
            SocksHandshake.connectSocks4(ByteArrayInputStream(socks4Reply(93)), ByteArrayOutputStream(), "1.2.3.4", 22)
        }.exceptionOrNull()
        assertTrue(ident!!.message!!.contains("ident"))
    }

    @Test
    fun `socks4 with a truncated reply fails instead of reading garbage`() {
        val failure = runCatching {
            SocksHandshake.connectSocks4(ByteArrayInputStream(byteArrayOf(0, 90)), ByteArrayOutputStream(), "1.2.3.4", 22)
        }.exceptionOrNull()
        assertNotNull(failure)
    }

    // ------------------------------------------------------------------
    // D. SOCKS5
    // ------------------------------------------------------------------

    @Test
    fun `socks5 without credentials offers only the no-auth method`() {
        val out = ByteArrayOutputStream()
        val input = ByteArrayInputStream(byteArrayOf(0x05, 0x00) + socks5Success())
        SocksHandshake.connectSocks5(input, out, "1.2.3.4", 22, "", "")
        val sent = out.toByteArray()
        assertEquals(0x05, sent[0].toInt())
        assertEquals(1, sent[1].toInt())
        assertEquals(0x00, sent[2].toInt())
    }

    @Test
    fun `socks5 with credentials offers username-password and logs in`() {
        val out = ByteArrayOutputStream()
        // greeting -> 0x05 0x02 ; auth reply -> 0x01 0x00 ; then CONNECT ok
        val input = ByteArrayInputStream(
            byteArrayOf(0x05, 0x02) + byteArrayOf(0x01, 0x00) + socks5Success(),
        )
        SocksHandshake.connectSocks5(input, out, "1.2.3.4", 22, "user", "pass")
        val sent = out.toByteArray()
        assertEquals(2, sent[1].toInt())
        assertTrue("must offer method 0x02", sent.contains(0x02.toByte()))
        val text = sent.toString(Charsets.ISO_8859_1)
        assertTrue("username must be sent", text.contains("user"))
        assertTrue("password must be sent", text.contains("pass"))
    }

    @Test
    fun `socks5 reports a rejected password specifically`() {
        val input = ByteArrayInputStream(byteArrayOf(0x05, 0x02) + byteArrayOf(0x01, 0x01))
        val failure = runCatching {
            SocksHandshake.connectSocks5(input, ByteArrayOutputStream(), "1.2.3.4", 22, "user", "wrong")
        }.exceptionOrNull()
        assertNotNull(failure)
        assertTrue(failure!!.message!!.contains("rejected the username or password"))
    }

    @Test
    fun `socks5 reports when every method is refused`() {
        val input = ByteArrayInputStream(byteArrayOf(0x05, 0xFF.toByte()))
        val failure = runCatching {
            SocksHandshake.connectSocks5(input, ByteArrayOutputStream(), "1.2.3.4", 22, "", "")
        }.exceptionOrNull()
        assertTrue(failure!!.message!!.contains("authentication method"))
    }

    @Test
    fun `socks5 sends a hostname as a domain-name address`() {
        val out = ByteArrayOutputStream()
        SocksHandshake.connectSocks5(
            ByteArrayInputStream(byteArrayOf(0x05, 0x00) + socks5Success()),
            out, "ssh.example.com", 22, "", "",
        )
        val sent = out.toByteArray()
        // After the 3-byte greeting: VER CMD RSV ATYP LEN NAME...
        val connect = sent.copyOfRange(3, sent.size)
        assertEquals("VER", 0x05, connect[0].toInt())
        assertEquals("CMD is CONNECT", 0x01, connect[1].toInt())
        assertEquals("address type must be domain-name", 0x03, connect[3].toInt())
        assertEquals("domain length", "ssh.example.com".length, connect[4].toInt())
    }

    @Test
    fun `socks5 sends an IPv6 literal as type 4`() {
        val out = ByteArrayOutputStream()
        SocksHandshake.connectSocks5(
            ByteArrayInputStream(byteArrayOf(0x05, 0x00) + socks5Success()),
            out, "2606:4700::1111", 22, "", "",
        )
        val sent = out.toByteArray()
        val connect = sent.copyOfRange(3, sent.size)
        assertEquals("address type must be IPv6", 0x04, connect[3].toInt())
    }

    @Test
    fun `socks5 connection-refused status is reported as such`() {
        val input = ByteArrayInputStream(byteArrayOf(0x05, 0x00) + byteArrayOf(0x05, 0x05, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
        val failure = runCatching {
            SocksHandshake.connectSocks5(input, ByteArrayOutputStream(), "1.2.3.4", 22, "", "")
        }.exceptionOrNull()
        assertTrue(failure!!.message!!.contains("refused"))
    }

    private fun socks5Success(): ByteArray =
        byteArrayOf(0x05, 0x00, 0x00, 0x01, 10, 0, 0, 1, 0, 0)

    // ------------------------------------------------------------------
    // E. Settings and validation
    // ------------------------------------------------------------------

    @Test
    fun `absent transport keys mean direct SSH with full verification`() {
        val settings = SshTransportSettings.from(sshConfig())
        assertEquals(SshProxyType.NONE, settings.proxyType)
        assertEquals(SshTlsType.NONE, settings.tlsType)
        assertTrue("verification must default to on", settings.verifyCertificate)
        assertEquals(SshResponsePosition.PRE_REQUEST, settings.responsePosition)
        assertEquals(200, settings.expected.code)
    }

    @Test
    fun `the dial target follows the configured layers`() {
        val direct = sshConfig()
        assertEquals("ssh.example.com" to 22, SshTransportSettings.from(direct).dialTarget("ssh.example.com", 22))

        val viaProxy = direct.copy(
            protocolData = mapOf(
                VpnConfig.KEY_SSH_PROXY_TYPE to "SOCKS5",
                VpnConfig.KEY_SSH_PROXY_HOST to "proxy.example.com",
                VpnConfig.KEY_SSH_PROXY_PORT to "1080",
            ),
        )
        assertEquals(
            "with a proxy the socket goes to the proxy, never the SSH host",
            "proxy.example.com" to 1080,
            SshTransportSettings.from(viaProxy).dialTarget("ssh.example.com", 22),
        )

        val viaTls = direct.copy(
            protocolData = mapOf(
                VpnConfig.KEY_SSH_TLS_TYPE to "TLS",
                VpnConfig.KEY_SSH_TLS_HOST to "cdn.example.com",
                VpnConfig.KEY_SSH_TLS_PORT to "443",
            ),
        )
        assertEquals(
            "TLS endpoint wins over the SSH address",
            "cdn.example.com" to 443,
            SshTransportSettings.from(viaTls).dialTarget("ssh.example.com", 22),
        )
    }

    @Test
    fun `only an explicit false disables certificate verification`() {
        fun configWith(value: String) = sshConfig().copy(
            protocolData = mapOf(VpnConfig.KEY_SSH_TLS_TYPE to "TLS", VpnConfig.KEY_SSH_TLS_VERIFY to value),
        )
        assertTrue(SshTransportSettings.from(configWith("")).verifyCertificate)
        assertTrue(SshTransportSettings.from(configWith("Verify")).verifyCertificate)
        assertTrue(SshTransportSettings.from(configWith("true")).verifyCertificate)
        assertFalse(SshTransportSettings.from(configWith("Do not verify")).verifyCertificate)
        assertFalse(SshTransportSettings.from(configWith("false")).verifyCertificate)
    }

    @Test
    fun `validation demands a saved proxy when none is selected`() {
        val config = sshConfig().copy(
            protocolData = mapOf(VpnConfig.KEY_SSH_PROXY_TYPE to "HTTP"),
        )
        val errors = SshTransportValidator.validate(config)
        assertTrue(errors.any { it.contains("No upstream proxy is configured") })
    }

    @Test
    fun `validation accepts a stored proxy reference without inline fields`() {
        val config = sshConfig().copy(
            protocolData = mapOf(
                VpnConfig.KEY_SSH_PROXY_TYPE to "HTTP",
                VpnConfig.KEY_SSH_PROXY_ID to "proxy-1",
            ),
        )
        assertEquals(emptyList<String>(), SshTransportValidator.validate(config))
    }

    @Test
    fun `validation rejects a proxy port out of range`() {
        val config = sshConfig().copy(
            protocolData = mapOf(
                VpnConfig.KEY_SSH_PROXY_TYPE to "HTTP",
                VpnConfig.KEY_SSH_PROXY_HOST to "proxy.example.com",
                VpnConfig.KEY_SSH_PROXY_PORT to "70000",
            ),
        )
        assertTrue(SshTransportValidator.validate(config).any { it.contains("Proxy port must be 1-65535") })
    }

    @Test
    fun `validation accepts an HTTP payload on a SOCKS proxy`() {
        // With the transport rework, the payload is sent over the SOCKS tunnel
        // after the handshake — this is Mode C of the specification, so the
        // combination is valid and must not produce a validation error.
        val config = sshConfig().copy(
            protocolData = mapOf(
                VpnConfig.KEY_SSH_PROXY_TYPE to "SOCKS5",
                VpnConfig.KEY_SSH_PROXY_HOST to "proxy.example.com",
                VpnConfig.KEY_SSH_PROXY_PORT to "1080",
                VpnConfig.KEY_SSH_PAYLOAD to "CONNECT [host_port] HTTP/1.1",
            ),
        )
        val errors = SshTransportValidator.validate(config)
        assertTrue(
            "payload-on-SOCKS must not be rejected, got: $errors",
            errors.none { it.contains("payload", ignoreCase = true) },
        )
    }

    @Test
    fun `validation rejects an unreadable response status`() {
        val config = sshConfig().copy(
            protocolData = mapOf(VpnConfig.KEY_SSH_RESPONSE_STATUS to "whatever"),
        )
        assertTrue(SshTransportValidator.validate(config).any { it.contains("Response Status") })
    }

    @Test
    fun `validation rejects a proxy password without a username`() {
        val config = sshConfig().copy(
            protocolData = mapOf(
                VpnConfig.KEY_SSH_PROXY_TYPE to "SOCKS5",
                VpnConfig.KEY_SSH_PROXY_HOST to "proxy.example.com",
                VpnConfig.KEY_SSH_PROXY_PORT to "1080",
                VpnConfig.KEY_SSH_PROXY_PASSWORD to "orphan",
            ),
        )
        assertTrue(
            SshTransportValidator.validate(config).any { it.contains("needs a proxy username") },
        )
    }

    @Test
    fun `a clean direct SSH config validates`() {
        assertEquals(emptyList<String>(), SshTransportValidator.validate(sshConfig()))
    }

    @Test
    fun `a fully configured proxy and TLS config validates`() {
        val config = sshConfig().copy(
            protocolData = mapOf(
                VpnConfig.KEY_SSH_PROXY_TYPE to "HTTP",
                VpnConfig.KEY_SSH_PROXY_HOST to "proxy.example.com",
                VpnConfig.KEY_SSH_PROXY_PORT to "8080",
                VpnConfig.KEY_SSH_PROXY_USERNAME to "user",
                VpnConfig.KEY_SSH_PROXY_PASSWORD to "pass",
                VpnConfig.KEY_SSH_PAYLOAD to "CONNECT [host_port] HTTP/1.1\nHost: [host_port]",
                VpnConfig.KEY_SSH_TLS_TYPE to "TLS",
                VpnConfig.KEY_SSH_SNI to "cdn.example.com",
                VpnConfig.KEY_SSH_TLS_VERIFY to "Verify",
            ),
        )
        assertEquals(emptyList<String>(), SshTransportValidator.validate(config))
    }

    // ------------------------------------------------------------------
    // F. End-to-end dialer against real loopback servers
    // ------------------------------------------------------------------

    /** A one-shot server that runs [handler] on an accepted socket. */
    private fun serve(handler: (Socket) -> Unit): Pair<ServerSocket, Thread> {
        val server = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val thread = Thread {
            runCatching {
                server.accept().use(handler)
            }
        }.apply { isDaemon = true; start() }
        return server to thread
    }

    @Test
    fun `the dialer sends the payload and accepts a 200`() {
        val received = CountDownLatch(1)
        var captured = ""
        val (server, thread) = serve { socket ->
            val input = socket.getInputStream()
            val builder = StringBuilder()
            while (!builder.contains("\r\n\r\n")) {
                val b = input.read()
                if (b < 0) break
                builder.append(b.toChar())
            }
            captured = builder.toString()
            socket.getOutputStream().apply {
                write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
                write("SSH-2.0-Rivo\r\n".toByteArray())
                flush()
            }
            received.countDown()
            Thread.sleep(200)
        }
        try {
            val dialer = SshDialer(
                settings = SshTransportSettings(
                    proxyType = SshProxyType.HTTP,
                    proxyHost = "127.0.0.1",
                    proxyPort = server.localPort,
                    payload = "CONNECT [host_port] HTTP/1.1\nHost: [host_port]",
                ),
                sshHost = "ssh.example.com",
                sshPort = 22,
                timeoutMs = 5_000,
                protector = null,
            )
            val socket = dialer.dial()
            assertTrue(received.await(5, TimeUnit.SECONDS))
            assertTrue("the CONNECT target must be the SSH server", captured.contains("CONNECT ssh.example.com:22"))
            val banner = ByteArray(14)
            var read = 0
            socket.soTimeout = 2_000
            while (read < banner.size) {
                val n = socket.getInputStream().read(banner, read, banner.size - read)
                if (n < 0) break
                read += n
            }
            socket.close()
            assertEquals(
                "the SSH banner must survive the HTTP layer",
                "SSH-2.0-Rivo\r\n",
                banner.copyOf(read).toString(Charsets.ISO_8859_1),
            )
        } finally {
            runCatching { server.close() }
            thread.interrupt()
        }
    }

    @Test
    fun `direct mode sends the configured payload before SSH starts`() {
        var captured = ""
        val (server, thread) = serve { socket ->
            val input = socket.getInputStream()
            val builder = StringBuilder()
            while (!builder.contains("\r\n\r\n")) {
                val b = input.read()
                if (b < 0) break
                builder.append(b.toChar())
            }
            captured = builder.toString()
            socket.getOutputStream().apply {
                write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
                write("SSH-2.0-DirectPayload\r\n".toByteArray())
                flush()
            }
            Thread.sleep(200)
        }
        try {
            val dialer = SshDialer(
                settings = SshTransportSettings(
                    // No proxy, no TLS — the payload goes straight to the
                    // destination the user configured.
                    proxyType = SshProxyType.NONE,
                    payload = "CONNECT [host_port] HTTP/1.1\nHost: [host_port]",
                ),
                sshHost = "127.0.0.1",
                sshPort = server.localPort,
                timeoutMs = 5_000,
                protector = null,
            )
            val socket = dialer.dial()
            socket.close()
            assertTrue(
                "the payload must reach the server, got: $captured",
                captured.contains("CONNECT 127.0.0.1:${server.localPort} HTTP/1.1"),
            )
        } finally {
            runCatching { server.close() }
            thread.interrupt()
        }
    }

    @Test
    fun `SOCKS5 carries the configured payload after the handshake`() {
        var captured = ""
        val (server, thread) = serve { socket ->
            val input = java.io.DataInputStream(socket.getInputStream())
            val output = socket.getOutputStream()
            // Greeting: version, method count, methods.
            input.readUnsignedByte() // version (0x05)
            val methodCount = input.readUnsignedByte()
            input.skipBytes(methodCount)
            // We require username/password.
            output.write(byteArrayOf(0x05, 0x02))
            // Sub-negotiation.
            input.readUnsignedByte() // version
            val userLen = input.readUnsignedByte()
            input.skipBytes(userLen)
            val passLen = input.readUnsignedByte()
            input.skipBytes(passLen)
            output.write(byteArrayOf(0x01, 0x00))
            // CONNECT request.
            input.readUnsignedByte() // version
            input.readUnsignedByte() // command
            input.readUnsignedByte() // reserved
            when (val atyp = input.readUnsignedByte()) {
                0x01 -> input.skipBytes(4)
                0x04 -> input.skipBytes(16)
                0x03 -> {
                    val len = input.readUnsignedByte()
                    input.skipBytes(len)
                }
                else -> error("unexpected ATYP $atyp")
            }
            input.skipBytes(2) // port
            output.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
            // The payload must arrive after the SOCKS exchange.
            val builder = StringBuilder()
            while (!builder.contains("\r\n\r\n")) {
                val b = input.read()
                if (b < 0) break
                builder.append(b.toChar())
            }
            captured = builder.toString()
            output.apply {
                write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
                write("SSH-2.0-SocksPayload\r\n".toByteArray())
                flush()
            }
            Thread.sleep(200)
        }
        try {
            val dialer = SshDialer(
                settings = SshTransportSettings(
                    proxyType = SshProxyType.SOCKS5,
                    proxyHost = "127.0.0.1",
                    proxyPort = server.localPort,
                    proxyUsername = "proxyuser",
                    proxyPassword = "proxypass",
                    payload = "CONNECT [host_port] HTTP/1.1\nHost: [host_port]",
                ),
                sshHost = "ssh.example.com",
                sshPort = 22,
                timeoutMs = 5_000,
                protector = null,
            )
            val socket = dialer.dial()
            socket.close()
            assertTrue(
                "the payload must be sent through the SOCKS tunnel, got: $captured",
                captured.contains("CONNECT ssh.example.com:22 HTTP/1.1"),
            )
        } finally {
            runCatching { server.close() }
            thread.interrupt()
        }
    }

    @Test
    fun `the default CONNECT carries proxy credentials when the payload is blank`() {
        var captured = ""
        val (server, thread) = serve { socket ->
            val input = socket.getInputStream()
            val builder = StringBuilder()
            while (!builder.contains("\r\n\r\n")) {
                val b = input.read()
                if (b < 0) break
                builder.append(b.toChar())
            }
            captured = builder.toString()
            socket.getOutputStream().apply {
                write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
                write("SSH-2.0-DefaultConnect\r\n".toByteArray())
                flush()
            }
            Thread.sleep(200)
        }
        try {
            val dialer = SshDialer(
                settings = SshTransportSettings(
                    proxyType = SshProxyType.HTTP,
                    proxyHost = "127.0.0.1",
                    proxyPort = server.localPort,
                    proxyUsername = "proxyuser",
                    proxyPassword = "proxypass",
                    // no payload: the default CONNECT must still authenticate
                ),
                sshHost = "ssh.example.com",
                sshPort = 22,
                timeoutMs = 5_000,
                protector = null,
            )
            val socket = dialer.dial()
            socket.close()
            val token = app.rivo.vpn.core.util.Base64Codec.encode(
                "proxyuser:proxypass".toByteArray(Charsets.ISO_8859_1),
            )
            assertTrue(captured.contains("CONNECT ssh.example.com:22 HTTP/1.1"))
            assertTrue(
                "default CONNECT must carry proxy credentials, got: $captured",
                captured.contains("Proxy-Authorization: Basic $token"),
            )
        } finally {
            runCatching { server.close() }
            thread.interrupt()
        }
    }

    @Test
    fun `the dialer rejects a 407 and closes the socket`() {
        val (server, thread) = serve { socket ->
            socket.getInputStream().read(ByteArray(256))
            socket.getOutputStream().apply {
                write("HTTP/1.1 407 Proxy Authentication Required\r\n\r\n".toByteArray())
                flush()
            }
            Thread.sleep(200)
        }
        try {
            val dialer = SshDialer(
                settings = SshTransportSettings(
                    proxyType = SshProxyType.HTTP,
                    proxyHost = "127.0.0.1",
                    proxyPort = server.localPort,
                    payload = "CONNECT [host_port] HTTP/1.1",
                ),
                sshHost = "ssh.example.com",
                sshPort = 22,
                timeoutMs = 5_000,
                protector = null,
            )
            val failure = runCatching { dialer.dial() }.exceptionOrNull()
            assertNotNull(failure)
            assertTrue(failure is SshDialer.DialException)
            assertTrue(failure!!.message!!.contains("authentication", ignoreCase = true))
        } finally {
            runCatching { server.close() }
            thread.interrupt()
        }
    }

    @Test
    fun `a dead proxy port reports a connection failure, not a hang`() {
        val spare = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val port = spare.localPort
        spare.close()
        val dialer = SshDialer(
            settings = SshTransportSettings(
                proxyType = SshProxyType.SOCKS5,
                proxyHost = "127.0.0.1",
                proxyPort = port,
            ),
            sshHost = "ssh.example.com",
            sshPort = 22,
            timeoutMs = 2_000,
            protector = null,
        )
        val failure = runCatching { dialer.dial() }.exceptionOrNull()
        assertNotNull(failure)
        assertTrue(
            "the message must name the endpoint",
            failure!!.message!!.contains("127.0.0.1"),
        )
    }

    @Test
    fun `direct mode connects without any negotiation`() {
        val (server, thread) = serve { socket ->
            socket.getOutputStream().write("SSH-2.0-Direct\r\n".toByteArray())
            socket.getOutputStream().flush()
            Thread.sleep(200)
        }
        try {
            val dialer = SshDialer(
                settings = SshTransportSettings(),
                sshHost = "127.0.0.1",
                sshPort = server.localPort,
                timeoutMs = 3_000,
                protector = null,
            )
            val socket = dialer.dial()
            socket.soTimeout = 2_000
            val buffer = ByteArray(15)
            val read = socket.getInputStream().read(buffer)
            socket.close()
            assertTrue(read > 0)
            assertTrue(buffer.copyOf(read).toString(Charsets.ISO_8859_1).startsWith("SSH-2.0-Direct"))
        } finally {
            runCatching { server.close() }
            thread.interrupt()
        }
    }
}
