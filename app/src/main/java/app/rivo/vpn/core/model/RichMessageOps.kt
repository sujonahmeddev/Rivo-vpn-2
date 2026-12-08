package app.rivo.vpn.core.model

/**
 * Pure operations on [MessageDocument]. The editor composable holds an
 * `EditorState`; everything that computes spans lives here so the tricky
 * offset arithmetic is unit-testable without a device.
 *
 * Offset discipline: UTF-16 code-unit offsets everywhere, [MessageSpan.start]
 * inclusive, [MessageSpan.end] exclusive — identical to `String` indexing and
 * to Compose's `TextRange`.
 */
object RichMessageOps {

    // ------------------------------------------------------------ utilities

    /**
     * Byte-safe paragraph (line) ranges of [text], every range half-open
     * (`start until end`), so empty lines report `n until n` and the caret's
     * own trailing line after a final newline is included.
     */
    fun lineRanges(text: String): List<IntRange> {
        val ranges = ArrayList<IntRange>()
        var start = 0
        for (i in text.indices) {
            if (text[i] == '\n') {
                ranges.add(start until i)
                start = i + 1
            }
        }
        ranges.add(start until text.length)
        return ranges
    }

    /** Indices of the lines touched by [selection] (a collapsed caret touches one). */
    fun lineIndicesFor(text: String, selectionStart: Int, selectionEnd: Int): IntArray {
        val ranges = lineRanges(text)
        val start = selectionStart.coerceIn(0, text.length)
        val end = selectionEnd.coerceIn(start, text.length)
        val collapsed = start == end
        return ranges.indices.filter { i ->
            val r = ranges[i]
            if (collapsed) {
                // A caret sits on the line whose half-open range contains it,
                // counting a position at a line end (the \n) as part of that line.
                if (r.isEmpty()) r.first == start else start in r.first..(r.last + 1)
            } else {
                // Half-open overlap: the line starts before the selection ends
                // and its last character is not before the selection starts.
                if (r.isEmpty()) r.first in start..end else r.first < end && r.last >= start
            }
        }.toIntArray()
    }

    /** Drop invalid spans, clamp, sort. Idempotent. */
    fun normalizeSpans(spans: List<MessageSpan>, textLength: Int): List<MessageSpan> {
        val cleaned = spans
            .filter { it.start >= 0 && it.end <= textLength && it.start < it.end && it.type.isNotBlank() }
            .sortedWith(compareBy({ it.start }, { it.end }, { it.type }, { it.value }))
        // Merge identical neighbours so a heavily edited doc does not grow
        // thousands of adjacent single-character spans.
        val merged = ArrayList<MessageSpan>(cleaned.size)
        for (span in cleaned) {
            val last = merged.lastOrNull()
            if (last != null &&
                last.type == span.type &&
                last.value == span.value &&
                span.start <= last.end
            ) {
                if (span.end > last.end) merged[merged.size - 1] = last.copy(end = span.end)
            } else {
                merged.add(span)
            }
        }
        return merged
    }

    private fun subtractRange(span: MessageSpan, cutStart: Int, cutEnd: Int): List<MessageSpan> {
        // No overlap.
        if (span.end <= cutStart || span.start >= cutEnd) return listOf(span)
        val pieces = ArrayList<MessageSpan>(2)
        if (span.start < cutStart) pieces.add(span.copy(end = cutStart))
        if (span.end > cutEnd) pieces.add(span.copy(start = cutEnd))
        return pieces
    }

    /** True when every position in [start, end) is covered by some span matching [predicate]. */
    fun isFullyCovered(
        spans: List<MessageSpan>,
        start: Int,
        end: Int,
        predicate: (MessageSpan) -> Boolean,
    ): Boolean {
        if (start >= end) return false
        var cursor = start
        val relevant = spans.filter(predicate).sortedBy { it.start }
        for (span in relevant) {
            if (span.end <= cursor) continue
            if (span.start > cursor) return false
            cursor = maxOf(cursor, span.end)
            if (cursor >= end) return true
        }
        return cursor >= end
    }

    // -------------------------------------------------------- inline styles

    private fun spansOfType(spans: List<MessageSpan>, type: String) = spans.filter { it.type == type }

