package app.rivo.vpn.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The versioned, structured model behind the saved-message library.
 *
 * Why not plain text: a message with bold words, a highlighted date and a link
 * is not a string — dropping the span list loses exactly the part the sender
 * spent time choosing. Everything above the surface (the editor, the preview,
 * the recipient's card, the `.rivo` payload) serialises through this one model
 * so nothing is stored twice and nothing can drift.
 *
 * Format rules that make it safe to keep forever:
 *
 *  * [MessageDocument.version] is the format version of the *document*. New
 *    readers bump it and keep a decode path for every older value; readers that
 *    meet a newer version skip the item instead of mangling it (see
 *    [RichMessageCodec.decodeSavedMessages]).
 *  * [MessageSpan] offsets are UTF-16 code-unit offsets into [MessageDocument.text],
 *    the same unit Android's `String`, Compose's `TextRange` and the clipboard all
 *    use, so no conversion layer can silently shift a styled run.
 *  * Paragraph-level formatting (alignment, list membership) is stored as spans
 *    covering the paragraph's own range — never inside the newline that ends it.
 */
object MessageStyle {
    const val BOLD = "bold"
    const val ITALIC = "italic"
    const val UNDERLINE = "underline"
    const val STRIKE = "strike"
    /** Value: ARGB hex, e.g. "FFFFEE58". */
    const val HIGHLIGHT = "highlight"
    /** Value: ARGB hex. */
    const val COLOR = "color"
    /** Value: size in sp as a plain integer string, e.g. "18". */
    const val SIZE = "size"
    /** Value: the URL (http/https). */
    const val LINK = "link"
    /** Paragraph span. Value: left | center | right | justify. */
    const val ALIGN = "align"
    /** Paragraph span. Value: bullet | number. */
    const val LIST = "list"

    /** Styles that cover a character range. */
    val INLINE = setOf(BOLD, ITALIC, UNDERLINE, STRIKE, HIGHLIGHT, COLOR, SIZE, LINK)

    /** Styles that cover a whole paragraph. */
    val PARAGRAPH = setOf(ALIGN, LIST)

    /** Inline styles that carry a value and therefore replace rather than stack. */
    val VALUED = setOf(HIGHLIGHT, COLOR, SIZE, LINK)

    fun isSafeHexColor(value: String): Boolean =
        value.length == 8 && value.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' }
}

@Serializable
data class MessageSpan(
    val start: Int,
    val end: Int,
    val type: String,
    val value: String = "",
)

@Serializable
data class MessageDocument(
    val version: Int = CURRENT_VERSION,
    val text: String = "",
    /** Hard cap on stored spans; decoding drops the tail beyond this. */
    val spans: List<MessageSpan> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION: Int = 1
    }
}

/**
 * One saved message in the library. [title] is what the manager list shows;
 * [createdAt]/[modifiedAt] drive the sort order and are kept in step on every
 * edit, so "which one did I change last" is answerable without guessing.
 */
@Serializable
data class SavedMessage(
    val version: Int = CURRENT_VERSION,
    val id: String,
    val title: String,
    val createdAt: Long,
    val modifiedAt: Long,
    val document: MessageDocument = MessageDocument(),
) {
    companion object {
        const val CURRENT_VERSION: Int = 1

        fun create(
            id: String,
            title: String,
            document: MessageDocument,
            now: Long,
        ): SavedMessage = SavedMessage(
            id = id,
            title = title,
            createdAt = now,
            modifiedAt = now,
            document = document,
        )
    }
}

/**
 * JSON codec for the library and the `.rivo` payload.
 *
 * Robustness contract (the "corrupted saved data" requirement):
 *  * decoding never throws;
 *  * a damaged element is skipped, not allowed to take the rest down;
 *  * a document from a *newer* format version is skipped — guessing at unknown
 *    fields is how formatting gets silently mangled;
 *  * spans that do not fit the text are clamped, emptied spans dropped, and the
 *    list is capped, so even a hand-edited file cannot make the editor unusable;
 *  * encoding always re-derives [SavedMessage.modifiedAt]-style fields on the
 *    caller side; the codec itself only serialises what it is given.
 */
