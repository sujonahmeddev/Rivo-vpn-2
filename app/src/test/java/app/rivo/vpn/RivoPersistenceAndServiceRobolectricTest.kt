package app.rivo.vpn

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.rivo.vpn.core.model.HistoryResult
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.CredentialCipher
import app.rivo.vpn.data.db.RivoDatabase
import app.rivo.vpn.data.prefs.SettingsDataStore
import app.rivo.vpn.data.repository.ConfigRepository
import app.rivo.vpn.data.repository.HistoryRepository
import app.rivo.vpn.engine.EngineValidator
import app.rivo.vpn.engine.dnstt.DnsttBinaryLocator
import app.rivo.vpn.engine.dnstt.DnsttBinaryResult
import app.rivo.vpn.service.BootReceiver
import app.rivo.vpn.service.ConnectionStateHolder
import app.rivo.vpn.service.RivoVpnService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RivoPersistenceAndServiceRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: RivoDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, RivoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `DNSTT SSH config persists with encrypted credentials and active selection`() = runTest {
        val seed = CredentialCipher.loadOrCreateDeviceSeed(context)
        val cipher = CredentialCipher(seed)
        val repo = ConfigRepository(db.configDao(), db.collectionDao(), cipher)
        val settingsDataStore = SettingsDataStore(context)

        val validPubKey = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val config = VpnConfig(
            id = "dnstt-test-1",
            name = "DoT Server",
            protocol = VpnProtocol.DNSTT,
            host = "1.1.1.1:853",
            port = 853,
            username = "tunnel-user",
            password = "super-secret-ssh-password",
            extras = mapOf(
                VpnConfig.EXTRA_NAMESERVER to "t.example.org",
                VpnConfig.EXTRA_PUBLIC_KEY to validPubKey,
                VpnConfig.EXTRA_SSH_PORT to "2222",
                VpnConfig.EXTRA_DNS_TRANSPORT to "dot",
                VpnConfig.EXTRA_HOST_KEY_FINGERPRINT to "SHA256:abc123",
                VpnConfig.EXTRA_KEEP_ALIVE to "25",
                VpnConfig.EXTRA_TIMEOUT to "20",
            ),
        )

        assertTrue(EngineValidator.validate(config).isEmpty())

        repo.saveConfig(config)
        settingsDataStore.setActiveConfigId(config.id)

        // Verify stored Room entity encrypts password and extras at rest
        val rawEntity = db.configDao().getById(config.id)
        assertNotNull(rawEntity)
        assertEquals(853, rawEntity!!.port)
        assertTrue(rawEntity.secretCipher.isNotBlank())
        assertTrue(!rawEntity.secretCipher.contains("super-secret-ssh-password"))

        // Verify round-trip via repository + active selection
        val loaded = repo.getSelectedOrLatestConfig(settingsDataStore.getSnapshot().activeConfigId)
        assertNotNull(loaded)
        assertEquals("DoT Server", loaded!!.name)
        assertEquals("1.1.1.1:853", loaded.host)
        assertEquals(853, loaded.port)
        assertEquals("tunnel-user", loaded.username)
        assertEquals("super-secret-ssh-password", loaded.password)
        assertEquals("t.example.org", loaded.nameserver)
        assertEquals(validPubKey, loaded.publicKey)
        assertEquals("2222", loaded.sshPort)
        assertEquals("dot", loaded.dnsTransport)
        assertEquals("SHA256:abc123", loaded.hostKeyFingerprint)
        assertEquals("25", loaded.keepAlive)
        assertEquals("20", loaded.timeout)
    }

    @Test
    fun `DnsttBinaryLocator reports explicit missing message when native binary absent`() {
        val result = DnsttBinaryLocator.locate(context)
        assertTrue(result is DnsttBinaryResult.Missing)
        val missing = result as DnsttBinaryResult.Missing
        assertTrue(missing.errorMessage.contains("dnstt client is not available"))
    }

    @Test
    fun `manifest declares minSdk 21 targetSdk 34 VpnService permission and BootReceiver`() {
        val appInfo = context.applicationInfo
        // Android 5.0 (API 21) is the floor. It used to be 23, which meant no
        // APK would install on a 5.x phone at all - the user's "does not work on
        // all devices" report. Everything newer than 21 is behind a
        // Build.VERSION check or an androidx compat call (for example the
        // NotificationManager lookup goes through ContextCompat), and the base64
        // replacement keeps API-26 out of the code path.
        assertEquals(21, appInfo.minSdkVersion)
        assertEquals(34, appInfo.targetSdkVersion)

        val pm = context.packageManager
        val vpnServiceInfo = pm.getServiceInfo(
            ComponentName(context, RivoVpnService::class.java),
            PackageManager.GET_META_DATA,
        )
        assertEquals("android.permission.BIND_VPN_SERVICE", vpnServiceInfo.permission)

        val bootReceiverInfo = pm.getReceiverInfo(
            ComponentName(context, BootReceiver::class.java),
            PackageManager.GET_META_DATA,
        )
        assertTrue(bootReceiverInfo.enabled)
    }
    // ------------------------------------------------- history for locked files

    @Test
    fun `a locked session stores no protocol label, whichever caller forgets`() = runTest {
        val repo = HistoryRepository(db.historyDao())
        repo.recordSession(
            configId = "locked-1",
            configName = "free Internet",
            // The caller *does* pass a protocol label, as the service used to.
            protocolLabel = "DNSTT + SSH",
            host = "[locked]",
            startedAt = 1_000L,
            durationSeconds = 7L,
            bytesUp = 13_500L,
            bytesDown = 5_300L,
            result = HistoryResult.SUCCESS,
            locked = true,
        )
        val row = repo.historyFlow.first().single()
        assertEquals("", row.protocolLabel)
        assertTrue("the row must remember that it was locked", row.locked)
    }

    @Test
    fun `an ordinary session still records its protocol`() = runTest {
        val repo = HistoryRepository(db.historyDao())
        repo.recordSession(
            configId = "cfg-1",
            configName = "Office",
            protocolLabel = "VLESS",
            host = "edge.example.com",
            startedAt = 1_000L,
            durationSeconds = 60L,
            bytesUp = 1L,
            bytesDown = 2L,
            result = HistoryResult.SUCCESS,
        )
        val row = repo.historyFlow.first().single()
        assertEquals("VLESS", row.protocolLabel)
        assertFalse(row.locked)
    }

    @Test
    fun `a locked flag cannot be lost by a later state update`() {
        val holder = ConnectionStateHolder()
        holder.setConnecting(
            configId = "locked-1",
            configName = "free Internet",
            host = "Protected",
            protocol = VpnProtocol.DNSTT,
            locked = true,
        )
        // setBlocked rebuilds the state and has no `locked` parameter; the repair
        // is what keeps Home's protocol row hidden after a kill-switch block.
        holder.setBlocked(message = "Kill switch active", configId = "locked-1", configName = "free Internet")
        holder.markActiveLocked(true)
        assertTrue(holder.state.value.activeLocked)

        // And a real failure must carry it in the first place.
        holder.setFailed(
            "could not connect",
            "locked-1",
            "free Internet",
            "Protected",
            VpnProtocol.DNSTT,
            true,
        )
        assertTrue(holder.state.value.activeLocked)
    }

}
