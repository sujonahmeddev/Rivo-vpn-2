package app.rivo.vpn

import app.rivo.vpn.core.model.ConfigSubtype
import app.rivo.vpn.core.model.ShareLinkCodec
import app.rivo.vpn.core.model.ShareLinkResult
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.util.Base64Codec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One valid link and one clearly invalid link per protocol editor, plus
 * round-trips through [ShareLinkCodec.format] for the protocols whose links
 * the app can produce.
 */
class ShareLinkCodecTest {

    private val uuid = "bf000d23-0752-40b4-affe-68f7707a9661"

    private fun parseOk(link: String, protocol: VpnProtocol): VpnConfig {
        val result = ShareLinkCodec.parse(link, protocol)
        assertTrue("expected success for $link, got $result", result is ShareLinkResult.Success)
        return (result as ShareLinkResult.Success).config
    }

    private fun parseErr(link: String, protocol: VpnProtocol): String {
        val result = ShareLinkCodec.parse(link, protocol)
        assertTrue("expected failure for $link, got $result", result is ShareLinkResult.Failure)
        return (result as ShareLinkResult.Failure).reason
    }

    private fun vmessLink(
        host: String = "vm.example.com",
        port: Int = 443,
        id: String = uuid,
        net: String = "ws",
        tls: String = "tls",
        ps: String = "VM Node",
    ): String {
        val json = """{"v":"2","ps":"$ps","add":"$host","port":"$port","id":"$id","aid":"0",""" +
            """"scy":"auto","net":"$net","type":"none","host":"cdn.example.com","path":"/ws",""" +
            """"tls":"$tls","sni":"$host"}"""
        return "vmess://" + Base64Codec.encodeToStringUtf8(json)
    }

    @Test
    fun `vless valid and invalid links`() {
        val cfg = parseOk(
            "vless://$uuid@edge.example.com:443?type=ws&security=reality&pbk=PUBKEY&sid=ab12&" +
                "sni=edge.example.com&fp=chrome&flow=xtls-rprx-vision#Edge%20Node",
            VpnProtocol.VLESS,
        )
        assertEquals(VpnProtocol.VLESS, cfg.protocol)
        assertEquals("edge.example.com", cfg.host)
        assertEquals(443, cfg.port)
        assertEquals(uuid, cfg.uuid)
        assertEquals("ws", cfg.transport)
        assertEquals("reality", cfg.security)
        assertEquals("PUBKEY", cfg.realityPublicKey)
        assertEquals("ab12", cfg.realityShortId)
        assertEquals("chrome", cfg.fingerprint)
        assertEquals("Edge Node", cfg.name)

        assertTrue(parseErr("vless://not-a-uuid@host:443", VpnProtocol.VLESS).contains("UUID"))
        assertTrue(parseErr("", VpnProtocol.VLESS).contains("Paste a share link"))
        assertTrue(parseErr("ss://abc@host:1", VpnProtocol.VLESS).contains("Shadowsocks"))
    }

    @Test
    fun `vmess valid and invalid links`() {
        val cfg = parseOk(vmessLink(), VpnProtocol.VMESS)
        assertEquals("vm.example.com", cfg.host)
        assertEquals(443, cfg.port)
        assertEquals(uuid, cfg.uuid)
        assertEquals("ws", cfg.transport)
        assertEquals("tls", cfg.tlsType)
        assertEquals("VM Node", cfg.name)

        assertNotNull(parseErr("vmess://bm90LWpzb24", VpnProtocol.VMESS))
        assertTrue(parseErr("vmess://", VpnProtocol.VMESS).contains("empty"))
    }

    @Test
    fun `trojan valid and invalid links`() {
        val cfg = parseOk("trojan://secret-pass@tj.example.com:8443?sni=tj.example.com#T", VpnProtocol.TROJAN)
        assertEquals("secret-pass", cfg.password)
        assertEquals(8443, cfg.port)
        assertEquals("tj.example.com", cfg.sni)
        assertTrue(parseErr("trojan://@tj.example.com:8443", VpnProtocol.TROJAN).contains("password"))
    }

    @Test
    fun `shadowsocks valid and invalid links`() {
        val userInfo = Base64Codec.encodeUrlSafe("aes-256-gcm:pw-123".toByteArray())
        val cfg = parseOk("ss://$userInfo@ss.example.com:8388#SS%20Node", VpnProtocol.SHADOWSOCKS)
        assertEquals("aes-256-gcm", cfg.ssMethod)
        assertEquals("pw-123", cfg.password)
        assertEquals(8388, cfg.port)
        assertEquals(ConfigSubtype.SS, cfg.subtype)

        val legacy = Base64Codec.encodeToStringUtf8("chacha20-ietf-poly1305:pw@legacy.example.com:9000")
        val legacyCfg = parseOk("ss://$legacy#Legacy", VpnProtocol.SHADOWSOCKS)
        assertEquals("legacy.example.com", legacyCfg.host)
        assertEquals(9000, legacyCfg.port)

        val ss2022 = parseOk(
            "ss://" + Base64Codec.encodeUrlSafe("2022-blake3-aes-128-gcm:PSK==".toByteArray()) +
                "@h:8443",
            VpnProtocol.SHADOWSOCKS,
        )
        assertEquals(ConfigSubtype.SS2022, ss2022.subtype)

        assertTrue(parseErr("ss://@host:8388", VpnProtocol.SHADOWSOCKS).length > 0)
    }

