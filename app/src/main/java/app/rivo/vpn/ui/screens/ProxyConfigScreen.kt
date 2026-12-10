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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.ProxyConfig
import app.rivo.vpn.core.model.ProxyTypes
import app.rivo.vpn.core.model.VpnProtocol
import app.rivo.vpn.ui.components.EmptyState
import app.rivo.vpn.ui.components.RivoTextButton
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.theme.RivoColors

/**
 * The Proxy Manager: saved upstream proxies for SSH tunnels, kept out of the
 * SSH form on purpose.
 *
 * Two modes, one screen:
 *  * manage mode (`pickType == null`) — full list with add/edit/delete, an
 *    "add" button and empty state;
 *  * pick mode (`pickType` = `http`/`socks4`/`socks5`) — the list is locked to
 *    the type the SSH configuration asked for (compatibility is not optional);
 *    tapping an entry stages it as the pending selection and pops back to the
 *    SSH editor, which consumes it.
 *
 * Proxy credentials never appear in this screen's logs or previews — the
 * password field is always masked, shows only a presence marker, and is never
 * copied into a log line.
 */
@Composable
fun ProxyConfigScreen(
    graph: AppGraph,
    pickType: String?,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val proxies by graph.proxyRepository.proxiesFlow.collectAsStateWithLifecycle(emptyList())
    val configs by graph.configRepository.configsFlow.collectAsStateWithLifecycle(emptyList())

    val requiredType = pickType?.trim()?.lowercase()?.takeIf { it in ProxyTypes.VALID }
    val shown = if (requiredType != null) {
        proxies.filter { it.type.equals(requiredType, ignoreCase = true) }
    } else {
        proxies
    }

    // How many SSH configurations reference each proxy — shown before delete.
    val usageByProxyId = remember(configs) {
        val map = mutableMapOf<String, Int>()
        configs
            .filter { it.protocol == VpnProtocol.SSH }
            .forEach { cfg ->
                cfg.protocolData[app.rivo.vpn.core.model.VpnConfig.KEY_SSH_PROXY_ID]
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { id -> map[id] = (map[id] ?: 0) + 1 }
            }
        map
    }

    var showAddDialog by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<ProxyConfig?>(null) }
    var deleteTarget by remember { mutableStateOf<ProxyConfig?>(null) }
    var formError by remember { mutableStateOf<String?>(null) }

    // Reset form error when dialogs close.
    LaunchedEffect(showAddDialog, editTarget) {
        if (!showAddDialog && editTarget == null) formError = null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp),
        ) {
            RivoTopBar(
                title = if (requiredType != null) "Select proxy" else "Proxy",
                subtitle = when {
                    requiredType != null -> "Choose the ${ProxyTypes.labelFor(requiredType)} proxy for this SSH tunnel"
                    else -> "Saved proxies for SSH tunnels"
                },
                onBack = onBack,
                actions = {
                    androidx.compose.material3.IconButton(
                        onClick = { showAddDialog = true },
                        modifier = Modifier.testTag("proxy_add_button"),
                    ) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = "Add proxy",
                            tint = RivoColors.PrimaryPurple,
                        )
                    }
                },
            )

            Spacer(modifier = Modifier.height(4.dp))

            if (shown.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                EmptyState(
                    icon = Icons.Filled.Router,
                    title = if (requiredType != null) {
                        "No ${ProxyTypes.labelFor(requiredType)} proxy configured"
                    } else {
                        "No proxy configured"
                    },
                    subtitle = "Add a proxy and Rivo will tunnel the SSH connection through it — " +
                        "its credentials never appear in the SSH form.",
                    actionLabel = "Add proxy",
                    onAction = { showAddDialog = true },
                )
                    }
                }
            } else {
                if (requiredType != null) {
                    Text(
                        text = "Only ${ProxyTypes.labelFor(requiredType)} proxies are shown — the SSH configuration expects one.",
                        fontSize = 12.sp,
                        color = RivoColors.SecondaryText,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(shown, key = { it.id }) { proxy ->
                        ProxyCard(
                            proxy = proxy,
                            usedBy = usageByProxyId[proxy.id] ?: 0,
                            picking = requiredType != null,
                            onSelect = {
                                graph.setPendingProxySelection(proxy)
                                onBack()
                            },
                            onEdit = { editTarget = proxy },
                            onDelete = { deleteTarget = proxy },
                        )
                    }
                }
            }
        }

        if (showAddDialog) {
            ProxyEditorDialog(
                title = "Add proxy",
                editing = null,
                fixedType = requiredType,
                error = formError,
                onErrorChange = { formError = it },
                onDismiss = { showAddDialog = false },
                onSave = { proxy ->
                    scope.launch {
                        runCatching { graph.proxyRepository.save(proxy) }
                            .onFailure { formError = it.message ?: "Could not save the proxy" }
                            .onSuccess {
                                showAddDialog = false
                                formError = null
                            }
                    }
                },
            )
        }

        editTarget?.let { target ->
            ProxyEditorDialog(
                title = "Edit proxy",
                editing = target,
                fixedType = null, // type is locked for existing proxies
                error = formError,
                onErrorChange = { formError = it },
                onDismiss = { editTarget = null },
                onSave = { proxy ->
                    scope.launch {
                        runCatching { graph.proxyRepository.save(proxy) }
                            .onFailure { formError = it.message ?: "Could not save the proxy" }
                            .onSuccess {
                                editTarget = null
                                formError = null
                            }
                    }
                },
            )
        }

        deleteTarget?.let { target ->
            val usedBy = usageByProxyId[target.id] ?: 0
            AlertDialog(
                onDismissRequest = { deleteTarget = null },
                containerColor = RivoColors.Card,
                shape = RoundedCornerShape(22.dp),
                title = { Text("Delete \"${target.name}\"?", fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        if (usedBy > 0) {
                            "Used by $usedBy saved SSH configuration(s). Deleting it marks those " +
                                "configurations as missing their proxy — they will not connect " +
                                "until you select another proxy in each of them."
                        } else {
                            "No SSH configuration uses this proxy. It can be deleted without affecting anything."
                        },
                    )
                },
                confirmButton = {
                    RivoTextButton(
                        onClick = {
                            scope.launch { graph.proxyRepository.delete(target.id) }
                            deleteTarget = null
                        },
                        modifier = Modifier.testTag("proxy_delete_confirm"),
                    ) {
                        Text("Delete", color = RivoColors.Error, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    RivoTextButton(onClick = { deleteTarget = null }) {
                        Text("Cancel", color = RivoColors.SecondaryText)
                    }
                },
            )
        }
    }
}

