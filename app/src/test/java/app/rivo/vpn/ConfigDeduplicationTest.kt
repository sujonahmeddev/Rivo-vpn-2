package app.rivo.vpn

import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.data.repository.ConfigRepository
import org.junit.Assert.assertEquals
import org.junit.Test

class ConfigDeduplicationTest {

    private fun cfg(
        id: String,
        name: String = "Node",
        host: String = "8.8.8.8",
        user: String = "alice",
        pass: String = "pw1",
        ns: String = "t.example.com",
    ) = VpnConfig(
        id = id,
        name = name,
        protocol = VpnProtocol.DNSTT,
        host = host,
        port = 53,
        username = user,
        password = pass,
        extras = mapOf(
            VpnConfig.EXTRA_NAMESERVER to ns,
            VpnConfig.EXTRA_PUBLIC_KEY to "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
        ),
    )

    @Test
    fun `deduplicateForImport skips existing and intra-file duplicates ignoring name`() {
        val existing = listOf(cfg(id = "e1", name = "Existing One"))
        val incoming = listOf(
            cfg(id = "i1", name = "Renamed Duplicate"), // matches e1
            cfg(id = "i2", name = "Unique User", user = "bob"),
            cfg(id = "i3", name = "Duplicate Of Bob", user = "bob"), // matches i2
            cfg(id = "i4", name = "Different NS", ns = "t2.example.com"),
        )

        val outcome = ConfigRepository.deduplicateForImport(existing, incoming)
        assertEquals(2, outcome.imported.size)
        assertEquals(2, outcome.skippedDuplicates)
        assertEquals(listOf("i2", "i4"), outcome.imported.map { it.id })
    }
}
