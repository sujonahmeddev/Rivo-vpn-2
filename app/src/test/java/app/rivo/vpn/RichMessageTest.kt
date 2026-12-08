package app.rivo.vpn

import app.rivo.vpn.core.model.MessageDocument
import app.rivo.vpn.core.model.MessageSpan
import app.rivo.vpn.core.model.MessageStyle
import app.rivo.vpn.core.model.MessageUrl
import app.rivo.vpn.core.model.RichMessageCodec
import app.rivo.vpn.core.model.RichMessageOps
import app.rivo.vpn.core.model.SavedMessage
import app.rivo.vpn.data.prefs.SavedMessageMigration
import app.rivo.vpn.data.prefs.SavedMessageStorage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rich-message engine: span arithmetic, document migration and the URL
 * allowlist. These are the pieces where an off-by-one silently eats someone's
 * formatting, so they get tested as pure functions — no UI involved.
 */
class RichMessageTest {

    private fun doc(text: String, spans: List<MessageSpan> = emptyList()) =
        MessageDocument(text = text, spans = spans)

    // ---------------------------------------------------------- inline spans

    @Test
    fun `bold toggle wraps the selection and toggles off again`() {
        var d = doc("hello beautiful world")
        d = RichMessageOps.toggleInline(d, 6, 15, MessageStyle.BOLD)
        assertEquals(listOf(MessageSpan(6, 15, "bold")), d.spans)
        d = RichMessageOps.toggleInline(d, 6, 15, MessageStyle.BOLD)
        assertEquals(emptyList<MessageSpan>(), d.spans)
    }

    @Test
    fun `partial re-toggle splits the surrounding bold span`() {
        var d = doc("hello beautiful world")
        d = RichMessageOps.toggleInline(d, 0, 12, MessageStyle.BOLD) // "hello beautif"
        d = RichMessageOps.toggleInline(d, 6, 9, MessageStyle.BOLD)   // un-bold "bea"
        assertEquals(
            listOf(MessageSpan(0, 6, "bold"), MessageSpan(9, 12, "bold")),
            d.spans,
        )
    }

    @Test
    fun `valued styles replace instead of stacking`() {
        var d = doc("hello world")
        d = RichMessageOps.toggleInline(d, 0, 5, MessageStyle.COLOR, "FFC62828")
        d = RichMessageOps.toggleInline(d, 0, 5, MessageStyle.COLOR, "FF1565C0")
        assertEquals(listOf(MessageSpan(0, 5, "color", "FF1565C0")), d.spans)
        // Same value fully covering toggles off.
        d = RichMessageOps.toggleInline(d, 0, 5, MessageStyle.COLOR, "FF1565C0")
        assertEquals(emptyList<MessageSpan>(), d.spans)
    }

    @Test
    fun `styles combine freely across types`() {
        var d = doc("hello world")
        d = RichMessageOps.toggleInline(d, 0, 11, MessageStyle.BOLD)
        d = RichMessageOps.toggleInline(d, 6, 11, MessageStyle.ITALIC)
        d = RichMessageOps.toggleInline(d, 6, 11, MessageStyle.HIGHLIGHT, "FFFFF176")
        assertEquals(3, d.spans.size)
        assertTrue(RichMessageOps.isActiveAcross(d, 6, 11, MessageStyle.BOLD))
        assertTrue(RichMessageOps.isActiveAcross(d, 6, 11, MessageStyle.ITALIC))
        assertEquals("FFFFF176", RichMessageOps.uniformValueAcross(d, 6, 11, MessageStyle.HIGHLIGHT))
    }

    // ------------------------------------------------------ editing rebases

