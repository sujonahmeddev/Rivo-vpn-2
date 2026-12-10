package app.rivo.vpn.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Upload
import app.rivo.vpn.ui.components.RivoCheckbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import app.rivo.vpn.ui.components.RivoTextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rivo.vpn.AppGraph
import app.rivo.vpn.R
import app.rivo.vpn.core.model.AppSettings
import app.rivo.vpn.core.model.VpnConfig
import app.rivo.vpn.ui.components.EmptyState
import app.rivo.vpn.ui.components.ProtocolBadge
import app.rivo.vpn.ui.components.RivoGradientPillButton
import app.rivo.vpn.ui.components.RivoTopBar
import app.rivo.vpn.ui.theme.rememberRivoTap
import app.rivo.vpn.ui.theme.RivoColors
import kotlinx.coroutines.flow.map

@Composable
fun ExportSelectionScreen(
    graph: AppGraph,
    onBack: () -> Unit,
    onContinueExport: (target: String) -> Unit,
    onOpenCustomSetup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val configsState by graph.configRepository.configsFlow
        .map<List<VpnConfig>, List<VpnConfig>?> { it }
        .collectAsStateWithLifecycle(initialValue = null)
    // A locked file is imported to be *used*, never passed on: forwarding it
    // would hand the sender's credentials to someone the sender never chose.
    // It is therefore absent from this list altogether rather than shown and
    // rejected at the end, so no tap can ever reach the exporter with one.
    val configs = VpnConfig.exportable(configsState.orEmpty())
    val hiddenLockedCount = configsState.orEmpty().size - configs.size
    val settings by graph.settingsDataStore.settingsFlow.collectAsStateWithLifecycle(initialValue = AppSettings())

    var selectedIds by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var lastContinueClickMs by remember { mutableLongStateOf(-1_000L) }

    LaunchedEffect(configsState) {
        val loaded = configsState ?: return@LaunchedEffect
        // Only exportable ids may stay selected, so a file that was locked by a
        // re-import while this screen was open cannot ride along.
        val validIds = loaded.filter { it.canBeExported }.mapTo(mutableSetOf()) { it.id }
        val filtered = selectedIds.intersect(validIds)
        if (filtered.size != selectedIds.size) {
            selectedIds = filtered
        }
    }

    val allSelected = configs.isNotEmpty() && selectedIds.size == configs.size

    fun toggleSelection(id: String) {
        selectedIds = if (id in selectedIds) {
            selectedIds - id
        } else {
            selectedIds + id
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(RivoColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxSize(),
        ) {
            RivoTopBar(
                title = stringResource(R.string.export_select_title),
                subtitle = stringResource(R.string.export_select_subtitle),
                onBack = onBack,
            )

            if (configs.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // "You have no configurations" would be a lie when the user
                    // does have files — they are just all locked, and locked
                    // files can never be passed on. Say which case this is.
                    if (hiddenLockedCount > 0) {
                        EmptyState(
                            icon = Icons.Filled.Lock,
                            title = stringResource(R.string.export_select_all_locked_title),
                            subtitle = stringResource(R.string.export_select_all_locked_subtitle),
                        )
                    } else {
                        EmptyState(
                            icon = Icons.Filled.Upload,
                            title = stringResource(R.string.export_select_empty_title),
                            subtitle = stringResource(R.string.export_select_empty_subtitle),
                            actionLabel = stringResource(R.string.export_select_empty_action),
                            onAction = onOpenCustomSetup,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${selectedIds.size} of ${configs.size} selected",
                        color = RivoColors.SecondaryText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier.testTag("export_selection_count"),
                    )
                    RivoTextButton(
                        onClick = {
                            selectedIds = if (allSelected) {
                                emptySet()
                            } else {
                                configs.mapTo(mutableSetOf()) { it.id }
                            }
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("export_select_all_button"),
                    ) {
                        Text(
                            text = if (allSelected) {
                                stringResource(R.string.export_clear_all)
                            } else {
                                stringResource(R.string.export_select_all)
                            },
                            color = RivoColors.PrimaryPurple,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(configs, key = { it.id }) { cfg ->
                        ExportSelectableConfigCard(
                            config = cfg,
                            selected = cfg.id in selectedIds,
                            isActive = cfg.id == settings.activeConfigId,
                            onToggle = { toggleSelection(cfg.id) },
                        )
                    }
                }

                Surface(
                    color = RivoColors.Card,
                    shadowElevation = 8.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        HorizontalDivider(color = RivoColors.Hairline, thickness = 1.dp)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                        ) {
                            val buttonLabel = if (selectedIds.isEmpty()) {
                                stringResource(R.string.export_select_action)
                            } else {
                                stringResource(R.string.export_select_action_count, selectedIds.size)
                            }
                            RivoGradientPillButton(
                                text = buttonLabel,
                                leadingIcon = Icons.Filled.Upload,
                                enabled = selectedIds.isNotEmpty(),
                                testTag = "export_selection_continue_button",
                                onClick = {
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    if (selectedIds.isEmpty() || now - lastContinueClickMs < 400L) return@RivoGradientPillButton
                                    lastContinueClickMs = now
                                    val orderedIds = configs.filter { it.id in selectedIds }.map { it.id }
                                    onContinueExport("ids:${orderedIds.joinToString(",")}")
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportSelectableConfigCard(
    config: VpnConfig,
    selected: Boolean,
    isActive: Boolean,
    onToggle: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val cardTap = rememberRivoTap()
    val isPressed by interactionSource.collectIsPressedAsState()
    val highlighted = selected || isPressed

    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            RivoColors.SoftPurple.copy(alpha = 0.35f)
        } else {
            RivoColors.Card
        },
        label = "exportCardContainer",
    )
    val borderColor by animateColorAsState(
        targetValue = if (highlighted) {
            RivoColors.PrimaryPurple
        } else {
            RivoColors.Border
        },
        label = "exportCardBorder",
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = RivoColors.PrimaryPurple),
                onClick = {
                    cardTap()
                    onToggle()
                },
            )
            .testTag("export_config_card_${config.id}"),
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        border = BorderStroke(if (highlighted) 1.5.dp else 1.dp, borderColor),
        shadowElevation = if (selected) 4.dp else 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RivoCheckbox(
                checked = selected,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                    checkedColor = RivoColors.PrimaryPurple,
                    uncheckedColor = RivoColors.SecondaryText,
                    checkmarkColor = Color.White,
                ),
                modifier = Modifier.testTag("export_config_checkbox_${config.id}"),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                            modifier = Modifier.size(14.dp),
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
                                text = "Active",
                                color = RivoColors.Success,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                if (config.safeSummary.isNotBlank()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = config.safeSummary,
                        fontSize = 12.sp,
                        color = RivoColors.SecondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            ProtocolBadge(config.badgeLabel)
        }
    }
}
