package app.rivo.vpn

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.rivo.vpn.core.model.ConnectionStatus
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.data.db.RivoDatabase
import app.rivo.vpn.data.repository.LogRepository
import app.rivo.vpn.engine.EngineValidator
import app.rivo.vpn.engine.dnstt.SshConnectException
import app.rivo.vpn.engine.dnstt.SshHostKeyStore
import app.rivo.vpn.engine.dnstt.SshTunnelEngine
import app.rivo.vpn.net.relay.TunPacketRelay
import app.rivo.vpn.service.ConnectionStateHolder
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DnsttSshMasterVerificationTest {

    private lateinit var context: Context
    private lateinit var db: RivoDatabase
    private lateinit var logRepository: LogRepository

    private val validPubKey64 = "0123456789abcdef0123456789ABCDEF0123456789abcdef0123456789abcdef"

    private fun baseConfig(): VpnConfig = VpnConfig(
        id = "dnstt-verify-1",
        name = "Production DNSTT",
        protocol = VpnProtocol.DNSTT,
        host = "8.8.8.8",
        port = 53,
        username = "vpnuser",
        password = "UltraSecretPassword!99",
        extras = mapOf(
            VpnConfig.EXTRA_NAMESERVER to "t.vpn.example.com",
            VpnConfig.EXTRA_PUBLIC_KEY to validPubKey64,
            VpnConfig.EXTRA_SSH_PORT to "22",
            VpnConfig.EXTRA_DNS_TRANSPORT to "udp",
            VpnConfig.EXTRA_TIMEOUT to "15",
            VpnConfig.EXTRA_KEEP_ALIVE to "30",
        ),
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, RivoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        logRepository = LogRepository(db.logDao())
        Redactor.clearActiveLockedSecrets()
    }

    @After
    fun tearDown() {
        Redactor.clearActiveLockedSecrets()
        db.close()
    }

    @Test
    fun `ConnectionStateHolder tracks complete DNSTT plus SSH connection stage sequence and ignores stale stage updates`() {
        val holder = ConnectionStateHolder()
        holder.setConnecting(
            configId = "c1",
            configName = "Node 1",
            host = "8.8.8.8",
            protocol = VpnProtocol.DNSTT,
        )
        assertEquals(ConnectionStatus.CONNECTING, holder.state.value.status)
        assertEquals("Validating configuration", holder.state.value.connectionStage)

        val expectedStages = listOf(
            "Starting VPN service",
            "Connecting to DNS resolver",
            "Establishing DNSTT tunnel",
            "Verifying DNSTT server",
            "Establishing SSH connection",
            "Verifying SSH host key",
            "Authenticating SSH",
            "Initializing traffic forwarding",
        )
        for (stage in expectedStages) {
            holder.updateStage(stage)
            assertEquals(stage, holder.state.value.connectionStage)
            assertEquals(ConnectionStatus.CONNECTING, holder.state.value.status)
        }

        holder.setConnected(
            configId = "c1",
            configName = "Node 1",
            host = "8.8.8.8",
            protocol = VpnProtocol.DNSTT,
            startedAt = 1_000L,
            initialPingMs = 42L,
        )
        assertEquals(ConnectionStatus.CONNECTED, holder.state.value.status)
        assertNull(holder.state.value.connectionStage)

        // Stage updates must be ignored once CONNECTED or DISCONNECTED
        holder.updateStage("Should Be Ignored")
        assertNull(holder.state.value.connectionStage)

        holder.setFailed("Handshake error", "c1", "Node 1", "8.8.8.8", VpnProtocol.DNSTT)
        assertEquals(ConnectionStatus.FAILED, holder.state.value.status)
        assertEquals("Handshake error", holder.state.value.errorMessage)

        holder.setDisconnected()
        assertEquals(ConnectionStatus.DISCONNECTED, holder.state.value.status)
        assertNull(holder.state.value.connectionStage)
    }

    @Test
    fun `EngineValidator strictly validates all six DNSTT plus SSH fields and rejects edge-case bad inputs`() {
        val valid = baseConfig()
        assertTrue(EngineValidator.validate(valid).isEmpty())

        // 63-char hex public key rejected
        val shortKey = valid.copy(
            extras = valid.extras + (VpnConfig.EXTRA_PUBLIC_KEY to validPubKey64.dropLast(1)),
        )
        assertTrue(EngineValidator.validate(shortKey).any { it.contains("64 hex", ignoreCase = true) })

        // 65-char hex public key rejected
        val longKey = valid.copy(
            extras = valid.extras + (VpnConfig.EXTRA_PUBLIC_KEY to validPubKey64 + "a"),
        )
        assertTrue(EngineValidator.validate(longKey).any { it.contains("64 hex", ignoreCase = true) })

        // Non-hex public key rejected
        val nonHexKey = valid.copy(
            extras = valid.extras + (VpnConfig.EXTRA_PUBLIC_KEY to "g" + validPubKey64.drop(1)),
        )
        assertTrue(EngineValidator.validate(nonHexKey).any { it.contains("64 hex", ignoreCase = true) })

        // IPv4 literal used as Nameserver domain rejected
        val ipAsNs = valid.copy(
            extras = valid.extras + (VpnConfig.EXTRA_NAMESERVER to "8.8.8.8"),
        )
        assertTrue(EngineValidator.validate(ipAsNs).any { it.contains("Nameserver", ignoreCase = true) })

        // Out-of-range DNS port 0 rejected
        val badPort = valid.copy(host = "8.8.8.8:0")
        assertTrue(EngineValidator.validate(badPort).any { it.contains("port", ignoreCase = true) })

        // Blank SSH username or password rejected
        val blankUser = valid.copy(username = "   ")
        assertTrue(EngineValidator.validate(blankUser).any { it.contains("Username", ignoreCase = true) })
        val blankPass = valid.copy(password = "")
        assertTrue(EngineValidator.validate(blankPass).any { it.contains("Password", ignoreCase = true) })
    }

    @Test
    fun `TunPacketRelay builds RFC 8200 compliant IPv6 TCP and UDP packets with verified checksums`() {
        val srcIpv6 = InetAddress.getByName("fd77::2").address
        val dstIpv6 = InetAddress.getByName("2001:4860:4860::8888").address
        val payload = "RIVO_DNS_QUERY_PAYLOAD".toByteArray(Charsets.UTF_8)

        val udpPkt = TunPacketRelay.buildUdpPacket(
            srcIp = srcIpv6,
            srcPort = 54321,
            dstIp = dstIpv6,
            dstPort = 53,
            payload = payload,
        )
        // IPv6 version nibble == 6, Next Header == 17 (UDP), Payload Length == 8 + payload.size
        assertEquals(0x60, udpPkt[0].toInt() and 0xF0)
        assertEquals(17, udpPkt[6].toInt() and 0xFF)
        val udpPayloadLen = ((udpPkt[4].toInt() and 0xFF) shl 8) or (udpPkt[5].toInt() and 0xFF)
        assertEquals(8 + payload.size, udpPayloadLen)
        assertEquals(40 + 8 + payload.size, udpPkt.size)
        // Verifying ones'-complement checksum over complete UDP+pseudo-header returns 0
        val udpVerify = TunPacketRelay.transportChecksum(srcIpv6, dstIpv6, 17, udpPkt, 40, udpPayloadLen)
        assertEquals(0, udpVerify)

        val tcpPayload = "HELLO_IPV6_TCP".toByteArray(Charsets.UTF_8)
        val tcpPkt = TunPacketRelay.buildTcpPacket(
            srcIp = srcIpv6,
            srcPort = 12345,
            dstIp = dstIpv6,
            dstPort = 443,
            seq = 1001L,
            ack = 2002L,
            flags = 0x18, // PSH + ACK
            payload = tcpPayload,
        )
        assertEquals(0x60, tcpPkt[0].toInt() and 0xF0)
        assertEquals(6, tcpPkt[6].toInt() and 0xFF)
        val tcpPayloadLen = ((tcpPkt[4].toInt() and 0xFF) shl 8) or (tcpPkt[5].toInt() and 0xFF)
        assertEquals(20 + tcpPayload.size, tcpPayloadLen)
        assertEquals(40 + 20 + tcpPayload.size, tcpPkt.size)
        val tcpVerify = TunPacketRelay.transportChecksum(srcIpv6, dstIpv6, 6, tcpPkt, 40, tcpPayloadLen)
        assertEquals(0, tcpVerify)
    }

    @Test
    fun `a locked session records no log line at all`() = runTest {
        val lockedCfg = baseConfig().copy(locked = true)
        Redactor.setActiveLockedConfig(lockedCfg)
        Redactor.setLockedSession(true)

        logRepository.info("DNSTT+SSH", "Authenticating password=${lockedCfg.password} to ${lockedCfg.nameserver}")
        logRepository.error("DNSTT+SSH", "Key error with ${lockedCfg.publicKey} on ${lockedCfg.host} user ${lockedCfg.username}")
        logRepository.debug(
            "DNSTT+SSH",
            "-----BEGIN OPENSSH PRIVATE KEY-----\nSECRET_KEY_BODY\n-----END OPENSSH PRIVATE KEY-----",
        )

        // The rule is not "scrub it" but "do not record it": a locked session
        // leaves nothing behind, so there is no line left to leak a protocol, a
        // tag or a credential. Nothing is stored at all.
        assertEquals(0, logRepository.liveMemoryLogs.value.size)

        // Lines for anyone else still land, which is what proves the suppression
        // is about the locked session and not a broken logger.
        Redactor.setLockedSession(false)
        Redactor.clearActiveLockedSecrets()
        logRepository.info("VpnService", "Disconnected")
        assertEquals(1, logRepository.liveMemoryLogs.value.size)
    }

    @Test
    fun `SshTunnelEngine emits connection stage and fails cleanly when local DNSTT tunnel drops SSH socket`() {
        val dummyServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val acceptThread = Thread {
            runCatching {
                dummyServer.accept().use { sock ->
                    // Drop immediately to simulate DNSTT/tunnel EOF during SSH handshake
                    sock.close()
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val stages = mutableListOf<String>()
        val engine = SshTunnelEngine(SshHostKeyStore(context.filesDir))
        try {
            engine.connect(
                localHost = "127.0.0.1",
                localPort = dummyServer.localPort,
                config = baseConfig(),
                timeoutMs = 3_000,
                protector = null,
                onStageChanged = { stages += it.userText },
            )
            fail("Expected SshConnectException when tunnel drops during SSH handshake")
        } catch (e: SshConnectException) {
            assertTrue("Expected Establishing SSH connection stage, got $stages", stages.contains("Establishing SSH connection"))
            assertFalse(e.message.isNullOrBlank())
            assertFalse(engine.isConnected())
        } finally {
            engine.disconnect()
            runCatching { dummyServer.close() }
            acceptThread.interrupt()
        }
    }
}
