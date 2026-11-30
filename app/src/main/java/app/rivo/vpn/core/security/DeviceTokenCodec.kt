package app.rivo.vpn.core.security

import android.content.Context
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object DeviceTokenCodec {
    private const val PURPOSE_KEY_PREFIX = "RIVO-DEVICE-TOKEN-KEY:"
    private const val TOKEN_MESSAGE = "RIVO-ACCESS-TOKEN"
    private const val TOKEN_PREFIX = "RIVO1-"
    private const val TOKEN_BYTE_LENGTH = 16
    private const val FINGERPRINT_BYTE_LENGTH = 8

    val VALID_TOKEN_REGEX = Regex("^RIVO1(-[0-9A-F]{4}){8}$")

    fun loadOrCreateToken(context: Context): String {
        val seed = CredentialCipher.loadOrCreateDeviceSeed(context)
        return deriveToken(seed)
    }

    fun deriveToken(seed: ByteArray): String {
        require(seed.isNotEmpty()) { "Device seed must not be empty" }
        val keyBytes = PURPOSE_KEY_PREFIX.toByteArray(Charsets.UTF_8) + seed
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(keyBytes, "HmacSHA256"))
        val digest = mac.doFinal(TOKEN_MESSAGE.toByteArray(Charsets.UTF_8))
        val tokenBytes = digest.copyOfRange(0, TOKEN_BYTE_LENGTH)

        val hex = StringBuilder(TOKEN_BYTE_LENGTH * 2)
        for (b in tokenBytes) {
            hex.append(String.format(Locale.US, "%02X", b.toInt() and 0xFF))
        }

        val groups = ArrayList<String>(8)
        for (i in 0 until hex.length step 4) {
            groups.add(hex.substring(i, i + 4))
        }
        return TOKEN_PREFIX + groups.joinToString("-")
    }

    fun normalize(input: String): String? {
        val cleaned = input.trim()
            .uppercase(Locale.US)
            .replace(Regex("[-\\s]+"), "-")
        return if (VALID_TOKEN_REGEX.matches(cleaned)) cleaned else null
    }

    fun fingerprint(token: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8))
        return digest.take(FINGERPRINT_BYTE_LENGTH)
            .joinToString(":") { b -> String.format(Locale.US, "%02X", b.toInt() and 0xFF) }
    }
}
