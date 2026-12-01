package app.rivo.vpn

import app.rivo.vpn.core.model.ConfigSubtype
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.data.repository.ConfigRepository
import app.rivo.vpn.engine.ProtocolValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Model-level rules for the new protocol types: protocol-aware duplicate
 * detection, Shadowsocks/Proxy sub-type switching that keeps data, badge
 * labels, stored-name round-trips and per-protocol validation.
 */
class ProtocolModelTest {

    private val uuid = "bf000d23-0752-40b4-affe-68f7707a9661"

    private fun vless(host: String = "edge.example.com", port: Int = 443) = VpnConfig(
        id = "vless-1",
        name = "Edge",
        protocol = VpnProtocol.VLESS,
        host = host,
        port = port,
        protocolData = mapOf(VpnConfig.KEY_UUID to uuid),
    )

    @Test
    fun `all eleven protocols are present with unique names and short codes`() {
        assertEquals(11, VpnProtocol.entries.size)
        assertEquals(11, VpnProtocol.entries.map { it.name }.distinct().size)
        assertEquals(11, VpnProtocol.entries.map { it.displayName }.distinct().size)
        assertEquals(11, VpnProtocol.entries.map { it.shortCode }.distinct().size)
        // The original protocol keeps its exact stored name, display name and code.
        assertEquals("DNSTT", VpnProtocol.DNSTT.name)
        assertEquals("DNSTT + SSH", VpnProtocol.DNSTT.displayName)
        assertEquals("DN", VpnProtocol.DNSTT.shortCode)
        assertEquals(VpnProtocol.DNSTT, VpnProtocol.fromStored("DNSTT"))
        assertEquals(VpnProtocol.DNSTT, VpnProtocol.fromStored("dnstt + ssh"))
        assertNull(VpnProtocol.fromStored("OPENVPN"))
        assertNull(VpnProtocol.fromStored(""))
        assertNull(VpnProtocol.fromStored(null))
    }

    @Test
    fun `only dnstt and ssh avoid the sing-box core`() {
        assertEquals(app.rivo.vpn.core.model.VpnCoreEngine.DNSTT_SSH, VpnProtocol.DNSTT.coreEngine)
        assertEquals(app.rivo.vpn.core.model.VpnCoreEngine.SSH_ONLY, VpnProtocol.SSH.coreEngine)
        val singBox = VpnProtocol.entries.filter { it.usesSingBox }.map { it.name }
        assertEquals(
            listOf("VLESS", "VMESS", "TROJAN", "SHADOWSOCKS", "HYSTERIA2", "TUIC", "WIREGUARD", "PROXY", "RAW_JSON"),
            singBox,
        )
    }

    @Test
    fun `duplicate detection includes protocol and subtype`() {
        val a = vless()
        assertTrue(VpnConfig.isDuplicate(a, vless()))
        // Different protocol, same endpoint/credentials: NOT a duplicate.
        assertFalse(VpnConfig.isDuplicate(a, a.copy(protocol = VpnProtocol.VMESS, id = "vm")))
        // Different protocol payload: NOT a duplicate.
        assertFalse(VpnConfig.isDuplicate(a, a.copy(id = "b", protocolData = emptyMap())))
        // Different endpoint: NOT a duplicate.
        assertFalse(VpnConfig.isDuplicate(a, vless(port = 8443)))

        val ssBase = VpnConfig(
            name = "SS",
            protocol = VpnProtocol.SHADOWSOCKS,
            host = "ss.example.com",
            port = 8388,
            password = "pw",
            subtype = ConfigSubtype.SS,
            protocolData = mapOf(VpnConfig.KEY_SS_METHOD to "aes-256-gcm"),
        )
        assertTrue(VpnConfig.isDuplicate(ssBase, ssBase.copy(id = "other")))
        assertFalse(VpnConfig.isDuplicate(ssBase, ssBase.copy(id = "ssr", subtype = ConfigSubtype.SSR)))

        val proxy = VpnConfig(
            name = "PX",
            protocol = VpnProtocol.PROXY,
            host = "p.example.com",
            port = 1080,
            subtype = ConfigSubtype.SOCKS,
        )
        assertFalse(VpnConfig.isDuplicate(proxy, proxy.copy(id = "http", subtype = ConfigSubtype.HTTP)))
    }

