package app.rivo.vpn.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QuestionMark
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import app.rivo.vpn.ui.components.RivoIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import app.rivo.vpn.ui.components.RivoTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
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
import app.rivo.vpn.core.model.ConfigSubtype
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.ShareLinkCodec
import app.rivo.vpn.core.model.ShareLinkResult
import app.rivo.vpn.core.model.ProxyConfig
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.engine.ProtocolValidator
import app.rivo.vpn.ui.components.ProtocolHelpDialog
import app.rivo.vpn.ui.components.RivoGradientPillButton
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private enum class FieldKind { TEXT, SECRET, MULTILINE }

private data class FieldSpec(
    val key: String,
    val label: String,
    val placeholder: String,
    val icon: ImageVector,
    val kind: FieldKind = FieldKind.TEXT,
    val options: List<String> = emptyList(),
    val visibleWhen: (Map<String, String>) -> Boolean = { true },
)

private const val K_REMARKS = "remarks"
private const val K_HOST = "host"
private const val K_PORT = "port"
private const val K_USERNAME = "username"
private const val K_PASSWORD = "password"

/**
 * Editor for every non-DNSTT protocol, in the same visual language as the
 * DNSTT + SSH editor (purple header band, card fields, inline validation card,
 * gradient save pill) plus a "Paste link" action that fills the fields from the
 * standard share link.
 */
