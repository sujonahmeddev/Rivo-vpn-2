package app.rivo.vpn.core.fileformat

import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.model.ProxyConfig
import app.rivo.vpn.core.security.DeviceTokenCodec
import app.rivo.vpn.engine.EngineValidator
import app.rivo.vpn.engine.ProtocolValidator
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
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
    val link: String? = null,
    /**
     * What the recipient's button says. Never the raw URL — a `https://…` on a
     * button reads as a broken link and exposes tracking parameters.
     * Optional, so files written before this field still decode.
     */
    val linkLabel: String? = null,
    /**
     * Structured, versioned JSON of the message document (see RichMessageCodec).
     * Optional: files written before it decode with `messageRich = null`, and
     * the recipient falls back to the plain [message] text. Newer readers ignore
     * unknown keys, so this stays compatible in both directions.
     */
    val messageRich: String? = null,
    /**
     * File title carried *inside* the encrypted payload. A locked file's
     * plaintext header carries no title, but the sender's own file name must
     * still reach the recipient, so it travels here instead.
     */
    val title: String? = null,
    /**
     * Proxy records the exported configs reference. SSH configs reference
     * proxies by id; without the proxy records the recipient would receive an
     * SSH configuration that cannot connect. Older readers ignore this field,
     * which is safe: their connections simply lack the proxy, exactly as
     * before this existed.
     */
    val proxies: List<ProxyConfig> = emptyList(),
)

data class RivoExportOptions(
    val title: String,
    val password: String? = null,
    val recipients: List<String> = emptyList(),
    val expiresAt: Long? = null,
    val collectionName: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val locked: Boolean = false,
    val message: String? = null,
    val link: String? = null,
    val linkLabel: String? = null,
    /** Structured JSON of the message document; see RichMessageCodec. */
    val messageRich: String? = null,
)

sealed class RivoReadResult {
    data class Success(
        val title: String,
        val configs: List<VpnConfig>,
        /** Proxies the file carried, if any. Import persists them (see ImportDialogHost). */
        val proxies: List<ProxyConfig> = emptyList(),
        val expiresAt: Long?,
        val viaRecipient: Boolean = false,
        val viaPassword: Boolean = false,
        val message: String? = null,
        val link: String? = null,
        val linkLabel: String? = null,
        /** Structured JSON of the message document, when the sender used rich formatting. */
        val messageRich: String? = null,
    ) : RivoReadResult()

    data object EmptyFile : RivoReadResult()
    data object PasswordRequired : RivoReadResult()
    data object BadPassword : RivoReadResult()
    data object AccessDenied : RivoReadResult()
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

    /** Shown instead of a title when the file is locked and carries none. */
    const val LOCKED_TITLE: String = "Locked RIVO file"

    const val FLAG_PASSWORD: Int = 1 shl 0
    const val FLAG_RECIPIENT: Int = 1 shl 1
    const val FLAG_EXPIRY: Int = 1 shl 2

    const val ENTRY_OPEN: Byte = 0
    const val ENTRY_PASSWORD: Byte = 1
    const val ENTRY_RECIPIENT: Byte = 2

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

    private data class KeyEntry(
        val type: Byte,
        val auxHash: ByteArray,
        val nonce: ByteArray,
        val wrappedKey: ByteArray,
    )