    @Test
    fun `shadowsocksr valid and invalid links`() {
        // host:port:protocol:method:obfs:password_b64/?remarks=b64
        val password = Base64Codec.encodeUrlSafe("ssr-pass".toByteArray()).trimEnd('=')
        val remarks = Base64Codec.encodeUrlSafe("SSR Node".toByteArray()).trimEnd('=')
        val payload = "ssr.example.com:9001:auth_aes128_md5:aes-256-cfb:tls1.2_ticket_auth:$password" +
            "/?remarks=$remarks"
        val cfg = parseOk("ssr://" + Base64Codec.encodeUrlSafe(payload.toByteArray()).trimEnd('='), VpnProtocol.SHADOWSOCKS)
        assertEquals(ConfigSubtype.SSR, cfg.subtype)
        assertEquals("ssr.example.com", cfg.host)
        assertEquals(9001, cfg.port)
        assertEquals("auth_aes128_md5", cfg.ssrProtocol)
        assertEquals("tls1.2_ticket_auth", cfg.ssrObfs)
        assertEquals("ssr-pass", cfg.password)
        assertEquals("SSR Node", cfg.name)

        assertTrue(parseErr("ssr://", VpnProtocol.SHADOWSOCKS).contains("empty"))
        assertTrue(parseErr("ssr://" + Base64Codec.encodeUrlSafe("only:two".toByteArray()), VpnProtocol.SHADOWSOCKS).isNotEmpty())
    }

    @Test
    fun `hysteria2 valid and invalid links`() {
        val cfg = parseOk(
            "hysteria2://hy2-pass@hy.example.com:443?sni=hy.example.com&obfs=salamander&obfs-password=ob&alpn=h3#HY",
            VpnProtocol.HYSTERIA2,
        )
        assertEquals("hy2-pass", cfg.password)
        assertEquals("salamander", cfg.obfs)
        assertEquals("ob", cfg.obfsPassword)
        assertEquals("h3", cfg.alpn)

        val hy2Alias = parseOk("hy2://pw@hy.example.com#Alias", VpnProtocol.HYSTERIA2)
        assertEquals(443, hy2Alias.port)

        assertTrue(parseErr("hysteria2://@host:443", VpnProtocol.HYSTERIA2).contains("password"))
    }

    @Test
    fun `tuic valid and invalid links`() {
        val cfg = parseOk(
            "tuic://$uuid:tuic-pass@tu.example.com:443?congestion_control=bbr&alpn=h3&sni=tu.example.com#TUIC",
            VpnProtocol.TUIC,
        )
        assertEquals(uuid, cfg.uuid)
        assertEquals("tuic-pass", cfg.password)
        assertEquals("bbr", cfg.congestionControl)
        assertTrue(parseErr("tuic://@tu.example.com:443", VpnProtocol.TUIC).contains("UUID"))
    }

    @Test
    fun `wireguard valid and invalid links`() {
        val link = "wg://PRIVATEKEY@wg.example.com:51820?publickey=PEERKEY&presharedkey=PSK" +
            "&address=10.7.0.2/32&mtu=1420#WG"
        val cfg = parseOk(link, VpnProtocol.WIREGUARD)
        assertEquals("PRIVATEKEY", cfg.password)
        assertEquals("PEERKEY", cfg.peerPublicKey)
        assertEquals("PSK", cfg.presharedKey)
        assertEquals("10.7.0.2/32", cfg.localAddress)
        assertEquals(1420, cfg.wireGuardMtu)
        assertEquals(51820, cfg.port)

        assertTrue(parseErr("wg://PK@host:51820", VpnProtocol.WIREGUARD).contains("public key"))
    }

    @Test
    fun `proxy valid and invalid links`() {
        val socks = parseOk("socks://user:pass@proxy.example.com:1080#P", VpnProtocol.PROXY)
        assertEquals(ConfigSubtype.SOCKS, socks.subtype)
        assertEquals("user", socks.username)
        assertEquals("pass", socks.password)

        val http = parseOk("http://proxy.example.com:8080", VpnProtocol.PROXY)
        assertEquals(ConfigSubtype.HTTP, http.subtype)
        assertTrue(parseErr("socks://user:pass@proxy.example.com", VpnProtocol.PROXY).isNotEmpty())
    }

