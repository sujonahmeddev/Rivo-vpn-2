package app.rivo.vpn.ui.screens

import android.net.VpnService
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FolderSpecial
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import app.rivo.vpn.ui.theme.rememberRivoTap
import app.rivo.vpn.ui.components.RivoButton
import androidx.compose.material3.ButtonDefaults
import app.rivo.vpn.ui.components.RivoCheckbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import app.rivo.vpn.ui.components.RivoFilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import app.rivo.vpn.ui.components.RivoIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import app.rivo.vpn.ui.components.RivoOutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import app.rivo.vpn.ui.components.RivoTextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rivo.vpn.AppGraph
import app.rivo.vpn.core.model.AppSettings
import app.rivo.vpn.core.model.ConfigCollection
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.core.security.Redactor
import app.rivo.vpn.engine.EngineConnectResult
import app.rivo.vpn.engine.ProtocolValidator
import app.rivo.vpn.net.tools.BestConfigReport
import app.rivo.vpn.service.RivoVpnService
import app.rivo.vpn.ui.components.EmptyState
import app.rivo.vpn.ui.components.GlassCard
import app.rivo.vpn.ui.components.NewCollectionDialog
import app.rivo.vpn.ui.components.PasteShareLinkDialog
import app.rivo.vpn.ui.components.ProtocolBadge
import app.rivo.vpn.ui.components.parseHexColor
import app.rivo.vpn.ui.components.rememberSayer
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.launch

private enum class ConfigSortOrder(val label: String) {
    RECENTLY_UPDATED("Recently updated"),
    NAME_ASC("Name (A–Z)"),
    FAVORITES_FIRST("Favorites first"),
}

private enum class ConfigTab {
    CONFIGS,
    COLLECTIONS,
}

