package app.rivo.vpn.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatAlignJustify
import androidx.compose.material.icons.filled.FormatAlignLeft
import androidx.compose.material.icons.filled.FormatAlignRight
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatClear
import androidx.compose.material.icons.filled.FormatColorText
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rivo.vpn.core.model.MessageDocument
import app.rivo.vpn.core.model.MessageSpan
import app.rivo.vpn.core.model.MessageStyle
import app.rivo.vpn.core.model.MessageUrl
import app.rivo.vpn.core.model.RichMessageCodec
import app.rivo.vpn.core.model.RichMessageOps
import app.rivo.vpn.ui.theme.RivoColors

/**
 * One undo step. Selection is part of it so undo restores where the caret
 * was, not just the words.
 */
private data class RichEditorSnapshot(
    val text: String,
    val spans: List<MessageSpan>,
    val selection: TextRange,
)

/**
 * Hoisted state for [RichTextEditor]. Kept in a plain class so a screen can
 * own it with `remember`, read [toDocument] when it is time to save, and
 * assert on it in tests without any UI.
 *
 * Undo/redo covers every mutation the editor makes, including toolbar
 * operations, find & replace and paste — formatting survives undo exactly
 * because spans are part of the snapshot.
 */
class RichEditorState(initial: MessageDocument = MessageDocument()) {

    var text by mutableStateOf(initial.text)
        private set

    var spans by mutableStateOf(initial.spans)
        private set

    var selection by mutableStateOf(TextRange(initial.text.length))
        private set

    private val undoStack = ArrayDeque<RichEditorSnapshot>()
    private val redoStack = ArrayDeque<RichEditorSnapshot>()

    /** Styles armed by tapping a toolbar toggle with a collapsed caret. */
    var pendingInline by mutableStateOf<Set<MessageSpan>>(emptySet())
        private set

    var findQuery by mutableStateOf("")
    var findIndex by mutableStateOf(-1)

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun document() = MessageDocument(text = text, spans = spans)

    fun toDocument(): MessageDocument = document()

    fun load(document: MessageDocument) {
        text = document.text
        spans = document.spans
        selection = TextRange(document.text.length)
        pendingInline = emptySet()
        findQuery = ""
        findIndex = -1
        undoStack.clear()
        redoStack.clear()
    }

    /** Min/max of the current selection; safe for callers that should not touch TextRange. */
    val selectionMin get() = minOf(selection.start, selection.end)
    val selectionMax get() = maxOf(selection.start, selection.end)

    private fun takeSnapshot() = RichEditorSnapshot(text, spans, selection)

    private fun restore(snapshot: RichEditorSnapshot) {
        text = snapshot.text
        spans = snapshot.spans
        selection = TextRange(
            snapshot.selection.start.coerceIn(0, snapshot.text.length),
            snapshot.selection.end.coerceIn(0, snapshot.text.length),
        )
    }

    private fun pushUndo() {
        undoStack.addLast(takeSnapshot())
        if (undoStack.size > 80) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.addLast(takeSnapshot())
        restore(undoStack.removeLast())
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.addLast(takeSnapshot())
        restore(redoStack.removeLast())
    }

    /** The BasicTextField's onValueChange. */
    fun onFieldValueChange(value: TextFieldValue) {
        val oldText = text
        val newText = value.text
        if (newText == oldText && value.selection == selection) return
        if (newText.length > RichMessageCodec.MAX_TEXT_LENGTH) return
        pushUndo()
        var doc = MessageDocument(
            text = newText,
            spans = RichMessageOps.transformOnEdit(oldText, newText, spans),
        )
        // Armed (pending) styles paint the freshly inserted run, like a word
        // processor: tap Bold, type, and the words come out bold.
        if (newText.length > oldText.length && pendingInline.isNotEmpty()) {
            var p = 0
            val maxP = minOf(oldText.length, newText.length)
            while (p < maxP && oldText[p] == newText[p]) p++
            var sfx = 0
            val maxS = minOf(oldText.length - p, newText.length - p)
            while (sfx < maxS && oldText[oldText.length - 1 - sfx] == newText[newText.length - 1 - sfx]) sfx++
            val insertLen = newText.length - p - sfx
            if (insertLen > 0) {
                doc = RichMessageOps.applyPending(doc, p, insertLen, pendingInline)
            }
        }
        text = newText
        spans = doc.spans
        selection = TextRange(
            value.selection.start.coerceIn(0, newText.length),
            value.selection.end.coerceIn(0, newText.length),
        )
    }