    /**
     * Toggle an inline style over [start, end).
     *
     * Behaviour that matters to the spec:
     *  * pressing an active style removes it for exactly that range (splitting
     *    surrounding spans where needed) — partial selection toggles both ways;
     *  * valued styles (highlight, colour, size, link) *replace* the same type
     *    overlapping the range instead of stacking two values on one character;
     *  * styles combine freely across types (bold + highlight + link…).
     */
    fun toggleInline(
        document: MessageDocument,
        start: Int,
        end: Int,
        type: String,
        value: String = "",
    ): MessageDocument {
        if (start >= end) return document
        var spans = document.spans.toMutableList()

        if (type in MessageStyle.VALUED) {
            // A valued style with an existing *identical* value fully covering the
            // range toggles off; otherwise the new value replaces overlapping
            // spans of the same type.
            val sameValue = { s: MessageSpan -> s.type == type && s.value == value }
            if (isFullyCovered(spans, start, end, sameValue)) {
                spans = spans.flatMap { if (sameValue(it)) subtractRange(it, start, end) else listOf(it) }.toMutableList()
                return document.copy(spans = normalizeSpans(spans, document.text.length))
            }
            // Replace overlapping same-type spans, keep the rest.
            spans = spans.flatMap { if (it.type == type) subtractRange(it, start, end) else listOf(it) }.toMutableList()
            spans.add(MessageSpan(start, end, type, value))
            return document.copy(spans = normalizeSpans(spans, document.text.length))
        }

        val ofType = { s: MessageSpan -> s.type == type }
        if (isFullyCovered(spans, start, end, ofType)) {
            spans = spans.flatMap { if (ofType(it)) subtractRange(it, start, end) else listOf(it) }.toMutableList()
        } else {
            spans.add(MessageSpan(start, end, type, value))
        }
        return document.copy(spans = normalizeSpans(spans, document.text.length))
    }

    /** Apply a valued style to [start, end) without any toggle logic (used by link insert). */
    fun applyValued(
        document: MessageDocument,
        start: Int,
        end: Int,
        type: String,
        value: String,
    ): MessageDocument {
        if (start >= end) return document
        val kept = document.spans.flatMap { if (it.type == type) subtractRange(it, start, end) else listOf(it) }
        return document.copy(
            spans = normalizeSpans(kept + MessageSpan(start, end, type, value), document.text.length),
        )
    }

    /** Remove every span of [type] overlapping [start, end); used for "reset" actions. */
    fun removeType(document: MessageDocument, start: Int, end: Int, type: String): MessageDocument {
        if (start >= end) return document
        val spans = document.spans.flatMap { if (it.type == type) subtractRange(it, start, end) else listOf(it) }
        return document.copy(spans = normalizeSpans(spans, document.text.length))
    }

    /** Remove the link touching [offset], if any. Returns the new document and what was removed. */
    fun removeLinkAt(document: MessageDocument, offset: Int): Pair<MessageDocument, MessageSpan?> {
        val link = document.spans
            .filter { it.type == MessageStyle.LINK }
            .firstOrNull { offset in it.start..it.end }
            ?: return document to null
        val spans = document.spans.filterNot { it === link }
        return document.copy(spans = normalizeSpans(spans, document.text.length)) to link
    }

    /** The link span covering [offset], or null. */
    fun linkAt(document: MessageDocument, offset: Int): MessageSpan? =
        document.spans.filter { it.type == MessageStyle.LINK }
            .firstOrNull { offset in it.start until it.end }

    /** True when [type] is active at [offset] (used for toolbar pressed state). */
    fun isActiveAt(document: MessageDocument, offset: Int, type: String): Boolean =
        document.spans.any { it.type == type && offset >= it.start && offset < it.end }

    /** True when [type] covers the whole [start, end) selection. */
    fun isActiveAcross(document: MessageDocument, start: Int, end: Int, type: String): Boolean =
        isFullyCovered(document.spans, start, end) { it.type == type }

