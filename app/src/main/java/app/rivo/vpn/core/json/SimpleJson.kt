package app.rivo.vpn.core.json

/**
 * Small, dependency-free JSON tree used for two jobs:
 *
 *  1. generating the sing-box configuration document at connect time, and
 *  2. parsing it back for validation (including user-supplied RAW configs).
 *
 * It is intentionally plain Kotlin (no kotlinx.serialization, no
 * `org.json`) so the generators and validators can be exercised in ordinary
 * JVM unit tests without an Android runtime.
 */
sealed class JsonNode {

    data class Obj(val fields: LinkedHashMap<String, JsonNode> = LinkedHashMap()) : JsonNode() {
        operator fun get(key: String): JsonNode? = fields[key]
        fun str(key: String): String? = (fields[key] as? Str)?.value
        fun int(key: String): Int? = (fields[key] as? Num)?.let { it.value.toInt() }
        fun long(key: String): Long? = (fields[key] as? Num)?.let { it.value.toLong() }
        fun bool(key: String): Boolean? = (fields[key] as? Bool)?.value
        fun obj(key: String): Obj? = fields[key] as? Obj
        fun arr(key: String): Arr? = fields[key] as? Arr
        fun has(key: String): Boolean = fields.containsKey(key)
        fun with(key: String, value: JsonNode): Obj = Obj(LinkedHashMap(fields).apply { put(key, value) })
        fun without(key: String): Obj = Obj(LinkedHashMap(fields).apply { remove(key) })
    }

    data class Arr(val items: MutableList<JsonNode> = mutableListOf()) : JsonNode() {
        val size: Int get() = items.size
        operator fun get(index: Int): JsonNode = items[index]
    }

    data class Str(val value: String) : JsonNode()

    /** Numbers keep their original literal so round-trips stay lossless. */
    data class Num(val literal: String) : JsonNode() {
        val value: Double get() = literal.toDoubleOrNull() ?: 0.0
    }

    data class Bool(val value: Boolean) : JsonNode()

    data object Null : JsonNode()
}

class JsonParseException(
    message: String,
    val offset: Int,
) : Exception(message)

object SimpleJson {

    private class Parser(private val s: String) {
        private var pos = 0

        fun parseDocument(): JsonNode {
            skipWhitespace()
            if (pos >= s.length) throw JsonParseException("Empty JSON document", 0)
            val value = parseValue()
            skipWhitespace()
            if (pos < s.length) {
                throw JsonParseException("Unexpected trailing character '${s[pos]}'", pos)
            }
            return value
        }

        private fun skipWhitespace() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun parseValue(): JsonNode {
            skipWhitespace()
            if (pos >= s.length) throw JsonParseException("Unexpected end of input", pos)
            return when (val c = s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonNode.Str(parseString())
                't' -> { expect("true"); JsonNode.Bool(true) }
                'f' -> { expect("false"); JsonNode.Bool(false) }
                'n' -> { expect("null"); JsonNode.Null }
                else -> if (c == '-' || c.isDigit()) parseNumber() else {
                    throw JsonParseException("Unexpected character '$c'", pos)
                }
            }
        }

        private fun expect(literal: String) {
            if (!s.startsWith(literal, pos)) throw JsonParseException("Expected $literal", pos)
            pos += literal.length
        }