    // --------------------------------------------------------- toolbar ops

    fun applyInline(type: String, value: String = "") {
        val s = selectionMin
        val e = selectionMax
        if (s == e) {
            // Collapsed caret: arm/disarm the pending style for what will be typed.
            val marker = MessageSpan(0, 0, type, value)
            pendingInline = if (pendingInline.any { it.type == type && it.value == value }) {
                pendingInline.filterNot { it.type == type && it.value == value }.toSet()
            } else {
                pendingInline + marker
            }
            return
        }
        pushUndo()
        spans = RichMessageOps.toggleInline(document(), s, e, type, value).spans
    }

    /** Remove every span of [type] overlapping the selection (palette "None"). */
    fun resetInline(type: String) {
        val s = selectionMin
        val e = selectionMax
        if (s == e) {
            pendingInline = pendingInline.filterNot { it.type == type }.toSet()
            return
        }
        pushUndo()
        spans = RichMessageOps.removeType(document(), s, e, type).spans
    }

    fun applyAlignment(align: String) {
        val s = selectionMin
        val e = selectionMax
        pushUndo()
        spans = RichMessageOps.setAlignment(document(), s, e, align).spans
    }

    fun toggleList(kind: String) {
        val s = selectionMin
        val e = selectionMax
        pushUndo()
        val oldLen = text.length
        val doc = RichMessageOps.toggleList(document(), s, e, kind)
        text = doc.text
        spans = doc.spans
        val delta = doc.text.length - oldLen
        selection = TextRange(
            (s + if (delta > 0) 2 else 0).coerceIn(0, doc.text.length),
            (e + delta).coerceIn(0, doc.text.length),
        )
    }

    fun clearFormatting() {
        if (text.isEmpty()) return
        pushUndo()
        spans = RichMessageOps.clearFormatting(document()).spans
        pendingInline = emptySet()
    }

    fun selectAll() {
        selection = TextRange(0, text.length)
    }

    /** Remove the selection and return the removed text (for Cut). */
    fun cutSelection(): String? {
        val s = selectionMin
        val e = selectionMax
        if (s == e) return null
        pushUndo()
        val removed = text.substring(s, e)
        val newText = text.substring(0, s) + text.substring(e)
        spans = RichMessageOps.transformOnEdit(text, newText, spans)
        text = newText
        selection = TextRange(s)
        return removed
    }

    /** Insert plain text at the caret, replacing any selection (for Paste). */
    fun insertPlain(inserted: String) {
        if (inserted.isEmpty()) return
        val room = RichMessageCodec.MAX_TEXT_LENGTH - text.length + (selectionMax - selectionMin)
        val clipped = inserted.take(room.coerceAtLeast(0))
        if (clipped.isEmpty()) return
        val s = selectionMin
        val e = selectionMax
        pushUndo()
        val newText = text.substring(0, s) + clipped + text.substring(e)
        var doc = MessageDocument(
            text = newText,
            spans = RichMessageOps.transformOnEdit(text, newText, spans),
        )
        if (pendingInline.isNotEmpty()) {
            doc = RichMessageOps.applyPending(doc, s, clipped.length, pendingInline)
        }
        text = newText
        spans = doc.spans
        selection = TextRange(s + clipped.length)
    }

    /** Insert a link at the caret or over the selection; replaces an existing link if editing. */
    fun upsertLink(displayText: String, url: String, editing: MessageSpan?) {
        pushUndo()
        if (editing != null) {
            val newText = text.replaceRange(editing.start, editing.end, displayText)
            var doc = MessageDocument(
                text = newText,
                spans = RichMessageOps.transformOnEdit(text, newText, spans),
            )
            doc = RichMessageOps.applyValued(doc, editing.start, editing.start + displayText.length, MessageStyle.LINK, url)
            text = newText
            spans = doc.spans
            selection = TextRange(editing.start + displayText.length)
            return
        }
        val s = selectionMin
        val e = selectionMax
        val newText = text.substring(0, s) + displayText + text.substring(e)
        var doc = MessageDocument(
            text = newText,
            spans = RichMessageOps.transformOnEdit(text, newText, spans),
        )
        doc = RichMessageOps.applyValued(doc, s, s + displayText.length, MessageStyle.LINK, url)
        text = newText
        spans = doc.spans
        selection = TextRange(s + displayText.length)
    }