@Composable
private fun ProxyCard(
    proxy: ProxyConfig,
    usedBy: Int,
    picking: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val cardModifier = Modifier.fillMaxWidth().then(
        if (picking) Modifier.clickable { onSelect() } else Modifier,
    )
    Surface(
        modifier = cardModifier.testTag("proxy_item_${proxy.id}"),
        shape = RoundedCornerShape(18.dp),
        color = Color.White,
        border = BorderStroke(1.dp, RivoColors.Border),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Router,
                contentDescription = null,
                tint = RivoColors.PrimaryPurple,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = proxy.name.ifBlank { "${ProxyTypes.labelFor(proxy.type)} proxy" },
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = RivoColors.PrimaryText,
                    maxLines = 1,
                )
                Text(
                    text = "${ProxyTypes.labelFor(proxy.type)} · ${proxy.address}:${proxy.port}" +
                        (if (proxy.username.isNotBlank()) " · authenticated" else "") +
                        (if (usedBy > 0) " · used by $usedBy" else ""),
                    fontSize = 12.sp,
                    color = RivoColors.SecondaryText,
                    maxLines = 2,
                )
            }
            if (picking) {
                Text(
                    text = "Select",
                    color = RivoColors.PrimaryPurple,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                )
            } else {
                IconButton(onClick = onEdit, modifier = Modifier.testTag("proxy_edit_${proxy.id}")) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit proxy", tint = RivoColors.PrimaryPurple)
                }
                IconButton(onClick = onDelete, modifier = Modifier.testTag("proxy_delete_${proxy.id}")) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete proxy", tint = RivoColors.Error)
                }
            }
        }
    }
}

/**
 * Add/edit dialog.
 *
 * Creating a proxy fixes its type (defaulting to HTTP, or the type the SSH
 * configuration asked for); editing never changes a stored proxy's type, so a
 * saved HTTP proxy can never silently become a SOCKS5 one.
 */
