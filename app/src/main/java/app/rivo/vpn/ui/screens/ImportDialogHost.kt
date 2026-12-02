package app.rivo.vpn.ui.screens

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.fileformat.RivoFileFormat
import app.rivo.vpn.core.fileformat.RivoReadResult
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.ShareLinkCodec
import app.rivo.vpn.core.model.ShareLinkResult
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed class ImportDialogState {
    data object Idle : ImportDialogState()
    data object Reading : ImportDialogState()
    data class NeedPassword(val bytes: ByteArray, val error: String? = null) : ImportDialogState()
    data class Success(
        val title: String,
        val imported: List<VpnConfig>,
        val skippedDuplicates: Int,
        val expiresAt: Long?,
        val viaRecipient: Boolean,
        val viaPassword: Boolean,
        /** The sender's notice and channel link, shown right after import. */
        val message: String? = null,
        val link: String? = null,
        /** Duplicates that received the notice because the file carried one. */
        val updatedNotice: Int = 0,
    ) : ImportDialogState()

    data class Failure(
        val dialogTitle: String,
        val primaryMessage: String,
        val secondaryMessage: String? = null,
        val primaryColor: Color = RivoColors.PrimaryText,
    ) : ImportDialogState()
}

/** Reads at most [limit] bytes, so a huge shared file cannot exhaust memory. */
private fun readBounded(stream: java.io.InputStream, limit: Int): ByteArray {
    val buffer = java.io.ByteArrayOutputStream()
    val chunk = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val read = stream.read(chunk)
        if (read <= 0) break
        total += read
        if (total > limit) {
            throw java.io.IOException("File exceeds the $limit byte limit")
        }
        buffer.write(chunk, 0, read)
    }
    return buffer.toByteArray()
}

/** Cheap check so an unrelated file is rejected before any parsing. */
private fun startsWithRivoMagic(bytes: ByteArray): Boolean =
    bytes.size >= 4 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'V'.code.toByte() && bytes[3] == 'O'.code.toByte()

