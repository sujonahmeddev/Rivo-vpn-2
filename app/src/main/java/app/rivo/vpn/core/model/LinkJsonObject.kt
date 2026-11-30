package app.rivo.vpn.core.model

/**
 * Minimal JSON object reader used by the share-link codec for `vmess://`
 * payloads and for reading `protocolData` blobs that were produced elsewhere.
 *
 * It is deliberately dependency-free: the share-link codec has to work in
 * plain JVM unit tests as well as on device, without pulling in the
 * serialization runtime for a handful of string fields.
 */
class LinkJsonObject private constructor(val fields: Map<String, String>) {

    fun string(key: String): String = fields[key] ?: ""

    fun intOrNull(key: String): Int? = fields[key]?.toIntOrNull()

    companion object {
        /** Parses a flat JSON object into string values; `null` when not an object. */
        fun parse(raw: String): LinkJsonObject? {
            val value = runCatching { Parser(raw).parseValue() }.getOrNull()
            val map = value as? Map<*, *> ?: return null
            return LinkJsonObject(normalize(map))
        }

        private fun normalize(map: Map<*, *>): Map<String, String> {
            val out = linkedMapOf<String, String>()
            for ((k, v) in map) {
                val key = k as? String ?: continue
                out[key] = when (v) {
                    null -> ""
                    is String -> v
                    is Boolean -> v.toString()
                    is Double -> if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()
                    is Number -> v.toString()
                    else -> v.toString()
                }
            }
            return out
        }

        /** Serialises a flat string map with stable key order. */
        fun write(values: Map<String, String>): String {
            return values.entries.joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
                "${quote(k)}:${quote(v)}"
            }
        }

        fun quote(value: String): String {
            val sb = StringBuilder("\"")
            for (ch in value) {
                when (ch) {
                    '\\' -> sb.append("\\\\")
                    '"' -> sb.append("\\\"")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> if (ch < ' ') sb.append(String.format("\\u%04x", ch.code)) else sb.append(ch)
                }
            }
            return sb.append('"').toString()
        }
    }

    private class Parser(private val s: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= s.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val c = s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> if (c == '-' || c.isDigit()) parseNumber() else throw IllegalArgumentException(
                    "Unexpected character '$c' in JSON"
                )
            }
        }

        private fun skipWhitespace() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun expect(literal: String) {
            if (!s.startsWith(literal, pos)) throw IllegalArgumentException("Expected $literal")
            pos += literal.length
        }

        private fun parseObject(): Map<String, Any?> {
            val out = linkedMapOf<String, Any?>()
            pos++
            skipWhitespace()
            if (pos < s.length && s[pos] == '}') { pos++; return out }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                if (pos >= s.length || s[pos] != ':') throw IllegalArgumentException("Expected ':' in JSON object")
                pos++
                out[key] = parseValue()
                skipWhitespace()
                if (pos >= s.length) throw IllegalArgumentException("Unterminated JSON object")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return out }
                    else -> throw IllegalArgumentException("Expected ',' or '}' in JSON object")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            val out = mutableListOf<Any?>()
            pos++
            skipWhitespace()
            if (pos < s.length && s[pos] == ']') { pos++; return out }
            while (true) {
                out += parseValue()
                skipWhitespace()
                if (pos >= s.length) throw IllegalArgumentException("Unterminated JSON array")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return out }
                    else -> throw IllegalArgumentException("Expected ',' or ']' in JSON array")
                }
            }
        }

        private fun parseString(): String {
            if (pos >= s.length || s[pos] != '"') throw IllegalArgumentException("Expected string")
            pos++
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos]
                when (c) {
                    '"' -> { pos++; return sb.toString() }
                    '\\' -> {
                        pos++
                        if (pos >= s.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = s[pos]) {
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> {
                                val hex = s.substring(pos + 1, minOf(pos + 5, s.length))
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                        pos++
                    }
                    else -> { sb.append(c); pos++ }
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseNumber(): Any {
            val start = pos
            if (pos < s.length && s[pos] == '-') pos++
            while (pos < s.length &&
                (s[pos].isDigit() || s[pos] == '.' || s[pos] == 'e' || s[pos] == 'E' || s[pos] == '+' || s[pos] == '-')
            ) {
                pos++
            }
            val text = s.substring(start, pos)
            return text.toDoubleOrNull() ?: throw IllegalArgumentException("Invalid number '$text'")
        }
    }
}
