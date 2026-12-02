package app.rivo.vpn

import app.rivo.vpn.core.fileformat.RivoExportOptions
import app.rivo.vpn.core.fileformat.RivoFileFormat
import app.rivo.vpn.core.fileformat.RivoReadResult
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The redesign of the export message / channel link / expiry.
 *
 * A sender puts a notice and a premium channel link in a `.rivo` file so the
 * recipient can act on it. Before this, three separate bugs made that pointless:
 *
 *  1. a locked file's expiry was dropped from its metadata, so an expiry the
 *     sender chose never took effect;
 *  2. the file's expiry was never copied onto the imported config, so nothing in
 *     the app knew about it;
 *  3. a recipient could re-export a locked file with no expiry at all and undo
 *     it.
 */
class ExportMessageAndExpiryTest {

    private fun config(
        id: String = "cfg-1",
        locked: Boolean = false,
        expiresAt: Long? = null,
        message: String? = null,
        link: String? = null,
    ) = VpnConfig(
        id = id,
        name = "Office",
        protocol = VpnProtocol.VLESS,
        host = "edge.example.com",
        port = 443,
        username = "user",
        password = "super-secret",
        locked = locked,
        expiresAt = expiresAt,
        sourceMessage = message,
        sourceLink = link,
        protocolData = mapOf(VpnConfig.KEY_UUID to "11111111-2222-3333-4444-555555555555"),
    )

    private fun read(bytes: ByteArray) = RivoFileFormat.read(bytes) as RivoReadResult.Success

    // ------------------------------------------------------------------ expiry

    @Test
    fun `a locked file keeps the expiry the sender chose`() {
        val expiry = System.currentTimeMillis() + 7 * 86_400_000L
        val file = RivoFileFormat.write(
            listOf(config(locked = true)),
            RivoExportOptions(title = "Pack", locked = true, expiresAt = expiry),
        )
        assertEquals(expiry, read(file).expiresAt)
        // ...and the plaintext header still carries nothing else about the file.
        val asText = String(file, Charsets.ISO_8859_1)
        assertTrue(!asText.contains("Office"))
        assertTrue(!asText.contains("edge.example.com"))
    }

    @Test
    fun `an expired locked file cannot be imported`() {
        val expiry = System.currentTimeMillis() - 1_000L
        val file = RivoFileFormat.write(
            listOf(config(locked = true)),
            RivoExportOptions(title = "Pack", locked = true, expiresAt = expiry),
        )
        assertEquals(RivoReadResult.FileExpired, RivoFileFormat.read(file))
    }

    @Test
    fun `the file expiry becomes the imported config's expiry`() {
        val expiry = System.currentTimeMillis() + 30 * 86_400_000L
        val file = RivoFileFormat.write(
            listOf(config()),
            RivoExportOptions(title = "Pack", expiresAt = expiry),
        )
        val imported = read(file).configs.single()
        assertEquals(expiry, imported.expiresAt)
    }

    @Test
    fun `a recipient cannot remove an expiry a locked config already carries`() {
        val expiry = System.currentTimeMillis() + 7 * 86_400_000L
        val locked = config(locked = true, expiresAt = expiry)
        // The recipient re-exports with "Never".
        val reExported = RivoFileFormat.write(
            listOf(locked),
            RivoExportOptions(title = "Re-share", locked = true, expiresAt = null),
        )
        assertEquals(expiry, read(reExported).expiresAt)
    }

    @Test
    fun `a recipient cannot shorten an expiry a locked config already carries`() {
        val expiry = System.currentTimeMillis() + 30 * 86_400_000L
        val locked = config(locked = true, expiresAt = expiry)
        val shorter = System.currentTimeMillis() + 1 * 86_400_000L
        val reExported = RivoFileFormat.write(
            listOf(locked),
            RivoExportOptions(title = "Re-share", locked = true, expiresAt = shorter),
        )
        assertEquals(expiry, read(reExported).expiresAt)
    }

    @Test
    fun `an unlocked export keeps the user's own choice`() {
        val shorter = System.currentTimeMillis() + 86_400_000L
        val file = RivoFileFormat.write(
            listOf(config()),
            RivoExportOptions(title = "Pack", locked = false, expiresAt = shorter),
        )
        assertEquals(shorter, read(file).expiresAt)

        val noExpiry = RivoFileFormat.write(
            listOf(config()),
            RivoExportOptions(title = "Pack", locked = false, expiresAt = null),
        )
        assertNull(read(noExpiry).expiresAt)
    }

    // ------------------------------------------------------- message and link

    @Test
    fun `a locked file carries the sender's encrypted notice and link`() {
        val file = RivoFileFormat.write(
            listOf(config()),
            RivoExportOptions(
                title = "Pack",
                locked = true,
                message = "Join for faster servers",
                link = "https://t.me/RivoDev",
            ),
        )
        val result = read(file)
        assertEquals("Join for faster servers", result.message)
        assertEquals("https://t.me/RivoDev", result.link)
        // Both are encrypted: a file manager or `strings` must not see them.
        val asText = String(file, Charsets.ISO_8859_1)
        assertTrue(!asText.contains("Join for faster servers"))
        assertTrue(!asText.contains("t.me/RivoDev"))
    }

    @Test
    fun `every imported config carries the sender's notice`() {
        val file = RivoFileFormat.write(
            listOf(config(id = "a"), config(id = "b", locked = true)),
            RivoExportOptions(
                title = "Pack",
                locked = true,
                message = "Channel notice",
                link = "https://t.me/RivoDev",
            ),
        )
        val result = read(file)
        assertEquals(2, result.configs.size)
        result.configs.forEach { cfg ->
            assertEquals("Channel notice", cfg.sourceMessage)
            assertEquals("https://t.me/RivoDev", cfg.sourceLink)
        }
    }

    @Test
    fun `the sender's file name reaches the recipient while staying out of the header`() {
        val file = RivoFileFormat.write(
            listOf(config(locked = true)),
            RivoExportOptions(title = "December pack", locked = true),
        )
        assertEquals("December pack", read(file).title)
        assertTrue(!String(file, Charsets.ISO_8859_1).contains("December pack"))
    }

    @Test
    fun `a locked config never shows its protocol in a badge`() {
        val locked = config(locked = true)
        assertEquals(VpnConfig.LOCKED_BADGE, locked.badgeLabel)
        assertEquals("VLESS", config().badgeLabel)
        // The protocol itself is still there — the engine needs it to connect.
        assertNotNull(locked.protocol)
    }
}
