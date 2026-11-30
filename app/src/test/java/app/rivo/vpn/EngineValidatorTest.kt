package app.rivo.vpn

import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.EngineValidator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineValidatorTest {

    private val validHexKey = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    private fun validConfig(): VpnConfig = VpnConfig(
        id = "c1",
        name = "DNSTT Node",
        protocol = VpnProtocol.DNSTT,
        host = "8.8.8.8",
        port = 53,
        username = "tunneluser",
        password = "tunnelpassword",
        extras = mapOf(
            VpnConfig.EXTRA_NAMESERVER to "t.example.com",
            VpnConfig.EXTRA_PUBLIC_KEY to validHexKey,
            VpnConfig.EXTRA_SSH_PORT to "22",
            VpnConfig.EXTRA_DNS_TRANSPORT to "udp",
            VpnConfig.EXTRA_TIMEOUT to "15",
            VpnConfig.EXTRA_KEEP_ALIVE to "30",
        ),
    )

    @Test
    fun `valid DNSTT SSH config returns no validation errors`() {
        val errors = EngineValidator.validate(validConfig())
        assertTrue("Expected no errors but got $errors", errors.isEmpty())
    }

    @Test
    fun `missing required fields and malformed keys are rejected`() {
        val bad = validConfig().copy(
            name = "  ",
            host = "bad host!!",
            username = "",
            password = "",
            extras = mapOf(
                VpnConfig.EXTRA_NAMESERVER to "notadomain",
                VpnConfig.EXTRA_PUBLIC_KEY to "1234",
                VpnConfig.EXTRA_SSH_PORT to "70000",
                VpnConfig.EXTRA_DNS_TRANSPORT to "doh",
                VpnConfig.EXTRA_DOH_URL to "http://insecure.example/dns-query",
                VpnConfig.EXTRA_TIMEOUT to "999",
                VpnConfig.EXTRA_KEEP_ALIVE to "-5",
            ),
        )
        val errors = EngineValidator.validate(bad)
        assertTrue(errors.any { it.contains("Remarks", ignoreCase = true) })
        assertTrue(errors.any { it.contains("DNS address", ignoreCase = true) })
        assertTrue(errors.any { it.contains("Nameserver", ignoreCase = true) })
        assertTrue(errors.any { it.contains("64 hex digits", ignoreCase = true) })
        assertTrue(errors.any { it.contains("Username", ignoreCase = true) })
        assertTrue(errors.any { it.contains("Password", ignoreCase = true) })
        assertTrue(errors.any { it.contains("SSH port", ignoreCase = true) })
        assertTrue(errors.any { it.contains("DoH URL", ignoreCase = true) })
        assertTrue(errors.any { it.contains("timeout", ignoreCase = true) })
        assertTrue(errors.any { it.contains("keepAlive", ignoreCase = true) })
    }

    @Test
    fun `private key PEM satisfies auth requirement without password`() {
        val pem = "-----BEGIN OPENSSH PRIVATE KEY-----\nabcd\n-----END OPENSSH PRIVATE KEY-----"
        val cfg = validConfig().copy(
            password = "",
            extras = validConfig().extras + (VpnConfig.EXTRA_PRIVATE_KEY to pem),
        )
        val errors = EngineValidator.validate(cfg)
        assertTrue("Expected valid PEM config, got $errors", errors.isEmpty())

        val badPem = cfg.copy(
            extras = validConfig().extras + (VpnConfig.EXTRA_PRIVATE_KEY to "not-a-pem"),
        )
        assertFalse(EngineValidator.validate(badPem).isEmpty())
    }

    @Test
    fun `IPv6 DNS resolver addresses with and without brackets or port validate cleanly`() {
        val bareIpv6 = validConfig().copy(host = "2001:4860:4860::8888")
        assertTrue("Expected bare IPv6 to validate, got ${EngineValidator.validate(bareIpv6)}", EngineValidator.validate(bareIpv6).isEmpty())

        val bracketedIpv6 = validConfig().copy(host = "[2001:4860:4860::8888]:853")
        assertTrue("Expected bracketed IPv6:port to validate, got ${EngineValidator.validate(bracketedIpv6)}", EngineValidator.validate(bracketedIpv6).isEmpty())

        val badIpv6Port = validConfig().copy(host = "[2001:4860:4860::8888]:99999")
        assertFalse(EngineValidator.validate(badIpv6Port).isEmpty())
    }
}
