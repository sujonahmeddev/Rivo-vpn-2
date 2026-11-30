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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Upload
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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.AppSettings
import app.rivo.vpn.ui.components.RivoSectionLabel
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    graph: AppGraph,
    onOpenPerApp: () -> Unit,
    onOpenSplitTunneling: () -> Unit,
    onOpenExportAll: () -> Unit,
    onOpenRestorePicker: () -> Unit,
    onOpenDeviceAccess: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by graph.settingsDataStore.settingsFlow.collectAsStateWithLifecycle(initialValue = AppSettings())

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
    var showExpiryDialog by remember { mutableStateOf(false) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var showClearLogsDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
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
                subtitle = "English (only language shipped in this build)",
                onClick = { showLanguageDialog = true },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.Animation,
                title = "Animations",
                subtitle = "Ring sweep, pulse and graph motion",
                checked = settings.animationsEnabled,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setAnimationsEnabled(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.Vibration,
                title = "Haptic feedback",
                subtitle = "Subtle vibration on connect/disconnect actions",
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
                subtitle = "Reconnect to the last configuration on app launch and after boot",
                checked = settings.autoConnect,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setAutoConnect(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.Autorenew,
                title = "Auto reconnect",
                subtitle = "Rebuild the tunnel automatically when the default network changes (up to 3 attempts)",
                checked = settings.autoReconnect,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setAutoReconnect(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.Dns,
                title = "DNS",
                subtitle = "Resolver used by the tunnel: ${settings.dns}",
                onClick = { showDnsDialog = true },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.SettingsEthernet,
                title = "MTU",
                subtitle = "Tunnel MTU: ${settings.mtu} bytes",
                onClick = { showMtuDialog = true },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.Timer,
                title = "Connect timeout",
                subtitle = "Engine handshake timeout: ${settings.connectTimeoutSeconds}s",
                onClick = { showTimeoutDialog = true },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            val perAppSubtitle = if (!settings.perAppEnabled) {
                "All traffic uses the tunnel — tap to choose apps to exclude or include"
            } else {
                val modeLabel = if (settings.isIncludeMode) "Only" else "Exclude"
                "$modeLabel selected · ${settings.perAppPackages.size} app(s) — applies on next connect"
            }
            SettingsNavRow(
                icon = Icons.Filled.Apps,
                title = "Per-app routing",
                subtitle = perAppSubtitle,
                onClick = onOpenPerApp,
            )
            HorizontalDivider(color = RivoColors.Hairline)
            val splitModeLabel = when {
                !settings.perAppEnabled -> "All apps use the VPN"
                settings.isIncludeMode -> "Only selected apps use the VPN"
                else -> "Selected apps bypass the VPN"
            }
            SettingsNavRow(
                icon = Icons.Filled.Router,
                title = "Smart Split Tunneling",
                subtitle = "$splitModeLabel — same routing, visual overview",
                onClick = onOpenSplitTunneling,
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.Shield,
                title = "Kill switch",
                subtitle = "If the tunnel dies unexpectedly, hold a blocking interface so traffic cannot leave unprotected. App-level protection — for OS lockdown also enable \"Block connections without VPN\" in Android's VPN settings for Rivo VPN.",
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
                subtitle = "Connect the saved configuration when a Wi-Fi network becomes the default (needs \"Auto connect\" on)",
                checked = settings.autoConnectWifi,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setAutoConnectWifi(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.CellTower,
                title = "On mobile data",
                subtitle = "Connect the saved configuration when a mobile data network becomes the default (needs \"Auto connect\" on)",
                checked = settings.autoConnectMobile,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setAutoConnectMobile(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            val ssidSubtitle = if (settings.autoConnectSsids.isEmpty()) {
                "None — tap to add network names (SSIDs) that always trigger a connection"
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
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Rules run while the app process is alive and after boot. Android can always stop background apps — no VPN app can guarantee a reaction while force-stopped.",
            fontSize = 11.sp,
            color = RivoColors.SecondaryText,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        Spacer(modifier = Modifier.height(16.dp))

        // CONFIG MANAGEMENT
        RivoSectionLabel("Config management")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
            SettingsInfoRow(
                icon = Icons.Filled.ContentCopy,
                title = "Import duplicates",
                subtitle = "Identical configurations (same protocol, host, port, user and SNI/path) are skipped automatically on import.",
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.Lock,
                title = "Password-protect exports",
                subtitle = "New .rivo exports require a password by default",
                checked = settings.exportPasswordProtection,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setExportPasswordProtection(it) } },
                testTag = "settings_export_password_switch",
            )
            HorizontalDivider(color = RivoColors.Hairline)
            val expirySub = if (settings.exportExpiryDays <= 0) {
                "No default expiry"
            } else {
                "Exports expire after ${settings.exportExpiryDays} days"
            }
            SettingsNavRow(
                icon = Icons.Filled.Timer,
                title = "Default export expiry",
                subtitle = expirySub,
                onClick = { showExpiryDialog = true },
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // BACKUP & RESTORE
        RivoSectionLabel("Backup & restore")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
            SettingsNavRow(
                icon = Icons.Filled.Upload,
                title = "Export configuration backup (.rivo)",
                subtitle = "Encrypt all configurations into a portable, optionally password-protected archive",
                onClick = onOpenExportAll,
                testTag = "settings_export_all",
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.FileDownload,
                title = "Restore from backup (.rivo)",
                subtitle = "Import a password-encrypted .rivo archive",
                onClick = onOpenRestorePicker,
                testTag = "settings_restore_backup",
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
                subtitle = "View, copy and understand this device's token — required for recipient-restricted .rivo files",
                onClick = onOpenDeviceAccess,
                testTag = "settings_access_token",
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // SECURITY
        RivoSectionLabel("Security")
        Spacer(modifier = Modifier.height(6.dp))
        SettingsCard {
            SettingsInfoRow(
                icon = Icons.Filled.EnhancedEncryption,
                title = "Encrypted storage",
                subtitle = "Passwords and private keys are stored on-device encrypted with AES-256-GCM (seed derived from this device). Nothing is uploaded.",
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsInfoRow(
                icon = Icons.Filled.VerifiedUser,
                title = "Transport verification",
                subtitle = "SSH host keys can be pinned by SHA-256 fingerprint (recommended); TLS transports verify certificates by default — insecure mode is explicit opt-in per configuration.",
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
                subtitle = "Show the persistent notification while the tunnel is up",
                checked = settings.notifyConnection,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setNotifyConnection(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.Notifications,
                title = "Traffic notifications",
                subtitle = "Include live byte counts in the notification",
                checked = settings.notifyTraffic,
                onCheckedChange = { scope.launch { graph.settingsDataStore.setNotifyTraffic(it) } },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsSwitchRow(
                icon = Icons.Filled.Notifications,
                title = "Error notifications",
                subtitle = "Alert when the tunnel drops or authentication fails",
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
                subtitle = "Configurations, history and logs never leave this device. No analytics, no accounts, no tracking.",
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.DeleteSweep,
                title = "Clear connection history",
                subtitle = "Delete all recorded session entries",
                onClick = { showClearHistoryDialog = true },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.DeleteSweep,
                title = "Clear logs",
                subtitle = "Delete stored connection and engine logs",
                onClick = { showClearLogsDialog = true },
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.History,
                title = "Open log viewer",
                subtitle = "Inspect or export the current logs",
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
                subtitle = "Ring-buffer of connection and engine logs — copy for support",
                onClick = onOpenLogs,
            )
            HorizontalDivider(color = RivoColors.Hairline)
            SettingsNavRow(
                icon = Icons.Filled.Info,
                title = "Export diagnostic report",
                subtitle = "Logs capture every engine and connection event; for live end-to-end probes use Tools → Connection Diagnostics",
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
                subtitle = "Version $installedVersionName — Apache-2.0",
                onClick = onOpenAbout,
                testTag = "settings_about",
            )
        }

        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "Rivo VPN • sujonahmeddev/Rivo-VPN\nNo analytics. No accounts. No cloud.",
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
                Text("This build ships English only. Additional languages can be added by translating res/values/strings.xml — see README.md.")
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
            "1.1.1.1" to "Cloudflare — fast, privacy-respecting",
            "1.0.0.1" to "Cloudflare (secondary)",
            "8.8.8.8" to "Google Public DNS",
            "9.9.9.9" to "Quad9 — blocks malicious domains",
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
                        text = "Comma-separated network names (SSIDs). Joining one of these networks triggers an auto-connect even when the generic Wi-Fi rule is off. Matching needs the SSID Android reports (Android 12+); on older versions only the generic rules apply.",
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

    // Default export expiry dialog
    if (showExpiryDialog) {
        val options = listOf(
            0 to "No expiry",
            7 to "7 days",
            30 to "30 days",
            90 to "90 days",
            365 to "1 year",
        )
        AlertDialog(
            onDismissRequest = { showExpiryDialog = false },
            containerColor = RivoColors.Card,
            title = { Text("Default export expiry", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    options.forEach { (days, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    scope.launch { graph.settingsDataStore.setExportExpiryDays(days) }
                                    showExpiryDialog = false
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = settings.exportExpiryDays == days,
                                onClick = {
                                    scope.launch { graph.settingsDataStore.setExportExpiryDays(days) }
                                    showExpiryDialog = false
                                },
                                colors = RadioButtonDefaults.colors(selectedColor = RivoColors.PrimaryPurple),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(label, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showExpiryDialog = false }) {
                    Text("Done", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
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
                Text("Every recorded session (configuration, duration, bytes transferred) will be deleted from this device.")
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
                Text("Stored connection and engine logs will be deleted from this device.")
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
    subtitle: String,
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
            Text(text = subtitle, fontSize = 12.sp, color = RivoColors.SecondaryText, lineHeight = 16.sp)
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
    subtitle: String,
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
            Text(text = subtitle, fontSize = 12.sp, color = RivoColors.SecondaryText, lineHeight = 16.sp)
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
    subtitle: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = RivoColors.PrimaryPurple,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(21.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = RivoColors.PrimaryText)
            Text(text = subtitle, fontSize = 12.sp, color = RivoColors.SecondaryText, lineHeight = 16.sp)
        }
    }
}
