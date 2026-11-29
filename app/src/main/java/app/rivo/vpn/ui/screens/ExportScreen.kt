package app.rivo.vpn.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rivo.vpn.AppGraph
import app.rivo.vpn.R
import app.rivo.vpn.core.fileformat.RivoExportOptions
import app.rivo.vpn.core.fileformat.RivoFileFormat
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.ui.components.GlassCard
import app.rivo.vpn.ui.components.ProtocolBadge
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportScreen(
    target: String,
    graph: AppGraph,
    onBack: () -> Unit,
    onExportSuccessSnackbar: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var resolving by remember { mutableStateOf(true) }
    var resolvedLabel by remember { mutableStateOf("") }
    var resolvedConfigs by remember { mutableStateOf<List<VpnConfig>>(emptyList()) }
    var resolvedCollectionName by remember { mutableStateOf<String?>(null) }

    var fileTitle by remember { mutableStateOf("Rivo backup") }
    var fileNameInput by remember { mutableStateOf("rivo-backup.rivo") }
    var fileNameEdited by remember { mutableStateOf(false) }
    var rivoMessage by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordError by remember { mutableStateOf<String?>(null) }

    var expiryDays by remember { mutableIntStateOf(0) }

    var launchingSaf by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var exportSuccessMessage by remember { mutableStateOf<String?>(null) }
    var exportCancelledMessage by remember { mutableStateOf<String?>(null) }
    var exportErrorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(target) {
        resolving = true
        val settings = graph.settingsDataStore.getSnapshot()
        expiryDays = settings.exportExpiryDays

        val all = graph.configRepository.getAllConfigsOnce()
        when {
            target == "all" -> {
                resolvedConfigs = all
                resolvedLabel = "All configurations (${all.size})"
                fileTitle = "Rivo backup"
            }
            target.startsWith("ids:") -> {
                val ids = target.removePrefix("ids:").split(',').filter { it.isNotBlank() }.toSet()
                val matched = all.filter { it.id in ids }
                resolvedConfigs = matched
                resolvedLabel = if (matched.size == 1) {
                    "Selected configuration"
                } else {
                    "Selected configurations (${matched.size})"
                }
                fileTitle = if (matched.size == 1) matched.first().name else "Rivo backup"
            }
            target.startsWith("collection:") -> {
                val colId = target.removePrefix("collection:")
                val col = graph.configRepository.getCollectionById(colId)
                val matched = all.filter { it.collectionId == colId }
                resolvedConfigs = matched
                resolvedCollectionName = col?.name
                resolvedLabel = "Collection “${col?.name ?: "Collection"}” (${matched.size})"
                fileTitle = col?.name?.takeIf { it.isNotBlank() } ?: "collection backup"
            }
            else -> {
                resolvedConfigs = emptyList()
                resolvedLabel = "Selection"
            }
        }
        if (!fileNameEdited) {
            fileNameInput = Formatters.ensureRivoFileName(fileTitle)
        }
        resolving = false
    }

    val cancelledStatus = stringResource(R.string.export_cancelled_status)

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        launchingSaf = false
        if (uri == null) {
            exportCancelledMessage = cancelledStatus
            exportErrorMessage = null
            exportSuccessMessage = null
            return@rememberLauncherForActivityResult
        }
        if (writing) return@rememberLauncherForActivityResult
        writing = true
        exportErrorMessage = null
        exportSuccessMessage = null
        exportCancelledMessage = null
        scope.launch {
            try {
                val now = System.currentTimeMillis()
                val expiresAt = if (expiryDays > 0) now + expiryDays.toLong() * 86_400_000L else null
                val titleToWrite = fileTitle.trim().ifBlank { "Rivo export" }
                val expectedFileName = Formatters.ensureRivoFileName(fileNameInput.ifBlank { titleToWrite })
                val bytes = withContext(Dispatchers.IO) {
                    RivoFileFormat.write(
                        configs = resolvedConfigs,
                        options = RivoExportOptions(
                            title = titleToWrite,
                            password = password,
                            expiresAt = expiresAt,
                            collectionName = resolvedCollectionName,
                            createdAt = now,
                            message = rivoMessage.trim().takeIf { it.isNotEmpty() },
                        ),
                    )
                }
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: error("Could not open destination file for writing")
                }
                val fileName = queryFileName(context, uri) ?: expectedFileName
                val kb = String.format(Locale.US, "%.1f", bytes.size / 1024.0)
                graph.logRepository.info(
                    "Export",
                    "Exported ${resolvedConfigs.size} config(s) to $fileName ($kb KB)",
                )
                exportSuccessMessage = "Saved $fileName ($kb KB)"
                onExportSuccessSnackbar(fileName)
            } catch (e: Exception) {
                exportErrorMessage = "Export failed: ${e.message ?: "unknown error"}"
            } finally {
                writing = false
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxSize(),
        ) {
            RivoTopBar(title = "Export .rivo", onBack = onBack)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            Text(
                text = "Everything is encrypted on-device (AES-256-GCM). Passwords never leave the device in plain text.",
                style = MaterialTheme.typography.bodySmall,
                color = RivoColors.SecondaryText,
            )

            // Included configurations card
            GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Included configurations",
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = RivoColors.PrimaryText,
                )
                Spacer(modifier = Modifier.height(8.dp))
                when {
                    resolving -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = RivoColors.PrimaryPurple)
                            Text("Resolving selection…", fontSize = 13.sp, color = RivoColors.SecondaryText)
                        }
                    }
                    resolvedConfigs.isEmpty() -> {
                        Text(
                            text = "Nothing to export — the selection resolved to zero configurations.",
                            color = RivoColors.Error,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                    }
                    else -> {
                        Text(
                            text = resolvedLabel,
                            color = RivoColors.PrimaryPurpleDark,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        val shown = resolvedConfigs.take(8)
                        shown.forEach { cfg ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "• ${cfg.name}",
                                    fontSize = 13.sp,
                                    color = RivoColors.PrimaryText,
                                    modifier = Modifier.weight(1f),
                                )
                                ProtocolBadge(cfg.protocol.displayName)
                            }
                        }
                        if (resolvedConfigs.size > 8) {
                            Text(
                                text = "…and ${resolvedConfigs.size - 8} more",
                                fontSize = 12.sp,
                                color = RivoColors.SecondaryText,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }

            if (!resolving && resolvedConfigs.isNotEmpty()) {
                val resolvedFilename = Formatters.ensureRivoFileName(fileNameInput.ifBlank { fileTitle })

                // File title
                OutlinedTextField(
                    value = fileTitle,
                    onValueChange = { newTitle ->
                        fileTitle = newTitle
                        if (!fileNameEdited) {
                            fileNameInput = Formatters.ensureRivoFileName(newTitle)
                        }
                    },
                    label = { Text("File title") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RivoColors.PrimaryPurple,
                        unfocusedBorderColor = RivoColors.Border,
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("export_title_input"),
                )

                // File name with automatic .rivo extension
                OutlinedTextField(
                    value = fileNameInput,
                    onValueChange = {
                        fileNameEdited = true
                        fileNameInput = it
                    },
                    label = { Text(stringResource(R.string.export_filename_label)) },
                    singleLine = true,
                    supportingText = {
                        Text(
                            text = stringResource(R.string.export_filename_helper, resolvedFilename),
                            color = RivoColors.SecondaryText,
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RivoColors.PrimaryPurple,
                        unfocusedBorderColor = RivoColors.Border,
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("export_filename_input"),
                )

                // Optional Message from RIVO
                OutlinedTextField(
                    value = rivoMessage,
                    onValueChange = { rivoMessage = it },
                    label = { Text(stringResource(R.string.export_message_label)) },
                    placeholder = { Text(stringResource(R.string.export_message_placeholder)) },
                    maxLines = 3,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RivoColors.PrimaryPurple,
                        unfocusedBorderColor = RivoColors.Border,
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("export_message_input"),
                )

                // Protection card (mandatory password encryption)
                GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            tint = RivoColors.PrimaryPurple,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Password encryption",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = RivoColors.PrimaryText,
                            )
                            Text(
                                text = "Every .rivo export is encrypted with AES-256-GCM using your password (PBKDF2-HMAC-SHA256)",
                                fontSize = 12.sp,
                                color = RivoColors.SecondaryText,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = {
                            password = it
                            passwordError = null
                        },
                        label = { Text("Password (min 6 characters)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        isError = passwordError != null,
                        supportingText = passwordError?.let { { Text(it, color = RivoColors.Error) } },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_password_input"),
                    )
                }

                // Expiry chips
                GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Expiry",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = RivoColors.PrimaryText,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            0 to "Never",
                            7 to "7 days",
                            30 to "30 days",
                            90 to "90 days",
                            365 to "1 year",
                        ).forEach { (days, label) ->
                            FilterChip(
                                selected = expiryDays == days,
                                onClick = { expiryDays = days },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = RivoColors.SoftPurple,
                                    selectedLabelColor = RivoColors.PrimaryPurpleDark,
                                ),
                            )
                        }
                    }
                }

                Button(
                    onClick = {
                        if (writing || launchingSaf) return@Button
                        if (password.length < 6) {
                            passwordError = "Password must be at least 6 characters"
                            return@Button
                        }
                        val suggested = Formatters.ensureRivoFileName(fileNameInput.ifBlank { fileTitle })
                        fileNameInput = suggested
                        launchingSaf = true
                        exportCancelledMessage = null
                        exportErrorMessage = null
                        runCatching {
                            createDocumentLauncher.launch(suggested)
                        }.onFailure { err ->
                            launchingSaf = false
                            exportErrorMessage = "Could not open file picker: ${err.message ?: "unavailable"}"
                        }
                    },
                    enabled = !writing && !launchingSaf,
                    colors = ButtonDefaults.buttonColors(containerColor = RivoColors.PrimaryPurple),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("export_submit_button"),
                ) {
                    if (writing) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Encrypting…", color = Color.White, fontWeight = FontWeight.Bold)
                    } else {
                        Icon(Icons.Filled.FileDownload, contentDescription = null, tint = Color.White)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Export .rivo", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }

                exportSuccessMessage?.let { msg ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = RivoColors.Success)
                        Text(msg, color = RivoColors.Success, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
                exportCancelledMessage?.let { msg ->
                    Text(msg, color = RivoColors.SecondaryText, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                }
                exportErrorMessage?.let { msg ->
                    Text(msg, color = RivoColors.Error, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

private fun queryFileName(context: android.content.Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull()
}
