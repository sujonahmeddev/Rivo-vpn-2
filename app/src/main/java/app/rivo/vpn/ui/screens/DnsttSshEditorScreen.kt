package app.rivo.vpn.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QuestionMark
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.EngineValidator
import app.rivo.vpn.ui.components.DnsHelpDialog
import app.rivo.vpn.ui.components.RivoGradientPillButton
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun DnsttSshEditorScreen(
    graph: AppGraph,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()

    var remarks by rememberSaveable { mutableStateOf("DNSTT + SSH") }
    var dnsAddress by rememberSaveable { mutableStateOf("8.8.8.8") }
    var nameserver by rememberSaveable { mutableStateOf("") }
    var publicKey by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    var sshPort by rememberSaveable { mutableStateOf("22") }
    var dnsTransport by rememberSaveable { mutableStateOf("udp") }
    var dohUrl by rememberSaveable { mutableStateOf("https://dns.google/dns-query") }
    var hostKeyFingerprint by rememberSaveable { mutableStateOf("") }
    var keepAlive by rememberSaveable { mutableStateOf("30") }
    var timeout by rememberSaveable { mutableStateOf("15") }
    var privateKey by rememberSaveable { mutableStateOf("") }

    var validationErrors by remember { mutableStateOf<List<String>>(emptyList()) }
    var showHelpDialog by remember { mutableStateOf(false) }

    fun clearErrors() {
        if (validationErrors.isNotEmpty()) validationErrors = emptyList()
    }

    fun buildCandidateConfig(): VpnConfig {
        val now = System.currentTimeMillis()
        val extras = linkedMapOf<String, String>()
        extras[VpnConfig.EXTRA_NAMESERVER] = nameserver.trim()
        extras[VpnConfig.EXTRA_PUBLIC_KEY] = publicKey.trim()
        extras[VpnConfig.EXTRA_SSH_PORT] = sshPort.trim().ifBlank { "22" }
        extras[VpnConfig.EXTRA_DNS_TRANSPORT] = dnsTransport
        if (dnsTransport == "doh") {
            extras[VpnConfig.EXTRA_DOH_URL] = dohUrl.trim()
        }
        if (hostKeyFingerprint.isNotBlank()) {
            extras[VpnConfig.EXTRA_HOST_KEY_FINGERPRINT] = hostKeyFingerprint.trim()
        }
        extras[VpnConfig.EXTRA_KEEP_ALIVE] = keepAlive.trim().ifBlank { "30" }
        extras[VpnConfig.EXTRA_TIMEOUT] = timeout.trim().ifBlank { "15" }
        if (privateKey.isNotBlank()) {
            extras[VpnConfig.EXTRA_PRIVATE_KEY] = privateKey.trim()
        }

        val defaultPort = if (dnsTransport == "dot") 853 else 53
        val (_, parsedPort) = Formatters.parseHostAndOptionalPort(dnsAddress.trim(), defaultPort)

        return VpnConfig(
            id = UUID.randomUUID().toString(),
            name = remarks.trim(),
            protocol = VpnProtocol.DNSTT,
            host = dnsAddress.trim(),
            port = (parsedPort ?: defaultPort).coerceIn(1, 65535),
            username = username.trim(),
            password = password,
            createdAt = now,
            updatedAt = now,
            extras = extras,
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState()),
    ) {
        // 8.1 Purple wave header band + top header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(RivoColors.SoftPurple, RivoColors.Background)
                    )
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("editor_back"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = RivoColors.PrimaryText,
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "DNSTT + SSH",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp,
                            color = RivoColors.PrimaryText,
                        )
                        Text(
                            text = "Configuration",
                            fontSize = 12.sp,
                            color = RivoColors.SecondaryText,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(RivoColors.PrimaryPurple)
                            .clickable { showHelpDialog = true }
                            .testTag("editor_help"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.QuestionMark,
                            contentDescription = "DNS Address help",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, RivoColors.Border),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(RivoColors.PrimaryGradient),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Terminal,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "DNSTT + SSH",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = RivoColors.PrimaryText,
                            )
                            Text(
                                text = "Configure your server details",
                                fontSize = 12.sp,
                                color = RivoColors.SecondaryText,
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 8.2 Six primary fields in exact order
            EditorCardField(
                label = "Remarks",
                value = remarks,
                onValueChange = { remarks = it; clearErrors() },
                placeholder = "e.g. My SSH Server",
                leadingIcon = Icons.Filled.Edit,
                testTag = "field_remarks",
            )

            EditorCardField(
                label = "DNS address",
                value = dnsAddress,
                onValueChange = { dnsAddress = it; clearErrors() },
                placeholder = "8.8.8.8",
                leadingIcon = Icons.Filled.Public,
                labelTrailing = {
                    Icon(
                        imageVector = Icons.Filled.QuestionMark,
                        contentDescription = "DNS Address help",
                        tint = RivoColors.PrimaryPurple,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { showHelpDialog = true },
                    )
                },
                testTag = "field_dns_address",
            )

            EditorCardField(
                label = "Nameserver",
                value = nameserver,
                onValueChange = { nameserver = it; clearErrors() },
                placeholder = "ns.example.com",
                leadingIcon = Icons.Filled.Dns,
                testTag = "field_nameserver",
            )

            EditorCardField(
                label = "Public key",
                value = publicKey,
                onValueChange = { input ->
                    val filtered = input.filter { c ->
                        c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
                    }
                    publicKey = filtered
                    clearErrors()
                },
                placeholder = "64 hex digits",
                leadingIcon = Icons.Filled.Key,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
                testTag = "field_public_key",
            )

            EditorCardField(
                label = "Username",
                value = username,
                onValueChange = { username = it; clearErrors() },
                placeholder = "Enter username",
                leadingIcon = Icons.Filled.Person,
                testTag = "field_username",
            )

            EditorCardField(
                label = "Password",
                value = password,
                onValueChange = { password = it; clearErrors() },
                placeholder = "Enter password",
                leadingIcon = Icons.Filled.Lock,
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            imageVector = if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (passwordVisible) "Hide password" else "Show password",
                            tint = RivoColors.SecondaryText,
                        )
                    }
                },
                testTag = "field_password",
            )

            // 8.3 Advanced Settings (Optional)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .clickable { advancedExpanded = !advancedExpanded },
                shape = RoundedCornerShape(18.dp),
                color = Color.White,
                border = BorderStroke(1.dp, RivoColors.Border),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = null,
                            tint = RivoColors.PrimaryPurple,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Advanced Settings (Optional)",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = RivoColors.PrimaryText,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = if (advancedExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = null,
                            tint = RivoColors.SecondaryText,
                        )
                    }

                    AnimatedVisibility(visible = advancedExpanded) {
                        Column(
                            modifier = Modifier.padding(top = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedTextField(
                                value = sshPort,
                                onValueChange = { raw ->
                                    sshPort = raw.filter { it.isDigit() }
                                    clearErrors()
                                },
                                label = { Text("SSH Port") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = RivoColors.PrimaryPurple,
                                    unfocusedBorderColor = RivoColors.Border,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )

                            Text(
                                text = "DNS transport",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = RivoColors.PrimaryText,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf(
                                    "udp" to "UDP :53",
                                    "dot" to "DoT :853",
                                    "doh" to "DoH (HTTPS)",
                                ).forEach { (key, label) ->
                                    FilterChip(
                                        selected = dnsTransport == key,
                                        onClick = { dnsTransport = key; clearErrors() },
                                        label = { Text(label, fontSize = 12.sp) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = RivoColors.SoftPurple,
                                            selectedLabelColor = RivoColors.PrimaryPurpleDark,
                                        ),
                                    )
                                }
                            }

                            if (dnsTransport == "doh") {
                                OutlinedTextField(
                                    value = dohUrl,
                                    onValueChange = { dohUrl = it; clearErrors() },
                                    label = { Text("DoH URL") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = RivoColors.PrimaryPurple,
                                        unfocusedBorderColor = RivoColors.Border,
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            OutlinedTextField(
                                value = hostKeyFingerprint,
                                onValueChange = { hostKeyFingerprint = it; clearErrors() },
                                label = { Text("Host key fingerprint (optional)") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = RivoColors.PrimaryPurple,
                                    unfocusedBorderColor = RivoColors.Border,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedTextField(
                                    value = keepAlive,
                                    onValueChange = { raw ->
                                        keepAlive = raw.filter { it.isDigit() }
                                        clearErrors()
                                    },
                                    label = { Text("Keep-alive (s)") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = RivoColors.PrimaryPurple,
                                        unfocusedBorderColor = RivoColors.Border,
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = timeout,
                                    onValueChange = { raw ->
                                        timeout = raw.filter { it.isDigit() }
                                        clearErrors()
                                    },
                                    label = { Text("Timeout (s)") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = RivoColors.PrimaryPurple,
                                        unfocusedBorderColor = RivoColors.Border,
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                            }

                            OutlinedTextField(
                                value = privateKey,
                                onValueChange = { privateKey = it; clearErrors() },
                                label = { Text("Private key (optional, PEM)") },
                                placeholder = { Text("-----BEGIN OPENSSH PRIVATE KEY-----") },
                                minLines = 3,
                                maxLines = 6,
                                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = RivoColors.PrimaryPurple,
                                    unfocusedBorderColor = RivoColors.Border,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            // 8.5 Info card "How it works"
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = RivoColors.SoftPurple,
            ) {
                Text(
                    text = "How it works: the bundled, source-built dnstt client carries SSH inside DNS queries to your recursive resolver. Your traffic never leaves the tunnel except as DNS. If the tunnel cannot be established, connecting fails with an explicit error — nothing is simulated.",
                    color = RivoColors.PrimaryPurpleDark,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(14.dp),
                )
            }

            // 8.6 Validation error card
            if (validationErrors.isNotEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("editor_validation_errors"),
                    shape = RoundedCornerShape(16.dp),
                    color = RivoColors.ErrorTintBg,
                    border = BorderStroke(1.dp, RivoColors.Error.copy(alpha = 0.4f)),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Cannot save — fix the following:",
                            color = RivoColors.Error,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        validationErrors.forEach { err ->
                            Text(
                                text = "• $err",
                                color = RivoColors.Error,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // 8.6 Save Configuration button
            RivoGradientPillButton(
                text = "Save Configuration",
                leadingIcon = Icons.Filled.Save,
                onClick = {
                    val candidate = buildCandidateConfig()
                    val errs = EngineValidator.validate(candidate)
                    if (errs.isNotEmpty()) {
                        validationErrors = errs
                    } else {
                        scope.launch {
                            graph.configRepository.saveConfig(candidate)
                            graph.settingsDataStore.setActiveConfigId(candidate.id)
                            graph.logRepository.info("Editor", "Saved configuration \"${candidate.name}\"")
                            onSaved()
                        }
                    }
                },
                testTag = "editor_save_button",
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showHelpDialog) {
        DnsHelpDialog(onDismiss = { showHelpDialog = false })
    }
}

@Composable
private fun EditorCardField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector,
    labelTrailing: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    textStyle: TextStyle = TextStyle(fontSize = 14.sp, color = RivoColors.PrimaryText),
    testTag: String,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(1.dp, RivoColors.Border),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = RivoColors.PrimaryPurple,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = label,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = RivoColors.PrimaryText,
                )
                if (labelTrailing != null) {
                    labelTrailing()
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                placeholder = { Text(placeholder, color = RivoColors.SecondaryText, fontSize = 14.sp) },
                singleLine = true,
                textStyle = textStyle,
                visualTransformation = visualTransformation,
                trailingIcon = trailingIcon,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = RivoColors.PrimaryPurple,
                    unfocusedBorderColor = RivoColors.Border,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(testTag),
            )
        }
    }
}
