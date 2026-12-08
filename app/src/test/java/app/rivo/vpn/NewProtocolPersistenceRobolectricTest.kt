package app.rivo.vpn

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.rivo.vpn.core.fileformat.RivoExportOptions
import app.rivo.vpn.core.fileformat.RivoFileFormat
import app.rivo.vpn.core.fileformat.RivoReadResult
import app.rivo.vpn.core.model.ConfigSubtype
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.CredentialCipher
import app.rivo.vpn.data.db.RivoDatabase
import app.rivo.vpn.data.repository.ConfigRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * v4 → v5 is purely additive: an existing DNSTT + SSH row keeps every value,
 * and every new protocol round-trips through the database (including the
 * sub-type and the typed protocol payload, which is ciphered at rest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NewProtocolPersistenceRobolectricTest {

    private val uuid = "bf000d23-0752-40b4-affe-68f7707a9661"

    private fun sampleConfigs(): List<VpnConfig> = listOf(
        VpnConfig(
            id = "vless-1",
            name = "VLESS Edge",
            protocol = VpnProtocol.VLESS,
            host = "edge.example.com",
            port = 443,
            password = "",
            protocolData = mapOf(
                VpnConfig.KEY_UUID to uuid,
                VpnConfig.KEY_TRANSPORT to "ws",
                VpnConfig.KEY_SECURITY to "reality",
                VpnConfig.KEY_SNI to "edge.example.com",
                VpnConfig.KEY_REALITY_PUBLIC_KEY to "jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0",
                VpnConfig.KEY_REALITY_SHORT_ID to "ab12",
            ),
        ),
        VpnConfig(
            id = "vmess-1",
            name = "VMess Node",
            protocol = VpnProtocol.VMESS,
            host = "vm.example.com",
            port = 8443,
            protocolData = mapOf(
                VpnConfig.KEY_UUID to uuid,
                VpnConfig.KEY_ALTER_ID to "0",
                VpnConfig.KEY_ENCRYPT_METHOD to "auto",
            ),
        ),
        VpnConfig(
            id = "trojan-1",
            name = "Trojan Node",
            protocol = VpnProtocol.TROJAN,
            host = "tj.example.com",
            port = 443,
            password = "tj-pass",
        ),
        VpnConfig(
            id = "ss-1",
            name = "SS Node",
            protocol = VpnProtocol.SHADOWSOCKS,
            host = "ss.example.com",
            port = 8388,
            password = "ss-pass",
            subtype = ConfigSubtype.SS,
            protocolData = mapOf(VpnConfig.KEY_SS_METHOD to "aes-256-gcm"),
        ),
        VpnConfig(
            id = "ssr-1",
            name = "SSR Node",
            protocol = VpnProtocol.SHADOWSOCKS,
            host = "ssr.example.com",
            port = 9001,
            password = "ssr-pass",
            subtype = ConfigSubtype.SSR,
            protocolData = mapOf(
                VpnConfig.KEY_SS_METHOD to "aes-256-cfb",
                VpnConfig.KEY_SSR_PROTOCOL to "auth_aes128_md5",
                VpnConfig.KEY_SSR_OBFS to "tls1.2_ticket_auth",
            ),
        ),
        VpnConfig(
            id = "ss2022-1",
            name = "SS2022 Node",
            protocol = VpnProtocol.SHADOWSOCKS,
            host = "ss2.example.com",
            port = 8389,
            password = "ss2022-pass",
            subtype = ConfigSubtype.SS2022,
            protocolData = mapOf(VpnConfig.KEY_SS_METHOD to "2022-blake3-aes-256-gcm"),
        ),
        VpnConfig(
            id = "hy2-1",
            name = "HY2 Node",
            protocol = VpnProtocol.HYSTERIA2,
            host = "hy.example.com",
            port = 443,
            password = "hy-pass",
            protocolData = mapOf(
                VpnConfig.KEY_OBFS to "salamander",
                VpnConfig.KEY_OBFS_PASSWORD to "obfs-pass",
            ),
        ),
        VpnConfig(
            id = "tuic-1",
            name = "TUIC Node",
            protocol = VpnProtocol.TUIC,
            host = "tu.example.com",
            port = 443,
            password = "tu-pass",
            protocolData = mapOf(
                VpnConfig.KEY_UUID to uuid,
                VpnConfig.KEY_CONGESTION to "bbr",
            ),
        ),
        VpnConfig(
            id = "wg-1",
            name = "WG Node",
            protocol = VpnProtocol.WIREGUARD,
            host = "wg.example.com",
            port = 51820,
            password = "PRIVATEKEY",
            protocolData = mapOf(
                VpnConfig.KEY_PEER_PUBLIC_KEY to "PEERKEY",
                VpnConfig.KEY_PRESHARED_KEY to "PSK",
                VpnConfig.KEY_LOCAL_ADDRESS to "10.7.0.2/32",
                VpnConfig.KEY_WIREGUARD_MTU to "1420",
            ),
        ),
        VpnConfig(
            id = "socks-1",
            name = "SOCKS Node",
            protocol = VpnProtocol.PROXY,
            host = "px.example.com",
            port = 1080,
            username = "user",
            password = "pw",
            subtype = ConfigSubtype.SOCKS,
        ),
        VpnConfig(
            id = "http-1",
            name = "HTTP Node",
            protocol = VpnProtocol.PROXY,
            host = "px.example.com",
            port = 8080,
            subtype = ConfigSubtype.HTTP,
        ),
        VpnConfig(
            id = "raw-1",
            name = "RAW Node",
            protocol = VpnProtocol.RAW_JSON,
            host = "raw.example.com",
            port = 1,
            protocolData = mapOf(
                VpnConfig.KEY_RAW_JSON to """{"outbounds":[{"type":"direct","tag":"direct"}]}""",
            ),
        ),
        VpnConfig(
            id = "ssh-1",
            name = "SSH Node",
            protocol = VpnProtocol.SSH,
            host = "ssh.example.com",
            port = 22,
            username = "root",
            password = "pw",
            extras = mapOf(
                VpnConfig.EXTRA_SSH_PORT to "22",
                VpnConfig.EXTRA_KEEP_ALIVE to "30",
                VpnConfig.EXTRA_TIMEOUT to "15",
            ),
        ),
        VpnConfig(
            id = "dnstt-1",
            name = "DNSTT Node",
            protocol = VpnProtocol.DNSTT,
            host = "8.8.8.8",
            port = 53,
            username = "alice",
            password = "secret",
            extras = mapOf(
                VpnConfig.EXTRA_NAMESERVER to "t.example.com",
                VpnConfig.EXTRA_PUBLIC_KEY to
                    "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                VpnConfig.EXTRA_SSH_PORT to "22",
                VpnConfig.EXTRA_DNS_TRANSPORT to "udp",
            ),
            locked = true,
            sourceMessage = "Channel notice",
            sourceLink = "https://example.org",
        ),
    )

    @Test
    fun `every new protocol round-trips through the database with subtype and typed payload`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, RivoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val cipher = CredentialCipher(CredentialCipher.loadOrCreateDeviceSeed(context))
            val repo = ConfigRepository(db.configDao(), db.collectionDao(), cipher)
            val all = sampleConfigs()
            all.forEach { repo.saveConfig(it) }
            val loaded = repo.getAllConfigsOnce().associateBy { it.id }

            assertEquals(all.size, loaded.size)
            for (original in all) {
                val stored = loaded[original.id]
                assertEquals(original.name, stored?.name)
                assertEquals(original.protocol, stored?.protocol)
                assertEquals(original.host, stored?.host)
                assertEquals(original.port, stored?.port)
                assertEquals(original.username, stored?.username)
                assertEquals(original.password, stored?.password)
                assertEquals(original.subtype, stored?.subtype)
                assertEquals(original.protocolData, stored?.protocolData)
                assertEquals(original.locked, stored?.locked)
                assertEquals(original.sourceMessage, stored?.sourceMessage)
                assertEquals(original.sourceLink, stored?.sourceLink)
                assertEquals(original.extras, stored?.extras)
            }

            // The protocol payload is ciphered at rest, never plain text.
            val raw = db.configDao().getById("wg-1")
            assertTrue(raw!!.protocolDataCipher!!.isNotEmpty())
            assertFalse(raw.protocolDataCipher!!.contains("PEERKEY"))
            assertEquals("WIREGUARD", raw.protocol)
            assertEquals("SSR", db.configDao().getById("ssr-1")!!.subtype)
            assertNull(db.configDao().getById("vless-1")!!.subtype)

            // The original DNSTT row is byte-for-byte equivalent in meaning.
            val dnstt = loaded.getValue("dnstt-1")
            assertEquals(VpnProtocol.DNSTT, dnstt.protocol)
            assertEquals("t.example.com", dnstt.nameserver)
            assertEquals("22", dnstt.sshPort)
            assertEquals("udp", dnstt.dnsTransport)
            assertTrue(dnstt.locked)
        } finally {
            db.close()
        }
    }

    @Test
    fun `Room MIGRATION_4_5 preserves v4 rows and adds null subtype and protocol data`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = File(context.cacheDir, "migration-v4-to-v5-test.db").apply { delete() }

        val sqlDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlDb.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `configurations` (
                `id` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `protocol` TEXT NOT NULL,
                `host` TEXT NOT NULL,
                `port` INTEGER NOT NULL,
                `username` TEXT NOT NULL,
                `secretCipher` TEXT NOT NULL,
                `extrasCipher` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                `expiresAt` INTEGER,
                `favorite` INTEGER NOT NULL,
                `comment` TEXT NOT NULL,
                `collectionId` TEXT,
                `lastConnectedAt` INTEGER,
                `connectCount` INTEGER NOT NULL,
                `locked` INTEGER NOT NULL DEFAULT 0,
                `sourceMessage` TEXT,
                `sourceLink` TEXT,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        sqlDb.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `collections` (
                `id` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `colorHex` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        sqlDb.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `connection_history` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `configId` TEXT NOT NULL,
                `configName` TEXT NOT NULL,
                `protocolLabel` TEXT NOT NULL,
                `host` TEXT NOT NULL,
                `startedAt` INTEGER NOT NULL,
                `durationSeconds` INTEGER NOT NULL,
                `bytesUp` INTEGER NOT NULL,
                `bytesDown` INTEGER NOT NULL,
                `result` TEXT NOT NULL
            )
            """.trimIndent(),
        )
        sqlDb.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `connection_logs` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `timestamp` INTEGER NOT NULL,
                `level` TEXT NOT NULL,
                `tag` TEXT NOT NULL,
                `message` TEXT NOT NULL
            )
            """.trimIndent(),
        )
        sqlDb.execSQL(
            """
            INSERT INTO `configurations` (
                `id`, `name`, `protocol`, `host`, `port`, `username`, `secretCipher`,
                `extrasCipher`, `createdAt`, `updatedAt`, `expiresAt`, `favorite`,
                `comment`, `collectionId`, `lastConnectedAt`, `connectCount`,
                `locked`, `sourceMessage`, `sourceLink`
            ) VALUES (
                'v4-row-1', 'Pre-Migration DNSTT', 'DNSTT', '9.9.9.9', 53, 'legacyuser',
                '', '', 1000, 2000, NULL, 1, 'old note', NULL, NULL, 5, 0, NULL, NULL
            )
            """.trimIndent(),
        )
        sqlDb.version = 4
        sqlDb.close()

        val roomDb = Room.databaseBuilder(context, RivoDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                RivoDatabase.MIGRATION_3_4,
                RivoDatabase.MIGRATION_4_5,
                RivoDatabase.MIGRATION_5_6,
                RivoDatabase.MIGRATION_6_7,
                RivoDatabase.MIGRATION_7_8,
                RivoDatabase.MIGRATION_8_9,
                RivoDatabase.MIGRATION_9_10,
            )
            .allowMainThreadQueries()
            .build()
        try {
            val migrated = roomDb.configDao().getById("v4-row-1")
            assertEquals("Pre-Migration DNSTT", migrated?.name)
            assertEquals("DNSTT", migrated?.protocol)
            assertEquals(53, migrated?.port)
            assertEquals("legacyuser", migrated?.username)
            assertEquals(5, migrated?.connectCount)
            assertTrue(migrated!!.favorite)
            assertFalse(migrated.locked)
            assertNull(migrated.subtype)
            assertNull(migrated.protocolDataCipher)
        } finally {
            roomDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `mixed protocol file keeps lock and message for new protocols`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val token = app.rivo.vpn.core.security.DeviceTokenCodec.deriveToken(
            CredentialCipher.loadOrCreateDeviceSeed(context),
        )
        // The file is *made* locked here (options.locked), which is a producer's
        // own choice and still allowed. The sample DNSTT config is itself marked
        // locked in [sampleConfigs] as an import fixture, so it must not be the
        // one exported: a locked config may never be written out again.
        val dnsConfig = sampleConfigs().first { it.protocol == VpnProtocol.DNSTT }
            .copy(locked = false, sourceMessage = null, sourceLink = null)
        val bytes = RivoFileFormat.write(
            configs = listOf(dnsConfig, sampleConfigs().first { it.id == "vless-1" }),
            options = RivoExportOptions(
                title = "Mixed pack",
                recipients = listOf(token),
                locked = true,
                message = "Channel notice",
                link = "https://example.org",
            ),
        )
        val read = RivoFileFormat.read(bytes, deviceToken = token)
        assertTrue("read failed: $read", read is RivoReadResult.Success)
        val success = read as RivoReadResult.Success
        assertEquals(2, success.configs.size)
        assertEquals("Channel notice", success.message)
        val byProtocol = success.configs.associateBy { it.protocol }
        val vless = byProtocol.getValue(VpnProtocol.VLESS)
        assertTrue(vless.locked)
        assertEquals("Channel notice", vless.sourceMessage)
        assertEquals("https://example.org", vless.sourceLink)
        assertEquals(uuid, vless.uuid)
        assertEquals("reality", vless.security)
        assertTrue(byProtocol.getValue(VpnProtocol.DNSTT).locked)
    }
}
