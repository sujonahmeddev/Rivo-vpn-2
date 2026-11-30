package app.rivo.vpn.core.util

/**
 * Base64 encoder/decoder implemented in pure Kotlin.
 *
 * `java.util.Base64` requires API 26 while this app supports API 23
 * (Android 6.0), and `android.util.Base64` is not available in JVM unit tests.
 * This codec is used by the share-link parser and the QR codec so both paths
 * behave identically on device and in Robolectric/JVM tests.
 */
object Base64Codec {

    private const val STANDARD =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    private val decodeTable: IntArray = IntArray(128) { -1 }.also { table ->
        for (i in STANDARD.indices) table[STANDARD[i].code] = i
        // URL-safe alphabet
        table['-'.code] = 62
        table['_'.code] = 63
    }

    fun encode(value: ByteArray): String = encodeInternal(value, urlSafe = false)

    fun encodeUrlSafe(value: ByteArray): String = encodeInternal(value, urlSafe = true)

    private fun encodeInternal(value: ByteArray, urlSafe: Boolean): String {
        if (value.isEmpty()) return ""
        val sb = StringBuilder((value.size + 2) / 3 * 4)
        var i = 0
        while (i + 2 < value.size) {
            val n = ((value[i].toInt() and 0xFF) shl 16) or
                ((value[i + 1].toInt() and 0xFF) shl 8) or
                (value[i + 2].toInt() and 0xFF)
            sb.append(STANDARD[(n ushr 18) and 0x3F])
            sb.append(STANDARD[(n ushr 12) and 0x3F])
            sb.append(STANDARD[(n ushr 6) and 0x3F])
            sb.append(STANDARD[n and 0x3F])
            i += 3
        }
        when (value.size - i) {
            1 -> {
                val n = (value[i].toInt() and 0xFF) shl 16
                sb.append(STANDARD[(n ushr 18) and 0x3F])
                sb.append(STANDARD[(n ushr 12) and 0x3F])
                sb.append("==")
            }
            2 -> {
                val n = ((value[i].toInt() and 0xFF) shl 16) or ((value[i + 1].toInt() and 0xFF) shl 8)
                sb.append(STANDARD[(n ushr 18) and 0x3F])
                sb.append(STANDARD[(n ushr 12) and 0x3F])
                sb.append(STANDARD[(n ushr 6) and 0x3F])
                sb.append('=')
            }
        }
        val out = sb.toString()
        return if (!urlSafe) out else out.replace('+', '-').replace('/', '_')
    }

    fun encodeToStringUtf8(value: String): String = encode(value.toByteArray(Charsets.UTF_8))

    /**
     * Decodes standard or URL-safe input, tolerating missing padding and
     * embedded whitespace. Returns `null` when the input is not valid base64.
     */
    fun decodeOrNull(raw: String): ByteArray? {
        val cleaned = raw.filterNot { it.isWhitespace() }
        if (cleaned.isEmpty()) return ByteArray(0)
        val sb = StringBuilder(cleaned.length)
        for (ch in cleaned) {
            when (ch) {
                '=' -> {} // padding ignored, recomputed from length
                else -> sb.append(ch)
            }
        }
        val body = sb.toString()
        if (body.isEmpty()) return ByteArray(0)
        if (body.length % 4 == 1) return null

        val out = ByteArray(body.length * 3 / 4)
        var outIdx = 0
        var i = 0
        while (i < body.length) {
            val c0 = decodeChar(body, i) ?: return null
            val c1 = decodeChar(body, i + 1) ?: return null
            val c2 = if (i + 2 < body.length) decodeChar(body, i + 2) ?: return null else -1
            val c3 = if (i + 3 < body.length) decodeChar(body, i + 3) ?: return null else -1

            val n = (c0 shl 18) or (c1 shl 12) or
                ((if (c2 >= 0) c2 else 0) shl 6) or
                (if (c3 >= 0) c3 else 0)

            out[outIdx++] = ((n ushr 16) and 0xFF).toByte()
            if (c2 >= 0) out[outIdx++] = ((n ushr 8) and 0xFF).toByte()
            if (c3 >= 0) out[outIdx++] = (n and 0xFF).toByte()
            i += 4
        }
        return if (outIdx == out.size) out else out.copyOf(outIdx)
    }

    fun decodeToStringOrNull(raw: String): String? =
        decodeOrNull(raw)?.toString(Charsets.UTF_8)

    private fun decodeChar(input: String, index: Int): Int? {
        val ch = input[index]
        val code = ch.code
        if (code >= 128) return null
        val value = decodeTable[code]
        return if (value < 0) null else value
    }
}
