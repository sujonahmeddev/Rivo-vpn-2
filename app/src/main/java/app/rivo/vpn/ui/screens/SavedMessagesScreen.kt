package app.rivo.vpn.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.SavedMessage
import app.rivo.vpn.ui.components.EmptyState
import app.rivo.vpn.ui.components.RichMessageText
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.components.rememberSayer
import app.rivo.vpn.ui.theme.RivoColors

/**
 * The saved-message library: every message the user prepared for future
 * exports, independent of any single file.
 *
 * Create / edit / preview / delete happen here (delete is per message, always
 * behind a confirmation, and never touches anything else). Editing opens the
 * full editor screen — this list is deliberately not an inline text field,
 * because a message has a title and formatting that two rows cannot hold.
 */
@Composable
fun SavedMessagesScreen(
    graph: AppGraph,
    onBack: () -> Unit,
    onNewMessage: () -> Unit,
    onEditMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val say = rememberSayer()
    val messages by graph.savedMessageStore.savedMessagesFlow.collectAsStateWithLifecycle(emptyList())
    var previewTarget by remember { mutableStateOf<SavedMessage?>(null) }
    var deleteTarget by remember { mutableStateOf<SavedMessage?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp),
        ) {
            RivoTopBar(
                title = "Saved messages",
                subtitle = "Reusable notices for your exports",
                onBack = onBack,
                actions = {
                    IconButton(
                        onClick = onNewMessage,
                        modifier = Modifier.testTag("saved_messages_add"),
                    ) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = "New saved message",
                            tint = RivoColors.PrimaryPurple,
                        )
                    }
                },
            )

            Spacer(modifier = Modifier.height(4.dp))

            if (messages.isEmpty()) {
                EmptyState(
                    icon = Icons.Filled.Email,
                    title = "No saved messages yet",
                    subtitle = "Write a notice once — pricing, channel, instructions — and reuse it on every export.",
                    actionLabel = "New message",
                    onAction = onNewMessage,
                    modifier = Modifier.testTag("saved_messages_empty"),
                )
                return@Box
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("saved_messages_list"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(messages, key = { it.id }) { message ->
                    SavedMessageRow(
                        message = message,
                        onPreview = { previewTarget = message },
                        onEdit = { onEditMessage(message.id) },
                        onDelete = { deleteTarget = message },
                    )
                }
                item { Spacer(modifier = Modifier.height(12.dp)) }
            }
        }
    }

    // Preview: exactly what the recipient will read, including formatting and
    // links. Links inside the preview are tappable on purpose — a preview that
    // hides where a link goes is not a preview.
    previewTarget?.let { message ->
        AlertDialog(
            onDismissRequest = { previewTarget = null },
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(message.title, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        RichMessageText(
                            document = message.document,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = RivoColors.PrimaryText,
                        )
                    }
                    HorizontalDivider(color = RivoColors.Hairline)
                    Text(
                        text = "Created ${Formatters.formatDateTime(message.createdAt)} · " +
                            "Modified ${Formatters.formatDateTime(message.modifiedAt)}",
                        fontSize = 11.sp,
                        color = RivoColors.SecondaryText,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        previewTarget = null
                        onEditMessage(message.id)
                    },
                    modifier = Modifier.testTag("saved_messages_preview_edit"),
                ) { Text("Edit") }
            },
            dismissButton = {
                TextButton(
                    onClick = { previewTarget = null },
                    modifier = Modifier.testTag("saved_messages_preview_close"),
                ) { Text("Close") }
            },
        )
    }

    // Deleting one message — nothing else is removed, and the dialog says so.
    deleteTarget?.let { message ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("Delete saved message?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "“${message.title}” will be deleted from this device. " +
                        "Files already sent keep the message they carried.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            val removed = graph.savedMessageStore.delete(message.id)
                            if (removed) say("Message deleted")
                        }
                        deleteTarget = null
                    },
                    modifier = Modifier.testTag("saved_messages_delete_confirm"),
                ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(
                    onClick = { deleteTarget = null },
                    modifier = Modifier.testTag("saved_messages_delete_cancel"),
                ) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SavedMessageRow(
    message: SavedMessage,
    onPreview: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = RivoColors.Card,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("saved_message_${message.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 12.dp, bottom = 8.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = message.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RivoColors.PrimaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Modified ${Formatters.formatDateTime(message.modifiedAt)}",
                    fontSize = 11.sp,
                    color = RivoColors.SecondaryText,
                )
                if (message.document.text.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    RichMessageText(
                        document = message.document,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = RivoColors.SecondaryText,
                        maxLines = 2,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    IconButton(
                        onClick = onPreview,
                        modifier = Modifier.size(36.dp).testTag("saved_message_preview_${message.id}"),
                    ) {
                        Icon(
                            Icons.Filled.Visibility,
                            contentDescription = "Preview saved message",
                            tint = RivoColors.SecondaryText,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.size(36.dp).testTag("saved_message_edit_${message.id}"),
                    ) {
                        Icon(
                            Icons.Filled.Edit,
                            contentDescription = "Edit saved message",
                            tint = RivoColors.SecondaryText,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(36.dp).testTag("saved_message_delete_${message.id}"),
                    ) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "Delete saved message",
                            tint = RivoColors.SecondaryText,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }
    }
}