object RichMessageCodec {
    const val MAX_MESSAGES = 40
    const val MAX_TEXT_LENGTH = 20_000
    const val MAX_TITLE_LENGTH = 120
    const val MAX_SPANS = 500
    const val MAX_LINK_LENGTH = 2_048

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    // ------------------------------------------------------------ documents

    fun encodeDocument(document: MessageDocument): String =
        json.encodeToString(sanitizeDocument(document))

    fun decodeDocument(raw: String?): MessageDocument? {
        val text = raw?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { json.decodeFromString<MessageDocument>(text) }
            .getOrNull()
            ?.takeIf { it.version <= MessageDocument.CURRENT_VERSION }
            ?.let { sanitizeDocument(it) }
    }

    // ----------------------------------------------------------- library

    fun encodeLibrary(messages: List<SavedMessage>): String =
        json.encodeToString(messages.take(MAX_MESSAGES).map { sanitizeSaved(it) })

    /**
     * Decode a stored library. Everything that parses cleanly survives; an
     * element that cannot be decoded is skipped without aborting the rest. A
     * fully unreadable payload yields an empty list rather than an exception —
     * the manager opens empty instead of crashing.
     */
    fun decodeLibrary(raw: String?): List<SavedMessage> {
        val text = raw?.takeIf { it.isNotBlank() } ?: return emptyList()
        val asList = runCatching { json.decodeFromString<List<SavedMessage>>(text) }
        if (asList.isSuccess) {
            return asList.getOrThrow()
                .mapNotNull { sanitizeSavedOrNull(it) }
                .take(MAX_MESSAGES)
        }
        // Salvage path: the array as a whole would not decode. Parse the array
        // shape and decode element by element, keeping the good ones.
        val array = runCatching { json.parseToJsonElement(text) }.getOrNull()
            as? kotlinx.serialization.json.JsonArray
        if (array != null) {
            return array
                .mapNotNull { element ->
                    runCatching { json.decodeFromJsonElement(SavedMessage.serializer(), element) }
                        .getOrNull()
                        ?.let { sanitizeSavedOrNull(it) }
                }
                .take(MAX_MESSAGES)
        }
        // Last resort: the JSON itself is broken, so no element survives a
        // strict parse. Split the top-level array by hand — respecting strings
        // and nesting — and keep any element that decodes cleanly on its own.
        // One corrupt entry must never sink the whole library.
        return salvageLibraryObjects(text)
            .mapNotNull { chunk ->
                runCatching { json.decodeFromString<SavedMessage>(chunk) }
                    .getOrNull()
                    ?.let { sanitizeSavedOrNull(it) }
            }
            .take(MAX_MESSAGES)
    }

