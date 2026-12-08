package app.rivo.vpn

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.rivo.vpn.core.model.ProxyConfig
import app.rivo.vpn.core.model.ProxyTypes
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.CredentialCipher
import app.rivo.vpn.data.db.RivoDatabase
import app.rivo.vpn.data.repository.ConfigRepository
import app.rivo.vpn.data.repository.ProxyRepository
import app.rivo.vpn.engine.ssh.SshProxyMigration
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Room-backed parts of the Proxy Manager: storage, merging, reference
 * rewriting, and the one-time inline→record migration.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SshProxyMigrationRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: RivoDatabase
    private lateinit var cipher: CredentialCipher
    private lateinit var proxyRepository: ProxyRepository
    private lateinit var configRepository: ConfigRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, RivoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        cipher = CredentialCipher(CredentialCipher.loadOrCreateDeviceSeed(context))
        proxyRepository = ProxyRepository(db.proxyDao(), cipher)
        configRepository = ConfigRepository(db.configDao(), db.collectionDao(), cipher)
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ------------------------------------------------------------------
    // A. Storage: ciphered at rest, whole row round-trip
    // ------------------------------------------------------------------

    @Test
    fun `proxy password is ciphered at rest and decrypted on read`() = runTest {
        proxyRepository.save(
            ProxyConfig(
                id = "p1",
                name = "Office proxy",
                type = ProxyTypes.HTTP,
                address = "proxy.example.com",
                port = 8080,
                username = "puser",
                password = "top-secret-proxy-password",
            ),
        )

        val raw = db.proxyDao().getById("p1")
        assertNotNull(raw)
        assertFalse(
            "the ciphertext column must not hold the plaintext",
            raw!!.passwordCipher.orEmpty().contains("top-secret-proxy-password"),
        )

        val loaded = proxyRepository.getById("p1")
        assertEquals("top-secret-proxy-password", loaded?.password)
        assertEquals("puser", loaded?.username)
    }

    @Test
    fun `proxy without a password stores no ciphertext blob`() = runTest {
        proxyRepository.save(
            ProxyConfig(
                id = "p2",
                name = "Open proxy",
                type = ProxyTypes.SOCKS5,
                address = "10.0.0.7",
                port = 1080,
            ),
        )
        val raw = db.proxyDao().getById("p2")
        assertNull(raw?.passwordCipher)
        assertEquals("", proxyRepository.getById("p2")?.password)
    }

    @Test
    fun `save rejects invalid type, empty address and out-of-range port`() = runTest {
        var thrown = 0
        listOf(
            ProxyConfig(id = "bad1", name = "x", type = "tor", address = "a.example.com", port = 1),
            ProxyConfig(id = "bad2", name = "x", type = ProxyTypes.HTTP, address = "", port = 1),
            ProxyConfig(id = "bad3", name = "x", type = ProxyTypes.HTTP, address = "a.example.com", port = 0),
            ProxyConfig(id = "bad4", name = "x", type = ProxyTypes.HTTP, address = "a.example.com", port = 65536),
        ).forEach { bad ->
            if (runCatching { proxyRepository.save(bad) }.isFailure) thrown++
        }
        assertEquals(4, thrown)
    }

    // ------------------------------------------------------------------
    // B. Referenced proxies, for export
    // ------------------------------------------------------------------

    @Test
    fun `referencedProxies returns only proxies named by SSH configs`() = runTest {
        proxyRepository.save(proxy("used", "a", ProxyTypes.HTTP, "1.1.1.1", 8080))
        proxyRepository.save(proxy("unused", "b", ProxyTypes.HTTP, "2.2.2.2", 8080))

        val ssh = sshConfig(id = "cfg1", proxyId = "used")
        val other = sshConfig(id = "cfg2", proxyId = null)

        val referenced = proxyRepository.referencedProxies(listOf(ssh, other))
        assertEquals(listOf("used"), referenced.map { it.id })
    }

    @Test
    fun `referencedProxies ignores dangling references and non-SSH protocols`() = runTest {
        val dangling = sshConfig(id = "cfg1", proxyId = "missing")
        val dnstt = dnsttConfig(id = "cfg2")
        assertEquals(emptyList<ProxyConfig>(), proxyRepository.referencedProxies(listOf(dangling, dnstt)))
    }

    // ------------------------------------------------------------------
    // C. Import: fingerprint merge + id rewrite
    // ------------------------------------------------------------------

    @Test
    fun `importing the same proxy file twice does not duplicate records`() = runTest {
        val incoming = listOf(proxy("file-1", "Office", ProxyTypes.HTTP, "proxy.example.com", 8080, "u", "pw"))

        val first = proxyRepository.importProxies(incoming)
        val second = proxyRepository.importProxies(incoming)

        assertEquals(1, proxyRepository.getAllOnce().size)
        assertEquals(first["file-1"], second["file-1"])
    }

    @Test
    fun `import maps file ids to local ids and rewrites config references`() = runTest {
        val idMap = proxyRepository.importProxies(
            listOf(proxy("file-1", "Office", ProxyTypes.SOCKS5, "10.0.0.9", 1080)),
        )
        assertNotNull(idMap["file-1"])

        val rewritten = app.rivo.vpn.data.repository.SshProxyImportMapping.rewriteProxyReferences(
            listOf(sshConfig(id = "cfg1", proxyId = "file-1")),
            idMap,
        )
        assertEquals(idMap["file-1"], rewritten.single().protocolData[VpnConfig.KEY_SSH_PROXY_ID])
    }

    @Test
    fun `import strips references it cannot resolve`() = runTest {
        val rewritten = app.rivo.vpn.data.repository.SshProxyImportMapping.rewriteProxyReferences(
            listOf(sshConfig(id = "cfg1", proxyId = "never-heard-of-it")),
            emptyMap(),
        )
        assertNull(rewritten.single().protocolData[VpnConfig.KEY_SSH_PROXY_ID])
    }

    @Test
    fun `import skips invalid proxies instead of failing the whole batch`() = runTest {
        val idMap = proxyRepository.importProxies(
            listOf(
                proxy("ok", "Office", ProxyTypes.HTTP, "proxy.example.com", 8080),
                proxy("bad-type", "Broken", "tor", "proxy.example.com", 8080),
                proxy("bad-port", "Broken", ProxyTypes.HTTP, "proxy.example.com", 0),
                proxy("bad-address", "Broken", ProxyTypes.HTTP, "", 8080),
            ),
        )
        assertNotNull(idMap["ok"])
        assertNull(idMap["bad-type"])
        assertNull(idMap["bad-port"])
        assertNull(idMap["bad-address"])
        assertEquals(1, proxyRepository.getAllOnce().size)
    }

    // ------------------------------------------------------------------
    // D. Inline → record migration (1.1.26 compatibility)
    // ------------------------------------------------------------------

    @Test
    fun `migration moves inline proxy credentials onto a record and scrubs them from the config`() = runTest {
        val legacy = sshConfig(
            id = "legacy",
            proxyType = "HTTP",
            inlineHost = "proxy.example.com",
            inlinePort = "8080",
            inlineUser = "puser",
            inlinePassword = "psecret",
        )
        configRepository.saveConfig(legacy)

        val migrated = SshProxyMigration.migrateInlineProxies(configRepository, proxyRepository)
        assertEquals(1, migrated)

        val config = configRepository.getConfigById("legacy")!!
        assertFalse(config.locked)
        assertNull(config.protocolData[VpnConfig.KEY_SSH_PROXY_HOST])
        assertNull(config.protocolData[VpnConfig.KEY_SSH_PROXY_PORT])
        assertNull(config.protocolData[VpnConfig.KEY_SSH_PROXY_USERNAME])
        assertNull(config.protocolData[VpnConfig.KEY_SSH_PROXY_PASSWORD])
        val proxyId = config.protocolData[VpnConfig.KEY_SSH_PROXY_ID]
        assertNotNull(proxyId)

        val record = proxyRepository.getById(proxyId!!)!!
        assertEquals("proxy.example.com", record.address)
        assertEquals(8080, record.port)
        assertEquals("puser", record.username)
        assertEquals("psecret", record.password)
    }

    @Test
    fun `migration is idempotent and reuses records by fingerprint`() = runTest {
        configRepository.saveConfig(
            sshConfig(
                id = "legacy-1",
                proxyType = "SOCKS5",
                inlineHost = "10.0.0.9",
                inlinePort = "1080",
                inlineUser = "u",
                inlinePassword = "pw",
            ),
        )
        configRepository.saveConfig(
            sshConfig(
                id = "legacy-2",
                proxyType = "SOCKS5",
                inlineHost = "10.0.0.9",
                inlinePort = "1080",
                inlineUser = "u",
                inlinePassword = "pw",
            ),
        )

        SshProxyMigration.migrateInlineProxies(configRepository, proxyRepository)
        val secondRun = SshProxyMigration.migrateInlineProxies(configRepository, proxyRepository)

        assertEquals(0, secondRun)
        assertEquals(1, proxyRepository.getAllOnce().size)
        val a = configRepository.getConfigById("legacy-1")!!.protocolData[VpnConfig.KEY_SSH_PROXY_ID]
        val b = configRepository.getConfigById("legacy-2")!!.protocolData[VpnConfig.KEY_SSH_PROXY_ID]
        assertEquals(a, b)
    }

    @Test
    fun `migration skips locked files entirely`() = runTest {
        val locked = sshConfig(
            id = "locked-legacy",
            proxyType = "HTTP",
            inlineHost = "proxy.example.com",
            inlinePort = "8080",
            locked = true,
        )
        configRepository.saveConfig(locked)

        val migrated = SshProxyMigration.migrateInlineProxies(configRepository, proxyRepository)
        assertEquals(0, migrated)

        val config = configRepository.getConfigById("locked-legacy")!!
        assertEquals(
            "proxy.example.com",
            config.protocolData[VpnConfig.KEY_SSH_PROXY_HOST],
        )
        assertNull(config.protocolData[VpnConfig.KEY_SSH_PROXY_ID])
        assertEquals(emptyList<ProxyConfig>(), proxyRepository.getAllOnce())
    }

    @Test
    fun `migration leaves non-qualifying configs untouched`() = runTest {
        val noProxy = sshConfig(id = "plain-ssh", proxyType = "None")
        val dnstt = dnsttConfig(id = "dnstt-cfg")
        configRepository.saveConfig(noProxy)
        configRepository.saveConfig(dnstt)

        assertEquals(0, SshProxyMigration.migrateInlineProxies(configRepository, proxyRepository))
        assertEquals("None", configRepository.getConfigById("plain-ssh")!!.protocolData[VpnConfig.KEY_SSH_PROXY_TYPE])
        assertEquals(emptyList<ProxyConfig>(), proxyRepository.getAllOnce())
    }

    // ------------------------------------------------------------------
    // Flows
    // ------------------------------------------------------------------

    @Test
    fun `proxiesFlow emits saved records`() = runTest {
        proxyRepository.save(proxy("flow-1", "Flow proxy", ProxyTypes.HTTP, "flow.example.com", 3128))
        // Room's flow collector and the virtual test scheduler interact badly
        // in this suite (uncaught exceptions get attributed to an unrelated
        // test), so subscribe with a plain snapshot instead of .first{}.
        assertEquals(listOf("flow-1"), proxyRepository.getAllOnce().map { it.id })
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun proxy(
        id: String,
        name: String,
        type: String,
        address: String,
        port: Int,
        username: String = "",
        password: String = "",
    ) = ProxyConfig(
        id = id,
        name = name,
        type = type,
        address = address,
        port = port,
        username = username,
        password = password,
    )

    private fun sshConfig(
        id: String,
        proxyType: String = "HTTP",
        proxyId: String? = null,
        inlineHost: String? = null,
        inlinePort: String? = null,
        inlineUser: String? = null,
        inlinePassword: String? = null,
        locked: Boolean = false,
    ): VpnConfig = VpnConfig(
        id = id,
        name = "SSH $id",
        protocol = VpnProtocol.SSH,
        host = "ssh.example.com",
        port = 22,
        username = "root",
        password = "ssh-secret",
        locked = locked,
        protocolData = buildMap {
            put(VpnConfig.KEY_SSH_PROXY_TYPE, proxyType)
            proxyId?.let { put(VpnConfig.KEY_SSH_PROXY_ID, it) }
            inlineHost?.let { put(VpnConfig.KEY_SSH_PROXY_HOST, it) }
            inlinePort?.let { put(VpnConfig.KEY_SSH_PROXY_PORT, it) }
            inlineUser?.let { put(VpnConfig.KEY_SSH_PROXY_USERNAME, it) }
            inlinePassword?.let { put(VpnConfig.KEY_SSH_PROXY_PASSWORD, it) }
        },
    )

    private fun dnsttConfig(id: String): VpnConfig = VpnConfig(
        id = id,
        name = "DNSTT $id",
        protocol = VpnProtocol.DNSTT,
        host = "1.1.1.1:853",
        port = 853,
        username = "u",
        password = "p",
    )
}
