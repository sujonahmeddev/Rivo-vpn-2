package app.rivo.vpn.core.fileformat

import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.DeviceTokenCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RivoQrCodecTest {

    private val tokenA = DeviceTokenCodec.deriveToken(ByteArray(32) { 0x11.toByte() })
    private val tokenB = DeviceTokenCodec.deriveToken(ByteArray(32) { 0x22.toByte() })

    private fun sampleConfig(id: String = "qr-1", name: String = "QR Node"): VpnConfig = VpnConfig(
        id = id,
        name = name,
        protocol = VpnProtocol.DNSTT,
        host = "1.1.1.1",
        port = 53,
        username = "qruser",
        password = "qr-secret-password",
        extras = mapOf(
            VpnConfig.EXTRA_NAMESERVER to "t.example.net",
            VpnConfig.EXTRA_PUBLIC_KEY to "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            VpnConfig.EXTRA_SSH_PORT to "22",
            VpnConfig.EXTRA_DNS_TRANSPORT to "udp",
        ),
    )

    @Test
    fun `small payload encodes as single unprefixed Base64 string under 950 chars and completes immediately`() {
        val raw = "RIVO".toByteArray() + ByteArray(200) { (it % 127).toByte() }
        val payloads = RivoQrCodec.encodeToQrPayloads(raw)
        assertEquals(1, payloads.size)
        assertFalse(payloads.first().startsWith(RivoQrCodec.CHUNK_PREFIX))
        assertTrue(payloads.first().length <= RivoQrCodec.MAX_SINGLE_QR_CHARS)

        val assembler = RivoQrAssembler()
        val outcome = assembler.accept(payloads.first())
        assertTrue(outcome is QrScanOutcome.Complete)
        assertArrayEquals(raw, (outcome as QrScanOutcome.Complete).bytes)
    }

    @Test
    fun `large payload chunks with RIVOQR header under 1000 chars and reassembles out of order with duplicates`() {
        val rivoBytes = RivoFileFormat.write(
            configs = listOf(
                sampleConfig("qr-1", "Node One"),
                sampleConfig("qr-2", "Node Two"),
                sampleConfig("qr-3", "Node Three"),
            ),
            options = RivoExportOptions(
                title = "Multi QR Pack",
                password = "qr-password-123",
                recipients = listOf(tokenA),
                locked = true,
                message = "Join channel",
                link = "https://t.me/rivovpn",
            ),
        )
        val payloads = RivoQrCodec.encodeToQrPayloads(rivoBytes)
        assertTrue(payloads.size > 1)
        payloads.forEachIndexed { idx, part ->
            assertTrue(part.startsWith("${RivoQrCodec.CHUNK_PREFIX} ${idx + 1}/${payloads.size} "))
            assertTrue(part.length <= 1000)
        }

        val assembler = RivoQrAssembler()
        assertEquals(QrScanOutcome.Ignored, assembler.accept("not a valid qr payload"))
        assertEquals(QrScanOutcome.Ignored, assembler.accept("RIVOQR 9/2 AAAA"))

        // Feed reversed order + duplicate first item
        val reversed = payloads.reversed()
        val dupOutcome = assembler.accept(reversed.first())
        assertTrue(dupOutcome is QrScanOutcome.Progress)
        assertEquals(1, (dupOutcome as QrScanOutcome.Progress).collected)

        var finalOutcome: QrScanOutcome = dupOutcome
        reversed.forEach { chunk ->
            finalOutcome = assembler.accept(chunk)
        }
        assertTrue(finalOutcome is QrScanOutcome.Complete)
        val assembled = (finalOutcome as QrScanOutcome.Complete).bytes
        assertArrayEquals(rivoBytes, assembled)

        // Read reassembled bytes through RivoFileFormat preserving password, recipient check, lock, and message/link
        assertEquals(RivoReadResult.PasswordRequired, RivoFileFormat.read(assembled, deviceToken = tokenB, password = null))
        val okA = RivoFileFormat.read(assembled, deviceToken = tokenA, password = null) as RivoReadResult.Success
        // The sender's own file name still reaches the recipient (it is inside
        // the encrypted payload, not the plaintext header a screen-craper sees),
        // and the QR bytes themselves never contain it.
        assertEquals("Multi QR Pack", okA.title)
        assertTrue(String(rivoBytes, Charsets.ISO_8859_1).contains("Multi QR Pack").not())
        assertEquals("Join channel", okA.message)
        assertEquals("https://t.me/rivovpn", okA.link)
        assertEquals(3, okA.configs.size)
        assertTrue(okA.configs.all { it.locked && it.sourceMessage == "Join channel" && it.sourceLink == "https://t.me/rivovpn" })
    }

    @Test
    fun `rejects invalid base64 inputs cleanly`() {
        assertNull(RivoQrCodec.tryDecodeSingleBase64("short"))
        assertNull(RivoQrCodec.tryDecodeSingleBase64("not-base64-$$$"))
        assertNull(RivoQrCodec.parseChunk("RIVOQR 0/3 AAAA"))
        assertNull(RivoQrCodec.parseChunk("RIVOQR 4/3 AAAA"))
    }
}
