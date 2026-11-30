package app.rivo.vpn

import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.dnstt.SshHostKeyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SshHostKeyStoreAndEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleConfig(nameserver: String = "t.example.com", pin: String = ""): VpnConfig {
        val extras = mutableMapOf(
            VpnConfig.EXTRA_NAMESERVER to nameserver,
            VpnConfig.EXTRA_PUBLIC_KEY to "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            VpnConfig.EXTRA_SSH_PORT to "22",
        )
        if (pin.isNotEmpty()) {
            extras[VpnConfig.EXTRA_HOST_KEY_FINGERPRINT] = pin
        }
        return VpnConfig(
            id = "ssh-test-1",
            name = "Test Node",
            protocol = VpnProtocol.DNSTT,
            host = "8.8.8.8",
            port = 53,
            username = "alice",
            password = "secret",
            extras = extras,
        )
    }

    @Test
    fun `TOFU host key store verifies first use, persists across reloads, and rejects mismatch`() {
        val dir = tempFolder.newFolder("files")
        val cfg = sampleConfig()
        val serverId = SshHostKeyStore.serverIdentityKey(cfg)
        val serverKeyA = ByteArray(48) { (it + 7).toByte() }
        val serverKeyB = ByteArray(48) { (it + 99).toByte() }

        val store1 = SshHostKeyStore(dir)
        assertEquals(SshHostKeyStore.CheckOutcome.FIRST_USE, store1.check(serverId, serverKeyA))

        // Failed auth before success must NOT have persisted key yet
        assertEquals(null, store1.getStoredFingerprint(serverId))

        // Record after successful connect
        store1.recordOnSuccess(serverId, serverKeyA)
        assertNotNull(store1.getStoredFingerprint(serverId))

        // Reload from app-private disk store
        val store2 = SshHostKeyStore(dir)
        assertEquals(SshHostKeyStore.CheckOutcome.MATCHED, store2.check(serverId, serverKeyA))
        assertEquals(SshHostKeyStore.CheckOutcome.MISMATCH, store2.check(serverId, serverKeyB))

        // Explicit pin mismatch is rejected even on first use
        val expectedFpA = SshHostKeyStore.formatSha256Fingerprint(serverKeyA)
        assertEquals(
            SshHostKeyStore.CheckOutcome.MISMATCH,
            store2.check("other|server", serverKeyB, pinnedFingerprint = expectedFpA),
        )
        assertEquals(
            SshHostKeyStore.CheckOutcome.FIRST_USE,
            store2.check("other|server", serverKeyA, pinnedFingerprint = expectedFpA),
        )
    }

    @Test
    fun `Formatters parses and formats IPv4, IPv6, and hostnames safely`() {
        assertTrue(Formatters.isIpv6Literal("2001:4860:4860::8888"))
        assertTrue(Formatters.isIpv6Literal("[::1]"))
        assertFalse(Formatters.isIpv6Literal("cafe.de"))
        assertFalse(Formatters.isIpv6Literal("8.8.8.8"))

        assertEquals("2001:4860:4860::8888" to 53, Formatters.parseHostAndOptionalPort("2001:4860:4860::8888", 53))
        assertEquals("2001:4860:4860::8888" to 853, Formatters.parseHostAndOptionalPort("[2001:4860:4860::8888]:853", 53))
        assertEquals("[2001:4860:4860::8888]:853", Formatters.formatHostPort("2001:4860:4860::8888", 853))
        assertEquals("8.8.8.8:53", Formatters.formatHostPort("8.8.8.8", 53))
    }
}
