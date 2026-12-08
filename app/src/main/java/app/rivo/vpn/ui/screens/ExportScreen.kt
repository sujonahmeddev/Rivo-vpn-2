package app.rivo.vpn.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import app.rivo.vpn.ui.components.RivoButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import app.rivo.vpn.ui.components.RivoFilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import app.rivo.vpn.ui.components.RivoIconButton
import app.rivo.vpn.ui.components.RivoOutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import app.rivo.vpn.ui.components.RivoTextButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rivo.vpn.AppGraph
import app.rivo.vpn.R
import app.rivo.vpn.core.fileformat.RivoExportOptions
import app.rivo.vpn.core.fileformat.RivoFileFormat
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.RichMessageCodec
import app.rivo.vpn.core.model.SavedMessage
import app.rivo.vpn.core.model.MessagePreset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rivo.vpn.ui.components.RichEditorState
import app.rivo.vpn.ui.components.RichTextEditor
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.security.DeviceTokenCodec
import app.rivo.vpn.ui.components.GlassCard
import app.rivo.vpn.ui.components.ProtocolBadge
import app.rivo.vpn.ui.components.RivoSwitch
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.components.SenderMessageCard
import app.rivo.vpn.ui.components.rememberSayer
import app.rivo.vpn.ui.theme.RivoColors
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Neutral name used for a locked export, so the filename reveals nothing. */
private const val DEFAULT_EXPORT_NAME = "Rivo export"