    /**
     * Which valued value is uniform across [start, end) for [type], else null.
     * Drives the highlight/colour/size buttons showing the current value.
     */
    fun uniformValueAcross(document: MessageDocument, start: Int, end: Int, type: String): String? {
        if (start >= end) return null
        var cursor = start
        var found: String? = null
        val relevant = spansOfType(document.spans, type).sortedBy { it.start }
        var i = 0
        while (cursor < end) {
            // Advance to the span covering cursor.
            while (i < relevant.size && relevant[i].end <= cursor) i++
            if (i < relevant.size && relevant[i].start <= cursor) {
                val v = relevant[i].value
                if (found == null) found = v else if (found != v) return null
                cursor = minOf(relevant[i].end, end)
            } else {
                return null // a gap without this style inside the selection
            }
        }
        return found
    }

    // ---------------------------------------------------- paragraph styles

    /**
     * Set (or toggle off) an alignment for the paragraphs intersecting the
     * selection. Alignment is exclusive per paragraph: a new choice replaces
     * the old one; choosing the active one reverts to the document default
     * (left), and choosing "left" always resets to the default — a left span
     * would just be noise.
     */
    fun setAlignment(
        document: MessageDocument,
        selectionStart: Int,
        selectionEnd: Int,
        align: String,
    ): MessageDocument {
        require(align in setOf("left", "center", "right", "justify"))
        val indices = lineIndicesFor(document.text, selectionStart, selectionEnd)
        val ranges = lineRanges(document.text)
        val targets = ArrayList<IntRange>(indices.size)
        for (i in indices) {
            val r = ranges.getOrNull(i) ?: continue
            targets.add(r)
        }
        if (align == "left") {
            val kept = document.spans.filter { span ->
                span.type != MessageStyle.ALIGN ||
                    targets.none { t -> span.start < t.last + 1 && span.end > t.first }
            }
            return document.copy(spans = normalizeSpans(kept, document.text.length))
        }
        return setParagraphAttribute(document, indices, MessageStyle.ALIGN, align, toggleOff = true)
    }

    /**
     * Set (or toggle off) a list marker for the paragraphs intersecting the
     * selection. The actual marker glyphs are part of the text (see
     * [toggleList]); this only records the structured span that says the
     * paragraph is a list item.
     */
    fun setListAttribute(
        document: MessageDocument,
        lineIndices: IntArray,
        kind: String?,
    ): MessageDocument {
        val spans = document.spans.toMutableList()
        val ranges = lineRanges(document.text)
        // Drop LIST spans overlapping the target paragraphs.
        val targets = lineIndices.map { ranges[it] }
        val kept = spans.filter { span ->
            span.type != MessageStyle.LIST || targets.none { t -> span.start < t.last + 1 && span.end > t.first }
        }
        val added = if (kind == null) {
            emptyList()
        } else {
            val out = ArrayList<MessageSpan>(lineIndices.size)
            for (i in lineIndices) {
                val r: IntRange = ranges[i]
                if (r.isEmpty()) {
                    out.add(MessageSpan(r.start, r.start + 1, MessageStyle.LIST, kind))
                } else {
                    out.add(MessageSpan(r.start, r.endInclusive + 1, MessageStyle.LIST, kind))
                }
            }
            out
        }
        return document.copy(spans = normalizeSpans(kept + added, document.text.length))
    }

    private fun setParagraphAttribute(
        document: MessageDocument,
        lineIndices: IntArray,
        type: String,
        value: String,
        toggleOff: Boolean,
    ): MessageDocument {
        val ranges = lineRanges(document.text)
        val targets = ArrayList<IntRange>(lineIndices.size)
        for (i in lineIndices) {
            val r = ranges.getOrNull(i) ?: continue
            targets.add(r)
        }
        if (targets.isEmpty()) return document

        // Currently every targeted paragraph already carries exactly this value?
        val allSame = targets.all { r ->
            document.spans.any { s ->
                s.type == type && s.value == value && s.start <= r.first && s.end >= r.last + 1
            }
        }
        val kept = document.spans.filter { span ->
            span.type != type || targets.none { t -> span.start < t.last + 1 && span.end > t.first }
        }
        val added = if (allSame && toggleOff) {
            emptyList()
        } else {
            val out = ArrayList<MessageSpan>(targets.size)
            for (i in targets.indices) {
                val r = targets[i]
                val spanStart = r.start
                val spanEnd = r.endInclusive
                if (spanStart > spanEnd) continue
                out.add(MessageSpan(spanStart, spanEnd + 1, type, value))
            }
            out
        }
        return document.copy(spans = normalizeSpans(kept + added, document.text.length))
    }

