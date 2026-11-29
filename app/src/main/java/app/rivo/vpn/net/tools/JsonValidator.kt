package app.rivo.vpn.net.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

sealed class JsonValidationResult {
    data class Valid(
        val compactLength: Int,
        val prettyPrinted: String,
    ) : JsonValidationResult()

    data class Invalid(
        val line: Int,
        val column: Int,
        val offset: Int,
        val message: String,
    ) : JsonValidationResult()
}

object JsonValidator {
    private val prettyJson = Json { prettyPrint = true }
    private val compactJson = Json { prettyPrint = false }

    fun validate(raw: String): JsonValidationResult {
        val parser = StrictJsonParser(raw)
        return try {
            val element = parser.parseDocument()
            val compact = compactJson.encodeToString(JsonElement.serializer(), element)
            val pretty = prettyJson.encodeToString(JsonElement.serializer(), element)
            JsonValidationResult.Valid(
                compactLength = compact.length,
                prettyPrinted = pretty,
            )
        } catch (e: JsonParseError) {
            val (line, col) = lineColForOffset(raw, e.offset)
            JsonValidationResult.Invalid(
                line = line,
                column = col,
                offset = e.offset,
                message = e.message ?: "Syntax error",
            )
        }
    }

    fun lineColForOffset(input: String, offset: Int): Pair<Int, Int> {
        val clamped = offset.coerceIn(0, input.length)
        var line = 1
        var col = 1
        for (i in 0 until clamped) {
            if (input[i] == '\n') {
                line++
                col = 1
            } else {
                col++
            }
        }
        return line to col
    }

    private class JsonParseError(val offset: Int, message: String) : Exception(message)

    private class StrictJsonParser(private val s: String) {
        private var pos = 0

        fun parseDocument(): JsonElement {
            skipWhitespace()
            if (pos >= s.length) throw JsonParseError(pos, "Empty input")
            val value = parseValue()
            skipWhitespace()
            if (pos < s.length) {
                throw JsonParseError(pos, "Unexpected trailing character '${s[pos]}'")
            }
            return value
        }

        private fun parseValue(): JsonElement {
            skipWhitespace()
            if (pos >= s.length) throw JsonParseError(pos, "Unexpected end of JSON")
            return when (val c = s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonPrimitive(parseString())
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                '-', in '0'..'9' -> parseNumber()
                else -> throw JsonParseError(pos, "Unexpected character '$c'")
            }
        }

        private fun parseObject(): JsonObject {
            pos++ // '{'
            skipWhitespace()
            val map = linkedMapOf<String, JsonElement>()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return JsonObject(map)
            }
            while (true) {
                skipWhitespace()
                if (pos >= s.length || s[pos] != '"') {
                    throw JsonParseError(pos, "Expected string key in object")
                }
                val key = parseString()
                skipWhitespace()
                if (pos >= s.length || s[pos] != ':') {
                    throw JsonParseError(pos, "Expected ':' after object key")
                }
                pos++
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                if (pos >= s.length) throw JsonParseError(pos, "Unterminated object")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonObject(map)
                    }
                    else -> throw JsonParseError(pos, "Expected ',' or '}' in object, found '${s[pos]}'")
                }
            }
        }

        private fun parseArray(): JsonArray {
            pos++ // '['
            skipWhitespace()
            val list = mutableListOf<JsonElement>()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return JsonArray(list)
            }
            while (true) {
                list += parseValue()
                skipWhitespace()
                if (pos >= s.length) throw JsonParseError(pos, "Unterminated array")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonArray(list)
                    }
                    else -> throw JsonParseError(pos, "Expected ',' or ']' in array, found '${s[pos]}'")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c < ' ' -> throw JsonParseError(pos - 1, "Unescaped control character in string")
                    c == '\\' -> {
                        if (pos >= s.length) throw JsonParseError(pos, "Unterminated escape sequence")
                        when (val esc = s[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) throw JsonParseError(pos, "Incomplete unicode escape")
                                val hex = s.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw JsonParseError(pos, "Invalid unicode escape '\\u$hex'")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw JsonParseError(pos - 1, "Invalid escape sequence '\\$esc'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw JsonParseError(pos, "Unterminated string literal")
        }

        private fun parseBoolean(): JsonPrimitive {
            return if (s.startsWith("true", pos)) {
                pos += 4
                JsonPrimitive(true)
            } else if (s.startsWith("false", pos)) {
                pos += 5
                JsonPrimitive(false)
            } else {
                throw JsonParseError(pos, "Invalid boolean literal")
            }
        }

        private fun parseNull(): JsonNull {
            return if (s.startsWith("null", pos)) {
                pos += 4
                JsonNull
            } else {
                throw JsonParseError(pos, "Invalid null literal")
            }
        }

        private fun parseNumber(): JsonPrimitive {
            val start = pos
            if (s[pos] == '-') pos++
            if (pos >= s.length) throw JsonParseError(pos, "Incomplete number")
            if (s[pos] == '0') {
                pos++
            } else if (s[pos] in '1'..'9') {
                while (pos < s.length && s[pos] in '0'..'9') pos++
            } else {
                throw JsonParseError(pos, "Invalid number syntax")
            }
            var isFloat = false
            if (pos < s.length && s[pos] == '.') {
                isFloat = true
                pos++
                if (pos >= s.length || s[pos] !in '0'..'9') {
                    throw JsonParseError(pos, "Expected digit after decimal point")
                }
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                if (pos >= s.length || s[pos] !in '0'..'9') {
                    throw JsonParseError(pos, "Expected exponent digits")
                }
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            val raw = s.substring(start, pos)
            return if (isFloat) {
                JsonPrimitive(raw.toDouble())
            } else {
                val l = raw.toLongOrNull()
                if (l != null) JsonPrimitive(l) else JsonPrimitive(raw.toDouble())
            }
        }

        private fun skipWhitespace() {
            while (pos < s.length && s[pos] in charArrayOf(' ', '\t', '\r', '\n')) {
                pos++
            }
        }
    }
}