    /**
     * Split the body of a top-level JSON array into its top-level element
     * substrings. Only objects (`{…}`) at depth 1 in the array are returned;
     * anything else (stray text, unterminated fragments) is dropped.
     */
    private fun salvageLibraryObjects(text: String): List<String> {
        val start = text.indexOf('[')
        val end = text.lastIndexOf(']')
        if (start < 0 || end <= start + 1) return emptyList()
        val body = text.substring(start + 1, end)
        val out = ArrayList<String>()
        var depth = 0
        var inString = false
        var escaped = false
        var elementStart = -1
        for (i in body.indices) {
            val ch = body[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (inString) {
                when (ch) {
                    '\\' -> escaped = true
                    '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) elementStart = i
                    depth += 1
                }
                '}' -> {
                    if (depth > 0) depth -= 1
                    if (depth == 0 && elementStart >= 0) {
                        out.add(body.substring(elementStart, i + 1))
                        elementStart = -1
                    }
                }
                ',' -> if (depth == 0) elementStart = -1
            }
        }
        return out
    }

    private fun sanitizeSavedOrNull(message: SavedMessage): SavedMessage? {
        if (message.version > SavedMessage.CURRENT_VERSION) return null
        if (message.id.isBlank()) return null
        return sanitizeSaved(message)
    }

    fun sanitizeSaved(message: SavedMessage): SavedMessage {
        val cleanTitle = message.title.trim().take(MAX_TITLE_LENGTH).ifBlank { "Saved message" }
        return message.copy(
            title = cleanTitle,
            createdAt = message.createdAt.coerceAtLeast(0L),
            modifiedAt = message.modifiedAt.coerceAtLeast(0L),
            document = sanitizeDocument(message.document),
        )
    }

    /** Clamp spans into the text, drop empties, cap the count. */
    fun sanitizeDocument(document: MessageDocument): MessageDocument {
        val text = document.text.take(MAX_TEXT_LENGTH)
        val len = text.length
        val spans = document.spans
            .asSequence()
            .filter { it.start >= 0 && it.end <= len && it.start < it.end }
            .filter { it.type.isNotBlank() }
            .map { span ->
                val value = span.value.take(MAX_LINK_LENGTH)
                span.copy(value = value)
            }
            .filter { sanityCheckSpan(it) }
            .sortedWith(compareBy({ it.start }, { it.end }, { it.type }, { it.value }))
            .toList()
            .take(MAX_SPANS)
        return document.copy(text = text, spans = spans)
    }

    private fun sanityCheckSpan(span: MessageSpan): Boolean = when (span.type) {
        "" -> false
        MessageStyle.HIGHLIGHT, MessageStyle.COLOR ->
            MessageStyle.isSafeHexColor(span.value)
        MessageStyle.SIZE ->
            span.value.toIntOrNull()?.let { it in 6..96 } == true
        MessageStyle.LINK -> MessageUrl.isSafeUrl(span.value)
        MessageStyle.ALIGN -> span.value in setOf("left", "center", "right", "justify")
        MessageStyle.LIST -> span.value in setOf("bullet", "number")
        else -> true
    }

    /** Derive a stable title from the body: first non-blank line, capped. */
    fun titleFromText(text: String): String {
        val line = text.split('\n').firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (line.isEmpty()) return "Saved message"
        return if (line.length <= 48) line else line.take(48).trimEnd() + "…"
    }
}

/** URL policy for links typed into or travelling inside messages. */
object MessageUrl {
    private const val MAX_URL = RichMessageCodec.MAX_LINK_LENGTH

    /**
     * Only absolute http(s) URLs with a real host are accepted. Anything with a
     * userinfo section (`https://evil@good.com`) is rejected — the button must
     * never appear to go somewhere the sender did not intend. `javascript:`,
     * `file:`, `content:`, `intent:`, `data:` and every other scheme are refused
     * by the scheme check before any parsing happens, and parsing failures fail
     * closed.
     */
    fun isSafeUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_URL) return false
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return false
        val lower = trimmed.lowercase()
        // Fail closed on the schemes that must never be tappable, even if some
        // parser would otherwise accept them.
        val dangerous = listOf("javascript:", "file:", "content:", "intent:", "data:", "vbscript:")
        if (dangerous.any { lower.startsWith(it) }) return false
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        if (uri.userInfo != null) return false
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return false
        // A host with no dot is not something a sender means to link to, and it
        // is the shape `javascript` takes behind a hand-written scheme.
        if (!host.contains('.') && host != "localhost") return false
        return true
    }

    /**
     * Accept what people type ("t.me/rivo") and make it absolute. Anything that
     * cannot be made safe is returned unchanged so [isSafeUrl] rejects it and
     * the UI can say so — never silently rewritten to something else.
     */
    fun normalizeForInsert(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val lower = trimmed.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) return trimmed
        if (trimmed.contains("://")) return trimmed // unknown scheme: validation will refuse it
        return "https://$trimmed"
    }
}
