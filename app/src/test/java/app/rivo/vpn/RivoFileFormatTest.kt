package app.rivo.vpn.core.fileformat

import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.security.DeviceTokenCodec
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class RivoFileFormatTest {

    private val tokenDeviceA = DeviceTokenCodec.deriveToken(ByteArray(32) { 0x0A.toByte() })
    private val tokenDeviceB = DeviceTokenCodec.deriveToken(ByteArray(32) { 0x0B.toByte() })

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
    fun `write rejects short or empty password when password is non-null, and rejects invalid recipient`() {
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
        assertThrows(IllegalArgumentException::class.java) {
            RivoFileFormat.write(
                configs = listOf(sampleConfig()),
                options = RivoExportOptions(title = "BadToken", password = null, recipients = listOf("bad-token")),
            )
        }
    }

    /**
     * The SSH transport settings travel inside `protocolData`, so a file that
     * round-trips losslessly is what lets "the same server, with a proxy" move
     * between devices without hand retyping.
     */
    private fun sampleSshConfig(): VpnConfig = VpnConfig(
        id = "ssh-advanced-1",
        name = "SSH via proxy",
        protocol = VpnProtocol.SSH,
        host = "ssh.example.com",
        port = 22,
        username = "root",
        password = "secret-password",
        extras = mapOf(
            VpnConfig.EXTRA_SSH_PORT to "22",
            VpnConfig.EXTRA_KEEP_ALIVE to "30",
            VpnConfig.EXTRA_TIMEOUT to "15",
        ),
        protocolData = mapOf(
            VpnConfig.KEY_SSH_PAYLOAD to
                "CONNECT [host_port] HTTP/1.1\nHost: [host_port]\nProxy-Connection: Keep-Alive",
            VpnConfig.KEY_SSH_RESPONSE_STATUS to "200 Connection established",
            VpnConfig.KEY_SSH_RESPONSE_POSITION to "pre_request",
            VpnConfig.KEY_SSH_PROXY_TYPE to "HTTP",
            VpnConfig.KEY_SSH_PROXY_HOST to "proxy.example.com",
            VpnConfig.KEY_SSH_PROXY_PORT to "8080",
            VpnConfig.KEY_SSH_PROXY_USERNAME to "puser",
            VpnConfig.KEY_SSH_PROXY_PASSWORD to "psecret",
            VpnConfig.KEY_SSH_TLS_TYPE to "TLS",
            VpnConfig.KEY_SSH_SNI to "cdn.example.com",
            VpnConfig.KEY_SSH_TLS_HOST to "cdn.example.com",
            VpnConfig.KEY_SSH_TLS_PORT to "443",
            VpnConfig.KEY_SSH_TLS_VERIFY to "Verify",
        ),
    )

    @Test
    fun `SSH advanced tunnel settings survive an encrypted export and import untouched`() {
        val bytes = RivoFileFormat.write(
            configs = listOf(sampleSshConfig()),
            options = RivoExportOptions(title = "SSH pack", password = "correct-horse-battery"),
        )

        val secret = "psecret".toByteArray(Charsets.UTF_8)
        assertEquals(
            "secrets inside protocolData must not appear in the file bytes",
            -1,
            bytes.indexOfSubArray(secret),
        )

        val ok = RivoFileFormat.read(bytes, deviceToken = tokenDeviceA, password = "correct-horse-battery")
        assertTrue(ok is RivoReadResult.Success)
        val config = (ok as RivoReadResult.Success).configs.single()
        assertEquals(sampleSshConfig().protocolData, config.protocolData)
        assertEquals(sampleSshConfig().extras, config.extras)
        assertEquals(VpnProtocol.SSH, config.protocol)
    }

    @Test
    fun `a plain direct SSH config without any transport keys round-trips and resolves to direct defaults`() {
        val bytes = RivoFileFormat.write(
            configs = listOf(sampleSshConfig().copy(protocolData = emptyMap())),
            options = RivoExportOptions(title = "Plain SSH", password = null, recipients = emptyList()),
        )

        val ok = RivoFileFormat.read(bytes, deviceToken = tokenDeviceA, password = null)
        assertTrue(ok is RivoReadResult.Success)
        val config = (ok as RivoReadResult.Success).configs.single()
        assertEquals(emptyMap<String, String>(), config.protocolData)
    }

    @Test
    fun `open export writes ENTRY_OPEN and unlocks without password or device token`() {
        val bytes = RivoFileFormat.write(
            configs = listOf(sampleConfig()),
            options = RivoExportOptions(title = "Open Pack", password = null, recipients = emptyList()),
        )

        // Secrets inside payload must still be encrypted at rest
        assertEquals(-1, bytes.indexOfSubArray("secret-password".toByteArray(Charsets.UTF_8)))

        val res = RivoFileFormat.read(bytes, deviceToken = tokenDeviceA, password = null)
        assertTrue(res is RivoReadResult.Success)
        val success = res as RivoReadResult.Success
        assertEquals("Open Pack", success.title)
        assertEquals(1, success.configs.size)
        assertFalse(success.viaPassword)
        assertFalse(success.viaRecipient)
    }

    @Test
    fun `password export prompts when omitted, rejects bad password, unlocks on good password`() {
        val bytes = RivoFileFormat.write(
            configs = listOf(sampleConfig()),
            options = RivoExportOptions(title = "Locked", password = "correct-horse-battery"),
        )

        assertEquals(
            RivoReadResult.PasswordRequired,
            RivoFileFormat.read(bytes, deviceToken = tokenDeviceA, password = null),
        )
        assertEquals(
            RivoReadResult.BadPassword,
            RivoFileFormat.read(bytes, deviceToken = tokenDeviceA, password = "wrong-password"),
        )

        val ok = RivoFileFormat.read(bytes, deviceToken = tokenDeviceA, password = "correct-horse-battery")
        assertTrue(ok is RivoReadResult.Success)
        val success = ok as RivoReadResult.Success
        assertEquals("Locked", success.title)
        assertEquals(1, success.configs.size)
        assertEquals("Server One", success.configs.first().name)
        assertEquals("secret-password", success.configs.first().password)
        assertTrue(success.viaPassword)
        assertFalse(success.viaRecipient)
    }

    @Test
    fun `recipient-only export unlocks for matching device and returns AccessDenied for other devices`() {
        val bytes = RivoFileFormat.write(
            configs = listOf(sampleConfig(name = "Device A Node")),
            options = RivoExportOptions(
                title = "Recipient Pack",
                password = null,
                recipients = listOf(tokenDeviceA),
            ),
        )

        // Matching device token unlocks immediately without password
        val okA = RivoFileFormat.read(bytes, deviceToken = tokenDeviceA, password = null)
        assertTrue(okA is RivoReadResult.Success)
        val successA = okA as RivoReadResult.Success
        assertEquals("Recipient Pack", successA.title)
        assertEquals("Device A Node", successA.configs.first().name)
        assertTrue(successA.viaRecipient)
        assertFalse(successA.viaPassword)

        // Non-matching device token gets AccessDenied (and no password prompt since password wasn't enabled)
        val deniedB = RivoFileFormat.read(bytes, deviceToken = tokenDeviceB, password = null)
        assertEquals(RivoReadResult.AccessDenied, deniedB)

        val deniedNull = RivoFileFormat.read(bytes, deviceToken = null, password = null)
        assertEquals(RivoReadResult.AccessDenied, deniedNull)
    }

    @Test
    fun `password plus recipient export prioritizes recipient, falls back to password for non-recipient`() {
        val bytes = RivoFileFormat.write(
            configs = listOf(sampleConfig(name = "Hybrid Node")),
            options = RivoExportOptions(
                title = "Hybrid Pack",
                password = "hybrid-password",
                recipients = listOf(tokenDeviceA),
            ),
        )

        // Recipient unlocks directly via token without password
        val resA = RivoFileFormat.read(bytes, deviceToken = tokenDeviceA, password = null)
        assertTrue(resA is RivoReadResult.Success)
        val successA = resA as RivoReadResult.Success
        assertTrue(successA.viaRecipient)
        assertFalse(successA.viaPassword)

        // Non-recipient gets PasswordRequired, then unlocks via password
        assertEquals(
            RivoReadResult.PasswordRequired,
            RivoFileFormat.read(bytes, deviceToken = tokenDeviceB, password = null),
        )
        assertEquals(
            RivoReadResult.BadPassword,
            RivoFileFormat.read(bytes, deviceToken = tokenDeviceB, password = "wrong-password"),
        )
        val resB = RivoFileFormat.read(bytes, deviceToken = tokenDeviceB, password = "hybrid-password")
        assertTrue(resB is RivoReadResult.Success)
        val successB = resB as RivoReadResult.Success
        assertFalse(successB.viaRecipient)
        assertTrue(successB.viaPassword)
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
            RivoFileFormat.read(payloadTampered, deviceToken = tokenDeviceA, password = password),
        )

        // Modify header metadata byte (same length, valid JSON character inside title)
        val headerTampered = bytes.copyOf()
        val marker = "Integrity Test".toByteArray(Charsets.UTF_8)
        val idx = headerTampered.indexOfSubArray(marker)
        assertTrue(idx >= 0)
        headerTampered[idx] = 'X'.code.toByte()
        assertEquals(
            RivoReadResult.Tampered,
            RivoFileFormat.read(headerTampered, deviceToken = tokenDeviceA, password = password),
        )
    }

    @Test
    fun `expired password-protected file returns FileExpired before PasswordRequired`() {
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
            RivoFileFormat.read(bytes, deviceToken = tokenDeviceA, password = null, nowMs = now),
        )
    }

    @Test
    fun `backward compatibility reads legacy pre-change payload containing message field`() {
        val password = "legacy-password"
        val legacyBytes = buildLegacyPasswordRivoWithMessage(
            title = "Legacy Backup",
            config = sampleConfig(name = "Legacy Node"),
            password = password,
            message = "Legacy Message from RIVO",
        )

        assertEquals(
            RivoReadResult.PasswordRequired,
            RivoFileFormat.read(legacyBytes, deviceToken = tokenDeviceA, password = null),
        )
        val res = RivoFileFormat.read(legacyBytes, deviceToken = tokenDeviceA, password = password)
        assertTrue(res is RivoReadResult.Success)
        val success = res as RivoReadResult.Success
        assertEquals("Legacy Backup", success.title)
        assertEquals(1, success.configs.size)
        assertEquals("Legacy Node", success.configs.first().name)
        assertTrue(success.viaPassword)
        assertFalse(success.viaRecipient)
    }

    @Test
    fun `legacy payloads without a link label decode with an empty one`() {
        // v1.1.20 added linkLabel to the payload. A file written by any earlier
        // build has no such key, so it must decode to null rather than throwing
        // or defaulting to something the recipient would see.
        val password = "legacy-password"
        val legacyBytes = buildLegacyPasswordRivoWithMessage(
            title = "Legacy Backup",
            config = sampleConfig(name = "Legacy Node"),
            password = password,
            message = "Legacy Message from RIVO",
        )
        val success = RivoFileFormat.read(
            legacyBytes,
            deviceToken = tokenDeviceA,
            password = password,
        ) as RivoReadResult.Success
        assertNull(success.linkLabel)
        assertNull(success.link)
        success.configs.forEach { assertNull(it.sourceLinkLabel) }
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

    @Test
    fun `a file locked by its sender cannot be exported again at all`() {
        val unlockedInput = sampleConfig(name = "Locked Pack Node")
        val lockedBytes = RivoFileFormat.write(
            configs = listOf(unlockedInput),
            options = RivoExportOptions(
                title = "Locked Export",
                locked = true,
            ),
        )
        val firstRead = RivoFileFormat.read(lockedBytes, deviceToken = tokenDeviceA) as RivoReadResult.Success
        val importedLocked = firstRead.configs.first()
        assertTrue(importedLocked.locked)

        // The old behaviour was "re-exporting keeps the lock". The rule is
        // stronger now: a locked file is imported to be used, never passed on,
        // so the writer refuses it outright instead of trusting a caller to
        // remember a filter.
        val refused = runCatching {
            RivoFileFormat.write(
                configs = listOf(importedLocked),
                options = RivoExportOptions(title = "Re-export Attempt", locked = false),
            )
        }
        assertTrue(
            "Writing a locked config must fail, got ${refused.getOrNull()}",
            refused.isFailure,
        )
        assertTrue(
            "The refusal must say why: ${refused.exceptionOrNull()}",
            refused.exceptionOrNull()?.message?.contains("locked", ignoreCase = true) == true,
        )
    }

    @Test
    fun `export message and link attach to every imported config while legacy files default safely`() {
        val bytes = RivoFileFormat.write(
            configs = listOf(
                sampleConfig(name = "Node A"),
                sampleConfig(name = "Node B").copy(id = "cfg-2"),
            ),
            options = RivoExportOptions(
                title = "Channel Pack",
                message = "Welcome to Rivo channel",
                link = "t.me/rivovpn",
            ),
        )
        val read = RivoFileFormat.read(bytes, deviceToken = tokenDeviceA) as RivoReadResult.Success
        assertEquals("Welcome to Rivo channel", read.message)
        assertEquals("t.me/rivovpn", read.link)
        assertEquals(2, read.configs.size)
        read.configs.forEach { cfg ->
            assertFalse(cfg.locked)
            assertEquals("Welcome to Rivo channel", cfg.sourceMessage)
            assertEquals("t.me/rivovpn", cfg.sourceLink)
        }

        // Legacy payload without locked/link fields decodes cleanly with defaults
        val legacyBytes = buildLegacyPasswordRivoWithMessage(
            title = "Legacy 2",
            config = sampleConfig(name = "Old Node"),
            password = "legacy-password",
            message = "Legacy note",
        )
        val legacyRead = RivoFileFormat.read(legacyBytes, deviceToken = tokenDeviceA, password = "legacy-password") as RivoReadResult.Success
        assertEquals("Legacy note", legacyRead.message)
        assertEquals(null, legacyRead.link)
        assertFalse(legacyRead.configs.first().locked)
        assertEquals("Legacy note", legacyRead.configs.first().sourceMessage)
        assertEquals(null, legacyRead.configs.first().sourceLink)
    }

    private fun buildLegacyPasswordRivoWithMessage(
        title: String,
        config: VpnConfig,
        password: String,
        message: String,
    ): ByteArray {
        val rng = SecureRandom()
        val salt = ByteArray(32).also { rng.nextBytes(it) }
        val contentKey = ByteArray(32).also { rng.nextBytes(it) }
        val json = Json { encodeDefaults = true }

        val wrapKey = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, RivoFileFormat.PBKDF2_ITERATIONS, 256))
            .encoded
        val keyNonce = ByteArray(12).also { rng.nextBytes(it) }
        val keyAux = ByteArray(32)
        val keyCipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(wrapKey, "AES"), GCMParameterSpec(128, keyNonce))
            updateAAD(byteArrayOf(RivoFileFormat.ENTRY_PASSWORD) + keyAux)
        }.doFinal(contentKey)

        val metaJson = json.encodeToString(
            RivoMetadata(title = title, createdAt = 1_700_000_000_000L, configCount = 1)
        ).toByteArray(Charsets.UTF_8)

        val header = ByteArrayOutputStream().apply {
            write("RIVO".toByteArray(Charsets.US_ASCII))
            write(1)
            write(RivoFileFormat.FLAG_PASSWORD)
            write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(RivoFileFormat.PBKDF2_ITERATIONS).array())
            write(salt)
            write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(metaJson.size).array())
            write(metaJson)
            write(ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(1).array())
            write(byteArrayOf(RivoFileFormat.ENTRY_PASSWORD))
            write(keyAux)
            write(keyNonce)
            write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(keyCipher.size).array())
            write(keyCipher)
        }.toByteArray()

        val configsJson = json.encodeToString(listOf(config))
        val legacyPayloadJson = """{"schema":"rivo/1","message":${json.encodeToString(message)},"configs":$configsJson}"""
            .toByteArray(Charsets.UTF_8)
        val payloadNonce = ByteArray(12).also { rng.nextBytes(it) }
        val payloadCipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(contentKey, "AES"), GCMParameterSpec(128, payloadNonce))
            updateAAD(header)
        }.doFinal(legacyPayloadJson)

        return ByteArrayOutputStream().apply {
            write(header)
            write(payloadNonce)
            write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(payloadCipher.size).array())
            write(payloadCipher)
        }.toByteArray()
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
