package app.rivo.vpn

import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.ssh.transport.SshDialer
import app.rivo.vpn.engine.ssh.transport.SshTlsType
import app.rivo.vpn.engine.ssh.transport.SshTransportSettings
import app.rivo.vpn.engine.ssh.transport.TlsTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket

/**
 * The TLS layer in front of SSH.
 *
 * The offline rules are what these tests pin down: verification defaults to on,
 * the server name that is both presented and verified is explicit, and every
 * failure names the endpoint instead of collapsing into "connection failed".
 */
class SshTlsTransportTest {

    private fun sshConfig(protocolData: Map<String, String> = emptyMap()) = VpnConfig(
        name = "TLS SSH",
        protocol = VpnProtocol.SSH,
        host = "ssh.example.com",
        port = 22,
        username = "root",
        password = "secret",
        protocolData = protocolData,
    )

    @Test
    fun `a config that predates the TLS verify field keeps full verification`() {
        val settings = SshTransportSettings.from(sshConfig())
        assertTrue(settings.verifyCertificate)
        assertEquals(SshTlsType.NONE, settings.tlsType)
    }

    @Test
    fun `only an explicit opt-out disables verification`() {
        fun withVerify(value: String) = SshTransportSettings.from(
            sshConfig(mapOf(VpnConfig.KEY_SSH_TLS_TYPE to "TLS", VpnConfig.KEY_SSH_TLS_VERIFY to value)),
        ).verifyCertificate

        assertTrue(withVerify(""))
        assertTrue(withVerify("Verify"))   // the editor's literal option label
        assertTrue(withVerify("true"))
        assertFalse(withVerify("Do not verify")) // the editor's other option label
        assertFalse(withVerify("false"))
        assertFalse(withVerify("off"))
    }

    @Test
    fun `the SNI name wins when set, and falls back sensibly`() {
        val withSni = SshTransportSettings.from(
            sshConfig(
                mapOf(
                    VpnConfig.KEY_SSH_TLS_TYPE to "TLS",
                    VpnConfig.KEY_SSH_SNI to "cdn.example.com",
                    VpnConfig.KEY_SSH_TLS_HOST to "edge.example.net",
                ),
            ),
        )
        assertEquals("cdn.example.com", withSni.tlsServerName("ssh.example.com"))

        val withTlsHostOnly = SshTransportSettings.from(
            sshConfig(mapOf(VpnConfig.KEY_SSH_TLS_TYPE to "TLS", VpnConfig.KEY_SSH_TLS_HOST to "edge.example.net")),
        )
        assertEquals("edge.example.net", withTlsHostOnly.tlsServerName("ssh.example.com"))

        val neither = SshTransportSettings.from(
            sshConfig(mapOf(VpnConfig.KEY_SSH_TLS_TYPE to "TLS")),
        )
        assertEquals("ssh.example.com", neither.tlsServerName("ssh.example.com"))

        // TCP -> TLS -> proxy -> SSH: the TLS endpoint is the proxy front.
        val viaProxy = SshTransportSettings.from(
            sshConfig(
                mapOf(
                    VpnConfig.KEY_SSH_TLS_TYPE to "TLS",
                    VpnConfig.KEY_SSH_PROXY_TYPE to "HTTP",
                    VpnConfig.KEY_SSH_PROXY_HOST to "proxy.example.com",
                    VpnConfig.KEY_SSH_PROXY_PORT to "8080",
                ),
            ),
        )
        assertEquals("proxy.example.com", viaProxy.tlsServerName("ssh.example.com"))
    }

    @Test
    fun `wildcard host matching follows RFC 6125`() {
        fun m(p: String, h: String) = TlsTransport.matchesWildcard(p, h)
        assertTrue(m("*.example.com", "a.example.com"))
        assertFalse(m("*.example.com", "a.b.example.com"))
        assertFalse(m("*.example.com", "example.com"))
        assertTrue(m("example.com", "example.com"))
        assertFalse(m("example.com", "a.example.com"))
        assertTrue(m("*.EXAMPLE.com", "a.example.COM"))
        assertFalse(m("*.example.com", "a.notexample.com"))
    }

    @Test
    fun `wrapping with an empty server name fails with a specific message`() {
        val failure = runCatching {
            TlsTransport.wrap(Socket(), "   ", verify = true, timeoutMs = 2_000)
        }.exceptionOrNull()
        assertTrue(failure is TlsTransport.TlsException)
        assertTrue(failure!!.message!!.contains("server name", ignoreCase = true))
    }

    @Test
    fun `a closed loopback port fails with the endpoint named, not a generic error`() {
        val spare = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val closedPort = spare.localPort
        spare.close()

        val failure = runCatching {
            TlsTransport.connect("127.0.0.1", closedPort, "127.0.0.1", verify = false, timeoutMs = 2_000, protector = null)
        }.exceptionOrNull()

        assertNotNull(failure)
        assertTrue(failure is TlsTransport.TlsException)
        assertTrue(failure!!.message!!.contains("127.0.0.1"))
        assertTrue(failure.message!!.contains(closedPort.toString()))
    }

    @Test
    fun `an unresolvable TLS host reports the name it could not resolve`() {
        // .invalid is reserved for exactly this (RFC 2606) and never resolves.
        val failure = runCatching {
            TlsTransport.connect("nonexistent.invalid", 443, "nonexistent.invalid", verify = true, timeoutMs = 4_000, protector = null)
        }.exceptionOrNull()

        assertNotNull(failure)
        // Either DNS refused it during TCP, or the TLS wrap rejected it — both
        // messages must name "nonexistent.invalid".
        assertTrue(failure!!.message!!.contains("nonexistent.invalid"))
    }

    @Test
    fun `a plaintext server answers the TLS handshake with a TLS error, never a generic one`() {
        // A "server" that just writes a banner, like an unauthenticated SSH daemon.
        val server = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val thread = Thread {
            runCatching {
                server.accept().use { socket ->
                    socket.getOutputStream().write("SSH-2.0-NotTls\r\n".toByteArray())
                    socket.getOutputStream().flush()
                    Thread.sleep(2_000)
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            val failure = runCatching {
                TlsTransport.connect("127.0.0.1", server.localPort, "x.test", verify = true, timeoutMs = 5_000, protector = null)
            }.exceptionOrNull()

            assertNotNull("a non-TLS peer must not survive the TLS layer", failure)
            assertTrue(failure!!.message!!.contains("TLS", ignoreCase = true))
            assertFalse(
                "the failure must be specific",
                failure.message!!.lowercase().contains("connection failed"),
            )
        } finally {
            runCatching { server.close() }
            thread.interrupt()
        }
    }

    @Test
    fun `the full dialer reports a TLS failure with the TLS stage, not a silent hang`() {
        val server = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val thread = Thread {
            runCatching {
                server.accept().use { socket ->
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".toByteArray())
                    socket.getOutputStream().flush()
                    Thread.sleep(2_000)
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            val dialer = SshDialer(
                settings = SshTransportSettings(
                    tlsType = SshTlsType.TLS,
                    sni = "x.test",
                    verifyCertificate = true,
                ),
                sshHost = "127.0.0.1",
                sshPort = server.localPort,
                timeoutMs = 5_000,
                protector = null,
            )
            val failure = runCatching { dialer.dial() }.exceptionOrNull()
            assertNotNull(failure)
            assertTrue(failure is SshDialer.DialException)
            assertTrue(failure!!.message!!.contains("TLS", ignoreCase = true))
        } finally {
            runCatching { server.close() }
            thread.interrupt()
        }
    }
}
