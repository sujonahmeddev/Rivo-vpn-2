package app.rivo.vpn.core.fileformat

import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RivoFileFormatTest {

    private fun sampleConfig(name: String = "Server One"): VpnConfig = VpnConfig(
        id = "cfg-1",
        name = name,
        protocol = VpnProtocol.DNSTT,
        host = "8.8.8.8",
        port = 53,
        username = "alice",
        password = "secret-password",
        extras = mapOf(
            VpnConfig.EXTRA_NAMESERVER to "t.example.com",
            VpnConfig.EXTRA_PUBLIC_KEY to "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            VpnConfig.EXTRA_SSH_PORT to "22",
            VpnConfig.EXTRA_DNS_TRANSPORT to "udp",
        ),
    )

    @Test
    fun `write rejects short or empty password`() {
        assertThrows(IllegalArgumentException::class.java) {
            RivoFileFormat.write(
                configs = listOf(sampleConfig()),
                options = RivoExportOptions(title = "Short", password = "12345"),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            RivoFileFormat.write(
                configs = listOf(sampleConfig()),
                options = RivoExportOptions(title = "Blank", password = ""),
            )
        }
    }

    @Test
    fun `password export prompts when omitted, rejects bad password, unlocks on good password`() {
        val bytes = RivoFileFormat.write(
            configs = listOf(sampleConfig()),
            options = RivoExportOptions(title = "Locked", password = "correct-horse-battery"),
        )

        assertEquals(
            RivoReadResult.PasswordRequired,
            RivoFileFormat.read(bytes, password = null),
        )
        assertEquals(
            RivoReadResult.BadPassword,
            RivoFileFormat.read(bytes, password = "wrong-password"),
        )

        val ok = RivoFileFormat.read(bytes, password = "correct-horse-battery")
        assertTrue(ok is RivoReadResult.Success)
        val success = ok as RivoReadResult.Success
        assertEquals("Locked", success.title)
        assertEquals(1, success.configs.size)
        assertEquals("Server One", success.configs.first().name)
        assertEquals("secret-password", success.configs.first().password)
    }

    @Test
    fun `tampered payload or header is rejected with Tampered`() {
        val password = "integrity-test-password"
        val bytes = RivoFileFormat.write(
            configs = listOf(sampleConfig()),
            options = RivoExportOptions(title = "Integrity Test", password = password),
        )

        // Flip a byte inside the encrypted payload near the end
        val payloadTampered = bytes.copyOf()
        payloadTampered[payloadTampered.size - 5] = (payloadTampered[payloadTampered.size - 5].toInt() xor 0xFF).toByte()
        assertEquals(
            RivoReadResult.Tampered,
            RivoFileFormat.read(payloadTampered, password = password),
        )

        // Modify header metadata byte (same length, valid JSON character inside title)
        val headerTampered = bytes.copyOf()
        val marker = "Integrity Test".toByteArray(Charsets.UTF_8)
        val idx = headerTampered.indexOfSubArray(marker)
        assertTrue(idx >= 0)
        headerTampered[idx] = 'X'.code.toByte()
        assertEquals(
            RivoReadResult.Tampered,
            RivoFileFormat.read(headerTampered, password = password),
        )
    }

    @Test
    fun `expired file is rejected before payload decryption`() {
        val now = 1_700_000_000_000L
        val bytes = RivoFileFormat.write(
            configs = listOf(sampleConfig()),
            options = RivoExportOptions(
                title = "Expired Pack",
                password = "password123",
                expiresAt = now - 1_000L,
            ),
        )
        assertEquals(
            RivoReadResult.FileExpired,
            RivoFileFormat.read(bytes, password = null, nowMs = now),
        )
    }

    @Test
    fun `empty, bad magic, and unsupported future version fail cleanly`() {
        assertEquals(RivoReadResult.EmptyFile, RivoFileFormat.read(ByteArray(0), password = "password123"))

        val valid = RivoFileFormat.write(
            configs = listOf(sampleConfig()),
            options = RivoExportOptions(title = "Version Test", password = "password123"),
        )

        val badMagic = valid.copyOf().apply { this[0] = 'X'.code.toByte() }
        assertTrue(RivoFileFormat.read(badMagic, password = "password123") is RivoReadResult.InvalidFile)

        val futureVer = valid.copyOf().apply { this[4] = 99.toByte() }
        val res = RivoFileFormat.read(futureVer, password = "password123")
        assertEquals(RivoReadResult.UnsupportedVersion(99), res)
    }

    @Test
    fun `optional Message from RIVO is encrypted inside payload and round-trips cleanly`() {
        val secretNote = "Welcome from RIVO Support! Keep this secret."
        val password = "strong-export-password"
        val configs = listOf(
            sampleConfig(name = "Node Alpha"),
            sampleConfig(name = "Node Beta").copy(id = "cfg-2", username = "bob"),
        )
        val bytes = RivoFileFormat.write(
            configs = configs,
            options = RivoExportOptions(
                title = "Pack Two",
                password = password,
                message = secretNote,
            ),
        )

        // Ensure neither the embedded message nor config passwords appear as plaintext in the .rivo bytes
        assertEquals(-1, bytes.indexOfSubArray(secretNote.toByteArray(Charsets.UTF_8)))
        assertEquals(-1, bytes.indexOfSubArray("secret-password".toByteArray(Charsets.UTF_8)))
        assertEquals(-1, bytes.indexOfSubArray(password.toByteArray(Charsets.UTF_8)))

        val res = RivoFileFormat.read(bytes, password = password)
        assertTrue(res is RivoReadResult.Success)
        val success = res as RivoReadResult.Success
        assertEquals(2, success.configs.size)
        assertEquals(secretNote, success.message)
    }

    @Test
    fun `invalid configuration inside decrypted payload is rejected atomically`() {
        val validCfg = sampleConfig(name = "Valid Node")
        val invalidCfg = sampleConfig(name = "Broken Key Node").copy(
            id = "cfg-bad",
            extras = mapOf(
                VpnConfig.EXTRA_NAMESERVER to "t.example.com",
                VpnConfig.EXTRA_PUBLIC_KEY to "not-a-valid-64-hex-key",
            ),
        )
        val password = "valid-password"
        val bytes = RivoFileFormat.write(
            configs = listOf(validCfg, invalidCfg),
            options = RivoExportOptions(title = "Mixed Pack", password = password),
        )

        val result = RivoFileFormat.read(bytes, password = password)
        assertTrue(result is RivoReadResult.InvalidFile)
    }

    private fun ByteArray.indexOfSubArray(sub: ByteArray): Int {
        outer@ for (i in 0..(size - sub.size)) {
            for (j in sub.indices) {
                if (this[i + j] != sub[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
