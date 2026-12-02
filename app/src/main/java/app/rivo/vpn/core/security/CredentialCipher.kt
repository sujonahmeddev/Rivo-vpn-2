package app.rivo.vpn.core.security

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts stored credentials (passwords, private keys, UUIDs, raw configs).
 *
 * Two eras exist and both must keep working:
 *
 *  * **Legacy** — key = SHA-256("RIVO-CREDENTIAL-KEY:" + seed file). This is what
 *    every database written before 1.1.17 contains. It must always be readable,
 *    or upgrading would lose the user's configurations.
 *  * **Keystore** — key = SHA-256("RIVO-CREDENTIAL-KEY:" + seed file + Keystore
 *    secret). The Keystore secret cannot be copied out of the device, so copying
 *    the data folder alone is no longer enough to read the database.
 *
 * New writes always use the Keystore era when the device supports it; reads try
 * the Keystore era and fall back to legacy. [CredentialMigrator] rewrites the old
 * rows once, atomically.
 */
class CredentialCipher(
    seed: ByteArray,
    private val keystoreSecret: ByteArray? = null,
) {
    private val legacyKey: SecretKeySpec = deriveKey(seed)
    private val keystoreKey: SecretKeySpec? = keystoreSecret?.let { deriveKey(seed + it) }
    private val random = SecureRandom()

    /** Prefix marking a Keystore-era value. Values without it are legacy. */
    private val activeKey: SecretKeySpec? get() = keystoreKey ?: legacyKey

    val usesKeystore: Boolean get() = keystoreKey != null

    fun encrypt(plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        val key = activeKey ?: return ""
        val iv = ByteArray(IV_LEN)
        random.nextBytes(iv)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ct, 0, combined, iv.size, ct.size)
        val encoded = Base64Compat.encode(combined)
        // Only tag Keystore-era values: a legacy build must still read anything
        // it wrote, and an untagged value must stay untagged.
        return if (keystoreKey != null) KEYSTORE_PREFIX + encoded else encoded
    }

    fun decrypt(encoded: String): String {
        if (encoded.isEmpty()) return ""
        val isKeystoreEra = encoded.startsWith(KEYSTORE_PREFIX)
        val body = if (isKeystoreEra) encoded.substring(KEYSTORE_PREFIX.length) else encoded
        val ordered = when {
            isKeystoreEra -> listOfNotNull(keystoreKey, legacyKey)
            // Untagged values are legacy, but trying the Keystore key first costs
            // one failed AES init and keeps a half-migrated database readable.
            else -> listOfNotNull(keystoreKey, legacyKey)
        }
        for (key in ordered) {
            decryptWith(body, key)?.let { return it }
        }
        return ""
    }

    /** True when [stored] is still encrypted with the legacy key. */
    fun needsMigration(stored: String): Boolean {
        if (stored.isEmpty() || keystoreKey == null) return false
        return !stored.startsWith(KEYSTORE_PREFIX)
    }

    fun canMigrate(): Boolean = keystoreKey != null

    private fun decryptWith(body: String, key: SecretKeySpec): String? {
        return runCatching {
            val raw = Base64Compat.decode(body)
            if (raw.size <= IV_LEN + 16) return@runCatching null
            val iv = raw.copyOfRange(0, IV_LEN)
            val ct = raw.copyOfRange(IV_LEN, raw.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun deriveKey(material: ByteArray): SecretKeySpec {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("RIVO-CREDENTIAL-KEY:".toByteArray(Charsets.UTF_8) + material)
        return SecretKeySpec(digest, "AES")
    }

    companion object {
        private const val IV_LEN = 12
        private const val TAG_BITS = 128
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val SEED_FILE_NAME = "rivo_device_seed.bin"
        private const val WRAP_FILE_NAME = "rivo_keystore_secret.bin"

        /** Marks a value encrypted with the Keystore-backed key. */
        const val KEYSTORE_PREFIX = "v2:"

        /** Legacy seed file. Never deleted: it is half of the new key. */
        @Synchronized
        fun loadOrCreateDeviceSeed(context: android.content.Context): ByteArray {
            val file = java.io.File(context.filesDir, SEED_FILE_NAME)
            if (file.exists()) {
                val existing = runCatching { file.readBytes() }.getOrNull()
                if (existing != null && existing.size == 32) {
                    return existing
                }
            }
            val seed = ByteArray(32)
            SecureRandom().nextBytes(seed)
            file.writeBytes(seed)
            return seed
        }

        /**
         * The random half of the key that the Keystore wraps.
         *
         * Storing it wrapped means the plaintext never touches the filesystem:
         * the file is useless without the chip. Returns `null` when the Keystore
         * is unavailable, in which case the legacy scheme is used unchanged.
         */
        @Synchronized
        fun loadOrCreateKeystoreSecret(context: android.content.Context): ByteArray? {
            if (!KeystoreSecret.isSupported) return null
            val file = java.io.File(context.filesDir, WRAP_FILE_NAME)

            if (file.exists()) {
                val wrapped = runCatching { file.readBytes() }.getOrNull()
                if (wrapped != null) {
                    KeystoreSecret.unwrap(wrapped)?.let { return it }
                }
                // Unreadable (Keystore wiped, or restored from another device).
                // Falling back keeps the app usable; the caller reports it.
                return null
            }

            val secret = ByteArray(32)
            SecureRandom().nextBytes(secret)
            val wrapped = KeystoreSecret.wrap(secret) ?: return null
            file.writeBytes(wrapped)
            return secret
        }

        /** True when the Keystore half of the key is present and usable. */
        fun isKeystoreBacked(context: android.content.Context): Boolean {
            if (!KeystoreSecret.isSupported) return false
            val file = java.io.File(context.filesDir, WRAP_FILE_NAME)
            if (!file.exists()) return false
            val wrapped = runCatching { file.readBytes() }.getOrNull() ?: return false
            return KeystoreSecret.unwrap(wrapped) != null
        }
    }
}

internal object Base64Compat {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val DECODE_TABLE = IntArray(256) { -1 }.apply {
        ALPHABET.forEachIndexed { i, c -> this[c.code] = i }
    }

    fun encode(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val out = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val b1 = if (i + 1 < data.size) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < data.size) data[i + 2].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(ALPHABET[(triple ushr 18) and 0x3F])
            out.append(ALPHABET[(triple ushr 12) and 0x3F])
            out.append(if (i + 1 < data.size) ALPHABET[(triple ushr 6) and 0x3F] else '=')
            out.append(if (i + 2 < data.size) ALPHABET[triple and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    fun decode(input: String): ByteArray {
        val clean = input.filterNot { it.isWhitespace() }
        if (clean.isEmpty()) return ByteArray(0)
        val padding = when {
            clean.endsWith("==") -> 2
            clean.endsWith("=") -> 1
            else -> 0
        }
        val out = ByteArray((clean.length / 4) * 3 - padding)
        var outIdx = 0
        var i = 0
        while (i < clean.length) {
            val c0 = DECODE_TABLE[clean[i].code]
            val c1 = DECODE_TABLE[clean[i + 1].code]
            val c2 = if (clean[i + 2] == '=') 0 else DECODE_TABLE[clean[i + 2].code]
            val c3 = if (clean[i + 3] == '=') 0 else DECODE_TABLE[clean[i + 3].code]
            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            if (outIdx < out.size) out[outIdx++] = ((triple ushr 16) and 0xFF).toByte()
            if (outIdx < out.size) out[outIdx++] = ((triple ushr 8) and 0xFF).toByte()
            if (outIdx < out.size) out[outIdx++] = (triple and 0xFF).toByte()
            i += 4
        }
        return out
    }
}