/** Opens the sender's channel link, adding https:// when the sender omitted it. */
private fun openNoticeLink(context: android.content.Context, raw: String) {
    val normalized = if (
        raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)
    ) {
        raw
    } else {
        "https://$raw"
    }
    runCatching {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(normalized))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure {
        android.widget.Toast.makeText(context, "Unable to open link", android.widget.Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun ImportDialogHost(graph: AppGraph) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pendingUris by graph.pendingImportUris.collectAsStateWithLifecycle()
    val pendingBytes by graph.pendingImportBytes.collectAsStateWithLifecycle()
    val pendingLinks by graph.pendingImportLinks.collectAsStateWithLifecycle()
    val headUri: Uri? = pendingUris.firstOrNull()
    val headBytes: ByteArray? = if (headUri == null) pendingBytes.firstOrNull() else null
    val headLink: String? = if (headUri == null && headBytes == null) pendingLinks.firstOrNull() else null

    var activeFromBytes by remember { mutableStateOf(false) }
    var dialogState by remember { mutableStateOf<ImportDialogState>(ImportDialogState.Idle) }

    suspend fun processFileBytes(bytes: ByteArray, password: String?) {
        val result = withContext(Dispatchers.IO) {
            RivoFileFormat.read(
                bytes = bytes,
                deviceToken = graph.deviceAccessToken,
                password = password,
            )
        }
        when (result) {
            is RivoReadResult.Success -> {
                val outcome = graph.configRepository.importConfigs(result.configs)
                graph.logRepository.info(
                    "Import",
                    "Imported ${outcome.imported.size} config(s) from \"${result.title}\" (${outcome.skippedDuplicates} duplicate(s) skipped)",
                )
                dialogState = ImportDialogState.Success(
                    title = result.title,
                    imported = outcome.imported,
                    skippedDuplicates = outcome.skippedDuplicates,
                    expiresAt = result.expiresAt,
                    viaRecipient = result.viaRecipient,
                    viaPassword = result.viaPassword,
                    // The file's notice used to be dropped here, so the
                    // recipient never saw the premium/channel link the sender
                    // put in the file — the entire point of sharing it.
                    message = result.message,
                    link = result.link,
                    updatedNotice = outcome.updatedNotice,
                )
            }
            RivoReadResult.PasswordRequired -> {
                dialogState = ImportDialogState.NeedPassword(bytes)
            }
            RivoReadResult.BadPassword -> {
                dialogState = ImportDialogState.Failure(
                    dialogTitle = "Import failed",
                    primaryMessage = "Incorrect password — the file was not modified.",
                )
            }
            RivoReadResult.AccessDenied -> {
                graph.logRepository.warn("Import", "Rejected recipient-restricted .rivo file (access denied)")
                dialogState = ImportDialogState.Failure(
                    dialogTitle = "Access Denied",
                    primaryMessage = "Access Denied — This RIVO file is not authorized for this device.",
                    secondaryMessage = "The exporter restricted this file to specific device access tokens. Ask them to re-export including this device's token (Settings → Device Access).",
                    primaryColor = RivoColors.Error,
                )
            }
            RivoReadResult.EmptyFile -> {
                dialogState = ImportDialogState.Failure(
                    dialogTitle = "Import failed",
                    primaryMessage = "The selected file is empty",
                )
            }
            RivoReadResult.Tampered -> {
                dialogState = ImportDialogState.Failure(
                    dialogTitle = "Import failed",
                    primaryMessage = "This file failed its integrity check — it may have been modified or damaged. Import rejected.",
                )
            }
            is RivoReadResult.InvalidFile -> {
                graph.logRepository.warn("Import", "Rejected invalid .rivo file: ${result.reason}")
                dialogState = ImportDialogState.Failure(
                    dialogTitle = "Import failed",
                    primaryMessage = "This is not a valid RIVO file (bad magic, structure or payload).",
                )
            }
            is RivoReadResult.UnsupportedVersion -> {
                dialogState = ImportDialogState.Failure(
                    dialogTitle = "Import failed",
                    primaryMessage = "This .rivo file uses a newer format version than this build supports.",
                )
            }
            RivoReadResult.FileExpired -> {
                dialogState = ImportDialogState.Failure(
                    dialogTitle = "Import failed",
                    primaryMessage = "This .rivo file has expired and can no longer be imported.",
                )
            }
            RivoReadResult.EmptyConfigs -> {
                dialogState = ImportDialogState.Failure(
                    dialogTitle = "Import failed",
                    primaryMessage = "This RIVO file contains no configurations",
                )
            }
        }
    }

    suspend fun importLink(link: String) {
        val protocol = ShareLinkCodec.detectProtocol(link)
        if (protocol == null) {
            dialogState = ImportDialogState.Failure(
                dialogTitle = "Import failed",
                primaryMessage = "This is not a supported share link.",
                secondaryMessage = "Paste a vless://, vmess://, trojan://, ss://, ssr://, hysteria2://, " +
                    "tuic://, wg://, socks:// or http:// link.",
            )
            return
        }
        when (val parsed = ShareLinkCodec.parse(link, protocol)) {
            is ShareLinkResult.Failure -> {
                dialogState = ImportDialogState.Failure(
                    dialogTitle = "Import failed",
                    primaryMessage = parsed.reason,
                )
            }
            is ShareLinkResult.Success -> {
                val candidate = parsed.config.copy(
                    sourceLink = link,
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis(),
                )
                val outcome = withContext(Dispatchers.IO) {
                    graph.configRepository.importConfigs(listOf(candidate))
                }
                graph.logRepository.info(
                    "Import",
                    "Imported ${outcome.imported.size} ${protocol.displayName} link(s) " +
                        "(${outcome.skippedDuplicates} duplicate(s) skipped)",
                )
                dialogState = ImportDialogState.Success(
                    title = "${protocol.displayName} link",
                    imported = outcome.imported,
                    skippedDuplicates = outcome.skippedDuplicates,
                    expiresAt = null,
                    viaRecipient = false,
                    viaPassword = false,
                )
            }
        }
    }

    LaunchedEffect(headUri, headBytes, headLink) {
        when {
            headLink != null -> {
                activeFromBytes = false
                dialogState = ImportDialogState.Reading
                importLink(headLink)
            }
            headUri != null -> {
                activeFromBytes = false
                dialogState = ImportDialogState.Reading
                // A tapped file is read defensively: this code path is reachable
                // from any file manager, so an oversized or unrelated file must
                // produce a clear message instead of an OutOfMemoryError.
                val readBytes = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(headUri)?.use { stream ->
                            readBounded(stream, RivoFileFormat.MAX_FILE_SIZE_BYTES)
                        }
                    }.getOrNull()
                }
                if (readBytes == null) {
                    dialogState = ImportDialogState.Failure(
                        dialogTitle = "Import failed",
                        primaryMessage = "Could not read the selected file.",
                        secondaryMessage = "RIVO files up to " +
                            "${RivoFileFormat.MAX_FILE_SIZE_BYTES / (1024 * 1024)} MB are supported.",
                    )
                } else if (readBytes.size < 4 || !startsWithRivoMagic(readBytes)) {
                    dialogState = ImportDialogState.Failure(
                        dialogTitle = "Not a RIVO file",
                        primaryMessage = "This file was not exported by Rivo.",
                        secondaryMessage = "Pick a .rivo file, or use Import inside the app.",
                    )
                } else {
                    processFileBytes(readBytes, password = null)
                }
            }
            headBytes != null -> {
                activeFromBytes = true
                dialogState = ImportDialogState.Reading
                processFileBytes(headBytes, password = null)
            }
            else -> {
                activeFromBytes = false
                dialogState = ImportDialogState.Idle
            }
        }
    }

    fun finishCurrent() {
        val wasBytes = activeFromBytes
        activeFromBytes = false
        dialogState = ImportDialogState.Idle
        if (headLink != null) {
            graph.consumeHeadImportLink()
        } else if (wasBytes) {
            graph.consumeHeadImportBytes()
        } else {
            graph.consumeHeadImportUri()
        }
    }

    when (val state = dialogState) {
        ImportDialogState.Idle -> Unit

        ImportDialogState.Reading -> {
            AlertDialog(
                onDismissRequest = {},
                containerColor = RivoColors.Card,
                title = { Text("Reading file…", fontWeight = FontWeight.Bold) },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp,
                            color = RivoColors.PrimaryPurple,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text("Validating container and decrypting")
                    }
                },
                confirmButton = {},
            )
        }

        is ImportDialogState.NeedPassword -> {
            var password by remember(state) { mutableStateOf("") }
            var fieldError by remember(state) { mutableStateOf(state.error) }
            AlertDialog(
                onDismissRequest = ::finishCurrent,
                containerColor = RivoColors.Card,
                title = { Text("Password-protected file", fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("This RIVO file is encrypted with a password. Enter it to import.")
                        OutlinedTextField(
                            value = password,
                            onValueChange = {
                                password = it
                                fieldError = null
                            },
                            label = { Text("Password") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            isError = fieldError != null,
                            supportingText = fieldError?.let { { Text(it, color = RivoColors.Error) } },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (password.length < 6) {
                                fieldError = "Password must be at least 6 characters"
                            } else {
                                dialogState = ImportDialogState.Reading
                                scope.launch {
                                    processFileBytes(state.bytes, password)
                                }
                            }
                        },
                    ) {
                        Text("Unlock", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = ::finishCurrent) {
                        Text("Cancel", color = RivoColors.SecondaryText)
                    }
                },
            )
        }

        is ImportDialogState.Success -> {
            AlertDialog(
                onDismissRequest = ::finishCurrent,
                containerColor = RivoColors.Card,
                title = { Text("Import complete", fontWeight = FontWeight.Bold) },
                text = {
                    Column(
                        // imePadding before verticalScroll, so the dialog body
                        // scrolls above the keyboard instead of under it.
                        modifier = Modifier
                            .imePadding()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "“${state.title}”",
                            fontWeight = FontWeight.Bold,
                            color = RivoColors.PrimaryText,
                        )
                        if (state.viaRecipient) {
                            Text(
                                text = "Authorized via this device's access token.",
                                color = RivoColors.Success,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            )
                        }
                        if (state.viaPassword) {
                            Text(
                                text = "Unlocked with password.",
                                color = RivoColors.Success,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            )
                        }
                        val notice = state.message?.trim()?.takeIf { it.isNotEmpty() }
                        val noticeLink = state.link?.trim()?.takeIf { it.isNotEmpty() }
                        if (notice != null || noticeLink != null) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = RivoColors.SoftPurple,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("import_sender_notice"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "From the sender",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = RivoColors.PrimaryPurpleDark,
                                    )
                                    if (notice != null) {
                                        Text(
                                            text = notice,
                                            fontSize = 13.sp,
                                            color = RivoColors.PrimaryText,
                                        )
                                    }
                                    if (noticeLink != null) {
                                        Text(
                                            text = noticeLink,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = RivoColors.PrimaryPurpleDark,
                                            textDecoration = TextDecoration.Underline,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { openNoticeLink(context, noticeLink) }
                                                .padding(vertical = 2.dp)
                                                .testTag("import_sender_notice_link"),
                                        )
                                        Text(
                                            text = "Tap to open in your browser or Telegram",
                                            fontSize = 10.sp,
                                            color = RivoColors.SecondaryText,
                                        )
                                    }
                                }
                            }
                        }
                        if (state.updatedNotice > 0) {
                            Text(
                                text = "${state.updatedNotice} existing configuration(s) updated with the sender's notice",
                                fontSize = 12.sp,
                                color = RivoColors.Success,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (state.imported.isNotEmpty()) {
                            Text(
                                text = "Imported (${state.imported.size})",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = RivoColors.PrimaryText,
                            )
                            state.imported.take(6).forEach { cfg ->
                                // A locked configuration must not reveal which protocol
                                // it is; the label was hardcoded to "DNSTT + SSH" for
                                // every protocol, which both lied and leaked.
                                Text(
                                    text = if (cfg.locked) {
                                        "• ${cfg.name} — locked"
                                    } else {
                                        "• ${cfg.name} — ${cfg.protocol.displayName}"
                                    },
                                    fontSize = 12.sp,
                                    color = RivoColors.PrimaryText,
                                )
                            }
                            if (state.imported.size > 6) {
                                Text(
                                    text = "…and ${state.imported.size - 6} more",
                                    fontSize = 12.sp,
                                    color = RivoColors.SecondaryText,
                                )
                            }
                        }
                        if (state.skippedDuplicates > 0) {
                            Text(
                                text = "${state.skippedDuplicates} duplicate(s) skipped",
                                color = RivoColors.Warning,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            )
                        }
                        state.expiresAt?.let { exp ->
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "File expiry: ${Formatters.formatDateTime(exp)}",
                                fontSize = 12.sp,
                                color = RivoColors.SecondaryText,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = ::finishCurrent) {
                        Text("Done", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                },
            )
        }

        is ImportDialogState.Failure -> {
            AlertDialog(
                onDismissRequest = ::finishCurrent,
                containerColor = RivoColors.Card,
                title = { Text(state.dialogTitle, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = state.primaryMessage,
                            color = state.primaryColor,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                        state.secondaryMessage?.let { sec ->
                            Text(
                                text = sec,
                                color = RivoColors.SecondaryText,
                                fontSize = 12.sp,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = ::finishCurrent) {
                        Text("OK", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                },
            )
        }
    }
}