    @Test
    fun `typing inside a bold run extends it, typing at its end does not`() {
        var d = doc("hello world")
        d = RichMessageOps.toggleInline(d, 0, 5, MessageStyle.BOLD) // bold "hello"
        // Insert inside the span.
        var rebased = RichMessageOps.transformOnEdit("hello world", "hellXo world", d.spans)
        assertEquals(listOf(MessageSpan(0, 6, "bold")), rebased)
        // Insert exactly at the end of the span (after "hello").
        rebased = RichMessageOps.transformOnEdit("hello world", "helloX world", d.spans)
        // X sits right after the span's end; span itself does not grow.
        assertEquals(listOf(MessageSpan(0, 5, "bold")), rebased)
    }

    @Test
    fun `typing at the very start of a span keeps the start fixed`() {
        var d = doc("hello world")
        d = RichMessageOps.toggleInline(d, 6, 11, MessageStyle.BOLD) // bold "world"
        val rebased = RichMessageOps.transformOnEdit("hello world", "hello Xworld", d.spans)
        // An insertion exactly at a span's start is typed *into* the run, so the
        // span keeps its start and stretches by the inserted length.
        assertEquals(listOf(MessageSpan(6, 12, "bold")), rebased)
    }

    @Test
    fun `deleting across a span boundary drags the edge`() {
        var d = doc("hello cruel world")
        d = RichMessageOps.toggleInline(d, 6, 13, MessageStyle.ITALIC) // "cruel w"
        val rebased = RichMessageOps.transformOnEdit("hello cruel world", "hello world", d.spans)
        // "cruel " (6 chars) deleted: span first edge snapped to 6, end moved down.
        assertEquals(listOf(MessageSpan(6, 7, "italic")), rebased)
    }

    @Test
    fun `clear formatting keeps the text byte for byte`() {
        var d = doc("a • list\nand **bold**")
        d = RichMessageOps.toggleInline(d, 0, 4, MessageStyle.BOLD)
        d = RichMessageOps.setAlignment(d, 0, 4, "center")
        val cleared = RichMessageOps.clearFormatting(d)
        assertEquals(d.text, cleared.text)
        assertEquals(emptyList<MessageSpan>(), cleared.spans)
    }

    // ---------------------------------------------------- paragraph styles

    @Test
    fun `alignment covers the touched lines and toggles back to left`() {
        var d = doc("one\ntwo\nthree")
        d = RichMessageOps.setAlignment(d, 0, 7, "center") // first two lines
        assertEquals(
            listOf(MessageSpan(0, 3, "align", "center"), MessageSpan(4, 7, "align", "center")),
            d.spans,
        )
        // Re-selecting center reverts those paragraphs to the default.
        d = RichMessageOps.setAlignment(d, 0, 7, "center")
        assertEquals(emptyList<MessageSpan>(), d.spans)
    }

    @Test
    fun `right and justify are exclusive per paragraph`() {
        var d = doc("one\ntwo")
        d = RichMessageOps.setAlignment(d, 0, 3, "right")
        d = RichMessageOps.setAlignment(d, 0, 3, "justify")
        assertEquals(listOf(MessageSpan(0, 3, "align", "justify")), d.spans)
    }

    @Test
    fun `left is the default and stores no span`() {
        var d = doc("one\ntwo")
        d = RichMessageOps.setAlignment(d, 0, 3, "center")
        d = RichMessageOps.setAlignment(d, 0, 3, "left")
        assertEquals(emptyList<MessageSpan>(), d.spans)
    }

    @Test
    fun `bullet list adds and removes real markers`() {
        var d = doc("milk\neggs\nbread")
        d = RichMessageOps.toggleList(d, 0, 15, "bullet")
        assertEquals("• milk\n• eggs\n• bread", d.text)
        // The structured spans agree with the visible markers.
        assertEquals(3, d.spans.count { it.type == MessageStyle.LIST && it.value == "bullet" })
        d = RichMessageOps.toggleList(d, 0, d.text.length, "bullet")
        assertEquals("milk\neggs\nbread", d.text)
        assertEquals(0, d.spans.count { it.type == MessageStyle.LIST })
    }