    /** Remove the link at the caret. Returns true when there was one. */
    fun removeLinkAtCaret(): Boolean {
        val offset = selectionMin.coerceIn(0, text.length)
        val (updated, removed) = RichMessageOps.removeLinkAt(document(), offset)
        if (removed == null) return false
        pushUndo()
        spans = updated.spans
        return true
    }

    /** The link under the caret, if any (drives the panel's edit mode). */
    fun linkAtCaret(): MessageSpan? =
        RichMessageOps.linkAt(document(), selectionMin.coerceIn(0, text.length))

    fun isInlineActive(type: String): Boolean {
        if (pendingInline.any { it.type == type }) return selectionMin == selectionMax
        val s = selectionMin
        val e = selectionMax
        return if (s == e) {
            RichMessageOps.isActiveAt(document(), s.coerceIn(0, text.length), type)
        } else {
            RichMessageOps.isActiveAcross(document(), s, e, type)
        }
    }

    fun uniformValue(type: String): String? {
        val s = selectionMin
        val e = selectionMax
        if (s == e) return pendingInline.firstOrNull { it.type == type }?.value
        return RichMessageOps.uniformValueAcross(document(), s, e, type)
    }

    // ------------------------------------------------------ find & replace

    fun matches(): List<IntRange> = RichMessageOps.findMatches(text, findQuery)

    fun currentMatch(): IntRange? = matches().getOrNull(findIndex)

    fun findNext() {
        val m = matches()
        if (m.isEmpty()) return
        findIndex = if (findIndex < 0) 0 else (findIndex + 1) % m.size
        selection = TextRange(m[findIndex].first, m[findIndex].last + 1)
    }

    fun findPrev() {
        val m = matches()
        if (m.isEmpty()) return
        findIndex = if (findIndex < 0) m.size - 1 else (findIndex - 1 + m.size) % m.size
        selection = TextRange(m[findIndex].first, m[findIndex].last + 1)
    }

    /** The prefix length of the paragraph (line) that contains [offset]. */
    private fun lineStartOf(offset: Int): Int =
        text.lastIndexOf('\n', startIndex = (offset - 1).coerceAtLeast(0)) + 1

    /** The alignment value in effect for the paragraph under the caret, or null (left). */
    fun activeAlignment(): String? {
        val offset = selectionMin.coerceIn(0, text.length)
        val lineStart = lineStartOf(offset)
        val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
        return spans
            .filter { it.type == MessageStyle.ALIGN && it.start <= lineStart && it.end >= lineEnd }
            .map { it.value }
            .firstOrNull()
    }

    fun replaceCurrent(): Boolean {
        val m = matches()
        val target = m.getOrNull(findIndex) ?: m.firstOrNull() ?: return false
        pushUndo()
        val replacement = replaceQueryState
        val doc = RichMessageOps.replaceMatch(document(), target, replacement)
        text = doc.text
        spans = doc.spans
        findIndex = -1 // recompute against the new text
        selection = TextRange(minOf(target.first, text.length))
        return true
    }

    var replaceQueryState by mutableStateOf("")

    fun replaceAll(): Int {
        if (findQuery.isEmpty()) return 0
        pushUndo()
        val (doc, count) = RichMessageOps.replaceAll(document(), findQuery, replaceQueryState)
        text = doc.text
        spans = doc.spans
        findIndex = -1
        return count
    }
}

// ------------------------------------------------------------------ UI

private val SIZE_CHOICES = listOf(11, 14, 18, 22, 28)

private val HIGHLIGHT_CHOICES = listOf(
    "FFFFF176", // yellow
    "FFA5F3C0", // green
    "FFFFB4A2", // coral
    "FF90CAF9", // blue
    "FFCE93D8", // violet
)

private val COLOR_CHOICES = listOf(
    "FFC62828", // red
    "FFE65100", // orange
    "FF2E7D32", // green
    "FF1565C0", // blue
    "FF6A1B9A", // purple
    "FF616161", // grey
)

@Composable
private fun ToolbarIcon(
    onClick: () -> Unit,
    contentDescription: String,
    active: Boolean = false,
    enabled: Boolean = true,
    testTag: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.testTag(testTag),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = when {
                !enabled -> RivoColors.SecondaryText.copy(alpha = 0.35f)
                active -> RivoColors.PrimaryPurple
                else -> RivoColors.PrimaryText
            },
        )
    }
}

