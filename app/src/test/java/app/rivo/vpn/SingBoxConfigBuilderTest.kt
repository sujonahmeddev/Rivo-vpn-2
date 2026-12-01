package app.rivo.vpn

import app.rivo.vpn.core.json.JsonNode
import app.rivo.vpn.core.json.SimpleJson
import app.rivo.vpn.core.model.ConfigSubtype
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.ProtocolValidator
import app.rivo.vpn.engine.singbox.SingBoxConfigBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The generated document is parsed back with the JSON parser and key fields are
 * asserted, for every sing-box backed protocol.
 */
class SingBoxConfigBuilderTest {

    private val uuid = "bf000d23-0752-40b4-affe-68f7707a9661"

    private fun vless() = VpnConfig(
        name = "Edge",
        protocol = VpnProtocol.VLESS,
        host = "edge.example.com",
        port = 443,
        protocolData = mapOf(
            VpnConfig.KEY_UUID to uuid,
            VpnConfig.KEY_TRANSPORT to "ws",
            VpnConfig.KEY_SECURITY to "reality",
            VpnConfig.KEY_SNI to "edge.example.com",
            VpnConfig.KEY_FINGERPRINT to "chrome",
            VpnConfig.KEY_REALITY_PUBLIC_KEY to "PUBKEY",
            VpnConfig.KEY_REALITY_SHORT_ID to "ab12",
        ),
    )

    private fun buildParsed(config: VpnConfig): Pair<JsonNode.Obj, String> {
        val outcome = SingBoxConfigBuilder.build(config)
        assertTrue("build failed: $outcome", outcome is SingBoxConfigBuilder.BuildOutcome.Success)
        val json = (outcome as SingBoxConfigBuilder.BuildOutcome.Success).result.json
        val root = SimpleJson.parse(json)
        assertTrue("generated JSON is not an object", root is JsonNode.Obj)
        return (root as JsonNode.Obj) to json
    }

    private fun outbound(root: JsonNode.Obj): JsonNode.Obj {
        val outbounds = root.arr("outbounds")
        assertNotNull(outbounds)
        assertTrue("empty outbounds", outbounds!!.size > 0)
        return outbounds[0] as JsonNode.Obj
    }

    private fun assertCommonDocument(root: JsonNode.Obj) {
        val inbounds = root.arr("inbounds")
        assertNotNull(inbounds)
        val inbound = inbounds!![0] as JsonNode.Obj
        assertEquals("mixed", inbound.str("type"))
        assertEquals("127.0.0.1", inbound.str("listen"))
        assertTrue(inbound.int("listen_port")!! in 1..65535)
        assertEquals("rivo-out", root.obj("route")?.str("final"))
        assertTrue(root.obj("log") != null)
    }

    @Test
    fun `vless reality config parses back with tls reality and transport`() {
        val (root, _) = buildParsed(vless())
        assertCommonDocument(root)
        val out = outbound(root)
        assertEquals("vless", out.str("type"))
        assertEquals("edge.example.com", out.str("server"))
        assertEquals(443, out.int("server_port"))
        assertEquals(uuid, out.str("uuid"))
        val tls = out.obj("tls")!!
        assertEquals(true, tls.bool("enabled"))
        assertEquals("edge.example.com", tls.str("server_name"))
        val reality = tls.obj("reality")!!
        assertEquals("PUBKEY", reality.str("public_key"))
        assertEquals("ab12", reality.str("short_id"))
        assertEquals("chrome", tls.obj("utls")!!.str("fingerprint"))
        assertEquals("ws", out.obj("transport")!!.str("type"))
    }

    @Test
    fun `vless without reality emits no reality block`() {
        val cfg = vless().copy(
            protocolData = mapOf(
                VpnConfig.KEY_UUID to uuid,
                VpnConfig.KEY_SECURITY to "tls",
                VpnConfig.KEY_SNI to "edge.example.com",
            ),
        )
        val (root, _) = buildParsed(cfg)
        val tls = outbound(root).obj("tls")!!
        assertEquals(null, tls.obj("reality"))
        assertEquals(true, tls.bool("enabled"))
    }