    @Test
    fun `format round-trips keep the important fields`() {
        val vless = VpnConfig(
            name = "Edge Node",
            protocol = VpnProtocol.VLESS,
            host = "edge.example.com",
            port = 443,
            protocolData = mapOf(
                VpnConfig.KEY_UUID to uuid,
                VpnConfig.KEY_TRANSPORT to "ws",
                VpnConfig.KEY_SECURITY to "tls",
                VpnConfig.KEY_SNI to "edge.example.com",
            ),
        )
        val vlessBack = parseOk(ShareLinkCodec.format(vless)!!, VpnProtocol.VLESS)
        assertEquals(vless.host, vlessBack.host)
        assertEquals(vless.port, vlessBack.port)
        assertEquals(uuid, vlessBack.uuid)
        assertEquals("ws", vlessBack.transport)
        assertEquals("Edge Node", vlessBack.name)

        val vmess = vless.copy(protocol = VpnProtocol.VMESS, protocolData = mapOf(VpnConfig.KEY_UUID to uuid))
        val vmessBack = parseOk(ShareLinkCodec.format(vmess)!!, VpnProtocol.VMESS)
        assertEquals(uuid, vmessBack.uuid)
        assertEquals(vmess.host, vmessBack.host)

        val ssr = VpnConfig(
            name = "SSR",
            protocol = VpnProtocol.SHADOWSOCKS,
            host = "ssr.example.com",
            port = 9001,
            password = "pw",
            subtype = ConfigSubtype.SSR,
            protocolData = mapOf(
                VpnConfig.KEY_SS_METHOD to "aes-256-cfb",
                VpnConfig.KEY_SSR_PROTOCOL to "auth_aes128_md5",
                VpnConfig.KEY_SSR_OBFS to "tls1.2_ticket_auth",
            ),
        )
        val ssrBack = parseOk(ShareLinkCodec.format(ssr)!!, VpnProtocol.SHADOWSOCKS)
        assertEquals(ConfigSubtype.SSR, ssrBack.subtype)
        assertEquals("pw", ssrBack.password)
        assertEquals("auth_aes128_md5", ssrBack.ssrProtocol)

        val wg = VpnConfig(
            name = "WG",
            protocol = VpnProtocol.WIREGUARD,
            host = "wg.example.com",
            port = 51820,
            password = "PRIV",
            protocolData = mapOf(VpnConfig.KEY_PEER_PUBLIC_KEY to "PEER"),
        )
        val wgBack = parseOk(ShareLinkCodec.format(wg)!!, VpnProtocol.WIREGUARD)
        assertEquals("PRIV", wgBack.password)
        assertEquals("PEER", wgBack.peerPublicKey)

        // DNSTT/SSH have no share link format on purpose.
        assertNull(ShareLinkCodec.format(VpnConfig(name = "d", host = "h", protocol = VpnProtocol.DNSTT)))
    }

    @Test
    fun `detectProtocol recognises every supported scheme`() {
        assertEquals(VpnProtocol.VLESS, ShareLinkCodec.detectProtocol("vless://x@h:1"))
        assertEquals(VpnProtocol.VMESS, ShareLinkCodec.detectProtocol("vmess://abc"))
        assertEquals(VpnProtocol.TROJAN, ShareLinkCodec.detectProtocol("trojan://p@h:1"))
        assertEquals(VpnProtocol.SHADOWSOCKS, ShareLinkCodec.detectProtocol("ss://a@h:1"))
        assertEquals(VpnProtocol.SHADOWSOCKS, ShareLinkCodec.detectProtocol("ssr://abc"))
        assertEquals(VpnProtocol.HYSTERIA2, ShareLinkCodec.detectProtocol("hysteria2://p@h:1"))
        assertEquals(VpnProtocol.HYSTERIA2, ShareLinkCodec.detectProtocol("hy2://p@h:1"))
        assertEquals(VpnProtocol.TUIC, ShareLinkCodec.detectProtocol("tuic://u:p@h:1"))
        assertEquals(VpnProtocol.WIREGUARD, ShareLinkCodec.detectProtocol("wg://k@h:1"))
        assertEquals(VpnProtocol.PROXY, ShareLinkCodec.detectProtocol("socks://h:1"))
        assertEquals(VpnProtocol.PROXY, ShareLinkCodec.detectProtocol("http://h:1"))
        assertNull(ShareLinkCodec.detectProtocol("ftp://h"))
        assertNull(ShareLinkCodec.detectProtocol("just text"))
        assertFalse(ShareLinkCodec.detectProtocol("vless://x@h:1") == VpnProtocol.SSH)
    }

    private fun assertNull(value: Any?) {
        org.junit.Assert.assertNull(value)
    }
}
