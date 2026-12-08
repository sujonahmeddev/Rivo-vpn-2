package app.rivo.vpn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.MessageDocument
import app.rivo.vpn.core.model.RichMessageCodec
import app.rivo.vpn.core.model.SavedMessage
import app.rivo.vpn.ui.components.RichEditorState
import app.rivo.vpn.ui.components.RichTextEditor
import app.rivo.vpn.ui.components.SenderMessageCard
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.components.rememberSayer
import app.rivo.vpn.ui.theme.RivoColors
import java.util.UUID

/**
 * Create or edit a saved message: title + rich body, nothing else.
 *
 * `messageId == "new"` starts a fresh message; any other value loads the saved
 * message with that id. Saving writes through the independent saved-message
 * store — `createdAt` survives an edit, `modifiedAt` always moves forward, and
 * the document (formatting, links, timestamps) travels as one versioned blob.
 */
@Composable
fun MessageEditorScreen(
    graph: AppGraph,
    messageId: String,
    onBack: () -> Unit,
    onSaved: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val say = rememberSayer()
    val isNew = messageId == "new"

    var title by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(isNew) }
    var notFound by remember { mutableStateOf(false) }
    var createdAt by remember { mutableStateOf(0L) }
    val editorState = remember { RichEditorState() }

    LaunchedEffect(messageId) {
        if (isNew) return@LaunchedEffect
        val existing = graph.savedMessageStore.snapshot().firstOrNull { it.id == messageId }
        if (existing == null) {
            notFound = true
        } else {
            title = existing.title
            createdAt = existing.createdAt
            editorState.load(existing.document)
        }
        loaded = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
        ) {
            RivoTopBar(
                title = if (isNew) "New message" else "Edit message",
                subtitle = "Notices travel encrypted inside the file",
                onBack = onBack,
            )

            if (notFound) {
                Spacer(modifier = Modifier.height(24.dp))
                Text(
                    text = "That saved message no longer exists. It may have been deleted on this device.",
                    color = RivoColors.SecondaryText,
                    fontSize = 14.sp,
                )
                return@Column
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Spacer(modifier = Modifier.height(2.dp))

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(RichMessageCodec.MAX_TITLE_LENGTH) },
                    label = { Text("Title") },
                    placeholder = { Text("e.g. Premium channel notice") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RivoColors.PrimaryPurple,
                        unfocusedBorderColor = RivoColors.Border,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("message_editor_title"),
                )

                RichTextEditor(
                    state = editorState,
                    testTagPrefix = "message_editor",
                    minLines = 9,
                    placeholder = "Write the message your recipients will read…",
                )

                if (!isNew && createdAt > 0L) {
                    Text(
                        text = "Created ${Formatters.formatDateTime(createdAt)}",
                        fontSize = 11.sp,
                        color = RivoColors.SecondaryText,
                        modifier = Modifier.testTag("message_editor_created"),
                    )
                }

                val canSave = title.isNotBlank() || editorState.text.isNotBlank()
                Button(
                    onClick = {
                        val document = editorState.toDocument()
                        val trimmedText = document.text.trim()
                        if (trimmedText.isEmpty()) {
                            say("Write something before saving")
                            return@Button
                        }
                        val now = System.currentTimeMillis()
                        val resolvedTitle = title.trim().ifBlank { RichMessageCodec.titleFromText(trimmedText) }
                        val message = if (isNew) {
                            SavedMessage.create(
                                id = "msg-${UUID.randomUUID()}",
                                title = resolvedTitle,
                                document = document,
                                now = now,
                            )
                        } else {
                            SavedMessage(
                                id = messageId,
                                title = resolvedTitle,
                                createdAt = createdAt.takeIf { it > 0L } ?: now,
                                modifiedAt = now,
                                document = document,
                            )
                        }
                        // Explicit Dispatchers.Main: the composition scope's default
                        // dispatcher is not the thread the lifecycle registry
                        // recognizes as main under Robolectric, and onSaved()
                        // pops the back stack (NavBackStackEntry lifecycle).
                        scope.launch(kotlinx.coroutines.Dispatchers.Main) {
                            withContext(kotlinx.coroutines.Dispatchers.IO) {
                                graph.savedMessageStore.upsert(message)
                                // The export composer opens on the message the user
                                // just saved — the "write once, reuse on every
                                // export" promise.
                                graph.settingsDataStore.setActiveMessagePresetId(message.id)
                            }
                            say("Message saved")
                            onSaved()
                        }
                    },
                    enabled = canSave,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = RivoColors.PrimaryPurple),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("message_editor_save"),
                ) {
                    Text(if (isNew) "Save message" else "Update message")
                }

                // Live preview with the same component the recipient's import
                // dialog and Home draw, so what you see is what arrives.
                val previewDoc = editorState.document()
                if (previewDoc.text.isNotBlank()) {
                    Text(
                        text = "Recipient sees this",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = RivoColors.SecondaryText,
                    )
                    SenderMessageCard(
                        message = previewDoc.text,
                        rich = RichMessageCodec.encodeDocument(previewDoc),
                        modifier = Modifier.testTag("message_editor_preview"),
                    )
                }
            }
        }
    }
}