    @Test
    fun `vmess config parses back with alter id and encrypt method`() {
        val cfg = VpnConfig(
            name = "VM",
            protocol = VpnProtocol.VMESS,
            host = "vm.example.com",
            port = 8443,
            protocolData = mapOf(
                VpnConfig.KEY_UUID to uuid,
                VpnConfig.KEY_ALTER_ID to "2",
                VpnConfig.KEY_ENCRYPT_METHOD to "chacha20-poly1305",
                VpnConfig.KEY_TRANSPORT to "grpc",
                VpnConfig.KEY_TLS_TYPE to "tls",
                VpnConfig.KEY_SNI to "vm.example.com",
            ),
        )
        val (root, _) = buildParsed(cfg)
        val out = outbound(root)
        assertEquals("vmess", out.str("type"))
        assertEquals(uuid, out.str("uuid"))
        assertEquals(2, out.int("alter_id"))
        assertEquals("chacha20-poly1305", out.str("security"))
        assertEquals("grpc", out.obj("transport")!!.str("type"))
        assertEquals(true, out.obj("tls")!!.bool("enabled"))
    }

    @Test
    fun `trojan config parses back with password and tls`() {
        val cfg = VpnConfig(
            name = "TJ",
            protocol = VpnProtocol.TROJAN,
            host = "tj.example.com",
            port = 443,
            password = "tj-pass",
            protocolData = mapOf(VpnConfig.KEY_SNI to "tj.example.com"),
        )
        val (root, _) = buildParsed(cfg)
        val out = outbound(root)
        assertEquals("trojan", out.str("type"))
        assertEquals("tj-pass", out.str("password"))
        assertEquals("tj.example.com", out.obj("tls")!!.str("server_name"))
    }

    @Test
    fun `shadowsocks and 2022 configs parse back with method and password`() {
        val ss = VpnConfig(
            name = "SS",
            protocol = VpnProtocol.SHADOWSOCKS,
            host = "ss.example.com",
            port = 8388,
            password = "pw",
            subtype = ConfigSubtype.SS,
            protocolData = mapOf(VpnConfig.KEY_SS_METHOD to "aes-256-gcm"),
        )
        val (root, _) = buildParsed(ss)
        val out = outbound(root)
        assertEquals("shadowsocks", out.str("type"))
        assertEquals("aes-256-gcm", out.str("method"))
        assertEquals("pw", out.str("password"))

        val ss2022 = ss.copy(
            subtype = ConfigSubtype.SS2022,
            protocolData = mapOf(VpnConfig.KEY_SS_METHOD to "2022-blake3-aes-128-gcm"),
        )
        val (root2022, _) = buildParsed(ss2022)
        assertEquals("2022-blake3-aes-128-gcm", outbound(root2022).str("method"))
    }

    @Test
    fun `shadowsocks plugin is carried into plugin and plugin_opts`() {
        val ss = VpnConfig(
            name = "SS",
            protocol = VpnProtocol.SHADOWSOCKS,
            host = "ss.example.com",
            port = 8388,
            password = "pw",
            subtype = ConfigSubtype.SS,
            protocolData = mapOf(
                VpnConfig.KEY_SS_METHOD to "aes-256-gcm",
                "plugin" to "obfs-local;obfs=http;obfs-host=cdn.example.com",
            ),
        )
        val (root, _) = buildParsed(ss)
        val out = outbound(root)
        assertEquals("obfs-local", out.str("plugin"))
        assertEquals("obfs=http;obfs-host=cdn.example.com", out.str("plugin_opts"))
    }

    @Test
    fun `shadowsocksr is reported as unsupported instead of generating a broken config`() {
        val ssr = VpnConfig(
            name = "SSR",
            protocol = VpnProtocol.SHADOWSOCKS,
            host = "ssr.example.com",
            port = 9001,
            password = "pw",
            subtype = ConfigSubtype.SSR,
            protocolData = mapOf(VpnConfig.KEY_SS_METHOD to "aes-256-cfb"),
        )
        val outcome = SingBoxConfigBuilder.build(ssr)
        assertTrue(outcome is SingBoxConfigBuilder.BuildOutcome.Failure)
        assertTrue(
            (outcome as SingBoxConfigBuilder.BuildOutcome.Failure).message.contains("ShadowsocksR"),
        )
    }

