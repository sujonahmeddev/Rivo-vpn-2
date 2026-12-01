package app.rivo.vpn

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.rivo.vpn.core.json.JsonNode
import app.rivo.vpn.core.json.SimpleJson
import app.rivo.vpn.core.model.ConfigSubtype
import app.rivo.vpn.core.model.ConnectionState
import app.rivo.vpn.core.model.ConnectionStatus
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.data.db.RivoDatabase
import app.rivo.vpn.data.repository.LogRepository
import app.rivo.vpn.engine.EngineConnectResult
import app.rivo.vpn.engine.ProtocolValidator
import app.rivo.vpn.engine.TunnelStream
import app.rivo.vpn.engine.VpnEngine
import app.rivo.vpn.engine.dnstt.DnsSshEngine
import app.rivo.vpn.engine.dnstt.SshHostKeyStore
import app.rivo.vpn.engine.singbox.SingBoxConfigBuilder
import app.rivo.vpn.engine.singbox.SingBoxEngine
import app.rivo.vpn.net.relay.TunPacketRelay
import app.rivo.vpn.net.tools.BestConfigFinder
import app.rivo.vpn.net.tools.ConfigTester
import app.rivo.vpn.net.tools.StageStatus
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProtocolEngineFixesTest {

    private lateinit var context: Context
    private lateinit var db: RivoDatabase
    private lateinit var logRepository: LogRepository

    private val uuid = "bf000d23-0752-40b4-affe-68f7707a9661"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, RivoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        logRepository = LogRepository(db.logDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ------------------------------------------------------------------
    // 1. SingBox 1.14 schema & per-protocol builder fixes
    // ------------------------------------------------------------------

    @Test
    fun `sing-box document uses 1_14 typed DNS, default_domain_resolver, and disables auto_detect_interface`() {
        val cfg = VpnConfig(
            id = "ss-1",
            name = "SS Node",
            protocol = VpnProtocol.SHADOWSOCKS,
            host = "1.2.3.4",
            port = 8388,
            password = "pw",
            subtype = ConfigSubtype.SS,
            protocolData = mapOf(VpnConfig.KEY_SS_METHOD to "aes-256-gcm"),
        )
        val outcome = SingBoxConfigBuilder.build(cfg, inboundPort = 21111, dnsServer = "9.9.9.9")
        assertTrue("Expected success, got $outcome", outcome is SingBoxConfigBuilder.BuildOutcome.Success)
        val doc = SimpleJson.parse((outcome as SingBoxConfigBuilder.BuildOutcome.Success).result.json) as JsonNode.Obj

        val dns = doc.obj("dns")!!
        val servers = dns.arr("servers")!!
        val dnsEntry = servers[0] as JsonNode.Obj
        assertEquals(SingBoxConfigBuilder.DNS_TAG, dnsEntry.str("tag"))
        assertEquals("udp", dnsEntry.str("type"))
        assertEquals("9.9.9.9", dnsEntry.str("server"))
        assertNull("Legacy 'address' field must not be present in sing-box 1.14", dnsEntry["address"])
        assertNull("'detour: direct' must not be on DNS server in sing-box 1.14", dnsEntry["detour"])

        val route = doc.obj("route")!!
        assertEquals(SingBoxConfigBuilder.DNS_TAG, route.str("default_domain_resolver"))
        assertEquals(false, route.bool("auto_detect_interface"))
    }

    @Test
    fun `vless reality with blank fingerprint defaults utls fingerprint to chrome`() {
        val cfg = VpnConfig(
            id = "vless-reality",
            name = "Reality",
            protocol = VpnProtocol.VLESS,
            host = "1.2.3.4",
            port = 443,
            protocolData = mapOf(
                VpnConfig.KEY_UUID to uuid,
                VpnConfig.KEY_SECURITY to "reality",
                VpnConfig.KEY_SNI to "cdn.example.com",
                VpnConfig.KEY_REALITY_PUBLIC_KEY to "PUBKEY",
                VpnConfig.KEY_FINGERPRINT to "",
            ),
        )
        val doc = SimpleJson.parse(
            (SingBoxConfigBuilder.build(cfg) as SingBoxConfigBuilder.BuildOutcome.Success).result.json,
        ) as JsonNode.Obj
        val out = doc.arr("outbounds")!![0] as JsonNode.Obj
        val tls = out.obj("tls")!!
        val utls = tls.obj("utls")!!
        assertEquals(true, utls.bool("enabled"))
        assertEquals("chrome", utls.str("fingerprint"))
    }

    @Test
    fun `trojan honours transferProtocol fallback and explicit tls none override`() {
        val wsCfg = VpnConfig(
            id = "tj-ws",
            name = "Trojan WS",
            protocol = VpnProtocol.TROJAN,
            host = "1.2.3.4",
            port = 443,
            password = "secret",
            protocolData = mapOf(
                VpnConfig.KEY_TRANSFER_PROTOCOL to "ws",
                "path" to "/tunnel",
                VpnConfig.KEY_SNI to "tj.example.com",
            ),
        )
        val docWs = SimpleJson.parse(
            (SingBoxConfigBuilder.build(wsCfg) as SingBoxConfigBuilder.BuildOutcome.Success).result.json,
        ) as JsonNode.Obj
        val outWs = docWs.arr("outbounds")!![0] as JsonNode.Obj
        assertEquals("ws", outWs.obj("transport")!!.str("type"))
        assertEquals(true, outWs.obj("tls")!!.bool("enabled"))

        val plainCfg = wsCfg.copy(
            protocolData = mapOf(
                VpnConfig.KEY_TRANSFER_PROTOCOL to "ws",
                VpnConfig.KEY_TLS_TYPE to "none",
            ),
        )
        val docPlain = SimpleJson.parse(
            (SingBoxConfigBuilder.build(plainCfg) as SingBoxConfigBuilder.BuildOutcome.Success).result.json,
        ) as JsonNode.Obj
        val outPlain = docPlain.arr("outbounds")!![0] as JsonNode.Obj
        assertNull("Explicit tlsType=none should omit tls block", outPlain.obj("tls"))
    }

    @Test
    fun `wireguard endpoint uses privateKey fallback, system false, split addresses, and configured keepalive`() {
        val cfg = VpnConfig(
            id = "wg-1",
            name = "WG Dual",
            protocol = VpnProtocol.WIREGUARD,
            host = "198.51.100.10",
            port = 51820,
            password = "",
            extras = mapOf(VpnConfig.EXTRA_PRIVATE_KEY to "PRIV_FROM_EXTRAS"),
            protocolData = mapOf(
                VpnConfig.KEY_PEER_PUBLIC_KEY to "PEER_KEY",
                VpnConfig.KEY_LOCAL_ADDRESS to "10.7.0.2/32, fd00::2/128",
                VpnConfig.KEY_WIREGUARD_MTU to "1380",
                // Keepalive is no longer invented as 25s: it must be configured.
                VpnConfig.KEY_WG_KEEPALIVE to "25",
            ),
        )
        assertEquals(emptyList<String>(), ProtocolValidator.validate(cfg))
        val doc = SimpleJson.parse(
            (SingBoxConfigBuilder.build(cfg) as SingBoxConfigBuilder.BuildOutcome.Success).result.json,
        ) as JsonNode.Obj
        val ep = doc.arr("endpoints")!![0] as JsonNode.Obj
        assertEquals(false, ep.bool("system"))
        assertEquals("PRIV_FROM_EXTRAS", ep.str("private_key"))
        val addrs = ep.arr("address")!!.items.map { (it as JsonNode.Str).value }
        assertEquals(listOf("10.7.0.2/32", "fd00::2/128"), addrs)
        val peer = ep.arr("peers")!![0] as JsonNode.Obj
        assertEquals(25, peer.int("persistent_keepalive_interval"))
    }

    @Test
    fun `raw json with endpoints only builds cleanly, strips colliding inbounds, and reads readiness target`() {
        val raw = """
            {
              "inbounds": [
                {"type": "tun", "tag": "tun-in"},
                {"type": "mixed", "tag": "rivo-in", "listen_port": 9999}
              ],
              "endpoints": [
                {
                  "type": "wireguard",
                  "tag": "wg-ep",
                  "address": ["10.7.0.2/32"],
                  "private_key": "PRIV",
                  "peers": [
                    {"address": "198.51.100.50", "port": 51820, "public_key": "PUB"}
                  ]
                }
              ]
            }
        """.trimIndent()
        val cfg = VpnConfig(
            id = "raw-wg",
            name = "RAW WG",
            protocol = VpnProtocol.RAW_JSON,
            host = "",
            port = 1,
            protocolData = mapOf(VpnConfig.KEY_RAW_JSON to raw),
        )
        assertEquals(emptyList<String>(), ProtocolValidator.validate(cfg))
        val outcome = SingBoxConfigBuilder.build(cfg, inboundPort = 22334, dnsServer = "8.8.8.8")
        assertTrue("Expected RAW endpoints build to succeed, got $outcome", outcome is SingBoxConfigBuilder.BuildOutcome.Success)
        val built = (outcome as SingBoxConfigBuilder.BuildOutcome.Success).result
        assertEquals("198.51.100.50", built.readinessHost)
        assertEquals(51820, built.readinessPort)

        val doc = SimpleJson.parse(built.json) as JsonNode.Obj
        assertEquals("wg-ep", doc.obj("route")!!.str("final"))
        assertEquals(SingBoxConfigBuilder.DNS_TAG, doc.obj("route")!!.str("default_domain_resolver"))
        assertEquals("8.8.8.8", (doc.obj("dns")!!.arr("servers")!![0] as JsonNode.Obj).str("server"))
        val inbounds = doc.arr("inbounds")!!
        assertEquals(1, inbounds.size)
        assertEquals(22334, (inbounds[0] as JsonNode.Obj).int("listen_port"))
    }

    // ------------------------------------------------------------------
    // 2. SingBoxEngine.probeThroughInbound dials local SOCKS5 inboundPort
    // ------------------------------------------------------------------

    @Test
    fun `SingBoxEngine probeThroughInbound dials local inboundPort over SOCKS5 even when remote port is closed`() {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val executor = Executors.newSingleThreadExecutor()
        val observedTargets = mutableListOf<String>()
        val serverTask = executor.submit {
            // Serve one SOCKS5 handshake on the loopback inbound port.
            server.accept().use { client ->
                client.soTimeout = 3000
                val dis = DataInputStream(client.getInputStream())
                val out = client.getOutputStream()
                val ver = dis.readUnsignedByte()
                val nMethods = dis.readUnsignedByte()
                dis.readFully(ByteArray(nMethods))
                assertEquals(0x05, ver)
                out.write(byteArrayOf(0x05, 0x00))
                out.flush()

                // Read CONNECT request
                val reqVer = dis.readUnsignedByte()
                val cmd = dis.readUnsignedByte()
                dis.readUnsignedByte()
                val atyp = dis.readUnsignedByte()
                assertEquals(0x05, reqVer)
                assertEquals(0x01, cmd)
                val host = when (atyp) {
                    0x01 -> ByteArray(4).also { dis.readFully(it) }.joinToString(".") { (it.toInt() and 0xFF).toString() }
                    0x03 -> String(ByteArray(dis.readUnsignedByte()).also { dis.readFully(it) })
                    else -> "ipv6"
                }
                val pHi = dis.readUnsignedByte()
                val pLo = dis.readUnsignedByte()
                val port = (pHi shl 8) or pLo
                observedTargets += "$host:$port"

                // Reply success: 05 00 00 01 127.0.0.1 0
                out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 0))
                out.flush()
            }
        }

        try {
            val engine = SingBoxEngine(context, logRepository)
            engine.inboundPort = server.localPort
            // Remote readiness port 65432 is closed; probeThroughInbound must dial inboundPort (SOCKS5), NOT 65432.
            val ok = engine.probeThroughInbound("127.0.0.1", 65432, timeoutBudgetMs = 3000L)
            assertTrue("Expected SOCKS5 probe against local inboundPort to succeed", ok)
            serverTask.get()
            assertEquals(listOf("1.1.1.1:443"), observedTargets)

            // When local inboundPort is closed, probe must fail cleanly.
            server.close()
            assertFalse(engine.probeThroughInbound("127.0.0.1", 65432, timeoutBudgetMs = 800L))
        } finally {
            runCatching { server.close() }
            executor.shutdownNow()
        }
    }

    // ------------------------------------------------------------------
    // 3. DnsSshEngine.preflightDnsCheck tolerates NS-only tunnel domain
    // ------------------------------------------------------------------

    @Test
    fun `DnsSshEngine preflightDnsCheck passes when tunnel nameserver has no A record and checks only UDP or DoT resolver host`() {
        val engine = DnsSshEngine(context, logRepository)
        val validIpConfig = VpnConfig(
            id = "dnstt-1",
            name = "DNSTT NS",
            protocol = VpnProtocol.DNSTT,
            host = "8.8.8.8",
            port = 53,
            username = "user",
            password = "pw",
            extras = mapOf(
                VpnConfig.EXTRA_NAMESERVER to "ns-delegated-no-a-record.invalid",
                VpnConfig.EXTRA_PUBLIC_KEY to "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                VpnConfig.EXTRA_DNS_TRANSPORT to "udp",
            ),
        )
        assertNull(
            "NS-delegated DNSTT domain without A record must pass preflight",
            engine.preflightDnsCheck(validIpConfig),
        )

        val unresolvableResolver = validIpConfig.copy(host = "nonexistent-resolver-host.invalid")
        val err = engine.preflightDnsCheck(unresolvableResolver)
        assertNotNull("Unresolvable DNS resolver hostname must fail preflight", err)
        assertTrue(err!!.contains("nonexistent-resolver-host.invalid"))

        val dohConfig = unresolvableResolver.copy(
            extras = validIpConfig.extras + (VpnConfig.EXTRA_DNS_TRANSPORT to "doh") +
                (VpnConfig.EXTRA_DOH_URL to "https://dns.google/dns-query"),
        )
        assertNull("DoH uses dohUrl instead of resolver host", engine.preflightDnsCheck(dohConfig))
    }

    // ------------------------------------------------------------------
    // 4. SshHostKeyStore distinct identity keys for SSH-only servers
    // ------------------------------------------------------------------

    @Test
    fun `SshHostKeyStore serverIdentityKey produces distinct keys per SSH host and port`() {
        val sshA = VpnConfig(
            id = "ssh-a",
            name = "SSH A",
            protocol = VpnProtocol.SSH,
            host = "alpha.example.com",
            port = 22,
            username = "root",
            password = "pw",
        )
        val sshB = sshA.copy(id = "ssh-b", host = "beta.example.com", port = 2222)
        val sshExplicitPort = sshA.copy(extras = mapOf(VpnConfig.EXTRA_SSH_PORT to "2200"))

        val keyA = SshHostKeyStore.serverIdentityKey(sshA)
        val keyB = SshHostKeyStore.serverIdentityKey(sshB)
        val keyExplicit = SshHostKeyStore.serverIdentityKey(sshExplicitPort)

        assertEquals("ssh|alpha.example.com|22", keyA)
        assertEquals("ssh|beta.example.com|2222", keyB)
        assertEquals("ssh|alpha.example.com|2200", keyExplicit)
        assertNotEquals(keyA, keyB)
    }

    // ------------------------------------------------------------------
    // 5. TunPacketRelay RFC 791 IPv4 fragmentation for oversized packets
    // ------------------------------------------------------------------

    @Test
    fun `fragmentIpv4IfNeeded splits oversized packets into valid MTU-bounded RFC 791 fragments`() {
        val small = ByteArray(120).apply { this[0] = 0x45 }
        assertEquals(1, TunPacketRelay.fragmentIpv4IfNeeded(small, 1500).size)

        // Build a valid 1620-byte IPv4 packet (20-byte IHL=5 header + 1600 bytes payload).
        val totalLen = 1620
        val packet = ByteArray(totalLen)
        packet[0] = 0x45 // IPv4, IHL = 5 (20 bytes)
        packet[2] = ((totalLen ushr 8) and 0xFF).toByte()
        packet[3] = (totalLen and 0xFF).toByte()
        packet[8] = 64 // TTL
        packet[9] = 17 // UDP
        // Source 10.7.0.2, Dst 10.7.0.1
        packet[12] = 10; packet[13] = 7; packet[14] = 0; packet[15] = 2
        packet[16] = 10; packet[17] = 7; packet[18] = 0; packet[19] = 1
        for (i in 20 until totalLen) {
            packet[i] = ((i * 31) and 0xFF).toByte()
        }

        val maxMtu = 1500
        val frags = TunPacketRelay.fragmentIpv4IfNeeded(packet, maxMtu)
        assertEquals(2, frags.size)

        val reassembled = ByteArray(totalLen - 20)
        var reassembledOffset = 0
        val ids = mutableSetOf<Int>()
        for ((index, frag) in frags.withIndex()) {
            assertTrue("Fragment $index exceeded MTU: ${frag.size}", frag.size <= maxMtu)
            val fragLen = ((frag[2].toInt() and 0xFF) shl 8) or (frag[3].toInt() and 0xFF)
            assertEquals(frag.size, fragLen)

            val ipId = ((frag[4].toInt() and 0xFF) shl 8) or (frag[5].toInt() and 0xFF)
            ids += ipId

            val flagsOffset = ((frag[6].toInt() and 0xFF) shl 8) or (frag[7].toInt() and 0xFF)
            val moreFragments = (flagsOffset and 0x2000) != 0
            val offsetBytes = (flagsOffset and 0x1FFF) * 8
            assertEquals(reassembledOffset, offsetBytes)
            assertEquals(index < frags.lastIndex, moreFragments)

            // Verify IPv4 header checksum sums to 0xFFFF (ones' complement sum == 0 after complement)
            var sum = 0
            for (i in 0 until 20 step 2) {
                sum += ((frag[i].toInt() and 0xFF) shl 8) or (frag[i + 1].toInt() and 0xFF)
            }
            while ((sum ushr 16) != 0) sum = (sum and 0xFFFF) + (sum ushr 16)
            assertEquals("Invalid IPv4 header checksum in fragment $index", 0xFFFF, sum)

            val payloadLen = frag.size - 20
            System.arraycopy(frag, 20, reassembled, reassembledOffset, payloadLen)
            reassembledOffset += payloadLen
        }
        assertEquals(1, ids.size)
        assertEquals(totalLen - 20, reassembledOffset)
        assertTrue(reassembled.contentEquals(packet.copyOfRange(20, totalLen)))
    }

    // ------------------------------------------------------------------
    // 6. ConfigTester & BestConfigFinder multi-protocol & UDP handling
    // ------------------------------------------------------------------

    @Test
    fun `ConfigTester runs engine handshake for UDP protocols even when TCP reachability fails`() = runTest {
        val unusedPort = ServerSocket(0).use { it.localPort }
        val hy2 = VpnConfig(
            id = "hy2-test",
            name = "HY2 UDP",
            protocol = VpnProtocol.HYSTERIA2,
            host = "127.0.0.1",
            port = unusedPort, // Closed TCP port
            password = "hy2-password",
            protocolData = mapOf(VpnConfig.KEY_OBFS to "none"),
        )
        val connectCalls = AtomicInteger(0)
        val fakeEngine = object : VpnEngine {
            override suspend fun connect(config: VpnConfig, timeoutOverrideMs: Int?, protector: ((Socket) -> Boolean)?): EngineConnectResult {
                connectCalls.incrementAndGet()
                return EngineConnectResult.Success(handshakeMs = 15L)
            }
            override fun openStream(host: String, port: Int): TunnelStream = throw UnsupportedOperationException()
            override fun disconnect() {}
            override fun isConnected(): Boolean = false
        }

        val report = ConfigTester.run(
            config = hy2,
            connectionState = ConnectionState(status = ConnectionStatus.DISCONNECTED),
            engineAvailable = { true },
            engineLabel = "sing-box core",
            engineFactory = { fakeEngine },
        )
        assertEquals(1, connectCalls.get())
        assertEquals(StageStatus.WARNING, report.stages.first { it.number == 6 }.status)
        assertEquals(StageStatus.PASS, report.stages.first { it.number == 7 }.status)
        assertEquals(StageStatus.PASS, report.stages.first { it.number == 8 }.status)
        assertEquals(StageStatus.PASS, report.stages.first { it.number == 9 }.status)
    }

    @Test
    fun `ConfigTester supports RAW_JSON configs with empty host field`() = runTest {
        val raw = """
            {
              "outbounds": [
                {"type": "direct", "tag": "direct-out"}
              ],
              "route": {"final": "direct-out"}
            }
        """.trimIndent()
        val cfg = VpnConfig(
            id = "raw-1",
            name = "RAW Direct",
            protocol = VpnProtocol.RAW_JSON,
            host = "",
            port = 1,
            protocolData = mapOf(VpnConfig.KEY_RAW_JSON to raw),
        )
        val fakeEngine = object : VpnEngine {
            override suspend fun connect(config: VpnConfig, timeoutOverrideMs: Int?, protector: ((Socket) -> Boolean)?): EngineConnectResult =
                EngineConnectResult.Success(10L)
            override fun openStream(host: String, port: Int): TunnelStream = throw UnsupportedOperationException()
            override fun disconnect() {}
            override fun isConnected(): Boolean = false
        }

        val report = ConfigTester.run(
            config = cfg,
            connectionState = ConnectionState(status = ConnectionStatus.DISCONNECTED),
            engineAvailable = { true },
            engineLabel = "sing-box core",
            engineFactory = { fakeEngine },
        )
        assertEquals(StageStatus.PASS, report.stages.first { it.number == 2 }.status)
        assertEquals(StageStatus.PASS, report.stages.first { it.number == 3 }.status)
        assertEquals(StageStatus.PASS, report.stages.first { it.number == 4 }.status)
        assertEquals(StageStatus.PASS, report.stages.first { it.number == 8 }.status)
    }

    @Test
    fun `BestConfigFinder validates and scores non-DNSTT protocols including WireGuard and TCP SSH`() = runTest {
        val sshServer = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val sshThread = Thread {
            runCatching {
                repeat(3) { sshServer.accept().use { } }
            }
        }.apply {
            isDaemon = true
            start()
        }
        try {
            val wgCfg = VpnConfig(
                id = "wg-best",
                name = "WireGuard Node",
                protocol = VpnProtocol.WIREGUARD,
                host = "127.0.0.1",
                port = 51820,
                password = "PRIV",
                protocolData = mapOf(
                    VpnConfig.KEY_PEER_PUBLIC_KEY to "PEER",
                    VpnConfig.KEY_LOCAL_ADDRESS to "10.7.0.2/32",
                ),
            )
            val sshCfg = VpnConfig(
                id = "ssh-best",
                name = "SSH Local Node",
                protocol = VpnProtocol.SSH,
                host = "127.0.0.1",
                port = sshServer.localPort,
                username = "alice",
                password = "pw",
            )
            val invalidCfg = VpnConfig(
                id = "bad-vless",
                name = "Bad VLESS",
                protocol = VpnProtocol.VLESS,
                host = "",
                port = 443,
            )

            val finder = BestConfigFinder()
            val report = finder.evaluate(listOf(invalidCfg, wgCfg, sshCfg), forceRefresh = true)
            assertEquals(3, report.evaluations.size)

            val wgEval = report.evaluations.first { it.config.id == "wg-best" }
            val sshEval = report.evaluations.first { it.config.id == "ssh-best" }
            val badEval = report.evaluations.first { it.config.id == "bad-vless" }

            assertTrue("WireGuard should pass BestConfigFinder: ${wgEval.reason}", wgEval.passed)
            assertTrue("SSH should pass BestConfigFinder: ${sshEval.reason}", sshEval.passed)
            assertFalse("Invalid VLESS should fail BestConfigFinder", badEval.passed)
            assertNotNull(report.winner)
        } finally {
            runCatching { sshServer.close() }
            sshThread.interrupt()
        }
    }
}