    @Test
    fun `import deduplication keeps new protocol configs and respects their identity`() {
        val existing = listOf(vless())
        val incoming = listOf(
            vless().copy(id = "dup"),
            vless().copy(id = "diff-port", port = 8443),
            vless().copy(id = "vmess", protocol = VpnProtocol.VMESS),
        )
        val outcome = ConfigRepository.deduplicateForImport(existing, incoming)
        assertEquals(2, outcome.imported.size)
        assertEquals(1, outcome.skippedDuplicates)
        assertEquals(listOf("diff-port", "vmess"), outcome.imported.map { it.id })
        // Protocol is never rewritten to DNSTT.
        assertEquals(VpnProtocol.VMESS, outcome.imported.last().protocol)
    }

    @Test
    fun `shadowsocks subtype switching keeps typed data`() {
        // Simulates the editor: same held values, only the sub-type changes.
        val typed = mutableMapOf(
            VpnConfig.KEY_SS_METHOD to "2022-blake3-aes-256-gcm",
            VpnConfig.KEY_SSR_PROTOCOL to "auth_aes128_sha1",
            VpnConfig.KEY_SSR_PROTOCOL_PARAM to "42:abc",
            VpnConfig.KEY_SSR_OBFS to "http_simple",
            VpnConfig.KEY_SSR_OBFS_PARAM to "cdn.example.com",
        )
        val asSs2022 = VpnConfig(
            name = "Node", protocol = VpnProtocol.SHADOWSOCKS, host = "h.example.com", port = 8388,
            password = "pw", subtype = ConfigSubtype.SS2022, protocolData = typed.toMap(),
        )
        val asSsr = asSs2022.copy(subtype = ConfigSubtype.SSR)
        val asSs = asSs2022.copy(subtype = ConfigSubtype.SS)

        assertEquals("auth_aes128_sha1", asSsr.ssrProtocol)
        assertEquals("42:abc", asSsr.ssrProtocolParam)
        assertEquals("http_simple", asSsr.ssrObfs)
        assertEquals("cdn.example.com", asSsr.ssrObfsParam)
        // The same values survive switching back and forth.
        assertEquals(typed, asSs.protocolData)
        assertEquals(typed, asSsr.protocolData)
        // Badges follow the sub-type.
        assertEquals("Shadowsocks 2022", asSs2022.badgeLabel)
        assertEquals("ShadowsocksR", asSsr.badgeLabel)
        assertEquals("Shadowsocks", asSs.badgeLabel)
    }

    @Test
    fun `proxy subtype switching changes only the badge and outbound type`() {
        val socks = VpnConfig(
            name = "Proxy", protocol = VpnProtocol.PROXY, host = "p.example.com", port = 1080,
            username = "u", password = "p", subtype = ConfigSubtype.SOCKS,
        )
        val http = socks.copy(subtype = ConfigSubtype.HTTP)
        assertEquals("SOCKS", socks.badgeLabel)
        assertEquals("HTTP", http.badgeLabel)
        assertEquals(socks.protocolData, http.protocolData)
        assertEquals(socks.username, http.username)
        assertEquals("socks", VpnProtocol.PROXY.singBoxOutboundType(socks.subtype))
        assertEquals("http", VpnProtocol.PROXY.singBoxOutboundType(http.subtype))
    }

    @Test
    fun `subtype defaults normalise cleanly for storage`() {
        assertEquals(ConfigSubtype.SS, VpnConfig(
            name = "s", protocol = VpnProtocol.SHADOWSOCKS, host = "h",
        ).effectiveSubtype())
        assertEquals(ConfigSubtype.SOCKS, VpnConfig(
            name = "p", protocol = VpnProtocol.PROXY, host = "h",
        ).effectiveSubtype())
        assertEquals(ConfigSubtype.NONE, vless().effectiveSubtype())
        assertEquals(ConfigSubtype.SS2022, ConfigSubtype.fromStored("SS2022"))
        assertEquals(ConfigSubtype.SSR, ConfigSubtype.fromStored("ShadowsocksR"))
        assertEquals(ConfigSubtype.NONE, ConfigSubtype.fromStored(null))
    }

