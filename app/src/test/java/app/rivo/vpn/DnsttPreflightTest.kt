package app.rivo.vpn

import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.dnstt.DnsttPreflight
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for a bug that blocked every real DNSTT configuration.
 *
 * A DNSTT nameserver (`ns-premiusa2.vpnjantit.com`) is answered *inside* the
 * tunnel and normally has no public A record. Resolving it before connecting
 * therefore failed for valid configs with "Cannot resolve the tunnel
 * nameserver …", which was this app's bug, not the user's.
 */
class DnsttPreflightTest {

    private val hexKey = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    private fun config(
        host: String = "1.1.1.1:53",
        nameserver: String = "ns-premiusa2.vpnjantit.com",
        transport: String = "udp",
        locked: Boolean = false,
        publicKey: String = hexKey,
    ) = VpnConfig(
        id = "c1",
        name = "DNSTT Node",
        protocol = VpnProtocol.DNSTT,
        host = host,
        port = 53,
        locked = locked,
        username = "sujonahmed",
        password = "secret",
        extras = mapOf(
            VpnConfig.EXTRA_NAMESERVER to nameserver,
            VpnConfig.EXTRA_PUBLIC_KEY to publicKey,
            VpnConfig.EXTRA_SSH_PORT to "22",
            VpnConfig.EXTRA_DNS_TRANSPORT to transport,
            VpnConfig.EXTRA_TIMEOUT to "15",
            VpnConfig.EXTRA_KEEP_ALIVE to "30",
        ),
    )

    @Test
    fun `tunnel nameserver with no public A record is not an error`() {
        // Only the resolver is asked; the nameserver must never cause a failure.
        val asked = mutableListOf<String>()
        val result = DnsttPreflight.check(config()) { host ->
            asked += host
            false // nothing resolves in this test
        }
        assertNull("A nameserver must never block the connect", result)
        assertTrue("The nameserver must not even be looked up, asked=$asked", asked.isEmpty())
    }

    @Test
    fun `ip literal resolver needs no lookup and passes`() {
        val result = DnsttPreflight.check(config(host = "8.8.4.4:53")) { false }
        assertNull(result)
    }

    @Test
    fun `unresolvable hostname resolver is reported with the field name`() {
        val result = DnsttPreflight.check(config(host = "dns.example.com:53")) { false }
        assertTrue("Expected an error, got $result", result != null)
        assertTrue("Must name the bad field: $result", result!!.contains("DNS address"))
        assertTrue("Must suggest a fix: $result", result.contains("1.1.1.1"))
    }

    @Test
    fun `resolvable hostname resolver passes`() {
        val result = DnsttPreflight.check(config(host = "dns.example.com:53")) { true }
        assertNull(result)
    }

    @Test
    fun `doh transport skips the resolver check entirely`() {
        val asked = mutableListOf<String>()
        val result = DnsttPreflight.check(config(host = "dns.example.com", transport = "doh")) {
            asked += it
            false
        }
        assertNull(result)
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `truncated public key is rejected with its actual length`() {
        // The exact screenshot symptom: a copy that lost characters.
        val short = hexKey.take(40)
        val problem = DnsttPreflight.publicKeyProblem(short)
        assertTrue("Expected an error, got $problem", problem != null)
        assertTrue("Must state the real length: $problem", problem!!.contains("40"))
        assertTrue("Must name the field: $problem", problem.contains("Public key"))
    }

    @Test
    fun `public key with non-hex characters is rejected`() {
        val bad = "z" + hexKey.drop(1)
        val problem = DnsttPreflight.publicKeyProblem(bad)
        assertTrue("Expected an error, got $problem", problem != null)
        assertTrue("Must mention hex: $problem", problem!!.contains("hex"))
    }

    @Test
    fun `a correct 64 hex public key passes`() {
        assertNull(DnsttPreflight.publicKeyProblem(hexKey))
    }

    @Test
    fun `a truncated key is reported when the resolver is fine`() {
        // Isolate the key: a resolvable resolver must not hide a bad key.
        val result = DnsttPreflight.check(
            config(host = "dns.example.com:53", publicKey = hexKey.take(40)),
        ) { true }
        assertTrue("Expected the key error: $result",
            result != null && result.contains("Public key"))
    }

    @Test
    fun `when both the resolver and the key are wrong, the resolver wins`() {
        // Deliberate order, not an accident: dnstt-client must reach the resolver
        // before the key is ever used, so that is the first thing worth fixing.
        // Either message is honest; the point is that neither is silently skipped.
        val result = DnsttPreflight.check(
            config(host = "dns.example.com:53", publicKey = hexKey.take(40)),
        ) { false }
        assertTrue("Expected a resolver error: $result",
            result != null && result.contains("DNS address"))
        // And the key problem is still reachable once the resolver is fixed.
        val afterResolverFixed = DnsttPreflight.check(
            config(host = "dns.example.com:53", publicKey = hexKey.take(40)),
        ) { true }
        assertTrue("Key problem must surface next: $afterResolverFixed",
            afterResolverFixed != null && afterResolverFixed.contains("Public key"))
    }

    @Test
    fun `resolverProblem ignores the public key so the resolver is reported first`() {
        // Split out of check(): a bad resolver hostname must surface even when the
        // key is also wrong, otherwise the message blames the wrong field.
        val problem = DnsttPreflight.resolverProblem(
            config(host = "dns.example.com:53", publicKey = hexKey.take(10)),
        ) { false }
        assertTrue("Expected a resolver error, got $problem", problem != null)
        assertTrue("Must name the DNS field: $problem", problem!!.contains("DNS address"))
    }

    @Test
    fun `resolverProblem passes a delegated nameserver with no A record`() {
        // main's ProtocolEngineFixesTest relies on exactly this contract.
        val problem = DnsttPreflight.resolverProblem(
            config(host = "8.8.8.8:53", nameserver = "ns-delegated-no-a-record.invalid"),
        ) { false }
        assertNull("A DNSTT nameserver must never fail the resolver check", problem)
    }

    @Test
    fun `a locked config never leaks a literal into the message`() {
        val result = DnsttPreflight.check(config(host = "dns.example.com:53", locked = true)) { false }
        assertTrue("Expected an error, got $result", result != null)
        assertTrue("Literal host must not be echoed: $result", !result!!.contains("dns.example.com"))
    }
}
