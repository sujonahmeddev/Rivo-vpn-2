package app.rivo.vpn.core.fileformat

import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.EngineValidator
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class RivoMetadata(
    val title: String,
    val createdAt: Long,
    val configCount: Int,
    val expiresAt: Long? = null,
    val collectionName: String? = null,
)

@Serializable
data class RivoPayload(
    val schema: String = RivoFileFormat.PAYLOAD_SCHEMA,
    val configs: List<VpnConfig>,
    val message: String? = null,
)

data class RivoExportOptions(
    val title: String,
    val password: String,
    val expiresAt: Long? = null,
    val collectionName: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val message: String? = null,
)

sealed class RivoReadResult {
    data class Success(
        val title: String,
        val configs: List<VpnConfig>,
        val expiresAt: Long?,
        val message: String? = null,
    ) : RivoReadResult()

    data object EmptyFile : RivoReadResult()
    data object PasswordRequired : RivoReadResult()
    data object BadPassword : RivoReadResult()
    data object Tampered : RivoReadResult()
    data class InvalidFile(val reason: String) : RivoReadResult()
    data class UnsupportedVersion(val version: Int) : RivoReadResult()
    data object FileExpired : RivoReadResult()
    data object EmptyConfigs : RivoReadResult()
}

object RivoFileFormat {
    private val MAGIC = byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'V'.code.toByte(), 'O'.code.toByte())
    const val FORMAT_VERSION: Int = 1
    const val PBKDF2_ITERATIONS: Int = 120_000
    const val MAX_FILE_SIZE_BYTES: Int = 32 * 1024 * 1024
    const val MIN_PASSWORD_LENGTH: Int = 6
    const val PAYLOAD_SCHEMA: String = "rivo/1"

    private const val FLAG_PASSWORD = 1 shl 0
    private const val FLAG_EXPIRY = 1 shl 2

    private const val ENTRY_PASSWORD: Byte = 1

    private const val SALT_LEN = 32
    private const val NONCE_LEN = 12
    private const val KEY_LEN = 32
    private const val HASH_LEN = 32
    private const val GCM_TAG_BITS = 128

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val secureRandom = SecureRandom()

    fun write(
        configs: List<VpnConfig>,
        options: RivoExportOptions,
    ): ByteArray {
        require(configs.isNotEmpty()) { "At least one configuration is required to export" }
        val cleanPassword = options.password
        require(cleanPassword.length >= MIN_PASSWORD_LENGTH) {
            "Password must be at least $MIN_PASSWORD_LENGTH characters"
        }

        val cleanTitle = options.title.trim().ifBlank { "Rivo export" }
        val salt = ByteArray(SALT_LEN).also { secureRandom.nextBytes(it) }
        val contentKey = ByteArray(KEY_LEN).also { secureRandom.nextBytes(it) }

        var flags = FLAG_PASSWORD
        if (options.expiresAt != null) flags = flags or FLAG_EXPIRY

        val metadata = RivoMetadata(
            title = cleanTitle,
            createdAt = options.createdAt,
            configCount = configs.size,
            expiresAt = options.expiresAt,
            collectionName = options.collectionName?.takeIf { it.isNotBlank() },
        )
        val metadataBytes = json.encodeToString(metadata).toByteArray(Charsets.UTF_8)

        val wrapKey = derivePbkdf2Key(cleanPassword, salt, PBKDF2_ITERATIONS)
        val keyNonce = ByteArray(NONCE_LEN).also { secureRandom.nextBytes(it) }
        val keyTagSalt = ByteArray(HASH_LEN)
        val keyAad = byteArrayOf(ENTRY_PASSWORD) + keyTagSalt
        val wrappedKey = gcmEncrypt(wrapKey, keyNonce, contentKey, keyAad)

        val headerOut = ByteArrayOutputStream()
        headerOut.write(MAGIC)
        headerOut.write(FORMAT_VERSION)
        headerOut.write(flags)
        headerOut.write(intToBytes(PBKDF2_ITERATIONS))
        headerOut.write(salt)
        headerOut.write(intToBytes(metadataBytes.size))
        headerOut.write(metadataBytes)
        headerOut.write(shortToBytes(1))
        headerOut.write(byteArrayOf(ENTRY_PASSWORD))
        headerOut.write(keyTagSalt)
        headerOut.write(keyNonce)
        headerOut.write(intToBytes(wrappedKey.size))
        headerOut.write(wrappedKey)
        val headerBytes = headerOut.toByteArray()

        val cleanMessage = options.message?.trim()?.takeIf { it.isNotEmpty() }
        val payloadBytes = json.encodeToString(
            RivoPayload(
                schema = PAYLOAD_SCHEMA,
                configs = configs.map { it.copy(protocol = VpnProtocol.DNSTT) },
                message = cleanMessage,
            )
        ).toByteArray(Charsets.UTF_8)
        val payloadNonce = ByteArray(NONCE_LEN).also { secureRandom.nextBytes(it) }
        val payloadCipher = gcmEncrypt(contentKey, payloadNonce, payloadBytes, headerBytes)

        val finalOut = ByteArrayOutputStream(headerBytes.size + NONCE_LEN + 4 + payloadCipher.size)
        finalOut.write(headerBytes)
        finalOut.write(payloadNonce)
        finalOut.write(intToBytes(payloadCipher.size))
        finalOut.write(payloadCipher)
        return finalOut.toByteArray()
    }

    fun read(
        bytes: ByteArray,
        password: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): RivoReadResult {
        if (bytes.isEmpty()) return RivoReadResult.EmptyFile
        if (bytes.size > MAX_FILE_SIZE_BYTES) {
            return RivoReadResult.InvalidFile("File exceeds maximum 32 MiB size")
        }
        if (bytes.size < 4 + 1 + 1 + 4 + SALT_LEN + 4 + 2 + NONCE_LEN + 4) {
            return RivoReadResult.InvalidFile("Header truncated")
        }
        for (i in MAGIC.indices) {
            if (bytes[i] != MAGIC[i]) {
                return RivoReadResult.InvalidFile("Bad magic bytes")
            }
        }
        val version = bytes[4].toInt() and 0xFF
        if (version > FORMAT_VERSION) {
            return RivoReadResult.UnsupportedVersion(version)
        }
        if (version < 1) {
            return RivoReadResult.InvalidFile("Invalid version $version")
        }

        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        buffer.position(5)
        @Suppress("UNUSED_VARIABLE")
        val flags = buffer.get().toInt() and 0xFF
        val iterations = buffer.int
        if (iterations !in 1..2_000_000) {
            return RivoReadResult.InvalidFile("Invalid iteration count")
        }
        val salt = ByteArray(SALT_LEN)
        buffer.get(salt)

        val metaLen = buffer.int
        if (metaLen <= 0 || metaLen > buffer.remaining()) {
            return RivoReadResult.InvalidFile("Invalid metadata length")
        }
        val metaBytes = ByteArray(metaLen)
        buffer.get(metaBytes)
        val metadata = runCatching {
            json.decodeFromString<RivoMetadata>(String(metaBytes, Charsets.UTF_8))
        }.getOrElse {
            return RivoReadResult.InvalidFile("Corrupt metadata JSON")
        }

        if (buffer.remaining() < 2) {
            return RivoReadResult.InvalidFile("Missing key entries")
        }
        val entryCount = buffer.short.toInt() and 0xFFFF
        if (entryCount == 0 || entryCount > 256) {
            return RivoReadResult.InvalidFile("Invalid key entry count")
        }

        data class ParsedEntry(
            val type: Byte,
            val auxHash: ByteArray,
            val nonce: ByteArray,
            val wrappedKey: ByteArray,
        )

        val entries = ArrayList<ParsedEntry>(entryCount)
        repeat(entryCount) {
            if (buffer.remaining() < 1 + HASH_LEN + NONCE_LEN + 4) {
                return RivoReadResult.InvalidFile("Truncated key entry")
            }
            val type = buffer.get()
            val hash = ByteArray(HASH_LEN)
            buffer.get(hash)
            val nonce = ByteArray(NONCE_LEN)
            buffer.get(nonce)
            val wkLen = buffer.int
            if (wkLen <= 16 || wkLen > 256 || wkLen > buffer.remaining()) {
                return RivoReadResult.InvalidFile("Invalid wrapped key length")
            }
            val wk = ByteArray(wkLen)
            buffer.get(wk)
            entries += ParsedEntry(type, hash, nonce, wk)
        }

        val headerEndOffset = buffer.position()
        val headerBytes = bytes.copyOfRange(0, headerEndOffset)

        if (buffer.remaining() < NONCE_LEN + 4) {
            return RivoReadResult.InvalidFile("Missing payload header")
        }
        val payloadNonce = ByteArray(NONCE_LEN)
        buffer.get(payloadNonce)
        val payloadLen = buffer.int
        if (payloadLen <= 16 || payloadLen != buffer.remaining()) {
            return RivoReadResult.InvalidFile("Invalid payload length")
        }
        val payloadCipher = ByteArray(payloadLen)
        buffer.get(payloadCipher)

        if (metadata.expiresAt != null && nowMs > metadata.expiresAt) {
            return RivoReadResult.FileExpired
        }

        val passwordEntry = entries.firstOrNull { it.type == ENTRY_PASSWORD }
            ?: return RivoReadResult.InvalidFile("This file does not contain password-encrypted key material")

        if (password == null) {
            return RivoReadResult.PasswordRequired
        }

        val wrapKey = derivePbkdf2Key(password, salt, iterations)
        val aad = byteArrayOf(passwordEntry.type) + passwordEntry.auxHash
        val contentKey = tryGcmDecrypt(wrapKey, passwordEntry.nonce, passwordEntry.wrappedKey, aad)
            ?: return RivoReadResult.BadPassword

        val payloadPlain = tryGcmDecrypt(contentKey, payloadNonce, payloadCipher, headerBytes)
            ?: return RivoReadResult.Tampered

        val payload = runCatching {
            json.decodeFromString<RivoPayload>(String(payloadPlain, Charsets.UTF_8))
        }.getOrElse {
            return RivoReadResult.InvalidFile("Invalid payload JSON")
        }

        if (payload.schema != PAYLOAD_SCHEMA) {
            return RivoReadResult.InvalidFile("Unsupported payload schema ${payload.schema}")
        }

        if (payload.configs.isEmpty()) {
            return RivoReadResult.EmptyConfigs
        }

        if (payload.configs.any { it.protocol != VpnProtocol.DNSTT }) {
            return RivoReadResult.InvalidFile("Contains unsupported protocol configuration")
        }

        val validConfigs = payload.configs
        for (cfg in validConfigs) {
            val validationErrors = EngineValidator.validate(cfg)
            if (validationErrors.isNotEmpty()) {
                val label = cfg.name.ifBlank { "Unnamed" }
                return RivoReadResult.InvalidFile("Invalid configuration \"$label\": ${validationErrors.first()}")
            }
        }

        return RivoReadResult.Success(
            title = metadata.title,
            configs = validConfigs,
            expiresAt = metadata.expiresAt,
            message = payload.message?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    private fun derivePbkdf2Key(secret: String, salt: ByteArray, iterations: Int): ByteArray {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(secret.toCharArray(), salt, iterations, 256)
        return factory.generateSecret(spec).encoded
    }

    private fun gcmEncrypt(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(plaintext)
    }

    private fun tryGcmDecrypt(key: ByteArray, nonce: ByteArray, ciphertext: ByteArray, aad: ByteArray): ByteArray? {
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            cipher.updateAAD(aad)
            cipher.doFinal(ciphertext)
        } catch (_: AEADBadTagException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun intToBytes(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value).array()

    private fun shortToBytes(value: Int): ByteArray =
        ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(value.toShort()).array()
}