    @Test
    fun `validation requires address port and protocol specific fields`() {
        // Missing address + bad port
        val badEndpoint = vless(host = "", port = 0)
        val endpointErrors = ProtocolValidator.validate(badEndpoint)
        assertTrue(endpointErrors.any { it.contains("Address") })
        assertTrue(endpointErrors.any { it.contains("Port") })

        // Bad UUID
        assertTrue(
            ProtocolValidator.validate(
                vless().copy(protocolData = mapOf(VpnConfig.KEY_UUID to "nope")),
            ).any { it.contains("UUID") },
        )

        // Reality needs a public key and SNI
        val reality = vless().copy(
            protocolData = mapOf(
                VpnConfig.KEY_UUID to uuid,
                VpnConfig.KEY_SECURITY to "reality",
            ),
        )
        val realityErrors = ProtocolValidator.validate(reality)
        assertTrue(realityErrors.any { it.contains("public key") })
        assertTrue(realityErrors.any { it.contains("SNI") })

        // Shadowsocks 2022 must use a 2022 method
        val ss2022 = VpnConfig(
            name = "s", protocol = VpnProtocol.SHADOWSOCKS, host = "h.example.com", port = 8388,
            password = "pw", subtype = ConfigSubtype.SS2022,
            protocolData = mapOf(VpnConfig.KEY_SS_METHOD to "aes-256-gcm"),
        )
        assertTrue(ProtocolValidator.validate(ss2022).any { it.contains("2022") })

        // Hysteria2 salamander needs an obfs password
        val hy = VpnConfig(
            name = "hy", protocol = VpnProtocol.HYSTERIA2, host = "h.example.com", port = 443,
            password = "pw", protocolData = mapOf(VpnConfig.KEY_OBFS to "salamander"),
        )
        assertTrue(ProtocolValidator.validate(hy).any { it.contains("obfs password") })

        // WireGuard needs a peer key
        val wg = VpnConfig(
            name = "wg", protocol = VpnProtocol.WIREGUARD, host = "h.example.com", port = 51820,
            password = "priv",
        )
        assertTrue(ProtocolValidator.validate(wg).any { it.contains("Peer public key") })

        // RAW must be a valid sing-box document
        val raw = VpnConfig(
            name = "raw", protocol = VpnProtocol.RAW_JSON, host = "", port = 1,
            protocolData = mapOf(VpnConfig.KEY_RAW_JSON to "{}"),
        )
        assertTrue(ProtocolValidator.validate(raw).any { it.contains("outbound") })

        // Valid configs produce no errors
        assertEquals(
            emptyList<String>(),
            ProtocolValidator.validate(
                VpnConfig(
                    name = "wg", protocol = VpnProtocol.WIREGUARD, host = "h.example.com", port = 51820,
                    // Real values: a password no longer satisfies the key field and
                    // an empty address is no longer replaced with a fabricated one.
                    extras = mapOf(VpnConfig.EXTRA_PRIVATE_KEY to "priv"),
                    protocolData = mapOf(
                        VpnConfig.KEY_PEER_PUBLIC_KEY to "peer",
                        VpnConfig.KEY_LOCAL_ADDRESS to "10.7.0.2/32",
                    ),
                ),
            ),
        )
    }

    @Test
    fun `dnstt validation is untouched by the new validator`() {
        val dnstt = VpnConfig(
            id = "d", name = "D", protocol = VpnProtocol.DNSTT, host = "8.8.8.8", port = 53,
            username = "u", password = "p",
            extras = mapOf(
                VpnConfig.EXTRA_NAMESERVER to "t.example.com",
                VpnConfig.EXTRA_PUBLIC_KEY to "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            ),
        )
        assertEquals(app.rivo.vpn.engine.EngineValidator.validate(dnstt), ProtocolValidator.validate(dnstt))
        assertEquals(emptyList<String>(), ProtocolValidator.validate(dnstt))
        // An SSH-only config must not be asked for DNSTT fields.
        assertEquals(
            emptyList<String>(),
            ProtocolValidator.validate(
                VpnConfig(
                    name = "s", protocol = VpnProtocol.SSH, host = "ssh.example.com", port = 22,
                    username = "root", password = "pw",
                ),
            ),
        )
    }
}
