package app.rivo.vpn.ui.screens

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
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
import app.rivo.vpn.ui.components.RivoSectionLabel
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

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
    val scope = rememberCoroutineScope()
    val settings by graph.settingsDataStore.settingsFlow.collectAsStateWithLifecycle(initialValue = AppSettings())
    val loadedSettings by remember(graph) {
        graph.settingsDataStore.settingsFlow.map<AppSettings, AppSettings?> { it }
    }.collectAsStateWithLifecycle(initialValue = null)
    var exportFieldsInitialized by remember { mutableStateOf(false) }
    var exportMessage by remember { mutableStateOf("") }
    var exportLink by remember { mutableStateOf("") }
    LaunchedEffect(loadedSettings) {
        val snap = loadedSettings
        if (snap != null && !exportFieldsInitialized) {
            exportMessage = snap.exportMessage
            exportLink = snap.exportLink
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

    var showLanguageDialog by remember { mutableStateOf(false) }
    var showDnsDialog by remember { mutableStateOf(false) }
    var showMtuDialog by remember { mutableStateOf(false) }
    var showTimeoutDialog by remember { mutableStateOf(false) }
    var showSsidsDialog by remember { mutableStateOf(false) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var showClearLogsDialog by remember { mutableStateOf(false) }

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
        Spacer(modifier = Modifier.height(14.dp))

        // GENERAL
        RivoSectionLabel("General")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
            SettingsNavRow(
                icon = Icons.Filled.Language,
                title = "Language",
                subtitle = "English",
                onClick = { showLanguageDialog = true },
            )
            HorizontalDivider(color = RivoColors.Hairline)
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
        }

        Spacer(modifier = Modifier.height(16.dp))

        // CONNECTION
        RivoSectionLabel("Connection")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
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

        Spacer(modifier = Modifier.height(16.dp))

        // AUTO-CONNECT RULES
        RivoSectionLabel("Auto-connect rules")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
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

        Spacer(modifier = Modifier.height(16.dp))

        // ACCESS TOKEN MANAGER
        RivoSectionLabel("Access Token Manager")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
            SettingsNavRow(
                icon = Icons.Filled.Fingerprint,
                title = "Access token",
                subtitle = "View or copy device token",
                onClick = onOpenDeviceAccess,
                testTag = "settings_access_token",
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // EXPORT MESSAGE
        RivoSectionLabel("Export message")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = exportMessage,
                    onValueChange = { value ->
                        exportMessage = value
                        scope.launch { graph.settingsDataStore.setExportMessage(value) }
                    },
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
                    onValueChange = { value ->
                        exportLink = value
                        scope.launch { graph.settingsDataStore.setExportLink(value) }
                    },
                    label = { Text("Channel link") },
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
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // SECURITY
        RivoSectionLabel("Security")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
            SettingsInfoRow(
                icon = Icons.Filled.EnhancedEncryption,
                title = "Encrypted storage",
                subtitle = "On-device AES-256-GCM",
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsInfoRow(
                icon = Icons.Filled.VerifiedUser,
                title = "Transport verification",
                subtitle = "Host key & TLS verification",
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // NOTIFICATIONS
        RivoSectionLabel("Notifications")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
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

        Spacer(modifier = Modifier.height(16.dp))

        // PRIVACY
        RivoSectionLabel("Privacy")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
            SettingsInfoRow(
                icon = Icons.Filled.PrivacyTip,
                title = "Local data only",
                subtitle = "No analytics or tracking",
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

        Spacer(modifier = Modifier.height(16.dp))

        // DEBUG & DIAGNOSTICS
        RivoSectionLabel("Debug & diagnostics")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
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
                subtitle = "Open logs for diagnostics",
                onClick = onOpenLogs,
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // ABOUT
        RivoSectionLabel("About")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
            SettingsNavRow(
                icon = Icons.Filled.Info,
                title = "About Rivo VPN",
                subtitle = "v$installedVersionName · Apache-2.0",
                onClick = onOpenAbout,
                testTag = "settings_about",
            )
        }

        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "No analytics. No accounts. No cloud.",
            style = MaterialTheme.typography.bodySmall,
            color = RivoColors.SecondaryText,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(28.dp))
    }

    // Language dialog
    if (showLanguageDialog) {
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            containerColor = RivoColors.Card,
            title = { Text("Language", fontWeight = FontWeight.Bold) },
            text = {
                Text("English only in this build.")
            },
            confirmButton = {
                TextButton(onClick = { showLanguageDialog = false }) {
                    Text("OK", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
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
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = RivoColors.PrimaryPurple,
            ),
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier,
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