    @Test
    fun `numbered list renumbers sequentially and switches from bullets`() {
        var d = doc("milk\neggs\nbread")
        d = RichMessageOps.toggleList(d, 0, 15, "bullet")
        d = RichMessageOps.toggleList(d, 0, d.text.length, "number")
        assertEquals("1. milk\n2. eggs\n3. bread", d.text)
        assertEquals(3, d.spans.count { it.type == MessageStyle.LIST && it.value == "number" })
    }

    // -------------------------------------------------------- find/replace

    @Test
    fun `find is case-insensitive and replaceAll keeps formatting`() {
        var d = doc("Buy milk, then MILK again")
        d = RichMessageOps.toggleInline(d, 0, 8, MessageStyle.BOLD) // "Buy milk"
        val (replaced, count) = RichMessageOps.replaceAll(d, "milk", "Oat")
        assertEquals(2, count)
        assertEquals("Buy Oat, then Oat again", replaced.text)
        // The first "milk" was inside the bold run; the bold span survived the
        // replacement and still covers the new word.
        assertTrue(RichMessageOps.isActiveAcross(replaced, 4, 7, MessageStyle.BOLD))
    }

    // ------------------------------------------------------------- codec

    @Test
    fun `a saved message survives a full encode and decode`() {
        var d = doc("Hello world")
        d = RichMessageOps.toggleInline(d, 0, 5, MessageStyle.BOLD)
        d = RichMessageOps.setAlignment(d, 0, d.text.length, "center")
        val message = SavedMessage(
            id = "m-1",
            title = "Greeting",
            createdAt = 1_700_000_000_000L,
            modifiedAt = 1_700_000_100_000L,
            document = d,
        )
        val decoded = RichMessageCodec.decodeLibrary(RichMessageCodec.encodeLibrary(listOf(message)))
        assertEquals(1, decoded.size)
        assertEquals(message.title, decoded.single().title)
        assertEquals(message.createdAt, decoded.single().createdAt)
        assertEquals(message.modifiedAt, decoded.single().modifiedAt)
        assertEquals(d, decoded.single().document)
    }

    @Test
    fun `a corrupted library element is skipped, the rest survives`() {
        val good = SavedMessage(
            id = "good",
            title = "Keep me",
            createdAt = 1L,
            modifiedAt = 2L,
            document = doc("still here"),
        )
        val raw = """[{"version":1,"id":"good","title":"Keep me","createdAt":1,"modifiedAt":2,"document":{"version":1,"text":"still here","spans":[]}}, THIS IS NOT JSON}]"""
        val decoded = SavedMessageStorage.decode(raw)
        assertEquals(1, decoded.size)
        assertEquals(good, decoded.single())
    }

    @Test
    fun `a document from a future format version is rejected whole`() {
        val raw = """{"version":999,"text":"from the future","spans":[]}"""
        assertNull(RichMessageCodec.decodeDocument(raw))
    }

    @Test
    fun `out of range spans are clamped or dropped, never crash`() {
        val raw = """{"version":1,"text":"abc","spans":[{"start":0,"end":99,"type":"bold","value":""},{"start":-5,"end":1,"type":"italic","value":""},{"start":2,"end":2,"type":"strike","value":""}]}"""
        val decoded = RichMessageCodec.decodeDocument(raw)
        assertNotNull(decoded)
        // The oversized span is dropped by the range filter (end > len), the
        // negative span likewise, the empty span dropped — nothing remains.
        assertEquals(emptyList<MessageSpan>(), decoded!!.spans)
        assertEquals("abc", decoded.text)
    }

    // ---------------------------------------------------------------- URLs