    /**
     * @param proxies Proxy records carried inside the encrypted payload, used
     *   when an SSH configuration references a saved proxy. The caller passes
     *   only the records referenced by [configs] — nothing else the device
     *   stores rides along.
     */
    fun write(
        configs: List<VpnConfig>,
        options: RivoExportOptions,
        proxies: List<ProxyConfig> = emptyList(),
    ): ByteArray {
        require(configs.isNotEmpty()) { "At least one configuration is required to export" }

        // A file whose sender locked it may be used, never passed on. Screens
        // already keep such a file out of every export path; this is the rule
        // itself, at the one place every path funnels through, so a future
        // caller cannot reintroduce the leak by forgetting a filter.
        require(configs.none { it.locked }) {
            "A locked configuration cannot be exported - it may be used but never passed on"
        }

        val password = options.password
        if (password != null) {
            require(password.length >= MIN_PASSWORD_LENGTH) {
                "Password must be at least $MIN_PASSWORD_LENGTH characters"
            }
        }

        val normalizedRecipients = options.recipients
            .map { raw ->
                DeviceTokenCodec.normalize(raw)
                    ?: throw IllegalArgumentException("Invalid recipient token")
            }
            .distinct()

        val cleanTitle = options.title.trim().ifBlank { "Rivo export" }

        // A locked config's expiry belongs to whoever exported it. A recipient
        // may re-export the file, but must never be able to drop or shorten that
        // expiry: whichever value is later wins, and an expiry can never be
        // removed. Unlocked configs keep the user's choice verbatim.
        val lockedFloor = configs.filter { it.locked }
            .mapNotNull { it.expiresAt }
            .maxOrNull()
        val requestedExpiry = options.expiresAt
        val effectiveExpiry = if (lockedFloor == null) {
            requestedExpiry
        } else if (requestedExpiry == null) {
            lockedFloor
        } else {
            maxOf(lockedFloor, requestedExpiry)
        }
        val salt = ByteArray(SALT_LEN).also { secureRandom.nextBytes(it) }
        val contentKey = ByteArray(KEY_LEN).also { secureRandom.nextBytes(it) }

        var flags = 0
        if (password != null) flags = flags or FLAG_PASSWORD
        if (normalizedRecipients.isNotEmpty()) flags = flags or FLAG_RECIPIENT
        if (effectiveExpiry != null) flags = flags or FLAG_EXPIRY

        val keyEntries = mutableListOf<KeyEntry>()

        if (password != null) {
            val wrapKey = derivePbkdf2Key(password, salt, PBKDF2_ITERATIONS)
            val keyNonce = ByteArray(NONCE_LEN).also { secureRandom.nextBytes(it) }
            val keyTagSalt = ByteArray(HASH_LEN)
            val keyAad = byteArrayOf(ENTRY_PASSWORD) + keyTagSalt
            val wrappedKey = gcmEncrypt(wrapKey, keyNonce, contentKey, keyAad)
            keyEntries += KeyEntry(ENTRY_PASSWORD, keyTagSalt, keyNonce, wrappedKey)
        }

        for (recipient in normalizedRecipients) {
            val auxHash = recipientAuxHash(recipient)
            val wrapKey = derivePbkdf2Key(recipient, salt, PBKDF2_ITERATIONS)
            val keyNonce = ByteArray(NONCE_LEN).also { secureRandom.nextBytes(it) }
            val keyAad = byteArrayOf(ENTRY_RECIPIENT) + auxHash
            val wrappedKey = gcmEncrypt(wrapKey, keyNonce, contentKey, keyAad)
            keyEntries += KeyEntry(ENTRY_RECIPIENT, auxHash, keyNonce, wrappedKey)
        }

        if (password == null && normalizedRecipients.isEmpty()) {
            val auxHash = ByteArray(HASH_LEN)
            val wrapKey = deriveOpenKey(salt)
            val keyNonce = ByteArray(NONCE_LEN).also { secureRandom.nextBytes(it) }
            val keyAad = byteArrayOf(ENTRY_OPEN) + auxHash
            val wrappedKey = gcmEncrypt(wrapKey, keyNonce, contentKey, keyAad)
            keyEntries += KeyEntry(ENTRY_OPEN, auxHash, keyNonce, wrappedKey)
        }

        // A locked file says nothing about itself. Its title, collection name,
        // config count and expiry used to sit in the header as plain JSON, so any
        // other app (or `strings`) could read them without the key. Locked files
        // now carry an empty metadata block; readers fall back to neutral values.
        //
        // The expiry is the one exception: it is a rule about the file itself,
        // not information about the configurations, and dropping it made every
        // locked export silently ignore the expiry the user chose.
        val metadata = if (options.locked) {
            RivoMetadata(title = "", createdAt = 0L, configCount = 0, expiresAt = effectiveExpiry, collectionName = null)
        } else {
            RivoMetadata(
                title = cleanTitle,
                createdAt = options.createdAt,
                configCount = configs.size,
                expiresAt = effectiveExpiry,
                collectionName = options.collectionName?.takeIf { it.isNotBlank() },
            )
        }
        val metadataBytes = json.encodeToString(metadata).toByteArray(Charsets.UTF_8)

        val headerOut = ByteArrayOutputStream()
        headerOut.write(MAGIC)
        headerOut.write(FORMAT_VERSION)
        headerOut.write(flags)
        headerOut.write(intToBytes(PBKDF2_ITERATIONS))
        headerOut.write(salt)
        headerOut.write(intToBytes(metadataBytes.size))
        headerOut.write(metadataBytes)
        headerOut.write(shortToBytes(keyEntries.size))
        for (entry in keyEntries) {
            headerOut.write(byteArrayOf(entry.type))
            headerOut.write(entry.auxHash)
            headerOut.write(entry.nonce)
            headerOut.write(intToBytes(entry.wrappedKey.size))
            headerOut.write(entry.wrappedKey)
        }
        val headerBytes = headerOut.toByteArray()

        val cleanMessage = options.message?.trim()?.takeIf { it.isNotEmpty() }
        val cleanLink = options.link?.trim()?.takeIf { it.isNotEmpty() }
        // A label with no link would reach the recipient as a button that goes
        // nowhere, so it is only written alongside one.
        val cleanLabel = options.linkLabel?.trim()?.takeIf { it.isNotEmpty() && cleanLink != null }
        // Only a rich document that actually decodes is written; a malformed
        // blob would otherwise reach every recipient. Re-encoded sanitized so
        // caps (span count, field lengths) hold on disk.
        val cleanMessageRich = options.messageRich
            ?.let { app.rivo.vpn.core.model.RichMessageCodec.decodeDocument(it) }
            ?.let { app.rivo.vpn.core.model.RichMessageCodec.encodeDocument(it) }
            ?.takeIf { cleanMessage != null }
        val payloadBytes = json.encodeToString(
            RivoPayload(
                schema = PAYLOAD_SCHEMA,
                configs = configs.map {
                    it.copy(
                        // Protocol is carried as-is (older readers ignore the
                        // extra keys and keep working for DNSTT payloads).
                        //
                        // `|| it.locked` is the important half: a locked config may
                        // never be re-exported as viewable, otherwise the export
                        // switch alone would decide whether the recipient can read
                        // the credentials. Locking can only be added here, never
                        // removed.
                        locked = it.locked || options.locked,
                        sourceMessage = null,
                        sourceLink = null,
                        sourceLinkLabel = null,
                        sourceMessageRich = null,
                    )
                },
                message = cleanMessage,
                link = cleanLink,
                linkLabel = cleanLabel,
                messageRich = cleanMessageRich,
                title = cleanTitle,
                proxies = proxies,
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
        deviceToken: String? = null,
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

        val entries = ArrayList<KeyEntry>(entryCount)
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
            entries += KeyEntry(type, hash, nonce, wk)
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

        val normalizedDeviceToken = deviceToken?.let { DeviceTokenCodec.normalize(it) }
        val deviceAuxHash = normalizedDeviceToken?.let { recipientAuxHash(it) }

        val matchingRecipient = if (deviceAuxHash != null) {
            entries.firstOrNull { it.type == ENTRY_RECIPIENT && it.auxHash.contentEquals(deviceAuxHash) }
        } else {
            null
        }
        val passwordEntry = entries.firstOrNull { it.type == ENTRY_PASSWORD }
        val openEntry = entries.firstOrNull { it.type == ENTRY_OPEN }

        var viaRecipient = false
        var viaPassword = false

        val contentKey: ByteArray = when {
            matchingRecipient != null -> {
                val wrapKey = derivePbkdf2Key(normalizedDeviceToken!!, salt, iterations)
                val aad = byteArrayOf(matchingRecipient.type) + matchingRecipient.auxHash
                val key = tryGcmDecrypt(wrapKey, matchingRecipient.nonce, matchingRecipient.wrappedKey, aad)
                    ?: return RivoReadResult.Tampered
                viaRecipient = true
                key
            }
            passwordEntry != null -> {
                if (password.isNullOrEmpty()) {
                    return RivoReadResult.PasswordRequired
                }
                val wrapKey = derivePbkdf2Key(password, salt, iterations)
                val aad = byteArrayOf(passwordEntry.type) + passwordEntry.auxHash
                val key = tryGcmDecrypt(wrapKey, passwordEntry.nonce, passwordEntry.wrappedKey, aad)
                    ?: return RivoReadResult.BadPassword
                viaPassword = true
                key
            }
            openEntry != null -> {
                val wrapKey = deriveOpenKey(salt)
                val aad = byteArrayOf(openEntry.type) + openEntry.auxHash
                tryGcmDecrypt(wrapKey, openEntry.nonce, openEntry.wrappedKey, aad)
                    ?: return RivoReadResult.Tampered
            }
            else -> return RivoReadResult.AccessDenied
        }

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

        val validConfigs = payload.configs
        for (cfg in validConfigs) {
            val validationErrors = if (cfg.protocol == VpnProtocol.DNSTT) {
                EngineValidator.validate(cfg)
            } else {
                ProtocolValidator.validate(cfg)
            }
            if (validationErrors.isNotEmpty()) {
                val label = cfg.name.ifBlank { "Unnamed" }
                return RivoReadResult.InvalidFile("Invalid configuration \"$label\": ${validationErrors.first()}")
            }
        }

        val fileMessage = payload.message?.trim()?.takeIf { it.isNotEmpty() }
        val fileLink = payload.link?.trim()?.takeIf { it.isNotEmpty() }
        val fileLinkLabel = payload.linkLabel?.trim()?.takeIf { it.isNotEmpty() }
        // Only a well-formed structured document is carried onward; anything
        // else degrades to the plain message text the recipient already sees.
        val fileMessageRich = payload.messageRich
            ?.let { app.rivo.vpn.core.model.RichMessageCodec.decodeDocument(it) }
            ?.let { app.rivo.vpn.core.model.RichMessageCodec.encodeDocument(it) }
            ?.takeIf { fileMessage != null }
        // The file's expiry becomes the config's own expiry, so the recipient's
        // list badge, details sheet and BestConfigFinder all see it. A config that
        // already carries an earlier expiry keeps the earlier one.
        val fileExpiry = metadata.expiresAt
        val attachedConfigs = validConfigs.map {
            it.copy(
                sourceMessage = fileMessage,
                sourceLink = fileLink,
                sourceLinkLabel = fileLinkLabel,
                sourceMessageRich = fileMessageRich,
                expiresAt = listOfNotNull(it.expiresAt, fileExpiry).minOrNull(),
            )
        }

        return RivoReadResult.Success(
            // A locked file carries no title in its plaintext header. The title
            // the sender typed travels inside the encrypted payload instead, so
            // the recipient sees the file name the sender chose. Only files
            // written before that existed fall back to the neutral placeholder.
            proxies = payload.proxies,
            title = if (payload.configs.any { it.locked }) {
                payload.title?.trim()?.takeIf { it.isNotEmpty() } ?: LOCKED_TITLE
            } else {
                metadata.title
            },
            configs = attachedConfigs,
            expiresAt = metadata.expiresAt,
            viaRecipient = viaRecipient,
            viaPassword = viaPassword,
            message = fileMessage,
            link = fileLink,
            linkLabel = fileLinkLabel,
            messageRich = fileMessageRich,
        )
    }

    fun recipientAuxHash(normalizedToken: String): ByteArray {
        return MessageDigest.getInstance("SHA-256")
            .digest("RIVO-RECIPIENT:$normalizedToken".toByteArray(Charsets.UTF_8))
    }

    private fun deriveOpenKey(salt: ByteArray): ByteArray {
        val prefix = "RIVO-OPEN:".toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(prefix + salt)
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