        private fun parseObject(): JsonNode.Obj {
            val out = LinkedHashMap<String, JsonNode>()
            pos++
            skipWhitespace()
            if (pos < s.length && s[pos] == '}') { pos++; return JsonNode.Obj(out) }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                if (pos >= s.length || s[pos] != ':') throw JsonParseException("Expected ':'", pos)
                pos++
                out[key] = parseValue()
                skipWhitespace()
                if (pos >= s.length) throw JsonParseException("Unterminated object", pos)
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return JsonNode.Obj(out) }
                    else -> throw JsonParseException("Expected ',' or '}'", pos)
                }
            }
        }

        private fun parseArray(): JsonNode.Arr {
            val out = mutableListOf<JsonNode>()
            pos++
            skipWhitespace()
            if (pos < s.length && s[pos] == ']') { pos++; return JsonNode.Arr(out) }
            while (true) {
                out += parseValue()
                skipWhitespace()
                if (pos >= s.length) throw JsonParseException("Unterminated array", pos)
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return JsonNode.Arr(out) }
                    else -> throw JsonParseException("Expected ',' or ']'", pos)
                }
            }
        }

        private fun parseString(): String {
            if (pos >= s.length || s[pos] != '"') throw JsonParseException("Expected string", pos)
            pos++
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos]
                when {
                    c == '"' -> { pos++; return sb.toString() }
                    c == '\\' -> {
                        pos++
                        if (pos >= s.length) throw JsonParseException("Unterminated escape", pos)
                        when (val esc = s[pos]) {
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> {
                                val end = minOf(pos + 5, s.length)
                                if (end - pos < 5) throw JsonParseException("Truncated \\u escape", pos)
                                val code = s.substring(pos + 1, end).toIntOrNull(16)
                                    ?: throw JsonParseException("Invalid \\u escape", pos)
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                        pos++
                    }
                    else -> { sb.append(c); pos++ }
                }
            }
            throw JsonParseException("Unterminated string", pos)
        }

        private fun parseNumber(): JsonNode.Num {
            val start = pos
            if (pos < s.length && s[pos] == '-') pos++
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.' || s[pos] == 'e' ||
                    s[pos] == 'E' || s[pos] == '+' || s[pos] == '-')
            ) {
                pos++
            }
            val literal = s.substring(start, pos)
            if (literal.toDoubleOrNull() == null) throw JsonParseException("Invalid number '$literal'", start)
            return JsonNode.Num(literal)
        }
    }

    fun parse(raw: String): JsonNode = Parser(raw).parseDocument()

    fun parseOrNull(raw: String): JsonNode? = runCatching { parse(raw) }.getOrNull()

    fun write(node: JsonNode, pretty: Boolean = false): String {
        val sb = StringBuilder()
        writeNode(node, sb, pretty, 0)
        return sb.toString()
    }

    private fun indent(sb: StringBuilder, depth: Int, pretty: Boolean) {
        if (!pretty) return
        sb.append('\n')
        repeat(depth) { sb.append("  ") }
    }

    private fun writeNode(node: JsonNode, sb: StringBuilder, pretty: Boolean, depth: Int) {
        when (node) {
            is JsonNode.Obj -> {
                if (node.fields.isEmpty()) { sb.append("{}"); return }
                sb.append('{')
                var first = true
                for ((key, value) in node.fields) {
                    if (!first) sb.append(',')
                    first = false
                    indent(sb, depth + 1, pretty)
                    sb.append(quote(key)).append(':')
                    if (pretty) sb.append(' ')
                    writeNode(value, sb, pretty, depth + 1)
                }
                indent(sb, depth, pretty)
                sb.append('}')
            }
            is JsonNode.Arr -> {
                if (node.items.isEmpty()) { sb.append("[]"); return }
                sb.append('[')
                var first = true
                for (item in node.items) {
                    if (!first) sb.append(',')
                    first = false
                    indent(sb, depth + 1, pretty)
                    writeNode(item, sb, pretty, depth + 1)
                }
                indent(sb, depth, pretty)
                sb.append(']')
            }
            is JsonNode.Str -> sb.append(quote(node.value))
            is JsonNode.Num -> sb.append(node.literal)
            is JsonNode.Bool -> sb.append(if (node.value) "true" else "false")
            JsonNode.Null -> sb.append("null")
        }
    }

    fun quote(value: String): String {
        val sb = StringBuilder("\"")
        for (ch in value) {
            when {
                ch == '\\' -> sb.append("\\\\")
                ch == '"' -> sb.append("\\\"")
                ch == '\n' -> sb.append("\\n")
                ch == '\r' -> sb.append("\\r")
                ch == '\t' -> sb.append("\\t")
                ch < ' ' -> sb.append(String.format("\\u%04x", ch.code))
                else -> sb.append(ch)
            }
        }
        return sb.append('"').toString()
    }

    // ------------------------------------------------------------------
    // Builders
    // ------------------------------------------------------------------

    fun obj(vararg pairs: Pair<String, JsonNode?>): JsonNode.Obj {
        val map = LinkedHashMap<String, JsonNode>()
        for ((key, value) in pairs) {
            if (value != null) map[key] = value
        }
        return JsonNode.Obj(map)
    }

    fun arr(vararg items: JsonNode?): JsonNode.Arr =
        JsonNode.Arr(items.filterNotNull().toMutableList())

    fun arrOf(items: List<JsonNode?>): JsonNode.Arr =
        JsonNode.Arr(items.filterNotNull().toMutableList())

    fun str(value: String): JsonNode.Str = JsonNode.Str(value)

    fun num(value: Int): JsonNode.Num = JsonNode.Num(value.toString())

    fun num(value: Long): JsonNode.Num = JsonNode.Num(value.toString())

    fun num(value: Double): JsonNode.Num = JsonNode.Num(
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
    )

    fun bool(value: Boolean): JsonNode.Bool = JsonNode.Bool(value)

    /** Adds [value] only when it is non-blank; keeps generated configs tidy. */
    fun JsonNode.Obj.putIfNotBlank(key: String, value: String?): JsonNode.Obj {
        val text = value ?: return this
        if (text.isBlank()) return this
        return with(key, JsonNode.Str(text))
    }

    fun JsonNode.Obj.putIf(key: String, value: JsonNode?): JsonNode.Obj =
        if (value == null) this else with(key, value)
}
