package app.rivo.vpn

import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.CredentialCipher
import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.data.db.RivoDatabase
import app.rivo.vpn.data.repository.ConfigRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking

/**
 * Two behaviours that decide whether a shared file is actually useful:
 *
 *  * importing a file whose config you already have must still deliver the
 *    sender's notice (a duplicate used to be dropped whole), and
 *  * a locked configuration must not name its protocol anywhere — not in a log,
 *    not in a log tag, and not in the text of a failure reason.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ImportNoticeAndRedactionTest {

    private val seed = ByteArray(32) { it.toByte() }
    private lateinit var db: RivoDatabase

    private fun repository(): ConfigRepository {
        db = RivoDatabase.build(org.robolectric.RuntimeEnvironment.getApplication())
        return ConfigRepository(db.configDao(), db.collectionDao(), CredentialCipher(seed))
    }

    @After
    fun tearDown() {
        if (::db.isInitialized) db.close()
    }

    private fun config(
        id: String,
        locked: Boolean = false,
        host: String = "edge.example.com",
        message: String? = null,
        link: String? = null,
    ) = VpnConfig(
        id = id,
        name = "Office $id",
        protocol = VpnProtocol.VLESS,
        host = host,
        port = 443,
        username = "user",
        password = "super-secret",
        locked = locked,
        sourceMessage = message,
        sourceLink = link,
        protocolData = mapOf(VpnConfig.KEY_UUID to "11111111-2222-3333-4444-555555555555"),
    )

    @Test
    fun `importing a file whose config already exists still delivers the notice`() = runBlocking {
        val repo = repository()
        // The recipient already has this exact configuration, without a notice.
        repo.saveConfig(config(id = "existing"))

        val outcome = repo.importConfigs(
            listOf(config(id = "incoming", message = "Join the channel", link = "https://t.me/RivoDev")),
        )

        assertEquals("nothing new should be added", 0, outcome.imported.size)
        assertEquals(1, outcome.skippedDuplicates)
        assertEquals(1, outcome.updatedNotice)

        val stored = repo.getAllConfigsOnce().single()
        assertEquals("Join the channel", stored.sourceMessage)
        assertEquals("https://t.me/RivoDev", stored.sourceLink)
        // Credentials are untouched by the notice refresh.
        assertEquals("existing", stored.id)
        assertEquals("super-secret", stored.password)
    }

    @Test
    fun `a duplicate without a notice keeps whatever it already had`() = runBlocking {
        val repo = repository()
        repo.saveConfig(config(id = "existing", message = "Old notice", link = "https://old.example"))

        val outcome = repo.importConfigs(listOf(config(id = "incoming")))

        assertEquals(0, outcome.updatedNotice)
        val stored = repo.getAllConfigsOnce().single()
        assertEquals("Old notice", stored.sourceMessage)
        assertEquals("https://old.example", stored.sourceLink)
    }

    @Test
    fun `a fresh import keeps its notice`() = runBlocking {
        val repo = repository()
        val outcome = repo.importConfigs(
            listOf(config(id = "new", message = "Hello", link = "https://t.me/RivoDev")),
        )
        assertEquals(1, outcome.imported.size)
        assertEquals("Hello", repo.getAllConfigsOnce().single().sourceMessage)
    }

    @Test
    fun `a locked configuration scrubs its protocol from logs`() {
        val locked = config(id = "locked", locked = true)
        Redactor.setActiveLockedConfig(locked)
        try {
            val line = "dnstt + SSH tunnel established in 342 ms"
            val scrubbed = Redactor.redact(line)
            assertFalse("protocol leaked: $scrubbed", scrubbed.contains("SSH", ignoreCase = true))
            assertFalse("protocol leaked: $scrubbed", scrubbed.contains("dnstt", ignoreCase = true))
            // The useful part survives.
            assertTrue("timing was lost: $scrubbed", scrubbed.contains("342"))

            val tag = Redactor.redact("DNSTT+SSH")
            assertFalse("tag leaked the protocol: $tag", tag.contains("DNSTT", ignoreCase = true))

            val failure = Redactor.redact("Verifying SSH host key failed")
            assertFalse("failure reason named the protocol: $failure", failure.contains("SSH", ignoreCase = true))
            assertTrue("failure reason became useless: $failure", failure.contains("host key", ignoreCase = true))
        } finally {
            Redactor.clearActiveLockedSecrets()
        }
    }

    @Test
    fun `a locked configuration never shows its protocol in a connection stage`() {
        val locked = config(id = "locked", locked = true)
        Redactor.setActiveLockedConfig(locked)
        try {
            // Every stage the engines actually report, verbatim from
            // SshTunnelEngine / DnsSshEngine / SingBoxEngine / SshOnlyEngine.
            val reported = listOf(
                "Validating configuration",
                "Starting VPN service",
                "Connecting to DNS resolver",
                "Establishing DNSTT tunnel",
                "Verifying DNSTT server",
                "Establishing SSH connection",
                "Verifying SSH host key",
                "Authenticating SSH",
                "Initializing traffic forwarding",
            )
            for (stage in reported) {
                val shown = Redactor.scrubLockedStage(stage)
                assertFalse("stage leaked SSH: $stage -> $shown", shown.contains("ssh", ignoreCase = true))
                assertFalse("stage leaked DNSTT: $stage -> $shown", shown.contains("dnstt", ignoreCase = true))
                assertTrue("stage became empty: $stage", shown.isNotBlank())
            }

            // Still specific, and still explains what is happening.
            assertEquals("Verifying server identity", Redactor.scrubLockedStage("Verifying SSH host key"))
            assertEquals("Establishing tunnel session", Redactor.scrubLockedStage("Establishing SSH connection"))
            assertEquals("Authenticating with the server", Redactor.scrubLockedStage("Authenticating SSH"))

            // Protocol names in the sing-box family too.
            for (protocol in listOf("VLESS", "VMess", "Trojan", "Hysteria2", "TUIC", "WireGuard", "sing-box")) {
                val shown = Redactor.scrubLockedStage("Starting $protocol tunnel")
                assertFalse("stage leaked $protocol: $shown", shown.contains(protocol, ignoreCase = true))
            }
        } finally {
            Redactor.clearActiveLockedSecrets()
        }
    }

    @Test
    fun `locked log tags are neutralised for every engine`() {
        val locked = config(id = "locked", locked = true)
        Redactor.setActiveLockedConfig(locked)
        try {
            // The previous check only looked for "+", so these two leaked.
            val sshTag = Redactor.scrubLockedTag("SSH")
            val singBoxTag = Redactor.scrubLockedTag("sing-box")
            val combinedTag = Redactor.scrubLockedTag("DNSTT+SSH")
            for (tag in listOf(sshTag, singBoxTag, combinedTag)) {
                assertEquals("Tunnel", tag)
            }
            // Ordinary tags are left alone so Logs stay readable.
            assertEquals("VPN", Redactor.scrubLockedTag("VPN"))
        } finally {
            Redactor.clearActiveLockedSecrets()
        }
    }

    @Test
    fun `an unlocked configuration is logged verbatim`() {
        Redactor.clearActiveLockedSecrets()
        val line = "dnstt + SSH tunnel established in 342 ms"
        assertEquals(line, Redactor.redact(line))
    }

    @Test
    fun `killing the redactor restores plain text`() {
        val locked = config(id = "locked", locked = true)
        Redactor.setActiveLockedConfig(locked)
        Redactor.clearActiveLockedSecrets()
        val line = "Verifying SSH host key"
        assertEquals(line, Redactor.redact(line))
    }
}