    @Test
    fun `only http and https survive the allowlist`() {
        assertTrue(MessageUrl.isSafeUrl("https://t.me/rivo"))
        assertTrue(MessageUrl.isSafeUrl("http://example.com/path?q=1"))
        assertFalse(MessageUrl.isSafeUrl("javascript:alert(1)"))
        assertFalse(MessageUrl.isSafeUrl("JavaScript:alert(1)"))
        assertFalse(MessageUrl.isSafeUrl("file:///etc/passwd"))
        assertFalse(MessageUrl.isSafeUrl("content://app.rivo.vpn/x"))
        assertFalse(MessageUrl.isSafeUrl("intent://scan/#Intent"))
        assertFalse(MessageUrl.isSafeUrl("data:text/html,<b>x</b>"))
        assertFalse(MessageUrl.isSafeUrl("https://user:pass@evil.com/"))
        assertFalse(MessageUrl.isSafeUrl("https://"))
        assertFalse(MessageUrl.isSafeUrl("https:// spaces.com/"))
        assertFalse(MessageUrl.isSafeUrl(""))
        assertEquals("https://t.me/rivo", MessageUrl.normalizeForInsert("t.me/rivo"))
    }

    // ------------------------------------------------------------ file io

    @Test
    fun `the rich document travels inside the rivo payload`() {
        val config = app.rivo.vpn.core.fileformat.RivoExportOptions(
            title = "Pack",
            message = "Premium access",
            messageRich = RichMessageCodec.encodeDocument(
                doc("Premium access", listOf(MessageSpan(0, 7, "bold"))),
            ),
        )
        val file = app.rivo.vpn.core.fileformat.RivoFileFormat.write(
            listOf(
                app.rivo.vpn.core.model.VpnConfig(
                    id = "cfg-1",
                    name = "Office",
                    protocol = app.rivo.vpn.core.model.VpnProtocol.VLESS,
                    host = "edge.example.com",
                    port = 443,
                    password = "secret",
                    protocolData = mapOf(
                        app.rivo.vpn.core.model.VpnConfig.KEY_UUID to
                            "11111111-2222-3333-4444-555555555555",
                    ),
                ),
            ),
            config,
        )
        val result = app.rivo.vpn.core.fileformat.RivoFileFormat.read(file) as app.rivo.vpn.core.fileformat.RivoReadResult.Success
        assertEquals("Premium access", result.message)
        assertNotNull("the structured document must arrive", result.messageRich)
        val rich = RichMessageCodec.decodeDocument(result.messageRich)
        assertEquals("Premium access", rich?.text)
        assertEquals(listOf(MessageSpan(0, 7, "bold")), rich?.spans)
        assertEquals("Premium access", result.configs.single().sourceMessage)
        assertNotNull(result.configs.single().sourceMessageRich)
    }

    @Test
    fun `a bogus rich blob is dropped, the plain message survives`() {
        val file = app.rivo.vpn.core.fileformat.RivoFileFormat.write(
            listOf(
                app.rivo.vpn.core.model.VpnConfig(
                    id = "cfg-1",
                    name = "Office",
                    protocol = app.rivo.vpn.core.model.VpnProtocol.VLESS,
                    host = "edge.example.com",
                    port = 443,
                    password = "secret",
                    protocolData = mapOf(
                        app.rivo.vpn.core.model.VpnConfig.KEY_UUID to
                            "11111111-2222-3333-4444-555555555555",
                    ),
                ),
            ),
            app.rivo.vpn.core.fileformat.RivoExportOptions(
                title = "Pack",
                message = "plain note",
                messageRich = "{not json at all",
            ),
        )
        val result = app.rivo.vpn.core.fileformat.RivoFileFormat.read(file) as app.rivo.vpn.core.fileformat.RivoReadResult.Success
        assertEquals("plain note", result.message)
        assertNull(result.messageRich)
    }

    @Test
    fun `a file written before the rich field existed reads with null rich`() {
        val file = app.rivo.vpn.core.fileformat.RivoFileFormat.write(
            listOf(
                app.rivo.vpn.core.model.VpnConfig(
                    id = "cfg-1",
                    name = "Office",
                    protocol = app.rivo.vpn.core.model.VpnProtocol.VLESS,
                    host = "edge.example.com",
                    port = 443,
                    password = "secret",
                    protocolData = mapOf(
                        app.rivo.vpn.core.model.VpnConfig.KEY_UUID to
                            "11111111-2222-3333-4444-555555555555",
                    ),
                ),
            ),
            app.rivo.vpn.core.fileformat.RivoExportOptions(title = "Pack", message = "hi"),
        )
        val result = app.rivo.vpn.core.fileformat.RivoFileFormat.read(file) as app.rivo.vpn.core.fileformat.RivoReadResult.Success
        assertEquals("hi", result.message)
        assertNull(result.messageRich)
        assertNull(result.configs.single().sourceMessageRich)
    }