/** Shorthand presets; anything else goes through the custom-days dialog. */
private val EXPIRY_PRESETS = listOf(
    0 to "Never",
    7 to "7 days",
    30 to "30 days",
    90 to "90 days",
    365 to "1 year",
)
private val EXPIRY_PRESET_DAYS = EXPIRY_PRESETS.map { it.first }.toSet()
private const val MAX_EXPIRY_DAYS = 3650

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
    // Confirmations go through the shell's snackbar, not a system Toast.
    // rememberSayer() keeps that surface when one exists and only falls back
    // to a Toast when this screen is composed outside the app shell.
    val say = rememberSayer()
    val scope = rememberCoroutineScope()

    var resolving by remember { mutableStateOf(true) }
    // True when the target resolved to nothing because everything in it was
    // locked. Kept in state, not in the effect, because the empty state is drawn
    // during composition.
    var lockedLeftOut by remember { mutableStateOf(false) }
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
    var showCustomExpiryDialog by remember { mutableStateOf(false) }
    // True when the selection already carries an expiry set by whoever exported
    // it. The recipient may re-export the file but cannot move that date.
    var expiryLockedBySender by remember { mutableStateOf(false) }
    // The exact instant the sender chose, so the read-only card can print it
    // without turning a day count back into a date (which could drift by a day).
    var senderExpiryAt by remember { mutableStateOf<Long?>(null) }
    var lockFileEnabled by remember { mutableStateOf(false) }
    // True when the switch is on because the selection contains a locked config
    // rather than because the user chose it.
    var lockForced by remember { mutableStateOf(false) }
    var exportLink by remember { mutableStateOf("") }
    var exportLabel by remember { mutableStateOf("") }
    // Which saved message (if any) is attached to this export. Picking one
    // never edits or deletes it — the ad-hoc editor hides while one is chosen.
    var selectedSavedMessageId by remember { mutableStateOf<String?>(null) }
    val savedMessages by graph.savedMessageStore.savedMessagesFlow
        .collectAsStateWithLifecycle(emptyList())
    val exportMessageState = remember { RichEditorState() }
    // Settings -> Messages -> "Show message when exporting". Off hides this
    // whole section; it never edits files already on someone's phone.
    var messageSectionEnabled by remember { mutableStateOf(false) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    var saveAsTitle by remember { mutableStateOf("") }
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
        // A locked configuration may be used but never re-shared, so it is not
        // exportable at all. Every branch below filters it out; this second look
        // at the resolved list is what actually decides, so a new target kind
        // added later cannot silently skip the rule.
        val hasLocked = all.any { it.locked }

        when {
            target == "all" -> {
                // Locked files are filtered out of every path, not just the
                // selection list: a collection (or "all") that happens to hold
                // one would otherwise carry it out in the same file.
                val shareable = VpnConfig.exportable(all)
                resolvedConfigs = shareable
                resolvedLabel = "All configurations (${shareable.size})"
                fileTitle = "Rivo backup"
            }
            target.startsWith("ids:") -> {
                val ids = target.removePrefix("ids:").split(',').filter { it.isNotBlank() }.toSet()
                val matched = VpnConfig.exportable(all.filter { it.id in ids })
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
                val matched = VpnConfig.exportable(all.filter { it.collectionId == colId })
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
        // Belt and braces: whatever the target said, nothing that was locked by
        // its sender may leave this screen.
        resolvedConfigs = VpnConfig.exportable(resolvedConfigs)
        lockedLeftOut = resolvedConfigs.isEmpty() && hasLocked

        // A derived title (a config or collection name) must never land in a
        // locked file's filename, because that name is visible to anyone who
        // receives the file. The user may still type a name of their own below.
        if (hasLocked) {
            fileTitle = DEFAULT_EXPORT_NAME
        }
        // A locked configuration already carries an expiry the sender set. Re-
        // exporting must never shorten or remove it, so the picker is pinned to
        // that value and the writer enforces the same floor again.
        val lockedExpiry = all.filter { it.locked }.mapNotNull { it.expiresAt }.maxOrNull()
        if (lockedExpiry != null) {
            val remainingDays = ((lockedExpiry - System.currentTimeMillis()) / 86_400_000L)
                .coerceAtLeast(1L)
                .toInt()
            expiryDays = remainingDays
            expiryLockedBySender = true
            senderExpiryAt = lockedExpiry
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
            val saved = graph.savedMessageStore.snapshot()
            messageSectionEnabled = snap.exportMessageEnabled
            // Resume on the saved message the user used last time, if it still
            // exists. Otherwise restore the per-export draft as plain text.
            val startingSaved = snap.activeMessagePresetId
                .takeIf { id -> saved.any { it.id == id } }
            if (startingSaved != null) {
                selectedSavedMessageId = startingSaved
            } else if (snap.exportMessage.isNotBlank()) {
                exportMessageState.load(
                    app.rivo.vpn.core.model.MessageDocument(text = snap.exportMessage),
                )
                exportLink = snap.exportLink
                exportLabel = snap.exportLinkLabel
            } else {
                exportLink = snap.exportLink
                exportLabel = snap.exportLinkLabel
            }
            prefillLoaded = true
        }
        resolving = false
    }

    /**
     * The (plain, structured-rich) pair the export should carry. A selected
     * saved message wins over whatever is typed in the ad-hoc editor; the
     * selected message itself is never modified.
     */
    fun currentMessagePayload(): Pair<String?, String?> {
        val saved = savedMessages.firstOrNull { it.id == selectedSavedMessageId }
        val document = saved?.document ?: run {
            val typed = exportMessageState.toDocument()
            if (typed.text.isBlank()) null else typed
        }
        val plain = document?.text?.trim()?.takeIf { it.isNotEmpty() }
        val rich = document?.let { app.rivo.vpn.core.model.RichMessageCodec.encodeDocument(it) }
        return plain to rich
    }

    fun buildExportOptions(
        now: Long,
        title: String = fileTitle,
        expiry: Int = expiryDays,
        message: String? = null,
        messageRich: String? = null,
        link: String = exportLink,
        label: String = exportLabel,
        lock: Boolean = lockFileEnabled,
        passwordValue: String? = if (passwordProtectEnabled) password else null,
        recipientList: List<String> = recipients,
    ): RivoExportOptions {
        // Both call sites (SAF export, QR share) get the message payload for free.
        val payload = if (message == null && messageRich == null) currentMessagePayload() else message to messageRich
        val effectiveMessage = payload.first
        val effectiveRich = payload.second
        val expiresAt = if (expiry > 0) now + expiry.toLong() * 86_400_000L else null
        // A locked file still carries the name the user typed. It is the one
        // thing the recipient may see (it is what they recognise in their file
        // manager), and the old code replaced it with a fixed "Locked RIVO file"
        // string, which also leaked that the file was locked.
        val titleToWrite = title.trim().ifBlank { DEFAULT_EXPORT_NAME }
        return RivoExportOptions(
            title = titleToWrite,
            password = passwordValue,
            recipients = recipientList,
            expiresAt = expiresAt,
            collectionName = resolvedCollectionName,
            createdAt = now,
            locked = lock,
            message = effectiveMessage?.trim()?.takeIf { it.isNotEmpty() },
            messageRich = effectiveRich,
            link = link.trim().takeIf { it.isNotEmpty() },
            // Only with a link: a label alone would reach the recipient as a
            // button that goes nowhere.
            linkLabel = label.trim().takeIf { it.isNotEmpty() && link.trim().isNotEmpty() },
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
                // Remember which saved message went into this file, so the
                // next export starts on it. A per-export note clears the
                // selection record instead of pointing at a stale preset.
                scope.launch { graph.settingsDataStore.setActiveMessagePresetId(selectedSavedMessageId ?: "") }
                val titleToWrite = options.title
                val expectedFileName = deriveExportFileName(titleToWrite)
                val exportProxies = withContext(Dispatchers.IO) {
                    graph.referencedProxiesForExport(resolvedConfigs)
                }
                val bytes = withContext(Dispatchers.IO) {
                    RivoFileFormat.write(
                        configs = resolvedConfigs,
                        options = options,
                        proxies = exportProxies,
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
                            // Two very different nothings: a selection that
                            // resolved to nothing, and a file the sender locked -
                            // which the user *has*, and can still use, but can
                            // never pass on.
                            Text(
                                text = if (lockedLeftOut) {
                                    "Locked by its sender — this file works, but it cannot be exported or passed on."
                                } else {
                                    "Nothing to export — the selection resolved to zero configurations."
                                },
                                color = if (lockedLeftOut) RivoColors.SecondaryText else RivoColors.Error,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                modifier = Modifier.testTag("export_locked_notice"),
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
                        // The sender names the file, locked or not. Only
                        // *derived* names are avoided, so a config or collection
                        // name never ends up in a locked file's filename unless
                        // the user typed it there.
                        value = fileTitle,
                        onValueChange = { fileTitle = it },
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

                    val senderExpiryLabel = senderExpiryAt?.let { at ->
                        "Expires on ${Formatters.formatDate(at)} · cannot be changed"
                    }

                    // A file whose sender locked it carries its own protection: a
                    // password, a recipient list and an expiry that belong to the
                    // sender, not to whoever forwards it. Offering those controls
                    // here would let a recipient re-key someone else's file, hand
                    // it to new people, or drop its expiry — so they are not
                    // rendered at all rather than shown disabled.
                    if (!expiryLockedBySender) {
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
                                RivoSwitch(
                                    checked = passwordProtectEnabled,
                                    onCheckedChange = { enabled ->
                                        passwordProtectEnabled = enabled
                                        if (!enabled) passwordError = null
                                    },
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
                                RivoButton(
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
                                                RivoIconButton(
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

                        // Expiry chips + an exact date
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
                                EXPIRY_PRESETS.forEach { (days, label) ->
                                    RivoFilterChip(
                                        selected = expiryDays == days,
                                        enabled = !expiryLockedBySender,
                                        onClick = { expiryDays = days },
                                        label = { Text(label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = RivoColors.SoftPurple,
                                            selectedLabelColor = RivoColors.PrimaryPurpleDark,
                                        ),
                                    )
                                }
                                RivoFilterChip(
                                    selected = expiryDays !in EXPIRY_PRESET_DAYS,
                                    enabled = !expiryLockedBySender,
                                    onClick = { showCustomExpiryDialog = true },
                                    label = {
                                        Text(
                                            if (expiryDays !in EXPIRY_PRESET_DAYS) "$expiryDays days" else "Custom…",
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = RivoColors.SoftPurple,
                                        selectedLabelColor = RivoColors.PrimaryPurpleDark,
                                    ),
                                    modifier = Modifier.testTag("export_expiry_custom_chip"),
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            // Always show the exact date: "7 days" alone leaves the
                            // recipient guessing, and a file that says "expires on"
                            // can be checked without doing arithmetic.
                            Text(
                                text = if (expiryDays > 0) {
                                    "Expires on " +
                                        Formatters.formatDate(
                                            System.currentTimeMillis() + expiryDays.toLong() * 86_400_000L,
                                        )
                                } else {
                                    "No expiry — the file can be imported at any time."
                                },
                                fontSize = 12.sp,
                                color = RivoColors.SecondaryText,
                                modifier = Modifier.testTag("export_expiry_summary"),
                            )
                        }
                    }

                    // The sender's expiry still has to be visible: a recipient
                    // needs to know the file will stop working, even though they
                    // cannot move the date.
                    if (expiryLockedBySender) {
                        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Event,
                                    contentDescription = null,
                                    tint = RivoColors.PrimaryPurple,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Sender's expiry",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        color = RivoColors.PrimaryText,
                                    )
                                    Text(
                                        text = senderExpiryLabel ?: "Set by the sender",
                                        fontSize = 12.sp,
                                        color = RivoColors.SecondaryText,
                                        modifier = Modifier.testTag("export_sender_expiry"),
                                    )
                                    // Read-only on purpose. A re-export is a
                                    // forwarding job, not a renegotiation:
                                    // letting this be shortened or removed
                                    // would make the sender's limit advisory.
                                    Text(
                                        text = "Recipients get this limit — cannot be changed",
                                        fontSize = 11.sp,
                                        color = RivoColors.SecondaryText,
                                    )
                                }
                            }
                        }
                    }

                    // The message. Hidden entirely when the user turned it off in
                    // Settings. Picking a saved message never edits or deletes it —
                    // the file only carries a copy. Otherwise a per-export message is
                    // written right here with the rich editor.
                    if (messageSectionEnabled) {
                        GlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "Message from you (optional)",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = RivoColors.PrimaryText,
                            )

                            if (savedMessages.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "Saved messages",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = RivoColors.SecondaryText,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    savedMessages.forEach { saved ->
                                        val selected = saved.id == selectedSavedMessageId
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (selected) {
                                                RivoColors.SoftPurple
                                            } else {
                                                RivoColors.Background
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    selectedSavedMessageId = if (selected) null else saved.id
                                                }
                                                .testTag("export_saved_message_${saved.id}"),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = saved.title,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        color = RivoColors.PrimaryText,
                                                    )
                                                    Text(
                                                        text = "Modified " + Formatters.formatDateTime(saved.modifiedAt),
                                                        fontSize = 10.sp,
                                                        color = RivoColors.SecondaryText,
                                                    )
                                                }
                                                if (selected) {
                                                    Icon(
                                                        Icons.Filled.Check,
                                                        contentDescription = "Selected",
                                                        tint = RivoColors.PrimaryPurple,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                            }

                            val selectedSaved = savedMessages.firstOrNull { it.id == selectedSavedMessageId }
                            if (selectedSaved != null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("export_using_saved_message"),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Using saved message",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = RivoColors.PrimaryPurpleDark,
                                        )
                                        Text(
                                            text = selectedSaved.title,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = RivoColors.PrimaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "Copied into the file; the saved message is not changed.",
                                            fontSize = 10.sp,
                                            color = RivoColors.SecondaryText,
                                        )
                                    }
                                    RivoIconButton(
                                        onClick = { selectedSavedMessageId = null },
                                        modifier = Modifier.testTag("export_clear_saved_selection"),
                                    ) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = "Use a different message",
                                            tint = RivoColors.SecondaryText,
                                        )
                                    }
                                }
                            } else {
                                RichTextEditor(
                                    state = exportMessageState,
                                    testTagPrefix = "export_message",
                                    minLines = 3,
                                    placeholder = "Write a message for this file…",
                                )
                                // Save this per-export note as a reusable message.
                                val typed = exportMessageState.text.trim()
                                val alreadySaved =
                                    typed.isNotEmpty() &&
                                        savedMessages.any { it.document.text.trim() == typed }
                                if (typed.isNotEmpty() && !alreadySaved) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = RivoColors.SoftPurple,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                saveAsTitle = app.rivo.vpn.core.model.RichMessageCodec
                                                    .titleFromText(exportMessageState.text)
                                                showSaveAsDialog = true
                                            }
                                            .testTag("export_save_preset"),
                                    ) {
                                        Text(
                                            text = "Save this message for next time",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = RivoColors.PrimaryPurpleDark,
                                            modifier = Modifier.padding(
                                                horizontal = 12.dp,
                                                vertical = 10.dp,
                                            ),
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = exportLink,
                                onValueChange = { exportLink = it },
                                label = { Text("Link (optional)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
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
                            Spacer(modifier = Modifier.height(10.dp))
                            // The word on the recipient's button. Without it the
                            // only honest option is to print the URL, which looks
                            // broken and shows tracking parameters.
                            OutlinedTextField(
                                value = exportLabel,
                                onValueChange = { exportLabel = it },
                                label = { Text("Button label (optional)") },
                                placeholder = { Text("e.g. chanel") },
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
                                    .testTag("export_label_input"),
                            )

                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = if (exportLink.isBlank()) {
                                    "The recipient sees this right after importing — and again on " +
                                        "Home every time they connect. It is encrypted inside the file; " +
                                        "neither text appears in plain form."
                                } else {
                                    "The recipient taps “" +
                                        MessagePreset(
                                            id = "preview",
                                            message = "",
                                            link = exportLink,
                                            label = exportLabel,
                                        ).buttonLabel() +
                                        "”. The address itself is never shown."
                                },
                                fontSize = 11.sp,
                                color = RivoColors.SecondaryText,
                            )
                        }

                        // What the recipient will actually see, drawn with the same
                        // component Home and the import dialog use, so the preview
                        // cannot drift from reality.
                        val (previewPlain, previewRich) = currentMessagePayload()
                        if (previewPlain != null || exportLink.isNotBlank()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Recipient sees this",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = RivoColors.SecondaryText,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            SenderMessageCard(
                                message = previewPlain.orEmpty(),
                                link = exportLink.trim(),
                                label = exportLabel.trim(),
                                rich = previewRich,
                            )
                        }

                        // Save-for-next-time dialog. Title defaults to the first
                        // line of the note; the document (formatting included)
                        // travels as one versioned blob.
                        if (showSaveAsDialog) {
                            AlertDialog(
                                onDismissRequest = { showSaveAsDialog = false },
                                shape = RoundedCornerShape(22.dp),
                                title = { Text("Save as new message?") },
                                text = {
                                    Column {
                                        Text(
                                            text = "It appears in Settings → Saved messages for one-tap reuse.",
                                            fontSize = 12.sp,
                                            color = RivoColors.SecondaryText,
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        OutlinedTextField(
                                            value = saveAsTitle,
                                            onValueChange = { saveAsTitle = it.take(120) },
                                            label = { Text("Title") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("export_save_title_input"),
                                        )
                                    }
                                },
                                confirmButton = {
                                    TextButton(
                                        onClick = {
                                            val doc = exportMessageState.toDocument()
                                            val now = System.currentTimeMillis()
                                            val title = saveAsTitle.trim().ifBlank {
                                                app.rivo.vpn.core.model.RichMessageCodec.titleFromText(doc.text)
                                            }
                                            val id = "msg-" + java.util.UUID.randomUUID().toString()
                                            scope.launch {
                                                graph.savedMessageStore.upsert(
                                                    app.rivo.vpn.core.model.SavedMessage.create(
                                                        id = id,
                                                        title = title,
                                                        document = doc,
                                                        now = now,
                                                    ),
                                                )
                                                say("Message saved")
                                            }
                                            selectedSavedMessageId = id
                                            showSaveAsDialog = false
                                        },
                                        modifier = Modifier.testTag("export_save_confirm"),
                                    ) { Text("Save") }
                                },
                                dismissButton = {
                                    TextButton(onClick = { showSaveAsDialog = false }) { Text("Cancel") }
                                },
                            )
                        }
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
                            RivoSwitch(
                                checked = lockFileEnabled,
                                enabled = !lockForced,
                                onCheckedChange = {
                                    if (!lockForced) lockFileEnabled = it
                                },
                                modifier = Modifier.testTag("export_lock_switch"),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RivoButton(
                            onClick = {
                                if (writing || launchingSaf) return@RivoButton
                                if (passwordProtectEnabled && password.length < 6) {
                                    passwordError = "Password must be at least 6 characters"
                                    return@RivoButton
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

                        RivoOutlinedButton(
                            onClick = {
                                if (writing || launchingSaf) return@RivoOutlinedButton
                                if (passwordProtectEnabled && password.length < 6) {
                                    passwordError = "Password must be at least 6 characters"
                                    return@RivoOutlinedButton
                                }
                                writing = true
                                exportErrorMessage = null
                                exportCancelledMessage = null
                                exportSuccessMessage = null
                                scope.launch(Dispatchers.Main) {
                                    try {
                                        val now = System.currentTimeMillis()
                                        val options = buildExportOptions(now)
                                        scope.launch { graph.settingsDataStore.setActiveMessagePresetId(selectedSavedMessageId ?: "") }
                                        val exportProxies = withContext(Dispatchers.IO) {
                                            graph.referencedProxiesForExport(resolvedConfigs)
                                        }
                                        val bytes = withContext(Dispatchers.IO) {
                                            RivoFileFormat.write(
                                                configs = resolvedConfigs,
                                                options = options,
                                                proxies = exportProxies,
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

    // Dialogs live in their own window; keeping this call at the screen root
    // (outside the scrolling Column) avoids nesting a dialog in a scroll layout.
    CustomExpiryDialog(
        visible = showCustomExpiryDialog,
        initialDays = expiryDays,
        onDismiss = { showCustomExpiryDialog = false },
        onConfirm = { days -> expiryDays = days },
    )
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

/**
 * The custom-expiry dialog, kept outside the scrolling form.
 *
 * Dialogs live in their own window, so rendering one deep inside a scrollable
 * Column only risks layout surprises; this composable is called next to the
 * screen root instead.
 */
@Composable
private fun CustomExpiryDialog(
    visible: Boolean,
    initialDays: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    if (!visible) return
    var daysInput by remember(initialDays) { mutableStateOf(initialDays.coerceAtLeast(1).toString()) }
    var inputError by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RivoColors.Card,
        shape = RoundedCornerShape(22.dp),
        title = { Text("Custom expiry", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("How many days from now should this file stop importing?")
                OutlinedTextField(
                    value = daysInput,
                    onValueChange = {
                        daysInput = it.filter(Char::isDigit).take(4)
                        inputError = null
                    },
                    label = { Text("Days (1–$MAX_EXPIRY_DAYS)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = inputError != null,
                    supportingText = inputError?.let { message ->
                        { Text(text = message, color = RivoColors.Error) }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("export_expiry_days_input"),
                )
            }
        },
        confirmButton = {
            RivoTextButton(
                onClick = {
                    val days = daysInput.toIntOrNull()
                    if (days == null || days < 1 || days > MAX_EXPIRY_DAYS) {
                        inputError = "Enter a number between 1 and $MAX_EXPIRY_DAYS"
                    } else {
                        onConfirm(days)
                        onDismiss()
                    }
                },
                modifier = Modifier.testTag("export_expiry_confirm"),
            ) {
                Text("Set", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            RivoTextButton(onClick = onDismiss) {
                Text("Cancel", color = RivoColors.SecondaryText)
            }
        },
    )
}