/**
 * The message editor: formatting toolbar, link tool (icon only, panel hidden
 * by default), find & replace, undo/redo. Backed by plain text + spans, so it
 * needs no external rich-text dependency.
 */
@Composable
fun RichTextEditor(
    state: RichEditorState,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "rich_editor",
    minLines: Int = 4,
    placeholder: String = "",
) {
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    var linkPanelOpen by remember { mutableStateOf(false) }
    var linkEditing by remember { mutableStateOf<MessageSpan?>(null) }
    var linkText by remember { mutableStateOf("") }
    var linkUrl by remember { mutableStateOf("") }
    var findBarOpen by remember { mutableStateOf(false) }
    var highlightMenuOpen by remember { mutableStateOf(false) }
    var colorMenuOpen by remember { mutableStateOf(false) }
    var sizeMenuOpen by remember { mutableStateOf(false) }

    val matches = remember(state.text, state.findQuery, findBarOpen) {
        if (findBarOpen) state.matches() else emptyList()
    }
    val currentMatch = if (findBarOpen) matches.getOrNull(state.findIndex) else null

    val fieldValue = remember(state.text, state.spans, state.selection, matches, currentMatch) {
        val doc = state.document()
        val annotated = buildMessageAnnotatedString(
            document = doc,
            linkAnnotations = false,
            searchRanges = if (findBarOpen) matches.filterIndexed { i, _ -> i != state.findIndex } else emptyList(),
            currentSearchMatch = currentMatch,
        )
        TextFieldValue(annotated, state.selection)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, RivoColors.Border, RoundedCornerShape(14.dp)),
    ) {
        // ----------------------------------------------------- toolbar rows
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .testTag("${testTagPrefix}_toolbar_primary"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolbarIcon(
                onClick = { state.undo() },
                contentDescription = "Undo",
                enabled = state.canUndo,
                testTag = "${testTagPrefix}_undo",
                icon = Icons.Filled.Undo,
            )
            ToolbarIcon(
                onClick = { state.redo() },
                contentDescription = "Redo",
                enabled = state.canRedo,
                testTag = "${testTagPrefix}_redo",
                icon = Icons.Filled.Redo,
            )
            VerticalDivider(modifier = Modifier.height(22.dp))
            ToolbarIcon(
                onClick = { state.applyInline(MessageStyle.BOLD) },
                contentDescription = "Bold",
                active = state.isInlineActive(MessageStyle.BOLD),
                testTag = "${testTagPrefix}_bold",
                icon = Icons.Filled.FormatBold,
            )
            ToolbarIcon(
                onClick = { state.applyInline(MessageStyle.ITALIC) },
                contentDescription = "Italic",
                active = state.isInlineActive(MessageStyle.ITALIC),
                testTag = "${testTagPrefix}_italic",
                icon = Icons.Filled.FormatItalic,
            )
            ToolbarIcon(
                onClick = { state.applyInline(MessageStyle.UNDERLINE) },
                contentDescription = "Underline",
                active = state.isInlineActive(MessageStyle.UNDERLINE),
                testTag = "${testTagPrefix}_underline",
                icon = Icons.Filled.FormatUnderlined,
            )
            ToolbarIcon(
                onClick = { state.applyInline(MessageStyle.STRIKE) },
                contentDescription = "Strikethrough",
                active = state.isInlineActive(MessageStyle.STRIKE),
                testTag = "${testTagPrefix}_strikethrough",
                icon = Icons.Filled.FormatStrikethrough,
            )
            Box {
                ToolbarIcon(
                    onClick = { highlightMenuOpen = true },
                    contentDescription = "Highlight colour",
                    active = state.uniformValue(MessageStyle.HIGHLIGHT) != null,
                    testTag = "${testTagPrefix}_highlight",
                    icon = Icons.Filled.Highlight,
                )
                DropdownMenu(
                    expanded = highlightMenuOpen,
                    onDismissRequest = { highlightMenuOpen = false },
                ) {
                    Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        HIGHLIGHT_CHOICES.forEach { hex ->
                            Box(
                                modifier = Modifier
                                    .padding(4.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(app.rivo.vpn.ui.components.parseHexForUi(hex))
                                    .clickable {
                                        state.applyInline(MessageStyle.HIGHLIGHT, hex)
                                        highlightMenuOpen = false
                                    }
                                    .testTag("${testTagPrefix}_highlight_$hex")
                                    .padding(10.dp),
                            )
                        }
                        TextButton(onClick = {
                            state.resetInline(MessageStyle.HIGHLIGHT)
                            highlightMenuOpen = false
                        }) { Text("None") }
                    }
                }
            }
            Box {
                ToolbarIcon(
                    onClick = { colorMenuOpen = true },
                    contentDescription = "Text colour",
                    active = state.uniformValue(MessageStyle.COLOR) != null,
                    testTag = "${testTagPrefix}_color",
                    icon = Icons.Filled.FormatColorText,
                )
                DropdownMenu(
                    expanded = colorMenuOpen,
                    onDismissRequest = { colorMenuOpen = false },
                ) {
                    Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        COLOR_CHOICES.forEach { hex ->
                            Box(
                                modifier = Modifier
                                    .padding(4.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(app.rivo.vpn.ui.components.parseHexForUi(hex))
                                    .clickable {
                                        state.applyInline(MessageStyle.COLOR, hex)
                                        colorMenuOpen = false
                                    }
                                    .testTag("${testTagPrefix}_color_$hex")
                                    .padding(10.dp),
                            )
                        }
                        TextButton(onClick = {
                            state.resetInline(MessageStyle.COLOR)
                            colorMenuOpen = false
                        }) { Text("Default") }
                    }
                }
            }
            Box {
                ToolbarIcon(
                    onClick = { sizeMenuOpen = true },
                    contentDescription = "Font size",
                    active = state.uniformValue(MessageStyle.SIZE) != null,
                    testTag = "${testTagPrefix}_size",
                    icon = Icons.Filled.FormatSize,
                )
                DropdownMenu(
                    expanded = sizeMenuOpen,
                    onDismissRequest = { sizeMenuOpen = false },
                ) {
                    SIZE_CHOICES.forEach { size ->
                        DropdownMenuItem(
                            text = { Text("$size sp") },
                            onClick = {
                                state.applyInline(MessageStyle.SIZE, size.toString())
                                sizeMenuOpen = false
                            },
                            modifier = Modifier.testTag("${testTagPrefix}_size_$size"),
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Default size") },
                        onClick = {
                            state.resetInline(MessageStyle.SIZE)
                            sizeMenuOpen = false
                        },
                        modifier = Modifier.testTag("${testTagPrefix}_size_reset"),
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .testTag("${testTagPrefix}_toolbar_lists"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolbarIcon(
                onClick = { state.toggleList("bullet") },
                contentDescription = "Bullet list",
                active = state.spans.any { it.type == MessageStyle.LIST && it.value == "bullet" },
                testTag = "${testTagPrefix}_bullet_list",
                icon = Icons.Filled.FormatListBulleted,
            )
            ToolbarIcon(
                onClick = { state.toggleList("number") },
                contentDescription = "Numbered list",
                active = state.spans.any { it.type == MessageStyle.LIST && it.value == "number" },
                testTag = "${testTagPrefix}_numbered_list",
                icon = Icons.Filled.FormatListNumbered,
            )
            VerticalDivider(modifier = Modifier.height(22.dp))
            ToolbarIcon(
                onClick = { state.applyAlignment("left") },
                contentDescription = "Align left",
                active = state.activeAlignment() == null,
                testTag = "${testTagPrefix}_align_left",
                icon = Icons.Filled.FormatAlignLeft,
            )
            ToolbarIcon(
                onClick = { state.applyAlignment("center") },
                contentDescription = "Align center",
                active = state.activeAlignment() == "center",
                testTag = "${testTagPrefix}_align_center",
                icon = Icons.Filled.FormatAlignCenter,
            )
            ToolbarIcon(
                onClick = { state.applyAlignment("right") },
                contentDescription = "Align right",
                active = state.activeAlignment() == "right",
                testTag = "${testTagPrefix}_align_right",
                icon = Icons.Filled.FormatAlignRight,
            )
            ToolbarIcon(
                onClick = { state.applyAlignment("justify") },
                contentDescription = "Justify",
                active = state.activeAlignment() == "justify",
                testTag = "${testTagPrefix}_align_justify",
                icon = Icons.Filled.FormatAlignJustify,
            )
            VerticalDivider(modifier = Modifier.height(22.dp))
            ToolbarIcon(
                onClick = { state.clearFormatting() },
                contentDescription = "Clear formatting",
                testTag = "${testTagPrefix}_clear_formatting",
                icon = Icons.Filled.FormatClear,
            )
            ToolbarIcon(
                onClick = { state.selectAll() },
                contentDescription = "Select all",
                testTag = "${testTagPrefix}_select_all",
                icon = Icons.Filled.SelectAll,
            )
            ToolbarIcon(
                onClick = {
                    state.cutSelection()?.let { clipboard.setText(androidx.compose.ui.text.AnnotatedString(it)) }
                },
                contentDescription = "Cut",
                testTag = "${testTagPrefix}_cut",
                icon = Icons.Filled.ContentCut,
            )
            ToolbarIcon(
                onClick = {
                    val s = state.selectionMin
                    val e = state.selectionMax
                    if (s != e) clipboard.setText(androidx.compose.ui.text.AnnotatedString(state.text.substring(s, e)))
                },
                contentDescription = "Copy",
                testTag = "${testTagPrefix}_copy",
                icon = Icons.Filled.ContentCopy,
            )
            ToolbarIcon(
                onClick = { clipboard.getText()?.text?.let { state.insertPlain(it) } },
                contentDescription = "Paste",
                testTag = "${testTagPrefix}_paste",
                icon = Icons.Filled.ContentPaste,
            )
            ToolbarIcon(
                onClick = { findBarOpen = !findBarOpen; if (!findBarOpen) { state.findQuery = ""; state.findIndex = -1 } },
                contentDescription = "Find and replace",
                active = findBarOpen,
                testTag = "${testTagPrefix}_find_replace",
                icon = Icons.Filled.FindReplace,
            )
            // The link tool: icon only, no label. The panel stays hidden until
            // it is tapped.
            ToolbarIcon(
                onClick = {
                    if (linkPanelOpen) {
                        linkPanelOpen = false
                    } else {
                        val existing = state.linkAtCaret()
                        linkEditing = existing
                        if (existing != null) {
                            linkText = state.text.substring(existing.start, existing.end.coerceAtMost(state.text.length))
                            linkUrl = existing.value
                        } else {
                            val s = state.selectionMin
                            val e = state.selectionMax
                            linkText = if (s != e) state.text.substring(s, e) else ""
                            linkUrl = ""
                        }
                        linkPanelOpen = true
                    }
                },
                contentDescription = "Insert link",
                active = linkPanelOpen || state.linkAtCaret() != null,
                testTag = "${testTagPrefix}_link",
                icon = Icons.Filled.Link,
            )
        }

        // ---------------------------------------------------- find & replace
        if (findBarOpen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(RivoColors.SoftPurple.copy(alpha = 0.35f))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .testTag("${testTagPrefix}_find_bar"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = state.findQuery,
                        onValueChange = { state.findQuery = it; state.findIndex = if (it.isBlank()) -1 else 0 },
                        placeholder = { Text("Find in message") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).testTag("${testTagPrefix}_find_input"),
                        textStyle = TextStyle(fontSize = 13.sp),
                    )
                    Text(
                        text = when {
                            state.findQuery.isBlank() -> ""
                            matches.isEmpty() -> "0/0"
                            else -> "${(state.findIndex.coerceAtLeast(0)) + 1}/${matches.size}"
                        },
                        fontSize = 12.sp,
                        color = RivoColors.SecondaryText,
                        modifier = Modifier.testTag("${testTagPrefix}_find_count"),
                    )
                    IconButton(onClick = { state.findPrev() }, modifier = Modifier.testTag("${testTagPrefix}_find_prev")) {
                        Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Previous match")
                    }
                    IconButton(onClick = { state.findNext() }, modifier = Modifier.testTag("${testTagPrefix}_find_next")) {
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Next match")
                    }
                    IconButton(onClick = {
                        findBarOpen = false
                        state.findQuery = ""
                        state.findIndex = -1
                    }, modifier = Modifier.testTag("${testTagPrefix}_find_close")) {
                        Icon(Icons.Filled.Close, contentDescription = "Close find")
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = state.replaceQueryState,
                        onValueChange = { state.replaceQueryState = it },
                        placeholder = { Text("Replace with") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).testTag("${testTagPrefix}_replace_input"),
                        textStyle = TextStyle(fontSize = 13.sp),
                    )
                    TextButton(
                        onClick = { state.replaceCurrent() },
                        enabled = state.findQuery.isNotBlank() && matches.isNotEmpty(),
                        modifier = Modifier.testTag("${testTagPrefix}_replace_current"),
                    ) { Text("Replace") }
                    TextButton(
                        onClick = { state.replaceAll() },
                        enabled = state.findQuery.isNotBlank() && matches.isNotEmpty(),
                        modifier = Modifier.testTag("${testTagPrefix}_replace_all"),
                    ) { Text("All") }
                }
            }
        }

        // -------------------------------------------------------- link tool
        if (linkPanelOpen) {
            val normalized = MessageUrl.normalizeForInsert(linkUrl)
            val urlValid = normalized.isNotBlank() && MessageUrl.isSafeUrl(normalized)
            val urlBlank = linkUrl.trim().isEmpty()
            val urlInvalid = !urlBlank && !urlValid
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(RivoColors.SoftPurple.copy(alpha = 0.18f))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .testTag("${testTagPrefix}_link_panel"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (linkEditing != null) "Edit link" else "Insert link",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RivoColors.PrimaryText,
                )
                OutlinedTextField(
                    value = linkText,
                    onValueChange = { linkText = it },
                    label = { Text("Text") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().testTag("${testTagPrefix}_link_text"),
                    textStyle = TextStyle(fontSize = 13.sp),
                )
                OutlinedTextField(
                    value = linkUrl,
                    onValueChange = { linkUrl = it },
                    label = { Text("https://…") },
                    singleLine = true,
                    isError = urlInvalid,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().testTag("${testTagPrefix}_link_url"),
                    textStyle = TextStyle(fontSize = 13.sp),
                )
                if (urlInvalid) {
                    Text(
                        text = "Only http:// and https:// links are allowed.",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 11.sp,
                        modifier = Modifier.testTag("${testTagPrefix}_link_error"),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Preview: how the recipient will see it; taps open the link.
                    if (linkText.isNotBlank()) {
                        Text(
                            text = linkText.trim(),
                            fontSize = 12.sp,
                            color = RivoColors.PrimaryPurpleDark,
                            textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                            modifier = Modifier
                                .testTag("${testTagPrefix}_link_preview")
                                .clickable(enabled = urlValid) { runCatching { uriHandler.openUri(normalized) } },
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    if (linkEditing != null) {
                        TextButton(
                            onClick = {
                                state.removeLinkAtCaret()
                                linkPanelOpen = false
                            },
                            modifier = Modifier.testTag("${testTagPrefix}_link_remove"),
                        ) { Text("Remove link") }
                    }
                    TextButton(onClick = { linkPanelOpen = false }, modifier = Modifier.testTag("${testTagPrefix}_link_cancel")) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            val finalText = linkText.trim().ifBlank { normalized }
                            state.upsertLink(finalText, normalized, linkEditing)
                            linkPanelOpen = false
                        },
                        enabled = urlValid,
                        colors = ButtonDefaults.buttonColors(containerColor = RivoColors.PrimaryPurple),
                        modifier = Modifier.testTag("${testTagPrefix}_link_insert"),
                    ) {
                        Text(if (linkEditing != null) "Update" else "Insert")
                    }
                }
            }
        }

        // ------------------------------------------------------------ field
        BasicTextField(
            value = fieldValue,
            onValueChange = { state.onFieldValueChange(it) },
            textStyle = TextStyle(color = RivoColors.PrimaryText, fontSize = 15.sp, lineHeight = 21.sp),
            cursorBrush = SolidColor(RivoColors.PrimaryPurple),
            minLines = minLines,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${testTagPrefix}_input")
                .padding(horizontal = 12.dp, vertical = 10.dp),
            decorationBox = { inner ->
                if (state.text.isEmpty() && placeholder.isNotEmpty()) {
                    Text(placeholder, color = RivoColors.SecondaryText, fontSize = 15.sp)
                }
                inner()
            },
        )
    }
}

/** Local helper so palette swatches parse the same hex both sides use. 6-digit hex is padded to an opaque ARGB value. */
internal fun parseHexForUi(hex: String): androidx.compose.ui.graphics.Color {
    val cleaned = hex.removePrefix("#")
    val argb = if (cleaned.length == 6) "FF$cleaned" else cleaned
    return androidx.compose.ui.graphics.Color(argb.toLong(16))
}