    private val bulletMarker = Regex("^•\\s+")
    private val numberMarker = Regex("^\\d+\\.\\s+")

    /**
     * Toggle a bullet or numbered list on the paragraphs in the selection.
     *
     * The markers are real text ("• ", "1. ", …). They have to be: Compose's
     * paragraph style cannot emit a bullet glyph, and a list the user cannot
     * see is a lie. Keeping them in the text means the markers survive
     * save/reopen like any other character, Backspace removes them like text,
     * and the structured LIST span stays in sync for tooling and migration.
     *
     * Applying a list renumbers 1..n across the selection; applying the active
     * kind again strips the markers (toggle off); switching bullets to numbers
     * replaces the markers in place.
     */
    fun toggleList(document: MessageDocument, selectionStart: Int, selectionEnd: Int, kind: String): MessageDocument {
        require(kind in setOf("bullet", "number"))
        val text = document.text
        val ranges = lineRanges(text)
        val lineIndices = lineIndicesFor(text, selectionStart, selectionEnd)
        if (lineIndices.isEmpty()) return document

        val markerOf = { line: String ->
            when {
                bulletMarker.containsMatchIn(line) -> "bullet"
                numberMarker.containsMatchIn(line) -> "number"
                else -> null
            }
        }
        val allActive = lineIndices.all { i -> markerOf(linesOf(text)[i]) == kind }

        // Rebuild the targeted lines in one pass, then rebase spans in a single
        // prefix/suffix diff by splitting the doc into (before, edited, after).
        val lines = text.split('\n')
        var number = 0
        val newLines = lines.mapIndexed { index, line ->
            if (index !in lineIndices) return@mapIndexed line
            val stripped = bulletMarker.replace(numberMarker.replace(line, ""), "")
            if (allActive) {
                stripped // toggle off: strip only
            } else {
                number += 1
                if (kind == "bullet") "• $stripped" else "$number. $stripped"
            }
        }
        val newText = newLines.joinToString("\n")
        val rebased = rebaseSpansForWholeEdit(text, newText, document.spans)
        val withListAttr = setListAttribute(
            MessageDocument(document.version, newText, rebased),
            lineIndicesFor(newText, 0, newText.length).filter { it in lineIndices }.toIntArray(),
            if (allActive) null else kind,
        )
        return withListAttr
    }

    private fun linesOf(text: String): List<String> = text.split('\n')

    /** Rebase spans across an arbitrary (possibly multi-spot) text edit via longest prefix/suffix. */
    fun rebaseSpansForWholeEdit(oldText: String, newText: String, spans: List<MessageSpan>): List<MessageSpan> =
        transformOnEdit(oldText, newText, spans)

    // ------------------------------------------------------ text editing

    /**
     * Re-express [spans] after the text changed from [oldText] to [newText]
     * using the longest common prefix and suffix.
     *
     * Boundary rules (the part that makes typing at an edge not leak styles):
     *  * an insertion exactly at a span's start keeps the span's start fixed;
     *  * an insertion exactly at a span's end keeps the span's end fixed for
     *    inline styles (typing at the end of bold text is not bold), and grows
     *    paragraph styles (typing at the end of an aligned line stays aligned);
     *  * text deleted across a boundary drags the boundary with it;
     *  * a span entirely inside deleted text collapses and is dropped.
     */
    fun transformOnEdit(
        oldText: String,
        newText: String,
        spans: List<MessageSpan>,
    ): List<MessageSpan> {
        if (oldText == newText) return normalizeSpans(spans, newText.length)
        var p = 0
        val maxP = minOf(oldText.length, newText.length)
        while (p < maxP && oldText[p] == newText[p]) p++
        var s = 0
        val maxS = minOf(oldText.length - p, newText.length - p)
        while (s < maxS && oldText[oldText.length - 1 - s] == newText[newText.length - 1 - s]) s++
        val deleteEnd = oldText.length - s
        val insertLen = newText.length - p - s
        val delta = insertLen - (deleteEnd - p)

        val result = ArrayList<MessageSpan>(spans.size)
        for (span in spans) {
            val isParagraph = span.type in MessageStyle.PARAGRAPH
            val newStart = when {
                span.start <= p -> span.start
                span.start >= deleteEnd -> span.start + delta
                else -> p
            }
            var newEnd = when {
                span.end <= p -> span.end
                span.end >= deleteEnd -> span.end + delta
                else -> p + insertLen
            }
            // Paragraph styles grow at a typing point on their own boundary.
            if (isParagraph && insertLen > 0 && span.end == p && span.end == deleteEnd) {
                newEnd = span.end + insertLen
            }
            if (newEnd > newStart) {
                result.add(MessageSpan(newStart, newEnd, span.type, span.value))
            }
        }
        return normalizeSpans(result, newText.length)
    }

