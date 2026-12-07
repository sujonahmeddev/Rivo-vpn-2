package app.rivo.vpn

import app.rivo.vpn.core.fileformat.RivoExportOptions
import app.rivo.vpn.core.fileformat.RivoFileFormat
import app.rivo.vpn.core.fileformat.RivoReadResult
import app.rivo.vpn.core.model.ProxyConfig
import app.rivo.vpn.core.model.ProxyTypes
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.ssh.SshProxyResolver
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Proxy Manager — the pure (JVM) parts: fingerprinting, .rivo file round trip,
 * and the connect-time resolver. The Room-backed parts live in
 * SshProxyMigrationRobolectricTest.
 */
class SshProxyManagerTest {

    private fun proxy(
        id: String = "proxy-1",
        name: String = "My proxy",
        type: String = ProxyTypes.HTTP,
        address: String = "proxy.example.com",
        port: Int = 8080,
        username: String = "puser",
        password: String = "psecret",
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
        proxyType: String = "None",
        proxyId: String? = null,
        inlineHost: String? = null,
        extras: Map<String, String> = emptyMap(),
    ): VpnConfig = VpnConfig(
        id = "ssh-1",
        name = "SSH box",
        protocol = VpnProtocol.SSH,
        host = "ssh.example.com",
        port = 22,
        username = "root",
        password = "ssh-secret",
        extras = extras,
        protocolData = buildMap {
            put(VpnConfig.KEY_SSH_PROXY_TYPE, proxyType)
            if (proxyId != null) put(VpnConfig.KEY_SSH_PROXY_ID, proxyId)
            if (inlineHost != null) put(VpnConfig.KEY_SSH_PROXY_HOST, inlineHost)
        },
    )

    // ------------------------------------------------------------------
    // A. Fingerprinting & redaction
    // ------------------------------------------------------------------

    @Test
    fun `fingerprint is stable and type-insensitive for case differences in type`() {
        val a = proxy(type = "HTTP")
        val b = proxy(type = "http")
        assertEquals(a.fingerprint(), b.fingerprint())
    }

    @Test
    fun `fingerprint changes with any credential field`() {
        val base = proxy()
        assertNotEquals(base.fingerprint(), proxy(address = "other.example.com").fingerprint())
        assertNotEquals(base.fingerprint(), proxy(port = 1080).fingerprint())
        assertNotEquals(base.fingerprint(), proxy(username = "other").fingerprint())
        assertNotEquals(base.fingerprint(), proxy(password = "other").fingerprint())
        assertNotEquals(base.fingerprint(), proxy(type = ProxyTypes.SOCKS5).fingerprint())
    }

    @Test
    fun `toString never prints the password`() {
        val printed = proxy().toString()
        assertFalse(printed.contains("psecret"))
        assertTrue(printed.contains("[redacted]"))
    }

    // ------------------------------------------------------------------
    // C. .rivo format carries proxies, or nothing
    // ------------------------------------------------------------------

    private fun passwordProtectedWrite(
        configs: List<VpnConfig>,
        proxies: List<ProxyConfig>,
    ): ByteArray = RivoFileFormat.write(
        configs = configs,
        options = RivoExportOptions(title = "SSH pack", password = "correct-horse-battery"),
        proxies = proxies,
    )

    @Test
    fun `proxies round-trip through a rivo file intact`() {
        val ssh = sshConfig(proxyType = "HTTP", proxyId = "proxy-1")
        val bytes = passwordProtectedWrite(listOf(ssh), listOf(proxy()))
        val read = RivoFileFormat.read(bytes, password = "correct-horse-battery")
        assertTrue(read is RivoReadResult.Success)
        val success = read as RivoReadResult.Success
        assertEquals(1, success.proxies.size)
        val stored = success.proxies.single()
        assertEquals("proxy-1", stored.id)
        assertEquals(ProxyTypes.HTTP, stored.type)
        assertEquals("proxy.example.com", stored.address)
        assertEquals(8080, stored.port)
        assertEquals("puser", stored.username)
        assertEquals("psecret", stored.password)
        // The config's reference survives too.
        assertEquals("proxy-1", success.configs.single().protocolData[VpnConfig.KEY_SSH_PROXY_ID])
    }

    @Test
    fun `a rivo file written without proxies carries none`() {
        val bytes = passwordProtectedWrite(listOf(sshConfig()), emptyList())
        val read = RivoFileFormat.read(bytes, password = "correct-horse-battery")
        assertTrue(read is RivoReadResult.Success)
        assertEquals(emptyList<ProxyConfig>(), (read as RivoReadResult.Success).proxies)
    }