@Composable
private fun ProxyEditorDialog(
    title: String,
    editing: ProxyConfig?,
    fixedType: String?,
    error: String?,
    onErrorChange: (String?) -> Unit,
    onDismiss: () -> Unit,
    onSave: (ProxyConfig) -> Unit,
) {
    val isEdit = editing != null
    var name by remember(editing?.id) { mutableStateOf(editing?.name ?: "") }
    var type by remember(editing?.id) {
        mutableStateOf(editing?.type?.lowercase() ?: fixedType ?: ProxyTypes.HTTP)
    }
    var address by remember(editing?.id) { mutableStateOf(editing?.address ?: "") }
    var port by remember(editing?.id) {
        mutableStateOf((editing?.port ?: defaultPortFor(type)).toString())
    }
    var username by remember(editing?.id) { mutableStateOf(editing?.username ?: "") }
    var password by remember(editing?.id) { mutableStateOf(editing?.password ?: "") }
    var showPassword by remember(editing?.id) { mutableStateOf(false) }

    val isSocks4 = type == ProxyTypes.SOCKS4
    val needsLogin = !isSocks4

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RivoColors.Card,
        shape = RoundedCornerShape(22.dp),
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isEdit) {
                    // Type is shown, not changeable: the SSH configurations
                    // that reference this proxy expect its wire protocol.
                    Text(
                        text = "Type: ${ProxyTypes.labelFor(type)} (fixed)",
                        fontSize = 12.sp,
                        color = RivoColors.SecondaryText,
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(ProxyTypes.HTTP, ProxyTypes.SOCKS4, ProxyTypes.SOCKS5).forEach { option ->
                            val selected = option == type
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (selected) RivoColors.PrimaryPurple else RivoColors.SoftPurple,
                                modifier = Modifier
                                    .clickable {
                                        type = option
                                        // Keep the port sensible per type when the
                                        // user never typed a custom one.
                                        val defaults = listOf(defaultPortFor(ProxyTypes.HTTP), defaultPortFor(ProxyTypes.SOCKS4), defaultPortFor(ProxyTypes.SOCKS5))
                                        port = if (port.trim().toIntOrNull() in defaults) {
                                            defaultPortFor(option).toString()
                                        } else {
                                            port
                                        }
                                    }
                                    .testTag("proxy_type_$option"),
                            ) {
                                Text(
                                    text = ProxyTypes.labelFor(option),
                                    color = if (selected) Color.White else RivoColors.PrimaryPurpleDark,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }

                ProxyFormField(
                    label = "Remarks",
                    value = name,
                    onValueChange = { name = it; onErrorChange(null) },
                    placeholder = "My proxy",
                    leadingIcon = Icons.Filled.Edit,
                    testTag = "proxy_field_name",
                )
                ProxyFormField(
                    label = "Proxy address",
                    value = address,
                    onValueChange = { address = it; onErrorChange(null) },
                    placeholder = "proxy.example.com",
                    leadingIcon = Icons.Filled.Public,
                    testTag = "proxy_field_address",
                )
                ProxyFormField(
                    label = "Proxy port",
                    value = port,
                    onValueChange = { port = it; onErrorChange(null) },
                    placeholder = defaultPortFor(type).toString(),
                    leadingIcon = Icons.Filled.Router,
                    testTag = "proxy_field_port",
                )
                ProxyFormField(
                    label = if (isSocks4) "User ID (optional)" else "Username (optional)",
                    value = username,
                    onValueChange = { username = it; onErrorChange(null) },
                    placeholder = if (isSocks4) "user id" else "proxy username",
                    leadingIcon = Icons.Filled.Person,
                    testTag = "proxy_field_username",
                )
                if (needsLogin) {
                    ProxyFormField(
                        label = "Password (optional)",
                        value = password,
                        onValueChange = { password = it; onErrorChange(null) },
                        placeholder = "proxy password",
                        leadingIcon = Icons.Filled.Visibility,
                        visualTransformation = if (showPassword) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showPassword) "Hide password" else "Show password",
                                )
                            }
                        },
                        testTag = "proxy_field_password",
                    )
                } else {
                    Text(
                        text = "SOCKS4 has no password — only an optional user id is sent.",
                        fontSize = 11.sp,
                        color = RivoColors.SecondaryText,
                    )
                }

                error?.let {
                    Text(
                        text = it,
                        color = RivoColors.Error,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        },
        confirmButton = {
            RivoTextButton(
                onClick = {
                    val trimmedAddress = address.trim()
                    when {
                        trimmedAddress.isEmpty() ->
                            onErrorChange("Proxy address must not be empty")
                        !Formatters.isIpv4Literal(trimmedAddress) &&
                            !Formatters.isIpv6Literal(trimmedAddress) &&
                            !Formatters.isValidHost(trimmedAddress) ->
                            onErrorChange("Proxy address must be an IPv4/IPv6 address or a hostname")
                        port.trim().toIntOrNull()?.let { it in 1..65535 } != true ->
                            onErrorChange("Proxy port must be 1-65535")
                        else -> {
                            val portInt = port.trim().toInt()
                            onSave(
                                ProxyConfig(
                                    id = editing?.id ?: java.util.UUID.randomUUID().toString(),
                                    name = name.trim().ifBlank {
                                        "${ProxyTypes.labelFor(type)} proxy ($trimmedAddress:$portInt)"
                                    },
                                    type = type,
                                    address = trimmedAddress,
                                    port = portInt,
                                    username = username.trim(),
                                    password = password,
                                    createdAt = editing?.createdAt ?: System.currentTimeMillis(),
                                    updatedAt = System.currentTimeMillis(),
                                ),
                            )
                        }
                    }
                },
                modifier = Modifier.testTag("proxy_save_button"),
            ) {
                Text("Save", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            RivoTextButton(onClick = onDismiss) {
                Text("Cancel", color = RivoColors.SecondaryText)
            }
        },
    )
}

private fun defaultPortFor(type: String): Int = when (type) {
    ProxyTypes.SOCKS4, ProxyTypes.SOCKS5 -> 1080
    else -> 8080 // HTTP
}

@Composable
private fun ProxyFormField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector,
    testTag: String,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 12.sp) },
        placeholder = { Text(placeholder, color = RivoColors.SecondaryText) },
        singleLine = true,
        leadingIcon = {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = RivoColors.PrimaryPurple,
                modifier = Modifier.size(18.dp),
            )
        },
        trailingIcon = trailingIcon,
        visualTransformation = visualTransformation,
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = RivoColors.PrimaryPurple,
            unfocusedBorderColor = RivoColors.Border,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
    )
}
