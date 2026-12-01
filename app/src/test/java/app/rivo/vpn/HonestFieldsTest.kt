package app.rivo.vpn

import app.rivo.vpn.core.json.JsonNode
import app.rivo.vpn.core.json.SimpleJson
import app.rivo.vpn.core.model.ConfigSubtype
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.ProtocolValidator
import app.rivo.vpn.engine.singbox.SingBoxConfigBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "No field is silently ignored, and no value is invented."
 *
 * Each test here pins a case that used to lie to the user: a setting that looked
 * applied but was overwritten, hardcoded, clamped, or ignored altogether.
 */
class HonestFieldsTest {

    private val peerKey = "PEERKEY"
    private val localAddr = "10.7.0.2/32"

    private fun build(config: VpnConfig): JsonNode.Obj {
        val outcome = SingBoxConfigBuilder.build(config)
        assertTrue(
            "Expected a document, got $outcome",
            outcome is SingBoxConfigBuilder.BuildOutcome.Success,
        )
        val built = (outcome as SingBoxConfigBuilder.BuildOutcome.Success).result
        return SimpleJson.parse(built.json) as JsonNode.Obj
    }

    private fun wireGuard(extra: Map<String, String> = emptyMap(), data: Map<String, String> = emptyMap()) =
        VpnConfig(
            name = "WG",
            protocol = VpnProtocol.WIREGUARD,
            host = "wg.example.com",
            port = 51820,
            password = "PRIVKEY",
            extras = extra,
            protocolData = mapOf(
                VpnConfig.KEY_PEER_PUBLIC_KEY to peerKey,
                VpnConfig.KEY_LOCAL_ADDRESS to localAddr,
            ) + data,
        )

    private fun endpointOf(root: JsonNode.Obj): JsonNode.Obj =
        root.arr("endpoints")!![0] as JsonNode.Obj

    // ---------------------------------------------------------------- WireGuard

    @Test
    fun `wireguard allowed ips come from the config, so split tunnel works`() {
        val root = build(wireGuard(data = mapOf(VpnConfig.KEY_ALLOWED_IPS to "10.0.0.0/8, 192.168.0.0/16")))
        val peer = endpointOf(root).arr("peers")!![0] as JsonNode.Obj
        val ips = peer.arr("allowed_ips")!!.items.map { (it as JsonNode.Str).value }
        assertEquals(listOf("10.0.0.0/8", "192.168.0.0/16"), ips)
    }

    @Test
    fun `wireguard defaults to full tunnel only when nothing is configured`() {
        val root = build(wireGuard())
        val peer = endpointOf(root).arr("peers")!![0] as JsonNode.Obj
        val ips = peer.arr("allowed_ips")!!.items.map { (it as JsonNode.Str).value }
        assertEquals(listOf("0.0.0.0/0", "::/0"), ips)
    }

    @Test
    fun `wireguard keepalive is never invented`() {
        val withoutKeepAlive = endpointOf(build(wireGuard())).arr("peers")!![0] as JsonNode.Obj
        assertFalse(
            "No keepalive must be sent when none was configured",
            withoutKeepAlive.has("persistent_keepalive_interval"),
        )

        val withKeepAlive = endpointOf(
            build(wireGuard(data = mapOf(VpnConfig.KEY_WG_KEEPALIVE to "15"))),
        ).arr("peers")!![0] as JsonNode.Obj
        assertEquals(15, withKeepAlive.int("persistent_keepalive_interval"))
    }

    @Test
    fun `an out of range port is reported, not quietly clamped`() {
        val bad = wireGuard().copy(port = 70000)
        val error = runCatching { build(bad) }.exceptionOrNull()
        assertNotNull("A 70000 port must fail, not become 65535", error)
        assertTrue(error!!.message!!.contains("65535"))
    }

    // --------------------------------------------------------------------- VMess

    @Test
    fun `vmess alter id must be a number rather than silently becoming zero`() {
        val cfg = VpnConfig(
            name = "VM", protocol = VpnProtocol.VMESS, host = "vm.example.com", port = 443,
            protocolData = mapOf(
                VpnConfig.KEY_UUID to "11111111-2222-3333-4444-555555555555",
                VpnConfig.KEY_ALTER_ID to "abc",
            ),
        )
        val error = runCatching { build(cfg) }.exceptionOrNull()
        assertNotNull("A non-numeric Alter ID must be reported", error)
    }

    @Test
    fun `vmess legacy alter id is reported as unsupported instead of ignored`() {
        val cfg = VpnConfig(
            name = "VM", protocol = VpnProtocol.VMESS, host = "vm.example.com", port = 443,
            protocolData = mapOf(
                VpnConfig.KEY_UUID to "11111111-2222-3333-4444-555555555555",
                VpnConfig.KEY_ALTER_ID to "64",
            ),
        )
        val errors = ProtocolValidator.validateSingBoxProtocol(cfg)
        assertTrue(
            "Legacy Alter ID must be named as unsupported: $errors",
            errors.any { it.contains("legacy", ignoreCase = true) },
        )
    }

