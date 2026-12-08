package app.rivo.vpn.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rivo.vpn.core.model.MessagePreset
import app.rivo.vpn.ui.components.rememberSayer
import app.rivo.vpn.ui.theme.rememberRivoTap
import app.rivo.vpn.ui.theme.RivoColors
import app.rivo.vpn.ui.theme.pressFeedback

/**
 * The sender's note, as the recipient sees it.
 *
 * One component is used by all three surfaces — the import dialog, Home while a
 * file is active, and the Export screen's live preview — so the preview can
 * never drift away from what actually arrives.
 *
 * Design decisions that are deliberate, not decorative:
 *  * the 3dp violet bar on the left marks the block as "from someone else",
 *    which is the one thing a plain paragraph cannot say;
 *  * the button carries the sender's [MessagePreset.buttonLabel], never the URL.
 *    A raw `https://…` reads as a broken link and also exposes whatever tracking
 *    parameter the sender put on it;
 *  * the body truncates at four lines: a notice that fills the screen stops
 *    being a notice and starts being an advert.
 */
@Composable
fun SenderMessageCard(
    message: String,
    link: String = "",
    label: String = "",
    modifier: Modifier = Modifier,
    onLinkClick: ((String) -> Unit)? = null,
    /**
     * Structured JSON of the sender's message (see RichMessageCodec). When it
     * decodes, the body renders with the formatting the sender chose and inline
     * links tap through; when it is absent or unreadable, the plain [message]
     * text renders exactly as before.
     */
    rich: String? = null,
) {
    val context = LocalContext.current
    // Refusals ("no app can open this link") use the app's snackbar like every
    // other confirmation, instead of a system Toast drawn by another process.
    val say = rememberSayer()
    val body = message.trim()
    val rawLink = link.trim()
    val richDocument = remember(rich) { decodeRichMessage(rich) }
    val showRich = richDocument != null && richDocument.text.isNotBlank()
    val preset = MessagePreset(id = "inline", message = body, link = rawLink, label = label)
    val buttonText = preset.buttonLabel()
    val safe = MessagePreset.isSafeLink(rawLink)

    if (body.isEmpty() && richDocument?.text?.isNotBlank() != true && !safe) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            // Both layers are painted here, in order: the stripe, then the
            // gradient beside it. Modifier.background() would have covered the
            // stripe, because a later modifier draws on top of drawBehind.
            .drawBehind {
                val bar = 3.dp.toPx()
                drawRect(color = RivoColors.PrimaryPurple, size = Size(bar, size.height))
                drawRect(
                    brush = Brush.horizontalGradient(
                        listOf(RivoColors.SoftPurple, RivoColors.Card),
                        startX = bar,
                        endX = size.width,
                    ),
                    topLeft = Offset(bar, 0f),
                    size = Size(size.width - bar, size.height),
                )
            }
            .padding(start = 17.dp, end = 14.dp, top = 12.dp, bottom = 12.dp)
            .testTag("sender_message_card"),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(
            text = "FROM THE SENDER",
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 1.4.sp,
            color = RivoColors.PrimaryPurpleDark,
        )
        if (showRich) {
            RichMessageText(
                document = richDocument!!,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = RivoColors.PrimaryText,
                maxLines = 4,
            )
        } else if (body.isNotEmpty()) {
            Text(
                text = body,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = RivoColors.PrimaryText,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (safe && buttonText.isNotEmpty()) {
            LinkPill(
                text = buttonText,
                onClick = {
                    val normalized = MessagePreset.normalizeLink(rawLink)
                    if (onLinkClick != null) {
                        onLinkClick(normalized)
                    } else {
                        openSenderLink(context, normalized, onError = say)
                    }
                },
            )
        }
    }
}

@Composable
private fun LinkPill(text: String, onClick: () -> Unit) {
    // The button under the sender's note is the one place in the app a recipient
    // is asked to leave it, so it gets press feedback like every other control
    // rather than a ripple that the purple fill swallows.
    val interaction = remember { MutableInteractionSource() }
    val tap = rememberRivoTap()
    Box(
        modifier = Modifier
            // A long custom label must not push the arrow off the card.
            .widthIn(max = 240.dp)
            .clip(RoundedCornerShape(50))
            .background(RivoColors.PrimaryPurple)
            .pressFeedback(interaction, pressedScale = 0.95f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    tap()
                    onClick()
                },
            )
            .padding(horizontal = 16.dp, vertical = 9.dp)
            .testTag("sender_message_link"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = text,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "→",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Opens a sender-supplied link, refusing anything that is not http(s). */
fun openSenderLink(
    context: Context,
    raw: String,
    /**
     * How to report a refusal. Defaulted to a Toast so a headless caller (and
     * the existing tests) keeps working, but every screen passes the app's own
     * snackbar through [LocalFeedback] so this matches the rest of the app.
     */
    onError: (String) -> Unit = { message ->
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    },
) {
    if (!MessagePreset.isSafeLink(raw)) {
        onError("This link cannot be opened")
        return
    }
    val normalized = MessagePreset.normalizeLink(raw)
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(normalized))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (error: ActivityNotFoundException) {
        onError("No app can open this link")
    } catch (error: SecurityException) {
        onError("This link cannot be opened")
    }
}
