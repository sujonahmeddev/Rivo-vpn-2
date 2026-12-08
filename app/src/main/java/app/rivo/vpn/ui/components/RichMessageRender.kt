package app.rivo.vpn.ui.components

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalUriHandler
import app.rivo.vpn.core.model.MessageDocument
import app.rivo.vpn.core.model.MessageSpan
import app.rivo.vpn.core.model.MessageStyle
import app.rivo.vpn.core.model.MessageUrl
import app.rivo.vpn.core.model.RichMessageCodec
import app.rivo.vpn.ui.theme.RivoColors

/**
 * ARGB hex → Color; null when the stored value is not a colour. A 6-digit
 * `RRGGBB` value is padded to `FFRRGGBB` — without the alpha byte it would
 * parse as a 24-bit ARGB long and render fully transparent.
 */
private fun parseHexColor(value: String): Color? {
    val cleaned = value.removePrefix("#")
    val argb = when (cleaned.length) {
        6 -> "FF$cleaned"
        8 -> cleaned
        else -> return null
    }
    return runCatching { Color(argb.toLong(16)) }.getOrNull()
}

private val BULLET_MARKER = Regex("^•\\s+")
private val NUMBER_MARKER = Regex("^\\d+\\.\\s+")

private fun paragraphTextAlign(value: String): TextAlign = when (value) {
    "center" -> TextAlign.Center
    "right" -> TextAlign.Right
    "justify" -> TextAlign.Justify
    else -> TextAlign.Left
}

/**
 * Build the display AnnotatedString for [document].
 *
 * [linkAnnotations] adds real tappable `LinkAnnotation.Url`s — only URLs that
 * pass the http/https allowlist get one; anything else renders underlined but
 * inert, never opens. [searchRanges]/[currentSearchMatch] are the editor's
 * transient find-highlights; they never touch the document.
 * [tintMarkers] colours list marker glyphs, display only.
 */
fun buildMessageAnnotatedString(
    document: MessageDocument,
    linkAnnotations: Boolean = true,
    searchRanges: List<IntRange> = emptyList(),
    currentSearchMatch: IntRange? = null,
    tintMarkers: Boolean = true,
): AnnotatedString = buildAnnotatedString {
    append(document.text)

    // Paragraph styles first (alignment / hanging indent for list items).
    for (span in document.spans) {
        when (span.type) {
            MessageStyle.ALIGN -> addStyle(
                androidx.compose.ui.text.ParagraphStyle(textAlign = paragraphTextAlign(span.value)),
                span.start,
                span.end,
            )
            MessageStyle.LIST -> addStyle(
                androidx.compose.ui.text.ParagraphStyle(
                    textIndent = androidx.compose.ui.text.style.TextIndent(restLine = 14.sp),
                ),
                span.start,
                span.end,
            )
        }
    }

    // Inline character styles.
    for (span in document.spans) {
        when (span.type) {
            MessageStyle.BOLD -> addStyle(SpanStyle(fontWeight = FontWeight.Bold), span.start, span.end)
            MessageStyle.ITALIC -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), span.start, span.end)
            MessageStyle.UNDERLINE -> addStyle(SpanStyle(textDecoration = TextDecoration.Underline), span.start, span.end)
            MessageStyle.STRIKE -> addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), span.start, span.end)
            MessageStyle.HIGHLIGHT -> parseHexColor(span.value)?.let {
                addStyle(SpanStyle(background = it), span.start, span.end)
            }
            MessageStyle.COLOR -> parseHexColor(span.value)?.let {
                addStyle(SpanStyle(color = it), span.start, span.end)
            }
            MessageStyle.SIZE -> span.value.toFloatOrNull()?.let {
                addStyle(SpanStyle(fontSize = it.sp), span.start, span.end)
            }
            MessageStyle.LINK -> {
                val safe = MessageUrl.isSafeUrl(span.value)
                addStyle(
                    SpanStyle(
                        color = if (safe) RivoColors.PrimaryPurpleDark else RivoColors.SecondaryText,
                        textDecoration = TextDecoration.Underline,
                    ),
                    span.start,
                    span.end,
                )
                if (safe && linkAnnotations) {
                    addLink(
                        LinkAnnotation.Url(
                            span.value,
                            styles = TextLinkStyles(
                                style = SpanStyle(color = RivoColors.PrimaryPurpleDark),
                            ),
                        ),
                        span.start,
                        span.end,
                    )
                }
            }
        }
    }

    // Transient find highlights: display only, offsets identical to the text.
    for (range in searchRanges) {
        addStyle(
            SpanStyle(background = Color(0xFFFDE68A)),
            range.first,
            range.last + 1,
        )
    }
    currentSearchMatch?.let {
        addStyle(
            SpanStyle(background = Color(0xFFFCA34B)),
            it.first,
            it.last + 1,
        )
    }

    // Colour the list marker glyphs, display only.
    if (tintMarkers && document.spans.any { it.type == MessageStyle.LIST }) {
        document.text.split('\n').fold(0) { offset, line ->
            val marker = BULLET_MARKER.find(line)?.value ?: NUMBER_MARKER.find(line)?.value
            if (marker != null) {
                addStyle(
                    SpanStyle(color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold),
                    offset,
                    offset + marker.length,
                )
            }
            offset + line.length + 1
        }
    }
}

/** Decode a structured message blob; null when it is not usable. */
fun decodeRichMessage(raw: String?): MessageDocument? = RichMessageCodec.decodeDocument(raw)

/**
 * The sender's message as a reader sees it: formatted, wrapped, and with
 * tappable http(s) links. Link taps go through [LocalUriHandler]; anything
 * that is not a live http(s) URL was never made into a link annotation.
 */
@Composable
fun RichMessageText(
    document: MessageDocument,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    color: Color = Color.Unspecified,
    fontSize: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    lineHeight: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
) {
    val base = LocalTextStyle.current
    val context = androidx.compose.ui.platform.LocalContext.current
    // Every inline link tap routes through the same allowlist the rest of the
    // app uses: http(s) only, no browser → snackbar/Toast, never a crash.
    val safeUriHandler = remember {
        object : androidx.compose.ui.platform.UriHandler {
            override fun openUri(uri: String) {
                if (MessageUrl.isSafeUrl(uri)) {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(uri))
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }.onFailure {
                        android.widget.Toast.makeText(
                            context, "No app can open this link", android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                } else {
                    android.widget.Toast.makeText(
                        context, "This link cannot be opened", android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalUriHandler provides safeUriHandler,
    ) {
        Text(
            text = buildMessageAnnotatedString(document, linkAnnotations = true),
            style = base.copy(
                color = if (color == Color.Unspecified) base.color else color,
                fontSize = if (fontSize == androidx.compose.ui.unit.TextUnit.Unspecified) base.fontSize else fontSize,
                lineHeight = if (lineHeight == androidx.compose.ui.unit.TextUnit.Unspecified) base.lineHeight else lineHeight,
            ),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
    }
}