    @Test
    fun `vmess tls mode is not mistaken for the cipher`() {
        // "tls" is a TLS mode; passing it as the cipher used to be accepted and
        // then rejected by the core with an unhelpful message.
        val cfg = VpnConfig(
            name = "VM", protocol = VpnProtocol.VMESS, host = "vm.example.com", port = 443,
            protocolData = mapOf(
                VpnConfig.KEY_UUID to "11111111-2222-3333-4444-555555555555",
                VpnConfig.KEY_ENCRYPT_METHOD to "tls",
            ),
        )
        val error = runCatching { build(cfg) }.exceptionOrNull()
        assertNotNull("A TLS mode is not a VMess cipher", error)
        assertTrue(error!!.message!!.contains("encrypt method", ignoreCase = true))
    }

    // -------------------------------------------------------------------- Trojan

    @Test
    fun `trojan header type is refused instead of ignored`() {
        val cfg = VpnConfig(
            name = "TJ", protocol = VpnProtocol.TROJAN, host = "tj.example.com", port = 443,
            password = "pw",
            protocolData = mapOf(VpnConfig.KEY_HEADER_TYPE to "http"),
        )
        val error = runCatching { build(cfg) }.exceptionOrNull()
        assertNotNull("Trojan-Go obfs must not be silently dropped", error)
        assertTrue(error!!.message!!.contains("Header type", ignoreCase = true))
    }

    // --------------------------------------------------------------------- VLESS

    @Test
    fun `reality rejects an invalid public key and short id`() {
        val base = VpnConfig(
            name = "VL", protocol = VpnProtocol.VLESS, host = "vl.example.com", port = 443,
            protocolData = mapOf(
                VpnConfig.KEY_UUID to "11111111-2222-3333-4444-555555555555",
                VpnConfig.KEY_SECURITY to "reality",
                VpnConfig.KEY_SNI to "www.example.com",
            ),
        )
        val badKey = ProtocolValidator.validateSingBoxProtocol(
            base.copy(protocolData = base.protocolData + (VpnConfig.KEY_REALITY_PUBLIC_KEY to "short")),
        )
        assertTrue("A short key must be rejected: $badKey", badKey.any { it.contains("public key", true) })

        val goodKey = "A".repeat(43)
        val badShortId = ProtocolValidator.validateSingBoxProtocol(
            base.copy(
                protocolData = base.protocolData + mapOf(
                    VpnConfig.KEY_REALITY_PUBLIC_KEY to goodKey,
                    VpnConfig.KEY_REALITY_SHORT_ID to "0123456789abcdef00",
                ),
            ),
        )
        assertTrue("A 18-char short ID must be rejected: $badShortId", badShortId.any { it.contains("short ID", true) })

        val ok = ProtocolValidator.validateSingBoxProtocol(
            base.copy(
                protocolData = base.protocolData + mapOf(
                    VpnConfig.KEY_REALITY_PUBLIC_KEY to goodKey,
                    VpnConfig.KEY_REALITY_SHORT_ID to "a1b2c3d4",
                ),
            ),
        )
        assertTrue("A valid 8-hex short ID must pass: $ok", ok.none { it.contains("short ID", true) })
    }

    @Test
    fun `certificate checking cannot be disabled by a hidden raw key`() {
        val cfg = VpnConfig(
            name = "VL", protocol = VpnProtocol.VLESS, host = "vl.example.com", port = 443,
            protocolData = mapOf(
                VpnConfig.KEY_UUID to "11111111-2222-3333-4444-555555555555",
                VpnConfig.KEY_SECURITY to "tls",
                "insecure" to "1",
            ),
        )
        val root = build(cfg)
        val outbound = root.arr("outbounds")!![0] as JsonNode.Obj
        val tlsNode = outbound.obj("tls")
        assertNotNull(tlsNode)
        assertFalse(
            "An unexposed 'insecure' key must not disable verification",
            tlsNode!!.has("insecure"),
        )
    }

    // ---------------------------------------------------------------------- Proxy

    @Test
    fun `proxy types map to their real socks versions`() {
        val socks5 = VpnConfig(
            name = "P1", protocol = VpnProtocol.PROXY, host = "px.example.com", port = 1080,
            subtype = ConfigSubtype.SOCKS,
        )
        assertEquals("5", (build(socks5).arr("outbounds")!![0] as JsonNode.Obj).str("version"))

        val socks4 = socks5.copy(subtype = ConfigSubtype.SOCKS4)
        assertEquals("4", (build(socks4).arr("outbounds")!![0] as JsonNode.Obj).str("version"))
    }

    @Test
    fun `socks4 refuses username authentication it does not have`() {
        val cfg = VpnConfig(
            name = "P4", protocol = VpnProtocol.PROXY, host = "px.example.com", port = 1080,
            username = "user", password = "pw", subtype = ConfigSubtype.SOCKS4,
        )
        val error = runCatching { build(cfg) }.exceptionOrNull()
        assertNotNull("SOCKS4 has no password auth", error)
        assertTrue(error!!.message!!.contains("SOCKS4", ignoreCase = true))
    }

    @Test
    fun `https proxy establishes tls while http does not`() {
        val http = VpnConfig(
            name = "P2", protocol = VpnProtocol.PROXY, host = "px.example.com", port = 8080,
            subtype = ConfigSubtype.HTTP,
        )
        val httpNode = build(http).arr("outbounds")!![0] as JsonNode.Obj
        assertFalse("Plain HTTP proxy must not add TLS", httpNode.has("tls"))

        val https = http.copy(subtype = ConfigSubtype.HTTPS, port = 8443)
        val httpsNode = build(https).arr("outbounds")!![0] as JsonNode.Obj
        assertNotNull("HTTPS proxy must negotiate TLS itself", httpsNode.obj("tls"))
    }
}
