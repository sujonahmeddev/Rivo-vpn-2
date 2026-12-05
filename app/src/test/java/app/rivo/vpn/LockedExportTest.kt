package app.rivo.vpn

import app.rivo.vpn.core.fileformat.RivoExportOptions
import app.rivo.vpn.core.fileformat.RivoFileFormat
import app.rivo.vpn.core.fileformat.RivoReadResult
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A locked file must be *usable but not readable*.
 *
 * The recipient can import it and connect, but must never see the protocol,
 * address, username or password, and must never be able to re-export those
 * values in a viewable form.
 */
class LockedExportTest {

    private fun config(name: String = "Office", locked: Boolean = false) = VpnConfig(
        id = "cfg-1",
        name = name,
        protocol = VpnProtocol.VLESS,
        host = "secret.example.com",
        port = 443,
        username = "user",
        password = "super-secret",
        locked = locked,
        extras = mapOf(VpnConfig.EXTRA_PRIVATE_KEY to "PRIVATE"),
        protocolData = mapOf(VpnConfig.KEY_UUID to "11111111-2222-3333-4444-555555555555"),
    )

    private fun options(locked: Boolean) = RivoExportOptions(
        title = "Shared",
        password = null,
        locked = locked,
    )

    private fun read(bytes: ByteArray) = RivoFileFormat.read(bytes)

    @Test
    fun `locking an export marks every config locked`() {
        val file = RivoFileFormat.write(listOf(config()), options(locked = true))
        val result = read(file)
        assertTrue("Expected a readable file, got $result", result is RivoReadResult.Success)
        val cfg = (result as RivoReadResult.Success).configs.single()
        assertTrue("Every config in a locked file must be locked", cfg.locked)
    }

    @Test
    fun `a locked config can never be re-exported at all`() {
        // This used to write the file with `locked = false` in the payload, which
        // leaked protocol and credentials; it was then narrowed to "keeps the
        // lock". Both are weaker than the rule the user set: a file its sender
        // locked is imported to be used, never passed on. The writer refuses it.
        val refused = runCatching {
            RivoFileFormat.write(listOf(config(locked = true)), options(locked = false))
        }
        assertTrue("A locked config must not be writable", refused.isFailure)
    }

    @Test
    fun `an unlocked export stays readable`() {
        val file = RivoFileFormat.write(listOf(config()), options(locked = false))
        val cfg = (read(file) as RivoReadResult.Success).configs.single()
        assertEquals(false, cfg.locked)
        assertEquals("secret.example.com", cfg.host)
    }

    @Test
    fun `a locked config hides its endpoint and protocol label`() {
        val file = RivoFileFormat.write(listOf(config()), options(locked = true))
        val cfg = (read(file) as RivoReadResult.Success).configs.single()

        // The summary the list and sheet show never contains host:port or username,
        // and it no longer says "Locked configuration" either: that phrase told
        // anyone holding the phone that this is a locked file.
        assertEquals("", cfg.safeSummary)
        assertTrue(!cfg.safeSummary.contains("secret.example.com"))
        assertNotNull(cfg.protocol) // needed to run, must not be shown by the UI
    }

    @Test
    fun `a locked file carries no readable metadata in its header`() {
        // Title, collection name, config count and expiry used to sit in the header
        // as plain JSON: any other app, or `strings`, could read them without the key.
        val file = RivoFileFormat.write(
            listOf(config()),
            RivoExportOptions(
                title = "Office Secret Tunnel",
                collectionName = "Work Collection",
                expiresAt = System.currentTimeMillis() + 86_400_000L,
                locked = true,
            ),
        )
        val asText = String(file, Charsets.ISO_8859_1)
        assertTrue(
            "The title must not be readable in the file",
            !asText.contains("Office Secret Tunnel"),
        )
        assertTrue(
            "The collection name must not be readable in the file",
            !asText.contains("Work Collection"),
        )
        // The title the sender typed still reaches the recipient — it travels in
        // the encrypted payload, not the plaintext header — but the header text
        // above is what a file manager or `strings` would see.
        val result = read(file)
        assertEquals("Office Secret Tunnel", (result as RivoReadResult.Success).title)
    }

    @Test
    fun `an unlocked file still keeps its title`() {
        val file = RivoFileFormat.write(
            listOf(config()),
            RivoExportOptions(title = "Team Pack", locked = false),
        )
        val cfg = (read(file) as RivoReadResult.Success)
        assertEquals("Team Pack", cfg.title)
    }

    @Test
    fun `the source message and link are not carried into the file`() {
        val file = RivoFileFormat.write(
            listOf(config().copy(sourceMessage = "from @someone", sourceLink = "https://x")),
            options(locked = true),
        )
        val cfg = (read(file) as RivoReadResult.Success).configs.single()
        assertEquals(null, cfg.sourceMessage)
        assertEquals(null, cfg.sourceLink)
    }
}