    @Test
    fun `hysteria2 config parses back with salamander obfs`() {
        val cfg = VpnConfig(
            name = "HY",
            protocol = VpnProtocol.HYSTERIA2,
            host = "hy.example.com",
            port = 443,
            password = "hy-pass",
            protocolData = mapOf(
                VpnConfig.KEY_OBFS to "salamander",
                VpnConfig.KEY_OBFS_PASSWORD to "ob-pw",
                VpnConfig.KEY_SNI to "hy.example.com",
                VpnConfig.KEY_ALPN to "h3",
            ),
        )
        val (root, _) = buildParsed(cfg)
        val out = outbound(root)
        assertEquals("hysteria2", out.str("type"))
        assertEquals("hy-pass", out.str("password"))
        assertEquals("salamander", out.obj("obfs")!!.str("type"))
        assertEquals("ob-pw", out.obj("obfs")!!.str("password"))
        assertEquals("h3", out.obj("tls")!!.arr("alpn")!![0].let { (it as JsonNode.Str).value })
    }

    @Test
    fun `tuic config parses back with uuid congestion and alpn`() {
        val cfg = VpnConfig(
            name = "TU",
            protocol = VpnProtocol.TUIC,
            host = "tu.example.com",
            port = 443,
            password = "tu-pass",
            protocolData = mapOf(
                VpnConfig.KEY_UUID to uuid,
                VpnConfig.KEY_CONGESTION to "bbr",
                VpnConfig.KEY_ALPN to "h3",
            ),
        )
        val (root, _) = buildParsed(cfg)
        val out = outbound(root)
        assertEquals("tuic", out.str("type"))
        assertEquals(uuid, out.str("uuid"))
        assertEquals("bbr", out.str("congestion_control"))
        assertEquals("tu-pass", out.str("password"))
    }

    @Test
    fun `wireguard config is emitted as an endpoint with peer keys`() {
        val cfg = VpnConfig(
            name = "WG",
            protocol = VpnProtocol.WIREGUARD,
            host = "wg.example.com",
            port = 51820,
            // The key now lives only in the private-key field; a password must
            // never be accepted as key material (see the dedicated test below).
            extras = mapOf(VpnConfig.EXTRA_PRIVATE_KEY to "PRIVKEY"),
            protocolData = mapOf(
                VpnConfig.KEY_PEER_PUBLIC_KEY to "PEERKEY",
                VpnConfig.KEY_PRESHARED_KEY to "PSK",
                VpnConfig.KEY_LOCAL_ADDRESS to "10.7.0.2/32",
                VpnConfig.KEY_WIREGUARD_MTU to "1420",
            ),
        )
        val (root, json) = buildParsed(cfg)
        assertCommonDocument(root)
        // WireGuard lives in `endpoints`, so the plain outbounds are direct-only.
        assertEquals("direct", outbound(root).str("type"))
        val endpoints = root.arr("endpoints")
        assertNotNull(endpoints)
        val ep = endpoints!![0] as JsonNode.Obj
        assertEquals("wireguard", ep.str("type"))
        assertEquals("PRIVKEY", ep.str("private_key"))
        assertEquals(1420, ep.int("mtu"))
        assertEquals("10.7.0.2/32", (ep.arr("address")!![0] as JsonNode.Str).value)
        val peer = ep.arr("peers")!![0] as JsonNode.Obj
        assertEquals("wg.example.com", peer.str("address"))
        assertEquals(51820, peer.int("port"))
        assertEquals("PEERKEY", peer.str("public_key"))
        assertEquals("PSK", peer.str("pre_shared_key"))
        assertTrue(json.contains("\"endpoints\""))
    }

