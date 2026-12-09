package app.rivo.vpn

import app.rivo.vpn.core.fileformat.RivoExportOptions
import app.rivo.vpn.core.fileformat.RivoFileFormat
import app.rivo.vpn.core.fileformat.RivoReadResult
import app.rivo.vpn.core.model.MessagePreset
import app.rivo.vpn.core.model.MessagePresetCodec
import app.rivo.vpn.core.model.AppSettings
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The message library and the sender's button label.
 *
 * What this protects, and why each piece exists:
 *
 *  * a message is worth little if the recipient has to copy a URL out of it. The
 *    button carries the sender's word ("chanel"), never the address;
 *  * the label has to survive the round trip through the encrypted payload,
 *    otherwise the recipient's screen shows a URL again;
 *  * a link that is not http(s) must never reach `ACTION_VIEW` — a `file://` in
 *    an imported file would be a way to make the phone open local content;
 *  * turning the setting off hides the section for *new* exports only; it can
 *    never edit what is already inside a file someone received.
 */
class MessageLibraryAndLabelTest {

    private fun config(locked: Boolean = false, message: String? = null) = VpnConfig(
        id = "cfg-1",
        name = "Office",
        protocol = VpnProtocol.VLESS,
        host = "edge.example.com",
        port = 443,
        username = "user",
        password = "super-secret",
        locked = locked,
        sourceMessage = message,
        protocolData = mapOf(VpnConfig.KEY_UUID to "11111111-2222-3333-4444-555555555555"),
    )

    private fun read(bytes: ByteArray) = RivoFileFormat.read(bytes) as RivoReadResult.Success

    // ------------------------------------------------------------- button label

    @Test
    fun `a link with no label still gets a readable button`() {
        val preset = MessagePreset(id = "p", message = "hi", link = "https://t.me/RivoDev")
        assertEquals("Join channel", preset.buttonLabel())
        assertFalse(preset.buttonLabel().contains("http"))
    }

    @Test
    fun `the sender's own label wins over the derived one`() {
        val preset = MessagePreset(
            id = "p",
            message = "Premium here",
            link = "https://t.me/RivoDev",
            label = "chanel",
        )
        assertEquals("chanel", preset.buttonLabel())
    }

    @Test
    fun `a bare handle is turned into a telegram link`() {
        assertEquals("https://t.me/RivoDev", MessagePreset.normalizeLink("@RivoDev"))
        assertEquals("https://t.me/RivoDev", MessagePreset.normalizeLink("t.me/RivoDev"))
        assertEquals("https://example.com/a", MessagePreset.normalizeLink("https://example.com/a"))
    }

    @Test
    fun `only http and https links are openable`() {
        assertTrue(MessagePreset.isSafeLink("https://t.me/RivoDev"))
        assertTrue(MessagePreset.isSafeLink("http://example.com"))
        assertTrue(MessagePreset.isSafeLink("t.me/RivoDev"))
        assertFalse(MessagePreset.isSafeLink("file:///etc/hosts"))
        assertFalse(MessagePreset.isSafeLink("content://app.rivo.vpn/x"))
        assertFalse(MessagePreset.isSafeLink("javascript:alert(1)"))
        assertFalse(MessagePreset.isSafeLink(""))
    }

    // ------------------------------------------------------------ file payload

    @Test
    fun `the label travels inside the file and comes back`() {
        val file = RivoFileFormat.write(
            listOf(config()),
            RivoExportOptions(
                title = "Pack",
                message = "Premium access",
                link = "https://t.me/RivoDev",
                linkLabel = "chanel",
            ),
        )
        val result = read(file)
        assertEquals("chanel", result.linkLabel)
        assertEquals("Premium access", result.message)
        // It reaches the imported config, which is what Home and the card read.
        assertEquals("chanel", result.configs.single().sourceLinkLabel)
    }

    @Test
    fun `a label without a link is never written`() {
        val file = RivoFileFormat.write(
            listOf(config()),
            RivoExportOptions(title = "Pack", message = "no link here", linkLabel = "chanel"),
        )
        // Nothing to tap, so nothing to label: a lone button would go nowhere.
        val result = read(file)
        assertNull(result.linkLabel)
    }

    @Test
    fun `an old file without a label still reads`() {
        val file = RivoFileFormat.write(
            listOf(config()),
            RivoExportOptions(title = "Pack", message = "hi", link = "https://t.me/RivoDev"),
        )
        val result = read(file)
        assertEquals("hi", result.message)
        assertNull(result.linkLabel)
    }

    @Test
    fun `the file-level message beats a stale notice on the config`() {
        // A config that already carries a notice from an earlier import must not
        // leak it into a fresh file: the payload clears per-config notices and
        // the file-level message is what every recipient reads.
        val file = RivoFileFormat.write(
            listOf(config(message = "old notice")),
            RivoExportOptions(title = "Pack", message = "new"),
        )
        val result = read(file)
        assertEquals("new", result.message)
        assertEquals("new", result.configs.single().sourceMessage)
    }

    @Test
    fun `a locked file still carries the message and the label`() {
        // Locking hides the credentials, not the sender's own words: the notice
        // is the whole reason the file is being forwarded.
        val file = RivoFileFormat.write(
            listOf(config()),
            RivoExportOptions(
                title = "Pack",
                locked = true,
                message = "Premium access",
                link = "https://t.me/RivoDev",
                linkLabel = "chanel",
            ),
        )
        val result = read(file)
        assertEquals("Premium access", result.message)
        assertEquals("chanel", result.linkLabel)
    }

    // ------------------------------------------------------------- codec rules

    @Test
    fun `presets survive a save and load`() {
        val presets = listOf(
            MessagePreset(id = "a", message = "Hello", link = "https://t.me/a", label = "chanel"),
            MessagePreset(id = "b", message = "Second"),
        )
        assertEquals(presets, MessagePresetCodec.decode(MessagePresetCodec.encode(presets)))
    }

    @Test
    fun `a user typed separator cannot corrupt the stored list`() {
        val presets = listOf(
            MessagePreset(
                id = "a",
                message = "line one\u001Eline two\u001Fthree",
                link = "https://t.me/a",
            ),
        )
        val decoded = MessagePresetCodec.decode(MessagePresetCodec.encode(presets))
        assertEquals(1, decoded.size)
        assertEquals("a", decoded.single().id)
        // The separators are stripped, not interpreted.
        assertEquals("line one line two three", decoded.single().message)
    }

    @Test
    fun `a corrupted record is skipped instead of taking the screen down`() {
        assertEquals(emptyList<MessagePreset>(), MessagePresetCodec.decode("garbage"))
        assertEquals(emptyList<MessagePreset>(), MessagePresetCodec.decode(null))
        assertEquals(emptyList<MessagePreset>(), MessagePresetCodec.decode(""))
    }

    @Test
    fun `an empty preset is not worth storing`() {
        assertEquals("", MessagePresetCodec.encode(listOf(MessagePreset(id = "a", message = "   "))))
    }

    @Test
    fun `the library is capped so it cannot grow without limit`() {
        val many = (1..200).map { MessagePreset(id = "p$it", message = "m$it") }
        val decoded = MessagePresetCodec.decode(MessagePresetCodec.encode(many))
        assertEquals(MessagePresetCodec.MAX_PRESETS, decoded.size)
    }

    @Test
    fun `Export Message defaults to OFF`() {
        // The spec's contract: an export carries a notice only when the sender
        // asked for one, and a fresh install must start with the message
        // section hidden from the Export screen.
        assertEquals(false, AppSettings().exportMessageEnabled)
    }
}