    // ------------------------------------------------------------ migration

    @Test
    fun `legacy presets import with the link intact`() {
        val document = SavedMessageMigration.documentFor(
            "Premium access\nhttps://t.me/RivoDev",
            "https://t.me/RivoDev",
        )
        assertEquals("Premium access\nhttps://t.me/RivoDev", document.text)
        assertEquals(1, document.spans.size)
        val span = document.spans.single()
        assertEquals(MessageStyle.LINK, span.type)
        assertEquals("https://t.me/RivoDev", span.value)
        assertEquals("https://t.me/RivoDev", document.text.substring(span.start, span.end))
    }

    // ---------------------------------------------- line selection indices

    @Test
    fun `collapsed caret sits on the line whose range contains it`() {
        val text = "abc\ndef"
        assertArrayEquals(intArrayOf(0), RichMessageOps.lineIndicesFor(text, 0, 0))
        assertArrayEquals(intArrayOf(0), RichMessageOps.lineIndicesFor(text, 2, 2))
        assertArrayEquals(intArrayOf(1), RichMessageOps.lineIndicesFor(text, 5, 5))
        assertArrayEquals(intArrayOf(1), RichMessageOps.lineIndicesFor(text, 7, 7)) // end of text
    }

    @Test
    fun `caret at a newline position counts as the end of the line before`() {
        val text = "abc\ndef"
        assertArrayEquals(intArrayOf(0), RichMessageOps.lineIndicesFor(text, 3, 3))
    }

    @Test
    fun `collapsed caret on an empty line hits the empty line only`() {
        val text = "a\n\nb"
        assertArrayEquals(intArrayOf(1), RichMessageOps.lineIndicesFor(text, 2, 2))
    }

    @Test
    fun `collapsed caret at the very start lands on the first line`() {
        assertArrayEquals(intArrayOf(0), RichMessageOps.lineIndicesFor("hello", 0, 0))
    }

    @Test
    fun `non empty selection spans every overlapped line`() {
        val text = "abc\ndef\nghi"
        assertArrayEquals(intArrayOf(0, 1), RichMessageOps.lineIndicesFor(text, 2, 6))
        assertArrayEquals(intArrayOf(0, 1, 2), RichMessageOps.lineIndicesFor(text, 0, text.length))
        assertArrayEquals(intArrayOf(1), RichMessageOps.lineIndicesFor(text, 4, 6))
    }

    @Test
    fun `selection that ends at an empty line start still selects that line`() {
        val text = "a\n\nb"
        // Empty line at index 2; selection [0, 2] including the boundary.
        assertArrayEquals(intArrayOf(0, 1), RichMessageOps.lineIndicesFor(text, 0, 2))
    }

    @Test
    fun `empty line inside a selection is selected`() {
        val text = "a\n\nb"
        assertArrayEquals(intArrayOf(0, 1, 2), RichMessageOps.lineIndicesFor(text, 0, 4))
    }

    @Test
    fun `reversed and out of bounds selections are coerced`() {
        val text = "abc\ndef"
        // start > end collapses to a caret at start.
        assertArrayEquals(intArrayOf(1), RichMessageOps.lineIndicesFor(text, 5, 2))
        // Beyond the end of the text clamps to the end.
        assertArrayEquals(intArrayOf(1), RichMessageOps.lineIndicesFor(text, 99, 200))
    }

    @Test
    fun `whole document selection of a single line`() {
        assertArrayEquals(intArrayOf(0), RichMessageOps.lineIndicesFor("one line", 0, 8))
    }
}