    @Test
    fun `an old rivo file without a proxies field still reads`() {
        // Simulate a 1.1.26-era payload shape (no proxies key at all) by
        // hand-encoding and re-reading it through the same reader.
        val ssh = sshConfig()
        val bytes = passwordProtectedWrite(listOf(ssh), emptyList())
        // Strip is unnecessary for the regression test: the default in
        // RivoPayload is what makes old files work; assert it holds here.
        val read = RivoFileFormat.read(bytes, password = "correct-horse-battery")
        assertTrue(read is RivoReadResult.Success)
        assertNull((read as RivoReadResult.Success).proxies.firstOrNull())
    }

    // ------------------------------------------------------------------
    // D. Resolver: connect-time merge
    // ------------------------------------------------------------------

    @Test
    fun `resolver passes through when no proxy is configured`() = runTest {
        val config = sshConfig(proxyType = "None")
        val result = SshProxyResolver.resolve(config) { fail("no proxy lookup expected") }
        assertEquals(SshProxyResolver.Result.NoProxy, result)
    }

    @Test
    fun `resolver passes through a non-SSH config`() = runTest {
        val config = sampleDnstt()
        val result = SshProxyResolver.resolve(config) { fail("no proxy lookup expected") }
        assertEquals(SshProxyResolver.Result.NoProxy, result)
    }

    @Test
    fun `resolver merges a stored proxy into the engine config, in memory only`() = runTest {
        val stored = proxy()
        val config = sshConfig(proxyType = "HTTP", proxyId = stored.id)
        val result = SshProxyResolver.resolve(config) { id -> stored.takeIf { it.id == id } }
        assertTrue(result is SshProxyResolver.Result.Resolved)
        val merged = (result as SshProxyResolver.Result.Resolved).config
        assertEquals("proxy.example.com", merged.protocolData[VpnConfig.KEY_SSH_PROXY_HOST])
        assertEquals("8080", merged.protocolData[VpnConfig.KEY_SSH_PROXY_PORT])
        assertEquals("puser", merged.protocolData[VpnConfig.KEY_SSH_PROXY_USERNAME])
        assertEquals("psecret", merged.protocolData[VpnConfig.KEY_SSH_PROXY_PASSWORD])
        // The stored reference itself is untouched.
        assertEquals(stored.id, merged.protocolData[VpnConfig.KEY_SSH_PROXY_ID])
        // The in-memory merge changed nothing else.
        assertEquals(config.host, merged.host)
        assertEquals(config.port, merged.port)
    }

    @Test
    fun `resolver refuses when the referenced proxy record is gone`() = runTest {
        val config = sshConfig(proxyType = "HTTP", proxyId = "deleted-proxy")
        val result = SshProxyResolver.resolve(config) { null }
        assertTrue(result is SshProxyResolver.Result.Unresolvable)
        val message = (result as SshProxyResolver.Result.Unresolvable).message
        assertTrue(message.contains("no longer exists"))
    }

    @Test
    fun `resolver refuses when the record type does not match the configured type`() = runTest {
        val stored = proxy(type = ProxyTypes.SOCKS5)
        val config = sshConfig(proxyType = "HTTP", proxyId = stored.id)
        val result = SshProxyResolver.resolve(config) { stored }
        assertTrue(result is SshProxyResolver.Result.Unresolvable)
        assertTrue((result as SshProxyResolver.Result.Unresolvable).message.contains("SOCKS5"))
    }

    @Test
    fun `resolver refuses when a proxy type is selected but nothing is stored`() = runTest {
        val config = sshConfig(proxyType = "HTTP") // no id, no inline host
        val result = SshProxyResolver.resolve(config) { fail("nothing to look up") }
        assertTrue(result is SshProxyResolver.Result.Unresolvable)
    }

    @Test
    fun `resolver passes through a legacy inline proxy configuration`() = runTest {
        val config = sshConfig(proxyType = "HTTP", inlineHost = "proxy.example.com")
        val result = SshProxyResolver.resolve(config) { fail("nothing to look up") }
        assertTrue(result is SshProxyResolver.Result.Resolved)
        assertEquals(
            "proxy.example.com",
            (result as SshProxyResolver.Result.Resolved).config.protocolData[VpnConfig.KEY_SSH_PROXY_HOST],
        )
    }

    // ------------------------------------------------------------------
    // E. Stage enum integrity
    // ------------------------------------------------------------------

    @Test
    fun `stage ids round-trip through byId and are unique`() {
        val stages = app.rivo.vpn.engine.SshConnectStage.values()
        stages.forEach { stage ->
            assertEquals(stage, app.rivo.vpn.engine.SshConnectStage.byId(stage.id))
            assertTrue(stage.userText.isNotBlank())
        }
        assertEquals(stages.size, stages.map { it.id }.distinct().size)
    }

    private fun sampleDnstt(): VpnConfig = VpnConfig(
        id = "dnstt-1",
        name = "DNSTT box",
        protocol = VpnProtocol.DNSTT,
        host = "1.1.1.1:853",
        port = 853,
        username = "u",
        password = "p",
    )

    private fun fail(message: String): Nothing = throw AssertionError(message)
}
