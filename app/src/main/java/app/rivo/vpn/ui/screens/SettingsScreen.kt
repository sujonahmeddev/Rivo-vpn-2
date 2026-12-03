package app.rivo.vpn.ui.screens

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.AppSettings
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.MessagePreset
import app.rivo.vpn.ui.components.RivoSectionLabel
import app.rivo.vpn.ui.components.RivoSwitch
import app.rivo.vpn.ui.components.rememberSayer
import app.rivo.vpn.ui.theme.LocalMotion
import app.rivo.vpn.ui.theme.RivoColors
import app.rivo.vpn.ui.theme.RivoEasing
import app.rivo.vpn.ui.theme.pressFeedback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    graph: AppGraph,
    onOpenPerApp: () -> Unit,
    onOpenSplitTunneling: () -> Unit,
    onOpenDeviceAccess: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // Confirmations go through the shell's snackbar, not a system Toast.
    // rememberSayer() keeps that surface when one exists and only falls back
    // to a Toast when this screen is composed outside the app shell.
    val say = rememberSayer()
    val scope = rememberCoroutineScope()
    val settings by graph.settingsDataStore.settingsFlow.collectAsStateWithLifecycle(initialValue = AppSettings())
    val loadedSettings by remember(graph) {
        graph.settingsDataStore.settingsFlow.map<AppSettings, AppSettings?> { it }
    }.collectAsStateWithLifecycle(initialValue = null)
    var exportFieldsInitialized by remember { mutableStateOf(false) }
    var exportMessage by remember { mutableStateOf("") }
    var exportLink by remember { mutableStateOf("") }
    var exportLabel by remember { mutableStateOf("") }
    var exportMessageEnabled by remember { mutableStateOf(true) }
    var presets by remember { mutableStateOf<List<MessagePreset>>(emptyList()) }
    // Which saved preset is open for editing; null means "a new one".
    var editingPresetId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(loadedSettings) {
        val snap = loadedSettings
        if (snap != null && !exportFieldsInitialized) {
            exportMessage = snap.exportMessage
            exportLink = snap.exportLink
            exportLabel = snap.exportLinkLabel
            exportMessageEnabled = snap.exportMessageEnabled
            presets = snap.messagePresets
            exportFieldsInitialized = true
        }
    }

    val installedVersionName = remember(context) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0),
                ).versionName
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }
        }.getOrNull() ?: "unknown"
    }

    var showDnsDialog by remember { mutableStateOf(false) }
    var showMtuDialog by remember { mutableStateOf(false) }
    var showTimeoutDialog by remember { mutableStateOf(false) }
    var showSsidsDialog by remember { mutableStateOf(false) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var showClearLogsDialog by remember { mutableStateOf(false) }
    var showEncryptionDetails by remember { mutableStateOf(false) }
    var showTransportDetails by remember { mutableStateOf(false) }
    var showStorageDetails by remember { mutableStateOf(false) }
    // "Preparing…" while the report is built, then a short "done" note that
    // clears itself so the row goes back to its normal subtitle.
    var sharing by remember { mutableStateOf<String?>(null) }
    var shareBusy by remember { mutableStateOf(false) }

    // Facts, not claims: read from the app's real state so the rows can never
    // drift away from what the code actually does.
    val isKeystoreBacked = remember(graph) { graph.isKeystoreBacked }
    val storageFacts = remember(context) { DiagnosticReport.storageFacts(context) }
    val savedConfigs by graph.configRepository.configsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val insecureConfigCount = remember(savedConfigs) {
        savedConfigs.count { it.tlsInsecureAllowed }
    }

    LaunchedEffect(sharing) {
        if (sharing != null && !shareBusy) {
            kotlinx.coroutines.delay(4_000)
            sharing = null
        }
    }

    fun shareReport() {
        if (shareBusy) return
        shareBusy = true
        sharing = "Preparing…"
        scope.launch {
            val result = runCatching {
                val report = DiagnosticReport.build(context, graph)
                withContext(Dispatchers.IO) { DiagnosticReport.share(context, report) }
            }
            sharing = result.fold(
                onSuccess = { "Report prepared — choose an app" },
                onFailure = { "Could not prepare the report: ${it.message ?: "unknown error"}" },
            )
            shareBusy = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            // imePadding() before verticalScroll: the scrollable viewport shrinks
            // to the space above the keyboard, so content can scroll up past it.
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp),
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Settings",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.ExtraBold,
            color = RivoColors.PrimaryText,
        )
        Spacer(modifier = Modifier.height(10.dp))

        // One section open at a time, so the screen is a short list of headings
        // instead of ~24 rows of scrolling. The open section survives leaving
        // and returning to the tab.
        var openSection by rememberSaveable { mutableStateOf(SettingsSection.GENERAL) }

        fun toggle(section: SettingsSection) {
            openSection = if (openSection == section) SettingsSection.NONE else section
        }

        SettingsSectionHeader(
            label = "Working",
            section = null,
            hint = "Every option below changes something immediately.",
            onToggle = {},
        )

        // GENERAL
        SettingsAccordion(
            section = SettingsSection.GENERAL,
            title = "General",
            summary = buildGeneralSummary(settings),
            openSection = openSection,
            onToggle = ::toggle,
            testTag = "settings_section_general",
        ) {
            SettingsSwitchRow(
                icon = Icons.Filled.Animation,
                title = "Animations",
                subtitle = null,
                checked = settings.animationsEnabled,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setAnimationsEnabled(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.Vibration,
                title = "Haptic feedback",
                subtitle = null,
                checked = settings.hapticFeedback,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setHapticFeedback(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            // Sound is split into three switches on purpose: "I want to hear it
            // connect" and "I want a click on every button" are different
            // wishes, and the second one is the one people turn off first.
            SettingsSwitchRow(
                icon = Icons.Filled.VolumeUp,
                title = "Sound effects",
                subtitle = "Taps, and the sounds below",
                checked = settings.soundEffectsEnabled,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setSoundEffectsEnabled(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.NotificationsActive,
                title = "Sound on connect",
                subtitle = "When the tunnel comes up",
                checked = settings.soundOnConnect,
                enabled = settings.soundEffectsEnabled,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setSoundOnConnect(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.ErrorOutline,
                title = "Sound on failure",
                subtitle = "When a connection fails",
                checked = settings.soundOnError,
                enabled = settings.soundEffectsEnabled,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setSoundOnError(it) } },
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // CONNECTION
        SettingsAccordion(
            section = SettingsSection.CONNECTION,
            title = "Connection",
            summary = buildConnectionSummary(settings),
            openSection = openSection,
            onToggle = ::toggle,
            testTag = "settings_section_connection",
        ) {
            SettingsSwitchRow(
                icon = Icons.Filled.PowerSettingsNew,
                title = "Auto connect",
                subtitle = "Connect on launch & boot",
                checked = settings.autoConnect,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setAutoConnect(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.Autorenew,
                title = "Auto reconnect",
                subtitle = "Retry on network change",
                checked = settings.autoReconnect,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setAutoReconnect(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.Dns,
                title = "DNS",
                subtitle = settings.dns,
                onClick = { showDnsDialog = true },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.SettingsEthernet,
                title = "MTU",
                subtitle = "${settings.mtu} bytes",
                onClick = { showMtuDialog = true },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.Timer,
                title = "Connect timeout",
                subtitle = "${settings.connectTimeoutSeconds}s",
                onClick = { showTimeoutDialog = true },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            val perAppSubtitle = if (!settings.perAppEnabled) {
                "All apps"
            } else {
                val modeLabel = if (settings.isIncludeMode) "Only" else "Exclude"
                "$modeLabel · ${settings.perAppPackages.size} apps"
            }
            SettingsNavRow(
                icon = Icons.Filled.Apps,
                title = "Per-app routing",
                subtitle = perAppSubtitle,
                onClick = onOpenPerApp,
            )
            HorizontalDivider(color = RivoColors.Hairline)
            val splitModeLabel = when {
                !settings.perAppEnabled -> "All apps use VPN"
                settings.isIncludeMode -> "Only selected apps"
                else -> "Selected apps bypass"
            }
            SettingsNavRow(
                icon = Icons.Filled.Router,
                title = "Smart Split Tunneling",
                subtitle = splitModeLabel,
                onClick = onOpenSplitTunneling,
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.Shield,
                title = "Kill switch",
                subtitle = "Blocks traffic if the tunnel drops.",
                checked = settings.killSwitchEnabled,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setKillSwitchEnabled(it) } },
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // AUTO-CONNECT RULES
        SettingsAccordion(
            section = SettingsSection.AUTO_CONNECT,
            title = "Auto-connect rules",
            summary = when {
                !settings.autoConnectWifi && !settings.autoConnectMobile -> "Off"
                settings.autoConnectWifi && settings.autoConnectMobile -> "Wi-Fi & mobile data"
                settings.autoConnectWifi -> "Wi-Fi only"
                else -> "Mobile data only"
            },
            openSection = openSection,
            onToggle = ::toggle,
            testTag = "settings_section_auto_connect",
        ) {
            SettingsSwitchRow(
                icon = Icons.Filled.Wifi,
                title = "On Wi-Fi",
                subtitle = null,
                checked = settings.autoConnectWifi,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setAutoConnectWifi(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.CellTower,
                title = "On mobile data",
                subtitle = null,
                checked = settings.autoConnectMobile,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setAutoConnectMobile(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            val ssidSubtitle = if (settings.autoConnectSsids.isEmpty()) {
                "None"
            } else {
                settings.autoConnectSsids.sorted().joinToString(", ")
            }
            SettingsNavRow(
                icon = Icons.Filled.Tune,
                title = "Selected Wi-Fi networks",
                subtitle = ssidSubtitle,
                onClick = { showSsidsDialog = true },
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // ACCESS TOKEN MANAGER
        SettingsAccordion(
            section = SettingsSection.ACCESS_TOKEN,
            title = "Access token",
            summary = "This device's token",
            openSection = openSection,
            onToggle = ::toggle,
            testTag = "settings_section_access_token",
        ) {
            SettingsNavRow(
                icon = Icons.Filled.Fingerprint,
                title = "Access token",
                subtitle = "View or copy device token",
                onClick = onOpenDeviceAccess,
                testTag = "settings_access_token",
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // MESSAGES — the library the Export screen draws its presets from.
        SettingsAccordion(
            section = SettingsSection.EXPORT_MESSAGE,
            title = "Messages",
            summary = when {
                !exportMessageEnabled -> "Off"
                presets.isEmpty() -> "No saved messages"
                presets.size == 1 -> "1 saved message"
                else -> "${presets.size} saved messages"
            },
            openSection = openSection,
            onToggle = ::toggle,
            testTag = "settings_section_export_message",
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Off only means "do not offer a message on the next export".
                // Files already sent keep the notice they were written with — it
                // lives inside the file, so this switch cannot recall it.
                SettingsSwitchRow(
                    icon = Icons.Filled.Email,
                    title = "Show message when exporting",
                    subtitle = if (exportMessageEnabled) {
                        "Export offers your saved messages."
                    } else {
                        "Export hides the message section. Sent files keep theirs."
                    },
                    checked = exportMessageEnabled,
                    onCheckedChange = { enabled ->
                        exportMessageEnabled = enabled
                        scope.launch { graph.settingsDataStore.setExportMessageEnabled(enabled) }
                    },
                    testTag = "settings_export_message_enabled",
                )

                if (exportMessageEnabled) {
                    if (presets.isEmpty()) {
                        Text(
                            text = "No saved messages yet. Write one below and tap Save — it is " +
                                "then one tap to reuse on every export.",
                            fontSize = 11.sp,
                            color = RivoColors.SecondaryText,
                        )
                    } else {
                        presets.forEach { preset ->
                            val isEditing = preset.id == editingPresetId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (isEditing) {
                                            editingPresetId = null
                                        } else {
                                            editingPresetId = preset.id
                                            exportMessage = preset.message
                                            exportLink = preset.link
                                            exportLabel = preset.label
                                        }
                                    }
                                    .testTag("settings_preset_${preset.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = preset.message.trim().ifBlank {
                                            preset.buttonLabel().ifBlank { "Link only" }
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = RivoColors.PrimaryText,
                                    )
                                    if (preset.label.trim().isNotEmpty()) {
                                        Text(
                                            text = "Button: ${preset.label.trim()}",
                                            fontSize = 11.sp,
                                            color = RivoColors.SecondaryText,
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        val removed = presets.filterNot { it.id == preset.id }
                                        presets = removed
                                        if (editingPresetId == preset.id) editingPresetId = null
                                        scope.launch {
                                            graph.settingsDataStore.setMessagePresets(removed)
                                            if (removed.isEmpty()) {
                                                graph.settingsDataStore.setActiveMessagePresetId("")
                                            }
                                        }
                                    },
                                    modifier = Modifier.testTag("settings_preset_delete_${preset.id}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Delete,
                                        contentDescription = "Delete saved message",
                                        tint = RivoColors.SecondaryText,
                                    )
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = exportMessage,
                        onValueChange = { value -> exportMessage = value },
                        label = { Text("Message") },
                        maxLines = 3,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = RivoColors.PrimaryPurple,
                            unfocusedBorderColor = RivoColors.Border,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_export_message_input"),
                    )
                    OutlinedTextField(
                        value = exportLink,
                        onValueChange = { value -> exportLink = value },
                        label = { Text("Link") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = RivoColors.PrimaryPurple,
                            unfocusedBorderColor = RivoColors.Border,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_export_link_input"),
                    )
                    // The button text, so the URL never has to be printed.
                    OutlinedTextField(
                        value = exportLabel,
                        onValueChange = { value -> exportLabel = value },
                        label = { Text("Button label") },
                        placeholder = { Text("e.g. chanel") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = RivoColors.PrimaryPurple,
                            unfocusedBorderColor = RivoColors.Border,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_export_label_input"),
                    )

                    val canSave = exportMessage.trim().isNotEmpty() || exportLink.trim().isNotEmpty()
                    Button(
                        onClick = {
                            val preset = MessagePreset(
                                id = editingPresetId
                                    ?: "preset-${System.currentTimeMillis().toString(36)}",
                                message = exportMessage.trim(),
                                link = exportLink.trim(),
                                label = exportLabel.trim(),
                            )
                            val updated = if (editingPresetId != null) {
                                presets.map { if (it.id == preset.id) preset else it }
                            } else {
                                presets + preset
                            }
                            presets = updated
                            editingPresetId = null
                            scope.launch {
                                graph.settingsDataStore.setMessagePresets(updated)
                                graph.settingsDataStore.setActiveMessagePresetId(preset.id)
                                // The plain fields are kept in step so a fresh
                                // install and an upgraded one behave the same.
                                graph.settingsDataStore.setExportMessage(preset.message)
                                graph.settingsDataStore.setExportLink(preset.link)
                                graph.settingsDataStore.setExportLinkLabel(preset.label)
                            }
                            // Same surface as every other confirmation in the
                            // app (see rememberSayer): a Toast ignored the app's
                            // colour and shape and landed over the bottom bar.
                            say("Message saved")
                        },
                        enabled = canSave,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = RivoColors.PrimaryPurple),
                        modifier = Modifier.testTag("settings_save_preset"),
                    ) {
                        Text(if (editingPresetId != null) "Update message" else "Save message")
                    }

                    Text(
                        text = "A saved message is offered on the Export screen. The recipient " +
                            "sees it right after importing and again on Home whenever they " +
                            "connect. It travels encrypted inside the file.",
                        fontSize = 11.sp,
                        color = RivoColors.SecondaryText,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // NOTIFICATIONS
        SettingsAccordion(
            section = SettingsSection.NOTIFICATIONS,
            title = "Notifications",
            summary = listOfNotNull(
                "Connection".takeIf { settings.notifyConnection },
                "Traffic".takeIf { settings.notifyTraffic },
                "Errors".takeIf { settings.notifyError },
            ).joinToString(", ").ifBlank { "All off" },
            openSection = openSection,
            onToggle = ::toggle,
            testTag = "settings_section_notifications",
        ) {
            SettingsSwitchRow(
                icon = Icons.Filled.Notifications,
                title = "Connection notifications",
                subtitle = null,
                checked = settings.notifyConnection,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setNotifyConnection(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.Notifications,
                title = "Traffic notifications",
                subtitle = null,
                checked = settings.notifyTraffic,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setNotifyTraffic(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.Notifications,
                title = "Error notifications",
                subtitle = null,
                checked = settings.notifyError,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setNotifyError(it) } },
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // SECURITY & PRIVACY — claims that are checked, plus the destructive actions
        SettingsAccordion(
            section = SettingsSection.SECURITY,
            title = "Security & privacy",
            summary = "Encryption, storage, logs",
            openSection = openSection,
            onToggle = ::toggle,
            testTag = "settings_section_security",
        ) {
            SettingsNavRow(
                icon = Icons.Filled.EnhancedEncryption,
                title = if (isKeystoreBacked) "Keystore-backed encryption" else "On-device encryption",
                subtitle = if (isKeystoreBacked) {
                    "AES-256-GCM · key in the device's Keystore"
                } else {
                    "AES-256-GCM · key file on this device"
                },
                onClick = { showEncryptionDetails = true },
                testTag = "settings_encryption_row",
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.VerifiedUser,
                title = "Transport verification",
                subtitle = insecureConfigCount?.let { count ->
                    if (count == 0) "On for every saved config" else "$count config(s) allow insecure TLS"
                } ?: "Checking saved configs…",
                onClick = { showTransportDetails = true },
                testTag = "settings_transport_row",
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.PrivacyTip,
                title = "Where my data lives",
                subtitle = "On this device only",
                onClick = { showStorageDetails = true },
                testTag = "settings_storage_row",
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.DeleteSweep,
                title = "Clear connection history",
                subtitle = null,
                onClick = { showClearHistoryDialog = true },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.DeleteSweep,
                title = "Clear logs",
                subtitle = null,
                onClick = { showClearLogsDialog = true },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.History,
                title = "Open log viewer",
                subtitle = null,
                onClick = onOpenLogs,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // DEBUG & DIAGNOSTICS — the report row used to just reopen the log
        // viewer, i.e. it did nothing its neighbour did not already do.
        SettingsAccordion(
            section = SettingsSection.DIAGNOSTICS,
            title = "Debug & diagnostics",
            summary = "Logs, diagnostic report",
            openSection = openSection,
            onToggle = ::toggle,
            testTag = "settings_section_diagnostics",
        ) {
            SettingsNavRow(
                icon = Icons.Filled.BugReport,
                title = "Debug logs",
                subtitle = "Connection & engine logs",
                onClick = onOpenLogs,
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.Info,
                title = "Export diagnostic report",
                subtitle = sharing ?: "Device info, settings and logs — no credentials",
                onClick = { shareReport() },
                testTag = "settings_diagnostic_report",
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // ABOUT
        SettingsAccordion(
            section = SettingsSection.ABOUT,
            title = "About Rivo VPN",
            summary = "v$installedVersionName · Apache-2.0",
            openSection = openSection,
            onToggle = ::toggle,
            testTag = "settings_section_about",
        ) {
            SettingsNavRow(
                icon = Icons.Filled.Info,
                title = "About Rivo VPN",
                subtitle = "v$installedVersionName · Apache-2.0",
                onClick = onOpenAbout,
                testTag = "settings_about",
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Kept at the bottom on purpose: it is honest about being unfinished,
        // instead of hiding behind a tap that does nothing.
        RivoSectionLabel("Not working yet")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
            SettingsInfoRow(
                icon = Icons.Filled.Language,
                title = "Language",
                subtitle = "English only for now — Bangla is planned",
                testTag = "settings_language_pending",
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "No analytics. No accounts. No tracker SDK.",
            style = MaterialTheme.typography.bodySmall,
            color = RivoColors.SecondaryText,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(28.dp))
    }

    // Encryption details: what is true on THIS device, not a marketing line.
    if (showEncryptionDetails) {
        AlertDialog(
            onDismissRequest = { showEncryptionDetails = false },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Stored credential encryption", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DetailFact("Algorithm", "AES-256-GCM, 128-bit tag")
                    DetailFact(
                        "Key protection",
                        if (isKeystoreBacked) {
                            "Android Keystore — the key cannot be copied out of this device"
                        } else {
                            "Key file on this device — this Android version (or this device's Keystore) has no AES support, so the older scheme is used"
                        },
                    )
                    DetailFact("What is encrypted", "Passwords, private keys, UUIDs, protocol settings")
                    DetailFact("Backups", "Disabled — the app's data is not copied to Google backups")
                    Text(
                        text = if (isKeystoreBacked) {
                            "Copying this app's data folder no longer exposes your credentials, because the key stays in the device's Keystore."
                        } else {
                            "On this device the key is a file. Someone with root access or a full data copy could read it. Moving to the Keystore needs Android 6.0 or newer."
                        },
                        fontSize = 12.sp,
                        color = RivoColors.SecondaryText,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showEncryptionDetails = false }) {
                    Text("Close", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                }
            },
        )
    }

    // Transport verification: the real guarantee per protocol, including the
    // cases where the user turned verification off.
    if (showTransportDetails) {
        AlertDialog(
            onDismissRequest = { showTransportDetails = false },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Transport verification", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .imePadding()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DetailFact("DNSTT + SSH", "SSH host key is pinned; a changed key is rejected")
                    DetailFact("SSH", "Host key pinning, same check as above")
                    DetailFact(
                        "VLESS · VMess · Trojan · Hysteria2 · TUIC",
                        "TLS certificate verified; REALITY uses the server's public key",
                    )
                    DetailFact("WireGuard", "Peer public key must match the configured key")
                    DetailFact(
                        "Insecure TLS",
                        if (insecureConfigCount == null) {
                            "Checking…"
                        } else if (insecureConfigCount == 0) {
                            "Off for every saved config"
                        } else {
                            "$insecureConfigCount saved config(s) have certificate checking turned off"
                        },
                    )
                    if ((insecureConfigCount ?: 0) > 0) {
                        Text(
                            text = "Those configurations are less safe: an attacker on the network could impersonate the server. Turn the option off in the config's editor when you do not need it.",
                            fontSize = 12.sp,
                            color = RivoColors.Warning,
                        )
                    }
                    Text(
                        text = "Verification cannot be checked for the currently running tunnel from here; for that, use Test connection on the configuration.",
                        fontSize = 11.sp,
                        color = RivoColors.SecondaryText,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showTransportDetails = false }) {
                    Text("Close", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                }
            },
        )
    }

    // Where the data lives: the actual paths and sizes of this install.
    if (showStorageDetails) {
        AlertDialog(
            onDismissRequest = { showStorageDetails = false },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Where my data lives", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DetailFact("App storage", storageFacts.filesDir)
                    DetailFact("Database", Formatters.formatBytes(storageFacts.databaseBytes))
                    DetailFact(
                        "Device key",
                        if (storageFacts.keystoreBacked) {
                            "Android Keystore (not a file)"
                        } else if (storageFacts.seedPresent) {
                            "Key file, encrypted with this device's Keystore where available"
                        } else {
                            "Not created yet"
                        },
                    )
                    DetailFact("Cloud", "Nothing is uploaded; there is no account and no analytics or tracker SDK in this app")
                    Text(
                        text = "Your .rivo files and your VPN traffic still leave the device when you choose to share them or connect — that is the point of a VPN. Nothing else does.",
                        fontSize = 12.sp,
                        color = RivoColors.SecondaryText,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showStorageDetails = false }) {
                    Text("Close", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                }
            },
        )
    }

    // Tunnel DNS resolver dialog
    if (showDnsDialog) {
        var customDns by remember(settings.dns) { mutableStateOf(settings.dns) }
        val presets = listOf(
            "1.1.1.1" to "Cloudflare",
            "1.0.0.1" to "Cloudflare secondary",
            "8.8.8.8" to "Google Public DNS",
            "9.9.9.9" to "Quad9",
        )
        AlertDialog(
            onDismissRequest = { showDnsDialog = false },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Tunnel DNS resolver", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { (ip, desc) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    customDns = ip
                                    scope.launch { graph.settingsDataStore.setDns(ip) }
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = settings.dns == ip,
                                onClick = {
                                    customDns = ip
                                    scope.launch { graph.settingsDataStore.setDns(ip) }
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = RivoColors.PrimaryPurple),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text(ip, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(desc, fontSize = 11.sp, color = RivoColors.SecondaryText)
                            }
                        }
                    }
                    OutlinedTextField(
                        value = customDns,
                        onValueChange = { customDns = it },
                        label = { Text("Custom IP") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            val clean = customDns.trim()
                            if (clean.isNotEmpty()) {
                                scope.launch { graph.settingsDataStore.setDns(clean) }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = RivoColors.SoftPurple),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Apply custom", color = RivoColors.PrimaryPurpleDark, fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDnsDialog = false }) {
                    Text("Done", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                }
            },
        )
    }

    // Tunnel MTU dialog
    if (showMtuDialog) {
        var customMtu by remember(settings.mtu) { mutableStateOf(settings.mtu.toString()) }
        var mtuError by remember { mutableStateOf<String?>(null) }
        val presets = listOf(
            1500 to "Standard Ethernet",
            1420 to "WireGuard-style headroom",
            1280 to "Safe for cellular/PPPoE",
            576 to "Maximum compatibility",
        )
        AlertDialog(
            onDismissRequest = { showMtuDialog = false },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Tunnel MTU", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { (valMtu, desc) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    customMtu = valMtu.toString()
                                    mtuError = null
                                    scope.launch { graph.settingsDataStore.setMtu(valMtu) }
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = settings.mtu == valMtu,
                                onClick = {
                                    customMtu = valMtu.toString()
                                    mtuError = null
                                    scope.launch { graph.settingsDataStore.setMtu(valMtu) }
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = RivoColors.PrimaryPurple),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text("$valMtu", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(desc, fontSize = 11.sp, color = RivoColors.SecondaryText)
                            }
                        }
                    }
                    OutlinedTextField(
                        value = customMtu,
                        onValueChange = { customMtu = it; mtuError = null },
                        label = { Text("Custom MTU (576–9000)") },
                        singleLine = true,
                        isError = mtuError != null,
                        supportingText = mtuError?.let { { Text(it, color = RivoColors.Error) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            val parsed = customMtu.trim().toIntOrNull()
                            if (parsed == null) {
                                mtuError = "Enter a valid number"
                            } else {
                                scope.launch { graph.settingsDataStore.setMtu(parsed) }
                                customMtu = AppSettings.clampMtu(parsed).toString()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = RivoColors.SoftPurple),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Apply custom", color = RivoColors.PrimaryPurpleDark, fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMtuDialog = false }) {
                    Text("Done", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                }
            },
        )
    }

    // Connect timeout dialog
    if (showTimeoutDialog) {
        var customSec by remember(settings.connectTimeoutSeconds) {
            mutableStateOf(settings.connectTimeoutSeconds.toString())
        }
        var timeoutError by remember { mutableStateOf<String?>(null) }
        val presets = listOf(5, 10, 15, 30)
        AlertDialog(
            onDismissRequest = { showTimeoutDialog = false },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Connect timeout", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { sec ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    customSec = sec.toString()
                                    timeoutError = null
                                    scope.launch { graph.settingsDataStore.setConnectTimeoutSeconds(sec) }
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = settings.connectTimeoutSeconds == sec,
                                onClick = {
                                    customSec = sec.toString()
                                    timeoutError = null
                                    scope.launch { graph.settingsDataStore.setConnectTimeoutSeconds(sec) }
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = RivoColors.PrimaryPurple),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("$sec seconds", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                    }
                    OutlinedTextField(
                        value = customSec,
                        onValueChange = { customSec = it; timeoutError = null },
                        label = { Text("Custom seconds (1–120)") },
                        singleLine = true,
                        isError = timeoutError != null,
                        supportingText = timeoutError?.let { { Text(it, color = RivoColors.Error) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            val parsed = customSec.trim().toIntOrNull()
                            if (parsed == null) {
                                timeoutError = "Enter a valid number"
                            } else {
                                scope.launch { graph.settingsDataStore.setConnectTimeoutSeconds(parsed) }
                                customSec = AppSettings.clampConnectTimeout(parsed).toString()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = RivoColors.SoftPurple),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Apply custom", color = RivoColors.PrimaryPurpleDark, fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTimeoutDialog = false }) {
                    Text("Done", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                }
            },
        )
    }

    // Selected Wi-Fi networks dialog
    if (showSsidsDialog) {
        var rawSsids by remember(settings.autoConnectSsids) {
            mutableStateOf(settings.autoConnectSsids.sorted().joinToString(", "))
        }
        AlertDialog(
            onDismissRequest = { showSsidsDialog = false },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Selected Wi-Fi networks", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Comma-separated SSIDs for auto-connect.",
                        style = MaterialTheme.typography.bodySmall,
                        color = RivoColors.SecondaryText,
                    )
                    OutlinedTextField(
                        value = rawSsids,
                        onValueChange = { rawSsids = it },
                        placeholder = { Text("HomeWiFi, OfficeNet") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val set = rawSsids.split(',')
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .toSet()
                        scope.launch { graph.settingsDataStore.setAutoConnectSsids(set) }
                        showSsidsDialog = false
                    },
                ) {
                    Text("Save", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSsidsDialog = false }) {
                    Text("Cancel", color = RivoColors.SecondaryText)
                }
            },
        )
    }

    // Clear history dialog
    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Clear connection history?", fontWeight = FontWeight.Bold) },
            text = {
                Text("Delete all recorded sessions from this device?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch { graph.historyRepository.clearAll() }
                        showClearHistoryDialog = false
                    },
                ) {
                    Text("Clear history", color = RivoColors.Error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) {
                    Text("Cancel", color = RivoColors.SecondaryText)
                }
            },
        )
    }

    // Clear logs dialog
    if (showClearLogsDialog) {
        AlertDialog(
            onDismissRequest = { showClearLogsDialog = false },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Clear logs?", fontWeight = FontWeight.Bold) },
            text = {
                Text("Delete stored logs from this device?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch { graph.logRepository.clearAll() }
                        showClearLogsDialog = false
                    },
                ) {
                    Text("Clear logs", color = RivoColors.Error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearLogsDialog = false }) {
                    Text("Cancel", color = RivoColors.SecondaryText)
                }
            },
        )
    }
}

/** Sections on the Settings screen; exactly one may be open at a time. */
private enum class SettingsSection {
    NONE, GENERAL, CONNECTION, AUTO_CONNECT, ACCESS_TOKEN,
    EXPORT_MESSAGE, NOTIFICATIONS, SECURITY, DIAGNOSTICS, ABOUT,
}

private fun buildGeneralSummary(settings: AppSettings): String {
    val parts = buildList {
        if (settings.animationsEnabled) add("Animations on") else add("Animations off")
        if (settings.hapticFeedback) add("haptics on") else add("haptics off")
    }
    return parts.joinToString(" · ")
}

private fun buildConnectionSummary(settings: AppSettings): String {
    val parts = buildList {
        add(if (settings.killSwitchEnabled) "Kill switch on" else "Kill switch off")
        add("DNS ${settings.dns.ifBlank { "default" }}")
        if (settings.autoConnect) add("auto connect")
    }
    return parts.joinToString(" · ")
}

/**
 * A heading row that expands to its content. Closed sections are a single line,
 * so the whole screen is short; the summary line keeps the current value visible
 * without opening anything.
 */
@Composable
private fun SettingsAccordion(
    section: SettingsSection,
    title: String,
    summary: String,
    openSection: SettingsSection,
    onToggle: (SettingsSection) -> Unit,
    testTag: String,
    content: @Composable () -> Unit,
) {
    val open = openSection == section
    val motionEnabled = LocalMotion.current.enabled
    val chevronRotation by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = tween(if (motionEnabled) 220 else 0, easing = RivoEasing),
        label = "accordionChevron",
    )
    val headerInteraction = remember { MutableInteractionSource() }
    Column(modifier = Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .pressFeedback(headerInteraction, pressedScale = 0.99f)
                .clickable(interactionSource = headerInteraction, indication = null) {
                    onToggle(section)
                }
                .testTag(testTag),
            shape = RoundedCornerShape(18.dp),
            color = Color.White,
            border = BorderStroke(1.dp, RivoColors.Border),
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = RivoColors.PrimaryText,
                        )
                        if (summary.isNotBlank()) {
                            Text(
                                text = summary,
                                fontSize = 12.sp,
                                color = RivoColors.SecondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    // The chevron turns, it does not swap: two different glyphs
                    // popping in read as a different control rather than the
                    // same one changing state.
                    Icon(
                        imageVector = Icons.Filled.ExpandMore,
                        contentDescription = if (open) "$title collapsed" else "$title expanded",
                        tint = RivoColors.SecondaryText,
                        modifier = Modifier.graphicsLayer { rotationZ = chevronRotation },
                    )
                }
                // The content grows and shrinks INSIDE the same white card, so
                // an open section still reads as one surface with its header.
                // (Growing it outside the card put the rows on the page
                // background, which looked like a separate list.)
                AnimatedVisibility(
                    visible = open,
                    enter = expandVertically(
                        animationSpec = tween(if (motionEnabled) 220 else 0, easing = RivoEasing),
                        expandFrom = Alignment.Top,
                    ) + fadeIn(tween(if (motionEnabled) 160 else 0, easing = RivoEasing)),
                    exit = shrinkVertically(
                        animationSpec = tween(if (motionEnabled) 160 else 0, easing = RivoEasing),
                        shrinkTowards = Alignment.Top,
                    ) + fadeOut(tween(if (motionEnabled) 100 else 0, easing = RivoEasing)),
                ) {
                    Column {
                        content()
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                }
            }
        }
    }
}

/** A plain label used to group the sections; carries no interactive behaviour. */
@Composable
private fun SettingsSectionHeader(
    label: String,
    section: SettingsSection?,
    hint: String,
    onToggle: (SettingsSection) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        RivoSectionLabel(label)
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = hint,
            fontSize = 11.sp,
            color = RivoColors.SecondaryText,
        )
        Spacer(modifier = Modifier.height(6.dp))
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = Color.White,
        border = BorderStroke(1.dp, RivoColors.Border),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String? = null,
    /** A dependent switch (e.g. the two sound sounds) dims with its master. */
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) RivoColors.PrimaryPurple else RivoColors.SecondaryText,
            modifier = Modifier.size(21.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = RivoColors.PrimaryText)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = RivoColors.SecondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        RivoSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier,
        )
    }
}

@Composable
private fun DetailFact(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = RivoColors.PrimaryText,
        )
        Text(
            text = value,
            fontSize = 12.sp,
            color = RivoColors.SecondaryText,
        )
    }
}

@Composable
private fun SettingsNavRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    testTag: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = RivoColors.PrimaryPurple,
            modifier = Modifier.size(21.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = RivoColors.PrimaryText)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = RivoColors.SecondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = title,
            tint = RivoColors.SecondaryText,
        )
    }
}

@Composable
private fun SettingsInfoRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    testTag: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = RivoColors.PrimaryPurple,
            modifier = Modifier.size(21.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = RivoColors.PrimaryText)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = RivoColors.SecondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
