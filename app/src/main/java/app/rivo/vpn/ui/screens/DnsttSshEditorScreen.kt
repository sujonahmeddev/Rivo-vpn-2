package app.rivo.vpn.ui.screens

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QuestionMark
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import app.rivo.vpn.ui.components.RivoIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
fun DnsttSshEditorScreen(
    graph: AppGraph,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
    configId: String? = null,
) {
    val scope = rememberCoroutineScope()

    var loadedConfig by remember { mutableStateOf<VpnConfig?>(null) }
    var loadedForId by rememberSaveable { mutableStateOf<String?>(null) }

    var remarks by rememberSaveable { mutableStateOf("DNSTT + SSH") }
    var dnsAddress by rememberSaveable { mutableStateOf("8.8.8.8") }
    var nameserver by rememberSaveable { mutableStateOf("") }
    var publicKey by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    var validationErrors by remember { mutableStateOf<List<String>>(emptyList()) }
    var showHelpDialog by remember { mutableStateOf(false) }

    LaunchedEffect(configId) {
        if (configId.isNullOrBlank()) return@LaunchedEffect
        val existing = withContext(Dispatchers.IO) {
            graph.configRepository.getConfigById(configId)
        }
        if (existing == null || existing.locked) {
            withContext(Dispatchers.Main) {
                onBack()
            }
            return@LaunchedEffect
        }
        loadedConfig = existing
        if (loadedForId != configId) {
            remarks = existing.name
            dnsAddress = existing.host
            nameserver = existing.nameserver
            publicKey = existing.publicKey
            username = existing.username
            password = existing.password
            loadedForId = configId
        }
    }

    fun clearErrors() {
        if (validationErrors.isNotEmpty()) validationErrors = emptyList()
    }

    fun buildCandidateConfig(): VpnConfig {
        val now = System.currentTimeMillis()
        val existing = loadedConfig
        val extras = if (existing != null) {
            existing.extras.toMutableMap()
        } else {
            linkedMapOf(
                VpnConfig.EXTRA_SSH_PORT to "22",
                VpnConfig.EXTRA_DNS_TRANSPORT to "udp",
                VpnConfig.EXTRA_KEEP_ALIVE to "30",
                VpnConfig.EXTRA_TIMEOUT to "15",
            )
        }
        extras[VpnConfig.EXTRA_NAMESERVER] = nameserver.trim()
        extras[VpnConfig.EXTRA_PUBLIC_KEY] = publicKey.trim()

        val effectiveTransport = extras[VpnConfig.EXTRA_DNS_TRANSPORT].orEmpty().ifBlank { "udp" }
        val defaultPort = if (effectiveTransport.equals("dot", ignoreCase = true)) 853 else 53
        val (_, parsedPort) = Formatters.parseHostAndOptionalPort(dnsAddress.trim(), defaultPort)
        val effectivePort = (parsedPort ?: existing?.port ?: defaultPort).coerceIn(1, 65535)

        return if (existing != null) {
            existing.copy(
                name = remarks.trim(),
                protocol = VpnProtocol.DNSTT,
                host = dnsAddress.trim(),
                port = effectivePort,
                username = username.trim(),
                password = password,
                updatedAt = now,
                extras = extras,
            )
        } else {
            VpnConfig(
                id = UUID.randomUUID().toString(),
                name = remarks.trim(),
                protocol = VpnProtocol.DNSTT,
                host = dnsAddress.trim(),
                port = effectivePort,
                username = username.trim(),
                password = password,
                createdAt = now,
                updatedAt = now,
                extras = extras,
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            // Keyboard handling. imePadding() must come BEFORE verticalScroll on
            // this same node: it shrinks the scrollable viewport so the content
            // can scroll up past the keyboard. With navigationBarsPadding() only
            // (what this screen had), the scroll stopped above the navigation bar
            // and every field below it - including the one being typed into - stayed
            // hidden behind the keyboard.
            .imePadding()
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
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .testTag("editor_header"),
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RivoIconButton(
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
                            modifier = Modifier.testTag("editor_header_title"),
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("editor_info_card"),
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
                    RivoIconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            imageVector = if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (passwordVisible) "Hide password" else "Show password",
                            tint = RivoColors.SecondaryText,
                        )
                    }
                },
                testTag = "field_password",
            )

            // 8.5 Info card "How it works"
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = RivoColors.SoftPurple,
            ) {
                Text(
                    text = "Carries SSH inside DNS queries to your resolver.",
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
                    if (loadedConfig?.locked == true) {
                        onBack()
                        return@RivoGradientPillButton
                    }
                    val candidate = buildCandidateConfig()
                    val errs = EngineValidator.validate(candidate)
                    if (errs.isNotEmpty()) {
                        validationErrors = errs
                    } else {
                        scope.launch(Dispatchers.Main) {
                            withContext(Dispatchers.IO) {
                                graph.configRepository.saveConfig(candidate)
                                graph.settingsDataStore.setActiveConfigId(candidate.id)
                                graph.logRepository.info("Editor", "Saved configuration \"${candidate.name}\"")
                            }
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