    @Test
    fun `wireguard refuses to use a password as the private key`() {
        // Regression: the builder used to read `password` before `privateKey`, so
        // anything typed in the Password box became the WireGuard key.
        val cfg = VpnConfig(
            name = "WG",
            protocol = VpnProtocol.WIREGUARD,
            host = "wg.example.com",
            port = 51820,
            password = "not-a-key",
            protocolData = mapOf(
                VpnConfig.KEY_PEER_PUBLIC_KEY to "PEERKEY",
                VpnConfig.KEY_LOCAL_ADDRESS to "10.7.0.2/32",
            ),
        )
        val error = runCatching { buildParsed(cfg) }.exceptionOrNull()
        assertNotNull("Password must not satisfy the private-key requirement", error)
        assertTrue(
            "Error should name the private key field: ${error?.message}",
            error!!.message!!.contains("private key", ignoreCase = true),
        )
    }

    @Test
    fun `wireguard never fabricates a tunnel address`() {
        // Regression: an empty address silently became 10.7.0.2/32, which also
        // collided with Rivo's own TUN address.
        val cfg = VpnConfig(
            name = "WG",
            protocol = VpnProtocol.WIREGUARD,
            host = "wg.example.com",
            port = 51820,
            extras = mapOf(VpnConfig.EXTRA_PRIVATE_KEY to "PRIVKEY"),
            protocolData = mapOf(VpnConfig.KEY_PEER_PUBLIC_KEY to "PEERKEY"),
        )
        assertEquals("", cfg.localAddress)
        val error = runCatching { buildParsed(cfg) }.exceptionOrNull()
        assertNotNull("An empty address must fail loudly, not default", error)
        assertTrue(
            "Error should name the tunnel address: ${error?.message}",
            error!!.message!!.contains("tunnel address", ignoreCase = true),
        )
    }

    @Test
    fun `socks and http proxies parse back with credentials`() {
        val socks = VpnConfig(
            name = "SOCKS",
            protocol = VpnProtocol.PROXY,
            host = "proxy.example.com",
            port = 1080,
            username = "user",
            password = "pw",
            subtype = ConfigSubtype.SOCKS,
        )
        val (root, _) = buildParsed(socks)
        val out = outbound(root)
        assertEquals("socks", out.str("type"))
        assertEquals("5", out.str("version"))
        assertEquals("user", out.str("username"))
        assertEquals("pw", out.str("password"))

        val http = socks.copy(subtype = ConfigSubtype.HTTP, port = 8080)
        val (rootHttp, _) = buildParsed(http)
        assertEquals("http", outbound(rootHttp).str("type"))
    }

    @Test
    fun `raw config passes through and loses only its tun inbound`() {
        val raw = """
            {
              "log": {"level": "warn"},
              "inbounds": [{"type": "tun", "tag": "tun-in", "interface_name": "tun0"}],
              "outbounds": [
                {"type": "shadowsocks", "tag": "my-ss", "server": "1.2.3.4", "server_port": 8388,
                 "method": "aes-256-gcm", "password": "pw"}
              ],
              "route": {"final": "my-ss"}
            }
        """.trimIndent()
        val cfg = VpnConfig(
            name = "RAW",
            protocol = VpnProtocol.RAW_JSON,
            host = "",
            port = 1,
            protocolData = mapOf(
                VpnConfig.KEY_RAW_JSON to raw,
                VpnConfig.KEY_ENDPOINT to "1.2.3.4:8388",
            ),
        )
        val outcome = SingBoxConfigBuilder.build(cfg)
        assertTrue(outcome is SingBoxConfigBuilder.BuildOutcome.Success)
        val json = (outcome as SingBoxConfigBuilder.BuildOutcome.Success).result.json
        val root = SimpleJson.parse(json) as JsonNode.Obj
        assertEquals("warn", root.obj("log")!!.str("level"))
        assertEquals("my-ss", root.obj("route")!!.str("final"))
        val inbounds = root.arr("inbounds")!!
        val types = inbounds.items.map { (it as JsonNode.Obj).str("type") }
        assertEquals(listOf("mixed"), types)
        assertEquals(
            "my-ss",
            (root.arr("outbounds")!![0] as JsonNode.Obj).str("tag"),
        )
        assertEquals(8388, (outcome as SingBoxConfigBuilder.BuildOutcome.Success).result.readinessPort)
    }

