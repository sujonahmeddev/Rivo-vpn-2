package app.rivo.vpn.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rivo.vpn.AppGraph
import app.rivo.vpn.R
import app.rivo.vpn.core.fileformat.RivoExportOptions
import app.rivo.vpn.core.fileformat.RivoFileFormat
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.security.DeviceTokenCodec
import app.rivo.vpn.ui.components.GlassCard
import app.rivo.vpn.ui.components.ProtocolBadge
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Neutral name used for a locked export, so the filename reveals nothing. */
private const val LOCKED_EXPORT_NAME = "Locked RIVO file"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportScreen(
    target: String,
    graph: AppGraph,
    onBack: () -> Unit,
    onExportSuccessSnackbar: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenQrShare: () -> Unit = {},
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var resolving by remember { mutableStateOf(true) }
    var resolvedLabel by remember { mutableStateOf("") }
    var resolvedConfigs by remember { mutableStateOf<List<VpnConfig>>(emptyList()) }
    var resolvedCollectionName by remember { mutableStateOf<String?>(null) }

    var fileTitle by remember { mutableStateOf("Rivo backup") }
    var passwordProtectEnabled by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var passwordError by remember { mutableStateOf<String?>(null) }

    var recipientInput by remember { mutableStateOf("") }
    var recipientError by remember { mutableStateOf<String?>(null) }
    var recipients by remember { mutableStateOf<List<String>>(emptyList()) }

    var expiryDays by remember { mutableIntStateOf(0) }
    var lockFileEnabled by remember { mutableStateOf(false) }
    // True when the switch is on because the selection contains a locked config
    // rather than because the user chose it.
    var lockForced by remember { mutableStateOf(false) }
    var exportMessage by remember { mutableStateOf("") }
    var exportLink by remember { mutableStateOf("") }
    var prefillLoaded by remember { mutableStateOf(false) }

    var launchingSaf by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var exportSuccessMessage by remember { mutableStateOf<String?>(null) }
    var exportCancelledMessage by remember { mutableStateOf<String?>(null) }
    var exportErrorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(target) {
        resolving = true
        passwordProtectEnabled = false
        expiryDays = 0
        lockFileEnabled = false

        val all = graph.configRepository.getAllConfigsOnce()
        // A locked configuration may be used but never re-shared: exporting it again
        // wrote a payload whose `locked` flag came from the switch alone, so an
        // "unlocked" export of a locked config could leak protocol, host and
        // credentials. Locked configs stay in, still locked, and are never re-exported
        // as viewable.
        val hasLocked = all.any { it.locked }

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
        // Any locked config in the selection forces the export to stay locked.
        if (hasLocked && !lockFileEnabled) {
            lockFileEnabled = true
            lockForced = true
        } else if (!hasLocked && lockForced) {
            lockFileEnabled = false
            lockForced = false
        }

        if (!prefillLoaded) {
            val snap = graph.settingsDataStore.getSnapshot()
            exportMessage = snap.exportMessage
            exportLink = snap.exportLink
            prefillLoaded = true
        }
        resolving = false
    }

    fun buildExportOptions(now: Long): RivoExportOptions {
        val expiresAt = if (expiryDays > 0) now + expiryDays.toLong() * 86_400_000L else null
        val titleToWrite = if (lockForced) LOCKED_EXPORT_NAME else fileTitle.trim().ifBlank { "Rivo export" }
        return RivoExportOptions(
            title = titleToWrite,
            password = if (passwordProtectEnabled) password else null,
            recipients = recipients,
            expiresAt = expiresAt,
            collectionName = resolvedCollectionName,
            createdAt = now,
            locked = lockFileEnabled,
            message = exportMessage.trim().takeIf { it.isNotEmpty() },
            link = exportLink.trim().takeIf { it.isNotEmpty() },
        )
    }

    val cancelledStatus = stringResource(R.string.export_cancelled_status)

    val createDocumentLauncher = rememberLauncherForActivityResult(
        // A named RIVO type lets file managers show the file as Rivo's own and
        // hand it straight back to the app; it is declared in the manifest too.
        contract = ActivityResultContracts.CreateDocument("application/x-rivo")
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
        scope.launch(Dispatchers.Main) {
            try {
                val now = System.currentTimeMillis()
                val options = buildExportOptions(now)
                val titleToWrite = options.title
                val expectedFileName = deriveExportFileName(titleToWrite)
                val bytes = withContext(Dispatchers.IO) {
                    RivoFileFormat.write(
                        configs = resolvedConfigs,
                        options = options,
                    )
                }
                val fileName = withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: error("Could not open destination file for writing")
                    val resolvedName = queryFileName(context, uri) ?: expectedFileName
                    val kb = String.format(Locale.US, "%.1f", bytes.size / 1024.0)
                    graph.logRepository.info(
                        "Export",
                        "Exported ${resolvedConfigs.size} config(s) to $resolvedName ($kb KB)",
                    )
                    resolvedName to kb
                }
                exportSuccessMessage = "Saved ${fileName.first} (${fileName.second} KB)"
                onExportSuccessSnackbar(fileName.first)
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
            .navigationBarsPadding()
            // Keyboard: shrink the outer box so the inner scroller stops above
            // the keyboard instead of above the navigation bar.
            .imePadding(),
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = RivoColors.PrimaryPurple,
                                )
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
                                    ProtocolBadge(cfg.badgeLabel)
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
                    // File title
                    OutlinedTextField(
                        // A locked export is named after nothing: its filename is
                        // visible in any file manager, so config/collection names
                        // must not appear there.
                        value = if (lockForced) LOCKED_EXPORT_NAME else fileTitle,
                        onValueChange = { if (!lockForced) fileTitle = it },
                        enabled = !lockForced,
                        label = { Text(if (lockForced) "File title (fixed while locked)" else "File title") },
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

                    // Protection card (Switch controlled by exportPasswordProtection)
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
                                    text = "Password protect",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    color = RivoColors.PrimaryText,
                                )
                                Text(
                                    text = "Require a password to open",
                                    fontSize = 12.sp,
                                    color = RivoColors.SecondaryText,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = passwordProtectEnabled,
                                onCheckedChange = { enabled ->
                                    passwordProtectEnabled = enabled
                                    if (!enabled) passwordError = null
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = RivoColors.PrimaryPurple,
                                ),
                                modifier = Modifier.testTag("export_password_switch"),
                            )
                        }

                        if (passwordProtectEnabled) {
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
                    }

                    // Recipients (optional)
                    GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Recipients (optional)",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = RivoColors.PrimaryText,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Empty = anyone can open.",
                            fontSize = 12.sp,
                            color = RivoColors.SecondaryText,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            OutlinedTextField(
                                value = recipientInput,
                                onValueChange = {
                                    recipientInput = it.uppercase(Locale.US)
                                    recipientError = null
                                },
                                label = { Text("RIVO1-XXXX-…") },
                                singleLine = true,
                                isError = recipientError != null,
                                supportingText = recipientError?.let { { Text(it, color = RivoColors.Error) } },
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = RivoColors.PrimaryPurple,
                                    unfocusedBorderColor = RivoColors.Border,
                                    focusedContainerColor = Color.White,
                                    unfocusedContainerColor = Color.White,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("export_recipient_input"),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = {
                                    val normalized = DeviceTokenCodec.normalize(recipientInput)
                                    when {
                                        normalized == null -> {
                                            recipientError =
                                                "Not a valid RIVO token (expected RIVO1-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX)"
                                        }
                                        normalized in recipients -> {
                                            recipientError = "Recipient already added"
                                        }
                                        else -> {
                                            recipients = recipients + normalized
                                            recipientInput = ""
                                            recipientError = null
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = RivoColors.PrimaryPurple),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .size(48.dp)
                                    .testTag("export_add_recipient_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = "Add recipient",
                                    tint = Color.White,
                                )
                            }
                        }

                        if (recipients.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                recipients.forEachIndexed { index, token ->
                                    val truncated = "${token.take(14)}…${token.takeLast(4)}"
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = RivoColors.SoftPurple,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Fingerprint,
                                                contentDescription = null,
                                                tint = RivoColors.PrimaryPurple,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = truncated,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.sp,
                                                color = RivoColors.PrimaryPurpleDark,
                                                modifier = Modifier.weight(1f),
                                            )
                                            IconButton(
                                                onClick = { recipients = recipients.filterNot { it == token } },
                                                modifier = Modifier.testTag("export_remove_recipient_$index"),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Delete,
                                                    contentDescription = "Remove recipient",
                                                    tint = RivoColors.Error,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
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

                    // Optional message + link
                    GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Message (optional)",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = RivoColors.PrimaryText,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = exportMessage,
                            onValueChange = { exportMessage = it },
                            label = { Text("Message (optional)") },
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
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = exportLink,
                            onValueChange = { exportLink = it },
                            label = { Text("Link (optional)") },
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
                                .testTag("export_link_input"),
                        )
                    }

                    // Lock file switch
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
                                    text = "Lock file",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    color = RivoColors.PrimaryText,
                                )
                                Text(
                                    text = if (lockForced) {
                                        "Always on: the selection contains a locked configuration."
                                    } else {
                                        "Usable, but not viewable or editable."
                                    },
                                    fontSize = 12.sp,
                                    color = RivoColors.SecondaryText,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = lockFileEnabled,
                                enabled = !lockForced,
                                onCheckedChange = {
                                    if (!lockForced) lockFileEnabled = it
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = RivoColors.PrimaryPurple,
                                ),
                                modifier = Modifier.testTag("export_lock_switch"),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                if (writing || launchingSaf) return@Button
                                if (passwordProtectEnabled && password.length < 6) {
                                    passwordError = "Password must be at least 6 characters"
                                    return@Button
                                }
                                val suggested = deriveExportFileName(fileTitle)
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
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier
                                .weight(1f)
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
                                Text("Encrypting…", color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1)
                            } else {
                                Icon(Icons.Filled.FileDownload, contentDescription = null, tint = Color.White)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    "Export .rivo",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                if (writing || launchingSaf) return@OutlinedButton
                                if (passwordProtectEnabled && password.length < 6) {
                                    passwordError = "Password must be at least 6 characters"
                                    return@OutlinedButton
                                }
                                writing = true
                                exportErrorMessage = null
                                exportCancelledMessage = null
                                exportSuccessMessage = null
                                scope.launch(Dispatchers.Main) {
                                    try {
                                        val now = System.currentTimeMillis()
                                        val options = buildExportOptions(now)
                                        val bytes = withContext(Dispatchers.IO) {
                                            RivoFileFormat.write(
                                                configs = resolvedConfigs,
                                                options = options,
                                            )
                                        }
                                        graph.setPendingQrShare(options.title, bytes)
                                        onOpenQrShare()
                                    } catch (e: Exception) {
                                        exportErrorMessage = "QR generation failed: ${e.message ?: "unknown error"}"
                                    } finally {
                                        writing = false
                                    }
                                }
                            },
                            enabled = !writing && !launchingSaf,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.5.dp, RivoColors.PrimaryPurple),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .testTag("export_share_qr_button"),
                        ) {
                            Icon(Icons.Filled.QrCode2, contentDescription = null, tint = RivoColors.PrimaryPurple)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                "Share as QR",
                                color = RivoColors.PrimaryPurple,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (recipients.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = RivoColors.WarningTintBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("export_recipient_self_warning"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Warning,
                                    contentDescription = null,
                                    tint = RivoColors.Warning,
                                    modifier = Modifier
                                        .padding(top = 2.dp)
                                        .size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Only selected devices can open this file.",
                                    fontSize = 12.sp,
                                    color = RivoColors.PrimaryText,
                                    lineHeight = 16.sp,
                                )
                            }
                        }
                    }

                    exportSuccessMessage?.let { msg ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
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

internal fun deriveExportFileName(title: String): String {
    val trimmed = title.trim()
    val base = if (trimmed.isEmpty()) {
        "rivo-export"
    } else {
        trimmed.replace(Regex("[^A-Za-z0-9._-]+"), "-")
            .lowercase(Locale.US)
            .ifEmpty { "rivo-export" }
    }
    return "$base.rivo"
}

private fun queryFileName(context: android.content.Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull()
}
