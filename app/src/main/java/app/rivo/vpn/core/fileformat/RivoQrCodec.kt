package app.rivo.vpn.core.fileformat

import java.io.ByteArrayOutputStream

object RivoQrCodec {
    const val CHUNK_PREFIX = "RIVOQR"
    const val MAX_SINGLE_QR_CHARS = 950
    const val DEFAULT_CHUNK_SIZE = 850
    private val chunkHeaderRegex = Regex("""^RIVOQR\s+(\d+)/(\d+)\s+([A-Za-z0-9+/=]+)$""")
    private val pureBase64Regex = Regex("""^[A-Za-z0-9+/]{8,}={0,2}$""")

    fun encodeToQrPayloads(
        bytes: ByteArray,
        maxSingleChars: Int = MAX_SINGLE_QR_CHARS,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
    ): List<String> {
        require(bytes.isNotEmpty()) { "Payload must not be empty" }
        require(chunkSize in 64..1000) { "Chunk size must be between 64 and 1000" }
        val encoded = encodeBase64(bytes)
        if (encoded.length <= maxSingleChars) {
            return listOf(encoded)
        }
        val parts = encoded.chunked(chunkSize)
        val total = parts.size
        return parts.mapIndexed { idx, chunk ->
            "$CHUNK_PREFIX ${idx + 1}/$total $chunk"
        }
    }

    fun tryDecodeSingleBase64(raw: String): ByteArray? {
        val clean = raw.trim()
        if (clean.isEmpty() || clean.length % 4 != 0 || !pureBase64Regex.matches(clean)) {
            return null
        }
        return decodeBase64(clean)?.takeIf { it.isNotEmpty() }
    }

    data class ParsedChunk(
        val index: Int,
        val total: Int,
        val data: String,
    )

    fun parseChunk(raw: String): ParsedChunk? {
        val clean = raw.trim()
        val m = chunkHeaderRegex.matchEntire(clean) ?: return null
        val index = m.groupValues[1].toIntOrNull() ?: return null
        val total = m.groupValues[2].toIntOrNull() ?: return null
        val data = m.groupValues[3]
        if (total !in 1..500 || index !in 1..total || data.isEmpty()) return null
        return ParsedChunk(index = index, total = total, data = data)
    }

    fun encodeBase64(bytes: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val out = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(alphabet[(triple ushr 18) and 0x3F])
            out.append(alphabet[(triple ushr 12) and 0x3F])
            out.append(if (i + 1 < bytes.size) alphabet[(triple ushr 6) and 0x3F] else '=')
            out.append(if (i + 2 < bytes.size) alphabet[triple and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    fun decodeBase64(input: String): ByteArray? {
        val clean = input.trim()
        if (clean.isEmpty() || clean.length % 4 != 0) return null
        val out = ByteArrayOutputStream((clean.length / 4) * 3)
        var i = 0
        while (i < clean.length) {
            val c0 = decodeChar(clean[i])
            val c1 = decodeChar(clean[i + 1])
            val ch2 = clean[i + 2]
            val ch3 = clean[i + 3]
            if (c0 < 0 || c1 < 0) return null
            if (ch2 == '=') {
                if (ch3 != '=' || i + 4 != clean.length) return null
                val b0 = (c0 shl 2) or (c1 ushr 4)
                out.write(b0)
            } else {
                val c2 = decodeChar(ch2)
                if (c2 < 0) return null
                if (ch3 == '=') {
                    if (i + 4 != clean.length) return null
                    val triple = (c0 shl 12) or (c1 shl 6) or c2
                    out.write((triple ushr 10) and 0xFF)
                    out.write((triple ushr 2) and 0xFF)
                } else {
                    val c3 = decodeChar(ch3)
                    if (c3 < 0) return null
                    val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
                    out.write((triple ushr 16) and 0xFF)
                    out.write((triple ushr 8) and 0xFF)
                    out.write(triple and 0xFF)
                }
            }
            i += 4
        }
        return out.toByteArray()
    }

    private fun decodeChar(c: Char): Int = when (c) {
        in 'A'..'Z' -> c.code - 'A'.code
        in 'a'..'z' -> c.code - 'a'.code + 26
        in '0'..'9' -> c.code - '0'.code + 52
        '+' -> 62
        '/' -> 63
        else -> -1
    }
}

sealed class QrScanOutcome {
    data class Progress(
        val collected: Int,
        val total: Int,
        val lastIndex: Int,
    ) : QrScanOutcome()

    data class Complete(val bytes: ByteArray) : QrScanOutcome()
    data object Ignored : QrScanOutcome()
}

class RivoQrAssembler {
    private var expectedTotal: Int = 0
    private val chunks = linkedMapOf<Int, String>()

    @Synchronized
    fun reset() {
        expectedTotal = 0
        chunks.clear()
    }

    @Synchronized
    fun accept(raw: String): QrScanOutcome {
        val parsed = RivoQrCodec.parseChunk(raw)
        if (parsed != null) {
            if (expectedTotal != parsed.total) {
                expectedTotal = parsed.total
                chunks.clear()
            }
            chunks[parsed.index] = parsed.data
            if (chunks.size == expectedTotal) {
                val joined = buildString {
                    for (idx in 1..expectedTotal) {
                        append(chunks[idx] ?: return@buildString)
                    }
                }
                val bytes = RivoQrCodec.decodeBase64(joined)
                reset()
                return if (bytes != null && bytes.isNotEmpty()) {
                    QrScanOutcome.Complete(bytes)
                } else {
                    QrScanOutcome.Ignored
                }
            }
            return QrScanOutcome.Progress(
                collected = chunks.size,
                total = expectedTotal,
                lastIndex = parsed.index,
            )
        }

        val single = RivoQrCodec.tryDecodeSingleBase64(raw) ?: return QrScanOutcome.Ignored
        reset()
        return QrScanOutcome.Complete(single)
    }
}