    @Test
    fun `raw config that is not valid json or has no outbounds is rejected`() {
        val bad = VpnConfig(
            name = "RAW",
            protocol = VpnProtocol.RAW_JSON,
            host = "",
            port = 1,
            protocolData = mapOf(VpnConfig.KEY_RAW_JSON to "{ not json"),
        )
        assertTrue(SingBoxConfigBuilder.build(bad) is SingBoxConfigBuilder.BuildOutcome.Failure)

        val noOutbounds = bad.copy(protocolData = mapOf(VpnConfig.KEY_RAW_JSON to "{\"inbounds\": []}"))
        val outcome = SingBoxConfigBuilder.build(noOutbounds)
        assertTrue(outcome is SingBoxConfigBuilder.BuildOutcome.Failure)
        assertTrue((outcome as SingBoxConfigBuilder.BuildOutcome.Failure).message.contains("outbound"))
    }

    @Test
    fun `build refuses protocols that are not sing-box backed`() {
        val dnstt = VpnConfig(name = "D", protocol = VpnProtocol.DNSTT, host = "1.1.1.1")
        assertTrue(SingBoxConfigBuilder.build(dnstt) is SingBoxConfigBuilder.BuildOutcome.Failure)
    }

    @Test
    fun `every generated document passes the app validator`() {
        val configs = listOf(
            vless(),
            VpnConfig(
                name = "VM", protocol = VpnProtocol.VMESS, host = "vm.example.com", port = 443,
                protocolData = mapOf(VpnConfig.KEY_UUID to uuid),
            ),
            VpnConfig(
                name = "TJ", protocol = VpnProtocol.TROJAN, host = "tj.example.com", port = 443,
                password = "pw",
            ),
            VpnConfig(
                name = "SS", protocol = VpnProtocol.SHADOWSOCKS, host = "ss.example.com", port = 8388,
                password = "pw", subtype = ConfigSubtype.SS,
            ),
            VpnConfig(
                name = "HY", protocol = VpnProtocol.HYSTERIA2, host = "hy.example.com", port = 443,
                password = "pw",
            ),
            VpnConfig(
                name = "TU", protocol = VpnProtocol.TUIC, host = "tu.example.com", port = 443,
                password = "pw", protocolData = mapOf(VpnConfig.KEY_UUID to uuid),
            ),
            VpnConfig(
                name = "WG", protocol = VpnProtocol.WIREGUARD, host = "wg.example.com", port = 51820,
                // Key from the private-key field only, and an explicit tunnel
                // address: neither is allowed to be fabricated any more.
                extras = mapOf(VpnConfig.EXTRA_PRIVATE_KEY to "PRIV"),
                protocolData = mapOf(
                    VpnConfig.KEY_PEER_PUBLIC_KEY to "PEER",
                    VpnConfig.KEY_LOCAL_ADDRESS to "10.7.0.2/32",
                ),
            ),
            VpnConfig(
                name = "PX", protocol = VpnProtocol.PROXY, host = "px.example.com", port = 1080,
                subtype = ConfigSubtype.SOCKS,
            ),
        )
        for (cfg in configs) {
            val (root, json) = buildParsed(cfg)
            assertEquals(
                "validator rejected generated ${cfg.protocol} document: ${SingBoxConfigBuilder.validateDocument(json)}",
                emptyList<String>(),
                SingBoxConfigBuilder.validateDocument(json),
            )
            assertEquals(emptyList<String>(), ProtocolValidator.validate(cfg))
            assertNotNull(root.arr("inbounds"))
        }
    }

    @Test
    fun `validator rejects documents without inbounds or outbounds`() {
        assertTrue(SingBoxConfigBuilder.validateDocument("{}").isNotEmpty())
        assertTrue(SingBoxConfigBuilder.validateDocument("not json").isNotEmpty())
        assertTrue(
            SingBoxConfigBuilder.validateDocument("""{"outbounds":[{"type":"direct"}]}""").isNotEmpty(),
        )
    }
}