    /** Apply [pending] styles over a freshly-inserted range (typing with a collapsed caret). */
    fun applyPending(
        document: MessageDocument,
        insertStart: Int,
        insertLength: Int,
        pending: Set<MessageSpan>,
    ): MessageDocument {
        if (pending.isEmpty() || insertLength <= 0) return document
        val end = insertStart + insertLength
        val spans = document.spans.toMutableList()
        for (p in pending) {
            // Valued pendings replace overlapping same-type spans.
            if (p.type in MessageStyle.VALUED) {
                val kept = spans.flatMap { if (it.type == p.type) subtractRange(it, insertStart, end) else listOf(it) }
                spans.clear()
                spans.addAll(kept)
            }
            spans.add(MessageSpan(insertStart, end, p.type, p.value))
        }
        return document.copy(spans = normalizeSpans(spans, document.text.length))
    }

    /** Remove every span; the text is returned byte-for-byte unchanged. */
    fun clearFormatting(document: MessageDocument): MessageDocument =
        document.copy(spans = emptyList())

    // --------------------------------------------------------- find/replace

    /** All (start, end) matches of [query] in [text]; [ignoreCase] on by default. Capped. */
    fun findMatches(text: String, query: String, ignoreCase: Boolean = true, cap: Int = 1_000): List<IntRange> {
        if (query.isEmpty()) return emptyList()
        val haystack = if (ignoreCase) text.lowercase() else text
        val needle = if (ignoreCase) query.lowercase() else query
        val matches = ArrayList<IntRange>()
        var index = haystack.indexOf(needle)
        while (index >= 0 && matches.size < cap) {
            matches.add(index until index + needle.length)
            index = haystack.indexOf(needle, index + maxOf(1, needle.length))
        }
        return matches
    }

    /** Replace every match of [query] with [replacement]; returns doc and count. */
    fun replaceAll(
        document: MessageDocument,
        query: String,
        replacement: String,
        ignoreCase: Boolean = true,
    ): Pair<MessageDocument, Int> {
        val matches = findMatches(document.text, query, ignoreCase)
        if (matches.isEmpty()) return document to 0
        // Walk right to left so earlier offsets stay valid mid-loop.
        var doc = document
        for (match in matches.asReversed()) {
            val before = doc.text.substring(0, match.first)
            val after = doc.text.substring(match.last + 1)
            val newText = before + replacement + after
            val newSpans = transformOnEdit(doc.text, newText, doc.spans)
            doc = MessageDocument(doc.version, newText, newSpans)
        }
        return doc to matches.size
    }

    /** Replace the single [match] range. */
    fun replaceMatch(
        document: MessageDocument,
        match: IntRange,
        replacement: String,
    ): MessageDocument {
        val newText = document.text.substring(0, match.first) + replacement + document.text.substring(match.last + 1)
        return document.copy(text = newText, spans = transformOnEdit(document.text, newText, document.spans))
    }

    // -------------------------------------------------------------- export

    /**
     * A plain-text rendering used as the fallback payload for the message
     * (older readers show this; newer readers prefer the structured one).
     */
    fun plainText(document: MessageDocument): String = document.text
}
