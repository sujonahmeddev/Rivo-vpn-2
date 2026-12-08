package app.rivo.vpn

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.rivo.vpn.core.model.ConnectionState
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.CredentialCipher
import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.data.db.RivoDatabase
import app.rivo.vpn.data.repository.ConfigRepository
import app.rivo.vpn.data.repository.HistoryRepository
import app.rivo.vpn.engine.EngineConnectResult
import app.rivo.vpn.engine.TunnelStream
import app.rivo.vpn.engine.VpnEngine
import app.rivo.vpn.net.tools.BestConfigFinder
import app.rivo.vpn.net.tools.ConfigTester
import app.rivo.vpn.net.tools.NetworkTools
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LockedAndMigrationRobolectricTest {

    private val lockedConfig = VpnConfig(
        id = "locked-cfg-1",
        name = "Secret Locked Server",
        protocol = VpnProtocol.DNSTT,
        host = "203.0.113.77:5353",
        port = 5353,
        username = "hidden-user-99",
        password = "hidden-password-xyz",
        extras = mapOf(
            VpnConfig.EXTRA_NAMESERVER to "secret.ns.example.org",
            VpnConfig.EXTRA_PUBLIC_KEY to "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            VpnConfig.EXTRA_SSH_PORT to "2222",
            VpnConfig.EXTRA_DNS_TRANSPORT to "udp",
        ),
        locked = true,
        sourceMessage = "Channel notice",
        sourceLink = "https://example.org",
    )

    @Test
    fun `Room MIGRATION_3_4 preserves v3 rows and defaults locked=false sourceMessage=null sourceLink=null`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = File(context.cacheDir, "migration-v3-to-v4-test.db").apply { delete() }

        // Build authentic v3 schema SQLite file before closing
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
                `comment`, `collectionId`, `lastConnectedAt`, `connectCount`
            ) VALUES (
                'v3-row-1', 'Pre-Migration Server', 'DNSTT', '9.9.9.9', 53, 'legacyuser',
                '', '', 1000, 2000, NULL, 1, 'old note', NULL, NULL, 3
            )
            """.trimIndent(),
        )
        sqlDb.version = 3
        sqlDb.close()

        val roomDb = Room.databaseBuilder(context, RivoDatabase::class.java, dbFile.absolutePath)
            // The chain is walked from v3 through every later additive migration.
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
            val migrated = roomDb.configDao().getById("v3-row-1")
            assertEquals("Pre-Migration Server", migrated?.name)
            assertFalse(migrated!!.locked)
            assertNull(migrated.sourceMessage)
            assertNull(migrated.sourceLink)
            assertTrue(migrated.favorite)
            assertEquals(3, migrated.connectCount)
        } finally {
            roomDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `ConfigRepository blocks rename and duplicate on locked configs`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, RivoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val seed = CredentialCipher.loadOrCreateDeviceSeed(context)
            val repo = ConfigRepository(db.configDao(), db.collectionDao(), CredentialCipher(seed))
            repo.saveConfig(lockedConfig)

            repo.renameConfig(lockedConfig.id, "Attempted Rename")
            assertEquals("Secret Locked Server", repo.getConfigById(lockedConfig.id)?.name)

            repo.duplicateConfig(lockedConfig)
            assertEquals(1, repo.getAllConfigsOnce().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `Redactor, ConfigTester, BestConfigFinder, and NetworkTools never leak locked host or secrets`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val raw = "Failed connecting to 203.0.113.77:5353 ns=secret.ns.example.org pub=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef user=hidden-user-99 pass=hidden-password-xyz"
        val scrubbed = Redactor.redactForLocked(raw, lockedConfig)
        assertNoLockedLeak(scrubbed)

        val fakeFailingEngine = object : VpnEngine {
            override suspend fun connect(
                config: VpnConfig,
                timeoutOverrideMs: Int?,
                protector: ((java.net.Socket) -> Boolean)?,
            ): EngineConnectResult {
                return EngineConnectResult.Failure(
                    "SSH failed at 203.0.113.77 for hidden-user-99 with ns secret.ns.example.org and pass hidden-password-xyz",
                )
            }
            override fun openStream(host: String, port: Int): TunnelStream =
                error("not used")
            override fun disconnect() = Unit
            override fun isConnected(): Boolean = false
        }
        val testerReport = ConfigTester.run(lockedConfig, ConnectionState()) { fakeFailingEngine }
        val testerJoined = testerReport.stages.joinToString("\n") { "${it.label}: ${it.detail} ${it.fixSuggestion.orEmpty()}" }
        assertNoLockedLeak(testerJoined)

        val invalidLocked = lockedConfig.copy(id = "locked-bad", port = 99999)
        val finderReport = BestConfigFinder().evaluate(listOf(invalidLocked), forceRefresh = true)
        assertNoLockedLeak(finderReport.evaluations.joinToString("\n") { it.reason })

        val diagChecks = NetworkTools.runDiagnostics(context, lockedConfig) { fakeFailingEngine }
        val diagJoined = diagChecks.joinToString("\n") { "${it.name}: ${it.detail}" }
        assertNoLockedLeak(diagJoined)
        assertTrue(diagJoined.contains(lockedConfig.name))
    }


    /**
     * The bug the user photographed: a history row for a file its sender locked
     * printed "DNSTT + SSH".
     *
     * Two ways in. A row written by an older build carries the label in the row
     * itself, and a row can be written for a file that is locked while the row
     * stays unlocked. Both are covered here, because the second one is what the
     * v1.1.21 recording path actually did.
     */
    @Test
    fun `a history row never names the protocol of a file that is locked`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, RivoDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val hi = db.historyDao()
            val lockedId = "locked-history-1"
            val openId = "open-history-1"
            db.configDao().upsertAll(
                listOf(
                    configEntity(lockedId, locked = true),
                    configEntity(openId, locked = false),
                ),
            )
            // Exactly what a v1.1.21 build wrote: the flag was false and the
            // protocol name was stored anyway.
            hi.insert(historyEntity(lockedId, protocolLabel = "DNSTT + SSH", locked = false))
            hi.insert(historyEntity(openId, protocolLabel = "VLESS", locked = false))

            val repo = HistoryRepository(
                historyDao = hi,
                lockedConfigIds = db.configDao().observeAll().map { rows ->
                    rows.filter { it.locked }.map { it.id }.toSet()
                },
            )
            val rows = repo.historyFlow.first()

            val lockedRow = rows.first { it.configId == lockedId }
            assertTrue("the row must be marked locked so the padlock shows", lockedRow.locked)
            assertEquals("no protocol may survive on a locked row", "", lockedRow.protocolLabel)

            val openRow = rows.first { it.configId == openId }
            assertFalse("an ordinary file keeps saying what it is", openRow.locked)
            assertEquals("VLESS", openRow.protocolLabel)
        } finally {
            db.close()
        }
    }

    @Test
    fun `the v7 to v8 migration blanks the protocol of rows about locked files`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = File(context.cacheDir, "history-repair-${System.nanoTime()}.db")
        val lockedId = "locked-migrate-1"
        val openId = "open-migrate-1"

        // Build an authentic v7 database by hand, then let Room migrate it up.
        // Every table is created, not only the two this migration touches: Room
        // validates the whole schema after migrating, and a missing table reads
        // as "the migration didn't handle it".
        val v7 = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        v7.execSQL(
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
                `sourceLinkLabel` TEXT,
                `subtype` TEXT,
                `protocolDataCipher` TEXT,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        v7.execSQL(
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
        v7.execSQL(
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
                `result` TEXT NOT NULL,
                `locked` INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        v7.execSQL(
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
        v7.execSQL(
            "INSERT INTO configurations (id,name,protocol,host,port,username,secretCipher," +
                "extrasCipher,createdAt,updatedAt,favorite,comment,connectCount,locked) VALUES " +
                "('$lockedId','Locked','DNSTT','1.2.3.4',53,'','x','y',0,0,0,'',0,1)",
        )
        v7.execSQL(
            "INSERT INTO configurations (id,name,protocol,host,port,username,secretCipher," +
                "extrasCipher,createdAt,updatedAt,favorite,comment,connectCount,locked) VALUES " +
                "('$openId','Open','DNSTT','1.2.3.5',53,'','x','y',0,0,0,'',0,0)",
        )
        v7.execSQL(
            "INSERT INTO connection_history (configId,configName,protocolLabel,host,startedAt," +
                "durationSeconds,bytesUp,bytesDown,result,locked) VALUES " +
                "('$lockedId','Locked','DNSTT + SSH','1.2.3.4',0,7,5,13,'SUCCESS',0)",
        )
        v7.execSQL(
            "INSERT INTO connection_history (configId,configName,protocolLabel,host,startedAt," +
                "durationSeconds,bytesUp,bytesDown,result,locked) VALUES " +
                "('$openId','Open','DNSTT + SSH','1.2.3.5',0,9,1,2,'SUCCESS',0)",
        )
        v7.version = 7
        v7.close()

        val migrated = Room.databaseBuilder(context, RivoDatabase::class.java, dbFile.absolutePath)
            .addMigrations(RivoDatabase.MIGRATION_7_8, RivoDatabase.MIGRATION_8_9, RivoDatabase.MIGRATION_9_10)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migrated.historyDao()
            val all = dao.observeLatest().first()
            val lockedRow = all.first { it.configId == lockedId }
            assertEquals("the repair must blank the stored label", "", lockedRow.protocolLabel)
            assertTrue("and mark the row so the padlock appears", lockedRow.locked)

            val openRow = all.first { it.configId == openId }
            assertEquals("an unlocked file's row is left alone", "DNSTT + SSH", openRow.protocolLabel)
            assertFalse(openRow.locked)
        } finally {
            migrated.close()
            dbFile.delete()
        }
    }

    private fun configEntity(id: String, locked: Boolean): app.rivo.vpn.data.db.VpnConfigEntity =
        app.rivo.vpn.data.db.VpnConfigEntity(
            id = id,
            name = if (locked) "Locked" else "Open",
            protocol = "DNSTT",
            host = "10.0.0.1",
            port = 53,
            username = "",
            secretCipher = "x",
            extrasCipher = "y",
            createdAt = 0L,
            updatedAt = 0L,
            expiresAt = null,
            favorite = false,
            comment = "",
            collectionId = null,
            lastConnectedAt = null,
            connectCount = 0,
            locked = locked,
        )

    private fun historyEntity(configId: String, protocolLabel: String, locked: Boolean) =
        app.rivo.vpn.data.db.ConnectionHistoryEntity(
            configId = configId,
            configName = if (locked) "Locked" else "Open",
            protocolLabel = protocolLabel,
            host = "10.0.0.1",
            startedAt = 0L,
            durationSeconds = 7L,
            bytesUp = 5L,
            bytesDown = 13L,
            result = "SUCCESS",
            locked = locked,
        )


    /**
     * Every protocol name, not only the one in the report. The scrubber was a
     * hand-written list that had drifted: "Proxy" and "RAW config" were missing,
     * and so was the SSR spelling. It is now derived from [VpnProtocol], and this
     * pins that for each entry.
     */
    @Test
    fun `redactForLocked removes every protocol name, including Proxy and RAW config`() = runTest {
        val locked = lockedConfig
        val names = ArrayList<String>()
        for (protocol in VpnProtocol.entries) {
            names.add(protocol.displayName)
        }
        names.addAll(listOf("sing-box", "Reality", "ShadowsocksR", "hysteria", "trojan-go"))

        for (name in names) {
            val scrubbed = Redactor.redactForLocked("Connection failed: $name outbound rejected", locked)
            assertFalse("'$name' survived redaction: $scrubbed", scrubbed.contains(name, ignoreCase = true))
            assertTrue(
                "the reason must stay readable for '$name': $scrubbed",
                scrubbed.contains("outbound rejected"),
            )
        }

        // Ordinary sentences must stay readable. "config" is a word inside
        // "RAW config", and scrubbing it turned "Invalid config JSON" into
        // "Invalid tunnel JSON".
        listOf(
            "Invalid config JSON",
            "The config was not saved",
        ).forEach { text ->
            assertEquals(text, Redactor.redactForLocked(text, locked))
        }

        // And the reason a user needs is still there, including the word tunnel
        // that replaced the protocol.
        val combined = Redactor.redactForLocked("DNSTT + SSH tunnel dropped: handshake timeout", locked)
        assertFalse(combined.contains("DNSTT", ignoreCase = true))
        assertFalse(combined.contains("SSH", ignoreCase = true))
        assertTrue("the failure reason must survive", combined.contains("handshake timeout"))
    }

    private fun assertNoLockedLeak(text: String) {
        assertFalse("Leaked host IP: $text", text.contains("203.0.113.77"))
        assertFalse("Leaked port: $text", text.contains("5353"))
        assertFalse("Leaked nameserver: $text", text.contains("secret.ns.example.org"))
        assertFalse("Leaked publicKey: $text", text.contains("0123456789abcdef0123456789abcdef"))
        // NOT checked: the SSH username. It is an identifier, not a credential, and
        // redacting it mangled the app's own diagnostics into nonsense (e.g.
        // `Cannot resolve the tunnel nameserver "[locked]"`). Passwords, keys,
        // host, port, nameserver and public key all stay covered above.
        assertFalse("Leaked password: $text", text.contains("hidden-password-xyz"))
    }
}