@Composable
fun ProtocolEditorScreen(
    graph: AppGraph,
    protocol: VpnProtocol,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
    configId: String? = null,
    /**
     * Navigate to the Proxy Manager in pick mode for the given proxy type
     * (`http` / `socks4` / `socks5`). Null hides the proxy-picker card.
     */
    onPickProxy: ((String) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val fields = remember(protocol) { fieldSpecsFor(protocol) }
    val values = remember(protocol) { mutableStateMapOf<String, String>() }
    var subtype by rememberSaveable(protocol) { mutableStateOf(defaultSubtype(protocol)) }
    var loadedConfigId by rememberSaveable(protocol) { mutableStateOf<String?>(null) }
    var savedConfigId by rememberSaveable(protocol) { mutableStateOf<String?>(null) }
    var validationErrors by remember { mutableStateOf<List<String>>(emptyList()) }
    var linkDialogVisible by remember { mutableStateOf(false) }
    var showHelpDialog by remember { mutableStateOf(false) }
    var linkError by remember { mutableStateOf<String?>(null) }
    val showSecretKeys = remember { mutableStateMapOf<String, Boolean>() }

    // A proxy staged by the Proxy Manager (pick mode) is consumed here exactly
    // once. Only a type-compatible selection is applied; anything else is
    // discarded rather than silently swapping in a proxy the form can't use.
    val pendingProxySelection by graph.pendingProxySelection.collectAsStateWithLifecycle()
    LaunchedEffect(pendingProxySelection) {
        val staged = pendingProxySelection ?: return@LaunchedEffect
        val currentType = values[VpnConfig.KEY_SSH_PROXY_TYPE].orEmpty()
        if (protocol == VpnProtocol.SSH && staged.type.equals(currentType, ignoreCase = true)) {
            values[VpnConfig.KEY_SSH_PROXY_ID] = staged.id
            validationErrors = emptyList()
        }
        graph.consumePendingProxySelection()
    }

    fun resetFrom(config: VpnConfig?) {
        values.clear()
        if (config == null) {
            fields.forEach { values[it.key] = defaultsFor(protocol, it.key) }
            subtype = defaultSubtype(protocol)
            return
        }
        subtype = config.effectiveSubtype().takeIf { it != ConfigSubtype.NONE } ?: defaultSubtype(protocol)
        fields.forEach { spec ->
            values[spec.key] = when (spec.key) {
                K_REMARKS -> config.name
                K_HOST -> if (protocol == VpnProtocol.WIREGUARD) config.endpoint else config.host
                K_PORT -> config.port.toString()
                K_USERNAME -> config.username
                K_PASSWORD -> if (protocol == VpnProtocol.WIREGUARD) {
                    config.password.ifBlank { config.privateKey }
                } else {
                    config.password
                }
                // SSH tuning values live in `extras`, everything else in
                // `protocolData`; loading from the wrong map silently blanks the
                // field on edit and the next save then deletes the stored value.
                VpnConfig.EXTRA_PRIVATE_KEY,
                VpnConfig.EXTRA_KEEP_ALIVE,
                VpnConfig.EXTRA_TIMEOUT -> config.extras[spec.key].orEmpty()
                    .ifBlank { defaultsFor(protocol, spec.key) }
                else -> config.data(spec.key).ifBlank { defaultsFor(protocol, spec.key) }
            }
        }
        if (config.protocol == VpnProtocol.SSH) {
            values[VpnConfig.KEY_SSH_PROXY_ID] = config.data(VpnConfig.KEY_SSH_PROXY_ID)
        }
    }

    LaunchedEffect(protocol, configId) {
        // A draft stashed when the user detoured to the Proxy Manager wins
        // over any reload — it carries the typed-but-unsaved fields back.
        graph.consumeEditorDraft(protocol, configId)?.let { draft ->
            values.clear()
            values.putAll(draft.values)
            loadedConfigId = configId ?: ""
            savedConfigId = configId
            return@LaunchedEffect
        }
        if (configId.isNullOrBlank()) {
            if (loadedConfigId == null) {
                resetFrom(null)
                loadedConfigId = ""
            }
            return@LaunchedEffect
        }
        if (loadedConfigId == configId) return@LaunchedEffect
        val existing = withContext(Dispatchers.IO) { graph.configRepository.getConfigById(configId) }
        if (existing == null || existing.locked) {
            withContext(Dispatchers.Main) { onBack() }
            return@LaunchedEffect
        }
        resetFrom(existing)
        loadedConfigId = configId
        savedConfigId = existing.id
    }

    fun buildCandidate(): VpnConfig {
        val now = System.currentTimeMillis()
        val hostRaw = values[K_HOST]?.trim().orEmpty()
        var host = hostRaw
        var port = values[K_PORT]?.trim()?.toIntOrNull() ?: defaultPort(protocol)

        val extras = linkedMapOf<String, String>()
        val data = linkedMapOf<String, String>()
        fields.forEach { spec ->
            val raw = values[spec.key]?.trim().orEmpty()
            when (spec.key) {
                K_REMARKS, K_HOST, K_PORT, K_USERNAME, K_PASSWORD -> Unit
                // SSH's tuning values live in `extras` (the engine reads them
                // from there) while the new transport values live in
                // `protocolData`. Getting this wrong is silent: the field saves,
                // reloads, and then the engine ignores it.
                VpnConfig.EXTRA_PRIVATE_KEY,
                VpnConfig.EXTRA_KEEP_ALIVE,
                VpnConfig.EXTRA_TIMEOUT -> if (raw.isNotEmpty()) extras[spec.key] = raw
                // Sub-type switching never clears fields: SSR protocol/obfs
                // values stay stored for SS/2022 configs too, so switching back
                // restores everything the user typed.
                else -> if (raw.isNotEmpty()) data[spec.key] = raw
            }
        }
        if (protocol == VpnProtocol.WIREGUARD) {
            val (parsedHost, parsedPort) = Formatters.parseHostAndOptionalPort(hostRaw, port)
            host = parsedHost
            port = parsedPort ?: port
            data[VpnConfig.KEY_ENDPOINT] = hostRaw
        }
        if (protocol == VpnProtocol.SSH) {
            // Reuse the existing SSH engine's tuning fields with safe defaults.
            extras[VpnConfig.EXTRA_SSH_PORT] = port.toString()
            if (!extras.containsKey(VpnConfig.EXTRA_KEEP_ALIVE)) {
                extras[VpnConfig.EXTRA_KEEP_ALIVE] = "30"
            }
            if (!extras.containsKey(VpnConfig.EXTRA_TIMEOUT)) {
                extras[VpnConfig.EXTRA_TIMEOUT] = "15"
            }
            // The saved proxy's id rides along — no field renders it.
            values[VpnConfig.KEY_SSH_PROXY_ID]?.trim()?.takeIf { it.isNotEmpty() }?.let {
                data[VpnConfig.KEY_SSH_PROXY_ID] = it
            }
        }
        val password = if (protocol == VpnProtocol.WIREGUARD) {
            values[K_PASSWORD].orEmpty().trim()
        } else {
            values[K_PASSWORD].orEmpty()
        }
        if (protocol == VpnProtocol.WIREGUARD) {
            data[VpnConfig.KEY_PEER_PUBLIC_KEY] = values[VpnConfig.KEY_PEER_PUBLIC_KEY].orEmpty().trim()
            data[VpnConfig.KEY_PRESHARED_KEY] = values[VpnConfig.KEY_PRESHARED_KEY].orEmpty().trim()
            data[VpnConfig.KEY_LOCAL_ADDRESS] = values[VpnConfig.KEY_LOCAL_ADDRESS].orEmpty().trim()
            data[VpnConfig.KEY_WIREGUARD_MTU] = values[VpnConfig.KEY_WIREGUARD_MTU].orEmpty().trim()
            data[VpnConfig.KEY_ENDPOINT] = hostRaw
        }
        if (protocol == VpnProtocol.RAW_JSON) {
            data[VpnConfig.KEY_RAW_JSON] = values[VpnConfig.KEY_RAW_JSON].orEmpty()
        }

        val effectiveSubtype = when (protocol) {
            VpnProtocol.SHADOWSOCKS, VpnProtocol.PROXY -> subtype
            else -> ConfigSubtype.NONE
        }

        val existing = loadedConfigId?.takeIf { it.isNotBlank() }?.let { savedConfigId }
        return if (existing != null) {
            VpnConfig(
                id = existing,
                name = values[K_REMARKS].orEmpty().trim(),
                protocol = protocol,
                host = host,
                port = port,
                username = values[K_USERNAME].orEmpty().trim(),
                password = password,
                createdAt = now,
                updatedAt = now,
                extras = extras,
                subtype = effectiveSubtype,
                protocolData = data,
            )
        } else {
            VpnConfig(
                id = UUID.randomUUID().toString(),
                name = values[K_REMARKS].orEmpty().trim(),
                protocol = protocol,
                host = host,
                port = port,
                username = values[K_USERNAME].orEmpty().trim(),
                password = password,
                createdAt = now,
                updatedAt = now,
                extras = extras,
                subtype = effectiveSubtype,
                protocolData = data,
            )
        }
    }

    fun applyParsed(config: VpnConfig) {
        values.clear()
        fields.forEach { spec ->
            values[spec.key] = when (spec.key) {
                K_REMARKS -> config.name
                K_HOST -> if (protocol == VpnProtocol.WIREGUARD) config.endpoint else config.host
                K_PORT -> config.port.toString()
                K_USERNAME -> config.username
                K_PASSWORD -> if (protocol == VpnProtocol.WIREGUARD) {
                    config.password.ifBlank { config.privateKey }
                } else {
                    config.password
                }
                else -> config.data(spec.key)
            }
        }
        if (config.subtype != ConfigSubtype.NONE) subtype = config.subtype
        if (protocol == VpnProtocol.SHADOWSOCKS) {
            val method = config.ssMethod
            subtype = if (method.startsWith("2022-")) ConfigSubtype.SS2022 else subtype
        }
        validationErrors = emptyList()
        linkError = null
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
            // The header Box holds two children: the top row and the info card.
            // Stacking them directly inside a Box put the opaque white card *over*
            // the back arrow, title and "?" (the card is drawn after the row and
            // fills the full width), so on every non-DNSTT protocol the whole top
            // row was invisible. The DNSTT editor always wrapped the two in a
            // Column; doing the same here is what keeps back / title / help on
            // screen for every protocol.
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
                            text = protocol.displayName,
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
                    // Same round "?" the DNSTT editor has, so every editor's header
                    // is identical. Pasting a link now lives inside the help dialog,
                    // which keeps one button on the right instead of two competing
                    // ones.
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
                            contentDescription = "${protocol.displayName} help",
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
                                imageVector = iconFor(protocol),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = protocol.displayName,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = RivoColors.PrimaryText,
                            )
                            Text(
                                text = "Paste a link or fill the fields",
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
            if (protocol == VpnProtocol.SHADOWSOCKS || protocol == VpnProtocol.PROXY) {
                SubtypeSelector(
                    options = if (protocol == VpnProtocol.SHADOWSOCKS) {
                        ConfigSubtype.SHADOWSOCKS_VARIANTS
                    } else {
                        ConfigSubtype.PROXY_VARIANTS
                    },
                    selected = subtype,
                    onSelect = { next ->
                        subtype = next
                        // Switching the sub-type keeps the data the user already
                        // typed; only method defaults change for SS/2022.
                        if (protocol == VpnProtocol.SHADOWSOCKS) {
                            val current = values[VpnConfig.KEY_SS_METHOD].orEmpty()
                            if (current.isBlank() || (next == ConfigSubtype.SS2022) != current.startsWith("2022-")) {
                                values[VpnConfig.KEY_SS_METHOD] = if (next == ConfigSubtype.SS2022) {
                                    "2022-blake3-aes-128-gcm"
                                } else {
                                    "aes-256-gcm"
                                }
                            }
                        }
                        validationErrors = emptyList()
                    },
                    testTag = "editor_subtype_switch",
                )
            }

            fields.forEach { spec ->
                if (!spec.visibleWhen(values)) return@forEach
                if (spec.options.isNotEmpty()) {
                    OptionChipsField(
                        label = spec.label,
                        icon = spec.icon,
                        options = spec.options,
                        selected = values[spec.key].orEmpty().ifBlank { spec.options.first() },
                        onSelect = { selected ->
                            // Switching the proxy family never carries a reference
                            // across types; the user must pick a fresh proxy.
                            val previous = values[spec.key].orEmpty()
                            if (spec.key == VpnConfig.KEY_SSH_PROXY_TYPE &&
                                !selected.equals(previous, ignoreCase = true)
                            ) {
                                values.remove(VpnConfig.KEY_SSH_PROXY_ID)
                            }
                            values[spec.key] = selected
                            validationErrors = emptyList()
                        },
                        testTag = "field_${spec.key}",
                    )
                    if (spec.key == VpnConfig.KEY_SSH_PROXY_TYPE &&
                        !values[spec.key].orEmpty().equals("None", ignoreCase = true) &&
                        onPickProxy != null
                    ) {
                        ProxyConfigSelector(
                            graph = graph,
                            requiredTypeLabel = values[spec.key].orEmpty(),
                            proxyId = values[VpnConfig.KEY_SSH_PROXY_ID].orEmpty(),
                            onConfigure = {
                                // Navigation destroys this composition; stash the
                                // unsaved fields so the detour loses nothing.
                                graph.stashEditorDraft(protocol, configId, values.toMap())
                                onPickProxy(
                                    values[VpnConfig.KEY_SSH_PROXY_TYPE].orEmpty().lowercase(),
                                )
                            },
                        )
                    }
                } else {
                    val isSecret = spec.kind == FieldKind.SECRET
                    val visible = showSecretKeys[spec.key] == true
                    EditorCardField(
                        label = spec.label,
                        value = values[spec.key].orEmpty(),
                        onValueChange = { values[spec.key] = it; validationErrors = emptyList() },
                        placeholder = spec.placeholder,
                        leadingIcon = spec.icon,
                        singleLine = spec.kind != FieldKind.MULTILINE,
                        visualTransformation = if (isSecret && !visible) {
                            PasswordVisualTransformation()
                        } else {
                            VisualTransformation.None
                        },
                        trailingIcon = if (isSecret) {
                            {
                                RivoIconButton(onClick = { showSecretKeys[spec.key] = !visible }) {
                                    Icon(
                                        imageVector = if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                        contentDescription = if (visible) "Hide value" else "Show value",
                                        tint = RivoColors.SecondaryText,
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        textStyle = if (spec.kind == FieldKind.MULTILINE) {
                            TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = RivoColors.PrimaryText)
                        } else {
                            TextStyle(fontSize = 14.sp, color = RivoColors.PrimaryText)
                        },
                        testTag = "field_${spec.key}",
                        labelTrailing = null,
                    )
                }
            }

            if (linkError != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = RivoColors.ErrorTintBg,
                    border = BorderStroke(1.dp, RivoColors.Error.copy(alpha = 0.4f)),
                ) {
                    Text(
                        text = linkError.orEmpty(),
                        color = RivoColors.Error,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = RivoColors.SoftPurple,
            ) {
                Text(
                    text = if (protocol.usesSingBox) {
                        "Runs on the bundled sing-box core. Connect from Home when saved."
                    } else {
                        "Uses the built-in SSH engine — no extra core needed."
                    },
                    color = RivoColors.PrimaryPurpleDark,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(14.dp),
                )
            }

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
                            Text(text = "• $err", color = RivoColors.Error, fontSize = 12.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            RivoGradientPillButton(
                text = "Save Configuration",
                leadingIcon = Icons.Filled.Save,
                onClick = {
                    val candidate = buildCandidate()
                    val errs = ProtocolValidator.validate(candidate)
                    if (errs.isNotEmpty()) {
                        validationErrors = errs
                    } else {
                        scope.launch(Dispatchers.Main) {
                            withContext(Dispatchers.IO) {
                                graph.configRepository.saveConfig(candidate)
                                graph.settingsDataStore.setActiveConfigId(candidate.id)
                                graph.logRepository.info(
                                    "Editor",
                                    // `safeProtocolLabel` is blank for a locked file;
                                    // the editor cannot open one, but the log line is
                                    // built here from the config, so it must not be
                                    // the one place that assumes otherwise.
                                    "Saved ${candidate.safeProtocolLabel} configuration \"${candidate.name}\"",
                                )
                            }
                            savedConfigId = candidate.id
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
        // Help plus an explicit way to paste a share link, since the header now has
        // a single button. The dialog is the same component for every protocol.
        ProtocolHelpDialog(
            protocol = protocol,
            onDismiss = { showHelpDialog = false },
            onPasteLink = { linkDialogVisible = true },
        )
    }

    if (linkDialogVisible) {
        PasteLinkDialog(
            protocol = protocol,
            onDismiss = { linkDialogVisible = false },
            onApply = { link, error, parsed ->
                if (parsed != null) {
                    applyParsed(parsed)
                    linkDialogVisible = false
                } else {
                    linkError = error ?: "Invalid link"
                    linkDialogVisible = false
                }
            },
            onLinkText = { linkError = null },
        )
    }
}

@Composable
private fun PasteLinkDialog(
    protocol: VpnProtocol,
    onDismiss: () -> Unit,
    onApply: (String, String?, VpnConfig?) -> Unit,
    onLinkText: () -> Unit,
) {
    var link by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        shape = RoundedCornerShape(22.dp),
        title = { Text("Paste ${protocol.displayName} link", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                OutlinedTextField(
                    value = link,
                    onValueChange = { link = it; error = null; onLinkText() },
                    placeholder = {
                        Text(
                            text = exampleLink(protocol),
                            fontSize = 12.sp,
                            color = RivoColors.SecondaryText,
                        )
                    },
                    singleLine = false,
                    minLines = 3,
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RivoColors.PrimaryPurple,
                        unfocusedBorderColor = RivoColors.Border,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("paste_link_field"),
                )
                if (error != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(error.orEmpty(), color = RivoColors.Error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            RivoTextButton(
                onClick = {
                    when (val result = ShareLinkCodec.parse(link, protocol)) {
                        is ShareLinkResult.Success -> onApply(link, null, result.config)
                        is ShareLinkResult.Failure -> error = result.reason
                    }
                },
                modifier = Modifier.testTag("paste_link_apply"),
            ) {
                Text("Fill fields", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            RivoTextButton(onClick = onDismiss) { Text("Cancel", color = RivoColors.SecondaryText) }
        },
    )
}

@Composable
private fun SubtypeSelector(
    options: List<ConfigSubtype>,
    selected: ConfigSubtype,
    onSelect: (ConfigSubtype) -> Unit,
    testTag: String,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(1.dp, RivoColors.Border),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                text = "Type",
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = RivoColors.PrimaryText,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                options.forEach { option ->
                    val isSelected = option == selected
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (isSelected) RivoColors.PrimaryPurple else RivoColors.SoftPurple,
                        modifier = Modifier
                            .clickable { onSelect(option) }
                            .testTag("subtype_option_${option.name.lowercase()}"),
                    ) {
                        Text(
                            text = option.displayName,
                            color = if (isSelected) Color.White else RivoColors.PrimaryPurpleDark,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionChipsField(
    label: String,
    icon: ImageVector,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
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
                    imageVector = icon,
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
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                options.forEach { option ->
                    val isSelected = option.equals(selected, ignoreCase = true)
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (isSelected) RivoColors.PrimaryPurple else RivoColors.SoftPurple,
                        modifier = Modifier
                            .clickable { onSelect(option) }
                            .testTag("${testTag}_${option.lowercase()}"),
                    ) {
                        Text(
                            text = option,
                            color = if (isSelected) Color.White else RivoColors.PrimaryPurpleDark,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Same card field the DNSTT + SSH editor uses, with an optional multiline mode. */
@Composable
private fun EditorCardField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector,
    labelTrailing: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    visualTransformation: VisualTransformation,
    textStyle: TextStyle,
    testTag: String,
    singleLine: Boolean = true,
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
                labelTrailing?.invoke()
            }
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                placeholder = {
                    Text(placeholder, color = RivoColors.SecondaryText, fontSize = 14.sp)
                },
                singleLine = singleLine,
                minLines = if (singleLine) 1 else 8,
                maxLines = if (singleLine) 1 else 24,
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

// ----------------------------------------------------------------------
// Protocol field definitions
// ----------------------------------------------------------------------

private fun iconFor(protocol: VpnProtocol): ImageVector = when (protocol) {
    VpnProtocol.DNSTT -> Icons.Filled.Terminal
    VpnProtocol.SSH -> Icons.Filled.Key
    VpnProtocol.VLESS -> Icons.Filled.Bolt
    VpnProtocol.VMESS -> Icons.Filled.SwapVert
    VpnProtocol.TROJAN -> Icons.Filled.Shield
    VpnProtocol.SHADOWSOCKS -> Icons.Filled.Lock
    VpnProtocol.HYSTERIA2 -> Icons.Filled.Speed
    VpnProtocol.TUIC -> Icons.Filled.Sync
    VpnProtocol.WIREGUARD -> Icons.Filled.Security
    VpnProtocol.PROXY -> Icons.Filled.Dns
    VpnProtocol.RAW_JSON -> Icons.Filled.DataObject
}

private fun defaultSubtype(protocol: VpnProtocol): ConfigSubtype = when (protocol) {
    VpnProtocol.SHADOWSOCKS -> ConfigSubtype.SS
    VpnProtocol.PROXY -> ConfigSubtype.SOCKS
    else -> ConfigSubtype.NONE
}

private fun defaultPort(protocol: VpnProtocol): Int = when (protocol) {
    VpnProtocol.DNSTT -> 53
    VpnProtocol.SSH -> 22
    VpnProtocol.SHADOWSOCKS, VpnProtocol.PROXY -> 8388
    VpnProtocol.WIREGUARD -> 51820
    else -> 443
}

private fun defaultsFor(protocol: VpnProtocol, key: String): String = when (key) {
    K_REMARKS -> protocol.displayName
    K_HOST -> ""
    K_PORT -> defaultPort(protocol).toString()
    VpnConfig.KEY_TRANSPORT -> "tcp"
    VpnConfig.KEY_SECURITY -> if (protocol == VpnProtocol.VLESS) "none" else "tls"
    VpnConfig.KEY_TLS_TYPE -> if (protocol == VpnProtocol.VMESS) "none" else "tls"
    VpnConfig.KEY_ENCRYPT_METHOD -> "auto"
    VpnConfig.KEY_ALTER_ID -> "0"
    VpnConfig.KEY_SS_METHOD -> "aes-256-gcm"
    VpnConfig.KEY_SSR_PROTOCOL -> "origin"
    VpnConfig.KEY_SSR_OBFS -> "plain"
    VpnConfig.KEY_OBFS -> "none"
    VpnConfig.KEY_CONGESTION -> "bbr"
    VpnConfig.KEY_LOCAL_ADDRESS -> "10.7.0.2/32"
    VpnConfig.KEY_WIREGUARD_MTU -> "1280"
    VpnConfig.KEY_HEADER_TYPE -> "none"
    // ---- SSH advanced tunnel -----------------------------------------
    VpnConfig.KEY_SSH_PROXY_TYPE -> "None"
    VpnConfig.KEY_SSH_TLS_TYPE -> "None"
    VpnConfig.KEY_SSH_TLS_VERIFY -> "Verify"
    VpnConfig.KEY_SSH_RESPONSE_STATUS -> "200 Connection established"
    VpnConfig.KEY_SSH_RESPONSE_POSITION -> "pre_request"
    VpnConfig.EXTRA_KEEP_ALIVE -> "30"
    VpnConfig.EXTRA_TIMEOUT -> "15"
    else -> ""
}

/** Fields shown, in order, for each editor. */
private fun fieldSpecsFor(protocol: VpnProtocol): List<FieldSpec> {
    val remarks = FieldSpec(
        key = K_REMARKS,
        label = "Remarks",
        placeholder = "e.g. My ${protocol.displayName} server",
        icon = Icons.Filled.Edit,
    )
    val host = FieldSpec(
        key = K_HOST,
        label = if (protocol == VpnProtocol.WIREGUARD) "Endpoint (host:port)" else "Address",
        placeholder = if (protocol == VpnProtocol.WIREGUARD) "vpn.example.com:51820" else "server.example.com",
        icon = Icons.Filled.Public,
    )
    val port = FieldSpec(
        key = K_PORT,
        label = "Port",
        placeholder = defaultPort(protocol).toString(),
        icon = Icons.Filled.Link,
    )
    return when (protocol) {
        VpnProtocol.SSH -> listOf(
            remarks, host, port,
            FieldSpec(K_USERNAME, "Username", "root", Icons.Filled.Person),
            FieldSpec(K_PASSWORD, "Password", "Enter password", Icons.Filled.Lock, FieldKind.SECRET),

            // ---- Auth -------------------------------------------------
            FieldSpec(
                VpnConfig.EXTRA_PRIVATE_KEY, "Private key (PEM)", "-----BEGIN OPENSSH PRIVATE KEY-----",
                Icons.Filled.VpnKey, FieldKind.MULTILINE,
            ),

            // ---- Payload / response -----------------------------------
            // Always shown: a configured payload is sent in every transport
            // mode after the transport layers are up (direct, HTTP, SOCKS,
            // with or without TLS), and the response is validated before SSH
            // starts. Nothing here is decoration — an empty payload simply
            // sends nothing.
            FieldSpec(
                VpnConfig.KEY_SSH_PAYLOAD, "Payload (HTTP request header)",
                "CONNECT [host_port] HTTP/1.1\nHost: [host_port]\nProxy-Connection: Keep-Alive",
                Icons.Filled.Code, FieldKind.MULTILINE,
            ),
            FieldSpec(
                VpnConfig.KEY_SSH_RESPONSE_STATUS, "Response status",
                "200 Connection established", Icons.Filled.CheckCircle,
                options = listOf(
                    "200 Connection established",
                    "200 OK",
                    "201 Created",
                    "204 No Content",
                ),
            ),
            FieldSpec(
                VpnConfig.KEY_SSH_RESPONSE_POSITION, "Response position",
                "pre_request", Icons.Filled.SwapVert,
                options = listOf("pre_request"),
            ),

            // ---- Proxy ------------------------------------------------
            FieldSpec(
                VpnConfig.KEY_SSH_PROXY_TYPE, "Proxy type", "", Icons.Filled.Router,
                options = listOf("None", "HTTP", "SOCKS4", "SOCKS5"),
            ),

            // ---- TLS --------------------------------------------------
            FieldSpec(
                VpnConfig.KEY_SSH_TLS_TYPE, "TLS type", "", Icons.Filled.Security,
                options = listOf("None", "TLS"),
            ),
            FieldSpec(
                VpnConfig.KEY_SSH_SNI, "SNI / server name", "cdn.example.com",
                Icons.Filled.Public,
                visibleWhen = { it[VpnConfig.KEY_SSH_TLS_TYPE].equals("TLS", true) },
            ),
            FieldSpec(
                VpnConfig.KEY_SSH_TLS_HOST, "TLS server address", "same as SSH address",
                Icons.Filled.Dns,
                visibleWhen = { it[VpnConfig.KEY_SSH_TLS_TYPE].equals("TLS", true) },
            ),
            FieldSpec(
                VpnConfig.KEY_SSH_TLS_PORT, "TLS server port", "same as SSH port",
                Icons.Filled.Link,
                visibleWhen = { it[VpnConfig.KEY_SSH_TLS_TYPE].equals("TLS", true) },
            ),
            FieldSpec(
                VpnConfig.KEY_SSH_TLS_VERIFY, "Certificate verification", "",
                Icons.Filled.VerifiedUser,
                options = listOf("Verify", "Do not verify"),
                visibleWhen = { it[VpnConfig.KEY_SSH_TLS_TYPE].equals("TLS", true) },
            ),

            // ---- Advanced connection ----------------------------------
            FieldSpec(
                VpnConfig.EXTRA_KEEP_ALIVE, "Keepalive (seconds)", "30",
                Icons.Filled.Timer,
            ),
            FieldSpec(
                VpnConfig.EXTRA_TIMEOUT, "Timeout (seconds)", "15",
                Icons.Filled.HourglassEmpty,
            ),
        )
        VpnProtocol.VLESS -> listOf(
            remarks, host, port,
            FieldSpec(VpnConfig.KEY_UUID, "UUID", "8-4-4-4-12 UUID", Icons.Filled.Key),
            FieldSpec(VpnConfig.KEY_FLOW, "Flow", "xtls-rprx-vision (optional)", Icons.Filled.Speed),
            FieldSpec(
                VpnConfig.KEY_TRANSPORT, "Transport", "", Icons.Filled.SwapVert,
                options = listOf("tcp", "ws", "grpc", "httpupgrade"),
            ),
            FieldSpec(
                VpnConfig.KEY_SECURITY, "Security", "", Icons.Filled.Shield,
                options = listOf("none", "TLS", "Reality"),
            ),
            FieldSpec(VpnConfig.KEY_SNI, "SNI", "server name", Icons.Filled.Public),
            FieldSpec(VpnConfig.KEY_FINGERPRINT, "Fingerprint", "chrome", Icons.Filled.Security),
            FieldSpec(
                VpnConfig.KEY_REALITY_PUBLIC_KEY, "Reality public key", "public key",
                Icons.Filled.Key,
                visibleWhen = { it[VpnConfig.KEY_SECURITY].equals("reality", ignoreCase = true) },
            ),
            FieldSpec(
                VpnConfig.KEY_REALITY_SHORT_ID, "Reality short ID", "short id",
                Icons.Filled.Key,
                visibleWhen = { it[VpnConfig.KEY_SECURITY].equals("reality", ignoreCase = true) },
            ),
        )
        VpnProtocol.VMESS -> listOf(
            remarks, host, port,
            FieldSpec(VpnConfig.KEY_UUID, "User ID", "8-4-4-4-12 UUID", Icons.Filled.Key),
            FieldSpec(VpnConfig.KEY_ALTER_ID, "Alter ID", "0", Icons.Filled.Sync),
            FieldSpec(
                VpnConfig.KEY_ENCRYPT_METHOD, "Encrypt method", "", Icons.Filled.Lock,
                options = listOf("auto", "aes-128-gcm", "chacha20-poly1305", "none"),
            ),
            FieldSpec(
                VpnConfig.KEY_TRANSPORT, "Transport", "", Icons.Filled.SwapVert,
                options = listOf("tcp", "ws", "grpc", "httpupgrade"),
            ),
            FieldSpec(
                VpnConfig.KEY_TLS_TYPE, "TLS type", "", Icons.Filled.Shield,
                options = listOf("none", "tls"),
            ),
        )
        VpnProtocol.TROJAN -> listOf(
            remarks, host, port,
            FieldSpec(K_PASSWORD, "Password", "Enter password", Icons.Filled.Lock, FieldKind.SECRET),
            FieldSpec(VpnConfig.KEY_TRANSFER_PROTOCOL, "Transfer protocol", "tcp", Icons.Filled.SwapVert),
            FieldSpec(VpnConfig.KEY_HEADER_TYPE, "Header type", "none", Icons.Filled.Dns),
            FieldSpec(
                VpnConfig.KEY_TLS_TYPE, "TLS type", "", Icons.Filled.Shield,
                options = listOf("tls", "none"),
            ),
            FieldSpec(VpnConfig.KEY_SNI, "SNI", "server name", Icons.Filled.Public),
        )
        VpnProtocol.SHADOWSOCKS -> listOf(
            remarks, host, port,
            FieldSpec(
                VpnConfig.KEY_SS_METHOD, "Method", "", Icons.Filled.Lock,
                options = listOf(
                    "aes-256-gcm",
                    "aes-128-gcm",
                    "chacha20-ietf-poly1305",
                    "xchacha20-ietf-poly1305",
                    "2022-blake3-aes-128-gcm",
                    "2022-blake3-aes-256-gcm",
                    "2022-blake3-chacha20-poly1305",
                ),
            ),
            FieldSpec(K_PASSWORD, "Password", "Enter password", Icons.Filled.Key, FieldKind.SECRET),
            FieldSpec(
                VpnConfig.KEY_SSR_PROTOCOL, "Protocol", "", Icons.Filled.Sync,
                options = listOf("origin", "auth_sha1_v4", "auth_aes128_md5", "auth_aes128_sha1"),
            ),
            FieldSpec(
                VpnConfig.KEY_SSR_OBFS, "Obfs", "", Icons.Filled.Shield,
                options = listOf("plain", "http_simple", "http_post", "tls1.2_ticket_auth"),
            ),
            FieldSpec(
                VpnConfig.KEY_SSR_PROTOCOL_PARAM, "Protocol param", "optional",
                Icons.Filled.Settings,
            ),
            FieldSpec(
                VpnConfig.KEY_SSR_OBFS_PARAM, "Obfs param", "optional",
                Icons.Filled.Settings,
            ),
        )
        VpnProtocol.HYSTERIA2 -> listOf(
            remarks, host, port,
            FieldSpec(K_PASSWORD, "Password", "Enter password", Icons.Filled.Lock, FieldKind.SECRET),
            FieldSpec(
                VpnConfig.KEY_OBFS, "Obfs", "", Icons.Filled.Shield,
                options = listOf("none", "salamander"),
            ),
            FieldSpec(
                VpnConfig.KEY_OBFS_PASSWORD, "Obfs password", "obfs password",
                Icons.Filled.Key, FieldKind.SECRET,
                visibleWhen = { it[VpnConfig.KEY_OBFS].equals("salamander", ignoreCase = true) },
            ),
            FieldSpec(VpnConfig.KEY_SNI, "SNI", "server name", Icons.Filled.Public),
        )
        VpnProtocol.TUIC -> listOf(
            remarks, host, port,
            FieldSpec(VpnConfig.KEY_UUID, "UUID", "8-4-4-4-12 UUID", Icons.Filled.Key),
            FieldSpec(K_PASSWORD, "Password", "Enter password", Icons.Filled.Lock, FieldKind.SECRET),
            FieldSpec(
                VpnConfig.KEY_CONGESTION, "Congestion", "", Icons.Filled.Speed,
                options = listOf("bbr", "cubic", "new_reno"),
            ),
            FieldSpec(VpnConfig.KEY_ALPN, "ALPN", "h3", Icons.Filled.SwapVert),
            FieldSpec(VpnConfig.KEY_SNI, "SNI", "server name", Icons.Filled.Public),
        )
        VpnProtocol.WIREGUARD -> listOf(
            remarks,
            FieldSpec(K_HOST, "Endpoint (host:port)", "vpn.example.com:51820", Icons.Filled.Public),
            FieldSpec(K_PASSWORD, "Private key", "base64 private key", Icons.Filled.Key, FieldKind.SECRET),
            FieldSpec(
                VpnConfig.KEY_PEER_PUBLIC_KEY, "Peer public key", "base64 peer key",
                Icons.Filled.Public,
            ),
            FieldSpec(
                VpnConfig.KEY_PRESHARED_KEY, "Pre-shared key (optional)", "optional",
                Icons.Filled.Lock, FieldKind.SECRET,
            ),
            FieldSpec(VpnConfig.KEY_LOCAL_ADDRESS, "Local address", "10.7.0.2/32", Icons.Filled.Dns),
            FieldSpec(
                VpnConfig.KEY_ALLOWED_IPS, "Allowed IPs", "0.0.0.0/0, ::/0", Icons.Filled.Public,
            ),
            FieldSpec(
                VpnConfig.KEY_WG_KEEPALIVE, "Persistent keepalive (s)", "25", Icons.Filled.Sync,
            ),
            FieldSpec(VpnConfig.KEY_WIREGUARD_MTU, "MTU", "1280", Icons.Filled.Speed),
        )
        VpnProtocol.PROXY -> listOf(
            remarks, host, port,
            FieldSpec(K_USERNAME, "Username (optional)", "optional", Icons.Filled.Person),
            FieldSpec(K_PASSWORD, "Password (optional)", "optional", Icons.Filled.Lock, FieldKind.SECRET),
        )
        VpnProtocol.RAW_JSON -> listOf(
            remarks,
            FieldSpec(
                VpnConfig.KEY_RAW_JSON,
                "sing-box config (JSON)",
                "{ \"outbounds\": [ … ] }",
                Icons.Filled.DataObject,
                FieldKind.MULTILINE,
            ),
        )
        VpnProtocol.DNSTT -> emptyList()
    }
}

private fun exampleLink(protocol: VpnProtocol): String = when (protocol) {
    VpnProtocol.SSH -> "host:22 (paste the SSH host and port)"
    VpnProtocol.VLESS -> "vless://uuid@host:443?type=tcp&security=reality&pbk=…#name"
    VpnProtocol.VMESS -> "vmess://eyJ2IjoiMiIsImFkZCI6…"
    VpnProtocol.TROJAN -> "trojan://password@host:443?sni=host#name"
    VpnProtocol.SHADOWSOCKS -> "ss://method:password@host:8388#name"
    VpnProtocol.HYSTERIA2 -> "hysteria2://password@host:443?obfs=salamander#name"
    VpnProtocol.TUIC -> "tuic://uuid:password@host:443?congestion_control=bbr#name"
    VpnProtocol.WIREGUARD -> "wg://privatekey@host:51820?publickey=…#name"
    VpnProtocol.PROXY -> "socks://user:pass@host:1080#name"
    else -> ""
}

/**
 * SSH-only: the "Configure Proxy" card shown when an upstream proxy is
 * selected. It never hosts proxy credentials — only a reference — which is
 * what keeps the SSH form usable without credential clutter and keeps every
 * SSH tunnel pointing at a record in the Proxy Manager.
 */
@Composable
private fun ProxyConfigSelector(
    graph: AppGraph,
    requiredTypeLabel: String,
    proxyId: String,
    onConfigure: () -> Unit,
) {
    var lookupDone by remember(proxyId) { mutableStateOf(false) }
    var proxy by remember(proxyId) { mutableStateOf<ProxyConfig?>(null) }
    LaunchedEffect(proxyId) {
        lookupDone = false
        proxy = if (proxyId.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) { graph.proxyRepository.getById(proxyId) }
        }
        lookupDone = true
    }

    val missing = proxyId.isNotBlank() && lookupDone && proxy == null

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ssh_proxy_selector"),
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(1.dp, if (missing) RivoColors.Error else RivoColors.Border),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Router,
                    contentDescription = null,
                    tint = RivoColors.PrimaryPurple,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "UPSTREAM PROXY",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = RivoColors.PrimaryText,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            when {
                !lookupDone -> Text(
                    text = "Loading proxy…",
                    fontSize = 13.sp,
                    color = RivoColors.SecondaryText,
                )
                proxy != null -> {
                    Text(
                        text = proxy!!.name.ifBlank { "$requiredTypeLabel proxy" },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = RivoColors.PrimaryText,
                    )
                    Text(
                        text = "$requiredTypeLabel · ${proxy!!.address}:${proxy!!.port}" +
                            (if (proxy!!.username.isNotBlank()) " · authenticated" else ""),
                        fontSize = 12.sp,
                        color = RivoColors.SecondaryText,
                    )
                }
                missing -> Text(
                    text = "The proxy selected for this SSH configuration no longer exists. " +
                        "Please select another proxy.",
                    fontSize = 13.sp,
                    color = RivoColors.Error,
                    fontWeight = FontWeight.SemiBold,
                )
                else -> Text(
                    text = "No $requiredTypeLabel proxy selected. The SSH connection will not " +
                        "start until one is chosen.",
                    fontSize = 13.sp,
                    color = RivoColors.SecondaryText,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButtonLike(
                onClick = onConfigure,
                label = when {
                    proxy != null -> "Change proxy"
                    missing -> "Select another proxy"
                    else -> "Configure Proxy"
                },
                testTag = "ssh_configure_proxy",
            )
        }
    }
}

/** Small outlined action button matching the app's outlined-button look. */
@Composable
private fun OutlinedButtonLike(
    onClick: () -> Unit,
    label: String,
    testTag: String,
) {
    androidx.compose.material3.OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.5.dp, RivoColors.PrimaryPurple),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        modifier = Modifier.testTag(testTag),
    ) {
        Icon(
            imageVector = Icons.Filled.Router,
            contentDescription = null,
            tint = RivoColors.PrimaryPurple,
            modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = RivoColors.PrimaryPurple,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
        )
    }
}