private sealed class TestConnState {
    data object Idle : TestConnState()
    data object Testing : TestConnState()
    data class Reachable(val handshakeMs: Long) : TestConnState()
    data class Failed(val error: String) : TestConnState()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfigsScreen(
    graph: AppGraph,
    onOpenAddVpn: () -> Unit,
    onOpenImportPicker: () -> Unit,
    onOpenExport: (String) -> Unit,
    modifier: Modifier = Modifier,
    onEditConfig: (String) -> Unit = {},
    onOpenQrScanner: () -> Unit = {},
    onImportLink: (String) -> Unit = {},
) {
    val context = LocalContext.current
    // Confirmations go through the shell's snackbar, not a system Toast.
    // rememberSayer() keeps that surface when one exists and only falls back
    // to a Toast when this screen is composed outside the app shell.
    val say = rememberSayer()
    val scope = rememberCoroutineScope()
    var showPasteLinkDialog by remember { mutableStateOf(false) }

    val configs by graph.configRepository.configsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val collections by graph.configRepository.collectionsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by graph.settingsDataStore.settingsFlow.collectAsStateWithLifecycle(initialValue = AppSettings())

    var activeTab by rememberSaveable { mutableStateOf(ConfigTab.CONFIGS) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var sortOrder by rememberSaveable { mutableStateOf(ConfigSortOrder.RECENTLY_UPDATED) }
    var showSortMenu by remember { mutableStateOf(false) }

    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var showMoveMenu by remember { mutableStateOf(false) }
    var showBulkDeleteDialog by remember { mutableStateOf(false) }

    var detailConfig by remember { mutableStateOf<VpnConfig?>(null) }
    var renameTarget by remember { mutableStateOf<VpnConfig?>(null) }
    var deleteTarget by remember { mutableStateOf<VpnConfig?>(null) }

    var showAutoBestDialog by remember { mutableStateOf(false) }
    var showNewCollectionDialog by remember { mutableStateOf(false) }
    var renameCollectionTarget by remember { mutableStateOf<ConfigCollection?>(null) }
    var deleteCollectionTarget by remember { mutableStateOf<ConfigCollection?>(null) }

    val effectiveActiveId = remember(configs, settings.activeConfigId) {
        if (!settings.activeConfigId.isNullOrBlank() && configs.any { it.id == settings.activeConfigId }) {
            settings.activeConfigId
        } else {
            configs.maxByOrNull { it.updatedAt }?.id
        }
    }

    val filteredConfigs = remember(configs, searchQuery, favoritesOnly, sortOrder) {
        val q = searchQuery.trim().lowercase()
        configs
            .filter { cfg ->
                if (favoritesOnly && !cfg.favorite) return@filter false
                if (q.isEmpty()) return@filter true
                if (cfg.locked) {
                    // Only the name. Matching on the protocol would let someone
                    // find a locked file by guessing what it uses, which is the
                    // one fact the sender locked away.
                    cfg.name.lowercase().contains(q)
                } else {
                    cfg.name.lowercase().contains(q) ||
                        // Searching "dnstt", a host, or a username used to find
                        // a locked file - each answers a question the lock exists
                        // to refuse, and the screen never shows those fields. A
                        // locked file matches on its name and comment only, which
                        // is exactly what is visible on its card.
                        (
                            !cfg.locked && (
                                cfg.host.lowercase().contains(q) ||
                                    cfg.username.lowercase().contains(q) ||
                                    cfg.protocol.displayName.lowercase().contains(q)
                                )
                            ) ||
                        cfg.comment.lowercase().contains(q)
                }
            }
            .let { list ->
                when (sortOrder) {
                    ConfigSortOrder.RECENTLY_UPDATED -> list.sortedByDescending { it.updatedAt }
                    ConfigSortOrder.NAME_ASC -> list.sortedBy { it.name.lowercase() }
                    ConfigSortOrder.FAVORITES_FIRST -> list.sortedWith(
                        compareByDescending<VpnConfig> { it.favorite }.thenByDescending { it.updatedAt }
                    )
                }
            }
    }

    LaunchedEffect(selectionMode, selectedIds) {
        if (selectionMode && selectedIds.isEmpty()) {
            selectionMode = false
        }
    }

    // imePadding: the search field is in the fixed header and the list below is a
    // LazyColumn, so shrinking the whole screen by the keyboard inset is what
    // lets the list scroll while typing instead of hiding behind the keyboard.
    Box(modifier = modifier.fillMaxSize().imePadding()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp),
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            // 6.1 Header or 6.8 Multi-select bar
            if (selectionMode) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = RivoColors.SoftPurple,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RivoIconButton(onClick = {
                            selectedIds = emptySet()
                            selectionMode = false
                        }) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Exit selection",
                                tint = RivoColors.PrimaryPurpleDark,
                            )
                        }
                        Text(
                            text = "${selectedIds.size} selected",
                            color = RivoColors.PrimaryPurpleDark,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        RivoTextButton(onClick = {
                            // "All" means all that can be shared; a locked file
                            // stays in the list (the user needs to see it) but is
                            // never swept into an export.
                            selectedIds = filteredConfigs
                                .filter { it.canBeExported }
                                .map { it.id }
                                .toSet()
                        }) {
                            Text("All", color = RivoColors.PrimaryPurpleDark, fontWeight = FontWeight.Bold)
                        }
                        RivoIconButton(onClick = {
                            // Guard at the source as well as in the exporter: a
                            // locked file may be used but never passed on.
                            val shareable = filteredConfigs
                                .filter { it.id in selectedIds && it.canBeExported }
                                .map { it.id }
                            if (shareable.isNotEmpty()) {
                                onOpenExport("ids:${shareable.joinToString(",")}")
                            }
                        }) {
                            Icon(
                                imageVector = Icons.Filled.Upload,
                                contentDescription = "Export selected",
                                tint = RivoColors.PrimaryPurpleDark,
                            )
                        }
                        Box {
                            RivoIconButton(onClick = { showMoveMenu = true }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.DriveFileMove,
                                    contentDescription = "Move to collection",
                                    tint = RivoColors.PrimaryPurpleDark,
                                )
                            }
                            DropdownMenu(
                                expanded = showMoveMenu,
                                onDismissRequest = { showMoveMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Remove from collection") },
                                    onClick = {
                                        showMoveMenu = false
                                        val ids = selectedIds.toList()
                                        scope.launch {
                                            graph.configRepository.moveToCollection(ids, null)
                                            selectedIds = emptySet()
                                            selectionMode = false
                                        }
                                    },
                                )
                                collections.forEach { col ->
                                    DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(10.dp)
                                                        .clip(CircleShape)
                                                        .background(parseHexColor(col.colorHex)),
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(col.name)
                                            }
                                        },
                                        onClick = {
                                            showMoveMenu = false
                                            val ids = selectedIds.toList()
                                            scope.launch {
                                                graph.configRepository.moveToCollection(ids, col.id)
                                                selectedIds = emptySet()
                                                selectionMode = false
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        RivoIconButton(onClick = { showBulkDeleteDialog = true }) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "Delete selected",
                                tint = RivoColors.Error,
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Configurations",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = RivoColors.PrimaryText,
                        )
                        Text(
                            // Said "DNSTT + SSH only" no matter what was saved,
                            // which was wrong in a mixed list and named a protocol
                            // for no reason. The count is the useful part.
                            text = "${configs.size} saved",
                            style = MaterialTheme.typography.bodySmall,
                            color = RivoColors.SecondaryText,
                        )
                    }
                    Box {
                        RivoIconButton(
                            onClick = { showSortMenu = true },
                            modifier = Modifier.testTag("configs_sort_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Sort,
                                contentDescription = "Sort configurations",
                                tint = RivoColors.PrimaryText,
                            )
                        }
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                        ) {
                            ConfigSortOrder.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    trailingIcon = if (sortOrder == option) {
                                        {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = null,
                                                tint = RivoColors.PrimaryPurple,
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        sortOrder = option
                                        showSortMenu = false
                                    },
                                )
                            }
                        }
                    }
                    RivoIconButton(
                        onClick = { showAutoBestDialog = true },
                        modifier = Modifier.testTag("configs_best_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = "Auto Best Config",
                            tint = RivoColors.PrimaryPurple,
                        )
                    }
                    RivoIconButton(
                        onClick = {
                            if (activeTab == ConfigTab.CONFIGS && filteredConfigs.isNotEmpty()) {
                                selectionMode = true
                                selectedIds = setOf(filteredConfigs.first().id)
                            }
                        },
                        modifier = Modifier.testTag("configs_multiselect_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CheckBoxOutlineBlank,
                            contentDescription = "Multi-select",
                            tint = RivoColors.PrimaryText,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 6.2 Search field
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search name, host, username…", color = RivoColors.SecondaryText) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = RivoColors.SecondaryText,
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        RivoIconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Clear search",
                                tint = RivoColors.SecondaryText,
                            )
                        }
                    }
                } else null,
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = RivoColors.PrimaryPurple,
                    unfocusedBorderColor = RivoColors.Border,
                    focusedContainerColor = Color.White,
                    unfocusedContainerColor = Color.White,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("configs_search_field"),
            )

            Spacer(modifier = Modifier.height(10.dp))

            // 6.3 Tab pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TabPillButton(
                    text = "Configs",
                    selected = activeTab == ConfigTab.CONFIGS,
                    onClick = { activeTab = ConfigTab.CONFIGS },
                    modifier = Modifier.testTag("configs_tab_configs"),
                )
                TabPillButton(
                    text = "Collections (${collections.size})",
                    selected = activeTab == ConfigTab.COLLECTIONS,
                    onClick = {
                        activeTab = ConfigTab.COLLECTIONS
                        selectionMode = false
                        selectedIds = emptySet()
                    },
                    modifier = Modifier.testTag("configs_tab_collections"),
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (activeTab == ConfigTab.CONFIGS) {
                // 6.4 Filter chips
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RivoFilterChip(
                        selected = favoritesOnly,
                        onClick = { favoritesOnly = true },
                        label = { Text("★ Favorites") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = RivoColors.SoftPurple,
                            selectedLabelColor = RivoColors.PrimaryPurpleDark,
                        ),
                    )
                    RivoFilterChip(
                        selected = !favoritesOnly,
                        onClick = { favoritesOnly = false },
                        label = { Text("All") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = RivoColors.SoftPurple,
                            selectedLabelColor = RivoColors.PrimaryPurpleDark,
                        ),
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                if (configs.isEmpty() && searchQuery.isBlank() && !favoritesOnly) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(bottom = 104.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                    EmptyState(
                        icon = Icons.Filled.FileDownload,
                        title = "No configurations yet",
                        subtitle = "Import a .rivo file or create one.",
                        actionLabel = "Import .rivo",
                        onAction = onOpenImportPicker,
                        secondaryLinkLabel = "Create custom configuration",
                        onSecondaryLink = onOpenAddVpn,
                        tertiaryLinkLabel = "Scan QR code",
                        onTertiaryLink = onOpenQrScanner,
                    )
                        }
                    }
                } else if (filteredConfigs.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(bottom = 104.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                    EmptyState(
                        icon = Icons.Filled.Search,
                        title = "No matches",
                        subtitle = "Nothing matches the current search or filters.",
                    )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 92.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(filteredConfigs, key = { it.id }) { cfg ->
                            val isSelected = cfg.id in selectedIds
                            // Deleting or importing a config used to make the
                            // list snap: the rows below jumped up with no sign
                            // that anything had left. animateItem moves the
                            // survivors and fades the arrival/removal, so the
                            // eye can follow what changed.
                            ConfigItemCard(
                                config = cfg,
                                isActive = cfg.id == effectiveActiveId,
                                selectionMode = selectionMode,
                                isSelected = isSelected,
                                onTap = {
                                    if (selectionMode) {
                                        selectedIds = if (isSelected) {
                                            selectedIds - cfg.id
                                        } else {
                                            selectedIds + cfg.id
                                        }
                                    } else {
                                        detailConfig = cfg
                                    }
                                },
                                onToggleFavorite = {
                                    scope.launch {
                                        graph.configRepository.setFavorite(cfg.id, !cfg.favorite)
                                    }
                                },
                                onDetails = { detailConfig = cfg },
                                onEdit = { onEditConfig(cfg.id) },
                                onRename = { renameTarget = cfg },
                                onDuplicate = {
                                    scope.launch { graph.configRepository.duplicateConfig(cfg) }
                                },
                                onExport = { onOpenExport("ids:${cfg.id}") },
                                onDelete = { deleteTarget = cfg },
                                // Keyed above, so Compose knows which row is
                                // which; this makes the list animate the move
                                // instead of redrawing it.
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
            } else {
                // 6.10 COLLECTIONS TAB
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Collections",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = RivoColors.PrimaryText,
                    )
                    AssistChip(
                        onClick = { showNewCollectionDialog = true },
                        label = { Text("+ New collection", color = RivoColors.PrimaryPurpleDark, fontWeight = FontWeight.SemiBold) },
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                if (collections.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(bottom = 104.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                    EmptyState(
                        icon = Icons.Filled.FolderSpecial,
                        title = "No collections yet",
                        subtitle = "Group configs by region or provider.",
                    )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(collections, key = { it.id }) { col ->
                            val memberCount = configs.count { it.collectionId == col.id }
                            val colColor = parseHexColor(col.colorHex)
                            GlassCard(
                                cornerRadius = 18.dp,
                                contentPadding = PaddingValues(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateItem(),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(colColor.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clip(CircleShape)
                                                .background(colColor),
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = col.name,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            color = RivoColors.PrimaryText,
                                        )
                                        Text(
                                            text = "$memberCount configuration(s)",
                                            fontSize = 12.sp,
                                            color = RivoColors.SecondaryText,
                                        )
                                    }
                                    RivoIconButton(onClick = { onOpenExport("collection:${col.id}") }) {
                                        Icon(
                                            imageVector = Icons.Filled.Upload,
                                            contentDescription = "Export collection",
                                            tint = RivoColors.PrimaryPurple,
                                        )
                                    }
                                    RivoIconButton(onClick = { renameCollectionTarget = col }) {
                                        Icon(
                                            imageVector = Icons.Filled.Edit,
                                            contentDescription = "Rename collection",
                                            tint = RivoColors.SecondaryText,
                                        )
                                    }
                                    RivoIconButton(onClick = { deleteCollectionTarget = col }) {
                                        Icon(
                                            imageVector = Icons.Filled.Delete,
                                            contentDescription = "Delete collection",
                                            tint = RivoColors.Error,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6.11 Floating action button on CONFIGS tab when not in selection mode
        if (activeTab == ConfigTab.CONFIGS && !selectionMode) {
            FloatingActionButton(
                onClick = { showPasteLinkDialog = true },
                shape = CircleShape,
                containerColor = Color.White,
                contentColor = RivoColors.PrimaryPurple,
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 84.dp, bottom = 24.dp)
                    .size(46.dp)
                    .testTag("configs_paste_link_fab"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Link,
                    contentDescription = "Import share link",
                    modifier = Modifier.size(22.dp),
                )
            }

            FloatingActionButton(
                onClick = onOpenAddVpn,
                shape = CircleShape,
                containerColor = RivoColors.PrimaryPurple,
                contentColor = Color.White,
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 6.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 22.dp)
                    .size(54.dp)
                    .testTag("configs_fab"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = "Add configuration",
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }

    if (showPasteLinkDialog) {
        PasteShareLinkDialog(
            title = "Import share link",
            hint = "vless://, vmess://, trojan://, ss://, ssr://, hysteria2://, tuic://, wg://, socks://",
            onDismiss = { showPasteLinkDialog = false },
            onConfirm = { link ->
                showPasteLinkDialog = false
                onImportLink(link)
            },
        )
    }

    // 6.7 Config detail bottom sheet
    detailConfig?.let { cfg ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var testState by remember(cfg.id) { mutableStateOf<TestConnState>(TestConnState.Idle) }

        ModalBottomSheet(
            onDismissRequest = { detailConfig = null },
            sheetState = sheetState,
            containerColor = Color.White,
            shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = cfg.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = RivoColors.PrimaryText,
                            )
                            if (cfg.locked) {
                                Icon(
                                    imageVector = Icons.Filled.Lock,
                                    contentDescription = "Locked",
                                    tint = RivoColors.SecondaryText,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .testTag("sheet_lock_badge_${cfg.id}"),
                                )
                            }
                        }
                        if (cfg.safeSummary.isNotBlank()) {
                            Text(
                                text = cfg.safeSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = RivoColors.SecondaryText,
                            )
                        }
                    }
                    ProtocolBadge(cfg.badgeLabel)
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(RivoColors.SuccessTintBg)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = RivoColors.Success,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        // A locked config must not name its engine either: the
                        // generic wording still tells the truth and says nothing.
                        text = if (cfg.locked) {
                            "Bundled engine available"
                        } else if (cfg.protocol.usesSingBox) {
                            "Bundled sing-box core available"
                        } else {
                            "Built-in ${cfg.protocol.displayName} engine available"
                        },
                        color = RivoColors.Success,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))
                if (cfg.locked) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("locked_sheet_notice"),
                        shape = RoundedCornerShape(14.dp),
                        color = RivoColors.SoftPurple,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = "Locked file",
                                tint = RivoColors.PrimaryPurpleDark,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "This file is locked — it connects, but its details cannot be viewed or edited.",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = RivoColors.PrimaryPurpleDark,
                            )
                        }
                    }
                } else {
                    SheetDetailRow("Username", cfg.username.ifBlank { "—" })
                    SheetDetailRow("Password", if (cfg.password.isNotEmpty()) "••••••••" else "—")
                    SheetDetailRow("Created", Formatters.formatDateTime(cfg.createdAt))
                    cfg.expiresAt?.let { exp ->
                        SheetDetailRow("Expires", Formatters.formatDateTime(exp))
                    }
                    if (cfg.comment.isNotBlank()) {
                        SheetDetailRow("Comment", cfg.comment)
                    }
                    cfg.extras.forEach { (key, value) ->
                        val displayVal = if (Redactor.isSensitiveExtraKey(key)) "••••••••" else value
                        SheetDetailRow(key, displayVal.ifBlank { "—" })
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Button row 1
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val isAlreadyActive = cfg.id == effectiveActiveId
                    RivoButton(
                        onClick = {
                            scope.launch {
                                graph.settingsDataStore.setActiveConfigId(cfg.id)
                                detailConfig = null
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = RivoColors.PrimaryPurple),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = if (isAlreadyActive) "Selected ✓" else "Set active",
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                    RivoOutlinedButton(
                        onClick = {
                            detailConfig = null
                            onOpenExport("ids:${cfg.id}")
                        },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, RivoColors.Border),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Export", color = RivoColors.PrimaryText, fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Button row 2
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RivoOutlinedButton(
                        onClick = {
                            val validationErrors = ProtocolValidator.validate(cfg)
                            if (validationErrors.isNotEmpty()) {
                                testState = TestConnState.Failed(validationErrors.joinToString("; "))
                                return@RivoOutlinedButton
                            }
                            testState = TestConnState.Testing
                            scope.launch {
                                // The SSH config may reference a saved proxy — the
                                // credentials are merged in memory only.
                                val resolution = graph.resolveSshProxyForConnect(cfg)
                                if (resolution is app.rivo.vpn.engine.ssh.SshProxyResolver.Result.Unresolvable) {
                                    testState = TestConnState.Failed(resolution.message)
                                    return@launch
                                }
                                val target = (resolution as? app.rivo.vpn.engine.ssh.SshProxyResolver.Result.Resolved)?.config ?: cfg
                                val engine = graph.createVpnEngine(target)
                                val res = try {
                                    engine.connect(target, timeoutOverrideMs = 12_000)
                                } finally {
                                    engine.disconnect()
                                }
                                testState = when (res) {
                                    is EngineConnectResult.Success -> TestConnState.Reachable(res.handshakeMs)
                                    is EngineConnectResult.Failure -> {
                                        val safeMsg = if (cfg.locked) {
                                            Redactor.redactForLocked(res.message, cfg)
                                        } else {
                                            res.message
                                        }
                                        val msg = if (safeMsg.contains("timeout", ignoreCase = true) ||
                                            safeMsg.contains("timed out", ignoreCase = true)
                                        ) {
                                            "No response (timeout)"
                                        } else {
                                            safeMsg
                                        }
                                        TestConnState.Failed(msg)
                                    }
                                }
                            }
                        },
                        enabled = testState !is TestConnState.Testing,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, RivoColors.Border),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Science,
                            contentDescription = null,
                            tint = RivoColors.PrimaryPurple,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Test connection", color = RivoColors.PrimaryText, fontWeight = FontWeight.SemiBold)
                    }
                    if (!cfg.locked) {
                        RivoOutlinedButton(
                            onClick = {
                                detailConfig = null
                                onEditConfig(cfg.id)
                            },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, RivoColors.Border),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sheet_edit_button"),
                        ) {
                            Text("Edit", color = RivoColors.PrimaryText, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (!cfg.locked) {
                    Spacer(modifier = Modifier.height(8.dp))
                    RivoOutlinedButton(
                        onClick = {
                            scope.launch {
                                graph.configRepository.duplicateConfig(cfg)
                                detailConfig = null
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, RivoColors.Border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sheet_duplicate_button"),
                    ) {
                        Text("Duplicate", color = RivoColors.PrimaryText, fontWeight = FontWeight.SemiBold)
                    }
                }

                when (val ts = testState) {
                    TestConnState.Idle -> Unit
                    TestConnState.Testing -> {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = RivoColors.PrimaryPurple,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Testing…", fontSize = 13.sp, color = RivoColors.SecondaryText)
                        }
                    }
                    is TestConnState.Reachable -> {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Reachable — handshake ${ts.handshakeMs} ms",
                            color = RivoColors.Success,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                    }
                    is TestConnState.Failed -> {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = ts.error,
                            color = RivoColors.Error,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Box(modifier = Modifier.fillMaxWidth()) {
                    RivoTextButton(
                        onClick = {
                            detailConfig = null
                            deleteTarget = cfg
                        },
                        modifier = Modifier.align(Alignment.CenterEnd),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = null,
                            tint = RivoColors.Error,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Delete", color = RivoColors.Error, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    // Rename config dialog
    renameTarget?.let { cfg ->
        var newName by remember(cfg.id) { mutableStateOf(cfg.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Rename configuration", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                RivoTextButton(
                    onClick = {
                        val trimmed = newName.trim()
                        if (trimmed.isNotEmpty()) {
                            scope.launch { graph.configRepository.renameConfig(cfg.id, trimmed) }
                        }
                        renameTarget = null
                    },
                ) {
                    Text("Rename", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                RivoTextButton(onClick = { renameTarget = null }) {
                    Text("Cancel", color = RivoColors.SecondaryText)
                }
            },
        )
    }

    // Delete single config dialog
    deleteTarget?.let { cfg ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Delete \"${cfg.name}\"?", fontWeight = FontWeight.Bold) },
            text = {
                Text("Permanently deletes this configuration.")
            },
            confirmButton = {
                RivoTextButton(
                    onClick = {
                        scope.launch { graph.configRepository.deleteConfig(cfg.id) }
                        deleteTarget = null
                    },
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

    // Bulk delete dialog
    if (showBulkDeleteDialog) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { showBulkDeleteDialog = false },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Delete $count configuration(s)?", fontWeight = FontWeight.Bold) },
            text = { Text("This permanently removes the selected configurations.") },
            confirmButton = {
                RivoTextButton(
                    onClick = {
                        val ids = selectedIds.toList()
                        scope.launch {
                            graph.configRepository.deleteConfigs(ids)
                            selectedIds = emptySet()
                            selectionMode = false
                        }
                        showBulkDeleteDialog = false
                    },
                ) {
                    Text("Delete all", color = RivoColors.Error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                RivoTextButton(onClick = { showBulkDeleteDialog = false }) {
                    Text("Cancel", color = RivoColors.SecondaryText)
                }
            },
        )
    }

    // 6.9 Auto Best Config dialog
    if (showAutoBestDialog) {
        AutoBestConfigDialog(
            graph = graph,
            configs = configs,
            onDismiss = { showAutoBestDialog = false },
            onConnectWinner = { winnerId ->
                scope.launch {
                    graph.settingsDataStore.setActiveConfigId(winnerId)
                    if (VpnService.prepare(context) != null) {
                        say("Grant the VPN permission from the Home screen once, then try again")
                    } else {
                        RivoVpnService.startConnect(context, winnerId)
                        showAutoBestDialog = false
                    }
                }
            },
        )
    }

    // New collection dialog
    if (showNewCollectionDialog) {
        NewCollectionDialog(
            onDismiss = { showNewCollectionDialog = false },
            onCreate = { name, color ->
                scope.launch { graph.configRepository.createCollection(name, color) }
                showNewCollectionDialog = false
            },
        )
    }

    // Rename collection dialog
    renameCollectionTarget?.let { col ->
        var colName by remember(col.id) { mutableStateOf(col.name) }
        AlertDialog(
            onDismissRequest = { renameCollectionTarget = null },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Rename collection", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = colName,
                    onValueChange = { colName = it },
                    label = { Text("Collection name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                RivoTextButton(
                    onClick = {
                        val trimmed = colName.trim()
                        if (trimmed.isNotEmpty()) {
                            scope.launch { graph.configRepository.renameCollection(col.id, trimmed) }
                        }
                        renameCollectionTarget = null
                    },
                ) {
                    Text("Rename", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                RivoTextButton(onClick = { renameCollectionTarget = null }) {
                    Text("Cancel", color = RivoColors.SecondaryText)
                }
            },
        )
    }

    // Delete collection dialog
    deleteCollectionTarget?.let { col ->
        AlertDialog(
            onDismissRequest = { deleteCollectionTarget = null },
            containerColor = RivoColors.Card,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Delete collection \"${col.name}\"?", fontWeight = FontWeight.Bold) },
            text = {
                Text("Removes collection; configs remain.")
            },
            confirmButton = {
                RivoTextButton(
                    onClick = {
                        scope.launch { graph.configRepository.deleteCollection(col.id) }
                        deleteCollectionTarget = null
                    },
                ) {
                    Text("Delete", color = RivoColors.Error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                RivoTextButton(onClick = { deleteCollectionTarget = null }) {
                    Text("Cancel", color = RivoColors.SecondaryText)
                }
            },
        )
    }
}

@Composable
private fun TabPillButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // A hand-drawn pill: the tick is what tells the finger it landed, because a
    // colour swap alone reads as "nothing happened" while the finger is down.
    val tap = rememberRivoTap()
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = {
                tap()
                onClick()
            }),
        shape = RoundedCornerShape(50),
        color = if (selected) RivoColors.PrimaryPurple else RivoColors.SoftPurple,
    ) {
        Text(
            text = text,
            color = if (selected) Color.White else RivoColors.PrimaryPurpleDark,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
        )
    }
}

@Composable
private fun ConfigItemCard(
    config: VpnConfig,
    isActive: Boolean,
    selectionMode: Boolean,
    isSelected: Boolean,
    onTap: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDetails: () -> Unit,
    onEdit: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showMenu by remember { mutableStateOf(false) }
    val expiryText = Formatters.formatRelativeExpiry(config.expiresAt)
    val isExpired = config.isExpired()

    GlassCard(
        cornerRadius = 18.dp,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        onClick = onTap,
        modifier = modifier
            .fillMaxWidth()
            .testTag("config_card_${config.id}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectionMode) {
                RivoCheckbox(
                    checked = isSelected,
                    onCheckedChange = { onTap() },
                    colors = CheckboxDefaults.colors(checkedColor = RivoColors.PrimaryPurple),
                )
                Spacer(modifier = Modifier.width(4.dp))
            }

            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(RivoColors.SoftPurple),
                contentAlignment = Alignment.Center,
            ) {
                // Was `protocol.shortCode`: for a locked file that printed "DN",
                // "VL", "SS"… which names the protocol the lock exists to hide.
                // A locked file shows a padlock instead.
                if (config.locked) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        tint = RivoColors.PrimaryPurpleDark,
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Text(
                        text = config.safeShortCode,
                        color = RivoColors.PrimaryPurpleDark,
                        fontWeight = FontWeight.Black,
                        fontSize = 15.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = config.name,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = RivoColors.PrimaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (config.locked) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = "Locked",
                            tint = RivoColors.SecondaryText,
                            modifier = Modifier
                                .size(14.dp)
                                .testTag("config_lock_badge_${config.id}"),
                        )
                    }
                    if (isActive) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(RivoColors.SuccessTintBg)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "ACTIVE",
                                color = RivoColors.Success,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                    }
                }
                if (config.safeSummary.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = config.safeSummary,
                        fontSize = 12.sp,
                        color = RivoColors.SecondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProtocolBadge(config.badgeLabel)
                    if (expiryText != null) {
                        Text(
                            text = expiryText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isExpired) RivoColors.Error else RivoColors.Warning,
                        )
                    }
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                RivoIconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        imageVector = if (config.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = "Toggle favorite",
                        tint = if (config.favorite) RivoColors.Error else RivoColors.SecondaryText,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Box {
                    RivoIconButton(
                        onClick = { showMenu = true },
                        modifier = Modifier
                            .size(38.dp)
                            .testTag("config_menu_${config.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = "More actions",
                            tint = RivoColors.SecondaryText,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                    ) {
                        DropdownMenuItem(text = { Text("Details") }, onClick = { showMenu = false; onDetails() })
                        if (!config.locked) {
                            DropdownMenuItem(text = { Text("Edit") }, onClick = { showMenu = false; onEdit() })
                            DropdownMenuItem(text = { Text("Rename") }, onClick = { showMenu = false; onRename() })
                            DropdownMenuItem(text = { Text("Duplicate") }, onClick = { showMenu = false; onDuplicate() })
                        }
                        // A locked file has no Export action at all: it is used,
                        // not forwarded, and a disabled item would only invite
                        // the tap that cannot work.
                        if (config.canBeExported) {
                            DropdownMenuItem(text = { Text("Export") }, onClick = { showMenu = false; onExport() })
                        }
                        DropdownMenuItem(
                            text = { Text("Delete", color = RivoColors.Error) },
                            onClick = { showMenu = false; onDelete() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = RivoColors.SecondaryText,
            modifier = Modifier.width(110.dp),
        )
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = RivoColors.PrimaryText,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AutoBestConfigDialog(
    graph: AppGraph,
    configs: List<VpnConfig>,
    onDismiss: () -> Unit,
    onConnectWinner: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(true) }
    var report by remember { mutableStateOf<BestConfigReport?>(null) }

    fun runProbe(forceRefresh: Boolean) {
        running = true
        scope.launch {
            if (forceRefresh) graph.bestConfigFinder.invalidateCache()
            report = graph.bestConfigFinder.evaluate(configs, forceRefresh = forceRefresh)
            running = false
        }
    }

    LaunchedEffect(Unit) {
        runProbe(forceRefresh = false)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RivoColors.Card,
        shape = RoundedCornerShape(22.dp),
        title = { Text("Auto Best Config", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Ranks valid configs by median TCP latency.",
                    style = MaterialTheme.typography.bodySmall,
                    color = RivoColors.SecondaryText,
                )
                if (running) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = RivoColors.PrimaryPurple,
                        )
                        Text(
                            text = "Validating and probing ${configs.size} configuration(s)…",
                            fontSize = 13.sp,
                            color = RivoColors.PrimaryText,
                        )
                    }
                } else {
                    val rep = report
                    if (rep != null) {
                        if (rep.fromCache) {
                            val ageSec = ((System.currentTimeMillis() - rep.evaluatedAtMs) / 1000L).coerceAtLeast(1L)
                            Text(
                                text = "Showing cached measurements from ${ageSec}s ago (10-minute cache).",
                                color = RivoColors.Warning,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        rep.evaluations.forEach { eval ->
                            val isWinner = rep.winner?.config?.id == eval.config.id
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(
                                    imageVector = if (eval.passed) Icons.Filled.CheckCircle else Icons.Filled.Error,
                                    contentDescription = null,
                                    tint = if (eval.passed) RivoColors.Success else RivoColors.Error,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = eval.config.name + if (isWinner) "  ★ best" else "",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = RivoColors.PrimaryText,
                                    )
                                    Text(
                                        text = eval.reason,
                                        fontSize = 11.sp,
                                        color = RivoColors.SecondaryText,
                                    )
                                }
                            }
                            HorizontalDivider(color = RivoColors.Hairline)
                        }
                        if (rep.winner == null) {
                            Text(
                                text = "No reachable valid configuration found.",
                                color = RivoColors.Error,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                RivoTextButton(
                    onClick = { runProbe(forceRefresh = true) },
                    enabled = !running,
                ) {
                    Text(if (report == null) "Run" else "Re-run", color = RivoColors.PrimaryPurple)
                }
                val winner = report?.winner
                if (winner != null && !running) {
                    RivoTextButton(onClick = { onConnectWinner(winner.config.id) }) {
                        Text("Connect best", color = RivoColors.PrimaryPurple, fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        dismissButton = {
            RivoTextButton(onClick = onDismiss) {
                Text("Close", color = RivoColors.SecondaryText)
            }
        },
    )
}
