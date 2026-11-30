package app.rivo.vpn

import app.rivo.vpn.core.fileformat.RivoExportOptions
import app.rivo.vpn.core.fileformat.RivoFileFormat
import app.rivo.vpn.core.fileformat.RivoReadResult
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.CredentialCipher
import app.rivo.vpn.core.security.DeviceTokenCodec
import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.data.db.RivoDatabase
import app.rivo.vpn.data.repository.ConfigRepository
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The .rivo Import flow, exercised exactly as ImportDialogHost drives it
 * (RivoFileFormat.read → ConfigRepository.importConfigs), without the Compose
 * dialog: Compose AlertDialogs do not settle under Robolectric's test clock, so
 * the dialog *rendering* stays in the owner's device checklist while every
 * branch's behaviour is asserted here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ImportFlowHeadlessTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private val deviceSeed = ByteArray(32) { 0x11 }
    private val deviceToken = DeviceTokenCodec.deriveToken(deviceSeed)

    private fun repository(db: RivoDatabase): ConfigRepository = ConfigRepository(
        db.configDao(),
        db.collectionDao(),
        CredentialCipher(deviceSeed),
    )

    private fun dnsttConfig(id: String, name: String): VpnConfig = VpnConfig(
        id = id,
        name = name,
        protocol = VpnProtocol.DNSTT,
        host = "8.8.8.8",
        port = 53,
        username = "alice",
        password = "secret-password",
        extras = mapOf(
            VpnConfig.EXTRA_NAMESERVER to "t.example.com",
            VpnConfig.EXTRA_PUBLIC_KEY to
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            VpnConfig.EXTRA_SSH_PORT to "22",
            VpnConfig.EXTRA_DNS_TRANSPORT to "udp",
        ),
    )

    private fun vlessConfig(id: String, name: String): VpnConfig = VpnConfig(
        id = id,
        name = name,
        protocol = VpnProtocol.VLESS,
        host = "edge.example.com",
        port = 443,
        protocolData = mapOf(
            VpnConfig.KEY_UUID to "bf000d23-0752-40b4-affe-68f7707a9661",
            VpnConfig.KEY_SECURITY to "reality",
            VpnConfig.KEY_SNI to "edge.example.com",
            // The strict validator requires these for Reality; a real server
            // always ships them in its share link.
            VpnConfig.KEY_REALITY_PUBLIC_KEY to
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            VpnConfig.KEY_REALITY_SHORT_ID to "ab12",
        ),
    )

    @Test
    fun `password protected file imports, then reports the duplicate on reimport`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context(), RivoDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val repo = repository(db)
            val bytes = RivoFileFormat.write(
                configs = listOf(dnsttConfig("import-flow-1", "Password Tunnel")),
                options = RivoExportOptions(title = "Valid Pack", password = "import-password"),
            )

            assertTrue(RivoFileFormat.read(bytes) is RivoReadResult.PasswordRequired)
            assertTrue(
                RivoFileFormat.read(bytes, password = "wrong-password") is RivoReadResult.BadPassword,
            )

            val read = RivoFileFormat.read(bytes, password = "import-password")
            assertTrue("expected success, got $read", read is RivoReadResult.Success)
            val success = read as RivoReadResult.Success
            assertTrue(success.viaPassword)
            assertFalse(success.viaRecipient)
            assertTrue(success.message.isNullOrEmpty())

            val first = repo.importConfigs(success.configs)
            assertEquals(1, first.imported.size)
            assertEquals(0, first.skippedDuplicates)
            assertEquals("Password Tunnel", repo.getAllConfigsOnce().single().name)

            // Re-importing the same file must not duplicate the config.
            val again = RivoFileFormat.read(bytes, password = "import-password") as RivoReadResult.Success
            val second = repo.importConfigs(again.configs)
            assertEquals(0, second.imported.size)
            assertEquals(1, second.skippedDuplicates)
            assertEquals(1, repo.getAllConfigsOnce().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `open export imports with no prompt and no lock`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context(), RivoDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val repo = repository(db)
            val bytes = RivoFileFormat.write(
                configs = listOf(dnsttConfig("import-open", "Open Tunnel")),
                options = RivoExportOptions(title = "Open Pack", password = null, recipients = emptyList()),
            )
            val read = RivoFileFormat.read(bytes)
            assertTrue(read is RivoReadResult.Success)
            val success = read as RivoReadResult.Success
            assertFalse(success.viaPassword)
            assertFalse(success.viaRecipient)

            val outcome = repo.importConfigs(success.configs)
            assertEquals(1, outcome.imported.size)
            assertFalse(outcome.imported.single().locked)
        } finally {
            db.close()
        }
    }

    @Test
    fun `recipient export imports for this device and is AccessDenied for another`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context(), RivoDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val repo = repository(db)
            val thisDevice = deviceToken
            val otherDevice = DeviceTokenCodec.deriveToken(ByteArray(32) { 0x7E.toByte() })
            val bytes = RivoFileFormat.write(
                configs = listOf(dnsttConfig("import-rec", "Recipient Tunnel")),
                options = RivoExportOptions(title = "For This Device", recipients = listOf(thisDevice)),
            )

            assertTrue(RivoFileFormat.read(bytes, deviceToken = otherDevice) is RivoReadResult.AccessDenied)

            val read = RivoFileFormat.read(bytes, deviceToken = thisDevice)
            assertTrue(read is RivoReadResult.Success)
            assertTrue((read as RivoReadResult.Success).viaRecipient)
            assertEquals(1, repo.importConfigs(read.configs).imported.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `expired file is rejected before any password prompt`() = runTest {
        val bytes = RivoFileFormat.write(
            configs = listOf(dnsttConfig("import-exp", "Expired Tunnel")),
            options = RivoExportOptions(
                title = "Expired Pack",
                password = "expired-password",
                expiresAt = System.currentTimeMillis() - 60_000L,
            ),
        )
        assertEquals(RivoReadResult.FileExpired, RivoFileFormat.read(bytes))
    }

    @Test
    fun `empty and corrupt files fail cleanly without touching the database`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context(), RivoDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val repo = repository(db)
            assertEquals(RivoReadResult.EmptyFile, RivoFileFormat.read(ByteArray(0)))
            assertTrue(RivoFileFormat.read("NOT-A-RIVO-FILE".toByteArray()) is RivoReadResult.InvalidFile)
            assertEquals(0, repo.getAllConfigsOnce().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `locked new protocol file arrives with lock and message, and leaks nothing when tested`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context(), RivoDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val repo = repository(db)
            val thisDevice = deviceToken
            val bytes = RivoFileFormat.write(
                configs = listOf(vlessConfig("import-vless", "Locked VLESS")),
                options = RivoExportOptions(
                    title = "Locked Pack",
                    recipients = listOf(thisDevice),
                    locked = true,
                    message = "Channel notice",
                    link = "https://example.org",
                ),
            )
            val read = RivoFileFormat.read(bytes, deviceToken = thisDevice)
            assertTrue(read is RivoReadResult.Success)
            val success = read as RivoReadResult.Success
            assertEquals("Channel notice", success.message)

            val outcome = repo.importConfigs(success.configs)
            assertTrue(
                "import rejected the locked VLESS config: imported=${outcome.imported.size} skipped=${outcome.skippedDuplicates}",
                outcome.imported.size == 1,
            )
            val imported = outcome.imported.single()
            assertEquals(VpnProtocol.VLESS, imported.protocol)
            assertTrue("locked not applied", imported.locked)
            assertEquals("Channel notice", imported.sourceMessage)
            assertEquals("https://example.org", imported.sourceLink)
            assertNotNull(imported.uuid)

            // Locked configs must not leak host/secrets through redactor paths.
            Redactor.setActiveLockedConfig(imported)
            val scrubbed = Redactor.redactForLocked(
                "connecting to ${imported.host} uuid=${imported.uuid}",
                imported,
            )
            Redactor.clearActiveLockedSecrets()
            assertFalse(scrubbed.contains("edge.example.com"))
            assertFalse(scrubbed.contains(imported.uuid!!))
        } finally {
            db.close()
        }
    }

    @Test
    fun `pasted share links create configs directly and duplicates are protocol aware`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context(), RivoDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val repo = repository(db)
            val links = listOf(
                "vless://bf000d23-0752-40b4-affe-68f7707a9661@edge.example.com:443?security=reality&sni=edge.example.com&type=tcp#Edge",
                "ss://YWVzLTI1Ni1nY206cGFzcw==@ss.example.com:8388#SS",
                "trojan://tj-pass@tj.example.com:443?sni=tj.example.com#Trojan",
            )
            for (link in links) {
                val protocol = app.rivo.vpn.core.model.ShareLinkCodec.detectProtocol(link)
                assertNotNull("no protocol detected for $link", protocol)
                val parsed = app.rivo.vpn.core.model.ShareLinkCodec.parse(link, protocol!!)
                assertTrue("parse failed for $link: $parsed", parsed is app.rivo.vpn.core.model.ShareLinkResult.Success)
                val candidate = (parsed as app.rivo.vpn.core.model.ShareLinkResult.Success).config
                val outcome = repo.importConfigs(listOf(candidate))
                assertEquals(1, outcome.imported.size)
            }
            assertEquals(3, repo.getAllConfigsOnce().size)

            // Same link again -> duplicate, no new row.
            val repeat = app.rivo.vpn.core.model.ShareLinkCodec.parse(
                links.first(),
                VpnProtocol.VLESS,
            ) as app.rivo.vpn.core.model.ShareLinkResult.Success
            val again = repo.importConfigs(listOf(repeat.config))
            assertEquals(0, again.imported.size)
            assertEquals(1, again.skippedDuplicates)
            assertEquals(3, repo.getAllConfigsOnce().size)
        } finally {
            db.close()
        }
    }
}
